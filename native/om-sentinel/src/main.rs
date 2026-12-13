//! om-sentinel: runs a program (a script's shell, a binary) as OpenManager's root sentinel.
//!
//!   om-sentinel [--dfroot] [--deadman] [--user-policy block|ask] [--guard-dir DIR] [--exempt DIR]...
//!               [--stats FILE] [--log FILE] [--quiet] [--test-system DIR]... -- PROGRAM [ARGS...]
//!
//! With --dfroot, nothing may write a partition, the OS or the boot chain, mount, load kernel code or
//! reboot. With --deadman, nothing may wipe them (deleting OS files, writing partitions). Either way,
//! the ways around the sentinel (io_uring, ptrace, writing another program's memory) are refused.
//! Hiding the command does not help: the kernel tells the sentinel the real syscall and path.
//! With --user-policy, deleting or overwriting any file that already exists (outside --exempt) follows
//! the script's policy: block refuses it, ask lets OpenManager ask (through --guard-dir); both are
//! written to OpenManager's Activity log. It needs no root: a program may trace its own children.
//!
//! With --app-guard (the one-tap protected launcher) the program may not run code hidden in memory,
//! pose as a kernel thread, read or change other apps' private data, install itself to start at
//! boot, change the OS or turn SELinux off; --block-net also refuses internet sockets. Every finding
//! goes to --report FILE (JSON lines) for the app's traffic light.

mod guard;
mod mounts;
mod policy;
mod regs;
mod seccomp;
mod sys_tables;
mod trace;

use std::ffi::CString;

fn usage() -> ! {
    eprintln!("usage: om-sentinel [--dfroot] [--deadman] [--user-policy block|ask] [--guard-dir DIR] [--exempt DIR] [--stats FILE] [--log FILE] [--quiet] [--app-guard [--block-net] [--report FILE] [--protect-uid UID]] -- PROGRAM [ARGS...]");
    std::process::exit(125);
}

fn probe_result(what: &str, r: i32) -> ! {
    let err = std::io::Error::last_os_error();
    println!("probe {} -> {}", what, if r >= 0 { "ok".to_string() } else { format!("error {}", err) });
    std::process::exit(if r >= 0 { 0 } else { 1 });
}

/// memfd_create, this binary copied in, then execveat(fd, "", AT_EMPTY_PATH): code that never
/// touches the disk.
fn probe_memfd_exec() -> ! {
    let me = std::fs::read("/proc/self/exe").unwrap_or_default();
    let name = CString::new("om_probe").unwrap();
    let fd = unsafe { libc::syscall(libc::SYS_memfd_create, name.as_ptr(), 0) } as i32;
    if fd < 0 {
        probe_result("memfd", -1);
    }
    let mut off = 0;
    while off < me.len() {
        let n = unsafe { libc::write(fd, me[off..].as_ptr() as *const _, me.len() - off) };
        if n <= 0 {
            break;
        }
        off += n as usize;
    }
    let empty = CString::new("").unwrap();
    let a0 = CString::new("om_probe").unwrap();
    let a1 = CString::new("--version").unwrap();
    let argv = [a0.as_ptr(), a1.as_ptr(), std::ptr::null()];
    let envp: [*const libc::c_char; 1] = [std::ptr::null()];
    let r = unsafe { libc::syscall(libc::SYS_execveat, fd, empty.as_ptr(), argv.as_ptr(), envp.as_ptr(), 0x1000) } as i32;
    probe_result("memfd-exec", r);
}

