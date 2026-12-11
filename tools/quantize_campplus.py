"""Re-creates assets/models/campplus-en-voxceleb.int8.onnx from sherpa-onnx's
3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx (3D-Speaker, Apache-2.0):
https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx"""
import sys
from onnxruntime.quantization import quantize_dynamic, QuantType
quantize_dynamic(sys.argv[1], sys.argv[2], weight_type=QuantType.QInt8)
