//! The supervisor: every process of the program is traced; each watched syscall is judged on the
//! real path it would touch (cwd, dirfd and symbolic links resolved) and refused with EPERM when it
//! would wipe or rewrite the OS, a partition or the boot chain.

use crate::guard::{self, Kind, Level, Rules};
use crate::mounts;
use crate::policy::{self, Policy, Zone};
use crate::regs::Regs;
use crate::seccomp;
use crate::sys_tables::Sys;
use std::cell::RefCell;
use std::collections::{HashMap, HashSet};
use std::ffi::CString;
use std::io::Write;
use std::os::unix::fs::FileTypeExt;

const PTRACE_EVENT_FORK: i32 = 1;
const PTRACE_EVENT_VFORK: i32 = 2;
const PTRACE_EVENT_CLONE: i32 = 3;
const PTRACE_EVENT_EXEC: i32 = 4;
const PTRACE_EVENT_SECCOMP: i32 = 7;
const PTRACE_O_TRACESYSGOOD: i32 = 1;
const PTRACE_O_TRACEFORK: i32 = 2;
const PTRACE_O_TRACEVFORK: i32 = 4;
const PTRACE_O_TRACECLONE: i32 = 8;
const PTRACE_O_TRACEEXEC: i32 = 0x10;
const PTRACE_O_TRACESECCOMP: i32 = 0x80;
const PTRACE_O_EXITKILL: i32 = 0x10_0000;
const AT_FDCWD: i32 = -100;
const S_IFMT: u64 = 0o170000;
const S_IFBLK: u64 = 0o060000;
const MS_REMOUNT: u64 = 32;
const MS_BIND: u64 = 4096;
const MS_MOVE: u64 = 8192;
const AT_SYMLINK_FOLLOW: u64 = 0x400;

pub struct Options {
    pub dfroot: bool,
    pub deadman: bool,
    pub log: Option<std::fs::File>,
    pub quiet: bool,
    pub policy: Policy,
    /// The script's own deletion policy, for every file it did not get from the OS (user files).
    pub user: UserPolicy,
    /// OpenManager's command guard folder (CommandGuardServer): asks, and the Activity log.
    pub guard_dir: Option<String>,
    /// Folders the policy leaves alone (the app's private data, temporary folders).
    pub exempt: Vec<String>,
    /// Exact counts of the watched syscalls, rewritten while the program runs.
    pub stats: Option<String>,
    /// A protected run (the one-tap launcher): other apps' data, fileless code, persistence, the OS.
    pub app_guard: bool,
    /// Protected run: no internet sockets at all.
    pub block_net: bool,
    /// Protected run: what happened, one JSON line each, for the app's traffic light.
    pub report: Option<std::fs::File>,
    pub rules: Rules,
    /// OpenManager's uid: its processes' memory is never written.
    pub protect_uid: Option<u32>,
}

#[derive(Clone, Copy, PartialEq, Eq)]
pub enum UserPolicy {
    Off,
    Block,
    Ask,
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Reason {
    Dfroot,
    DeadMan,
    /// Would let the program get around the sentinel (io_uring, ptrace, raw memory writes...).
    Escape,
    /// The script's deletion policy (Block, or Ask and the user said no).
    ScriptPolicy,
    /// A protected run's rules (red findings, or internet blocked by the switch).
    AppGuard,
}

impl Reason {
    fn label(self) -> &'static str {
        match self {
            Reason::Dfroot => "DFRoot",
            Reason::DeadMan => "Dead Man",
            Reason::Escape => "escape",
            Reason::ScriptPolicy => "script policy",
            Reason::AppGuard => "protected run",
        }
    }
}

/// Why a syscall was refused, in plain words (the terminal line) and as a key (the app's text).
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Why {
    Os,
    Boot,
    Disk,
    AppData,
    AppCode,
    Persist,
    Hardlink,
    Fileless,
    Disguise,
    Exfil,
    Escape,
}

impl Why {
    pub fn key(self) -> &'static str {
        match self {
            Why::Os => "os",
            Why::Boot => "boot",
            Why::Disk => "disk",
            Why::AppData => "app_data",
            Why::AppCode => "app_code",
            Why::Persist => "persist",
            Why::Hardlink => "hardlink",
            Why::Fileless => "fileless",
            Why::Disguise => "disguise",
            Why::Exfil => "exfil",
            Why::Escape => "escape",
        }
    }

    pub fn text(self) -> &'static str {
        match self {
            Why::Os => "would delete or change the system",
            Why::Boot => "would damage the boot chain or a partition's data",
            Why::Disk => "writes straight to a disk partition",
            Why::AppData => "would erase an app's private data",
            Why::AppCode => "would remove or change an installed app",
            Why::Persist => "would install something that starts with the phone",
            Why::Hardlink => "hard link to a protected file, a way around the protection",
            Why::Fileless => "runs code hidden in memory (memfd)",
            Why::Disguise => "poses as a kernel thread",
            Why::Exfil => "would send private data it read to the internet",
            Why::Escape => "a way around the protection",
        }
    }
}

/// What a change does to the file that is there now.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
enum Op {
    /// unlink, rmdir, moved away.
    Delete,
    /// Cut shorter (truncate, ftruncate).
    Truncate,
    /// Emptied to be written again (O_TRUNC, cp over it) or replaced by another file (mv -f).
    Overwrite,
    /// Created, written in place, permissions, a new name.
    Change,
}

struct Verdict {
    deny: Option<Reason>,
    why: Option<Why>,
    path: String,
    /// Allowed but worth a line in the log (a change outside the user's storage).
    notable: bool,
}

impl Verdict {
    fn allow(path: String) -> Verdict {
        Verdict { deny: None, why: None, path, notable: false }
    }
}

fn ptrace(req: libc::c_uint, pid: i32, addr: usize, data: usize) -> libc::c_long {
    unsafe { libc::ptrace(req as _, pid, addr as *mut libc::c_void, data as *mut libc::c_void) }
}

/// How long a process that read private data (and its parent) may not go on the internet.
const SECRET_WINDOW: std::time::Duration = std::time::Duration::from_secs(30);

/// The process (thread group) a thread belongs to, and its parent.
fn lineage(pid: i32) -> (i32, i32) {
    let status = std::fs::read_to_string(format!("/proc/{}/status", pid)).unwrap_or_default();
    let field = |name: &str| {
        status.lines().find_map(|l| l.strip_prefix(name)).and_then(|v| v.trim().parse::<i32>().ok()).unwrap_or(0)
    };
    let tgid = field("Tgid:");
    (if tgid > 0 { tgid } else { pid }, field("PPid:"))
}

/// A read that cannot be private data, judged on the name alone (libraries, the OS's files):
/// most of a program's reads, kept off the slow path.
fn quiet_read(path: &str) -> bool {
    const OS: &[&str] = &[
        "/system/", "/apex/", "/vendor/", "/product/", "/odm/", "/system_ext/", "/usr/", "/lib/", "/lib64/",
        "/etc/", "/bin/", "/sbin/", "/sys/",
    ];
    OS.iter().any(|p| path.starts_with(p)) && !path.contains("/..") && !path.contains("/./")
}

/// Size of a regular file (0 for anything else or nothing there).
fn file_size(path: &str) -> u64 {
    std::fs::metadata(path).ok().filter(|m| m.is_file()).map(|m| m.len()).unwrap_or(0)
}

fn parent(path: &str) -> &str {
    path.rfind('/').map_or("", |i| &path[..i])
}

/// The new length of truncate / ftruncate (a 32-bit truncate64 has it in two registers).
fn trunc_length(sys: Sys, r: &Regs) -> u64 {
    let a = |i: usize| r.arg(i);
    match (sys, r.layout) {
        (Sys::Truncate64 | Sys::Ftruncate64, crate::regs::Layout::I386) => a(1) | (a(2) << 32),
        (Sys::Truncate64 | Sys::Ftruncate64, crate::regs::Layout::Arm) => a(2) | (a(3) << 32),
        _ => a(1),
    }
}

fn read_link(path: &str) -> Option<String> {
    std::fs::read_link(path).ok().map(|p| p.to_string_lossy().into_owned())
}

