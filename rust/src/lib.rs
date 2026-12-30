use jni::objects::{JIntArray, JObject};
use jni::sys::{jbyteArray, jint};
use jni::JNIEnv;

const MAX_PIXELS: usize = 50_000_000;

pub fn build_mask(w: usize, h: usize, boxes: &[i32], pad: i32) -> Option<Vec<u8>> {
    let size = w.checked_mul(h).filter(|&s| s > 0 && s <= MAX_PIXELS)?;
    let mut mask = vec![0u8; size];
    let clamp = |v: i64, max: usize| v.clamp(0, max as i64) as usize;
    for b in boxes.chunks_exact(4) {
        let p = pad as i64;
        let (l, r) = (clamp(b[0] as i64 - p, w), clamp(b[2] as i64 + p, w));
        let (t, bottom) = (clamp(b[1] as i64 - p, h), clamp(b[3] as i64 + p, h));
        if l < r {
            for y in t..bottom {
                mask[y * w + l..y * w + r].fill(255);
            }
        }
    }
    Some(mask)
}

#[no_mangle]
pub extern "system" fn Java_com_mangatranslator_app_NativeCore_buildMask<'l>(
    env: JNIEnv<'l>, _this: JObject<'l>, width: jint, height: jint, boxes: JIntArray<'l>, padding: jint,
) -> jbyteArray {
    let run = || -> Option<jbyteArray> {
        let mut data = vec![0i32; env.get_array_length(&boxes).ok()? as usize];
        env.get_int_array_region(&boxes, 0, &mut data).ok()?;
        let mask = build_mask(width.try_into().ok()?, height.try_into().ok()?, &data, padding)?;
        Some(env.byte_array_from_slice(&mask).ok()?.into_raw())
    };
    run().unwrap_or(std::ptr::null_mut())
}

#[cfg(test)]
mod tests {
    use super::build_mask;

    #[test]
    fn pads_clamps_and_rejects() {
        assert_eq!(build_mask(3, 1, &[0, 0, 1, 1], 1).unwrap(), [255, 255, 0]);
        assert_eq!(build_mask(2, 1, &[-9, -9, 99, 99], 0).unwrap(), [255, 255]);
        assert!(build_mask(0, 5, &[], 0).is_none());
    }
}
