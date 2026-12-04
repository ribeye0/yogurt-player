#include <jni.h>
#include <android/asset_manager_jni.h>
#include <sys/auxv.h>
#ifdef __aarch64__
#include <asm/hwcap.h>
#endif
#include <array>
#include <memory>
#include <vector>
#include "net.h"
#include "frontend/fbank.h"
#define MA_NO_DEVICE_IO
#define MA_NO_ENGINE
#define MA_NO_RESOURCE_MANAGER
#define MINIAUDIO_IMPLEMENTATION
#include "miniaudio.h"

#define AUDIO(method) Java_cc_onsei_yogurt_translation_NativeAudio_##method

extern "C" JNIEXPORT jboolean JNICALL AUDIO(hasI8mm)(JNIEnv*, jobject) {
#ifdef __aarch64__
    const auto required = HWCAP_ASIMDDP | HWCAP_FPHP | HWCAP_ASIMDHP;
    return (getauxval(AT_HWCAP) & required) == required && (getauxval(AT_HWCAP2) & HWCAP2_I8MM);
#else
    return false;
#endif
}

extern "C" JNIEXPORT jlong JNICALL AUDIO(openDecoder)(JNIEnv* env, jobject, jstring path) {
    auto decoder = std::make_unique<ma_decoder>();
    auto config = ma_decoder_config_init(ma_format_s16, 1, 16000);
    const char* name = env->GetStringUTFChars(path, nullptr);
    if (!name) return 0;
    auto result = ma_decoder_init_file(name, &config, decoder.get());
    env->ReleaseStringUTFChars(path, name);
    return result == MA_SUCCESS ? reinterpret_cast<jlong>(decoder.release()) : 0;
}

extern "C" JNIEXPORT jboolean JNICALL AUDIO(seekDecoder)(JNIEnv*, jobject, jlong handle, jlong sample) {
    return ma_decoder_seek_to_pcm_frame(reinterpret_cast<ma_decoder*>(handle), sample) == MA_SUCCESS;
}

extern "C" JNIEXPORT jint JNICALL AUDIO(readPcm)(JNIEnv* env, jobject, jlong handle, jbyteArray output) {
    std::array<int16_t, 8192> samples;
    ma_uint64 frames = 0;
    const auto result = ma_decoder_read_pcm_frames(reinterpret_cast<ma_decoder*>(handle),
        samples.data(), std::min<size_t>(samples.size(), env->GetArrayLength(output)/2), &frames);
    if (result != MA_SUCCESS && result != MA_AT_END) return -1;
    env->SetByteArrayRegion(output, 0, frames*2, reinterpret_cast<const jbyte*>(samples.data()));
    return static_cast<jint>(frames*2);
}

extern "C" JNIEXPORT void JNICALL AUDIO(closeDecoder)(JNIEnv*, jobject, jlong handle) {
    std::unique_ptr<ma_decoder> decoder(reinterpret_cast<ma_decoder*>(handle));
    ma_decoder_uninit(decoder.get());
}

struct Detector {
    ncnn::Net network;
    vad::Fbank fbank{80, 16000, 400, 160};
    std::array<float, 80> means, scale;
};

static bool readVector(AAssetManager* assets, const char* name, std::array<float, 80>& value) {
    auto asset = AAssetManager_open(assets, name, AASSET_MODE_BUFFER);
    if (!asset) return false;
    const bool ok = AAsset_read(asset, value.data(), sizeof(value)) == sizeof(value);
    AAsset_close(asset);
    return ok;
}

extern "C" JNIEXPORT jlong JNICALL AUDIO(openVad)(JNIEnv* env, jobject, jobject manager) {
    auto assets = AAssetManager_fromJava(env, manager);
    auto detector = std::make_unique<Detector>();
    detector->network.opt.num_threads = 2;
    if (!assets || detector->network.load_param(assets, "firered/firered_vad_non_stream.ncnn.param") ||
        detector->network.load_model(assets, "firered/firered_vad_non_stream.ncnn.bin") ||
        !readVector(assets, "firered/cmvn_means.bin", detector->means) ||
        !readVector(assets, "firered/cmvn_istd.bin", detector->scale)) return 0;
    return reinterpret_cast<jlong>(detector.release());
}

extern "C" JNIEXPORT jbyteArray JNICALL AUDIO(speechFrames)(JNIEnv* env, jobject, jlong handle, jshortArray pcm) {
    auto& detector = *reinterpret_cast<Detector*>(handle);
    std::vector<jshort> samples(env->GetArrayLength(pcm));
    env->GetShortArrayRegion(pcm, 0, samples.size(), samples.data());
    std::vector<float> mono(samples.begin(), samples.end()), features;
    detector.fbank.reset();
    int frames = detector.fbank.Compute(mono, &features);
    if (frames <= 0) return env->NewByteArray(0);
    ncnn::Mat input(80, frames);
    for (int i = 0; i < frames * 80; ++i)
        input[i] = (features[i] - detector.means[i % 80]) * detector.scale[i % 80];
    auto extractor = detector.network.create_extractor();
    ncnn::Mat probs;
    if (extractor.input("in0", input) || extractor.extract("out0", probs) || probs.total() < frames) return nullptr;
    std::vector<jbyte> decisions(frames);
    for (int i = 0; i < frames; ++i) decisions[i] = probs[i] > 0.5f;
    auto result = env->NewByteArray(frames);
    if (result) env->SetByteArrayRegion(result, 0, frames, decisions.data());
    return result;
}

extern "C" JNIEXPORT void JNICALL AUDIO(closeVad)(JNIEnv*, jobject, jlong handle) {
    delete reinterpret_cast<Detector*>(handle);
}
