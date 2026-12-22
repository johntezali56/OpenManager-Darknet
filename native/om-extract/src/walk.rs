//! Folder walking straight on the kernel: `getdents64` into a 64 KB buffer (bionic's readdir
//! asks for about 4 KB at a time) and, when a size is needed, `fstatat` relative to the open
//! folder (no path lookup per file). Names alone (search) need no stat at all: the entry type
//! comes with the name. Folders are read by several threads, since on /storage/emulated each
//! call is a round trip to the FUSE daemon and the time goes in waiting, not in CPU.
//!
//! Symlinks are listed but never followed (no loops, nothing outside the tree).

use std::ffi::{CString, OsStr};
use std::io;
use std::os::unix::ffi::OsStrExt;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering};
use std::sync::{Arc, Condvar, Mutex};
use std::time::{Duration, Instant};

const DENTS_BUF: usize = 64 * 1024;
/// Minimum entries needing fstatat inside one folder before extra batches are fanned out to idle workers.
const STAT_BATCH_SIZE: usize = 64;
const STAT_FANOUT_THRESHOLD: usize = STAT_BATCH_SIZE * 2;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Kind {
    File,
    Dir,
    Link,
    Other,
}

/// What a visitor sees: the folder (absolute), the entry name, its type and, when asked for,
/// size and modification time (milliseconds).
pub struct Entry<'a> {
    pub dir: &'a Path,
    pub name: &'a [u8],
    pub kind: Kind,
    pub size: u64,
    pub mtime_ms: i64,
}

impl Entry<'_> {
    pub fn path(&self) -> PathBuf {
        self.dir.join(OsStr::from_bytes(self.name))
    }
}

/// An open folder read with getdents64.
struct Dir {
    fd: libc::c_int,
}

impl Dir {
    fn open(path: &Path) -> io::Result<Dir> {
        let c = CString::new(path.as_os_str().as_bytes()).map_err(|_| io::Error::from(io::ErrorKind::InvalidInput))?;
        let fd = unsafe { libc::open(c.as_ptr(), libc::O_RDONLY | libc::O_DIRECTORY | libc::O_CLOEXEC) };
        if fd < 0 {
            return Err(io::Error::last_os_error());
        }
        Ok(Dir { fd })
    }

    /// Calls `f(name, d_type)` for every entry but "." and "..".
    fn for_each(&self, buf: &mut [u8], mut f: impl FnMut(&[u8], u8)) -> io::Result<()> {
        loop {
            let n = unsafe { libc::syscall(libc::SYS_getdents64, self.fd, buf.as_mut_ptr(), buf.len()) };
            if n < 0 {
                let e = io::Error::last_os_error();
                if e.kind() == io::ErrorKind::Interrupted {
                    continue;
                }
                return Err(e);
            }
            if n == 0 {
                return Ok(());
            }
            let n = n as usize;
            let mut at = 0;
            // struct linux_dirent64 { u64 d_ino; i64 d_off; u16 d_reclen; u8 d_type; char d_name[]; }
            while at + 19 < n {
                let reclen = u16::from_ne_bytes([buf[at + 16], buf[at + 17]]) as usize;
                if reclen == 0 || at + reclen > n {
                    break;
                }
                let d_type = buf[at + 18];
                let name_bytes = &buf[at + 19..at + reclen];
                let len = name_bytes.iter().position(|&b| b == 0).unwrap_or(name_bytes.len());
                let name = &name_bytes[..len];
                if name != b"." && name != b".." {
                    f(name, d_type);
                }
                at += reclen;
            }
        }
    }

    fn stat(&self, name: &[u8]) -> Option<libc::stat> {
        let c = CString::new(name).ok()?;
        let mut st: libc::stat = unsafe { std::mem::zeroed() };
        let r = unsafe { libc::fstatat(self.fd, c.as_ptr(), &mut st, libc::AT_SYMLINK_NOFOLLOW) };
        if r == 0 { Some(st) } else { None }
    }
}

impl Drop for Dir {
    fn drop(&mut self) {
        unsafe {
            libc::close(self.fd);
        }
    }
}

