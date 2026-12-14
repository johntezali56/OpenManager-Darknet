#![allow(non_snake_case)]

//! JNI implementation for `me.zhanghai.android.files.vault.OmVaultNative` (exported via
//! `omextract` so all native symbols live in a single shared library). Sessions and open
//! files are handed to Java as opaque handles (boxed pointers); errors come back as negative
//! codes (-[`crate::VaultError::code`]). Byte arrays holding a password, PIN or key are copied
//! into zeroizing memory and overwritten with zeros on the Java side before returning.

use crate::{KdfParams, Session, VaultError, VaultFile};
use jni::objects::{JByteArray, JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jbyteArray, jint, jlong, jstring};
use jni::JNIEnv;
use std::path::PathBuf;
use std::sync::atomic::AtomicBool;
use zeroize::Zeroizing;

fn path(env: &mut JNIEnv, s: &JString) -> PathBuf {
    PathBuf::from(env.get_string(s).map(String::from).unwrap_or_default())
}

fn string(env: &mut JNIEnv, s: &JString) -> String {
    env.get_string(s).map(String::from).unwrap_or_default()
}

/// Copies a secret out of Java and zeroes the Java array.
fn secret(env: &mut JNIEnv, arr: &JByteArray) -> Zeroizing<Vec<u8>> {
    let v = Zeroizing::new(env.convert_byte_array(arr).unwrap_or_default());
    let zeros = vec![0i8; v.len()];
    let _ = env.set_byte_array_region(arr, 0, &zeros);
    v
}

fn err(e: VaultError) -> jlong {
    -(e.code() as jlong)
}

/// Error codes are small negatives (-1..-4095). Every other non-zero value is a handle: on arm64
/// Android 11+ heap pointers carry a tag in the top byte (0xB4…), so as a jlong they are negative
/// too — "handle > 0" took real sessions for errors ("Vault error (2131796688)") and never freed them.
const MAX_ERROR: jlong = 4096;

fn is_handle(h: jlong) -> bool {
    h != 0 && !(-MAX_ERROR..0).contains(&h)
}

fn call_progress(env: &mut JNIEnv, listener: &JObject, done: u64, total: u64) -> bool {
    if listener.is_null() {
        return true;
    }
    match env
        .call_method(listener, "onProgress", "(JJ)Z", &[JValue::Long(done as jlong), JValue::Long(total as jlong)])
        .and_then(|v| v.z())
    {
        Ok(k) => k,
        Err(_) => {
            let _ = env.exception_clear();
            false
        }
    }
}

unsafe fn session<'a>(h: jlong) -> Option<&'a Session> {
    if !is_handle(h) {
        return None;
    }
    (h as *const Session).as_ref()
}

unsafe fn vfile<'a>(h: jlong) -> Option<&'a VaultFile> {
    if !is_handle(h) {
        return None;
    }
    (h as *const VaultFile).as_ref()
}

fn boxed<T>(v: T) -> jlong {
    Box::into_raw(Box::new(v)) as jlong
}

fn guard<T>(f: impl FnOnce() -> T, fallback: T) -> T {
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(f)).unwrap_or(fallback)
}

pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeCreate(
    mut env: JNIEnv,
    _c: JClass,
    cfg: JString,
    secret_arr: JByteArray,
    m_kib: jint,
    t: jint,
) -> jlong {
    let cfg = path(&mut env, &cfg);
    let s = secret(&mut env, &secret_arr);
    let mut p = KdfParams::default();
    if m_kib > 0 {
        p.m_kib = m_kib as u32;
    }
    if t > 0 {
        p.t = t as u32;
    }
    guard(|| Session::create(&cfg, &s, p).map(boxed).unwrap_or_else(err), -6)
}

pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeUnlock(
    mut env: JNIEnv,
    _c: JClass,
    cfg: JString,
    secret_arr: JByteArray,
) -> jlong {
    let cfg = path(&mut env, &cfg);
    let s = secret(&mut env, &secret_arr);
    guard(|| Session::unlock(&cfg, &s).map(boxed).unwrap_or_else(err), -6)
}

pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeUnlockKey(
    mut env: JNIEnv,
    _c: JClass,
    cfg: JString,
    key_arr: JByteArray,
) -> jlong {
    let cfg = path(&mut env, &cfg);
    let k = secret(&mut env, &key_arr);
    guard(|| Session::from_master_key(&cfg, &k).map(boxed).unwrap_or_else(err), -6)
}

/// The master key, for the fingerprint path to wrap with Android Keystore (the caller wipes it).
pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeMasterKey(
    env: JNIEnv,
    _c: JClass,
    h: jlong,
) -> jbyteArray {
    let Some(s) = (unsafe { session(h) }) else { return std::ptr::null_mut() };
    env.byte_array_from_slice(s.master_key()).map(|a| a.into_raw()).unwrap_or(std::ptr::null_mut())
}

pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeChangeSecret(
    mut env: JNIEnv,
    _c: JClass,
    h: jlong,
    cfg: JString,
    secret_arr: JByteArray,
) -> jint {
    let cfg = path(&mut env, &cfg);
    let s = secret(&mut env, &secret_arr);
    let Some(sess) = (unsafe { session(h) }) else { return 6 };
    guard(|| sess.change_secret(&cfg, &s).map(|_| 0).unwrap_or_else(|e| e.code()), 6)
}

/// Locks: the master key is wiped (Zeroizing) as the session drops.
pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeClose(_env: JNIEnv, _c: JClass, h: jlong) {
    if is_handle(h) {
        drop(unsafe { Box::from_raw(h as *mut Session) });
    }
}

pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeEncrypt(
    mut env: JNIEnv,
    _c: JClass,
    h: jlong,
    src: JString,
    dst: JString,
    meta: JString,
    thumb: JByteArray,
    listener: JObject,
) -> jint {
    let src = path(&mut env, &src);
    let dst = path(&mut env, &dst);
    let meta = string(&mut env, &meta);
    let thumb = if thumb.is_null() { None } else { env.convert_byte_array(&thumb).ok() };
    let Some(sess) = (unsafe { session(h) }) else { return 6 };
    let cancel = AtomicBool::new(false);
    let mut on_progress = |d: u64, t: u64| call_progress(&mut env, &listener, d, t);
    guard(
        || {
            sess.encrypt_file(&src, &dst, &meta, thumb.as_deref(), &cancel, &mut on_progress)
                .map(|_| 0)
                .unwrap_or_else(|e| e.code())
        },
        6,
    )
}

pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeOpen(
    mut env: JNIEnv,
    _c: JClass,
    h: jlong,
    p: JString,
) -> jlong {
    let p = path(&mut env, &p);
    let Some(sess) = (unsafe { session(h) }) else { return -6 };
    guard(|| sess.open_file(&p).map(boxed).unwrap_or_else(err), -6)
}

pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeFileSize(_env: JNIEnv, _c: JClass, fh: jlong) -> jlong {
    unsafe { vfile(fh) }.map(|f| f.size() as jlong).unwrap_or(-1)
}

pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeFileMeta(env: JNIEnv, _c: JClass, fh: jlong) -> jstring {
    let Some(f) = (unsafe { vfile(fh) }) else { return std::ptr::null_mut() };
    env.new_string(f.meta()).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeFileThumb(env: JNIEnv, _c: JClass, fh: jlong) -> jbyteArray {
    let Some(f) = (unsafe { vfile(fh) }) else { return std::ptr::null_mut() };
    match f.thumbnail() {
        Ok(Some(t)) => env.byte_array_from_slice(&t).map(|a| a.into_raw()).unwrap_or(std::ptr::null_mut()),
        _ => std::ptr::null_mut(),
    }
}

/// readDecryptedRange: decrypted bytes of the file from `offset` into buf[off, off+len).
/// Returns the count, 0 at the end of the file, or a negative error code.
pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeRead(
    env: JNIEnv,
    _c: JClass,
    fh: jlong,
    offset: jlong,
    buf: JByteArray,
    off: jint,
    len: jint,
) -> jint {
    let Some(f) = (unsafe { vfile(fh) }) else { return -6 };
    if offset < 0 || off < 0 || len <= 0 {
        return 0;
    }
    let mut tmp = Zeroizing::new(vec![0u8; len as usize]);
    let n = match guard(|| f.read_at(offset as u64, &mut tmp).map_err(|e| e.code()), Err(6)) {
        Ok(n) => n,
        Err(code) => return -code,
    };
    let signed: &[i8] = unsafe { std::slice::from_raw_parts(tmp.as_ptr() as *const i8, n) };
    if env.set_byte_array_region(&buf, off, signed).is_err() {
        return -6;
    }
    n as jint
}

pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeFileClose(_env: JNIEnv, _c: JClass, fh: jlong) {
    if is_handle(fh) {
        drop(unsafe { Box::from_raw(fh as *mut VaultFile) });
    }
}

pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeRewriteMeta(
    mut env: JNIEnv,
    _c: JClass,
    h: jlong,
    p: JString,
    meta: JString,
) -> jint {
    let p = path(&mut env, &p);
    let meta = string(&mut env, &meta);
    let Some(sess) = (unsafe { session(h) }) else { return 6 };
    guard(|| sess.rewrite_meta(&p, &meta).map(|_| 0).unwrap_or_else(|e| e.code()), 6)
}

pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeRewriteThumb(
    mut env: JNIEnv,
    _c: JClass,
    h: jlong,
    p: JString,
    thumb: JByteArray,
) -> jint {
    let p = path(&mut env, &p);
    let Ok(thumb) = env.convert_byte_array(&thumb) else { return 6 };
    let Some(sess) = (unsafe { session(h) }) else { return 6 };
    guard(|| sess.rewrite_thumb(&p, &thumb).map(|_| 0).unwrap_or_else(|e| e.code()), 6)
}

pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeThumbRoom(
    mut env: JNIEnv,
    _c: JClass,
    h: jlong,
    p: JString,
) -> jint {
    let p = path(&mut env, &p);
    let Some(sess) = (unsafe { session(h) }) else { return -6 };
    guard(|| sess.thumb_room(&p).map(|n| n as jint).unwrap_or_else(|e| -e.code()), -6)
}

pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeExport(
    mut env: JNIEnv,
    _c: JClass,
    fh: jlong,
    dst: JString,
    listener: JObject,
) -> jint {
    let dst = path(&mut env, &dst);
    let Some(f) = (unsafe { vfile(fh) }) else { return 6 };
    let cancel = AtomicBool::new(false);
    let mut on_progress = |d: u64, t: u64| call_progress(&mut env, &listener, d, t);
    guard(|| f.export(&dst, &cancel, &mut on_progress).map(|_| 0).unwrap_or_else(|e| e.code()), 6)
}

pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeIsOm4(mut env: JNIEnv, _c: JClass, p: JString) -> jboolean {
    let p = path(&mut env, &p);
    crate::is_om4(&p) as jboolean
}

#[cfg(test)]
mod handle_tests {
    use super::*;

    #[test]
    fn tagged_pointers_are_handles_and_codes_are_not() {
        // arm64 Android 11+: heap pointers tagged 0xB4 in the top byte are negative as jlong.
        assert!(is_handle(0xb400_0077_7f10_a2d0_u64 as jlong));
        assert!(is_handle(0x0000_7f10_a2d0_0000));
        assert!(!is_handle(0));
        for code in 1..=6 {
            assert!(!is_handle(-code));
        }
    }
}
