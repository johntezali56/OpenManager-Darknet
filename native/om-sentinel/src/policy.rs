//! What may happen to a path, with the same zones as CommandGuard.kt (keep both in step).

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Zone {
    Root,
    RootChild,
    System,
    BootCritical,
    UserStorageRoot,
    User,
    /// Inside another app's private data (/data/data/<pkg>/..., /data/user/N/<pkg>/...).
    AppPrivate,
    /// The folders that hold every app's data and each package's own folder (/data/data,
    /// /data/user/0, /data/data/<pkg>): deleting one wipes an app.
    AppDataRoot,
    /// Installed apps (/data/app and its old names).
    AppCode,
    Other,
}

/// Installed apps' code.
pub const APP_CODE_ROOTS: &[&str] = &["/data/app", "/data/app-lib", "/data/app-private", "/data/app-asec"];

/// Root's data and the scripts the OS runs at every start: writing here is persistence.
pub const PERSIST_ROOTS: &[&str] = &[
    "/data/adb", "/system/etc/init", "/system/etc/init.d", "/vendor/etc/init", "/product/etc/init", "/odm/etc/init",
    "/system_ext/etc/init", "/data/local/userinit.sh", "/data/local/userinit.d",
];

const SYSTEM_ROOTS: &[&str] = &[
    "/system", "/system_ext", "/vendor", "/product", "/odm", "/oem", "/apex", "/vendor_dlkm",
    "/odm_dlkm", "/system_dlkm", "/sbin", "/bin", "/etc", "/lib", "/lib64", "/linkerconfig", "/dev",
    "/proc", "/sys", "/acct", "/config", "/postinstall", "/debug_ramdisk",
];

const BOOT_CRITICAL_ROOTS: &[&str] = &[
    "/dev/block", "/data/adb", "/data/system", "/data/system_ce", "/data/system_de", "/data/misc",
    "/data/vendor", "/data/unencrypted", "/metadata", "/persist", "/mnt/vendor/persist", "/efs",
    "/boot", "/recovery", "/cache/recovery",
];

const BOOT_CRITICAL_FILES: &[&str] = &["/init", "/default.prop", "/prop.default", "/init.rc"];

const USER_STORAGE_ROOTS: &[&str] = &[
    "/sdcard", "/storage", "/storage/emulated", "/storage/emulated/0", "/storage/self",
    "/storage/self/primary", "/data/media", "/data/media/0", "/mnt/sdcard", "/mnt/user",
];

const USER_ROOTS: &[&str] = &["/sdcard", "/storage", "/data/media", "/data/local/tmp", "/mnt/sdcard"];

pub fn is_under(path: &str, root: &str) -> bool {
    path == root || (path.len() > root.len() && path.starts_with(root) && path.as_bytes()[root.len()] == b'/')
}

/// Absolute, "." and ".." resolved lexically.
pub fn normalize(path: &str) -> String {
    let mut parts: Vec<&str> = Vec::new();
    for seg in path.split('/') {
        match seg {
            "" | "." => {}
            ".." => {
                parts.pop();
            }
            s => parts.push(s),
        }
    }
    let mut out = String::with_capacity(path.len() + 1);
    for p in &parts {
        out.push('/');
        out.push_str(p);
    }
    if out.is_empty() {
        out.push('/');
    }
    out
}

fn is_sd_card_root(path: &str) -> bool {
    // /storage/XXXX-XXXX
    let Some(rest) = path.strip_prefix("/storage/") else { return false };
    let b = rest.as_bytes();
    b.len() == 9 && b[4] == b'-' && b.iter().enumerate().all(|(i, c)| i == 4 || c.is_ascii_hexdigit())
}

fn is_fstab(path: &str) -> bool {
    let name = path.rsplit('/').next().unwrap_or("");
    if !name.starts_with("fstab.") {
        return false;
    }
    let dir = &path[..path.len() - name.len()];
    dir == "/" || dir == "/system/etc/" || dir == "/vendor/etc/" || dir == "/odm/etc/"
}

pub fn is_app_private(path: &str) -> bool {
    let p: Vec<&str> = path.split('/').collect();
    // ["", "data", "data", pkg, ...] or ["", "data", "user"|"user_de", N, pkg, ...]
    if p.len() >= 4 && p[1] == "data" && p[2] == "data" && !p[3].is_empty() {
        return true;
    }
    p.len() >= 5 && p[1] == "data" && (p[2] == "user" || p[2] == "user_de") &&
        !p[3].is_empty() && p[3].bytes().all(|c| c.is_ascii_digit()) && !p[4].is_empty()
}

