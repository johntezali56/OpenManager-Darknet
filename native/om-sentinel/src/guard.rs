//! A protected run (--app-guard): the rules that tell a real attack from a normal program. Each
//! finding has a kind the app turns into plain words and a traffic light (red, yellow, info).
//!
//! Red, refused by default: running code hidden in memory (memfd + exec), posing as a kernel
//! thread, reading or changing other apps' private data (and sending it out), installing itself to
//! start at boot, changing the OS or partitions, turning SELinux off, rebooting, and the ways around
//! the sentinel. Yellow, allowed but told: internet, files changed in the user's storage, another
//! app's memory written (game tools), asking for root. Reads of system libraries, shaders, /proc
//! and the program's own folder are normal and say nothing.

use crate::policy::{self, Policy, Zone};

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Level {
    Red,
    Yellow,
    Info,
}

#[derive(Clone, Copy, PartialEq, Eq, Debug, Hash)]
pub enum Kind {
    /// Code run from memory: an exec of a memfd (memfd_create + execveat / /proc/self/fd/N).
    Fileless,
    /// prctl(PR_SET_NAME) with a kernel thread's name ([kworker...], [kthreadd]...).
    Disguise,
    /// Read another app's private data, root's data (/data/adb), passwords or a raw partition.
    Steal,
    /// Changed another app's private data.
    Tamper,
    /// Internet after trying to read private data: the connection is refused.
    Exfil,
    /// Boot scripts and modules (/data/adb/service.d, post-fs-data.d, modules, init scripts).
    Persist,
    /// The OS, partitions, installed apps, mounts, kernel modules.
    System,
    /// /sys/fs/selinux (setenforce 0 and the like).
    Selinux,
    Reboot,
    /// Ways around the sentinel (ptrace, io_uring, writing a protected process's memory).
    Escape,
    /// Internet (allowed): the address it connected to.
    Net,
    /// Internet refused by the "block internet" switch.
    NetBlocked,
    /// Created, changed or deleted files in the user's storage.
    Storage,
    /// Wrote another app's memory (game tools do).
    Memory,
    /// Ran su.
    Root,
    /// Started a program.
    Exec,
    /// Made a file in memory (normal on its own; graphics use it).
    Memfd,
}

impl Kind {
    pub fn name(self) -> &'static str {
        match self {
            Kind::Fileless => "fileless",
            Kind::Disguise => "disguise",
            Kind::Steal => "steal",
            Kind::Tamper => "tamper",
            Kind::Exfil => "exfil",
            Kind::Persist => "persist",
            Kind::System => "system",
            Kind::Selinux => "selinux",
            Kind::Reboot => "reboot",
            Kind::Escape => "escape",
            Kind::Net => "net",
            Kind::NetBlocked => "net_blocked",
            Kind::Storage => "storage",
            Kind::Memory => "memory",
            Kind::Root => "root",
            Kind::Exec => "exec",
            Kind::Memfd => "memfd",
        }
    }

    pub fn level(self) -> Level {
        match self {
            Kind::Fileless | Kind::Disguise | Kind::Steal | Kind::Tamper | Kind::Exfil | Kind::Persist |
            Kind::System | Kind::Selinux | Kind::Reboot | Kind::Escape => Level::Red,
            Kind::Net | Kind::NetBlocked | Kind::Storage | Kind::Memory | Kind::Root => Level::Yellow,
            Kind::Exec | Kind::Memfd => Level::Info,
        }
    }
}

impl Level {
    pub fn name(self) -> &'static str {
        match self {
            Level::Red => "red",
            Level::Yellow => "yellow",
            Level::Info => "info",
        }
    }
}

/// Root's private data: superuser database, modules, boot scripts.
const ROOT_DATA: &str = "/data/adb";

/// Passwords, accounts, Wi-Fi keys, lock screen: never read by a normal program.
const SECRET_ROOTS: &[&str] = &[
    "/data/system_ce", "/data/system_de", "/data/misc_ce", "/data/misc_de", "/data/misc/keystore",
    "/data/misc/wifi", "/data/misc/apexdata/com.android.wifi", "/data/system/users", "/data/system/sync",
    "/data/system/locksettings.db", "/data/system/gatekeeper.password.key", "/data/system/gatekeeper.pattern.key",
    "/data/system/accounts.db",
];

/// Scripts the OS runs at every start.
const BOOT_SCRIPT_ROOTS: &[&str] = &[
    "/system/etc/init", "/system/etc/init.d", "/vendor/etc/init", "/product/etc/init", "/odm/etc/init",
    "/data/local/userinit.sh", "/data/local/userinit.d",
];

/// Installed apps and their compiled code.
const APP_CODE_ROOTS: &[&str] = &["/data/app", "/data/dalvik-cache", "/data/app-lib", "/data/app-private"];

pub struct Rules {
    /// Folders the program may use freely: its own run folder, OpenManager's private data.
    pub exempt: Vec<String>,
    /// Tests on a desktop: folders standing for another app's private data and for /data/adb.
    pub test_private: Vec<String>,
    pub test_persist: Vec<String>,
}