fn probe_connect(target: std::net::SocketAddr) -> ! {
    // Non-blocking: the address is told to the sentinel, nothing is waited for.
    let domain = if target.is_ipv4() { libc::AF_INET } else { libc::AF_INET6 };
    let fd = unsafe { libc::socket(domain, libc::SOCK_STREAM | libc::SOCK_NONBLOCK, 0) };
    if fd < 0 {
        probe_result("socket", fd);
    }
    let r = match target {
        std::net::SocketAddr::V4(v4) => {
            let mut a: libc::sockaddr_in = unsafe { std::mem::zeroed() };
            a.sin_family = libc::AF_INET as _;
            a.sin_port = v4.port().to_be();
            a.sin_addr.s_addr = u32::from_ne_bytes(v4.ip().octets());
            unsafe { libc::connect(fd, &a as *const _ as *const libc::sockaddr, std::mem::size_of_val(&a) as libc::socklen_t) }
        }
        std::net::SocketAddr::V6(v6) => {
            let mut a: libc::sockaddr_in6 = unsafe { std::mem::zeroed() };
            a.sin6_family = libc::AF_INET6 as _;
            a.sin6_port = v6.port().to_be();
            a.sin6_addr.s6_addr = v6.ip().octets();
            unsafe { libc::connect(fd, &a as *const _ as *const libc::sockaddr, std::mem::size_of_val(&a) as libc::socklen_t) }
        }
    };
    let in_progress = r < 0 && std::io::Error::last_os_error().raw_os_error() == Some(libc::EINPROGRESS);
    probe_result("connect", if in_progress { 0 } else { r });
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let mut dfroot = false;
    let mut deadman = false;
    let mut quiet = false;
    let mut log_path: Option<String> = None;
    let mut extra_system = Vec::new();
    let mut user = trace::UserPolicy::Off;
    let mut guard_dir: Option<String> = None;
    let mut exempt: Vec<String> = Vec::new();
    let mut stats: Option<String> = None;
    let mut app_guard = false;
    let mut block_net = false;
    let mut report: Option<String> = None;
    let mut protect_uid: Option<u32> = None;
    let mut test_private = Vec::new();
    let mut test_persist = Vec::new();
    let mut extra_app_private = Vec::new();
    let mut i = 1;
    while i < args.len() {
        match args[i].as_str() {
            "--dfroot" => dfroot = true,
            "--deadman" => deadman = true,
            "--quiet" => quiet = true,
            "--app-guard" => app_guard = true,
            "--block-net" => block_net = true,
            "--report" => {
                i += 1;
                report = Some(args.get(i).cloned().unwrap_or_else(|| usage()));
            }
            "--protect-uid" => {
                i += 1;
                protect_uid = Some(args.get(i).and_then(|v| v.parse().ok()).unwrap_or_else(|| usage()));
            }
            "--test-private" | "--test-persist" => {
                let list = if args[i] == "--test-private" { &mut test_private } else { &mut test_persist };
                i += 1;
                list.push(policy::normalize(args.get(i).map(String::as_str).unwrap_or_else(|| usage())));
            }
            "--log" => {
                i += 1;
                log_path = Some(args.get(i).cloned().unwrap_or_else(|| usage()));
            }
            "--user-policy" => {
                i += 1;
                user = match args.get(i).map(String::as_str) {
                    Some("block") => trace::UserPolicy::Block,
                    Some("ask") => trace::UserPolicy::Ask,
                    Some("off") => trace::UserPolicy::Off,
                    _ => usage(),
                };
            }
            "--guard-dir" => {
                i += 1;
                guard_dir = Some(policy::normalize(args.get(i).map(String::as_str).unwrap_or_else(|| usage())));
            }
            "--exempt" => {
                i += 1;
                let dir = policy::normalize(args.get(i).map(String::as_str).unwrap_or_else(|| usage()));
                // Paths are judged once resolved (/data/user/0 is a link to /data/data): the real
                // folder is exempt too.
                if let Ok(real) = std::fs::canonicalize(&dir) {
                    let real = real.to_string_lossy().into_owned();
                    if real != dir {
                        exempt.push(real);
                    }
                }
                exempt.push(dir);
            }
            "--stats" => {
                i += 1;
                stats = Some(args.get(i).cloned().unwrap_or_else(|| usage()));
            }
            "--test-app-data" => {
                i += 1;
                let dir = policy::normalize(args.get(i).map(String::as_str).unwrap_or_else(|| usage()));
                test_private.push(dir.clone());
                extra_app_private.push(dir);
            }
            "--test-system" => {
                i += 1;
                extra_system.push(policy::normalize(args.get(i).map(String::as_str).unwrap_or_else(|| usage())));
            }
            // Tests: one plain syscall from this binary (a 32-bit build checks the compat path).
            "--probe-unlink" | "--probe-write" => {
                let path = CString::new(args.get(i + 1).cloned().unwrap_or_else(|| usage())).unwrap_or_default();
                let r = unsafe {
                    if args[i] == "--probe-unlink" {
                        libc::unlink(path.as_ptr())
                    } else {
                        libc::open(path.as_ptr(), libc::O_WRONLY | libc::O_CREAT | libc::O_TRUNC, 0o644)
                    }
                };
                let err = std::io::Error::last_os_error();
                println!("probe {} -> {}", if r >= 0 { "ok" } else { "error" }, if r >= 0 { String::new() } else { err.to_string() });
                std::process::exit(if r >= 0 { 0 } else { 1 });
            }
            // Tests of a protected run (the real patterns, from native code): code run from memory,
            // a kernel thread's name, a plain read, an internet connection.
            "--probe-memfd-exec" => probe_memfd_exec(),
            "--probe-kworker" => {
                let name = CString::new("[kworker/0:1H]").unwrap();
                let r = unsafe { libc::prctl(libc::PR_SET_NAME, name.as_ptr(), 0, 0, 0) };
                probe_result("kworker", r);
            }
            "--probe-read" => {
                let path = CString::new(args.get(i + 1).cloned().unwrap_or_else(|| usage())).unwrap_or_default();
                let r = unsafe { libc::open(path.as_ptr(), libc::O_RDONLY) };
                probe_result("read", r);
            }
            "--probe-connect" => {
                let target: std::net::SocketAddr = args.get(i + 1).and_then(|a| a.parse().ok()).unwrap_or_else(|| usage());
                probe_connect(target);
            }
            "--version" => {
                println!("om-sentinel {}", env!("CARGO_PKG_VERSION"));
                return;
            }
            "--" => {
                i += 1;
                break;
            }
            _ => break,
        }
        i += 1;
    }
    let program: Vec<String> = args[i.min(args.len())..].to_vec();
    if program.is_empty() {
        usage();
    }
    // Already supervised (a sentinel started inside a protected script): the outer sentinel's
    // filter and tracer stay on every process it starts, so this one just runs the program.
    // TracerPid comes from the kernel; a script cannot fake it.
    let traced = std::fs::read_to_string("/proc/self/status")
        .ok()
        .and_then(|s| s.lines().find(|l| l.starts_with("TracerPid:")).map(|l| l[10..].trim() != "0"))
        .unwrap_or(false);
    let block_net = block_net && app_guard;
    if traced || (!dfroot && !deadman && user == trace::UserPolicy::Off && !app_guard) {
        // Nothing (more) to protect: run it as it is.
        let cargs: Vec<CString> = program.iter().map(|a| CString::new(a.as_str()).unwrap_or_default()).collect();
        let mut ptrs: Vec<*const libc::c_char> = cargs.iter().map(|c| c.as_ptr()).collect();
        ptrs.push(std::ptr::null());
        unsafe { libc::execvp(ptrs[0], ptrs.as_ptr()) };
        eprintln!("[OpenManager] {}: {}", program[0], std::io::Error::last_os_error());
        std::process::exit(127);
    }
    let log = log_path.and_then(|p| std::fs::OpenOptions::new().create(true).append(true).open(p).ok());
    let report = report.and_then(|p| {
        let f = std::fs::File::create(&p).ok()?;
        // Readable by the app when the sentinel runs as root.
        let _ = std::fs::set_permissions(&p, std::os::unix::fs::PermissionsExt::from_mode(0o644));
        Some(f)
    });
    let rules = guard::Rules { exempt: exempt.clone(), test_private, test_persist };
    let mut tracer = trace::Tracer::new(trace::Options {
        dfroot,
        deadman,
        log,
        quiet,
        policy: policy::Policy { extra_system, extra_app_private },
        user,
        guard_dir,
        exempt,
        stats,
        app_guard,
        block_net,
        report,
        rules,
        protect_uid,
    });
    let code = tracer.run(&program);
    tracer.finish_report(code);
    std::process::exit(code);
}
