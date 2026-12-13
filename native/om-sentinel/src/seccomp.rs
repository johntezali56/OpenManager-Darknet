//! The seccomp filter: only the watched syscalls stop the program (opens only when they write,
//! ioctl only for the disk requests); everything else runs at full speed.
//!
//! A protected run (--app-guard) also stops on every open (reads of other apps' data), exec,
//! memfd_create, prctl(PR_SET_NAME), and on internet sockets and connects. What graphics and games
//! use every frame (ioctl, futex, clock_gettime, epoll, read/write, mmap) never stops.

use crate::sys_tables::{self, Sys};

pub const AUDIT_ARCH_X86_64: u32 = 0xC000_003E;
pub const AUDIT_ARCH_I386: u32 = 0x4000_0003;
pub const AUDIT_ARCH_AARCH64: u32 = 0xC000_00B7;
pub const AUDIT_ARCH_ARM: u32 = 0x4000_0028;

const RET_KILL: u32 = 0x0000_0000;
const RET_TRACE: u32 = 0x7ff0_0000;
const RET_ALLOW: u32 = 0x7fff_0000;

/// O_WRONLY | O_RDWR | O_CREAT | O_TRUNC (same values on x86 and ARM).
pub const WRITE_FLAGS: u32 = 0o1 | 0o2 | 0o100 | 0o1000;

/// BLKROSET, BLKPG, BLKDISCARD, BLKSECDISCARD, BLKZEROOUT, MMC_IOC_CMD, MMC_IOC_MULTI_CMD, SG_IO.
pub const DISK_IOCTLS: &[u32] = &[0x125d, 0x1269, 0x1277, 0x127d, 0x127f, 0xc048_b300, 0xc008_b301, 0x2285];

pub const AF_INET: u32 = 2;
pub const AF_INET6: u32 = 10;
pub const PR_SET_NAME: u32 = 15;
/// socketcall (i386) numbers: SYS_SOCKET, SYS_CONNECT.
pub const SOCKETCALL_SOCKET: u32 = 1;
pub const SOCKETCALL_CONNECT: u32 = 3;

/// What the filter stops on.
#[derive(Clone, Copy, Default)]
pub struct Mode {
    /// A protected run: reads, execs, memfd, process names and the network too.
    pub app_guard: bool,
    /// DFRoot / Dead Man: also execs, process names, connects and reads of files (not of folders).
    pub watch: bool,
}

/// Also watched by DFRoot / Dead Man (memfd exec, kernel thread names, data sent out).
pub fn watched(sys: Sys) -> bool {
    matches!(sys, Sys::Execve | Sys::Execveat | Sys::Connect | Sys::Prctl | Sys::Socketcall)
}

/// O_DIRECTORY | O_PATH: listing a folder or a handle with no data, never a read of a file.
fn no_data_flags(audit: u32) -> u32 {
    let o_path = 0o10000000;
    if audit == AUDIT_ARCH_X86_64 || audit == AUDIT_ARCH_I386 { 0o200000 | o_path } else { 0o40000 | o_path }
}

/// Watched only in a protected run.
pub fn app_only(sys: Sys) -> bool {
    matches!(
        sys,
        Sys::MemfdCreate | Sys::Execve | Sys::Execveat | Sys::Socket | Sys::Connect | Sys::Prctl | Sys::Socketcall
    )
}

#[derive(Clone, Copy)]
pub struct Arch {
    pub audit: u32,
    pub table: &'static [(u32, Sys)],
}

/// This build's architecture first, then the 32-bit one its kernel also runs.
pub fn arches() -> Vec<Arch> {
    let x86_64 = Arch { audit: AUDIT_ARCH_X86_64, table: sys_tables::X86_64 };
    let i386 = Arch { audit: AUDIT_ARCH_I386, table: sys_tables::I386 };
    let aarch64 = Arch { audit: AUDIT_ARCH_AARCH64, table: sys_tables::AARCH64 };
    let arm = Arch { audit: AUDIT_ARCH_ARM, table: sys_tables::ARM };
    if cfg!(target_arch = "x86_64") {
        vec![x86_64, i386]
    } else if cfg!(target_arch = "x86") {
        vec![i386]
    } else if cfg!(target_arch = "aarch64") {
        vec![aarch64, arm]
    } else {
        vec![arm]
    }
}

/// RET_DATA of a trap: which architecture and which syscall.
pub fn trace_data(arch_index: usize, sys: Sys) -> u32 {
    ((arch_index as u32) << 8) | sys as u32
}