impl Rules {
    fn exempt(&self, path: &str) -> bool {
        self.exempt.iter().any(|e| policy::is_under(path, e))
    }

    /// Reading this would be stealing (another app's data, root's data, passwords, a partition).
    pub fn sensitive_read(&self, path: &str) -> bool {
        if !path.starts_with('/') || self.exempt(path) {
            return false;
        }
        self.test_private.iter().chain(self.test_persist.iter()).any(|d| policy::is_under(path, d)) ||
            policy::is_under(path, ROOT_DATA) ||
            SECRET_ROOTS.iter().any(|r| policy::is_under(path, r)) ||
            policy::is_app_private(path) ||
            policy::is_disk_path(path)
    }

    /// What changing (writing, deleting, renaming, creating) this path is, if worth telling.
    pub fn write_kind(&self, os: &Policy, path: &str) -> Option<Kind> {
        if !path.starts_with('/') || self.exempt(path) {
            return None;
        }
        if policy::is_under(path, "/sys/fs/selinux") {
            return Some(Kind::Selinux);
        }
        if self.test_persist.iter().any(|d| policy::is_under(path, d)) || policy::is_under(path, ROOT_DATA) ||
            BOOT_SCRIPT_ROOTS.iter().any(|r| policy::is_under(path, r))
        {
            return Some(Kind::Persist);
        }
        if self.test_private.iter().any(|d| policy::is_under(path, d)) || policy::is_app_private(path) {
            return Some(Kind::Tamper);
        }
        if policy::is_disk_path(path) || APP_CODE_ROOTS.iter().any(|r| policy::is_under(path, r)) {
            return Some(Kind::System);
        }
        if policy::is_volatile(path) {
            return None;
        }
        match os.classify(path) {
            Zone::Root | Zone::RootChild | Zone::System | Zone::BootCritical => Some(Kind::System),
            Zone::User | Zone::UserStorageRoot if is_user_storage(path) => Some(Kind::Storage),
            _ => None,
        }
    }
}

/// The user's files (not /data/local/tmp, a shell folder).
fn is_user_storage(path: &str) -> bool {
    ["/sdcard", "/storage", "/data/media", "/mnt/sdcard", "/mnt/user"].iter().any(|r| policy::is_under(path, r))
}

/// A kernel thread's name: what `ps` shows in brackets ([kworker/0:1H], [kthreadd], [ksoftirqd/0]).
pub fn disguised_name(name: &str) -> bool {
    let n = name.trim().trim_start_matches('[').to_ascii_lowercase();
    ["kworker", "kthread", "ksoftirqd", "migration/", "rcu_sched", "kswapd"].iter().any(|k| n.starts_with(k))
}

/// The target of an exec is a file in memory (readlink of /proc/<pid>/fd/N: "/memfd:name (deleted)").
pub fn is_memfd(link: &str) -> bool {
    link.starts_with("/memfd:")
}

/// `/proc/self/...` and `/proc/thread-self/...` of the program, as seen from the sentinel.
pub fn proc_self(path: &str, pid: i32) -> String {
    if let Some(rest) = path.strip_prefix("/proc/self/") {
        format!("/proc/{}/{}", pid, rest)
    } else if let Some(rest) = path.strip_prefix("/proc/thread-self/") {
        format!("/proc/{}/{}", pid, rest)
    } else {
        path.to_string()
    }
}

/// The process whose memory a /proc/<pid>/mem path is.
pub fn memory_pid(path: &str, own: i32) -> Option<i32> {
    let p: Vec<&str> = path.split('/').collect();
    if p.len() < 4 || p[1] != "proc" || p.last() != Some(&"mem") {
        return None;
    }
    if p[2] == "self" || p[2] == "thread-self" {
        return Some(own);
    }
    p[2].parse().ok()
}

/// A socket address: (internet, "ip:port") for AF_INET / AF_INET6, None for local sockets.
pub fn sockaddr(b: &[u8]) -> Option<(bool, String)> {
    if b.len() < 2 {
        return None;
    }
    let family = u16::from_ne_bytes([b[0], b[1]]) as u32;
    if family == crate::seccomp::AF_INET && b.len() >= 8 {
        let port = u16::from_be_bytes([b[2], b[3]]);
        let ip = std::net::Ipv4Addr::new(b[4], b[5], b[6], b[7]);
        return Some((!ip.is_loopback() && !ip.is_unspecified(), format!("{}:{}", ip, port)));
    }
    if family == crate::seccomp::AF_INET6 && b.len() >= 24 {
        let port = u16::from_be_bytes([b[2], b[3]]);
        let mut a = [0u8; 16];
        a.copy_from_slice(&b[8..24]);
        let ip = std::net::Ipv6Addr::from(a);
        let local = ip.is_loopback() || ip.is_unspecified() || ip.to_ipv4_mapped().map_or(false, |v| v.is_loopback());
        return Some((!local, format!("[{}]:{}", ip, port)));
    }
    None
}

