//! Path safety: anti Zip Slip names, symlink containment, a cache of the directories already
//! made (no repeated stat/mkdir), and files opened without following symlinks.

use std::collections::HashSet;
use std::ffi::{OsStr, OsString};
use std::fs::{self, File, OpenOptions};
use std::io;
use std::os::unix::ffi::{OsStrExt, OsStringExt};
use std::os::unix::fs::OpenOptionsExt;
use std::path::{Component, Path, PathBuf};

/// The relative path an archive entry may be written to, or None when the name is unsafe:
/// absolute ("/etc/x", "C:\x", but not "a:b.txt"), with a ".." component, or with a NUL byte. Backslashes count
/// as separators (archives made on Windows), so "..\..\evil" is refused too. "" and "." parts
/// are dropped; an empty result means the destination itself.
pub fn sanitize(name: &[u8]) -> Option<PathBuf> {
    if name.contains(&0) {
        return None;
    }
    if name.first() == Some(&b'/') || name.first() == Some(&b'\\') {
        return None;
    }
    if name.len() >= 2 && name[1] == b':' && name[0].is_ascii_alphabetic() && matches!(name.get(2), None | Some(b'/' | b'\\')) {
        return None;
    }
    let mut out = PathBuf::new();
    for part in name.split(|&b| b == b'/' || b == b'\\') {
        match part {
            b"" | b"." => continue,
            b".." => return None,
            _ => out.push(OsStr::from_bytes(part)),
        }
    }
    Some(out)
}

/// `name` with the characters FAT refuses (`" * : < > ? |`) as their full-width forms, or None
/// when it has none of them. Android's shared storage and SD cards refuse them, so
/// "notes:2026.txt" cannot be made there. Not "_": "a:b" and "a_b" of one archive must not end in
/// the same file.
fn portable_name(name: &OsStr) -> Option<OsString> {
    let refused = |b: u8| matches!(b, b'"' | b'*' | b':' | b'<' | b'>' | b'?' | b'|');
    let bytes = name.as_bytes();
    if !bytes.iter().any(|&b| refused(b)) {
        return None;
    }
    let mut out = Vec::with_capacity(bytes.len() + 8);
    for &b in bytes {
        if refused(b) {
            // ASCII 0x21..=0x7E have their full-width forms at U+FF01..=U+FF5E, in order.
            let wide = char::from_u32(0xFF01 + (b as u32 - 0x21)).unwrap_or('_');
            out.extend_from_slice(wide.encode_utf8(&mut [0; 4]).as_bytes());
        } else {
            out.push(b);
        }
    }
    Some(OsString::from_vec(out))
}

fn portable_path(path: &Path) -> PathBuf {
    path.components()
        .map(|c| portable_name(c.as_os_str()).unwrap_or_else(|| c.as_os_str().to_os_string()))
        .collect()
}

/// How the storage says no to a name: EPERM from Android's shared storage, EINVAL from
/// vfat/exFAT.
fn is_refused_name(e: &io::Error) -> bool {
    matches!(e.raw_os_error(), Some(libc::EPERM) | Some(libc::EINVAL))
}

/// Whether a symlink at `link` (relative to the destination) pointing at `target` stays inside
/// the destination when read lexically: no absolute target, and ".." never climbs above it.
/// Links through other links are checked again on the real files after extraction
/// ([`escapes_after_creation`]).
pub fn link_target_is_contained(link: &Path, target: &[u8]) -> bool {
    if target.is_empty() || target.contains(&0) || target[0] == b'/' {
        return false;
    }
    let mut depth: Vec<&OsStr> = link
        .parent()
        .map(|p| p.components().filter_map(|c| match c {
            Component::Normal(s) => Some(s),
            _ => None,
        }).collect())
        .unwrap_or_default();
    for part in target.split(|&b| b == b'/') {
        match part {
            b"" | b"." => {}
            b".." => {
                if depth.pop().is_none() {
                    return false;
                }
            }
            p => depth.push(OsStr::from_bytes(p)),
        }
    }
    true
}

/// After all links exist: a link whose real target resolves outside `root` (a chain such as
/// a -> b/.. where b is itself a link) escapes. Dangling links are judged lexically only.
pub fn escapes_after_creation(root_canonical: &Path, link: &Path) -> bool {
    match fs::canonicalize(link) {
        Ok(real) => !real.starts_with(root_canonical),
        Err(_) => false,
    }
}

/// Directories already made or found, relative to the destination root, so each one costs a
/// single mkdir (and a stat only when it already existed).
pub struct DirCache {
    root: PathBuf,
    made: HashSet<PathBuf>,
    /// Whether the storage refuses names such as "a:b"; asked at the first folder with one.
    portable: Option<bool>,
    open: fn(&Path) -> io::Result<File>,
    pub created: u64,
}

impl DirCache {
    pub fn new(root: &Path) -> Self {
        let mut made = HashSet::new();
        made.insert(PathBuf::new());
        DirCache { root: root.to_path_buf(), made, portable: None, open: open_new, created: 0 }
    }

