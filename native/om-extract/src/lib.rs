//! om-extract: OpenManager's native extractor.
//!
//! * ZIP: the central directory is read once; entries are decompressed in parallel by a bounded
//!   pool (min(cores, 4)), each worker reading the archive with pread (no shared file offset, no
//!   read lock) through its own clone of the archive. Deflate goes through zlib-rs.
//! * tar, tar.gz, tar.bz2, tar.xz, tar.zst and 7z are streamed with 256–512 KB buffers, never
//!   loading a whole file in memory.
//! * Directories are made once (a set remembers them), progress is reported in batches every
//!   [`TICK_MS`] ms on the calling thread, cancellation is an [`AtomicBool`], unsafe names
//!   ("..", absolute paths, symlinks leaving the destination) are never written, and free space
//!   is checked before writing.

pub mod arsc;
pub mod axml;
mod axml_jni;
pub mod cli;
pub mod compress;
pub mod dups;
pub mod walk;
pub mod mdict;
mod pty;
pub mod safe;
mod sevenz;
mod streams;
mod vault_jni;
mod zipx;

pub mod jni_api;

use std::fs::{self, File};
use std::io::{self, Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{mpsc, Mutex};
use std::time::{Duration, Instant, SystemTime};

/// Progress is handed to the caller at most this often (75–100 ms), never per file.
pub const TICK_MS: u64 = 80;
/// Copy buffer of each worker.
pub const BUF_SIZE: usize = 256 * 1024;
/// Read-ahead on the archive for the stream formats.
pub const STREAM_BUF_SIZE: usize = 512 * 1024;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Format {
    Zip,
    Tar,
    TarGz,
    TarBz2,
    TarXz,
    TarZst,
    SevenZ,
    Mdx,
    Mdd,
}

impl Format {
    pub fn code(self) -> i32 {
        match self {
            Format::Zip => 1,
            Format::Tar => 2,
            Format::TarGz => 3,
            Format::TarBz2 => 4,
            Format::TarXz => 5,
            Format::TarZst => 6,
            Format::SevenZ => 7,
            Format::Mdx => 8,
            Format::Mdd => 9,
        }
    }

    pub fn name(self) -> &'static str {
        match self {
            Format::Zip => "zip",
            Format::Tar => "tar",
            Format::TarGz => "tar.gz",
            Format::TarBz2 => "tar.bz2",
            Format::TarXz => "tar.xz",
            Format::TarZst => "tar.zst",
            Format::SevenZ => "7z",
            Format::Mdx => "mdx",
            Format::Mdd => "mdd",
        }
    }
}

#[derive(Debug, Clone)]
pub struct Options {
    /// Worker threads for ZIP; 0 = min(cores, 4).
    pub threads: usize,
    pub password: Option<String>,
    /// Restore the archive's permission bits exactly (system paths, root). Otherwise only an
    /// executable bit is kept (as 0755).
    pub keep_perms: bool,
    /// Restore modification times (utimensat).
    pub keep_times: bool,
    pub check_space: bool,
}

impl Default for Options {
    fn default() -> Self {
        Options { threads: 0, password: None, keep_perms: false, keep_times: true, check_space: true }
    }
}

impl Options {
    pub fn worker_count(&self) -> usize {
        let cores = std::thread::available_parallelism().map(|n| n.get()).unwrap_or(1);
        let max = cores.min(4).max(1);
        if self.threads == 0 { max } else { self.threads.min(max).max(1) }
    }
}

/// Counters the caller reads on every tick.
#[derive(Default, Debug)]
pub struct Progress {
    pub files_done: AtomicU64,
    pub total_files: AtomicU64,
    /// Bytes written (ZIP, 7z) or archive bytes consumed (tar streams, whose size is unknown).
    pub bytes_done: AtomicU64,
    pub total_bytes: AtomicU64,
}

impl Progress {
    pub fn snapshot(&self) -> [u64; 4] {
        [
            self.files_done.load(Ordering::Relaxed),
            self.total_files.load(Ordering::Relaxed),
            self.bytes_done.load(Ordering::Relaxed),
            self.total_bytes.load(Ordering::Relaxed),
        ]
    }
}