/// A NUL-terminated string from the program's memory.
fn read_string(pid: i32, addr: u64) -> Option<String> {
    if addr == 0 {
        return None;
    }
    use std::os::unix::fs::FileExt;
    let f = std::fs::File::open(format!("/proc/{}/mem", pid)).ok()?;
    let mut out = Vec::new();
    let mut buf = [0u8; 256];
    let mut at = addr;
    while out.len() < 4096 {
        let n = f.read_at(&mut buf, at).ok()?;
        if n == 0 {
            return None;
        }
        if let Some(z) = buf[..n].iter().position(|&b| b == 0) {
            out.extend_from_slice(&buf[..z]);
            return Some(String::from_utf8_lossy(&out).into_owned());
        }
        out.extend_from_slice(&buf[..n]);
        at += n as u64;
    }
    Some(String::from_utf8_lossy(&out).into_owned())
}

fn read_bytes(pid: i32, addr: u64, len: usize) -> Option<Vec<u8>> {
    use std::os::unix::fs::FileExt;
    if addr == 0 {
        return None;
    }
    let f = std::fs::File::open(format!("/proc/{}/mem", pid)).ok()?;
    let mut b = vec![0u8; len];
    let n = f.read_at(&mut b, addr).ok()?;
    b.truncate(n);
    Some(b)
}

fn read_u64(pid: i32, addr: u64) -> Option<u64> {
    use std::os::unix::fs::FileExt;
    let f = std::fs::File::open(format!("/proc/{}/mem", pid)).ok()?;
    let mut b = [0u8; 8];
    f.read_exact_at(&mut b, addr).ok()?;
    Some(u64::from_ne_bytes(b))
}

struct Resolved {
    path: String,
    /// The real place (symbolic links resolved), for the script's deletion policy.
    real: String,
    zone: Zone,
    disk: bool,
    /// The protected name the zone came from (a bind mount), when it is not the path itself.
    via: Option<String>,
}

/// What a syscall would destroy of a file that already exists.
#[derive(Clone, Copy, PartialEq, Eq)]
enum Loss {
    /// unlink / rmdir, or moved out to where the policy does not look.
    Delete,
    /// Emptied or cut (O_TRUNC, truncate) or replaced by a rename.
    Overwrite,
}

const O_TRUNC: u64 = 0o1000;
const RENAME_NOREPLACE: u64 = 1;
const RENAME_EXCHANGE: u64 = 2;
/// Activity log notes a run sends at most (a loop retrying a refusal is told once per path).
const NOTE_LIMIT: usize = 100;

pub struct Tracer {
    opts: Options,
    /// Processes stopped after a refused syscall, waiting for its exit to set EPERM.
    pending_exit: HashMap<i32, u8>,
    known: HashSet<i32>,
    old_kernel: bool,
    /// Ask policy: what the user (or the session) already allowed: exact paths and whole folders.
    allowed: HashSet<String>,
    allowed_under: Vec<String>,
    /// Notes sent to the Activity log (each path once, at most NOTE_LIMIT).
    noted: HashSet<String>,
    counts: HashMap<&'static str, u64>,
    stats_written: std::time::Instant,
    seq: u64,
    /// Messages already shown in the terminal (a program retrying the same thing says it once).
    shown: HashSet<String>,
    /// Stop signals handed to a process: its next stop with that signal is the stop itself.
    injected_stop: HashMap<i32, i32>,
    /// Protected run: it tried to read private data (a later connection is refused) / went online.
    steal_seen: bool,
    net_seen: bool,
    /// Report lines already written (each finding once) and how many of each kind happened.
    reported: HashSet<String>,
    kinds: HashMap<&'static str, u64>,
    /// Bind mounts of the program's mount namespace.
    mounts: RefCell<mounts::Cache>,
    /// Dead Man / DFRoot: private data a process read, by process and by its parent (a pipe's
    /// other end), and when: an internet connection from there soon after is refused.
    secret_reads: HashMap<i32, (String, std::time::Instant)>,
}

/// A protected run's decision on one syscall.
struct Finding {
    kind: Kind,
    deny: bool,
    path: String,
    detail: String,
    /// Settled here (another app's memory a game tool writes): the other rules do not apply.
    settled: bool,
}

impl Finding {
    fn new(kind: Kind, deny: bool, path: String) -> Finding {
        Finding { kind, deny, path, detail: String::new(), settled: false }
    }
}

const REPORT_LIMIT: usize = 400;
const AT_EMPTY_PATH: u64 = 0x1000;

impl Tracer {
    pub fn new(opts: Options) -> Tracer {
        let mut uts: libc::utsname = unsafe { std::mem::zeroed() };
        unsafe { libc::uname(&mut uts) };
        let release: String = uts.release.iter().take_while(|&&c| c != 0).map(|&c| c as u8 as char).collect();
        let mut it = release.split(|c: char| !c.is_ascii_digit()).filter_map(|s| s.parse::<u32>().ok());
        let (major, minor) = (it.next().unwrap_or(0), it.next().unwrap_or(0));
        // Before 4.8 the seccomp stop comes before the syscall-entry stop.
        let old_kernel = (major, minor) < (4, 8);
        Tracer {
            opts,
            pending_exit: HashMap::new(),
            known: HashSet::new(),
            old_kernel,
            shown: HashSet::new(),
            injected_stop: HashMap::new(),
            allowed: HashSet::new(),
            allowed_under: Vec::new(),
            noted: HashSet::new(),
            counts: HashMap::new(),
            stats_written: std::time::Instant::now(),
            seq: 0,
            steal_seen: false,
            net_seen: false,
            reported: HashSet::new(),
            kinds: HashMap::new(),
            mounts: RefCell::new(mounts::Cache::new()),
            secret_reads: HashMap::new(),
        }
    }

    fn resolve(&self, pid: i32, dirfd: u64, path: &str, follow: bool) -> Resolved {
        let dirfd = dirfd as u32 as i32;
        let joined = if path.starts_with('/') {
            path.to_string()
        } else {
            let base = if dirfd == AT_FDCWD {
                read_link(&format!("/proc/{}/cwd", pid))
            } else {
                read_link(&format!("/proc/{}/fd/{}", pid, dirfd))
            };
            match base {
                Some(b) => format!("{}/{}", b, path),
                // Unknown folder: judged by the name alone.
                None => format!("/?/{}", path),
            }
        };
        let lexical = policy::normalize(&joined);
        // The real place: symbolic links in the folders (and the last one when followed).
        let mut real = lexical.clone();
        if follow {
            if let Ok(c) = std::fs::canonicalize(&lexical) {
                real = c.to_string_lossy().into_owned();
            }
        }
        if real == lexical {
            if let Some(slash) = lexical.rfind('/') {
                let (dir, name) = lexical.split_at(slash);
                let dir = if dir.is_empty() { "/" } else { dir };
                if let Ok(c) = std::fs::canonicalize(dir) {
                    real = policy::normalize(&format!("{}{}", c.to_string_lossy(), name));
                }
            }
        }
        let zone = policy::worst(self.opts.policy.classify(&lexical), self.opts.policy.classify(&real));
        let disk = policy::is_disk_path(&lexical) || policy::is_disk_path(&real) ||
            std::fs::metadata(&real).map(|m| m.file_type().is_block_device()).unwrap_or(false);
        let mut r = Resolved {
            path: if real != lexical { format!("{} -> {}", lexical, real) } else { lexical },
            real,
            zone,
            disk,
            via: None,
        };
        self.add_aliases(pid, &mut r);
        r
    }

    /// The same file under a bind mount's other names: the worst zone of them all.
    fn add_aliases(&self, pid: i32, r: &mut Resolved) {
        if !r.real.starts_with('/') || policy::is_volatile(&r.real) {
            return;
        }
        let mut cache = self.mounts.borrow_mut();
        for alias in mounts::aliases(cache.get(pid), &r.real, 8) {
            let z = self.opts.policy.classify(&alias);
            if policy::severity(z) < policy::severity(r.zone) {
                r.zone = z;
                r.via = Some(alias.clone());
            }
            if policy::is_disk_path(&alias) {
                r.disk = true;
            }
        }
    }

    fn fd_path(&self, pid: i32, fd: u64) -> Resolved {
        let fd = fd as u32 as i32;
        let target = read_link(&format!("/proc/{}/fd/{}", pid, fd)).unwrap_or_else(|| format!("fd:{}", fd));
        let zone = if target.starts_with('/') { self.opts.policy.classify(&target) } else { Zone::Other };
        let disk = policy::is_disk_path(&target) ||
            std::fs::metadata(format!("/proc/{}/fd/{}", pid, fd)).map(|m| m.file_type().is_block_device()).unwrap_or(false);
        let mut r = Resolved { real: target.clone(), path: target, zone, disk, via: None };
        self.add_aliases(pid, &mut r);
        r
    }

