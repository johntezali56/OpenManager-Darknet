//! om-box: one binary, many tools, chosen by the name it is called with (`ls`, `grep`...) or by
//! its first argument (`om-box ls -l`). Loaded dynamically via `libomextract.so` (`om_box_cli`)
//! from the tiny `libom_box.so` launcher; the terminal links each tool name to it in a folder at
//! the end of PATH.

pub mod applets;
pub mod util;

use std::ffi::OsString;

pub const APPLETS: &[(&str, fn(&[OsString]) -> i32)] = &[
    ("base64", applets::base64::main),
    ("cat", applets::cat::main),
    ("find", applets::find::main),
    ("grep", applets::grep::main),
    ("egrep", applets::grep::main_egrep),
    ("fgrep", applets::grep::main_fgrep),
    ("head", applets::head::main),
    ("ls", applets::ls::main),
    ("sha256sum", applets::sha256sum::main),
    ("stat", applets::stat::main),
    ("tail", applets::tail::main),
    ("tar", applets::tar::main),
    ("xxd", applets::xxd::main),
    ("zstd", applets::zstd::main),
    ("unzstd", applets::zstd::main_unzstd),
    ("zstdcat", applets::zstd::main_zstdcat),
];

fn find_applet(name: &str) -> Option<fn(&[OsString]) -> i32> {
    APPLETS.iter().find(|(n, _)| *n == name).map(|(_, f)| *f)
}

fn usage() -> i32 {
    println!("om-box: OpenManager tools. Usage: om-box TOOL [ARGS]...  (or call a link named TOOL)");
    println!("Tools: {}", APPLETS.iter().map(|(n, _)| *n).collect::<Vec<_>>().join(" "));
    0
}

/// Runs om-box dispatching from `args[0]` (or `args[1]` when called as `om-box`/`libom_box.so`).
pub fn run_args(args: &[OsString]) -> i32 {
    // A closed pipe (`om-box cat big | head`) ends quietly, like every Unix tool.
    unsafe {
        libc::signal(libc::SIGPIPE, libc::SIG_DFL);
    }
    let argv0 = args.first().map(|a| util::base_name(a)).unwrap_or_default();
    let name = argv0
        .strip_prefix("lib")
        .map(|s| s.trim_end_matches(".so").to_string())
        .unwrap_or(argv0);
    if let Some(applet) = find_applet(&name) {
        return applet(args);
    }
    // Called as om-box / libom_box.so: the tool is the first argument.
    match args.get(1).map(|a| a.to_string_lossy().into_owned()) {
        None => usage(),
        Some(first) if first == "--list" => {
            for (n, _) in APPLETS {
                println!("{n}");
            }
            0
        }
        Some(first) if first == "--help" || first == "-h" => usage(),
        Some(first) => match find_applet(&first) {
            Some(applet) => applet(&args[1..]),
            None => {
                eprintln!("om-box: unknown tool '{first}' (om-box --list)");
                127
            }
        },
    }
}
