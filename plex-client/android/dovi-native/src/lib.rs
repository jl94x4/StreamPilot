//! Dolby Vision profile 7 -> 8.1 RPU conversion for the Android player (the same libdovi
//! conversion Kodi uses). One call: take a HEVC UNSPEC62 (type 62) NAL unit, return it rewritten
//! as profile 8.1, or null when it cannot be converted.
use dolby_vision::rpu::dovi_rpu::DoviRpu;
use jni::objects::{JByteArray, JClass};
use jni::sys::jbyteArray;
use jni::JNIEnv;

fn convert(nal: &[u8]) -> Option<Vec<u8>> {
    let mut rpu = DoviRpu::parse_unspec62_nalu(nal).ok()?;
    // Mode 2: profile 8.1, mapping curves no-op. Handles source profiles 5, 7 and 8.
    rpu.convert_with_mode(2u8).ok()?;
    rpu.write_hevc_unspec62_nalu().ok()
}

#[no_mangle]
pub extern "system" fn Java_com_servermanagerportal_mediaplayer_DoviNative_convertRpu<'l>(
    env: JNIEnv<'l>,
    _class: JClass<'l>,
    nal: JByteArray<'l>,
) -> jbyteArray {
    let input = match env.convert_byte_array(&nal) {
        Ok(v) => v,
        Err(_) => return std::ptr::null_mut(),
    };
    match convert(&input) {
        Some(out) => env
            .byte_array_from_slice(&out)
            .map(|a| a.into_raw())
            .unwrap_or(std::ptr::null_mut()),
        None => std::ptr::null_mut(),
    }
}