    /// Why DFRoot / Dead Man refuse `op` on this place, if they do.
    ///
    /// Both: wiping (deleting, cutting, emptying, replacing) the OS, the boot chain, partitions,
    /// installed apps and apps' private data (not their cache); "/" and its folders; persistence
    /// (/data/adb, init scripts). DFRoot also refuses any change to the OS and installed apps; Dead
    /// Man lets an OS file be edited in place (it is about wiping).
    fn guarded(&self, r: &Resolved, op: Op) -> Option<Why> {
        if r.disk {
            return Some(Why::Disk);
        }
        let lexical = r.path.split(" -> ").next().unwrap_or(&r.path);
        if policy::is_volatile(&r.real) && policy::is_volatile(lexical) && r.via.is_none() {
            return None;
        }
        let strict = self.opts.dfroot;
        let wipe = op != Op::Change;
        let place = self.opts.policy.os_name(r.via.as_deref().unwrap_or(&r.real));
        let place = place.as_str();
        let exempt = self.opts.exempt.iter().any(|e| policy::is_under(&r.real, e) || policy::is_under(lexical, e));
        match r.zone {
            Zone::Root | Zone::RootChild => Some(Why::Os),
            Zone::System => {
                if !wipe && policy::is_persist(place) {
                    Some(Why::Persist)
                } else if wipe || strict {
                    Some(Why::Os)
                } else {
                    None
                }
            }
            Zone::BootCritical => {
                // Settings folders of the OS (/data/system, /data/misc...) may be edited in place.
                let settings = ["/data/system", "/data/misc", "/data/vendor", "/data/unencrypted"]
                    .iter()
                    .any(|d| policy::is_under(place, d));
                if !wipe && policy::is_persist(place) {
                    Some(Why::Persist)
                } else if wipe || strict || !settings {
                    Some(Why::Boot)
                } else {
                    None
                }
            }
            Zone::AppCode => if wipe || strict { Some(Why::AppCode) } else { None },
            Zone::AppDataRoot => if wipe && !exempt { Some(Why::AppData) } else { None },
            Zone::AppPrivate => {
                if exempt || policy::is_app_cache(place) {
                    return None;
                }
                match op {
                    Op::Delete | Op::Truncate => Some(Why::AppData),
                    Op::Overwrite if policy::is_database(place) => Some(Why::AppData),
                    _ => None,
                }
            }
            _ => None,
        }
    }

    fn verdict(&self, r: Resolved, op: Op) -> Verdict {
        if matches!(op, Op::Change | Op::Overwrite | Op::Truncate) &&
            (policy::is_process_memory(&r.real) || r.path.split(" -> ").any(policy::is_process_memory))
        {
            return Verdict { deny: Some(Reason::Escape), why: Some(Why::Escape), path: r.path, notable: true };
        }
        let why = self.guarded(&r, op);
        let notable = why.is_some() || !matches!(r.zone, Zone::User | Zone::UserStorageRoot) &&
            !(policy::is_volatile(&r.real) && r.path.starts_with("/dev/"));
        let path = match &r.via {
            Some(v) => format!("{} (= {})", r.path, v),
            None => r.path,
        };
        Verdict { deny: why.map(|_| self.main_reason()), why, path, notable }
    }

    fn delete(&self, r: Resolved) -> Verdict {
        self.verdict(r, Op::Delete)
    }

    /// An open for writing: emptying a file that has data is wiping it.
    fn open_write(&self, r: Resolved, flags: u64) -> Verdict {
        let op = if flags & O_TRUNC != 0 && file_size(&r.real) > 0 { Op::Overwrite } else { Op::Change };
        self.verdict(r, op)
    }

    fn modify(&self, r: Resolved) -> Verdict {
        self.verdict(r, Op::Change)
    }

    fn truncate(&self, r: Resolved, length: u64) -> Verdict {
        let op = if length < file_size(&r.real) { Op::Truncate } else { Op::Change };
        self.verdict(r, op)
    }

    /// The new name of a rename: replacing a file is wiping it, unless it is the same file edited
    /// through a new copy next to it (sed -i, an editor's save).
    fn rename_target(&self, src: &Resolved, dst: Resolved, flags: u64) -> Verdict {
        let exists = std::fs::symlink_metadata(&dst.real).is_ok();
        let op = if !exists || flags & RENAME_NOREPLACE != 0 {
            Op::Change
        } else if flags & RENAME_EXCHANGE != 0 {
            Op::Overwrite
        } else {
            let same_dir = parent(&src.real) == parent(&dst.real);
            if same_dir && file_size(&src.real) > 0 { Op::Change } else { Op::Overwrite }
        };
        self.verdict(dst, op)
    }

    /// A hard link to a file DFRoot / Dead Man would not let be wiped: through the new name it
    /// could be emptied (both names are the same file).
    fn link_source(&self, src: Resolved) -> Verdict {
        let regular = std::fs::metadata(&src.real).map(|m| m.is_file()).unwrap_or(false);
        if regular && self.guarded(&src, Op::Truncate).is_some() {
            return Verdict { deny: Some(self.main_reason()), why: Some(Why::Hardlink), path: src.path, notable: true };
        }
        Verdict::allow(src.path)
    }

    fn main_reason(&self) -> Reason {
        if self.opts.dfroot { Reason::Dfroot } else { Reason::DeadMan }
    }

    /// DFRoot refuses it outright; Dead Man lets it through (it does not wipe anything) but logs it.
    fn dfroot_only(&self, what: String) -> Verdict {
        Verdict {
            deny: if self.opts.dfroot { Some(Reason::Dfroot) } else { None },
            why: if self.opts.dfroot { Some(Why::Os) } else { None },
            path: what,
            notable: true,
        }
    }