pub fn decode_data(data: u32) -> (usize, Sys) {
    (((data >> 8) & 0xff) as usize, sys_tables::ALL[(data & 0xff) as usize])
}

// Classic BPF with labels, resolved at the end.
#[derive(Clone, Copy)]
enum Target {
    Next,
    Label(usize),
}

enum Insn {
    Ld(u32),
    Jeq(u32, Target, Target),
    Jset(u32, Target, Target),
    Jge(u32, Target, Target),
    /// Unconditional, 32-bit offset.
    Ja(Target),
    Ret(u32),
    Label(usize),
}

const OFF_NR: u32 = 0;
const OFF_ARCH: u32 = 4;
fn off_arg(i: u32) -> u32 {
    16 + 8 * i
}

/// Traces the syscall only when its first argument is one of `values`.
fn on_arg0(prog: &mut Vec<Insn>, hit: usize, values: &[u32], trace: u32) {
    prog.push(Insn::Ld(off_arg(0)));
    for v in values {
        prog.push(Insn::Jeq(*v, Target::Label(hit), Target::Next));
    }
    prog.push(Insn::Ret(RET_ALLOW));
    prog.push(Insn::Label(hit));
    prog.push(Insn::Ret(trace));
}

pub fn build(mode: Mode) -> Vec<libc::sock_filter> {
    let arches = arches();
    let mut prog: Vec<Insn> = Vec::new();
    let mut labels = 0usize;
    let mut new_label = || {
        labels += 1;
        labels - 1
    };
    let section: Vec<usize> = arches.iter().map(|_| new_label()).collect();

    prog.push(Insn::Ld(OFF_ARCH));
    for (i, a) in arches.iter().enumerate() {
        let skip = new_label();
        prog.push(Insn::Jeq(a.audit, Target::Next, Target::Label(skip)));
        prog.push(Insn::Ja(Target::Label(section[i])));
        prog.push(Insn::Label(skip));
    }
    prog.push(Insn::Ret(RET_KILL));

    for (i, a) in arches.iter().enumerate() {
        prog.push(Insn::Label(section[i]));
        prog.push(Insn::Ld(OFF_NR));
        if a.audit == AUDIT_ARCH_X86_64 {
            // x32 syscalls (nr | 0x40000000) would slip past the 64-bit numbers.
            let ok = new_label();
            prog.push(Insn::Jge(0x4000_0000, Target::Next, Target::Label(ok)));
            prog.push(Insn::Ret(RET_KILL));
            prog.push(Insn::Label(ok));
        }
        let table: Vec<(u32, Sys)> =
            a.table.iter().copied().filter(|(_, s)| mode.app_guard || !app_only(*s) || mode.watch && watched(*s)).collect();
        let blocks: Vec<usize> = table.iter().map(|_| new_label()).collect();
        for (k, (nr, _)) in table.iter().enumerate() {
            prog.push(Insn::Jeq(*nr, Target::Label(blocks[k]), Target::Next));
        }
        prog.push(Insn::Ret(RET_ALLOW));
        for (k, (_, sys)) in table.iter().enumerate() {
            prog.push(Insn::Label(blocks[k]));
            let trace = RET_TRACE | trace_data(i, *sys);
            match sys {
                // A protected run judges every open (reading another app's data counts too).
                Sys::Openat | Sys::Open if mode.app_guard => prog.push(Insn::Ret(trace)),
                Sys::Socket => on_arg0(&mut prog, new_label(), &[AF_INET, AF_INET6], trace),
                Sys::Socketcall if !mode.app_guard => on_arg0(&mut prog, new_label(), &[SOCKETCALL_CONNECT], trace),
                Sys::Socketcall => on_arg0(&mut prog, new_label(), &[SOCKETCALL_SOCKET, SOCKETCALL_CONNECT], trace),
                // DFRoot / Dead Man: writes, and reads of files (what a program could send out).
                Sys::Openat | Sys::Open if mode.watch => {
                    let flags_arg = if *sys == Sys::Openat { 2 } else { 1 };
                    prog.push(Insn::Ld(off_arg(flags_arg)));
                    let read_only = new_label();
                    prog.push(Insn::Jset(WRITE_FLAGS, Target::Next, Target::Label(read_only)));
                    prog.push(Insn::Ret(trace));
                    prog.push(Insn::Label(read_only));
                    let file = new_label();
                    prog.push(Insn::Jset(no_data_flags(a.audit), Target::Next, Target::Label(file)));
                    prog.push(Insn::Ret(RET_ALLOW));
                    prog.push(Insn::Label(file));
                    prog.push(Insn::Ret(trace));
                }
                Sys::Prctl => on_arg0(&mut prog, new_label(), &[PR_SET_NAME], trace),
                Sys::Openat | Sys::Open => {
                    let flags_arg = if *sys == Sys::Openat { 2 } else { 1 };
                    prog.push(Insn::Ld(off_arg(flags_arg)));
                    let read_only = new_label();
                    prog.push(Insn::Jset(WRITE_FLAGS, Target::Next, Target::Label(read_only)));
                    prog.push(Insn::Ret(trace));
                    prog.push(Insn::Label(read_only));
                    prog.push(Insn::Ret(RET_ALLOW));
                }
                Sys::Ioctl => {
                    prog.push(Insn::Ld(off_arg(1)));
                    let hit = new_label();
                    for code in DISK_IOCTLS {
                        prog.push(Insn::Jeq(*code, Target::Label(hit), Target::Next));
                    }
                    prog.push(Insn::Ret(RET_ALLOW));
                    prog.push(Insn::Label(hit));
                    prog.push(Insn::Ret(trace));
                }
                _ => prog.push(Insn::Ret(trace)),
            }
        }
    }

    // Resolve labels into the instruction offsets classic BPF uses.
    let mut pos = vec![0usize; labels];
    let mut n = 0usize;
    for insn in &prog {
        match insn {
            Insn::Label(l) => pos[*l] = n,
            _ => n += 1,
        }
    }
    let mut out = Vec::with_capacity(n);
    let mut here = 0usize;
    let rel = |t: Target, here: usize| -> u8 {
        match t {
            Target::Next => 0,
            Target::Label(l) => {
                let d = pos[l] - here - 1;
                assert!(d <= 255, "seccomp jump too long");
                d as u8
            }
        }
    };
    for insn in &prog {
        let f = match *insn {
            Insn::Label(_) => continue,
            Insn::Ld(k) => libc::sock_filter { code: 0x20, jt: 0, jf: 0, k },
            Insn::Jeq(k, t, f) => libc::sock_filter { code: 0x15, jt: rel(t, here), jf: rel(f, here), k },
            Insn::Jset(k, t, f) => libc::sock_filter { code: 0x45, jt: rel(t, here), jf: rel(f, here), k },
            Insn::Jge(k, t, f) => libc::sock_filter { code: 0x35, jt: rel(t, here), jf: rel(f, here), k },
            Insn::Ja(t) => libc::sock_filter {
                code: 0x05,
                jt: 0,
                jf: 0,
                k: match t {
                    Target::Next => 0,
                    Target::Label(l) => (pos[l] - here - 1) as u32,
                },
            },
            Insn::Ret(k) => libc::sock_filter { code: 0x06, jt: 0, jf: 0, k },
        };
        out.push(f);
        here += 1;
    }
    out
}

