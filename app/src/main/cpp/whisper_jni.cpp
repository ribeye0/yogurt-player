#include <jni.h>
#include <algorithm>
#include <cstring>
#include <limits>
#include <memory>
#include <string>
#include <vector>
#include <unistd.h>
#include "whisper.h"

#define ENGINE(method) Java_cc_onsei_yogurt_translation_NativeWhisper_##method

struct Engine {
    whisper_context* model;
    bool transcribe;
    std::vector<whisper_token> pruned;
    ~Engine() { whisper_free(model); }
};

static void mask_pruned_tokens(whisper_context*, whisper_state*, const whisper_token_data*, int,
                               float* logits, void* user_data) {
    for (auto id : static_cast<Engine*>(user_data)->pruned) {
        logits[id] = -std::numeric_limits<float>::infinity();
    }
}

extern "C" JNIEXPORT jlong JNICALL ENGINE(open)(JNIEnv* env, jobject, jstring path, jboolean transcribe) {
    auto config = whisper_context_default_params();
    config.use_gpu = false;
    config.flash_attn = true;
    const char* name = env->GetStringUTFChars(path, nullptr);
    if (!name) return 0;
    auto* model = whisper_init_from_file_with_params(name, config);
    env->ReleaseStringUTFChars(path, name);
    if (!model) return 0;
    std::unique_ptr<Engine> engine(new Engine{model, transcribe == JNI_TRUE, {}});
    if (engine->transcribe) {
        // The converter restores Whisper v3 IDs; removed rows must never win the decoder softmax.
        if (whisper_model_n_vocab(model) != 51866) return 0;
        for (int id = 0; id < whisper_token_eot(model); ++id) {
            if (std::strcmp(whisper_token_to_str(model, id), "[YOGURT_PRUNED]") == 0)
                engine->pruned.push_back(id);
        }
        if (engine->pruned.size() != 50257 - 8631) return 0;
    }
    return reinterpret_cast<jlong>(engine.release());
}

static void append_cue(std::string& lines, int64_t start, int64_t end, std::string text) {
    std::replace(text.begin(), text.end(), '\n', ' ');
    lines += std::to_string(start) + "\t" + std::to_string(end) + "\t" + text + "\n";
}

static bool ends_with(const std::string& text, const std::string& suffix) {
    return text.size() >= suffix.size() && text.compare(text.size() - suffix.size(), suffix.size(), suffix) == 0;
}

// Japanese ASR can return several sentences in a single timestamped segment.
// Break at punctuation using Whisper's token times, only at complete UTF-8 characters.
static void append_japanese_cues(whisper_context* model, int segment, std::string& lines) {
    auto start = whisper_full_get_segment_t0(model, segment);
    const auto end = whisper_full_get_segment_t1(model, segment);
    std::string text;
    int characters = 0;
    for (int i = 0; i < whisper_full_n_tokens(model, segment); ++i) {
        auto token = whisper_full_get_token_data(model, segment, i);
        if (token.id >= whisper_token_eot(model)) continue;
        std::string piece = whisper_full_get_token_text(model, segment, i);
        if (piece.empty()) continue;
        bool sentence_end = ends_with(text, "。") || ends_with(text, "！") || ends_with(text, "？") ||
                            ends_with(text, "!") || ends_with(text, "?") || ends_with(text, "…");
        bool boundary = sentence_end || characters >= 27 || (characters >= 12 && ends_with(text, "、"));
        if (boundary && (static_cast<unsigned char>(piece.front()) & 0xc0) != 0x80 &&
                piece.compare(0, std::strlen("…"), "…") != 0 && token.t0 >= start + 50 && token.t0 < end) {
            append_cue(lines, start, token.t0, text);
            start = token.t0;
            text.clear();
            characters = 0;
        }
        characters += std::count_if(piece.begin(), piece.end(), [](unsigned char c) { return (c & 0xc0) != 0x80; });
        text += piece;
    }
    if (!text.empty()) append_cue(lines, start, end, text);
}

extern "C" JNIEXPORT jbyteArray JNICALL ENGINE(decode)(JNIEnv* env, jobject, jlong handle, jshortArray pcm) {
    auto* engine = reinterpret_cast<Engine*>(handle);
    auto* model = engine->model;
    std::vector<jshort> samples(env->GetArrayLength(pcm));
    env->GetShortArrayRegion(pcm, 0, samples.size(), samples.data());
    std::vector<float> audio(samples.size());
    std::transform(samples.begin(), samples.end(), audio.begin(), [](auto s) { return s / 32768.0f; });
    auto params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    const long cores = sysconf(_SC_NPROCESSORS_ONLN);
    params.n_threads = cores > 0 ? std::min(cores, 6L) : 6;
    params.language = "ja";
    params.translate = !engine->transcribe;
    if (engine->transcribe) {
        params.token_timestamps = true;
        params.logits_filter_callback = mask_pruned_tokens;
        params.logits_filter_callback_user_data = engine;
    }
    params.no_context = true;
    params.no_timestamps = false;
    params.greedy.best_of = 1;
    params.temperature_inc = 0;
    params.print_progress = params.print_realtime = params.print_timestamps = false;
    if (whisper_full(model, params, audio.data(), audio.size())) return nullptr;
    // Tab-separated centiseconds and UTF-8. NewStringUTF expects modified UTF-8.
    std::string lines;
    for (int i = 0; i < whisper_full_n_segments(model); ++i) {
        if (engine->transcribe) {
            append_japanese_cues(model, i, lines);
        } else {
            append_cue(lines, whisper_full_get_segment_t0(model, i), whisper_full_get_segment_t1(model, i),
                       whisper_full_get_segment_text(model, i));
        }
    }
    auto result = env->NewByteArray(lines.size());
    if (result) env->SetByteArrayRegion(result, 0, lines.size(), reinterpret_cast<const jbyte*>(lines.data()));
    return result;
}

extern "C" JNIEXPORT void JNICALL ENGINE(close)(JNIEnv*, jobject, jlong handle) {
    delete reinterpret_cast<Engine*>(handle);
}
