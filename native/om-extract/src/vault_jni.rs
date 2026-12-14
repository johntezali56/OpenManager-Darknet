//! Exported JNI wrappers for `me.zhanghai.android.files.vault.OmVaultNative`, delegating to
//! `omvault::jni_api` directly from the `cdylib` so LTO never strips any symbol.

use jni::objects::{JByteArray, JClass, JObject, JString};
use jni::sys::{jboolean, jbyteArray, jint, jlong, jstring};
use jni::JNIEnv;
use omvault::jni_api as inner;

#[no_mangle]
pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeCreate(
    env: JNIEnv,
    c: JClass,
    cfg: JString,
    secret_arr: JByteArray,
    m_kib: jint,
    t: jint,
) -> jlong {
    inner::Java_me_zhanghai_android_files_vault_OmVaultNative_nativeCreate(env, c, cfg, secret_arr, m_kib, t)
}

#[no_mangle]
pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeUnlock(
    env: JNIEnv,
    c: JClass,
    cfg: JString,
    secret_arr: JByteArray,
) -> jlong {
    inner::Java_me_zhanghai_android_files_vault_OmVaultNative_nativeUnlock(env, c, cfg, secret_arr)
}

#[no_mangle]
pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeUnlockKey(
    env: JNIEnv,
    c: JClass,
    cfg: JString,
    key_arr: JByteArray,
) -> jlong {
    inner::Java_me_zhanghai_android_files_vault_OmVaultNative_nativeUnlockKey(env, c, cfg, key_arr)
}

#[no_mangle]
pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeMasterKey(
    env: JNIEnv,
    c: JClass,
    h: jlong,
) -> jbyteArray {
    inner::Java_me_zhanghai_android_files_vault_OmVaultNative_nativeMasterKey(env, c, h)
}

#[no_mangle]
pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeChangeSecret(
    env: JNIEnv,
    c: JClass,
    h: jlong,
    cfg: JString,
    secret_arr: JByteArray,
) -> jint {
    inner::Java_me_zhanghai_android_files_vault_OmVaultNative_nativeChangeSecret(env, c, h, cfg, secret_arr)
}

#[no_mangle]
pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeClose(
    env: JNIEnv,
    c: JClass,
    h: jlong,
) {
    inner::Java_me_zhanghai_android_files_vault_OmVaultNative_nativeClose(env, c, h)
}

#[no_mangle]
pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeEncrypt(
    env: JNIEnv,
    c: JClass,
    h: jlong,
    src: JString,
    dst: JString,
    meta: JString,
    thumb: JByteArray,
    listener: JObject,
) -> jint {
    inner::Java_me_zhanghai_android_files_vault_OmVaultNative_nativeEncrypt(env, c, h, src, dst, meta, thumb, listener)
}

#[no_mangle]
pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeOpen(
    env: JNIEnv,
    c: JClass,
    h: jlong,
    p: JString,
) -> jlong {
    inner::Java_me_zhanghai_android_files_vault_OmVaultNative_nativeOpen(env, c, h, p)
}

#[no_mangle]
pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeFileSize(
    env: JNIEnv,
    c: JClass,
    fh: jlong,
) -> jlong {
    inner::Java_me_zhanghai_android_files_vault_OmVaultNative_nativeFileSize(env, c, fh)
}

#[no_mangle]
pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeFileMeta(
    env: JNIEnv,
    c: JClass,
    fh: jlong,
) -> jstring {
    inner::Java_me_zhanghai_android_files_vault_OmVaultNative_nativeFileMeta(env, c, fh)
}

#[no_mangle]
pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeFileThumb(
    env: JNIEnv,
    c: JClass,
    fh: jlong,
) -> jbyteArray {
    inner::Java_me_zhanghai_android_files_vault_OmVaultNative_nativeFileThumb(env, c, fh)
}

#[no_mangle]
pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeRead(
    env: JNIEnv,
    c: JClass,
    fh: jlong,
    offset: jlong,
    buf: JByteArray,
    off: jint,
    len: jint,
) -> jint {
    inner::Java_me_zhanghai_android_files_vault_OmVaultNative_nativeRead(env, c, fh, offset, buf, off, len)
}

#[no_mangle]
pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeFileClose(
    env: JNIEnv,
    c: JClass,
    fh: jlong,
) {
    inner::Java_me_zhanghai_android_files_vault_OmVaultNative_nativeFileClose(env, c, fh)
}

#[no_mangle]
pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeRewriteMeta(
    env: JNIEnv,
    c: JClass,
    h: jlong,
    p: JString,
    meta: JString,
) -> jint {
    inner::Java_me_zhanghai_android_files_vault_OmVaultNative_nativeRewriteMeta(env, c, h, p, meta)
}

#[no_mangle]
pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeRewriteThumb(
    env: JNIEnv,
    c: JClass,
    h: jlong,
    p: JString,
    thumb: JByteArray,
) -> jint {
    inner::Java_me_zhanghai_android_files_vault_OmVaultNative_nativeRewriteThumb(env, c, h, p, thumb)
}

#[no_mangle]
pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeThumbRoom(
    env: JNIEnv,
    c: JClass,
    h: jlong,
    p: JString,
) -> jint {
    inner::Java_me_zhanghai_android_files_vault_OmVaultNative_nativeThumbRoom(env, c, h, p)
}

#[no_mangle]
pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeExport(
    env: JNIEnv,
    c: JClass,
    fh: jlong,
    dst: JString,
    listener: JObject,
) -> jint {
    inner::Java_me_zhanghai_android_files_vault_OmVaultNative_nativeExport(env, c, fh, dst, listener)
}

#[no_mangle]
pub extern "system" fn Java_me_zhanghai_android_files_vault_OmVaultNative_nativeIsOm4(
    env: JNIEnv,
    c: JClass,
    p: JString,
) -> jboolean {
    inner::Java_me_zhanghai_android_files_vault_OmVaultNative_nativeIsOm4(env, c, p)
}