#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct Report {
    pub format: Option<Format>,
    pub files: u64,
    pub dirs: u64,
    pub symlinks: u64,
    pub bytes: u64,
    /// Entries refused by the anti Zip Slip rules (never written).
    pub unsafe_skipped: u64,
    /// Entries skipped because the path was taken (a file where a folder is, special files).
    pub conflicts: u64,
}

#[derive(Debug)]
pub enum ExtractError {
    /// Not handled natively (format, compression method): the caller uses its old extractor.
    Unsupported(String),
    PasswordRequired,
    WrongPassword,
    NoSpace { need: u64, free: u64 },
    Cancelled,
    Corrupt(String),
    DestExists,
    Io(io::Error),
    Internal(String),
}

impl ExtractError {
    pub fn code(&self) -> i32 {
        match self {
            ExtractError::Unsupported(_) => 1,
            ExtractError::Cancelled => 2,
            ExtractError::NoSpace { .. } => 3,
            ExtractError::Corrupt(_) => 4,
            ExtractError::PasswordRequired => 5,
            ExtractError::WrongPassword => 6,
            ExtractError::Io(_) => 7,
            ExtractError::DestExists => 8,
            ExtractError::Internal(_) => 9,
        }
    }

    pub fn message(&self) -> String {
        match self {
            ExtractError::Unsupported(s) => format!("unsupported: {s}"),
            ExtractError::PasswordRequired => "password required".into(),
            ExtractError::WrongPassword => "wrong password".into(),
            ExtractError::NoSpace { need, free } => format!("not enough space: need {need} free {free}"),
            ExtractError::Cancelled => "cancelled".into(),
            ExtractError::Corrupt(s) => format!("corrupt archive: {s}"),
            ExtractError::DestExists => "destination exists".into(),
            ExtractError::Io(e) => format!("io: {e}"),
            ExtractError::Internal(s) => format!("internal: {s}"),
        }
    }

        /// A corrupt archive keeps what was extracted before the damage (partial recovery); any
    /// other failure removes the folder it made, so a retry or the classic extractor starts
    /// clean.
    fn cleans_destination(&self) -> bool {
        !matches!(self, ExtractError::Corrupt(_) | ExtractError::DestExists)
    }
}

impl From<io::Error> for ExtractError {
    fn from(e: io::Error) -> Self {
        write_error(e)
    }
}

/// A failed write: ENOSPC/EDQUOT become [`ExtractError::NoSpace`].
pub fn write_error(e: io::Error) -> ExtractError {
    match e.raw_os_error() {
        Some(libc::ENOSPC) | Some(libc::EDQUOT) => ExtractError::NoSpace { need: 0, free: 0 },
        _ => ExtractError::Io(e),
    }
}

/// A failed read of the archive data.
pub fn read_error(e: io::Error) -> ExtractError {
    match e.kind() {
        io::ErrorKind::InvalidData | io::ErrorKind::UnexpectedEof | io::ErrorKind::InvalidInput => {
            ExtractError::Corrupt(e.to_string())
        }
        _ => ExtractError::Io(e),
    }
}

#[derive(Default)]
pub(crate) struct Counts {
    pub files: AtomicU64,
    pub dirs: AtomicU64,
    pub symlinks: AtomicU64,
    pub bytes: AtomicU64,
    pub unsafe_skipped: AtomicU64,
    pub conflicts: AtomicU64,
}

/// Shared state of one extraction.
pub(crate) struct Ctx<'a> {
    pub dest: &'a Path,
    pub opts: &'a Options,
    pub progress: &'a Progress,
    pub cancel: &'a AtomicBool,
    failed: AtomicBool,
    error: Mutex<Option<ExtractError>>,
    pub counts: Counts,
    pub created_dest: AtomicBool,
}

impl<'a> Ctx<'a> {
    fn new(dest: &'a Path, opts: &'a Options, progress: &'a Progress, cancel: &'a AtomicBool) -> Self {
        Ctx {
            dest,
            opts,
            progress,
            cancel,
            failed: AtomicBool::new(false),
            error: Mutex::new(None),
            counts: Counts::default(),
            created_dest: AtomicBool::new(false),
        }
    }

    pub fn stopped(&self) -> bool {
        self.cancel.load(Ordering::Relaxed) || self.failed.load(Ordering::Relaxed)
    }

