//! om-extract CLI (run by the small `om-extract` launcher through `om_extract_cli`): the same engine for the root service, which runs it on /data/media/<user>
//! (the real files behind /storage/emulated/<user>, skipping the FUSE layer).
//!
//!   om-extract detect SRC
//!   om-extract extract SRC DEST [--threads N] [--keep-perms] [--no-times] [--no-space-check]
//!                               [--owner-like DIR]
//!
//! The password comes from the OM_EXTRACT_PASSWORD environment variable (never argv, which
//! other processes can read). Output, one line each, flushed:
//!   P files total_files bytes total_bytes      every 80 ms
//!   E message                                  on failure
//!   F fixed                                    entries given DIR's owner, mode and SELinux label
//!   R code format files dirs symlinks bytes unsafe conflicts need free
//! SIGTERM, SIGINT, SIGHUP or a closed stdout cancel cleanly.

use crate::jni_api::result_row;
use crate::{detect, extract, Options, Progress};
use std::ffi::CString;
use std::io::Write;
use std::os::unix::ffi::OsStrExt;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};

static CANCEL: AtomicBool = AtomicBool::new(false);

extern "C" fn on_signal(_: libc::c_int) {
    CANCEL.store(true, Ordering::SeqCst);
}

fn usage() -> ! {
    eprintln!("usage: om-extract detect SRC | om-extract pack-mdict DEST.mdx|DEST.mdd SRC... | om-extract extract SRC DEST [--threads N] [--keep-perms] [--no-times] [--no-space-check] [--owner-like DIR]");
    std::process::exit(2);
}

fn line(s: &str) {
    let mut out = std::io::stdout().lock();
    if writeln!(out, "{s}").and_then(|_| out.flush()).is_err() {
        // The app is gone: stop.
        CANCEL.store(true, Ordering::SeqCst);
    }
}

fn cstr(p: &Path) -> CString {
    CString::new(p.as_os_str().as_bytes()).unwrap_or_default()
}

/// Gives every entry under `root` the owner and group of `like`, folder/file modes derived from
/// its mode, and its SELinux label, so that the media storage and other apps can read files
/// written below FUSE as root. Returns the number of entries fixed.
fn own_like(root: &Path, like: &Path) -> std::io::Result<u64> {
    use std::os::unix::fs::MetadataExt;
    let meta = std::fs::metadata(like)?;
    let (uid, gid, mode) = (meta.uid(), meta.gid(), meta.mode() & 0o7777);
    let label = {
        let name = CString::new("security.selinux").unwrap();
        let mut buf = vec![0u8; 256];
        let n = unsafe { libc::lgetxattr(cstr(like).as_ptr(), name.as_ptr(), buf.as_mut_ptr().cast(), buf.len()) };
        if n > 0 {
            buf.truncate(n as usize);
            Some(buf)
        } else {
            None
        }
    };
    let mut fixed = 0u64;
    let mut stack = vec![root.to_path_buf()];
    while let Some(p) = stack.pop() {
        let m = std::fs::symlink_metadata(&p)?;
        let c = cstr(&p);
        unsafe {
            libc::lchown(c.as_ptr(), uid, gid);
        }
        if !m.file_type().is_symlink() {
            let want = if m.is_dir() { mode } else { mode & 0o666 };
            unsafe {
                libc::chmod(c.as_ptr(), want as libc::mode_t);
            }
        }
        if let Some(l) = &label {
            let name = CString::new("security.selinux").unwrap();
            unsafe {
                libc::lsetxattr(c.as_ptr(), name.as_ptr(), l.as_ptr().cast(), l.len(), 0);
            }
        }
        fixed += 1;
        if m.is_dir() {
            for e in std::fs::read_dir(&p)? {
                stack.push(e?.path());
            }
        }
    }
    Ok(fixed)
}