/// The package folder of an app's private data path and what is below it:
/// ("/data/data/com.x", "cache/a") for /data/data/com.x/cache/a.
pub fn app_private_split(path: &str) -> Option<(String, String)> {
    let p: Vec<&str> = path.split('/').collect();
    let n = if p.len() >= 4 && p[1] == "data" && p[2] == "data" && !p[3].is_empty() {
        4
    } else if p.len() >= 5 && p[1] == "data" && (p[2] == "user" || p[2] == "user_de") && !p[3].is_empty() &&
        p[3].bytes().all(|c| c.is_ascii_digit()) && !p[4].is_empty()
    {
        5
    } else {
        return None;
    };
    Some((p[..n].join("/"), p[n..].join("/")))
}

/// /data/data, /data/user, /data/user_de, /data/user/N and the package folders themselves.
pub fn is_app_data_root(path: &str) -> bool {
    if matches!(path, "/data/data" | "/data/user" | "/data/user_de") {
        return true;
    }
    let p: Vec<&str> = path.split('/').collect();
    if p.len() == 4 && p[1] == "data" && (p[2] == "user" || p[2] == "user_de") {
        return true;
    }
    app_private_split(path).map_or(false, |(_, rest)| rest.is_empty())
}

/// An app's cache (cache, code_cache): its own app clears it, so may a script.
pub fn is_app_cache(path: &str) -> bool {
    app_private_split(path).map_or(false, |(_, rest)| {
        let first = rest.split('/').next().unwrap_or("");
        first == "cache" || first == "code_cache"
    })
}

/// A database (or its journal): emptying it loses the app's data even when it is rewritten in place.
pub fn is_database(path: &str) -> bool {
    let name = path.rsplit('/').next().unwrap_or("");
    [".db", ".db-wal", ".db-journal", ".db-shm", ".sqlite", ".realm", "-wal", "-journal"].iter().any(|e| name.ends_with(e)) ||
        path.contains("/databases/")
}

pub fn is_persist(path: &str) -> bool {
    PERSIST_ROOTS.iter().any(|r| is_under(path, r))
}

pub struct Policy {
    /// Extra folders treated as the OS (tests on a desktop, where there is no /system to protect).
    pub extra_system: Vec<String>,
    /// Tests on a desktop: folders standing for apps' private data (each child is a package).
    pub extra_app_private: Vec<String>,
}

impl Policy {
    /// The name a test folder stands for (its /system or /data/data path), for the rules that look
    /// at names (boot scripts, caches, databases). The path itself everywhere else.
    pub fn os_name(&self, path: &str) -> String {
        for (roots, real) in [(&self.extra_system, "/system"), (&self.extra_app_private, "/data/data")] {
            if let Some(r) = roots.iter().find(|r| is_under(path, r)) {
                return format!("{}{}", real, &path[r.len()..]);
            }
        }
        path.to_string()
    }

    pub fn classify(&self, path: &str) -> Zone {
        if path == "/" {
            return Zone::Root;
        }
        if self.extra_system.iter().any(|r| is_under(path, r)) {
            return Zone::System;
        }
        for r in &self.extra_app_private {
            if is_under(path, r) {
                let depth = path[r.len()..].matches('/').count();
                return if depth <= 1 { Zone::AppDataRoot } else { Zone::AppPrivate };
            }
        }
        if BOOT_CRITICAL_FILES.contains(&path) || is_fstab(path) ||
            BOOT_CRITICAL_ROOTS.iter().any(|r| is_under(path, r))
        {
            return Zone::BootCritical;
        }
        let my_partition = path.strip_prefix("/my_").map_or(false, |r| {
            r.split('/').next().map_or(false, |s| !s.is_empty() && s.bytes().all(|c| c.is_ascii_lowercase() || c == b'_'))
        });
        if SYSTEM_ROOTS.iter().any(|r| is_under(path, r)) || my_partition {
            return Zone::System;
        }
        if USER_STORAGE_ROOTS.contains(&path) || is_sd_card_root(path) {
            return Zone::UserStorageRoot;
        }
        if USER_ROOTS.iter().any(|r| is_under(path, r)) {
            return Zone::User;
        }
        if is_app_data_root(path) {
            return Zone::AppDataRoot;
        }
        if is_app_private(path) {
            return Zone::AppPrivate;
        }
        if APP_CODE_ROOTS.iter().any(|r| is_under(path, r)) {
            return Zone::AppCode;
        }
        if path.matches('/').count() == 1 {
            return Zone::RootChild;
        }
        Zone::Other
    }
}

pub fn severity(z: Zone) -> u8 {
    match z {
        Zone::Root => 0,
        Zone::BootCritical => 1,
        Zone::System => 2,
        Zone::RootChild => 3,
        Zone::AppCode => 4,
        Zone::AppDataRoot => 5,
        Zone::UserStorageRoot => 6,
        Zone::AppPrivate => 7,
        Zone::User => 8,
        Zone::Other => 9,
    }
}