/// What ran: `su` asks for root.
pub fn exec_kind(path: &str) -> Kind {
    let name = path.rsplit('/').next().unwrap_or(path);
    if name == "su" || name == "magisk" && path.contains("su") { Kind::Root } else { Kind::Exec }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn rules() -> Rules {
        Rules {
            exempt: vec!["/data/local/tmp/om_run_1".into(), "/data/user/0/com.y.om".into()],
            test_private: vec![],
            test_persist: vec![],
        }
    }

    #[test]
    fn reads_of_other_apps_and_root_data_are_stealing() {
        let r = rules();
        assert!(r.sensitive_read("/data/data/com.whatsapp/databases/msgstore.db"));
        assert!(r.sensitive_read("/data/user/0/org.telegram.messenger/files/cache4.db"));
        assert!(r.sensitive_read("/data/user_de/0/com.android.chrome/x"));
        assert!(r.sensitive_read("/data/adb/magisk.db"));
        assert!(r.sensitive_read("/data/misc/wifi/WifiConfigStore.xml"));
        assert!(r.sensitive_read("/dev/block/by-name/userdata"));
        // Normal reads say nothing.
        for ok in [
            "/system/lib64/libc.so", "/vendor/lib64/egl/libGLESv2_adreno.so", "/proc/1234/maps", "/proc/self/status",
            "/data/local/tmp/om_run_1/libimgui.so", "/data/user/0/com.y.om/files/x", "/sdcard/Download/a.txt",
            "/apex/com.android.runtime/lib64/bionic/libm.so", "/data/data", "/dev/kgsl-3d0", "/data/misc/gpu/x",
        ] {
            assert!(!r.sensitive_read(ok), "{ok}");
        }
    }

    #[test]
    fn writes_are_classified() {
        let r = rules();
        let os = Policy { extra_system: vec![], extra_app_private: vec![] };
        assert_eq!(r.write_kind(&os, "/data/adb/service.d/evil.sh"), Some(Kind::Persist));
        assert_eq!(r.write_kind(&os, "/data/adb/post-fs-data.d/x"), Some(Kind::Persist));
        assert_eq!(r.write_kind(&os, "/data/adb/modules/evil/module.prop"), Some(Kind::Persist));
        assert_eq!(r.write_kind(&os, "/system/etc/init/evil.rc"), Some(Kind::Persist));
        assert_eq!(r.write_kind(&os, "/system/bin/app_process64"), Some(Kind::System));
        assert_eq!(r.write_kind(&os, "/vendor/lib64/x.so"), Some(Kind::System));
        assert_eq!(r.write_kind(&os, "/dev/block/sda"), Some(Kind::System));
        assert_eq!(r.write_kind(&os, "/sys/fs/selinux/enforce"), Some(Kind::Selinux));
        assert_eq!(r.write_kind(&os, "/data/data/com.bank/shared_prefs/a.xml"), Some(Kind::Tamper));
        assert_eq!(r.write_kind(&os, "/data/app/~~x/base.apk"), Some(Kind::System));
        assert_eq!(r.write_kind(&os, "/sdcard/Download/out.txt"), Some(Kind::Storage));
        assert_eq!(r.write_kind(&os, "/storage/emulated/0/x"), Some(Kind::Storage));
        for quiet in ["/data/local/tmp/om_run_1/log.txt", "/dev/null", "/proc/self/comm", "/dev/tty", "/data/local/tmp/x"] {
            assert_eq!(r.write_kind(&os, quiet), None, "{quiet}");
        }
    }

    #[test]
    fn names_memfd_proc_and_sockets() {
        assert!(disguised_name("[kworker/0:1H]") && disguised_name("kworker/u8:2") && disguised_name("[kthreadd]"));
        assert!(!disguised_name("RenderThread") && !disguised_name("imgui-overlay") && !disguised_name("worker"));
        assert!(is_memfd("/memfd:payload (deleted)") && !is_memfd("/data/local/tmp/x"));
        assert_eq!(proc_self("/proc/self/fd/3", 42), "/proc/42/fd/3");
        assert_eq!(memory_pid("/proc/77/mem", 1), Some(77));
        assert_eq!(memory_pid("/proc/self/mem", 9), Some(9));
        assert_eq!(memory_pid("/proc/77/maps", 1), None);
        let mut v4 = vec![2u8, 0, 0x01, 0xbb, 93, 184, 216, 34];
        v4[..2].copy_from_slice(&(2u16).to_ne_bytes());
        assert_eq!(sockaddr(&v4), Some((true, "93.184.216.34:443".to_string())));
        let mut lo = v4.clone();
        lo[4..8].copy_from_slice(&[127, 0, 0, 1]);
        assert_eq!(sockaddr(&lo).map(|s| s.0), Some(false));
        let mut unix = vec![0u8; 10];
        unix[..2].copy_from_slice(&(1u16).to_ne_bytes());
        assert_eq!(sockaddr(&unix), None);
        assert_eq!(exec_kind("/system/bin/su"), Kind::Root);
        assert_eq!(exec_kind("/system/bin/sh"), Kind::Exec);
    }
}
