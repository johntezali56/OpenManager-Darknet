//! PTY subprocess creation and terminal process management for `com.termux.terminal.JNI`,
//! replacing the legacy `term.c` with RAII resource management in Rust.

use jni::objects::{JClass, JIntArray, JObjectArray, JString};
use jni::sys::jint;
use jni::JNIEnv;
use std::ffi::{CStr, CString};

fn throw_runtime(env: &mut JNIEnv, msg: &str) -> jint {
    let _ = env.exception_clear();
    let _ = env.throw_new("java/lang/RuntimeException", msg);
    -1
}

fn jstring_to_cstring(env: &mut JNIEnv, s: &JString) -> Result<CString, String> {
    let rust_str: String = env.get_string(s).map(Into::into).map_err(|_| "GetStringUTFChars() failed".to_string())?;
    CString::new(rust_str).map_err(|_| "Argument contains interior NUL byte".to_string())
}

fn basename_cstr(path: &CStr) -> CString {
    let bytes = path.to_bytes();
    let start = bytes.iter().rposition(|&b| b == b'/').map(|i| i + 1).unwrap_or(0);
    let slice = &bytes[start..];
    CString::new(if slice.is_empty() { b"sh" } else { slice }).unwrap_or_else(|_| CString::new("sh").unwrap())
}

unsafe fn create_subprocess_impl(
    env: &mut JNIEnv,
    cmd: JString,
    cwd: JString,
    args: JObjectArray,
    env_vars: JObjectArray,
    process_id_array: JIntArray,
    rows: jint,
    columns: jint,
    cell_width: jint,
    cell_height: jint,
) -> jint {
    let Ok(cmd_c) = jstring_to_cstring(env, &cmd) else {
        return throw_runtime(env, "Invalid cmd string");
    };
    let Ok(cwd_c) = jstring_to_cstring(env, &cwd) else {
        return throw_runtime(env, "Invalid cwd string");
    };

    // Collect argv and envp BEFORE fork() so the child performs no heap allocations.
    let mut arg_cstrings: Vec<CString> = Vec::new();
    let arg_len = if args.is_null() { 0 } else { env.get_array_length(&args).unwrap_or(0) };
    let mut prepend_cmd = arg_len == 0;
    if arg_len > 0 {
        if let Ok(first_obj) = env.get_object_array_element(&args, 0) {
            if !first_obj.is_null() {
                let first_s: JString = first_obj.into();
                if let Ok(first_str) = env.get_string(&first_s) {
                    let rust_first: String = first_str.into();
                    if rust_first.starts_with('-') {
                        prepend_cmd = true;
                    }
                }
                let _ = env.delete_local_ref(first_s);
            }
        }
    }
    if prepend_cmd {
        arg_cstrings.push(basename_cstr(&cmd_c));
    }
    for i in 0..arg_len {
        let Ok(obj) = env.get_object_array_element(&args, i) else {
            return throw_runtime(env, "Failed to read argv element");
        };
        if obj.is_null() {
            return throw_runtime(env, "Null argv element");
        }
        let jstr: JString = obj.into();
        let res = jstring_to_cstring(env, &jstr);
        let _ = env.delete_local_ref(jstr);
        match res {
            Ok(cs) => arg_cstrings.push(cs),
            Err(e) => return throw_runtime(env, &e),
        }
    }
    let mut argv_ptrs: Vec<*const libc::c_char> = arg_cstrings.iter().map(|s| s.as_ptr()).collect();
    argv_ptrs.push(std::ptr::null());

    let mut env_cstrings: Vec<CString> = Vec::new();
    let env_len = if env_vars.is_null() { 0 } else { env.get_array_length(&env_vars).unwrap_or(0) };
    for i in 0..env_len {
        let Ok(obj) = env.get_object_array_element(&env_vars, i) else {
            return throw_runtime(env, "Failed to read envp element");
        };
        if obj.is_null() {
            return throw_runtime(env, "Null envp element");
        }
        let jstr: JString = obj.into();
        let res = jstring_to_cstring(env, &jstr);
        let _ = env.delete_local_ref(jstr);
        match res {
            Ok(cs) => env_cstrings.push(cs),
            Err(e) => return throw_runtime(env, &e),
        }
    }
    let mut envp_ptrs: Vec<*const libc::c_char> = env_cstrings.iter().map(|s| s.as_ptr()).collect();
    envp_ptrs.push(std::ptr::null());

    let ptm = libc::open(c"/dev/ptmx".as_ptr(), libc::O_RDWR | libc::O_CLOEXEC);
    if ptm < 0 {
        return throw_runtime(env, "Cannot open /dev/ptmx");
    }

    let mut devname = [0 as libc::c_char; 64];
    if libc::grantpt(ptm) != 0
        || libc::unlockpt(ptm) != 0
        || libc::ptsname_r(ptm, devname.as_mut_ptr(), devname.len()) != 0
    {
        libc::close(ptm);
        return throw_runtime(env, "Cannot grantpt()/unlockpt()/ptsname_r() on /dev/ptmx");
    }

    // Enable UTF-8 mode and disable flow control so Ctrl+S does not lock output.
    let mut tios: libc::termios = std::mem::zeroed();
    libc::tcgetattr(ptm, &mut tios);
    tios.c_iflag |= libc::IUTF8 as libc::tcflag_t;
    tios.c_iflag &= !(libc::IXON | libc::IXOFF) as libc::tcflag_t;
    libc::tcsetattr(ptm, libc::TCSANOW, &tios);

    let sz = libc::winsize {
        ws_row: rows.max(0) as libc::c_ushort,
        ws_col: columns.max(0) as libc::c_ushort,
        ws_xpixel: (columns.saturating_mul(cell_width)).max(0) as libc::c_ushort,
        ws_ypixel: (rows.saturating_mul(cell_height)).max(0) as libc::c_ushort,
    };
    libc::ioctl(ptm, libc::TIOCSWINSZ as _, &sz);

    let pid = libc::fork();
    if pid < 0 {
        libc::close(ptm);
        return throw_runtime(env, "Fork failed");
    }
    if pid == 0 {
        // Child process: strictly async-signal-safe C library / syscall operations only.
        let mut signals_to_unblock: libc::sigset_t = std::mem::zeroed();
        libc::sigfillset(&mut signals_to_unblock);
        libc::sigprocmask(libc::SIG_UNBLOCK, &signals_to_unblock, std::ptr::null_mut());

        libc::close(ptm);
        libc::setsid();

        let pts = libc::open(devname.as_ptr(), libc::O_RDWR);
        if pts < 0 {
            libc::_exit(255);
        }

        libc::dup2(pts, 0);
        libc::dup2(pts, 1);
        libc::dup2(pts, 2);

        let self_dir = libc::opendir(c"/proc/self/fd".as_ptr());
        if !self_dir.is_null() {
            let self_dir_fd = libc::dirfd(self_dir);
            loop {
                let entry = libc::readdir(self_dir);
                if entry.is_null() {
                    break;
                }
                let fd = parse_nonneg_fd((*entry).d_name.as_ptr());
                if fd > 2 && fd != self_dir_fd {
                    libc::close(fd);
                }
            }
            libc::closedir(self_dir);
        } else if pts > 2 {
            libc::close(pts);
        }

        libc::clearenv();
        for &env_ptr in &envp_ptrs {
            if !env_ptr.is_null() {
                libc::putenv(env_ptr as *mut libc::c_char);
            }
        }

        if libc::chdir(cwd_c.as_ptr()) != 0 {
            libc::perror(c"chdir()".as_ptr());
        }

        libc::execvp(cmd_c.as_ptr(), argv_ptrs.as_ptr());
        libc::perror(c"exec()".as_ptr());
        libc::_exit(1);
    }

    if env.set_int_array_region(&process_id_array, 0, &[pid as jint]).is_err() {
        libc::close(ptm);
        return throw_runtime(env, "Failed to write processIdArray");
    }

    ptm as jint
}