    /// Where `rel` goes: the same path, or its [`portable_path`] where the storage needs it.
    /// Asked with a file: Android may make a folder "a:b" and then refuse every file in it.
    fn real(&mut self, rel: &Path) -> PathBuf {
        if self.portable.is_none() && rel.components().any(|c| portable_name(c.as_os_str()).is_some()) {
            let probe = self.root.join(".om-probe:");
            self.portable = Some(match (self.open)(&probe) {
                Ok(_) => {
                    let _ = fs::remove_file(&probe);
                    false
                }
                Err(e) => is_refused_name(&e),
            });
        }
        if self.portable == Some(true) { portable_path(rel) } else { rel.to_path_buf() }
    }

    pub fn root(&self) -> &Path {
        &self.root
    }

    /// Makes `rel` and its parents. Ok(false) when a part of the path is a symlink or a file
    /// (writing through it could leave the destination): the entry must be skipped.
    pub fn ensure(&mut self, rel: &Path) -> io::Result<bool> {
        if self.made.contains(rel) {
            return Ok(true);
        }
        if let Some(parent) = rel.parent() {
            if !self.ensure(parent)? {
                return Ok(false);
            }
        }
        let real = self.real(rel);
        let full = self.root.join(real);
        match fs::create_dir(&full) {
            Ok(()) => {
                self.created += 1;
            }
            Err(e) if e.kind() == io::ErrorKind::AlreadyExists => {
                let meta = fs::symlink_metadata(&full)?;
                if !meta.file_type().is_dir() {
                    return Ok(false);
                }
            }
            Err(e) => return Err(e),
        }
        self.made.insert(rel.to_path_buf());
        Ok(true)
    }

    pub fn ensure_parent(&mut self, rel: &Path) -> io::Result<bool> {
        match rel.parent() {
            Some(p) => self.ensure(p),
            None => Ok(true),
        }
    }

    pub fn contains(&self, rel: &Path) -> bool {
        self.made.contains(rel)
    }
}

/// Creates (or truncates) a regular file without following a symlink in its last component
/// (a link planted by the archive or already there fails with ELOOP instead of being written
/// through). A name the storage refuses is written with its [`portable_name`] instead of failing
/// the whole extraction; where the storage takes it (ext4, f2fs) it is kept as it is.
pub fn create_file(path: &Path) -> io::Result<File> {
    create_file_with(path, open_truncated)
}

fn create_file_with(path: &Path, open: fn(&Path) -> io::Result<File>) -> io::Result<File> {
    let error = match open(path) {
        Ok(f) => return Ok(f),
        Err(e) => e,
    };
    let (Some(parent), Some(name)) = (path.parent(), path.file_name()) else { return Err(error) };
    // No parent under its own name: DirCache made it under the portable one.
    let parent_renamed = error.kind() == io::ErrorKind::NotFound && !parent.exists();
    if !parent_renamed && !is_refused_name(&error) {
        return Err(error);
    }
    let other = if parent_renamed {
        portable_path(path)
    } else {
        match portable_name(name) {
            Some(n) => parent.join(n),
            None => return Err(error),
        }
    };
    if other == path { Err(error) } else { open(&other) }
}

fn open_new(path: &Path) -> io::Result<File> {
    OpenOptions::new().write(true).create_new(true).custom_flags(libc::O_CLOEXEC).open(path)
}

fn open_truncated(path: &Path) -> io::Result<File> {
    OpenOptions::new()
        .write(true)
        .create(true)
        .truncate(true)
        .custom_flags(libc::O_NOFOLLOW | libc::O_CLOEXEC)
        .mode(0o666)
        .open(path)
}