    /// Records the first error and stops the other workers.
    pub fn fail(&self, e: ExtractError) {
        {
            let mut slot = self.error.lock().unwrap_or_else(|p| p.into_inner());
            if slot.is_none() && !matches!(e, ExtractError::Cancelled) {
                *slot = Some(e);
            }
        }
        self.failed.store(true, Ordering::SeqCst);
    }

    /// Error to stop with when [`stopped`] is true.
    pub fn stop_error(&self) -> ExtractError {
        ExtractError::Cancelled
    }

    fn take_error(&self) -> Option<ExtractError> {
        if self.cancel.load(Ordering::SeqCst) {
            return Some(ExtractError::Cancelled);
        }
        self.error.lock().unwrap_or_else(|p| p.into_inner()).take()
    }

    /// Makes the destination folder (it must not exist, or be empty).
    pub fn make_dest(&self) -> Result<(), ExtractError> {
        match fs::create_dir(self.dest) {
            Ok(()) => {
                self.created_dest.store(true, Ordering::SeqCst);
                Ok(())
            }
            Err(e) if e.kind() == io::ErrorKind::NotFound => {
                fs::create_dir_all(self.dest)?;
                self.created_dest.store(true, Ordering::SeqCst);
                Ok(())
            }
            Err(e) if e.kind() == io::ErrorKind::AlreadyExists => {
                let meta = fs::symlink_metadata(self.dest)?;
                if meta.is_dir() && fs::read_dir(self.dest)?.next().is_none() {
                    Ok(())
                } else {
                    Err(ExtractError::DestExists)
                }
            }
            Err(e) => Err(write_error(e)),
        }
    }

    /// Fails when the files cannot fit.
    pub fn check_space(&self, need: u64) -> Result<(), ExtractError> {
        if !self.opts.check_space {
            return Ok(());
        }
        let free = safe::free_space(self.dest)?;
        if need > free {
            return Err(ExtractError::NoSpace { need, free });
        }
        Ok(())
    }

    pub fn report(&self, format: Format) -> Report {
        Report {
            format: Some(format),
            files: self.counts.files.load(Ordering::SeqCst),
            dirs: self.counts.dirs.load(Ordering::SeqCst),
            symlinks: self.counts.symlinks.load(Ordering::SeqCst),
            bytes: self.counts.bytes.load(Ordering::SeqCst),
            unsafe_skipped: self.counts.unsafe_skipped.load(Ordering::SeqCst),
            conflicts: self.counts.conflicts.load(Ordering::SeqCst),
        }
    }

    pub fn skip_unsafe(&self) {
        self.counts.unsafe_skipped.fetch_add(1, Ordering::Relaxed);
    }

    pub fn skip_conflict(&self) {
        self.counts.conflicts.fetch_add(1, Ordering::Relaxed);
    }

    /// Copies one entry to `out`, checking cancellation per buffer. `count_progress` adds the
    /// bytes to the visible progress (formats whose total is the uncompressed size).
    pub fn copy(
        &self,
        r: &mut dyn Read,
        out: &mut File,
        buf: &mut [u8],
        count_progress: bool,
    ) -> Result<u64, ExtractError> {
        let mut total = 0u64;
        loop {
            if self.stopped() {
                return Err(self.stop_error());
            }
            let n = match r.read(buf) {
                Ok(0) => break,
                Ok(n) => n,
                Err(e) if e.kind() == io::ErrorKind::Interrupted => continue,
                Err(e) => return Err(read_error(e)),
            };
            out.write_all(&buf[..n]).map_err(write_error)?;
            total += n as u64;
            self.counts.bytes.fetch_add(n as u64, Ordering::Relaxed);
            if count_progress {
                self.progress.bytes_done.fetch_add(n as u64, Ordering::Relaxed);
            }
        }
        Ok(total)
    }

