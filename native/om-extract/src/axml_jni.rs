//! JNI bridge for `me.zhanghai.android.files.file.NativeAxml` (parser itself uses `#![forbid(unsafe_code)]`).

use jni::objects::{JByteArray, JClass};
use jni::sys::{jboolean, jstring};
use jni::JNIEnv;

#[no_mangle]
pub extern "system" fn Java_me_zhanghai_android_files_file_NativeAxml_nativeDecodeAxml(
    env: JNIEnv,
    _class: JClass,
    axml: JByteArray,
    arsc: JByteArray,
    id2_name: jboolean,
) -> jstring {
    if axml.is_null() {
        return std::ptr::null_mut();
    }
    let Ok(axml_bytes) = env.convert_byte_array(&axml) else {
        return std::ptr::null_mut();
    };
    let arsc_bytes = if !arsc.is_null() && id2_name != 0 {
        env.convert_byte_array(&arsc).ok()
    } else {
        None
    };

    let res = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        crate::axml::decode(&axml_bytes, arsc_bytes.as_deref(), id2_name != 0)
    }));

    match res {
        Ok(Some(text)) => env
            .new_string(text)
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut()),
        _ => std::ptr::null_mut(),
    }
}
