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

pub fn find_bubble(gray: &[u8], w: usize, h: usize, b: &[i32; 4]) -> Option<[i32; 4]> {
    if w.checked_mul(h)? != gray.len() {
        return None;
    }
    let (l, r) = (b[0].clamp(0, w as i32) as usize, b[2].clamp(0, w as i32) as usize);
    let (t, btm) = (b[1].clamp(0, h as i32) as usize, b[3].clamp(0, h as i32) as usize);
    if r <= l || btm <= t {
        return None;
    }
    let (bw, bh) = (r - l, btm - t);
    let mut stack = Vec::new();
    for x in l + bw / 4..r - bw / 4 {
        stack.extend([(x, t), (x, btm - 1)]);
    }
    for y in t + bh / 4..btm - bh / 4 {
        stack.extend([(l, y), (r - 1, y)]);
    }
    let mut seen = vec![false; gray.len()];
    let (mut x1, mut y1, mut x2, mut y2, mut filled) = (l, t, r, btm, false);
    while let Some((x, y)) = stack.pop() {
        let i = y * w + x;
        if seen[i] || gray[i] < 200 {
            continue;
        }
        seen[i] = true;
        filled = true;
        (x1, y1, x2, y2) = (x1.min(x), y1.min(y), x2.max(x + 1), y2.max(y + 1));
        if x2 - x1 > bw * 4 || y2 - y1 > bh * 4 {
            return None; // open background, not a bubble
        }
        if x > 0 { stack.push((x - 1, y)); }
        if y > 0 { stack.push((x, y - 1)); }
        if x + 1 < w { stack.push((x + 1, y)); }
        if y + 1 < h { stack.push((x, y + 1)); }
    }
    filled.then_some([x1 as i32, y1 as i32, x2 as i32, y2 as i32])
}

#[no_mangle]
pub extern "system" fn Java_com_mangatranslator_app_NativeCore_findBubble<'l>(
    env: JNIEnv<'l>, _this: JObject<'l>, gray: jni::objects::JByteArray<'l>, width: jint, height: jint, rect: JIntArray<'l>,
) -> jni::sys::jintArray {
    let run = || -> Option<jni::sys::jintArray> {
        let mut b = [0i32; 4];
        env.get_int_array_region(&rect, 0, &mut b).ok()?;
        let pixels = env.convert_byte_array(&gray).ok()?;
        let found = find_bubble(&pixels, width.try_into().ok()?, height.try_into().ok()?, &b)?;
        let out = env.new_int_array(4).ok()?;
        env.set_int_array_region(&out, 0, &found).ok()?;
        Some(out.into_raw())
    };
    run().unwrap_or(std::ptr::null_mut())
}

#[cfg(test)]
mod tests {
    use super::build_mask;

    #[test]
    fn bubble_inside_frame_only() {
        let mut img = vec![255u8; 100 * 100];
        assert!(super::find_bubble(&img, 100, 100, &[45, 45, 55, 55]).is_none());
        for i in 30..=70 {
            for p in [30 * 100 + i, 70 * 100 + i, i * 100 + 30, i * 100 + 70] {
                img[p] = 0;
            }
        }
        assert_eq!(super::find_bubble(&img, 100, 100, &[40, 40, 60, 60]), Some([31, 31, 70, 70]));
    }

    #[test]
    fn pads_clamps_and_rejects() {
        assert_eq!(build_mask(3, 1, &[0, 0, 1, 1], 1).unwrap(), [255, 255, 0]);
        assert_eq!(build_mask(2, 1, &[-9, -9, 99, 99], 0).unwrap(), [255, 255]);
        assert!(build_mask(0, 5, &[], 0).is_none());
    }
}
