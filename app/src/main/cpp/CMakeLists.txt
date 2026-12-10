cmake_minimum_required(VERSION 3.22)
project(hearbeam_rnnoise C)

set(RN ${CMAKE_CURRENT_SOURCE_DIR}/rnnoise/src)
add_library(hearbeam_rnnoise SHARED
    hb_rnnoise.c
    hb_rnnoise_jni.c
    ${RN}/denoise.c ${RN}/rnn.c ${RN}/pitch.c ${RN}/kiss_fft.c ${RN}/celt_lpc.c
    ${RN}/nnet.c ${RN}/nnet_default.c ${RN}/parse_lpcnet_weights.c
    ${RN}/rnnoise_data.c ${RN}/rnnoise_tables.c)
target_include_directories(hearbeam_rnnoise PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR} ${CMAKE_CURRENT_SOURCE_DIR}/rnnoise/include ${RN})
target_compile_definitions(hearbeam_rnnoise PRIVATE DISABLE_DEBUG_FLOAT)
target_compile_options(hearbeam_rnnoise PRIVATE -O2 -Wno-\#warnings)
target_link_options(hearbeam_rnnoise PRIVATE -Wl,-z,max-page-size=16384)
target_link_libraries(hearbeam_rnnoise m log)