/// Installs the filter in this process (inherited by everything it starts).
pub fn install(filter: &[libc::sock_filter]) -> Result<(), String> {
    unsafe {
        if libc::geteuid() != 0 && libc::prctl(libc::PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) != 0 {
            return Err(format!("no_new_privs: {}", std::io::Error::last_os_error()));
        }
        let prog = libc::sock_fprog { len: filter.len() as u16, filter: filter.as_ptr() as *mut _ };
        let r = libc::syscall(libc::SYS_seccomp, 1 /* SECCOMP_SET_MODE_FILTER */, 0, &prog as *const _);
        if r != 0 {
            let r2 = libc::prctl(libc::PR_SET_SECCOMP, 2 /* SECCOMP_MODE_FILTER */, &prog as *const _ as usize, 0, 0);
            if r2 != 0 {
                return Err(format!("seccomp: {}", std::io::Error::last_os_error()));
            }
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn filter_builds_and_round_trips_data() {
        let f = build(Mode::default());
        assert!(f.len() > 50 && f.len() < 4096);
        let g = build(Mode { app_guard: true, watch: false });
        assert!(g.len() > f.len() && g.len() < 4096);
        let w = build(Mode { app_guard: false, watch: true });
        assert!(w.len() > f.len() && w.len() < 4096);
        let (a, s) = decode_data(trace_data(1, Sys::Renameat2));
        assert_eq!((a, s), (1, Sys::Renameat2));
        for (i, s) in sys_tables::ALL.iter().enumerate() {
            assert_eq!(*s as usize, i);
        }
    }
}
