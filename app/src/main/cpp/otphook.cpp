#include <dobby.h>
#include <android/log.h>
#include <jni.h>
#include <sys/mman.h>
#include <unistd.h>

#include <cstdint>
#include <memory>
#include <string>

#include "xdl_prefix.h"

import lsplant;

namespace {
bool g_ready = false;
constexpr const char *kLogTag = "MessagesOTPEnhance";

uintptr_t PageSize() {
    static const auto size = static_cast<uintptr_t>(sysconf(_SC_PAGESIZE));
    return size;
}

uintptr_t AlignUp(uintptr_t value, uintptr_t align) {
    return (value + (align - 1)) & ~(align - 1);
}

uintptr_t AlignDown(uintptr_t value, uintptr_t align) {
    return value & ~(align - 1);
}

void MakeRwx(void *addr, size_t len) {
    const uintptr_t page = PageSize();
    const uintptr_t base = AlignDown(reinterpret_cast<uintptr_t>(addr), page);
    const uintptr_t end = AlignUp(reinterpret_cast<uintptr_t>(addr) + len, page);
    ::mprotect(reinterpret_cast<void *>(base), end - base,
               PROT_READ | PROT_WRITE | PROT_EXEC);
}

void *InlineHook(void *target, void *hooker) {
    MakeRwx(target, PageSize());
    void *backup = nullptr;
    return DobbyHook(target, hooker, &backup) == 0 ? backup : nullptr;
}

bool InlineUnhook(void *func) {
    return DobbyDestroy(func) == 0;
}
}  // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ypemc_messagesotpenhance_PccHooker_nativeReady(JNIEnv *, jclass) {
    return g_ready ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jobject JNICALL
Java_com_ypemc_messagesotpenhance_PccHooker_nativeHook(JNIEnv *env, jobject thiz,
                                                       jobject target, jobject callback) {
    return g_ready ? lsplant::Hook(env, target, thiz, callback) : nullptr;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ypemc_messagesotpenhance_PccHooker_nativeUnhook(JNIEnv *env, jclass, jobject target) {
    return g_ready && lsplant::UnHook(env, target) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    JNIEnv *env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK || !env) {
        return JNI_ERR;
    }

    auto art = std::unique_ptr<void, decltype(&xdl_close)>{
            xdl_open("libart.so", XDL_DEFAULT), xdl_close};
    if (!art) {
        __android_log_print(ANDROID_LOG_WARN, kLogTag, "LSPlant: libart.so unavailable");
        return JNI_VERSION_1_6;
    }

    lsplant::InitInfo info{
        .inline_hooker = InlineHook,
        .inline_unhooker = InlineUnhook,
        .art_symbol_resolver = [&](auto symbol) -> void * {
            std::string name(symbol);
            if (void *sym = xdl_sym(art.get(), name.c_str(), nullptr)) return sym;
            return xdl_dsym(art.get(), name.c_str(), nullptr);
        },
        .art_symbol_prefix_resolver = [&](auto prefix) -> void * {
            std::string name(prefix);
            if (void *sym = xdl_sym(art.get(), name.c_str(), nullptr)) return sym;
            return xdl_dsym_prefix(art.get(), name.c_str(), nullptr);
        },
        .generated_class_name = "OtpHooker_",
        .generated_source_name = "OTP",
    };
    g_ready = lsplant::Init(env, info);
    __android_log_print(g_ready ? ANDROID_LOG_INFO : ANDROID_LOG_WARN, kLogTag,
                        "LSPlant init %s", g_ready ? "ready" : "failed");
    return JNI_VERSION_1_6;
}