/// `st_mode` is u32 on some targets and `mode_t` u16 on others (32-bit Android): compare as u32.
fn kind_of_mode(mode: u32) -> Kind {
    let fmt = mode & libc::S_IFMT as u32;
    if fmt == libc::S_IFREG as u32 {
        Kind::File
    } else if fmt == libc::S_IFDIR as u32 {
        Kind::Dir
    } else if fmt == libc::S_IFLNK as u32 {
        Kind::Link
    } else {
        Kind::Other
    }
}

fn kind_of_dtype(t: u8) -> Option<Kind> {
    match t {
        libc::DT_REG => Some(Kind::File),
        libc::DT_DIR => Some(Kind::Dir),
        libc::DT_LNK => Some(Kind::Link),
        libc::DT_UNKNOWN => None,
        _ => Some(Kind::Other),
    }
}

#[derive(Debug, Clone)]
pub struct WalkOptions {
    /// Threads reading folders; 0: 6 (FUSE latency, not CPU, is what they wait on).
    pub threads: usize,
    pub recursive: bool,
    /// fstatat every regular file (size and time); folders never need it.
    pub stat_files: bool,
    /// Skip folders and files whose name starts with "." (not "." itself).
    pub skip_hidden: bool,
}

impl Default for WalkOptions {
    fn default() -> Self {
        WalkOptions { threads: 0, recursive: true, stat_files: false, skip_hidden: false }
    }
}

/// Folders that could not be read (permissions, vanished), counted, not fatal.
#[derive(Debug, Default)]
pub struct WalkStats {
    pub dirs: AtomicU64,
    pub entries: AtomicU64,
    pub unreadable: AtomicU64,
}

enum WorkItem {
    Dir(PathBuf),
    StatBatch {
        dir: Arc<Dir>,
        path: Arc<PathBuf>,
        entries: Vec<Vec<u8>>,
    },
}

struct Queue {
    pending: Vec<WorkItem>,
    busy: usize,
    done: bool,
}

/// Walks `root` (which must be a readable folder: an error otherwise) calling `visit` from the
/// worker threads, and `on_tick` on the calling thread every `tick` (false cancels).
pub fn walk(
    root: &Path,
    opts: &WalkOptions,
    cancel: &AtomicBool,
    stats: &WalkStats,
    visit: &(dyn Fn(&Entry) + Sync),
    tick: Duration,
    on_tick: &mut dyn FnMut() -> bool,
) -> io::Result<()> {
    walk_impl(root, opts, false, cancel, stats, visit, tick, on_tick)
}

fn walk_impl(
    root: &Path,
    opts: &WalkOptions,
    stat_non_dirs: bool,
    cancel: &AtomicBool,
    stats: &WalkStats,
    visit: &(dyn Fn(&Entry) + Sync),
    tick: Duration,
    on_tick: &mut dyn FnMut() -> bool,
) -> io::Result<()> {
    // The root is opened here first, so an unreadable root is the caller's error (it can then
    // try another way, root for instance).
    drop(Dir::open(root)?);
    let threads = if opts.threads == 0 { 6 } else { opts.threads.clamp(1, 16) };
    let queue = Mutex::new(Queue { pending: vec![WorkItem::Dir(root.to_path_buf())], busy: 0, done: false });
    let wake = Condvar::new();
    let finished = AtomicBool::new(false);
    // Workers still running (a panicking one must not leave the caller waiting forever).
    let alive = AtomicUsize::new(threads);
    struct Leave<'a>(&'a AtomicUsize);
    impl Drop for Leave<'_> {
        fn drop(&mut self) {
            self.0.fetch_sub(1, Ordering::SeqCst);
        }
    }
    std::thread::scope(|s| {
        for w in 0..threads {
            let queue = &queue;
            let wake = &wake;
            let finished = &finished;
            let alive = &alive;
            std::thread::Builder::new()
                .name(format!("om-walk-{w}"))
                .spawn_scoped(s, move || {
                    let _leave = Leave(alive);
                    let mut buf = vec![0u8; DENTS_BUF];
                    loop {
                        let item = {
                            let mut q = queue.lock().unwrap_or_else(|p| p.into_inner());
                            loop {
                                if q.done {
                                    return;
                                }
                                if cancel.load(Ordering::Relaxed) {
                                    q.done = true;
                                    wake.notify_all();
                                    finished.store(true, Ordering::SeqCst);
                                    return;
                                }
                                if let Some(d) = q.pending.pop() {
                                    q.busy += 1;
                                    break d;
                                }
                                if q.busy == 0 {
                                    q.done = true;
                                    wake.notify_all();
                                    finished.store(true, Ordering::SeqCst);
                                    return;
                                }
                                q = wake.wait(q).unwrap_or_else(|p| p.into_inner());
                            }
                        };
                        // A panic in a visitor must still hand the work item back (busy count).
                        let found = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| match item {
                            WorkItem::Dir(dir) => read_one(&dir, opts, stat_non_dirs, stats, visit, &mut buf),
                            WorkItem::StatBatch { dir, path, entries } => {
                                stat_batch(&dir, &path, &entries, visit);
                                Vec::new()
                            }
                        }))
                        .unwrap_or_default();
                        let mut q = queue.lock().unwrap_or_else(|p| p.into_inner());
                        q.busy -= 1;
                        let added = found.len();
                        if added > 0 {
                            q.pending.extend(found);
                        }
                        if q.busy == 0 && q.pending.is_empty() {
                            q.done = true;
                            finished.store(true, Ordering::SeqCst);
                            wake.notify_all();
                        } else if added == 1 {
                            wake.notify_one();
                        } else if added > 1 {
                            wake.notify_all();
                        }
                    }
                })
                .expect("spawn walk worker");
        }
        let mut last = Instant::now();
        while !finished.load(Ordering::SeqCst) && alive.load(Ordering::SeqCst) > 0 {
            std::thread::sleep(Duration::from_millis(15).min(tick));
            if last.elapsed() >= tick {
                last = Instant::now();
                if !on_tick() {
                    cancel.store(true, Ordering::SeqCst);
                    wake.notify_all();
                }
            }
        }
    });
    on_tick();
    Ok(())
}