unsafe fn parse_nonneg_fd(ptr: *const libc::c_char) -> libc::c_int {
    let bytes = CStr::from_ptr(ptr).to_bytes();
    if bytes.is_empty() {
        return -1;
    }
    let mut val: libc::c_int = 0;
    for &b in bytes {
        if !b.is_ascii_digit() {
            return -1;
        }
        val = val.saturating_mul(10).saturating_add((b - b'0') as libc::c_int);
    }
    val
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_JNI_createSubprocess(
    mut env: JNIEnv,
    _clazz: JClass,
    cmd: JString,
    cwd: JString,
    args: JObjectArray,
    env_vars: JObjectArray,
    process_id_array: JIntArray,
    rows: jint,
    columns: jint,
    cell_width: jint,
    cell_height: jint,
) -> jint {
    let res = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| unsafe {
        create_subprocess_impl(
            &mut env,
            cmd,
            cwd,
            args,
            env_vars,
            process_id_array,
            rows,
            columns,
            cell_width,
            cell_height,
        )
    }));
    res.unwrap_or(-1)
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_JNI_setPtyWindowSize(
    _env: JNIEnv,
    _clazz: JClass,
    fd: jint,
    rows: jint,
    cols: jint,
    cell_width: jint,
    cell_height: jint,
) {
    if fd < 0 {
        return;
    }
    let sz = libc::winsize {
        ws_row: rows.max(0) as libc::c_ushort,
        ws_col: cols.max(0) as libc::c_ushort,
        ws_xpixel: (cols.saturating_mul(cell_width)).max(0) as libc::c_ushort,
        ws_ypixel: (rows.saturating_mul(cell_height)).max(0) as libc::c_ushort,
    };
    unsafe {
        libc::ioctl(fd, libc::TIOCSWINSZ as _, &sz);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_JNI_setPtyUTF8Mode(
    _env: JNIEnv,
    _clazz: JClass,
    fd: jint,
) {
    if fd < 0 {
        return;
    }
    unsafe {
        let mut tios: libc::termios = std::mem::zeroed();
        if libc::tcgetattr(fd, &mut tios) == 0 && (tios.c_iflag & (libc::IUTF8 as libc::tcflag_t)) == 0 {
            tios.c_iflag |= libc::IUTF8 as libc::tcflag_t;
            libc::tcsetattr(fd, libc::TCSANOW, &tios);
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_JNI_waitFor(
    _env: JNIEnv,
    _clazz: JClass,
    pid: jint,
) -> jint {
    let mut status: libc::c_int = 0;
    unsafe {
        if libc::waitpid(pid as libc::pid_t, &mut status, 0) < 0 {
            return -1;
        }
        if libc::WIFEXITED(status) {
            libc::WEXITSTATUS(status) as jint
        } else if libc::WIFSIGNALED(status) {
            -(libc::WTERMSIG(status) as jint)
        } else {
            0
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_termux_terminal_JNI_close(
    _env: JNIEnv,
    _clazz: JClass,
    fd: jint,
) {
    if fd >= 0 {
        unsafe {
            libc::close(fd);
        }
    }
}
