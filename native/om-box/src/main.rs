use std::ffi::OsString;
use std::process::exit;

fn main() {
    let args: Vec<OsString> = std::env::args_os().collect();
    exit(om_box::run_args(&args));
}
