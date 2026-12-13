//! Bind mounts: the same folder seen at another place. `mount --bind /system /data/local/tmp/s`
//! makes /data/local/tmp/s/bin/sh the OS's /system/bin/sh, which no symbolic link resolution
//! shows. From /proc/<pid>/mountinfo every path gets its other names (same device, the folder of
//! the file system it is in), and the worst zone of all of them is the one judged.

use crate::policy;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Mount {
    pub dev: String,
    /// The folder of the file system shown at `point` ("/" for all of it).
    pub root: String,
    pub point: String,
}

/// mountinfo writes spaces, tabs, newlines and backslashes as \040, \011, \012, \134.
fn unescape(s: &str) -> String {
    let b = s.as_bytes();
    let mut out = Vec::with_capacity(b.len());
    let mut i = 0;
    while i < b.len() {
        if b[i] == b'\\' && i + 4 <= b.len() {
            let oct = &b[i + 1..i + 4];
            if oct.iter().all(|c| (b'0'..=b'7').contains(c)) {
                let oct = std::str::from_utf8(oct).unwrap_or("0");
                if let Ok(v) = u8::from_str_radix(oct, 8) {
                    out.push(v);
                    i += 4;
                    continue;
                }
            }
        }
        out.push(b[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

pub fn parse(text: &str) -> Vec<Mount> {
    let mut out = Vec::new();
    for line in text.lines() {
        // id parent major:minor root point options [optional...] - type source superoptions
        let f: Vec<&str> = line.split(' ').collect();
        if f.len() < 5 {
            continue;
        }
        out.push(Mount { dev: f[2].to_string(), root: policy::normalize(&unescape(f[3])), point: policy::normalize(&unescape(f[4])) });
    }
    out
}

fn under(path: &str, dir: &str) -> bool {
    dir == "/" || policy::is_under(path, dir)
}

fn join(base: &str, rest: &str) -> String {
    policy::normalize(&format!("{}/{}", base, rest))
}

fn strip<'a>(path: &'a str, prefix: &str) -> &'a str {
    if prefix == "/" { path } else { &path[prefix.len()..] }
}

/// The other names of `path` (absolute, normalized), at most `limit`, without `path` itself.
pub fn aliases(mounts: &[Mount], path: &str, limit: usize) -> Vec<String> {
    // The mount the path is in: the last one listed at the deepest point (later ones cover earlier).
    let mut here: Option<&Mount> = None;
    for m in mounts {
        if under(path, &m.point) && here.map_or(true, |h| m.point.len() >= h.point.len()) {
            here = Some(m);
        }
    }
    let Some(here) = here else { return Vec::new() };
    // Where the path is inside its file system.
    let inside = join(&here.root, strip(path, &here.point));
    let mut out: Vec<String> = Vec::new();
    for m in mounts {
        if m.dev != here.dev || !under(&inside, &m.root) {
            continue;
        }
        let alias = join(&m.point, strip(&inside, &m.root));
        if alias != path && !out.contains(&alias) {
            out.push(alias);
            if out.len() >= limit {
                break;
            }
        }
    }
    out
}

/// mountinfo of a process, read again at most every second and after the program mounts.
pub struct Cache {
    mounts: Vec<Mount>,
    ns: String,
    read_at: Option<std::time::Instant>,
}

impl Cache {
    pub fn new() -> Cache {
        Cache { mounts: Vec::new(), ns: String::new(), read_at: None }
    }

    pub fn invalidate(&mut self) {
        self.read_at = None;
    }

    pub fn get(&mut self, pid: i32) -> &[Mount] {
        let ns = std::fs::read_link(format!("/proc/{}/ns/mnt", pid)).map(|p| p.to_string_lossy().into_owned()).unwrap_or_default();
        let stale = self.read_at.map_or(true, |t| t.elapsed() >= std::time::Duration::from_secs(1)) || ns != self.ns;
        if stale {
            if let Ok(text) = std::fs::read_to_string(format!("/proc/{}/mountinfo", pid)) {
                self.mounts = parse(&text);
            }
            self.ns = ns;
            self.read_at = Some(std::time::Instant::now());
        }
        &self.mounts
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const ANDROID: &str = "\
1 0 253:0 / / ro,relatime shared:1 - ext4 /dev/block/dm-0 ro
2 1 253:1 / /vendor ro shared:2 - ext4 /dev/block/dm-1 ro
3 1 254:30 / /data rw shared:3 - f2fs /dev/block/dm-30 rw
4 3 254:30 /data /data_mirror/data_ce/null/0 rw - f2fs /dev/block/dm-30 rw
5 3 254:30 /media /mnt/pass_through/0/emulated rw - f2fs /dev/block/dm-30 rw
6 3 253:0 /system /data/local/tmp/sys rw - ext4 /dev/block/dm-0 ro
7 3 253:1 / /data/local/tmp/my\\040vendor rw - ext4 /dev/block/dm-1 ro
8 3 254:30 /adb /data/local/tmp/adb rw - f2fs /dev/block/dm-30 rw
";

    #[test]
    fn binds_show_the_real_place() {
        let m = parse(ANDROID);
        assert_eq!(m[6].point, "/data/local/tmp/my vendor");
        // A bind of /system (a folder of the root file system).
        assert_eq!(aliases(&m, "/data/local/tmp/sys/bin/sh", 8), vec!["/system/bin/sh"]);
        // A whole file system.
        assert_eq!(aliases(&m, "/data/local/tmp/my vendor/etc/fstab.x", 8), vec!["/vendor/etc/fstab.x"]);
        // A folder of /data.
        assert!(aliases(&m, "/data/local/tmp/adb/magisk.db", 8).contains(&"/data/adb/magisk.db".to_string()));
        // The other way round: /data/adb is also seen through the bind.
        assert!(aliases(&m, "/data/adb/magisk.db", 8).contains(&"/data/local/tmp/adb/magisk.db".to_string()));
        // An ordinary file in /data/local/tmp has no OS name.
        assert!(aliases(&m, "/data/local/tmp/x.sh", 8).iter().all(|a| !a.starts_with("/system") && !a.starts_with("/data/adb")));
        // App data seen through the mirror keeps its /data/data name.
        assert!(aliases(&m, "/data_mirror/data_ce/null/0/com.x/f", 8).contains(&"/data/data/com.x/f".to_string()));
    }
}