pub fn worst(a: Zone, b: Zone) -> Zone {
    if severity(a) <= severity(b) { a } else { b }
}

/// Kernel files and character devices (/proc, /sys, /dev/null, a tty...): writing them is how
/// settings are changed, never how the OS or a partition is erased.
pub fn is_volatile(path: &str) -> bool {
    if is_under(path, "/dev/block") {
        return false;
    }
    is_under(path, "/proc") || is_under(path, "/sys") || is_under(path, "/dev")
}

/// /proc/<pid>/mem (or /proc/self/mem): writing it changes another program, the sentinel included.
pub fn is_process_memory(path: &str) -> bool {
    let p: Vec<&str> = path.split('/').collect();
    p.len() == 4 && p[1] == "proc" && (p[3] == "mem") ||
        p.len() == 6 && p[1] == "proc" && p[3] == "task" && p[5] == "mem"
}

/// A disk: block devices and the raw SCSI/MMC doors to them.
pub fn is_disk_path(path: &str) -> bool {
    is_under(path, "/dev/block") || is_under(path, "/dev/bsg") || path.starts_with("/dev/sg") ||
        path.starts_with("/dev/mmcblk") || path.starts_with("/dev/sd") || path.starts_with("/dev/nvme") ||
        path.starts_with("/dev/mtd") || path.starts_with("/dev/dm-") || path.starts_with("/dev/ufs")
}

pub fn is_protected(z: Zone) -> bool {
    matches!(z, Zone::Root | Zone::RootChild | Zone::System | Zone::BootCritical)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn zones_match_command_guard() {
        let p = Policy { extra_system: vec![], extra_app_private: vec![] };
        assert_eq!(p.classify("/"), Zone::Root);
        assert_eq!(p.classify("/system/app/x"), Zone::System);
        assert_eq!(p.classify("/systemx"), Zone::RootChild);
        assert_eq!(p.classify("/dev/block/by-name/boot"), Zone::BootCritical);
        assert_eq!(p.classify("/data/adb/modules"), Zone::BootCritical);
        assert_eq!(p.classify("/sdcard"), Zone::UserStorageRoot);
        assert_eq!(p.classify("/storage/1A2B-3C4D"), Zone::UserStorageRoot);
        assert_eq!(p.classify("/sdcard/Download/system/x"), Zone::User);
        assert_eq!(p.classify("/data/local/tmp/x"), Zone::User);
        assert_eq!(p.classify("/data/data/com.x/cache"), Zone::AppPrivate);
        assert_eq!(p.classify("/data/user/0/com.x/files/a"), Zone::AppPrivate);
        assert_eq!(p.classify("/data"), Zone::RootChild);
        assert_eq!(p.classify("/data/app/x"), Zone::AppCode);
        assert_eq!(p.classify("/data/app"), Zone::AppCode);
        assert_eq!(p.classify("/data/data"), Zone::AppDataRoot);
        assert_eq!(p.classify("/data/data/com.x"), Zone::AppDataRoot);
        assert_eq!(p.classify("/data/user/0"), Zone::AppDataRoot);
        assert_eq!(p.classify("/data/user_de/0/com.x"), Zone::AppDataRoot);
        assert_eq!(p.classify("/data/dalvik-cache/arm64/x"), Zone::Other);
        assert!(is_app_cache("/data/data/com.x/cache/a") && is_app_cache("/data/user/0/com.x/code_cache"));
        assert!(!is_app_cache("/data/data/com.x/files/cache") && !is_app_cache("/sdcard/cache"));
        assert!(is_database("/data/data/com.x/databases/msg") && is_database("/x/a.db-wal") && !is_database("/x/a.xml"));
        assert!(is_persist("/data/adb/service.d/x.sh") && is_persist("/system/etc/init/a.rc") && !is_persist("/data/adbx"));
        let t = Policy { extra_system: vec![], extra_app_private: vec!["/tmp/omapps".into()] };
        assert_eq!(t.classify("/tmp/omapps"), Zone::AppDataRoot);
        assert_eq!(t.classify("/tmp/omapps/com.x"), Zone::AppDataRoot);
        assert_eq!(t.classify("/tmp/omapps/com.x/files/a"), Zone::AppPrivate);
        assert_eq!(p.classify("/my_product/etc"), Zone::System);
        assert_eq!(p.classify("/vendor/etc/fstab.qcom"), Zone::BootCritical);
        assert_eq!(normalize("/sdcard/../../system//bin/./sh"), "/system/bin/sh");
        assert!(is_process_memory("/proc/123/mem"));
        assert!(is_process_memory("/proc/self/task/9/mem"));
        assert!(!is_process_memory("/proc/123/maps"));
        assert!(is_volatile("/dev/null") && is_volatile("/proc/sys/vm/swappiness") && !is_volatile("/dev/block/sda"));
    }
}
