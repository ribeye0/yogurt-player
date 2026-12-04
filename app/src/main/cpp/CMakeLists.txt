cmake_minimum_required(VERSION 3.22)
project(yogurt_translation LANGUAGES C CXX)
set(CMAKE_CXX_STANDARD 17)
include(FetchContent)
FetchContent_Declare(whisper_src
    URL https://codeload.github.com/ggml-org/whisper.cpp/tar.gz/${WHISPER_REV}
    URL_HASH SHA256=8c3f3a14c50f38b0cd32856118200d346add3407706fa663b7fd9ce95960510e)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
foreach(option WHISPER_BUILD_TESTS WHISPER_BUILD_EXAMPLES WHISPER_BUILD_SERVER
        GGML_NATIVE GGML_OPENMP GGML_AVX GGML_AVX2 GGML_BMI2 GGML_F16C GGML_FMA)
    set(${option} OFF CACHE BOOL "" FORCE)
endforeach()
# Keep inference optimized in debug APKs used for listening tests.
add_compile_options(-O3)
if(YOGURT_I8MM)
    set(GGML_CPU_ARM_ARCH "armv8-a+dotprod+fp16+i8mm" CACHE STRING "" FORCE)
    set(engine yogurt_whisper_i8)
else()
    set(engine yogurt_whisper)
endif()
FetchContent_MakeAvailable(whisper_src)
add_library(${engine} SHARED whisper_jni.cpp)
target_link_libraries(${engine} PRIVATE whisper)
target_link_options(${engine} PRIVATE "-Wl,--exclude-libs,ALL")

if(NOT YOGURT_I8MM)
    FetchContent_Declare(ncnn_dist
        URL https://github.com/Tencent/ncnn/releases/download/${NCNN_RELEASE}/ncnn-${NCNN_RELEASE}-android.zip
        URL_HASH SHA256=c05263ca7f1f25bde9ac5172b696a40c55eb931b863b8820be98276ee2eaf7e5)
    FetchContent_MakeAvailable(ncnn_dist)
    find_package(ncnn CONFIG REQUIRED PATHS "${ncnn_dist_SOURCE_DIR}/${ANDROID_ABI}/lib/cmake/ncnn" NO_DEFAULT_PATH NO_CMAKE_FIND_ROOT_PATH)
    add_library(yogurt_audio SHARED audio_jni.cpp frontend/fft.cc)
    target_include_directories(yogurt_audio PRIVATE . "${whisper_src_SOURCE_DIR}/examples")
    target_link_libraries(yogurt_audio PRIVATE ncnn)
    target_link_options(yogurt_audio PRIVATE "-Wl,--exclude-libs,ALL")
endif()