fn stat_batch(dir: &Dir, path: &Path, entries: &[Vec<u8>], visit: &(dyn Fn(&Entry) + Sync)) {
    for name in entries {
        if let Some(st) = dir.stat(name) {
            let kind = kind_of_mode(st.st_mode as u32);
            let size = st.st_size as u64;
            let mtime_ms = st.st_mtime as i64 * 1000 + st.st_mtime_nsec as i64 / 1_000_000;
            visit(&Entry { dir: path, name, kind, size, mtime_ms });
        }
    }
}

/// Reads one folder; returns its subfolders and (for large flat folders) extra fstatat batches.
fn read_one(
    dir: &Path,
    opts: &WalkOptions,
    stat_non_dirs: bool,
    stats: &WalkStats,
    visit: &(dyn Fn(&Entry) + Sync),
    buf: &mut [u8],
) -> Vec<WorkItem> {
    let mut work = Vec::new();
    let d = match Dir::open(dir) {
        Ok(d) => d,
        Err(_) => {
            stats.unreadable.fetch_add(1, Ordering::Relaxed);
            return work;
        }
    };
    stats.dirs.fetch_add(1, Ordering::Relaxed);
    let mut deferred: Vec<Vec<u8>> = Vec::new();
    let r = d.for_each(buf, |name, d_type| {
        if opts.skip_hidden && name.first() == Some(&b'.') {
            return;
        }
        stats.entries.fetch_add(1, Ordering::Relaxed);
        let mut kind = kind_of_dtype(d_type);
        let mut size = 0;
        let mut mtime_ms = 0;
        let wants_stat = match kind {
            None => true,
            Some(Kind::File) => opts.stat_files,
            Some(Kind::Dir) => false,
            Some(Kind::Link | Kind::Other) => stat_non_dirs,
        };
        if wants_stat {
            if opts.stat_files && kind.is_some() {
                deferred.push(name.to_vec());
                return;
            }
            match d.stat(name) {
                Some(st) => {
                    kind = Some(kind_of_mode(st.st_mode as u32));
                    size = st.st_size as u64;
                    mtime_ms = st.st_mtime as i64 * 1000 + st.st_mtime_nsec as i64 / 1_000_000;
                }
                None => return, // vanished meanwhile
            }
        }
        let kind = kind.unwrap_or(Kind::Other);
        if kind == Kind::Dir && opts.recursive {
            work.push(WorkItem::Dir(dir.join(OsStr::from_bytes(name))));
        }
        visit(&Entry { dir, name, kind, size, mtime_ms });
    });
    if r.is_err() {
        stats.unreadable.fetch_add(1, Ordering::Relaxed);
    }
    if deferred.len() >= STAT_FANOUT_THRESHOLD {
        // Fan out extra fstatat batches across all workers while keeping the first batch here.
        let shared_dir = Arc::new(d);
        let shared_path = Arc::new(dir.to_path_buf());
        let local = deferred.split_off(deferred.len().saturating_sub(STAT_BATCH_SIZE));
        for chunk in deferred.chunks(STAT_BATCH_SIZE) {
            work.push(WorkItem::StatBatch {
                dir: Arc::clone(&shared_dir),
                path: Arc::clone(&shared_path),
                entries: chunk.to_vec(),
            });
        }
        stat_batch(&shared_dir, &shared_path, &local, visit);
    } else if !deferred.is_empty() {
        stat_batch(&d, dir, &deferred, visit);
    }
    work
}

