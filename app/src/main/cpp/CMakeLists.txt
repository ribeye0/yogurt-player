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

    # Link only the archive reader into its own JNI library. Never launch SFX executables.
    foreach(feature TEST INSTALL TAR CPIO CAT UNZIP WERROR OPENSSL MD LIBB2 LZ4 LZMA ZSTD
            BZip2 LIBXML2 BSDXML EXPAT PCREPOSIX PCRE2POSIX XATTR ACL)
        set(ENABLE_${feature} OFF CACHE BOOL "" FORCE)
    endforeach()
    FetchContent_Declare(libarchive_src
        URL https://github.com/libarchive/libarchive/releases/download/v${LIBARCHIVE_VERSION}/libarchive-${LIBARCHIVE_VERSION}.tar.xz
        URL_HASH SHA256=eee4c0cd98fd69ca77fa1d8aaca8fc5ecbb93551f3f577ab4fa81cee86faa950)
    FetchContent_MakeAvailable(libarchive_src)
    # 3.8.12 checks last_write_ptr even for stored RAR5 entries, which only
    # advance last_unstore_ptr. Run the normal checksum finalizer for both.
    # Patch a build-local copy so a shared FetchContent checkout stays untouched.
    get_target_property(sources archive_static SOURCES)
    set(rar5 archive_read_support_format_rar5.c)
    file(READ "${libarchive_src_SOURCE_DIR}/libarchive/${rar5}" original)
    string(REPLACE "rar5->cstate.last_unstore_ptr += to_read;"
        "rar5->cstate.last_unstore_ptr += to_read;\n\tif (!rar5->file.service) rar5->cstate.last_write_ptr = rar5->cstate.last_unstore_ptr;"
        patched "${original}")
    if(patched STREQUAL original OR NOT rar5 IN_LIST sources)
        message(FATAL_ERROR "Recheck RAR5 stored data checksum handling for this libarchive version")
    endif()
    # Volumes are already trimmed at ENDARC. Accept a directly adjacent RAR5
    # signature even when the entire remaining volume is shorter than 512 bytes.
    string(REPLACE "const int chunk_size = 512;" "const int chunk_size = 16;"
        patched "${patched}")
    file(CONFIGURE OUTPUT "${CMAKE_CURRENT_BINARY_DIR}/${rar5}" CONTENT "${patched}" @ONLY)
    list(REMOVE_ITEM sources "${rar5}")
    set_property(TARGET archive_static PROPERTY SOURCES ${sources} "${CMAKE_CURRENT_BINARY_DIR}/${rar5}")

    add_library(yogurt_archive SHARED archive_jni.cpp)
    target_link_libraries(yogurt_archive PRIVATE archive_static)
    target_link_options(yogurt_archive PRIVATE "-Wl,--exclude-libs,ALL")
endif()
