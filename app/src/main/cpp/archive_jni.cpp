#include <jni.h>
#include <archive.h>
#include <archive_entry.h>
#include <algorithm>
#include <cstring>
#include <memory>
#include <unistd.h>

namespace {
void invalid(JNIEnv *env) {
    jclass error = env->FindClass("java/util/zip/ZipException");
    if (error) env->ThrowNew(error, "Invalid or unsupported RAR archive");
}

// Expose just the RAR payload of each descriptor as a single forward-only stream.
// The caller owns the descriptors. Never open a path supplied by the archive.
struct Input {
    static constexpr int maxParts = 64;
    archive *reader = archive_read_new();
    jint fds[maxParts];
    jlong remaining[maxParts];
    int count = 0;
    int index = 0;
    unsigned char buffer[128 * 1024];
    ~Input() { if (reader) archive_read_free(reader); }
};

la_ssize_t readPart(archive *, void *data, const void **buffer) {
    auto &input = *static_cast<Input *>(data);
    while (input.index < input.count && input.remaining[input.index] == 0) ++input.index;
    if (input.index == input.count) return 0;
    auto &left = input.remaining[input.index];
    const auto size = std::min<jlong>(sizeof(input.buffer), left);
    if (size <= 0) return -1;
    const auto n = TEMP_FAILURE_RETRY(read(input.fds[input.index], input.buffer, size));
    if (n <= 0) return -1;
    left -= n;
    *buffer = input.buffer;
    return n;
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_cc_onsei_yogurt_download_RarReader_open(JNIEnv *env, jobject, jintArray fds, jlongArray lengths) {
    const int count = env->GetArrayLength(fds);
    if (count < 1 || count > Input::maxParts || count != env->GetArrayLength(lengths)) {
        invalid(env);
        return 0;
    }
    auto input = std::make_unique<Input>();
    input->count = count;
    env->GetIntArrayRegion(fds, 0, count, input->fds);
    env->GetLongArrayRegion(lengths, 0, count, input->remaining);
    archive *reader = input->reader;
    if (!reader || archive_read_support_format_rar(reader) != ARCHIVE_OK ||
        archive_read_support_format_rar5(reader) != ARCHIVE_OK ||
        archive_read_open(reader, input.get(), nullptr, readPart, nullptr) != ARCHIVE_OK) {
        invalid(env);
        return 0;
    }
    return reinterpret_cast<jlong>(input.release());
}

// A null name without an exception means EOF. A size of -1 denotes a directory.
extern "C" JNIEXPORT jbyteArray JNICALL
Java_cc_onsei_yogurt_download_RarReader_next(JNIEnv *env, jobject, jlong handle, jlongArray size) {
    auto *reader = reinterpret_cast<Input *>(handle)->reader;
    archive_entry *entry = nullptr;
    const int status = archive_read_next_header(reader, &entry);
    if (status == ARCHIVE_EOF) return nullptr;
    if (status != ARCHIVE_OK || !entry || archive_entry_is_encrypted(entry) ||
        archive_entry_hardlink(entry) || archive_entry_symlink(entry)) {
        invalid(env);
        return nullptr;
    }
    const auto type = archive_entry_filetype(entry);
    const char *name = archive_entry_pathname_utf8(entry);
    if (!name || !*name || std::strlen(name) > 4096 ||
        (type != AE_IFDIR && type != AE_IFREG) ||
        (type == AE_IFREG && (!archive_entry_size_is_set(entry) || archive_entry_size(entry) < 0))) {
        invalid(env);
        return nullptr;
    }
    const jlong length = type == AE_IFDIR ? -1 : archive_entry_size(entry);
    env->SetLongArrayRegion(size, 0, 1, &length);
    const auto bytes = static_cast<jsize>(std::strlen(name));
    auto result = env->NewByteArray(bytes);
    if (result) env->SetByteArrayRegion(result, 0, bytes, reinterpret_cast<const jbyte *>(name));
    return result;
}

// Read through EOF even when the declared size was reached so libarchive verifies the checksum.
extern "C" JNIEXPORT jint JNICALL
Java_cc_onsei_yogurt_download_RarReader_read(JNIEnv *env, jobject, jlong handle, jbyteArray output) {
    auto *reader = reinterpret_cast<Input *>(handle)->reader;
    jbyte buffer[64 * 1024];
    const auto n = archive_read_data(reader, buffer, std::min<jsize>(sizeof(buffer), env->GetArrayLength(output)));
    if (n < 0) invalid(env);
    if (n > 0) env->SetByteArrayRegion(output, 0, n, buffer);
    return static_cast<jint>(n);
}

extern "C" JNIEXPORT void JNICALL
Java_cc_onsei_yogurt_download_RarReader_close(JNIEnv *, jobject, jlong handle) {
    delete reinterpret_cast<Input *>(handle);
}