    /// Permission bits and modification time of a written file (failures are ignored: FUSE
    /// storage refuses chmod).
    pub fn finish_file(&self, out: &File, mode: Option<u32>, mtime: Option<SystemTime>) {
        use std::os::unix::fs::PermissionsExt;
        if let Some(m) = mode {
            let m = m & 0o7777;
            let wanted = if self.opts.keep_perms {
                if unsafe { libc::geteuid() } == 0 { m } else { m & 0o777 }
            } else if m & 0o111 != 0 {
                0o755
            } else {
                0
            };
            if wanted != 0 {
                let _ = out.set_permissions(fs::Permissions::from_mode(wanted));
            }
        }
        if self.opts.keep_times {
            if let Some(t) = mtime {
                let _ = out.set_modified(t);
            }
        }
        self.counts.files.fetch_add(1, Ordering::Relaxed);
        self.progress.files_done.fetch_add(1, Ordering::Relaxed);
    }

    /// Creates the symlinks collected during extraction, after every file is written (so no
    /// file is ever written through a link of the archive), then removes any link whose real
    /// target ends up outside the destination.
    pub fn make_links(&self, dirs: &mut safe::DirCache, links: Vec<(PathBuf, Vec<u8>)>) -> Result<(), ExtractError> {
        use std::os::unix::ffi::OsStrExt;
        let mut made = Vec::new();
        for (rel, target) in links {
            if self.stopped() {
                return Err(self.stop_error());
            }
            if !safe::link_target_is_contained(&rel, &target) {
                self.skip_unsafe();
                continue;
            }
            if !dirs.ensure_parent(&rel)? {
                self.skip_unsafe();
                continue;
            }
            let path = self.dest.join(&rel);
            match std::os::unix::fs::symlink(std::ffi::OsStr::from_bytes(&target), &path) {
                Ok(()) => made.push(path),
                Err(e) if e.kind() == io::ErrorKind::AlreadyExists => self.skip_conflict(),
                // FUSE storage (/storage/emulated) has no symlinks: skip them like other tools.
                Err(e) if matches!(e.raw_os_error(), Some(libc::EPERM) | Some(libc::EOPNOTSUPP) | Some(libc::ENOSYS)) => self.skip_conflict(),
                Err(e) => return Err(write_error(e)),
            }
        }
        if !made.is_empty() {
            let root = fs::canonicalize(self.dest)?;
            for path in made {
                if safe::escapes_after_creation(&root, &path) {
                    let _ = fs::remove_file(&path);
                    self.skip_unsafe();
                } else {
                    self.counts.symlinks.fetch_add(1, Ordering::Relaxed);
                }
            }
        }
        Ok(())
    }
}

/// Runs `work(worker_index)` on `n` threads while the calling thread reports progress every
/// [`TICK_MS`] ms. `on_tick` returning false cancels. Panics in a worker become errors.
pub(crate) fn run_workers<F>(n: usize, ctx: &Ctx, work: F, on_tick: &mut dyn FnMut(&Progress) -> bool)
where
    F: Fn(usize) -> Result<(), ExtractError> + Sync,
{
    std::thread::scope(|s| {
        let (tx, rx) = mpsc::channel::<()>();
        for w in 0..n {
            let tx = tx.clone();
            let work = &work;
            std::thread::Builder::new()
                .name(format!("om-extract-{w}"))
                .spawn_scoped(s, move || {
                    let r = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| work(w)));
                    match r {
                        Ok(Ok(())) => {}
                        Ok(Err(e)) => ctx.fail(e),
                        Err(_) => ctx.fail(ExtractError::Internal("worker panicked".into())),
                    }
                    let _ = tx.send(());
                })
                .expect("spawn extract worker");
        }
        drop(tx);
        let tick = Duration::from_millis(TICK_MS);
        let mut last = Instant::now();
        let mut done = 0;
        while done < n {
            match rx.recv_timeout(tick) {
                Ok(()) => done += 1,
                Err(mpsc::RecvTimeoutError::Timeout) => {}
                Err(mpsc::RecvTimeoutError::Disconnected) => break,
            }
            if last.elapsed() >= tick {
                last = Instant::now();
                if !on_tick(ctx.progress) {
                    ctx.cancel.store(true, Ordering::SeqCst);
                }
            }
        }
    });
    on_tick(ctx.progress);
}

