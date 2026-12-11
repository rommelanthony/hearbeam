"""Re-creates assets/models/sepformer-libri2mix-8k.int8.onnx from speechbrain/sepformer-libri2mix (Apache-2.0).

pip install torch torchaudio speechbrain onnx onnxruntime
python export_sepformer.py out_dir
Input  'mix'     float32 [1, T]  (8 kHz, T multiple of 8)
Output 'sources' float32 [1, T, 2]
"""
import sys, torch
from speechbrain.inference.separation import SepformerSeparation
from onnxruntime.quantization import quantize_dynamic, QuantType
out = sys.argv[1]
m = SepformerSeparation.from_hparams(source="speechbrain/sepformer-libri2mix", savedir=f"{out}/sepformer-libri2mix").eval()
class Wrap(torch.nn.Module):
    def __init__(s, m): super().__init__(); s.enc = m.mods.encoder; s.mask = m.mods.masknet; s.dec = m.mods.decoder
    def forward(s, x):
        w = s.enc(x); est = s.mask(w); sep = torch.stack([w] * 2) * est
        return torch.cat([s.dec(sep[i]).unsqueeze(-1) for i in range(2)], -1)
torch.onnx.export(Wrap(m).eval(), torch.randn(1, 32000), f"{out}/sepformer8k.onnx", input_names=["mix"],
                  output_names=["sources"], dynamic_axes={"mix": {1: "T"}, "sources": {1: "T"}}, opset_version=17, dynamo=False)
quantize_dynamic(f"{out}/sepformer8k.onnx", f"{out}/sepformer-libri2mix-8k.int8.onnx", weight_type=QuantType.QInt8)