/// Runs the command line `args` (without the program name); returns the exit code.
pub fn run(args: Vec<String>) -> i32 {
    match args.first().map(String::as_str) {
        Some("detect") if args.len() == 2 => {
            match detect(Path::new(&args[1])) {
                Ok(Some(f)) => println!("{} {}", f.code(), f.name()),
                _ => println!("0 unknown"),
            }
            0
        }
        Some("extract") if args.len() >= 3 => {
            let src = PathBuf::from(&args[1]);
            let dest = PathBuf::from(&args[2]);
            let mut opts = Options::default();
            let mut owner_like: Option<PathBuf> = None;
            let mut i = 3;
            while i < args.len() {
                match args[i].as_str() {
                    "--threads" => {
                        i += 1;
                        opts.threads = args.get(i).and_then(|s| s.parse().ok()).unwrap_or_else(|| usage());
                    }
                    "--keep-perms" => opts.keep_perms = true,
                    "--no-times" => opts.keep_times = false,
                    "--no-space-check" => opts.check_space = false,
                    "--owner-like" => {
                        i += 1;
                        owner_like = Some(PathBuf::from(args.get(i).unwrap_or_else(|| usage())));
                    }
                    _ => usage(),
                }
                i += 1;
            }
            opts.password = std::env::var("OM_EXTRACT_PASSWORD").ok().filter(|p| !p.is_empty());
            unsafe {
                for sig in [libc::SIGTERM, libc::SIGINT, libc::SIGHUP] {
                    libc::signal(sig, on_signal as *const () as libc::sighandler_t);
                }
                libc::signal(libc::SIGPIPE, libc::SIG_IGN);
            }
            let format = detect(&src).ok().flatten().map(|f| f.code()).unwrap_or(0);
            let progress = Progress::default();
            let mut on_tick = |p: &Progress| {
                let [a, b, c, d] = p.snapshot();
                line(&format!("P {a} {b} {c} {d}"));
                !CANCEL.load(Ordering::SeqCst)
            };
            let result = extract(&src, &dest, &opts, &progress, &CANCEL, &mut on_tick);
            if let Err(e) = &result {
                line(&format!("E {}", e.message()));
            }
            if let Some(like) = owner_like {
                if dest.exists() {
                    match own_like(&dest, &like) {
                        Ok(n) => line(&format!("F {n}")),
                        Err(e) => line(&format!("E owner: {e}")),
                    }
                }
            }
            let row = result_row(&result, format);
            line(&format!("R {}", row.iter().map(|v| v.to_string()).collect::<Vec<_>>().join(" ")));
            if result.is_ok() { 0 } else { 1 }
        }
        Some("pack-mdict") if args.len() >= 3 => {
            let dest = PathBuf::from(&args[1]);
            let sources: Vec<PathBuf> = args[2..].iter().map(PathBuf::from).collect();
            let mut on_tick = |done: u64, total: u64| {
                line(&format!("P {done} {total}"));
                !CANCEL.load(Ordering::SeqCst)
            };
            match crate::mdict::pack(&sources, &dest, &CANCEL, &mut on_tick) {
                Ok(r) => {
                    line(&format!("R 0 {} {} {}", r.entries, r.bytes_in, r.bytes_out));
                    0
                }
                Err(e) => {
                    line(&format!("E {}", e.message()));
                    line(&format!("R {}", e.code()));
                    1
                }
            }
        }
        _ => usage(),
    }
}

/// C entry point for the launcher: argv[0] is the program name.
#[no_mangle]
pub unsafe extern "C" fn om_extract_cli(argc: libc::c_int, argv: *const *const libc::c_char) -> libc::c_int {
    let mut args = Vec::new();
    for i in 1..argc.max(0) as isize {
        let p = *argv.offset(i);
        if p.is_null() {
            break;
        }
        args.push(std::ffi::CStr::from_ptr(p).to_string_lossy().into_owned());
    }
    match std::panic::catch_unwind(|| run(args)) {
        Ok(code) => code,
        Err(_) => 70,
    }
}

/// C entry point for the om-box launcher (`libom_box.so`): preserves `argv[0]` so symlink tools dispatch cleanly.
#[no_mangle]
pub unsafe extern "C" fn om_box_cli(argc: libc::c_int, argv: *const *const libc::c_char) -> libc::c_int {
    use std::ffi::{CStr, OsStr, OsString};
    use std::os::unix::ffi::OsStrExt;
    let mut args: Vec<OsString> = Vec::with_capacity(argc.max(0) as usize);
    for i in 0..argc.max(0) as isize {
        let p = *argv.offset(i);
        if p.is_null() {
            break;
        }
        let bytes = CStr::from_ptr(p).to_bytes();
        args.push(OsStr::from_bytes(bytes).to_os_string());
    }
    match std::panic::catch_unwind(|| om_box::run_args(&args)) {
        Ok(code) => code,
        Err(_) => 70,
    }
}
