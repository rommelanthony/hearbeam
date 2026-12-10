//! Host test: hbdf-cli <model.tar.gz> <in.wav 48k mono> <out.wav> [atten_lim_db]
use hbdf::Enhancer;
use std::time::Instant;

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let model = std::fs::read(&a[1]).expect("model");
    let lim: f32 = a.get(4).map(|s| s.parse().unwrap()).unwrap_or(100.0);
    let mut r = hound::WavReader::open(&a[2]).expect("wav");
    let spec = r.spec();
    assert_eq!(spec.sample_rate, 48000);
    assert_eq!(spec.channels, 1);
    let x: Vec<f32> = r.samples::<i16>().map(|s| s.unwrap() as f32 / 32768.0).collect();
    let t0 = Instant::now();
    let mut e = Enhancer::new(&model, lim).unwrap();
    let hop = e.hop;
    let d = e.delay;
    let total = x.len() + d;
    let padded_len = total.div_ceil(hop) * hop;
    let mut inp = x.clone();
    inp.resize(padded_len, 0.0);
    let mut out = vec![0f32; padded_len];
    let t1 = Instant::now();
    let lsnr = e.process(&inp, &mut out).unwrap();
    let el = t1.elapsed().as_secs_f64();
    let mut w = hound::WavWriter::create(
        &a[3],
        hound::WavSpec { channels: 1, sample_rate: 48000, bits_per_sample: 16, sample_format: hound::SampleFormat::Int },
    ).unwrap();
    for s in &out[d..d + x.len()] {
        w.write_sample((s.clamp(-1.0, 1.0) * 32767.0) as i16).unwrap();
    }
    w.finalize().unwrap();
    eprintln!(
        "hop={hop} delay={d} init={:.2}s process={:.2}s RTF={:.3} lsnr={lsnr:.1}",
        (t1 - t0).as_secs_f64(), el, el / (x.len() as f64 / 48000.0)
    );
}