/// The archive format by its first bytes (not its name). Compressed streams count only when
/// they hold a tar (a lone .gz is left to the old extractor).
pub fn detect(path: &Path) -> io::Result<Option<Format>> {
    let mut f = File::open(path)?;
    let mut head = [0u8; 512];
    let n = read_full(&mut f, &mut head)?;
    let h = &head[..n];
    if h.starts_with(b"PK\x03\x04") || h.starts_with(b"PK\x05\x06") || h.starts_with(b"PK\x07\x08") {
        return Ok(Some(Format::Zip));
    }
    if h.starts_with(&[0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C]) {
        return Ok(Some(Format::SevenZ));
    }
    match mdict::detect_kind(h) {
        Some(mdict::Kind::Mdx) => return Ok(Some(Format::Mdx)),
        Some(mdict::Kind::Mdd) => return Ok(Some(Format::Mdd)),
        None => {}
    }
    let candidate = if h.starts_with(&[0x1f, 0x8b]) {
        Format::TarGz
    } else if h.starts_with(b"BZh") {
        Format::TarBz2
    } else if h.starts_with(&[0xFD, b'7', b'z', b'X', b'Z', 0]) {
        Format::TarXz
    } else if h.starts_with(&[0x28, 0xB5, 0x2F, 0xFD]) {
        Format::TarZst
    } else if n == 512 && is_tar_header(&head) {
        return Ok(Some(Format::Tar));
    } else {
        return Ok(None);
    };
    let file = File::open(path)?;
    let mut r = match streams::decoder(candidate, Box::new(io::BufReader::new(file))) {
        Ok(r) => r,
        Err(_) => return Ok(None),
    };
    let mut inner = [0u8; 512];
    match read_full(&mut r, &mut inner) {
        Ok(512) if is_tar_header(&inner) => Ok(Some(candidate)),
        _ => Ok(None),
    }
}

fn read_full(r: &mut dyn Read, buf: &mut [u8]) -> io::Result<usize> {
    let mut n = 0;
    while n < buf.len() {
        match r.read(&mut buf[n..]) {
            Ok(0) => break,
            Ok(k) => n += k,
            Err(e) if e.kind() == io::ErrorKind::Interrupted => {}
            Err(e) => return Err(e),
        }
    }
    Ok(n)
}

/// A ustar header, or an old-style one whose checksum adds up.
pub fn is_tar_header(h: &[u8; 512]) -> bool {
    if h.iter().all(|&b| b == 0) {
        return false;
    }
    if &h[257..262] == b"ustar" {
        return true;
    }
    let field = &h[148..156];
    let digits: Vec<u8> = field.iter().copied().filter(|b| (b'0'..=b'7').contains(b)).collect();
    if digits.is_empty() {
        return false;
    }
    let want = match u32::from_str_radix(std::str::from_utf8(&digits).unwrap_or("x"), 8) {
        Ok(v) => v,
        Err(_) => return false,
    };
    let sum: u32 = h
        .iter()
        .enumerate()
        .map(|(i, &b)| if (148..156).contains(&i) { b' ' as u32 } else { b as u32 })
        .sum();
    sum == want
}

/// Extracts `src` into `dest` (made here; it must not exist or be empty). `on_tick` runs on the
/// calling thread every [`TICK_MS`] ms; returning false cancels like setting `cancel`.
pub fn extract(
    src: &Path,
    dest: &Path,
    opts: &Options,
    progress: &Progress,
    cancel: &AtomicBool,
    on_tick: &mut dyn FnMut(&Progress) -> bool,
) -> Result<Report, ExtractError> {
    let format = detect(src)
        .map_err(ExtractError::Io)?
        .ok_or_else(|| ExtractError::Unsupported("format".into()))?;
    let ctx = Ctx::new(dest, opts, progress, cancel);
    let result = match format {
        Format::Zip => zipx::extract(src, &ctx, on_tick),
        Format::SevenZ => sevenz::extract(src, &ctx, on_tick),
        Format::Mdx | Format::Mdd => mdict::extract(src, &ctx, on_tick),
        _ => streams::extract_tar(format, src, &ctx, on_tick),
    };
    let result = result.and_then(|()| match ctx.take_error() {
        Some(e) => Err(e),
        None => Ok(()),
    });
    match result {
        Ok(()) => Ok(ctx.report(format)),
        Err(e) => {
            if ctx.created_dest.load(Ordering::SeqCst) && e.cleans_destination() {
                let _ = fs::remove_dir_all(dest);
            }
            Err(e)
        }
    }
}
