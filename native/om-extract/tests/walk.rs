//! Native folder walking: search by name, folder size and duplicates agree with a plain
//! std::fs walk, symlinks are not followed, cancel stops.
mod common;

use common::*;
use omextract::dups::{find, DupOptions};
use omextract::walk::{dir_size, search};
use std::collections::BTreeSet;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::AtomicBool;
use std::time::Duration;

fn tree(name: &str) -> PathBuf {
    let root = tmp(name).join("root");
    for d in 0..12 {
        let dir = root.join(format!("d{d}/sub{}/deeper", d % 3));
        fs::create_dir_all(&dir).unwrap();
        for f in 0..25 {
            fs::write(dir.join(format!("File{f}_{d}.TXT")), noise(100 + f * 37 + d, (d * 100 + f) as u64)).unwrap();
        }
        fs::write(root.join(format!("d{d}/.hidden{d}")), b"h").unwrap();
    }
    fs::create_dir_all(root.join("empty")).unwrap();
    fs::write(root.join("Ünïcode-名字.txt"), b"u").unwrap();
    // A link to the root: must not loop or be descended.
    std::os::unix::fs::symlink(&root, root.join("loop")).unwrap();
    root
}

fn std_walk(root: &Path, out: &mut Vec<(PathBuf, fs::Metadata)>) {
    for e in fs::read_dir(root).unwrap() {
        let e = e.unwrap();
        let m = fs::symlink_metadata(e.path()).unwrap();
        out.push((e.path(), m.clone()));
        if m.is_dir() {
            std_walk(&e.path(), out);
        }
    }
}

#[test]
fn search_matches_a_plain_walk() {
    let root = tree("walk-search");
    let mut all = Vec::new();
    std_walk(&root, &mut all);
    for q in ["file1", "TXT", "名字", "ÜNÏ", "deeper", "loop", "zzz"] {
        let want: BTreeSet<PathBuf> = all
            .iter()
            .filter(|(p, _)| p.file_name().unwrap().to_string_lossy().to_lowercase().contains(&q.to_lowercase()))
            .map(|(p, _)| p.clone())
            .collect();
        let mut got = BTreeSet::new();
        let cancel = AtomicBool::new(false);
        let n = search(&root, q, &cancel, Duration::from_millis(5), &mut |b| {
            got.extend(b);
            true
        })
        .unwrap();
        assert_eq!(got, want, "query {q}");
        assert_eq!(n as usize, want.len());
    }
    assert!(search(&root.join("missing"), "x", &AtomicBool::new(false), Duration::from_millis(5), &mut |_| true).is_err());
}

#[test]
fn folder_size_matches_a_plain_walk() {
    let root = tree("walk-size");
    let mut all = Vec::new();
    std_walk(&root, &mut all);
    let files = all.iter().filter(|(_, m)| !m.is_dir()).count() as u64;
    let dirs = all.iter().filter(|(_, m)| m.is_dir()).count() as u64;
    let bytes: u64 = all.iter().filter(|(_, m)| !m.is_dir()).map(|(_, m)| m.len()).sum();
    let s = dir_size(&root, &AtomicBool::new(false), Duration::from_millis(5), &mut |_| true).unwrap();
    assert_eq!((s.files, s.dirs, s.bytes), (files, dirs, bytes));
    // Cancelled from the first tick.
    let cancel = AtomicBool::new(true);
    assert!(dir_size(&root, &cancel, Duration::from_millis(1), &mut |_| false).is_err());
}

#[test]
fn flat_large_folder_size_matches_plain_walk() {
    let root = tmp("walk-flat-size").join("root");
    fs::create_dir_all(&root).unwrap();
    let mut expected_bytes = 0u64;
    for i in 0..1000 {
        let len = (i * 17) as u64 % 512 + 1;
        let data = vec![b'a'; len as usize];
        fs::write(root.join(format!("f_{i:04}.dat")), &data).unwrap();
        expected_bytes += len;
    }
    let link = root.join("sym");
    std::os::unix::fs::symlink(root.join("f_0001.dat"), &link).unwrap();
    expected_bytes += fs::symlink_metadata(&link).unwrap().len();
    let s = dir_size(&root, &AtomicBool::new(false), Duration::from_millis(50), &mut |_| true).unwrap();
    assert_eq!((s.files, s.dirs, s.bytes), (1001, 0, expected_bytes));
}

#[test]
fn duplicates_are_found_exactly() {
    let root = tmp("walk-dups").join("root");
    fs::create_dir_all(root.join("a/b")).unwrap();
    let big = noise(3_000_000, 1);
    fs::write(root.join("big1.bin"), &big).unwrap();
    fs::write(root.join("a/big2.bin"), &big).unwrap();
    fs::write(root.join("a/b/big3.BIN"), &big).unwrap();
    // Same size, same first and last 16 KB, one byte different in the middle.
    let mut near = big.clone();
    near[1_500_000] ^= 1;
    fs::write(root.join("a/near.bin"), &near).unwrap();
    let small = noise(5000, 2);
    fs::write(root.join("s1.txt"), &small).unwrap();
    fs::write(root.join("a/s2.txt"), &small).unwrap();
    // 20 KB: overlapping edges.
    let mid = noise(20_000, 3);
    fs::write(root.join("m1.dat"), &mid).unwrap();
    fs::write(root.join("a/b/m2.dat"), &mid).unwrap();
    fs::write(root.join("tiny1"), b"x").unwrap();
    fs::write(root.join("tiny2"), b"x").unwrap();
    std::os::unix::fs::symlink(root.join("big1.bin"), root.join("link.bin")).unwrap();
    let cancel = AtomicBool::new(false);
    let opts = DupOptions { recursive: true, min_size: 1024, extensions: vec![], threads: 0 };
    let r = find(&root, &opts, &cancel, &mut |_| true).unwrap();
    assert_eq!(r.scanned, 10);
    let names = |g: &omextract::dups::DupGroup| -> BTreeSet<String> {
        g.files.iter().map(|f| f.path.strip_prefix(&root).unwrap().to_string_lossy().into_owned()).collect()
    };
    assert_eq!(r.groups.len(), 3, "{:?}", r.groups);
    assert_eq!(r.groups[0].size, 3_000_000);
    assert_eq!(names(&r.groups[0]), ["a/b/big3.BIN", "a/big2.bin", "big1.bin"].iter().map(|s| s.to_string()).collect());
    assert_eq!(names(&r.groups[1]), ["a/b/m2.dat", "m1.dat"].iter().map(|s| s.to_string()).collect());
    assert_eq!(names(&r.groups[2]), ["a/s2.txt", "s1.txt"].iter().map(|s| s.to_string()).collect());
    // Extension filter and no recursion.
    let opts = DupOptions { recursive: false, min_size: 1, extensions: vec!["txt".into()], threads: 2 };
    assert!(find(&root, &opts, &cancel, &mut |_| true).unwrap().groups.is_empty());
    let opts = DupOptions { recursive: true, min_size: 1, extensions: vec!["bin".into()], threads: 2 };
    let r = find(&root, &opts, &cancel, &mut |_| true).unwrap();
    assert_eq!(r.groups.len(), 1);
    assert_eq!(r.groups[0].files.len(), 3);
}
