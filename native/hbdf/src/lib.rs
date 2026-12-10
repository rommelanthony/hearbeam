//! HearBeam native wrapper for DeepFilterNet3.
//!
//! Exposes a tiny streaming API (create / process / free) to Kotlin over JNI,
//! plus the same API as plain Rust for the host test CLI.

use std::panic::{catch_unwind, AssertUnwindSafe};

use df::tract::{DfParams, DfTract, RuntimeParams};
use ndarray::{ArrayView2, ArrayViewMut2};

pub struct Enhancer {
    m: DfTract,
    /// Samples by which the output lags the input (STFT + model lookahead).
    pub delay: usize,
    pub hop: usize,
    pub sr: usize,
}

impl Enhancer {
    pub fn new(model_targz: &[u8], atten_lim_db: f32) -> Result<Self, String> {
        let params = DfParams::from_bytes(model_targz).map_err(|e| format!("model load: {e:#}"))?;
        let rp = RuntimeParams::default_with_ch(1)
            .with_atten_lim(atten_lim_db)
            .with_thresholds(-15.0, 35.0, 35.0)
            .with_post_filter(0.0);
        let m = DfTract::new(params, &rp).map_err(|e| format!("runtime init: {e:#}"))?;
        let delay = m.fft_size - m.hop_size + m.lookahead * m.hop_size;
        Ok(Self { hop: m.hop_size, sr: m.sr, delay, m })
    }

    pub fn set_atten_lim(&mut self, db: f32) {
        self.m.set_atten_lim(db);
    }

    /// Process `input` (length must be a multiple of `hop`) into `output`.
    /// Returns the mean local SNR estimate (dB) over the processed frames.
    pub fn process(&mut self, input: &[f32], output: &mut [f32]) -> Result<f32, String> {
        let hop = self.hop;
        if input.len() % hop != 0 || output.len() < input.len() {
            return Err(format!("bad buffer length {} (hop {hop})", input.len()));
        }
        let mut lsnr_sum = 0.0f32;
        let n = input.len() / hop;
        for i in 0..n {
            let inp = ArrayView2::from_shape((1, hop), &input[i * hop..(i + 1) * hop]).unwrap();
            let out =
                ArrayViewMut2::from_shape((1, hop), &mut output[i * hop..(i + 1) * hop]).unwrap();
            lsnr_sum += self.m.process(inp, out).map_err(|e| format!("process: {e:#}"))?;
        }
        Ok(if n > 0 { lsnr_sum / n as f32 } else { 0.0 })
    }
}

// ---------------------------------------------------------------- JNI ----

use jni::objects::{JByteArray, JClass, JFloatArray};
use jni::sys::{jfloat, jint, jlong};
use jni::JNIEnv;

fn throw(env: &mut JNIEnv, msg: &str) {
    let _ = env.throw_new("java/lang/IllegalStateException", msg);
}

#[no_mangle]
pub extern "system" fn Java_nz_hearbeam_app_audio_DeepFilterNative_nativeCreate(
    mut env: JNIEnv,
    _c: JClass,
    model: JByteArray,
    atten_lim_db: jfloat,
) -> jlong {
    let bytes = match env.convert_byte_array(&model) {
        Ok(b) => b,
        Err(e) => {
            throw(&mut env, &format!("read model bytes: {e}"));
            return 0;
        }
    };
    match catch_unwind(AssertUnwindSafe(|| Enhancer::new(&bytes, atten_lim_db))) {
        Ok(Ok(e)) => Box::into_raw(Box::new(e)) as jlong,
        Ok(Err(msg)) => {
            throw(&mut env, &msg);
            0
        }
        Err(_) => {
            throw(&mut env, "DeepFilterNet init panicked");
            0
        }
    }
}

fn get<'a>(h: jlong) -> &'a mut Enhancer {
    unsafe { &mut *(h as *mut Enhancer) }
}

#[no_mangle]
pub extern "system" fn Java_nz_hearbeam_app_audio_DeepFilterNative_nativeHop(
    _e: JNIEnv, _c: JClass, h: jlong,
) -> jint {
    get(h).hop as jint
}

#[no_mangle]
pub extern "system" fn Java_nz_hearbeam_app_audio_DeepFilterNative_nativeDelay(
    _e: JNIEnv, _c: JClass, h: jlong,
) -> jint {
    get(h).delay as jint
}

#[no_mangle]
pub extern "system" fn Java_nz_hearbeam_app_audio_DeepFilterNative_nativeSampleRate(
    _e: JNIEnv, _c: JClass, h: jlong,
) -> jint {
    get(h).sr as jint
}

#[no_mangle]
pub extern "system" fn Java_nz_hearbeam_app_audio_DeepFilterNative_nativeSetAttenLim(
    _e: JNIEnv, _c: JClass, h: jlong, db: jfloat,
) {
    get(h).set_atten_lim(db)
}

#[no_mangle]
pub extern "system" fn Java_nz_hearbeam_app_audio_DeepFilterNative_nativeProcess(
    mut env: JNIEnv,
    _c: JClass,
    h: jlong,
    input: JFloatArray,
    output: JFloatArray,
    len: jint,
) -> jfloat {
    let len = len as usize;
    let mut inp = vec![0f32; len];
    let mut out = vec![0f32; len];
    if let Err(e) = env.get_float_array_region(&input, 0, &mut inp) {
        throw(&mut env, &format!("read input: {e}"));
        return 0.0;
    }
    let res = catch_unwind(AssertUnwindSafe(|| get(h).process(&inp, &mut out)));
    match res {
        Ok(Ok(lsnr)) => {
            if let Err(e) = env.set_float_array_region(&output, 0, &out) {
                throw(&mut env, &format!("write output: {e}"));
            }
            lsnr
        }
        Ok(Err(msg)) => {
            throw(&mut env, &msg);
            0.0
        }
        Err(_) => {
            throw(&mut env, "DeepFilterNet process panicked");
            0.0
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_nz_hearbeam_app_audio_DeepFilterNative_nativeFree(
    _e: JNIEnv, _c: JClass, h: jlong,
) {
    if h != 0 {
        unsafe { drop(Box::from_raw(h as *mut Enhancer)) }
    }
}