/// Paths under `root` whose name contains `query` (case-insensitive), handed to `on_batch`
/// about every `interval` (false cancels). Returns how many matched.
pub fn search(
    root: &Path,
    query: &str,
    cancel: &AtomicBool,
    interval: Duration,
    on_batch: &mut dyn FnMut(Vec<PathBuf>) -> bool,
) -> io::Result<u64> {
    let needle = query.to_lowercase();
    let ascii = needle.is_ascii();
    let found = Mutex::new(Vec::<PathBuf>::new());
    let count = AtomicU64::new(0);
    let stats = WalkStats::default();
    let visit = |e: &Entry| {
        let hit = if ascii {
            contains_ascii_ci(e.name, needle.as_bytes())
        } else {
            String::from_utf8_lossy(e.name).to_lowercase().contains(&needle)
        };
        if hit {
            count.fetch_add(1, Ordering::Relaxed);
            found.lock().unwrap_or_else(|p| p.into_inner()).push(e.path());
        }
    };
    let mut tick = || {
        let batch = std::mem::take(&mut *found.lock().unwrap_or_else(|p| p.into_inner()));
        // Called even when empty: the caller checks its own cancellation there.
        on_batch(batch)
    };
    walk(root, &WalkOptions::default(), cancel, &stats, &visit, interval, &mut tick)?;
    Ok(count.load(Ordering::Relaxed))
}

fn contains_ascii_ci(hay: &[u8], needle: &[u8]) -> bool {
    if needle.is_empty() {
        return true;
    }
    if hay.len() < needle.len() {
        return false;
    }
    let first = needle[0];
    hay.windows(needle.len()).any(|w| w[0].to_ascii_lowercase() == first && w.iter().zip(needle).all(|(a, b)| a.to_ascii_lowercase() == *b))
}

#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct DirSize {
    pub files: u64,
    pub dirs: u64,
    pub bytes: u64,
    pub unreadable: u64,
}

/// Files, folders and bytes under `root` (symlinks count as files of their own size).
/// `on_tick(partial)` runs every `interval` (false cancels).
pub fn dir_size(
    root: &Path,
    cancel: &AtomicBool,
    interval: Duration,
    on_tick: &mut dyn FnMut(&DirSize) -> bool,
) -> io::Result<DirSize> {
    let files = AtomicU64::new(0);
    let dirs = AtomicU64::new(0);
    let bytes = AtomicU64::new(0);
    let stats = WalkStats::default();
    let opts = WalkOptions { stat_files: true, ..WalkOptions::default() };
    let visit = |e: &Entry| match e.kind {
        Kind::Dir => {
            dirs.fetch_add(1, Ordering::Relaxed);
        }
        _ => {
            files.fetch_add(1, Ordering::Relaxed);
            bytes.fetch_add(e.size, Ordering::Relaxed);
        }
    };
    let snapshot = |stats: &WalkStats| DirSize {
        files: files.load(Ordering::Relaxed),
        dirs: dirs.load(Ordering::Relaxed),
        bytes: bytes.load(Ordering::Relaxed),
        unreadable: stats.unreadable.load(Ordering::Relaxed),
    };
    // Links and odd files are stat'ed with fstatat on the open dirfd inside walk_impl (no full path lookup).
    let mut tick = || on_tick(&snapshot(&stats));
    walk_impl(root, &opts, true, cancel, &stats, &visit, interval, &mut tick)?;
    if cancel.load(Ordering::Relaxed) {
        return Err(io::Error::new(io::ErrorKind::Interrupted, "cancelled"));
    }
    Ok(snapshot(&stats))
}