    fn judge(&self, pid: i32, sys: Sys, r: &Regs) -> Verdict {
        let a = |i: usize| r.arg(i);
        let s = |i: usize| read_string(pid, a(i)).unwrap_or_default();
        let both = |v1: Verdict, v2: Verdict| -> Verdict {
            if v1.deny.is_some() { v1 } else if v2.deny.is_some() { v2 } else {
                Verdict { deny: None, why: None, notable: v1.notable || v2.notable, path: format!("{} => {}", v1.path, v2.path) }
            }
        };
        let write_open = |flags: u64| flags as u32 & seccomp::WRITE_FLAGS != 0;
        match sys {
            Sys::Unlink | Sys::Rmdir => self.delete(self.resolve(pid, AT_FDCWD as u64, &s(0), false)),
            Sys::Unlinkat => self.delete(self.resolve(pid, a(0), &s(1), false)),
            Sys::Rename | Sys::Renameat | Sys::Renameat2 => {
                let (src, dst, flags) = if sys == Sys::Rename {
                    (self.resolve(pid, AT_FDCWD as u64, &s(0), false), self.resolve(pid, AT_FDCWD as u64, &s(1), false), 0)
                } else {
                    (
                        self.resolve(pid, a(0), &s(1), false),
                        self.resolve(pid, a(2), &s(3), false),
                        if sys == Sys::Renameat2 { a(4) } else { 0 },
                    )
                };
                // Inside an app's folder a new name keeps the data (sed -i, an app's own save).
                let kept = src.zone == Zone::AppPrivate && parent(&src.real) == parent(&dst.real);
                let to = self.rename_target(&src, dst, flags);
                both(if kept { self.modify(src) } else { self.delete(src) }, to)
            }
            Sys::Open => {
                if !write_open(a(1)) { return Verdict::allow(s(0)); }
                self.open_write(self.resolve(pid, AT_FDCWD as u64, &s(0), true), a(1))
            }
            Sys::Creat => self.open_write(self.resolve(pid, AT_FDCWD as u64, &s(0), true), O_TRUNC),
            Sys::Openat => {
                if !write_open(a(2)) { return Verdict::allow(s(1)); }
                self.open_write(self.resolve(pid, a(0), &s(1), true), a(2))
            }
            Sys::Openat2 => {
                let flags = read_u64(pid, a(2)).unwrap_or(u64::MAX);
                if !write_open(flags) { return Verdict::allow(s(1)); }
                self.open_write(self.resolve(pid, a(0), &s(1), true), flags)
            }
            Sys::Truncate | Sys::Truncate64 => {
                self.truncate(self.resolve(pid, AT_FDCWD as u64, &s(0), true), trunc_length(sys, r))
            }
            Sys::Ftruncate | Sys::Ftruncate64 => self.truncate(self.fd_path(pid, a(0)), trunc_length(sys, r)),
            Sys::Chmod | Sys::Chown | Sys::Chown32 | Sys::Setxattr |
            Sys::Removexattr => self.modify(self.resolve(pid, AT_FDCWD as u64, &s(0), true)),
            Sys::Lchown | Sys::Lchown32 | Sys::Lsetxattr | Sys::Lremovexattr =>
                self.modify(self.resolve(pid, AT_FDCWD as u64, &s(0), false)),
            Sys::Fchmod | Sys::Fchown | Sys::Fchown32 | Sys::Fsetxattr |
            Sys::Fremovexattr => self.modify(self.fd_path(pid, a(0))),
            Sys::Fchmodat | Sys::Fchmodat2 | Sys::Fchownat => self.modify(self.resolve(pid, a(0), &s(1), true)),
            Sys::Link => both(
                self.link_source(self.resolve(pid, AT_FDCWD as u64, &s(0), false)),
                self.modify(self.resolve(pid, AT_FDCWD as u64, &s(1), false)),
            ),
            Sys::Symlink => self.modify(self.resolve(pid, AT_FDCWD as u64, &s(1), false)),
            Sys::Linkat => both(
                self.link_source(self.resolve(pid, a(0), &s(1), a(4) & AT_SYMLINK_FOLLOW != 0)),
                self.modify(self.resolve(pid, a(2), &s(3), false)),
            ),
            Sys::Symlinkat => self.modify(self.resolve(pid, a(1), &s(2), false)),
            Sys::Mkdir => self.modify(self.resolve(pid, AT_FDCWD as u64, &s(0), false)),
            Sys::Mkdirat => self.modify(self.resolve(pid, a(0), &s(1), false)),
            Sys::Mknod | Sys::Mknodat => {
                let (dirfd, path, mode) = if sys == Sys::Mknod { (AT_FDCWD as u64, s(0), a(1)) } else { (a(0), s(1), a(2)) };
                let target = self.resolve(pid, dirfd, &path, false);
                if mode & S_IFMT == S_IFBLK {
                    // A new door to a partition, anywhere.
                    return Verdict {
                        deny: Some(self.main_reason()),
                        why: Some(Why::Disk),
                        path: format!("block device {}", target.path),
                        notable: true,
                    };
                }
                self.modify(target)
            }
            Sys::Mount => {
                let source = read_string(pid, a(0)).unwrap_or_default();
                let target = self.resolve(pid, AT_FDCWD as u64, &s(1), true);
                let flags = a(3);
                let what = format!("{} on {}", if source.is_empty() { "-" } else { &source }, target.path);
                self.mounts.borrow_mut().invalidate();
                if self.opts.dfroot {
                    return Verdict { deny: Some(Reason::Dfroot), why: Some(Why::Os), path: what, notable: true };
                }
                // Dead Man: no door from the user's folders into the OS or a partition.
                let src = if source.starts_with('/') { Some(self.resolve(pid, AT_FDCWD as u64, &source, true)) } else { None };
                let src_bad = src.as_ref().map_or(false, |r| r.disk || (flags & (MS_BIND | MS_MOVE) != 0 && policy::is_protected(r.zone)));
                let remount_root = flags & MS_REMOUNT != 0 && target.zone == Zone::Root;
                let bad = src_bad || remount_root;
                Verdict {
                    deny: if bad { Some(Reason::DeadMan) } else { None },
                    why: if bad { Some(if src.map_or(false, |r| r.disk) { Why::Disk } else { Why::Os }) } else { None },
                    path: what,
                    notable: true,
                }
            }
            Sys::Umount | Sys::Umount2 => self.dfroot_only(s(0)),
            Sys::PivotRoot | Sys::Chroot | Sys::Reboot | Sys::InitModule | Sys::FinitModule | Sys::DeleteModule |
            Sys::KexecLoad | Sys::KexecFileLoad | Sys::Swapon | Sys::Swapoff => self.dfroot_only(match sys {
                Sys::PivotRoot | Sys::Chroot | Sys::Swapon | Sys::Swapoff | Sys::DeleteModule => s(0),
                _ => String::new(),
            }),
            Sys::Ioctl => {
                let fd = self.fd_path(pid, a(0));
                if fd.disk {
                    Verdict {
                        deny: Some(self.main_reason()),
                        why: Some(Why::Disk),
                        path: format!("{} ioctl 0x{:x}", fd.path, a(1) as u32),
                        notable: true,
                    }
                } else {
                    Verdict::allow(fd.path)
                }
            }
            // Judged by the protected run's rules only.
            Sys::MemfdCreate | Sys::Execve | Sys::Execveat | Sys::Socket | Sys::Connect | Sys::Prctl |
            Sys::Socketcall => Verdict::allow(String::new()),
            Sys::Ptrace | Sys::ProcessVmWritev | Sys::IoUringSetup | Sys::OpenByHandleAt | Sys::Fsopen |
            Sys::Fsconfig | Sys::Fsmount | Sys::MoveMount | Sys::OpenTree | Sys::MountSetattr => {
                Verdict { deny: Some(Reason::Escape), why: Some(Why::Escape), path: String::new(), notable: true }
            }
        }
    }

    /// Watched by the script's deletion policy: not the kernel's own files, not the guard's folder,
    /// not the folders OpenManager leaves to the program (its private data, temporary folders).
    fn user_scope(&self, path: &str) -> bool {
        if !path.starts_with('/') || policy::is_volatile(path) {
            return false;
        }
        if let Some(g) = &self.opts.guard_dir {
            if policy::is_under(path, g) {
                return false;
            }
        }
        !self.opts.exempt.iter().any(|e| policy::is_under(path, e))
    }

    /// What this syscall would destroy of files that exist now (in the policy's scope).
    fn losses(&self, pid: i32, sys: Sys, r: &Regs) -> Vec<(Loss, String)> {
        let a = |i: usize| r.arg(i);
        let s = |i: usize| read_string(pid, a(i)).unwrap_or_default();
        let exists = |p: &str| std::fs::symlink_metadata(p).is_ok();
        let size = file_size;
        let length = |_first: usize| trunc_length(sys, r);
        let mut out = Vec::new();
        match sys {
            Sys::Unlink | Sys::Rmdir | Sys::Unlinkat => {
                let t = if sys == Sys::Unlinkat {
                    self.resolve(pid, a(0), &s(1), false)
                } else {
                    self.resolve(pid, AT_FDCWD as u64, &s(0), false)
                };
                if exists(&t.real) {
                    out.push((Loss::Delete, t.real));
                }
            }
            Sys::Rename | Sys::Renameat | Sys::Renameat2 => {
                let (src, dst, flags) = if sys == Sys::Rename {
                    (self.resolve(pid, AT_FDCWD as u64, &s(0), false), self.resolve(pid, AT_FDCWD as u64, &s(1), false), 0)
                } else {
                    (
                        self.resolve(pid, a(0), &s(1), false),
                        self.resolve(pid, a(2), &s(3), false),
                        if sys == Sys::Renameat2 { a(4) } else { 0 },
                    )
                };
                if flags & RENAME_EXCHANGE == 0 {
                    if flags & RENAME_NOREPLACE == 0 && dst.real != src.real && exists(&dst.real) {
                        out.push((Loss::Overwrite, dst.real.clone()));
                    }
                    // Moved to where the policy does not look, it could be deleted there.
                    if self.user_scope(&src.real) && !self.user_scope(&dst.real) && exists(&src.real) {
                        out.push((Loss::Delete, src.real));
                    }
                }
            }
            Sys::Open | Sys::Openat | Sys::Openat2 | Sys::Creat => {
                let (dirfd, path, flags) = match sys {
                    Sys::Open => (AT_FDCWD as u64, s(0), a(1)),
                    Sys::Creat => (AT_FDCWD as u64, s(0), O_TRUNC),
                    Sys::Openat => (a(0), s(1), a(2)),
                    _ => (a(0), s(1), read_u64(pid, a(2)).unwrap_or(0)),
                };
                if flags & O_TRUNC != 0 {
                    let t = self.resolve(pid, dirfd, &path, true);
                    if size(&t.real) > 0 {
                        out.push((Loss::Overwrite, t.real));
                    }
                }
            }
            Sys::Truncate | Sys::Truncate64 => {
                let t = self.resolve(pid, AT_FDCWD as u64, &s(0), true);
                if length(1) < size(&t.real) {
                    out.push((Loss::Overwrite, t.real));
                }
            }
            Sys::Ftruncate | Sys::Ftruncate64 => {
                let t = self.fd_path(pid, a(0));
                if length(1) < size(&t.real) {
                    out.push((Loss::Overwrite, t.real));
                }
            }
            _ => {}
        }
        out.retain(|(_, p)| self.user_scope(p));
        out
    }

