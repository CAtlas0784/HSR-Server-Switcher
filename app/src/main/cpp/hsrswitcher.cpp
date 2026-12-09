#include <android/log.h>
#include <cctype>
#include <cerrno>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <jni.h>
#include <sys/mman.h>
#include <unistd.h>
#include <vector>

#define LOG_TAG "HsrSwitcherNative"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

uintptr_t find_module_base(const char* target_soname) {
    FILE* fp = std::fopen("/proc/self/maps", "r");
    if (!fp) {
        LOGW("Failed to open /proc/self/maps (errno=%d)", errno);
        return 0;
    }

    char line[1024];
    uintptr_t lowest_base = 0;
    while (std::fgets(line, sizeof(line), fp)) {
        if (!std::strstr(line, target_soname)) continue;

        unsigned long start = 0;
        if (std::sscanf(line, "%lx-", &start) == 1) {
            if (lowest_base == 0 || static_cast<uintptr_t>(start) < lowest_base) {
                lowest_base = static_cast<uintptr_t>(start);
            }
        }
    }

    std::fclose(fp);
    return lowest_base;
}

bool parse_hex_bytes(const char* hex, std::vector<uint8_t>& out) {
    if (!hex) return false;
    const size_t len = std::strlen(hex);
    if (len == 0 || (len % 2) != 0) return false;

    out.clear();
    out.reserve(len / 2);

    auto hex_nibble = [](char ch, uint8_t& val) -> bool {
        if (ch >= '0' && ch <= '9') { val = static_cast<uint8_t>(ch - '0'); return true; }
        if (ch >= 'a' && ch <= 'f') { val = static_cast<uint8_t>(10 + (ch - 'a')); return true; }
        if (ch >= 'A' && ch <= 'F') { val = static_cast<uint8_t>(10 + (ch - 'A')); return true; }
        return false;
    };

    for (size_t i = 0; i < len; i += 2) {
        uint8_t hi = 0;
        uint8_t lo = 0;
        if (!hex_nibble(hex[i], hi) || !hex_nibble(hex[i + 1], lo)) {
            return false;
        }
        out.push_back(static_cast<uint8_t>((hi << 4) | lo));
    }
    return true;
}

bool apply_hex_patch_internal(const char* module_name, uintptr_t rva, const std::vector<uint8_t>& bytes) {
    if (rva == 0 || bytes.empty()) {
        return false;
    }

    const uintptr_t base = find_module_base(module_name);
    if (base == 0) {
        LOGW("Module %s is not currently mapped in memory", module_name);
        return false;
    }

    const uintptr_t target = base + rva;
    const long page_size = ::sysconf(_SC_PAGESIZE);
    if (page_size <= 0) return false;

    const uintptr_t page_mask = static_cast<uintptr_t>(page_size) - 1;
    const uintptr_t page_start = target & ~page_mask;
    const uintptr_t page_end = (target + bytes.size() + page_mask) & ~page_mask;
    const size_t span = page_end - page_start;

    if (::mprotect(reinterpret_cast<void*>(page_start), span, PROT_READ | PROT_WRITE | PROT_EXEC) != 0) {
        LOGE("mprotect RWX failed at %p (errno=%d)", reinterpret_cast<void*>(target), errno);
        return false;
    }

    std::memcpy(reinterpret_cast<void*>(target), bytes.data(), bytes.size());
    __builtin___clear_cache(reinterpret_cast<char*>(target), reinterpret_cast<char*>(target + bytes.size()));

    ::mprotect(reinterpret_cast<void*>(page_start), span, PROT_READ | PROT_EXEC);
    LOGI("Applied %zu-byte patch to %s + 0x%llx (addr=%p)",
         bytes.size(), module_name, static_cast<unsigned long long>(rva), reinterpret_cast<void*>(target));
    return true;
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_dev_hsr_localswitcher_nativebridge_NativePatchBridge_nativeFindModuleBase(
    JNIEnv* env,
    jclass /* clazz */,
    jstring module_name
) {
    if (!module_name) return 0;
    const char* name_utf = env->GetStringUTFChars(module_name, nullptr);
    if (!name_utf) return 0;
    const uintptr_t base = find_module_base(name_utf);
    env->ReleaseStringUTFChars(module_name, name_utf);
    return static_cast<jlong>(base);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_hsr_localswitcher_nativebridge_NativePatchBridge_nativeApplyHexPatch(
    JNIEnv* env,
    jclass /* clazz */,
    jstring module_name,
    jlong rva,
    jstring hex_bytes
) {
    if (!module_name || !hex_bytes || rva <= 0) return JNI_FALSE;

    const char* name_utf = env->GetStringUTFChars(module_name, nullptr);
    const char* hex_utf = env->GetStringUTFChars(hex_bytes, nullptr);
    if (!name_utf || !hex_utf) {
        if (name_utf) env->ReleaseStringUTFChars(module_name, name_utf);
        if (hex_utf) env->ReleaseStringUTFChars(hex_bytes, hex_utf);
        return JNI_FALSE;
    }

    std::vector<uint8_t> bytes;
    const bool parsed = parse_hex_bytes(hex_utf, bytes);
    const bool applied = parsed && apply_hex_patch_internal(name_utf, static_cast<uintptr_t>(rva), bytes);

    env->ReleaseStringUTFChars(module_name, name_utf);
    env->ReleaseStringUTFChars(hex_bytes, hex_utf);
    return applied ? JNI_TRUE : JNI_FALSE;
}
