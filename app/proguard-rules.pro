# JNI entry points are looked up by name.
-keep class nz.hearbeam.app.audio.DeepFilterNative { native <methods>; }
-keep class nz.hearbeam.app.audio.RnnoiseNative { native <methods>; }
-keep class nz.hearbeam.app.speaker.SeparatorNative { native <methods>; }
# sherpa-onnx JNI reads Kotlin config/result classes by field name.
-keep class com.k2fsa.sherpa.onnx.** { *; }