/// Free bytes for an unprivileged writer on the filesystem holding `path` (or its nearest
/// existing parent).
pub fn free_space(path: &Path) -> io::Result<u64> {
    let mut p = path.to_path_buf();
    while !p.exists() {
        if !p.pop() {
            break;
        }
    }
    let c = std::ffi::CString::new(p.as_os_str().as_bytes())
        .map_err(|_| io::Error::new(io::ErrorKind::InvalidInput, "nul in path"))?;
    let mut st: libc::statvfs = unsafe { std::mem::zeroed() };
    if unsafe { libc::statvfs(c.as_ptr(), &mut st) } != 0 {
        return Err(io::Error::last_os_error());
    }
    Ok(st.f_bavail as u64 * st.f_frsize as u64)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn names() {
        assert_eq!(sanitize(b"a/b.txt"), Some(PathBuf::from("a/b.txt")));
        assert_eq!(sanitize(b"./a//b/"), Some(PathBuf::from("a/b")));
        assert_eq!(sanitize(b"dir\\file"), Some(PathBuf::from("dir/file")));
        assert_eq!(sanitize(b""), Some(PathBuf::new()));
        assert_eq!(sanitize(b"../../evil"), None);
        assert_eq!(sanitize(b"a/../../evil"), None);
        assert_eq!(sanitize(b"..\\..\\evil"), None);
        assert_eq!(sanitize(b"/etc/passwd"), None);
        assert_eq!(sanitize(b"C:\\Windows"), None);
        assert_eq!(sanitize(b"a\0b"), None);
        assert_eq!(sanitize(b"a..b/c.."), Some(PathBuf::from("a..b/c..")));
    }

    #[test]
    fn colons_are_not_drive_letters() {
        assert_eq!(sanitize(b"notes:2026.txt"), Some(PathBuf::from("notes:2026.txt")));
        assert_eq!(sanitize(b"a:b.txt"), Some(PathBuf::from("a:b.txt")));
        assert_eq!(sanitize(b"12:30/a:b"), Some(PathBuf::from("12:30/a:b")));
        assert_eq!(sanitize(b"C:/Windows"), None);
        assert_eq!(sanitize(b"C:"), None);
        assert_eq!(sanitize(b"a:b/../../evil"), None);
    }

    #[test]
    fn portable_names() {
        assert_eq!(portable_name(OsStr::new("a_b.txt")), None);
        assert_eq!(portable_name(OsStr::new("ñ：.txt")), None);
        assert_eq!(portable_name(OsStr::new("notes:2026.txt")), Some(OsString::from("notes：2026.txt")));
        assert_eq!(portable_name(OsStr::new("\"*<>?|")), Some(OsString::from("＂＊＜＞？｜")));
        assert_eq!(portable_path(Path::new("/x/12:30/a?")), PathBuf::from("/x/12：30/a？"));
    }

    /// A storage that refuses a path with a colon, as Android's shared storage does.
    fn refusing(path: &Path, open: fn(&Path) -> io::Result<File>) -> io::Result<File> {
        if path.as_os_str().as_bytes().contains(&b':') {
            // The kernel looks the parent up before it asks to make the file.
            let missing = !path.parent().unwrap().exists();
            return Err(io::Error::from_raw_os_error(if missing { libc::ENOENT } else { libc::EPERM }));
        }
        open(path)
    }

    fn temp(name: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("om-safe-{}-{name}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn names_in(dir: &Path) -> Vec<String> {
        let mut names: Vec<String> =
            fs::read_dir(dir).unwrap().map(|e| e.unwrap().file_name().into_string().unwrap()).collect();
        names.sort();
        names
    }

    #[test]
    fn colons_stay_where_the_storage_takes_them() {
        let root = temp("kept");
        let mut dirs = DirCache::new(&root);
        assert!(dirs.ensure(Path::new("12:30")).unwrap());
        create_file(&root.join("12:30/notes:2026.txt")).unwrap();
        assert_eq!(names_in(&root), ["12:30"]);
        assert_eq!(names_in(&root.join("12:30")), ["notes:2026.txt"]);
        // Other errors are not hidden.
        let missing = create_file(&root.join("none/a:b")).unwrap_err();
        assert_eq!(missing.kind(), io::ErrorKind::NotFound);
        fs::remove_dir_all(&root).unwrap();
    }

    #[test]
    fn colons_are_replaced_where_the_storage_refuses_them() {
        let root = temp("refused");
        let mut dirs = DirCache::new(&root);
        dirs.open = |p| refusing(p, open_new);
        let create = |rel: &str| create_file_with(&root.join(rel), |p| refusing(p, open_truncated));
        assert!(dirs.ensure(Path::new("plain")).unwrap());
        assert!(dirs.ensure(Path::new("12:30/x:y")).unwrap());
        assert!(dirs.contains(Path::new("12:30/x:y")));
        create("plain/notes:2026.txt").unwrap();
        create("12:30/x:y/z.txt").unwrap();
        create("12:30/a:b").unwrap();
        create("12:30/a_b").unwrap();
        assert_eq!(names_in(&root), ["12：30", "plain"]);
        assert_eq!(names_in(&root.join("plain")), ["notes：2026.txt"]);
        assert_eq!(names_in(&root.join("12：30")), ["a_b", "a：b", "x：y"]);
        assert_eq!(names_in(&root.join("12：30/x：y")), ["z.txt"]);
        assert_eq!(dirs.created, 3);
        fs::remove_dir_all(&root).unwrap();
    }

    #[test]
    fn a_replaced_name_never_follows_a_symlink() {
        let root = temp("link");
        fs::write(root.join("victim"), b"keep").unwrap();
        std::os::unix::fs::symlink("victim", root.join("a：b")).unwrap();
        let e = create_file_with(&root.join("a:b"), |p| refusing(p, open_truncated)).unwrap_err();
        assert_eq!(e.raw_os_error(), Some(libc::ELOOP));
        assert_eq!(fs::read(root.join("victim")).unwrap(), b"keep");
        fs::remove_dir_all(&root).unwrap();
    }

    #[test]
    fn links() {
        assert!(link_target_is_contained(Path::new("a/b/l"), b"../c"));
        assert!(link_target_is_contained(Path::new("a/l"), b"../x"));
        assert!(!link_target_is_contained(Path::new("a/l"), b"../../x"));
        assert!(!link_target_is_contained(Path::new("l"), b".."));
        assert!(!link_target_is_contained(Path::new("l"), b"/etc"));
        assert!(!link_target_is_contained(Path::new("l"), b""));
        assert!(link_target_is_contained(Path::new("l"), b"sub/./file"));
    }
}