    /// The script's deletion policy on what this syscall would destroy.
    fn user_verdict(&mut self, pid: i32, sys: Sys, r: &Regs) -> Option<Verdict> {
        if self.opts.user == UserPolicy::Off {
            return None;
        }
        for (loss, path) in self.losses(pid, sys, r) {
            if self.allowed.contains(&path) || self.allowed_under.iter().any(|p| policy::is_under(&path, p)) {
                continue;
            }
            if self.opts.user == UserPolicy::Block {
                self.note(pid, sys, Some(loss), &path, "block-policy");
                return Some(Verdict { deny: Some(Reason::ScriptPolicy), why: None, path, notable: true });
            }
            match self.ask(pid, sys, loss, &path) {
                Some(answer) if answer.starts_with("allow") => {
                    match answer.strip_prefix("allow under ") {
                        Some(dir) => self.allowed_under.push(dir.trim().to_string()),
                        None => {
                            self.allowed.insert(path);
                        }
                    }
                }
                _ => return Some(Verdict { deny: Some(Reason::ScriptPolicy), why: None, path, notable: true }),
            }
        }
        None
    }

    /// Writes a request for OpenManager's command guard (CommandGuardServer, "@om3"): `mode`, the
    /// program's folder, what to show, then a command line with the same meaning for its analysis.
    fn request(&mut self, mode: &str, pid: i32, sys: Sys, loss: Option<Loss>, path: &str) -> Option<String> {
        let dir = self.opts.guard_dir.clone()?;
        self.seq += 1;
        let now = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_millis()).unwrap_or(0);
        let id = format!("s{}_{}_{}", std::process::id(), self.seq, now);
        let cwd = read_link(&format!("/proc/{}/cwd", pid)).unwrap_or_else(|| "/".to_string());
        let cmdline = std::fs::read(format!("/proc/{}/cmdline", pid))
            .map(|b| String::from_utf8_lossy(&b).replace('\0', " ").trim().chars().take(160).collect::<String>())
            .unwrap_or_default();
        let display = format!("{} [{} {}]", if cmdline.is_empty() { "?" } else { &cmdline }, sys.name(), path);
        let is_dir = std::fs::symlink_metadata(path).map(|m| m.is_dir()).unwrap_or(false);
        let argv: Vec<&str> = match loss {
            Some(Loss::Delete) if is_dir => vec!["rmdir", "--", path],
            Some(Loss::Delete) => vec!["rm", "-f", "--", path],
            Some(Loss::Overwrite) => vec!["truncate", "-s", "0", "--", path],
            None => vec![sys.name(), path],
        };
        let mut body = Vec::new();
        for f in ["@om3", mode, &cwd, &display].iter().chain(argv.iter()) {
            body.extend_from_slice(f.as_bytes());
            body.push(0);
        }
        let tmp = format!("{}/.q_{}", dir, id);
        std::fs::write(&tmp, &body).ok()?;
        // Readable by the app when the sentinel runs as root.
        let _ = std::fs::set_permissions(&tmp, std::os::unix::fs::PermissionsExt::from_mode(0o644));
        std::fs::rename(&tmp, format!("{}/req.{}", dir, id)).ok()?;
        Some(id)
    }

    /// For the Activity log (no answer awaited): each path once, at most NOTE_LIMIT a run.
    fn note(&mut self, pid: i32, sys: Sys, loss: Option<Loss>, path: &str, mode: &str) {
        if self.noted.len() >= NOTE_LIMIT || !self.noted.insert(format!("{}:{}", sys.name(), path)) {
            return;
        }
        let _ = self.request(mode, pid, sys, loss, path);
    }

    /// Ask policy: OpenManager asks the user (or answers from what was already allowed).
    /// No answer (OpenManager closed): refused, the script asked for its files to be asked about.
    fn ask(&mut self, pid: i32, sys: Sys, loss: Loss, path: &str) -> Option<String> {
        let dir = self.opts.guard_dir.clone()?;
        let id = self.request("ask", pid, sys, Some(loss), path)?;
        let req = format!("{}/req.{}", dir, id);
        let ans = format!("{}/ans.{}", dir, id);
        let start = std::time::Instant::now();
        loop {
            if let Ok(text) = std::fs::read_to_string(&ans) {
                let _ = std::fs::remove_file(&ans);
                return Some(text.trim().to_string());
            }
            let waited = start.elapsed();
            if (waited.as_secs() >= 3 && std::path::Path::new(&req).exists()) || waited.as_secs() >= 130 {
                let _ = std::fs::remove_file(&req);
                return None;
            }
            std::thread::sleep(std::time::Duration::from_millis(15));
        }
    }

    fn count(&mut self, sys: Sys) {
        *self.counts.entry(sys.name()).or_insert(0) += 1;
        if self.stats_written.elapsed().as_millis() >= 500 {
            self.write_stats();
        }
    }

    /// `{"openat":12,"unlinkat":3}`: exact counts of the watched syscalls so far.
    fn write_stats(&mut self) {
        self.stats_written = std::time::Instant::now();
        let Some(path) = self.opts.stats.clone() else { return };
        let mut names: Vec<_> = self.counts.iter().collect();
        names.sort();
        let body = format!(
            "{{{}}}\n",
            names.iter().map(|(k, v)| format!("\"{}\":{}", k, v)).collect::<Vec<_>>().join(",")
        );
        let tmp = format!("{}.tmp", path);
        if std::fs::write(&tmp, body).is_ok() {
            let _ = std::fs::set_permissions(&tmp, std::os::unix::fs::PermissionsExt::from_mode(0o644));
            let _ = std::fs::rename(&tmp, &path);
        }
    }

    fn report(&mut self, pid: i32, sys: Sys, v: &Verdict) {
        if let Some(reason) = v.deny {
            let why = match v.why {
                Some(w) => format!("{}: {}", reason.label(), w.text()),
                None => reason.label().to_string(),
            };
            let line = if v.path.is_empty() {
                format!("[OpenManager] Blocked {} ({})", sys.name(), why)
            } else {
                format!("[OpenManager] Blocked {} {} ({})", sys.name(), v.path, why)
            };
            if !self.opts.quiet && self.shown.len() < 50 && self.shown.insert(line.clone()) {
                let _ = writeln!(std::io::stderr(), "{}", line);
            }
        }
        if v.deny.is_none() && !v.notable {
            return;
        }
        if let Some(log) = self.opts.log.as_mut() {
            let esc = |t: &str| t.replace('\\', "\\\\").replace('"', "\\\"").replace('\n', "\\n");
            let _ = writeln!(
                log,
                "{{\"pid\":{},\"sys\":\"{}\",\"path\":\"{}\",\"verdict\":\"{}\",\"reason\":\"{}\",\"why\":\"{}\"}}",
                pid,
                sys.name(),
                esc(&v.path),
                if v.deny.is_some() { "deny" } else { "allow" },
                v.deny.map_or("", |r| r.label()),
                v.why.map_or("", |w| w.key())
            );
        }
    }

    /// The places a change syscall touches (both ends of a rename).
    fn changed_paths(&self, pid: i32, sys: Sys, r: &Regs) -> Vec<Resolved> {
        let a = |i: usize| r.arg(i);
        let s = |i: usize| read_string(pid, a(i)).unwrap_or_default();
        let cwd = AT_FDCWD as u64;
        match sys {
            Sys::Unlink | Sys::Rmdir | Sys::Mkdir | Sys::Lchown | Sys::Lchown32 | Sys::Lsetxattr |
            Sys::Lremovexattr | Sys::Mknod => vec![self.resolve(pid, cwd, &s(0), false)],
            Sys::Truncate | Sys::Truncate64 | Sys::Chmod | Sys::Chown | Sys::Chown32 | Sys::Setxattr |
            Sys::Removexattr | Sys::Creat => vec![self.resolve(pid, cwd, &s(0), true)],
            Sys::Unlinkat | Sys::Mkdirat | Sys::Mknodat => vec![self.resolve(pid, a(0), &s(1), false)],
            Sys::Fchmodat | Sys::Fchmodat2 | Sys::Fchownat => vec![self.resolve(pid, a(0), &s(1), true)],
            Sys::Rename | Sys::Link => {
                vec![self.resolve(pid, cwd, &s(0), false), self.resolve(pid, cwd, &s(1), false)]
            }
            Sys::Symlink => vec![self.resolve(pid, cwd, &s(1), false)],
            Sys::Renameat | Sys::Renameat2 | Sys::Linkat => {
                vec![self.resolve(pid, a(0), &s(1), false), self.resolve(pid, a(2), &s(3), false)]
            }
            Sys::Symlinkat => vec![self.resolve(pid, a(1), &s(2), false)],
            Sys::Ftruncate | Sys::Ftruncate64 | Sys::Fchmod | Sys::Fchown | Sys::Fchown32 | Sys::Fsetxattr |
            Sys::Fremovexattr => vec![self.fd_path(pid, a(0))],
            _ => Vec::new(),
        }
    }

    /// The worst thing changing these places would be (red first), if anything.
    fn change_finding(&self, places: &[Resolved]) -> Option<Finding> {
        let mut best: Option<Finding> = None;
        for p in places {
            let lexical = p.path.split(" -> ").next().unwrap_or(&p.path).to_string();
            let kind = self.opts.rules.write_kind(&self.opts.policy, &p.real)
                .or_else(|| self.opts.rules.write_kind(&self.opts.policy, &lexical))
                .or(if p.disk { Some(Kind::System) } else { None });
            if let Some(k) = kind {
                let red = k.level() == Level::Red;
                if best.as_ref().map_or(true, |b| red && !b.deny) {
                    best = Some(Finding::new(k, red, p.path.clone()));
                }
            }
        }
        best
    }

    /// Another process's memory may be written when it is the program's own or an ordinary app's
    /// (a game), never OpenManager's, the sentinel's or a system process's.
    fn memory_target_ok(&self, target: i32) -> bool {
        if self.known.contains(&target) {
            return true;
        }
        if target == std::process::id() as i32 {
            return false;
        }
        let uid = std::fs::read_to_string(format!("/proc/{}/status", target)).ok().and_then(|s| {
            s.lines().find(|l| l.starts_with("Uid:")).and_then(|l| l[4..].split_whitespace().next()?.parse::<u32>().ok())
        });
        match uid {
            Some(u) => u % 100_000 >= 10_000 && Some(u) != self.opts.protect_uid,
            None => false,
        }
    }

    fn memory_finding(&self, target: i32, path: String) -> Finding {
        if self.memory_target_ok(target) {
            let mut f = Finding::new(Kind::Memory, false, path);
            f.detail = format!("pid {}", target);
            f.settled = true;
            f
        } else {
            Finding::new(Kind::Escape, true, path)
        }
    }

    fn connect_finding(&mut self, pid: i32, addr: u64, len: u64, sys: Sys) -> Option<Finding> {
        let bytes = read_bytes(pid, addr, (len as usize).clamp(2, 128))?;
        let (internet, target) = guard::sockaddr(&bytes)?;
        if self.steal_seen {
            return Some(Finding::new(Kind::Exfil, true, target));
        }
        if self.opts.block_net {
            return Some(Finding::new(Kind::NetBlocked, true, target));
        }
        if !internet {
            // Loopback: something on the phone itself.
            let _ = sys;
            return None;
        }
        self.net_seen = true;
        Some(Finding::new(Kind::Net, false, target))
    }

    fn socket_finding(&mut self, domain: u64) -> Option<Finding> {
        let d = domain as u32;
        if d != seccomp::AF_INET && d != seccomp::AF_INET6 {
            return None;
        }
        if self.opts.block_net {
            return Some(Finding::new(Kind::NetBlocked, true, String::new()));
        }
        None
    }

    /// The file an exec runs (a memfd shows as "/memfd:name (deleted)") and the path it was given.
    fn exec_target(&self, pid: i32, sys: Sys, r: &Regs) -> (String, String) {
        let a = |i: usize| r.arg(i);
        let s = |i: usize| read_string(pid, a(i)).unwrap_or_default();
        let (dirfd, path, flags) = if sys == Sys::Execve { (AT_FDCWD as u64, s(0), 0) } else { (a(0), s(1), a(4)) };
        let link = if path.is_empty() && flags & AT_EMPTY_PATH != 0 {
            read_link(&format!("/proc/{}/fd/{}", pid, dirfd as u32 as i32)).unwrap_or_default()
        } else {
            let p = guard::proc_self(&path, pid);
            let fd_link = if p.starts_with("/proc/") && p.contains("/fd/") { read_link(&p) } else { None };
            fd_link.unwrap_or_else(|| self.resolve(pid, dirfd, &p, true).real)
        };
        (link, path)
    }

    /// DFRoot / Dead Man on what a program does besides changing files: code run from memory
    /// (memfd_create + execveat, any language), a kernel thread's name, and private data it read
    /// (other apps' files, passwords, root's data) sent to the internet. None: judged as a change.
    fn watch_judge(&mut self, pid: i32, sys: Sys, r: &Regs) -> Option<Verdict> {
        if self.opts.app_guard || !(self.opts.dfroot || self.opts.deadman) {
            return None;
        }
        let a = |i: usize| r.arg(i);
        let s = |i: usize| read_string(pid, a(i)).unwrap_or_default();
        let deny = |me: &Self, why: Why, path: String| {
            Some(Verdict { deny: Some(me.main_reason()), why: Some(why), path, notable: true })
        };
        match sys {
            Sys::Execve | Sys::Execveat => {
                // Fast: a program on disk by its own name is not one in memory.
                let raw = s(if sys == Sys::Execve { 0 } else { 1 });
                let at_cwd = sys == Sys::Execve || a(0) as u32 as i32 == AT_FDCWD;
                if !raw.is_empty() && (raw.starts_with('/') || at_cwd) && !raw.starts_with("/proc/") &&
                    !raw.starts_with("/dev/")
                {
                    let here = if raw.starts_with('/') { raw.clone() } else { format!("/proc/{}/cwd/{}", pid, raw) };
                    let link = std::fs::symlink_metadata(&here).map(|m| m.file_type().is_symlink()).unwrap_or(true);
                    if !link {
                        return Some(Verdict::allow(String::new()));
                    }
                }
                let (link, path) = self.exec_target(pid, sys, r);
                if guard::is_memfd(&link) {
                    return deny(self, Why::Fileless, if path.is_empty() { link } else { format!("{} ({})", path, link) });
                }
                None
            }
            Sys::Prctl => {
                let name = s(1);
                if a(0) as u32 == seccomp::PR_SET_NAME && guard::disguised_name(&name) {
                    return deny(self, Why::Disguise, name);
                }
                None
            }
            Sys::Open | Sys::Openat | Sys::Openat2 => {
                let (dirfd, path, flags) = match sys {
                    Sys::Open => (AT_FDCWD as u64, s(0), a(1)),
                    Sys::Openat => (a(0), s(1), a(2)),
                    _ => (a(0), s(1), read_u64(pid, a(2)).unwrap_or(u64::MAX)),
                };
                if flags as u32 & seccomp::WRITE_FLAGS != 0 {
                    return None;
                }
                if quiet_read(&path) {
                    return Some(Verdict::allow(String::new()));
                }
                let t = self.resolve(pid, dirfd, &guard::proc_self(&path, pid), true);
                // Files only: listing /data/data is not reading anyone's data.
                if std::fs::metadata(&t.real).map(|m| m.is_file()).unwrap_or(false) &&
                    self.opts.rules.sensitive_read(&t.real)
                {
                    let now = std::time::Instant::now();
                    self.secret_reads.retain(|_, (_, at)| now.duration_since(*at) < SECRET_WINDOW);
                    let (tgid, ppid) = lineage(pid);
                    for p in [tgid, ppid] {
                        if p > 1 {
                            self.secret_reads.insert(p, (t.real.clone(), now));
                        }
                    }
                }
                // A read: nothing to refuse.
                Some(Verdict::allow(String::new()))
            }
            Sys::Connect | Sys::Socketcall => {
                let (tgid, ppid) = lineage(pid);
                let secret = [tgid, ppid]
                    .iter()
                    .filter_map(|p| self.secret_reads.get(p))
                    .find(|(_, at)| at.elapsed() < SECRET_WINDOW)
                    .map(|(path, _)| path.clone())?;
                let bytes = if sys == Sys::Connect {
                    read_bytes(pid, a(1), (a(2) as usize).clamp(2, 128))?
                } else {
                    if a(0) as u32 != seccomp::SOCKETCALL_CONNECT {
                        return None;
                    }
                    let words = read_bytes(pid, a(1), 12)?;
                    if words.len() < 12 {
                        return None;
                    }
                    let w = |i: usize| u32::from_ne_bytes(words[i * 4..i * 4 + 4].try_into().unwrap()) as u64;
                    read_bytes(pid, w(1), (w(2) as usize).clamp(2, 128))?
                };
                let (internet, target) = guard::sockaddr(&bytes)?;
                if internet {
                    return deny(self, Why::Exfil, format!("{} after reading {}", target, secret));
                }
                None
            }
            _ => None,
        }
    }

    /// A protected run's rules on one syscall: None when it is nothing worth telling.
    fn app_judge(&mut self, pid: i32, sys: Sys, r: &Regs) -> Option<Finding> {
        let a = |i: usize| r.arg(i);
        let s = |i: usize| read_string(pid, a(i)).unwrap_or_default();
        match sys {
            Sys::Open | Sys::Openat | Sys::Openat2 => {
                let (dirfd, path, flags) = match sys {
                    Sys::Open => (AT_FDCWD as u64, s(0), a(1)),
                    Sys::Openat => (a(0), s(1), a(2)),
                    _ => (a(0), s(1), read_u64(pid, a(2)).unwrap_or(u64::MAX)),
                };
                let path = guard::proc_self(&path, pid);
                let t = self.resolve(pid, dirfd, &path, true);
                let lexical = t.path.split(" -> ").next().unwrap_or(&t.path).to_string();
                if flags as u32 & seccomp::WRITE_FLAGS != 0 {
                    if let Some(target) = guard::memory_pid(&lexical, pid).or_else(|| guard::memory_pid(&t.real, pid)) {
                        return Some(self.memory_finding(target, t.path));
                    }
                    return self.change_finding(&[t]);
                }
                if self.opts.rules.sensitive_read(&t.real) || self.opts.rules.sensitive_read(&lexical) {
                    self.steal_seen = true;
                    let mut f = Finding::new(Kind::Steal, true, t.path);
                    if self.net_seen {
                        f.detail = "online".to_string();
                    }
                    return Some(f);
                }
                None
            }
            Sys::MemfdCreate => {
                let mut f = Finding::new(Kind::Memfd, false, String::new());
                f.detail = s(0);
                Some(f)
            }
            Sys::Execve | Sys::Execveat => {
                let (link, path) = self.exec_target(pid, sys, r);
                if guard::is_memfd(&link) {
                    let mut f = Finding::new(Kind::Fileless, true, link);
                    f.detail = path;
                    return Some(f);
                }
                Some(Finding::new(guard::exec_kind(&link), false, link))
            }
            Sys::Prctl => {
                let name = s(1);
                if guard::disguised_name(&name) {
                    return Some(Finding::new(Kind::Disguise, true, name));
                }
                None
            }
            Sys::Socket => self.socket_finding(a(0)),
            Sys::Connect => self.connect_finding(pid, a(1), a(2), sys),
            Sys::Socketcall => {
                // i386: the arguments are 32-bit words in the program's memory.
                let words = read_bytes(pid, a(1), 12)?;
                let w = |i: usize| u32::from_ne_bytes(words[i * 4..i * 4 + 4].try_into().unwrap()) as u64;
                if words.len() < 12 {
                    return None;
                }
                match a(0) as u32 {
                    seccomp::SOCKETCALL_SOCKET => self.socket_finding(w(0)),
                    seccomp::SOCKETCALL_CONNECT => self.connect_finding(pid, w(1), w(2), sys),
                    _ => None,
                }
            }
            Sys::ProcessVmWritev => {
                let target = a(0) as u32 as i32;
                Some(self.memory_finding(target, format!("pid {}", target)))
            }
            Sys::Reboot => Some(Finding::new(Kind::Reboot, true, String::new())),
            Sys::Mount | Sys::Umount | Sys::Umount2 | Sys::PivotRoot | Sys::Chroot | Sys::InitModule |
            Sys::FinitModule | Sys::DeleteModule | Sys::KexecLoad | Sys::KexecFileLoad | Sys::Swapon | Sys::Swapoff |
            Sys::Fsopen | Sys::Fsconfig | Sys::Fsmount | Sys::MoveMount | Sys::OpenTree | Sys::MountSetattr => {
                let what = match sys {
                    Sys::Mount => s(1),
                    Sys::Umount | Sys::Umount2 | Sys::PivotRoot | Sys::Chroot | Sys::Swapon | Sys::Swapoff => s(0),
                    _ => String::new(),
                };
                Some(Finding::new(Kind::System, true, what))
            }
            Sys::Ioctl => {
                // Only the disk requests stop here.
                let fd = self.fd_path(pid, a(0));
                if fd.disk { Some(Finding::new(Kind::System, true, fd.path)) } else { None }
            }
            Sys::Ptrace | Sys::IoUringSetup | Sys::OpenByHandleAt => Some(Finding::new(Kind::Escape, true, String::new())),
            _ => {
                let places = self.changed_paths(pid, sys, r);
                if sys == Sys::Mknod || sys == Sys::Mknodat {
                    let mode = if sys == Sys::Mknod { a(1) } else { a(2) };
                    if mode & S_IFMT == S_IFBLK {
                        return Some(Finding::new(Kind::System, true, places.first().map(|p| p.path.clone()).unwrap_or_default()));
                    }
                }
                self.change_finding(&places)
            }
        }
    }

    /// One report line per distinct finding (and a count of every one) for the app's traffic light.
    fn record(&mut self, pid: i32, sys: Sys, f: &Finding) {
        *self.kinds.entry(f.kind.name()).or_insert(0) += 1;
        let key = format!("{}|{}|{}|{}", f.kind.name(), f.deny, f.path, f.detail);
        if self.reported.len() >= REPORT_LIMIT || !self.reported.insert(key) {
            return;
        }
        let Some(out) = self.opts.report.as_mut() else { return };
        let esc = |t: &str| {
            t.chars().take(300).collect::<String>().replace('\\', "\\\\").replace('"', "\\\"").replace('\n', "\\n")
        };
        let _ = writeln!(
            out,
            "{{\"level\":\"{}\",\"kind\":\"{}\",\"blocked\":{},\"sys\":\"{}\",\"path\":\"{}\",\"detail\":\"{}\",\"pid\":{}}}",
            f.kind.level().name(),
            f.kind.name(),
            f.deny,
            sys.name(),
            esc(&f.path),
            esc(&f.detail),
            pid
        );
    }

    /// The last report line: how many findings of each kind, and the exit code.
    pub fn finish_report(&mut self, exit_code: i32) {
        let mut kinds: Vec<_> = self.kinds.iter().collect();
        kinds.sort();
        let counts = kinds.iter().map(|(k, v)| format!("\"{}\":{}", k, v)).collect::<Vec<_>>().join(",");
        if let Some(out) = self.opts.report.as_mut() {
            let _ = writeln!(out, "{{\"summary\":{{{}}},\"exit\":{}}}", counts, exit_code);
        }
    }

    fn on_seccomp(&mut self, pid: i32) {
        let mut msg: libc::c_ulong = 0;
        ptrace(libc::PTRACE_GETEVENTMSG as _, pid, 0, &mut msg as *mut _ as usize);
        let (_, sys) = seccomp::decode_data(msg as u32);
        let Some(mut regs) = Regs::read(pid) else {
            ptrace(libc::PTRACE_CONT as _, pid, 0, 0);
            return;
        };
        self.count(sys);
        let finding = if self.opts.app_guard { self.app_judge(pid, sys, &regs) } else { None };
        if let Some(f) = &finding {
            self.record(pid, sys, f);
        }
        let watched = if finding.is_none() { self.watch_judge(pid, sys, &regs) } else { None };
        let mut verdict = match &finding {
            Some(f) if f.deny => Verdict { deny: Some(Reason::AppGuard), why: None, path: f.path.clone(), notable: true },
            Some(f) if f.settled => Verdict { deny: None, why: None, path: f.path.clone(), notable: true },
            _ => match watched {
                Some(v) => v,
                None => self.judge(pid, sys, &regs),
            },
        };
        if self.opts.app_guard && matches!(verdict.deny, Some(Reason::Escape)) && finding.is_none() {
            self.record(pid, sys, &Finding::new(Kind::Escape, true, verdict.path.clone()));
        }
        // Without DFRoot / Dead Man only the ways around the sentinel are refused here.
        if !self.opts.dfroot && !self.opts.deadman && matches!(verdict.deny, Some(Reason::Dfroot | Reason::DeadMan)) {
            verdict.deny = None;
        }
        if verdict.deny.is_none() {
            if let Some(v) = self.user_verdict(pid, sys, &regs) {
                verdict = v;
            }
        } else if let Some(reason) = verdict.deny {
            let mode = match reason {
                Reason::Dfroot => "block-dfroot",
                Reason::DeadMan => "block-deadman",
                _ => "block-escape",
            };
            // "block-deadman:app_data": the app tells why in the user's language.
            let mode = match verdict.why {
                Some(w) => format!("{}:{}", mode, w.key()),
                None => mode.to_string(),
            };
            // A protected run's findings go to its own report (the traffic light), not the guard log.
            if reason != Reason::AppGuard {
                let shown = verdict.path.split(" (= ").next().unwrap_or("");
                let path = shown.rsplit(" -> ").next().unwrap_or("").to_string();
                self.note(pid, sys, None, &path, &mode);
            }
        }
        self.report(pid, sys, &verdict);
        if verdict.deny.is_some() {
            regs.neutralize(pid);
            // Old kernels stop once more at the syscall entry before the exit.
            self.pending_exit.insert(pid, if self.old_kernel { 2 } else { 1 });
            ptrace(libc::PTRACE_SYSCALL as _, pid, 0, 0);
        } else {
            ptrace(libc::PTRACE_CONT as _, pid, 0, 0);
        }
    }

    fn on_syscall_stop(&mut self, pid: i32) {
        let Some(left) = self.pending_exit.get_mut(&pid) else {
            ptrace(libc::PTRACE_CONT as _, pid, 0, 0);
            return;
        };
        *left -= 1;
        if *left > 0 {
            ptrace(libc::PTRACE_SYSCALL as _, pid, 0, 0);
            return;
        }
        self.pending_exit.remove(&pid);
        if let Some(mut regs) = Regs::read(pid) {
            regs.set_error(pid, libc::EPERM);
        }
        ptrace(libc::PTRACE_CONT as _, pid, 0, 0);
    }

    /// Runs argv under supervision; returns its exit code.
    pub fn run(&mut self, argv: &[String]) -> i32 {
        // DFRoot and Dead Man also watch execs, process names, reads and connections (see watch_judge).
        let watch = !self.opts.app_guard && (self.opts.dfroot || self.opts.deadman);
        let filter = seccomp::build(seccomp::Mode { app_guard: self.opts.app_guard, watch });
        let cargs: Vec<CString> = argv.iter().map(|a| CString::new(a.as_str()).unwrap_or_default()).collect();
        let mut ptrs: Vec<*const libc::c_char> = cargs.iter().map(|c| c.as_ptr()).collect();
        ptrs.push(std::ptr::null());
        let child = unsafe { libc::fork() };
        if child < 0 {
            eprintln!("[OpenManager] sentinel: fork failed");
            return 126;
        }
        if child == 0 {
            unsafe {
                libc::prctl(libc::PR_SET_PDEATHSIG, libc::SIGKILL);
                if ptrace(libc::PTRACE_TRACEME as _, 0, 0, 0) != 0 {
                    // Tracing not allowed here (SELinux, or already traced): run it under the shell
                    // guard alone rather than not at all.
                    let _ = writeln!(
                        std::io::stderr(),
                        "[OpenManager] sentinel unavailable ({}): running with the command guard only.",
                        std::io::Error::last_os_error()
                    );
                    libc::execvp(ptrs[0], ptrs.as_ptr());
                    libc::_exit(127);
                }
                libc::raise(libc::SIGSTOP);
                if let Err(e) = seccomp::install(&filter) {
                    // A kernel without seccomp filters (some Android 6/7 phones): the script runs as
                    // before, with the command guard and the seatbelt, instead of not running at all.
                    let _ = writeln!(
                        std::io::stderr(),
                        "[OpenManager] sentinel unavailable on this kernel ({}): running with the command guard only.",
                        e
                    );
                }
                libc::execvp(ptrs[0], ptrs.as_ptr());
                let _ = writeln!(std::io::stderr(), "[OpenManager] {}: {}", argv[0], std::io::Error::last_os_error());
                libc::_exit(127);
            }
        }
        // Ctrl+C and the like are for the program; the sentinel stays to the end.
        unsafe {
            libc::signal(libc::SIGINT, libc::SIG_IGN);
            libc::signal(libc::SIGQUIT, libc::SIG_IGN);
            libc::signal(libc::SIGTSTP, libc::SIG_IGN);
            // Closing the terminal tab hangs up the sentinel, often the leader of the root
            // shell's session: the kernel tells only it, so it must pass the hang-up on (as a
            // shell does to its jobs), or background jobs would live on after the tab is gone.
            let mut sa: libc::sigaction = std::mem::zeroed();
            sa.sa_sigaction = on_hangup as extern "C" fn(libc::c_int) as usize;
            libc::sigemptyset(&mut sa.sa_mask);
            sa.sa_flags = 0; // no SA_RESTART: waitpid comes back with EINTR
            libc::sigaction(libc::SIGHUP, &sa, std::ptr::null_mut());
        }
        let mut status = 0;
        unsafe { libc::waitpid(child, &mut status, libc::__WALL) };
        if libc::WIFEXITED(status) {
            // It ran without the sentinel (see above) and has finished.
            return libc::WEXITSTATUS(status);
        }
        if libc::WIFSIGNALED(status) {
            return 128 + libc::WTERMSIG(status);
        }
        if !libc::WIFSTOPPED(status) {
            return 126;
        }
        let opts = PTRACE_O_EXITKILL | PTRACE_O_TRACESECCOMP | PTRACE_O_TRACEFORK | PTRACE_O_TRACEVFORK |
            PTRACE_O_TRACECLONE | PTRACE_O_TRACEEXEC | PTRACE_O_TRACESYSGOOD;
        ptrace(libc::PTRACE_SETOPTIONS as _, child, 0, opts as usize);
        self.known.insert(child);
        ptrace(libc::PTRACE_CONT as _, child, 0, 0);

        let mut exit_code = 0;
        loop {
            let mut st = 0;
            if HANGUP.swap(false, std::sync::atomic::Ordering::SeqCst) {
                self.hang_up();
            }
            let pid = unsafe { libc::waitpid(-1, &mut st, libc::__WALL) };
            if HANGUP.swap(false, std::sync::atomic::Ordering::SeqCst) {
                self.hang_up();
            }
            if pid < 0 {
                if std::io::Error::last_os_error().raw_os_error() == Some(libc::EINTR) {
                    continue;
                }
                break; // ECHILD: everyone is gone.
            }
            if libc::WIFEXITED(st) || libc::WIFSIGNALED(st) {
                if pid == child {
                    exit_code = if libc::WIFEXITED(st) { libc::WEXITSTATUS(st) } else { 128 + libc::WTERMSIG(st) };
                }
                self.known.remove(&pid);
                self.pending_exit.remove(&pid);
                self.injected_stop.remove(&pid);
                continue;
            }
            if !libc::WIFSTOPPED(st) {
                continue;
            }
            let sig = libc::WSTOPSIG(st);
            let event = (st >> 16) & 0xff;
            if sig == libc::SIGTRAP | 0x80 {
                self.on_syscall_stop(pid);
            } else if sig == libc::SIGTRAP && event == PTRACE_EVENT_SECCOMP {
                self.on_seccomp(pid);
            } else if sig == libc::SIGTRAP &&
                (event == PTRACE_EVENT_FORK || event == PTRACE_EVENT_VFORK || event == PTRACE_EVENT_CLONE ||
                    event == PTRACE_EVENT_EXEC)
            {
                ptrace(libc::PTRACE_CONT as _, pid, 0, 0);
            } else if sig == libc::SIGSTOP && self.known.insert(pid) {
                // A new process starts stopped: let it go without that SIGSTOP.
                ptrace(libc::PTRACE_CONT as _, pid, 0, 0);
            } else if matches!(sig, libc::SIGSTOP | libc::SIGTSTP | libc::SIGTTIN | libc::SIGTTOU) {
                if self.injected_stop.remove(&pid) == Some(sig) {
                    // The group stop that follows: going on (never handing the signal again).
                    ptrace(libc::PTRACE_CONT as _, pid, 0, 0);
                } else {
                    self.injected_stop.insert(pid, sig);
                    ptrace(libc::PTRACE_CONT as _, pid, 0, sig as usize);
                }
            } else {
                // A real signal for the program.
                ptrace(libc::PTRACE_CONT as _, pid, 0, sig as usize);
            }
        }
        self.write_stats();
        exit_code
    }

    /** SIGHUP and SIGCONT to every traced process: what a shell does to its jobs on hang-up. */
    fn hang_up(&self) {
        for &pid in &self.known {
            unsafe {
                libc::kill(pid, libc::SIGHUP);
                libc::kill(pid, libc::SIGCONT);
            }
        }
    }
}

static HANGUP: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(false);

extern "C" fn on_hangup(_: libc::c_int) {
    HANGUP.store(true, std::sync::atomic::Ordering::SeqCst);
}
