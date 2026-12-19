#include <jni.h>
#include <string>
#include <string_view>
#include <vector>
#include <cstdint>
#include <atomic>
#include <mutex>
#include <ctime>
#include <cstring>
#include <chrono>
#include <algorithm>
#include <fstream>
#include <dlfcn.h>
#include <dirent.h>
#include <fcntl.h>
#include <unistd.h>
#include <sched.h>
#include <sys/resource.h>
#include <sys/stat.h>
#include <sys/statvfs.h>
#include <android/log.h>
#include "llama.cpp/include/llama.h"
#include "llama.cpp/ggml/include/ggml-backend.h"
#include <vulkan/vulkan.h>


#define LOG_TAG "LlamaJNI"
// Use ANDROID_LOG_WARN for operational perf telemetry so OEM ROMs (ColorOS/MIUI/Harmony) do not drop logs in release builds.
#define LOGI(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static llama_model* g_model = nullptr;
static llama_context* g_ctx = nullptr;
static const llama_vocab* g_vocab = nullptr;
static llama_sampler* g_sampler = nullptr;
static ggml_threadpool_t g_threadpool = nullptr;
static ggml_threadpool_t g_threadpool_batch = nullptr;
static std::atomic<bool> g_stop_flag{false};
static int g_n_past = 0;  // Track the number of tokens already in KV cache
static std::vector<llama_token> g_cached_tokens;
static std::vector<int> g_ranked_perf_cpus;
static int g_detected_big_core_count = 0;
static std::mutex g_jni_mutex;

using ggml_threadpool_new_fn_t = ggml_threadpool_t (*)(struct ggml_threadpool_params * params);
using ggml_threadpool_free_fn_t = void (*)(ggml_threadpool_t threadpool);
using ggml_threadpool_pause_fn_t = void (*)(ggml_threadpool_t threadpool);
static ggml_threadpool_new_fn_t g_threadpool_new_fn = nullptr;
static ggml_threadpool_free_fn_t g_threadpool_free_fn = nullptr;
static ggml_threadpool_pause_fn_t g_threadpool_pause_fn = nullptr;

struct CpuCoreMetric {
    int id;
    long long hw_max_freq_khz;
    long long live_max_freq_khz;
    long long capacity;
    bool is_little_arch;
};

static long long readSysfsLong(const char* path) {
    FILE* f = fopen(path, "r");
    if (!f) return -1;
    char buf[64] = {0};
    long long val = -1;
    if (fgets(buf, sizeof(buf), f)) {
        val = atoll(buf);
    }
    fclose(f);
    return val;
}

static long long readProcSelfStatusKb(const char* key) {
    FILE* f = fopen("/proc/self/status", "r");
    if (!f) return -1;
    char line[128];
    const size_t key_len = strlen(key);
    long long val = -1;
    while (fgets(line, sizeof(line), f)) {
        if (strncmp(line, key, key_len) == 0) {
            val = atoll(line + key_len);
            break;
        }
    }
    fclose(f);
    return val;
}

static void detectRankedBigLittleCores(bool force_refresh = false) {
    if (!force_refresh && !g_ranked_perf_cpus.empty()) return;
    g_ranked_perf_cpus.clear();
    int n_cpus = static_cast<int>(sysconf(_SC_NPROCESSORS_CONF));
    if (n_cpus <= 0) n_cpus = static_cast<int>(sysconf(_SC_NPROCESSORS_ONLN));
    if (n_cpus <= 0 || n_cpus > GGML_MAX_N_THREADS) n_cpus = 8;

    std::vector<bool> little_by_part(static_cast<size_t>(n_cpus), false);
    FILE* cpuinfo = fopen("/proc/cpuinfo", "r");
    if (cpuinfo) {
        char line[256];
        int cur_proc = -1;
        while (fgets(line, sizeof(line), cpuinfo)) {
            if (strncmp(line, "processor", 9) == 0) {
                const char* colon = strchr(line, ':');
                if (colon) cur_proc = atoi(colon + 1);
            } else if (strncmp(line, "CPU part", 8) == 0 && cur_proc >= 0 && cur_proc < n_cpus) {
                const char* colon = strchr(line, ':');
                if (colon) {
                    long part = strtol(colon + 1, nullptr, 0);
                    // ARM Cortex-A53(0xd03), A55(0xd05), A510(0xd46), A520(0xd80)
                    if (part == 0xd03 || part == 0xd05 || part == 0xd46 || part == 0xd80) {
                        little_by_part[static_cast<size_t>(cur_proc)] = true;
                    }
                }
            }
        }
        fclose(cpuinfo);
    }

    std::vector<CpuCoreMetric> cores;
    cores.reserve(static_cast<size_t>(n_cpus));
    long long min_hw_freq = -1;
    long long max_hw_freq = -1;
    long long min_cap = -1;
    long long max_cap = -1;

    for (int i = 0; i < n_cpus; i++) {
        char path[128];
        snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu%d/cpufreq/cpuinfo_max_freq", i);
        long long hw_freq = readSysfsLong(path);
        snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu%d/cpufreq/scaling_max_freq", i);
        long long live_freq = readSysfsLong(path);
        if (hw_freq <= 0) hw_freq = live_freq;
        if (live_freq <= 0) live_freq = hw_freq;

        snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu%d/cpu_capacity", i);
        long long cap = readSysfsLong(path);

        if (hw_freq > 0) {
            if (min_hw_freq < 0 || hw_freq < min_hw_freq) min_hw_freq = hw_freq;
            if (hw_freq > max_hw_freq) max_hw_freq = hw_freq;
        }
        if (cap > 0) {
            if (min_cap < 0 || cap < min_cap) min_cap = cap;
            if (cap > max_cap) max_cap = cap;
        }
        cores.push_back({i, hw_freq, live_freq, cap, little_by_part[static_cast<size_t>(i)]});
    }

    const bool has_little_freq_cluster = (min_hw_freq > 0 && max_hw_freq > (min_hw_freq * 115LL) / 100LL && min_hw_freq < 2700000LL);
    const bool has_little_cap_cluster = (min_cap > 0 && max_cap > (min_cap * 125LL) / 100LL && min_cap < 600LL);
    long long top_big_live_freq = -1;
    for (auto& c : cores) {
        if (has_little_freq_cluster && c.hw_max_freq_khz > 0 && c.hw_max_freq_khz <= (min_hw_freq * 112LL) / 100LL) {
            c.is_little_arch = true;
        } else if (!has_little_freq_cluster && has_little_cap_cluster && c.capacity > 0 && c.capacity <= (min_cap * 120LL) / 100LL) {
            c.is_little_arch = true;
        }
        if (!c.is_little_arch && c.live_max_freq_khz > top_big_live_freq) {
            top_big_live_freq = c.live_max_freq_khz;
        }
    }

    // Sort cores descending by: non-little arch -> LIVE scaling_max_freq (crucial when OEM ROMs throttle Prime cores!)
    // -> hardware max_freq -> cpu_capacity -> higher core index.
    std::sort(cores.begin(), cores.end(), [](const CpuCoreMetric& a, const CpuCoreMetric& b) {
        if (a.is_little_arch != b.is_little_arch) return !a.is_little_arch;
        if (a.live_max_freq_khz != b.live_max_freq_khz) return a.live_max_freq_khz > b.live_max_freq_khz;
        if (a.hw_max_freq_khz != b.hw_max_freq_khz) return a.hw_max_freq_khz > b.hw_max_freq_khz;
        if (a.capacity != b.capacity) return a.capacity > b.capacity;
        return a.id > b.id;
    });

    int unthrottled_big = 0;
    int total_big = 0;
    for (const auto& c : cores) {
        g_ranked_perf_cpus.push_back(c.id);
        if (!c.is_little_arch) {
            total_big++;
            if (top_big_live_freq <= 0 || c.live_max_freq_khz >= (top_big_live_freq * 82LL) / 100LL) {
                unthrottled_big++;
            }
        }
    }
    // If OEM thermal/battery governor throttled specific cores (e.g. ColorOS capping Prime cores cpu6..7 to 1.65GHz
    // while cpu0..5 run at 2.19GHz), exclude the throttled cores whenever >= 4 fast unthrottled cores exist!
    int big_count = (unthrottled_big >= 4) ? unthrottled_big : total_big;
    if (big_count < 2) {
        big_count = std::max(2, std::min(6, n_cpus >= 8 ? (n_cpus - 4) : (n_cpus - 1)));
    }
    g_detected_big_core_count = big_count;
    LOGI("CPU rank refreshed: %d total, %d active unthrottled big cores (top_live=%lldkHz); order=[%d(%lld), %d(%lld), %d(%lld), %d(%lld), %d(%lld), %d(%lld)]",
         n_cpus, g_detected_big_core_count, top_big_live_freq,
         cores.size() > 0 ? cores[0].id : -1, cores.size() > 0 ? cores[0].live_max_freq_khz / 1000 : 0,
         cores.size() > 1 ? cores[1].id : -1, cores.size() > 1 ? cores[1].live_max_freq_khz / 1000 : 0,
         cores.size() > 2 ? cores[2].id : -1, cores.size() > 2 ? cores[2].live_max_freq_khz / 1000 : 0,
         cores.size() > 3 ? cores[3].id : -1, cores.size() > 3 ? cores[3].live_max_freq_khz / 1000 : 0,
         cores.size() > 4 ? cores[4].id : -1, cores.size() > 4 ? cores[4].live_max_freq_khz / 1000 : 0,
         cores.size() > 5 ? cores[5].id : -1, cores.size() > 5 ? cores[5].live_max_freq_khz / 1000 : 0);
}

static long long detectTotalDeviceRamBytes() {
    long pages = sysconf(_SC_PHYS_PAGES);
    long page_size = sysconf(_SC_PAGESIZE);
    if (pages > 0 && page_size > 0) {
        return static_cast<long long>(pages) * static_cast<long long>(page_size);
    }
    return 8LL * 1024LL * 1024LL * 1024LL;
}

static std::string detectAndroidAppPackageName() {
    FILE* f = fopen("/proc/self/cmdline", "rb");
    if (!f) return "com.aline.jier.jier";
    char buf[256] = {0};
    size_t n = fread(buf, 1, sizeof(buf) - 1, f);
    fclose(f);
    if (n == 0 || buf[0] == '\0') return "com.aline.jier.jier";
    std::string pkg(buf);
    size_t colon = pkg.find(':');
    if (colon != std::string::npos) {
        pkg.resize(colon);
    }
    return pkg.empty() ? "com.aline.jier.jier" : pkg;
}

static std::string prepareAndroidRepackCachePrefix(
        const std::string& model_path,
        long long file_bytes,
        const struct stat& st,
        const std::string& backend_tag) {
    const std::string pkg = detectAndroidAppPackageName();
    std::string base_dir = "/data/user/0/" + pkg + "/no_backup";
    struct stat dir_st{};
    if (stat(base_dir.c_str(), &dir_st) != 0) {
        mkdir(base_dir.c_str(), 0700);
        if (stat(base_dir.c_str(), &dir_st) != 0) {
            base_dir = "/data/data/" + pkg + "/no_backup";
            mkdir(base_dir.c_str(), 0700);
        }
    }
    const std::string cache_dir = base_dir + "/repack_cache";
    mkdir(cache_dir.c_str(), 0700);
    if (stat(cache_dir.c_str(), &dir_st) != 0) {
        return "";
    }

    auto fnvMix = [](uint64_t h, const void* data, size_t len) -> uint64_t {
        const uint8_t* p = static_cast<const uint8_t*>(data);
        for (size_t i = 0; i < len; i++) {
            h ^= static_cast<uint64_t>(p[i]);
            h *= 1099511628211ULL;
        }
        return h;
    };
    uint64_t hash = 14695981039346656037ULL;
    hash = fnvMix(hash, model_path.data(), model_path.size());
    hash = fnvMix(hash, &file_bytes, sizeof(file_bytes));
    hash = fnvMix(hash, &st.st_mtim.tv_sec, sizeof(st.st_mtim.tv_sec));
    hash = fnvMix(hash, &st.st_mtim.tv_nsec, sizeof(st.st_mtim.tv_nsec));
    hash = fnvMix(hash, backend_tag.data(), backend_tag.size());
    const char* ver_tag = "rpk_v2_armv8";
    hash = fnvMix(hash, ver_tag, strlen(ver_tag));

    char hex[32] = {0};
    snprintf(hex, sizeof(hex), "rpk_%016llx", static_cast<unsigned long long>(hash));
    const std::string prefix_name(hex);

    bool has_existing_ok = false;
    DIR* d = opendir(cache_dir.c_str());
    if (d != nullptr) {
        struct dirent* ent = nullptr;
        while ((ent = readdir(d)) != nullptr) {
            const std::string name(ent->d_name);
            if (name == "." || name == "..") continue;
            if (name.rfind(prefix_name, 0) == 0) {
                if (name.size() > 3 && name.substr(name.size() - 3) == ".ok") {
                    has_existing_ok = true;
                }
            } else if (name.rfind("rpk_", 0) == 0) {
                // Auto-clean stale repack cache from previous model versions
                std::string old_path = cache_dir + "/" + name;
                unlink(old_path.c_str());
            }
        }
        closedir(d);
    }

    if (!has_existing_ok) {
        struct statvfs vfs{};
        if (statvfs(cache_dir.c_str(), &vfs) == 0) {
            const uint64_t avail_bytes = static_cast<uint64_t>(vfs.f_bavail) * static_cast<uint64_t>(vfs.f_frsize);
            const uint64_t needed_bytes = static_cast<uint64_t>(std::max(512LL * 1024LL * 1024LL, (file_bytes * 68LL) / 100LL));
            if (avail_bytes < needed_bytes) {
                LOGI("Skipping file-backed CPU_REPACK cache: avail=%lluMB < needed=%lluMB",
                     static_cast<unsigned long long>(avail_bytes / (1024ULL * 1024ULL)),
                     static_cast<unsigned long long>(needed_bytes / (1024ULL * 1024ULL)));
                return "";
            }
        }
    }

    return cache_dir + "/" + prefix_name;
}

static void commitAndroidRepackCacheIfPending() {
    const char* ok_path = getenv("GGML_ANDROID_REPACK_PENDING_OK");
    const char* sz_str  = getenv("GGML_ANDROID_REPACK_PENDING_SIZE");
    if (ok_path != nullptr && ok_path[0] != '\0' && sz_str != nullptr && sz_str[0] != '\0') {
        struct OkHdr {
            uint64_t magic;
            uint64_t byte_size;
        } hdr { 0x52504B314A495A02ULL, static_cast<uint64_t>(strtoull(sz_str, nullptr, 10)) };
        if (hdr.byte_size > 0) {
            int fd = open(ok_path, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
            if (fd >= 0) {
                ssize_t written = write(fd, &hdr, sizeof(hdr));
                fsync(fd);
                close(fd);
                if (written == static_cast<ssize_t>(sizeof(hdr))) {
                    LOGI("Committed file-backed CPU_REPACK cache (%lluMB): %s",
                         static_cast<unsigned long long>(hdr.byte_size / (1024ULL * 1024ULL)), ok_path);
                } else {
                    unlink(ok_path);
                }
            }
        }
    }
    unsetenv("GGML_ANDROID_REPACK_PENDING_OK");
    unsetenv("GGML_ANDROID_REPACK_PENDING_SIZE");
}

static void destroyPersistentThreadpools() {
    if (g_ctx != nullptr) {
        llama_detach_threadpool(g_ctx);
    }
    if (g_threadpool_batch != nullptr && g_threadpool_batch != g_threadpool && g_threadpool_free_fn != nullptr) {
        g_threadpool_free_fn(g_threadpool_batch);
    }
    if (g_threadpool != nullptr && g_threadpool_free_fn != nullptr) {
        g_threadpool_free_fn(g_threadpool);
    }
    g_threadpool = nullptr;
    g_threadpool_batch = nullptr;
}

// Helper function to validate UTF-8 strings
static bool isValidUTF8(const char* str, size_t len) {
    if (!str) return false;
    
    const unsigned char* bytes = reinterpret_cast<const unsigned char*>(str);
    size_t i = 0;
    
    while (i < len) {
        unsigned char c = bytes[i];
        
        // ASCII character (0xxxxxxx)
        if ((c & 0x80) == 0) {
            i++;
            continue;
        }
        
        // Multi-byte sequence start (110xxxxx, 1110xxxx, or 11110xxx)
        int num_bytes = 0;
        if ((c & 0xE0) == 0xC0) {
            num_bytes = 2; // 110xxxxx
        } else if ((c & 0xF0) == 0xE0) {
            num_bytes = 3; // 1110xxxx
        } else if ((c & 0xF8) == 0xF0) {
            num_bytes = 4; // 11110xxx
        } else {
            // Invalid first byte
            return false;
        }
        
        // Check if we have enough bytes left
        if (i + num_bytes > len) {
            return false;
        }
        
        // Check continuation bytes (10xxxxxx)
        for (int j = 1; j < num_bytes; j++) {
            if ((bytes[i + j] & 0xC0) != 0x80) {
                return false;
            }
        }
        
        // Check for overlong encodings and invalid code points
        if (num_bytes == 2) {
            // Overlong encoding of ASCII character
            if ((c & 0x1E) == 0) return false;
        } else if (num_bytes == 3) {
            // Invalid surrogate halves (U+D800-U+DFFF)
            if (c == 0xED && (bytes[i + 1] & 0x20) == 0x20) return false;
            // Overlong encoding
            if (c == 0xE0 && (bytes[i + 1] & 0x20) == 0) return false;
        } else if (num_bytes == 4) {
            // Out of Unicode range (> U+10FFFF)
            if (c > 0xF4) return false;
            // Overlong encoding
            if (c == 0xF0 && (bytes[i + 1] & 0x30) == 0) return false;
            // Invalid code points (> U+10FFFF)
            if (c == 0xF4 && bytes[i + 1] > 0x8F) return false;
        }
        
        i += num_bytes;
    }
    
    return true;
}

// Helper function to sanitize UTF-8 strings
static std::string sanitizeUTF8(const char* str, size_t len) {
    if (!str || len == 0) return "";
    
    // First try to validate as-is
    if (isValidUTF8(str, len)) {
        return std::string(str, len);
    }
    
    // If invalid, create a sanitized version
    std::string result;
    result.reserve(len);
    
    const unsigned char* bytes = reinterpret_cast<const unsigned char*>(str);
    size_t i = 0;
    
    while (i < len) {
        unsigned char c = bytes[i];
        
        // ASCII character (0xxxxxxx)
        if ((c & 0x80) == 0) {
            result += c;
            i++;
            continue;
        }
        
        // Multi-byte sequence start
        int num_bytes = 0;
        if ((c & 0xE0) == 0xC0) {
            num_bytes = 2;
        } else if ((c & 0xF0) == 0xE0) {
            num_bytes = 3;
        } else if ((c & 0xF8) == 0xF0) {
            num_bytes = 4;
        } else {
            // Invalid first byte, replace with replacement character
            result += "\xEF\xBF\xBD"; // 
            i++;
            continue;
        }
        
        // Check if we have enough bytes left
        if (i + num_bytes > len) {
            result += "\xEF\xBF\xBD"; // 
            break;
        }
        
        // Extract the sequence
        std::string seq(reinterpret_cast<const char*>(bytes + i), num_bytes);
        
        // Validate the sequence
        if (isValidUTF8(seq.c_str(), num_bytes)) {
            result += seq;
        } else {
            // Invalid sequence, replace with replacement character
            result += "\xEF\xBF\xBD"; // 
        }
        
        i += num_bytes;
    }
    
    return result;
}

// Extract complete valid UTF-8 sequences from `pending` into `out_utf16` (proper UTF-16
// surrogate pairs for >= U+10000), leaving any incomplete trailing multi-byte sequence in
// `pending` until subsequent BPE tokens arrive. Drops malformed bytes silently instead of
// emitting U+FFFD replacement chars ("乱码").
static void consumeCompleteUtf8ToUtf16(std::string& pending, std::vector<jchar>& out_utf16) {
    out_utf16.clear();
    const size_t len = pending.size();
    const unsigned char* bytes = reinterpret_cast<const unsigned char*>(pending.data());
    size_t i = 0;

    while (i < len) {
        const unsigned char c = bytes[i];
        if (c < 0x80) {
            if (c != 0) {
                out_utf16.push_back(static_cast<jchar>(c));
            }
            i += 1;
            continue;
        }

        size_t num_bytes = 0;
        uint32_t cp = 0;
        if (c >= 0xC2 && c <= 0xDF) {
            num_bytes = 2;
            cp = c & 0x1F;
        } else if (c >= 0xE0 && c <= 0xEF) {
            num_bytes = 3;
            cp = c & 0x0F;
        } else if (c >= 0xF0 && c <= 0xF4) {
            num_bytes = 4;
            cp = c & 0x07;
        } else {
            // Invalid lead byte or stray continuation byte: skip cleanly
            i += 1;
            continue;
        }

        if (i + num_bytes > len) {
            // Incomplete multi-byte sequence at token boundary: keep for next token
            break;
        }

        bool valid = true;
        for (size_t j = 1; j < num_bytes; j++) {
            const unsigned char cont = bytes[i + j];
            if ((cont & 0xC0) != 0x80) {
                valid = false;
                break;
            }
            cp = (cp << 6) | (cont & 0x3F);
        }

        if (valid) {
            if ((num_bytes == 3 && (cp < 0x800 || (cp >= 0xD800 && cp <= 0xDFFF))) ||
                (num_bytes == 4 && (cp < 0x10000 || cp > 0x10FFFF))) {
                valid = false;
            }
        }

        if (!valid) {
            i += 1;
            continue;
        }

        if (cp <= 0xFFFF) {
            out_utf16.push_back(static_cast<jchar>(cp));
        } else {
            const uint32_t v = cp - 0x10000;
            out_utf16.push_back(static_cast<jchar>(0xD800 + (v >> 10)));
            out_utf16.push_back(static_cast<jchar>(0xDC00 + (v & 0x3FF)));
        }
        i += num_bytes;
    }

    if (i > 0) {
        pending.erase(0, i);
    }
}

static bool isChatStopPiece(const char* data, int32_t length) {
    if (length <= 0 || !data) return false;
    std::string_view sv(data, static_cast<size_t>(length));
    return sv == "<turn|>" || sv == "<|turn>" || sv == "<eos>" ||
           sv == "<end_of_turn>" ||
           sv == "<|im_end|>" ||
           sv == "<|endoftext|>" ||
           sv == "<|im_start|>" ||
           sv == "<|eot_id|>" ||
           sv == "<|end_of_text|>";
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_aline_jier_jier_ai_LlamaJniBridge_nativeDetectGpu(
        JNIEnv* env, jobject /* this */, jlongArray outStats) {

    // Zero out output array as safe default (-1 = unknown)
    jlong defaults[2] = {-1L, -1L};
    env->SetLongArrayRegion(outStats, 0, 2, defaults);

    // Minimal instance �?no extensions, no validation layers (crash risk on some devices)
    VkApplicationInfo appInfo{};
    appInfo.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    appInfo.apiVersion = VK_API_VERSION_1_0;

    VkInstanceCreateInfo createInfo{};
    createInfo.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    createInfo.pApplicationInfo = &appInfo;
    createInfo.enabledExtensionCount = 0;
    createInfo.ppEnabledExtensionNames = nullptr;
    createInfo.enabledLayerCount = 0;
    createInfo.ppEnabledLayerNames = nullptr;

    VkInstance instance = VK_NULL_HANDLE;
    if (vkCreateInstance(&createInfo, nullptr, &instance) != VK_SUCCESS) {
        LOGI("nativeDetectGpu: vkCreateInstance failed �?no Vulkan");
        return nullptr;
    }

    // Enumerate physical devices
    uint32_t deviceCount = 0;
    vkEnumeratePhysicalDevices(instance, &deviceCount, nullptr);
    if (deviceCount == 0) {
        LOGI("nativeDetectGpu: no physical devices found");
        vkDestroyInstance(instance, nullptr);
        return nullptr;
    }

    std::vector<VkPhysicalDevice> devices(deviceCount);
    vkEnumeratePhysicalDevices(instance, &deviceCount, devices.data());

    // Select device with the largest device-local memory heap
    VkPhysicalDevice bestDevice = VK_NULL_HANDLE;
    VkDeviceSize bestHeapSize = 0;

    for (auto& dev : devices) {
        VkPhysicalDeviceMemoryProperties memProps{};
        vkGetPhysicalDeviceMemoryProperties(dev, &memProps);
        for (uint32_t i = 0; i < memProps.memoryHeapCount; i++) {
            if ((memProps.memoryHeaps[i].flags & VK_MEMORY_HEAP_DEVICE_LOCAL_BIT) &&
                memProps.memoryHeaps[i].size > bestHeapSize) {
                bestHeapSize = memProps.memoryHeaps[i].size;
                bestDevice = dev;
            }
        }
    }

    if (bestDevice == VK_NULL_HANDLE) {
        LOGI("nativeDetectGpu: no device-local memory found");
        vkDestroyInstance(instance, nullptr);
        return nullptr;
    }

    // Check for compute queue support
    uint32_t queueFamilyCount = 0;
    vkGetPhysicalDeviceQueueFamilyProperties(bestDevice, &queueFamilyCount, nullptr);
    std::vector<VkQueueFamilyProperties> queueFamilies(queueFamilyCount);
    vkGetPhysicalDeviceQueueFamilyProperties(bestDevice, &queueFamilyCount, queueFamilies.data());

    bool hasComputeQueue = false;
    for (auto& qf : queueFamilies) {
        if (qf.queueFlags & VK_QUEUE_COMPUTE_BIT) {
            hasComputeQueue = true;
            break;
        }
    }

    if (!hasComputeQueue) {
        LOGI("nativeDetectGpu: no compute queue �?GPU not usable for inference");
        vkDestroyInstance(instance, nullptr);
        return nullptr;
    }

    // Read device properties
    VkPhysicalDeviceProperties props{};
    vkGetPhysicalDeviceProperties(bestDevice, &props);

    // Populate outStats
    jlong stats[2];
    stats[0] = static_cast<jlong>(props.apiVersion);
    stats[1] = static_cast<jlong>(bestHeapSize);
    env->SetLongArrayRegion(outStats, 0, 2, stats);

    LOGI("nativeDetectGpu: GPU='%s' apiVersion=%u heapSize=%llu hasCompute=%d",
         props.deviceName,
         props.apiVersion,
         (unsigned long long)bestHeapSize,
         hasComputeQueue ? 1 : 0);

    vkDestroyInstance(instance, nullptr);
    return env->NewStringUTF(props.deviceName);
}

static std::string g_active_backend_desc;
static std::string g_last_perf_summary;
static bool g_has_vulkan_gpu = false;
static size_t g_vulkan_total_bytes = 0;

static void ensureGgmlBackendsLoaded() {
    if (ggml_backend_reg_count() > 0) {
        return;
    }
    Dl_info dl_info{};
    if (dladdr(reinterpret_cast<const void*>(&ensureGgmlBackendsLoaded), &dl_info) != 0 && dl_info.dli_fname) {
        std::string so_path(dl_info.dli_fname);
        size_t slash = so_path.find_last_of('/');
        if (slash != std::string::npos) {
            std::string native_dir = so_path.substr(0, slash);
            LOGI("Loading ggml backends from native dir: %s", native_dir.c_str());
            ggml_backend_load_all_from_path(native_dir.c_str());
        }
    }
    if (ggml_backend_reg_count() == 0) {
        ggml_backend_load_all();
    }
    ggml_backend_dev_t cpu_dev = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU);
    if (cpu_dev) {
        const char* desc = ggml_backend_dev_description(cpu_dev);
        g_active_backend_desc = desc ? desc : "CPU";
        ggml_backend_reg_t cpu_reg = ggml_backend_dev_backend_reg(cpu_dev);
        if (cpu_reg) {
            g_threadpool_new_fn = reinterpret_cast<ggml_threadpool_new_fn_t>(
                ggml_backend_reg_get_proc_address(cpu_reg, "ggml_threadpool_new"));
            g_threadpool_free_fn = reinterpret_cast<ggml_threadpool_free_fn_t>(
                ggml_backend_reg_get_proc_address(cpu_reg, "ggml_threadpool_free"));
            g_threadpool_pause_fn = reinterpret_cast<ggml_threadpool_pause_fn_t>(
                ggml_backend_reg_get_proc_address(cpu_reg, "ggml_threadpool_pause"));
            if (g_threadpool_new_fn != nullptr) {
                Dl_info cpu_dl{};
                if (dladdr(reinterpret_cast<const void*>(g_threadpool_new_fn), &cpu_dl) != 0 && cpu_dl.dli_fname) {
                    std::string cpath(cpu_dl.dli_fname);
                    size_t cslash = cpath.find_last_of('/');
                    std::string cbase = (cslash != std::string::npos) ? cpath.substr(cslash + 1) : cpath;
                    g_active_backend_desc += " [" + cbase + "]";
                }
            }
        }
        LOGI("Active CPU backend: %s (threadpool_api=%d)",
             g_active_backend_desc.c_str(), g_threadpool_new_fn != nullptr ? 1 : 0);
    }
    ggml_backend_dev_t gpu_dev = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_GPU);
    if (!gpu_dev) {
        gpu_dev = ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_IGPU);
    }
    if (gpu_dev) {
        const char* gdesc = ggml_backend_dev_description(gpu_dev);
        size_t free_b = 0, total_b = 0;
        ggml_backend_dev_memory(gpu_dev, &free_b, &total_b);
        g_has_vulkan_gpu = true;
        g_vulkan_total_bytes = total_b;
        std::string gpu_label = gdesc ? gdesc : "Vulkan GPU";
        g_active_backend_desc = gpu_label + " (Vulkan GPU) + " + g_active_backend_desc;
        LOGI("Active Vulkan GPU backend: '%s' (free=%zuMB, total=%zuMB)",
             gpu_label.c_str(), free_b / (1024 * 1024), total_b / (1024 * 1024));
    }
    detectRankedBigLittleCores();
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_aline_jier_jier_ai_LlamaJniBridge_nativeBackendInfo(
        JNIEnv* env, jobject /* this */) {
    std::lock_guard<std::mutex> lock(g_jni_mutex);
    ensureGgmlBackendsLoaded();
    return env->NewStringUTF(g_active_backend_desc.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_aline_jier_jier_ai_LlamaJniBridge_nativeLastPerfSummary(
        JNIEnv* env, jobject /* this */) {
    std::lock_guard<std::mutex> lock(g_jni_mutex);
    return env->NewStringUTF(g_last_perf_summary.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_aline_jier_jier_ai_LlamaJniBridge_nativeLoadModel(
    JNIEnv* env, jobject thiz,
    jstring path, jlong n_threads, jlong n_threads_batch, jlong ctx_size, jlong n_gpu_layers,
    jobject progress_callback) {
    
    std::lock_guard<std::mutex> lock(g_jni_mutex);
    ensureGgmlBackendsLoaded();
    detectRankedBigLittleCores(/*force_refresh=*/true);
    destroyPersistentThreadpools();
    if (g_sampler) { llama_sampler_free(g_sampler); g_sampler = nullptr; }
    if (g_ctx) { llama_free(g_ctx); g_ctx = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
    g_vocab = nullptr;
    g_n_past = 0;
    g_cached_tokens.clear();

    // Pin loader thread onto fastest unthrottled cores during repacking too!
#if defined(__linux__)
    cpu_set_t prev_load_mask;
    CPU_ZERO(&prev_load_mask);
    const bool saved_load_affinity = (sched_getaffinity(0, sizeof(cpu_set_t), &prev_load_mask) == 0);
    if (!g_ranked_perf_cpus.empty()) {
        cpu_set_t load_mask;
        CPU_ZERO(&load_mask);
        const int pin_count = std::min(static_cast<int>(g_ranked_perf_cpus.size()), std::max(2, g_detected_big_core_count));
        for (int i = 0; i < pin_count; i++) {
            CPU_SET(g_ranked_perf_cpus[static_cast<size_t>(i)], &load_mask);
        }
        sched_setaffinity(0, sizeof(cpu_set_t), &load_mask);
    }
    struct LoadAffinityGuard {
        bool active;
        cpu_set_t mask;
        ~LoadAffinityGuard() { if (active) sched_setaffinity(0, sizeof(cpu_set_t), &mask); }
    } load_affinity_guard{saved_load_affinity, prev_load_mask};
#endif

    const auto load_start = std::chrono::steady_clock::now();
    const char* model_path = env->GetStringUTFChars(path, nullptr);
    struct stat st{};
    long long file_bytes = (stat(model_path, &st) == 0) ? static_cast<long long>(st.st_size) : 0LL;
    const long long total_ram = detectTotalDeviceRamBytes();
    std::string model_path_copy(model_path);
    env->ReleaseStringUTFChars(path, model_path);

    // Back CPU_REPACK (ARMv8.6 i8mm q4_K_8x8 / dotprod q4_K_8x4) with a file-backed MAP_SHARED RssFile cache:
    // ColorOS/Android ZRAM swaps anonymous heap > 2.0GB (RssAnon), whereas file-backed RssFile stays 100% resident
    // in physical LPDDR5X RAM with ~0MB VmSwap AND subsequent cold launches load pre-repacked weights in <0.5s!
    const std::string repack_cache_prefix = (file_bytes > 0)
        ? prepareAndroidRepackCachePrefix(model_path_copy, file_bytes, st, g_active_backend_desc)
        : "";
    if (!repack_cache_prefix.empty()) {
        setenv("GGML_ANDROID_REPACK_CACHE_PREFIX", repack_cache_prefix.c_str(), 1);
    } else {
        unsetenv("GGML_ANDROID_REPACK_CACHE_PREFIX");
    }
    unsetenv("GGML_ANDROID_REPACK_PENDING_OK");
    unsetenv("GGML_ANDROID_REPACK_PENDING_SIZE");
    setenv("GGML_ANDROID_REPACK_CACHE_HIT", "0", 1);

    const long long min_ram_for_repack = !repack_cache_prefix.empty()
        ? (7200LL * 1024LL * 1024LL)
        : ((file_bytes >= 3500000000LL) ? (15000LL * 1024LL * 1024LL) : (11500LL * 1024LL * 1024LL));
    const bool enable_repack_bufts = total_ram >= min_ram_for_repack;

    // Leave at least 1 big core free on 8-core SoCs so OS/UI/FUSE MediaProvider never preempts a ggml_barrier worker!
    const int32_t max_big_decode = (g_detected_big_core_count >= 7) ? 7 : 6;
    const int32_t effective_decode_threads = (g_detected_big_core_count >= 2)
        ? std::min(max_big_decode, g_detected_big_core_count)
        : static_cast<int32_t>(n_threads);
    const int32_t effective_batch_threads = (g_detected_big_core_count >= 4)
        ? std::max(effective_decode_threads, std::min(8, g_detected_big_core_count))
        : std::max(effective_decode_threads, static_cast<int32_t>(n_threads_batch > 0 ? n_threads_batch : effective_decode_threads));

    // Prefer file-backed ARMv8.6 i8mm / multi-big-core CPU_REPACK over mobile UMA Vulkan when repack cache is active:
    // Mobile Adreno UMA shares the same LPDDR5X bus while requiring ~9 KGSL submits/token (~10 tok/s), whereas
    // file-backed CPU_REPACK runs bit-exact IEEE-754 + i8mm vmmlaq_s32 directly out of RssFile RAM with zero swap!
    std::vector<int32_t> gpu_layer_candidates;
    if (!enable_repack_bufts && n_gpu_layers > 0 && g_has_vulkan_gpu) {
        gpu_layer_candidates.push_back(static_cast<int32_t>(n_gpu_layers));
    }
    gpu_layer_candidates.push_back(0);

    const uint32_t tuned_ctx = (file_bytes >= 4000000000LL && ctx_size > 1536) ? 1536U : static_cast<uint32_t>(ctx_size);
    int32_t active_ngl = 0;

    for (int32_t try_ngl : gpu_layer_candidates) {
        LOGI("Loading model: %s (size=%lldMB, ram=%lldMB, backend='%s', tryGpuLayers=%d, decodeThreads=%d, batchThreads=%d, extraBufts=%d)",
             model_path_copy.c_str(), file_bytes / (1024LL * 1024LL), total_ram / (1024LL * 1024LL),
             g_active_backend_desc.c_str(), try_ngl, effective_decode_threads, effective_batch_threads,
             enable_repack_bufts ? 1 : 0);

        ggml_backend_dev_t cpu_only_devs[2] = {
            ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU),
            nullptr
        };
        llama_model_params model_params = llama_model_default_params();
        model_params.n_gpu_layers = try_ngl;
        model_params.use_mmap = true;
        model_params.use_extra_bufts = enable_repack_bufts;
        if (try_ngl == 0 && cpu_only_devs[0] != nullptr) {
            model_params.devices = cpu_only_devs;
        }

        g_model = llama_model_load_from_file(model_path_copy.c_str(), model_params);
        if (!g_model) {
            LOGE("llama_model_load_from_file failed with n_gpu_layers=%d, trying fallback...", try_ngl);
            continue;
        }

        llama_context_params ctx_params = llama_context_default_params();
        ctx_params.n_ctx = tuned_ctx;
        ctx_params.n_threads = effective_decode_threads;
        ctx_params.n_threads_batch = effective_batch_threads;
        ctx_params.n_batch = 512;
        ctx_params.n_ubatch = 512;
        ctx_params.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
        if (try_ngl == 0) {
            ctx_params.op_offload = false;
        }
        ctx_params.no_perf = true;

        g_ctx = llama_init_from_model(g_model, ctx_params);
        if (!g_ctx) {
            LOGE("llama_init_from_model failed with n_gpu_layers=%d, trying fallback...", try_ngl);
            llama_model_free(g_model);
            g_model = nullptr;
            continue;
        }
        active_ngl = try_ngl;
        commitAndroidRepackCacheIfPending();
        const char* hit_env = getenv("GGML_ANDROID_REPACK_CACHE_HIT");
        LOGI("CPU_REPACK cache status: enabled=%d, hit=%s, prefix='%s'",
             enable_repack_bufts ? 1 : 0,
             (hit_env != nullptr ? hit_env : "0"),
             repack_cache_prefix.c_str());
        break;
    }

    if (!g_model || !g_ctx) {
        LOGE("Failed to load model / create context across all fallbacks");
        if (g_model) { llama_model_free(g_model); g_model = nullptr; }
        jclass exception = env->FindClass("java/lang/RuntimeException");
        env->ThrowNew(exception, "Failed to load model");
        return;
    }
    LOGI("Context initialized with n_gpu_layers=%d, n_ctx=%u", active_ngl, tuned_ctx);

    // Attach persistent Big/Prime-pinned ggml threadpools so ggml never falls back to disposable_threadpool per token!
    if (g_threadpool_new_fn != nullptr) {
        struct ggml_threadpool_params tp_decode = ggml_threadpool_params_default(effective_decode_threads);
        tp_decode.prio = GGML_SCHED_PRIO_HIGH;
        tp_decode.poll = 35;
        if (static_cast<int>(g_ranked_perf_cpus.size()) >= effective_decode_threads) {
            memset(tp_decode.cpumask, 0, sizeof(tp_decode.cpumask));
            for (int i = 0; i < effective_decode_threads; i++) {
                int core_id = g_ranked_perf_cpus[static_cast<size_t>(i)];
                if (core_id >= 0 && core_id < GGML_MAX_N_THREADS) {
                    tp_decode.cpumask[core_id] = true;
                }
            }
            tp_decode.strict_cpu = true;
        }
        g_threadpool = g_threadpool_new_fn(&tp_decode);

        if (effective_batch_threads != effective_decode_threads) {
            struct ggml_threadpool_params tp_batch = ggml_threadpool_params_default(effective_batch_threads);
            tp_batch.prio = GGML_SCHED_PRIO_HIGH;
            tp_batch.poll = 50;
            if (static_cast<int>(g_ranked_perf_cpus.size()) >= effective_batch_threads) {
                memset(tp_batch.cpumask, 0, sizeof(tp_batch.cpumask));
                for (int i = 0; i < effective_batch_threads; i++) {
                    int core_id = g_ranked_perf_cpus[static_cast<size_t>(i)];
                    if (core_id >= 0 && core_id < GGML_MAX_N_THREADS) {
                        tp_batch.cpumask[core_id] = true;
                    }
                }
                tp_batch.strict_cpu = true;
            }
            g_threadpool_batch = g_threadpool_new_fn(&tp_batch);
        } else {
            g_threadpool_batch = g_threadpool;
        }

        if (g_threadpool != nullptr) {
            llama_attach_threadpool(g_ctx, g_threadpool, g_threadpool_batch ? g_threadpool_batch : g_threadpool);
            if (g_threadpool_pause_fn != nullptr) {
                g_threadpool_pause_fn(g_threadpool);
                if (g_threadpool_batch != nullptr && g_threadpool_batch != g_threadpool) {
                    g_threadpool_pause_fn(g_threadpool_batch);
                }
            }
            LOGI("Attached persistent big-core threadpool (decode=%d, batch=%d, strict_cpu=%d)",
                 effective_decode_threads, effective_batch_threads, tp_decode.strict_cpu ? 1 : 0);
        }
    }

    // Get vocab for tokenization
    g_vocab = llama_model_get_vocab(g_model);
    LOGI("Vocab initialized: %p", (void*)g_vocab);
    
    if (!g_vocab) {
        llama_free(g_ctx);
        llama_model_free(g_model);
        g_ctx = nullptr;
        g_model = nullptr;
        jclass exception = env->FindClass("java/lang/RuntimeException");
        env->ThrowNew(exception, "Failed to get vocab from model");
        return;
    }
    
    // Reset KV cache position counter for new model
    g_n_past = 0;
    g_cached_tokens.clear();

    // Report progress completion
    if (progress_callback) {
        jclass callbackClass = env->GetObjectClass(progress_callback);
        jmethodID invokeMethod = env->GetMethodID(callbackClass, "invoke", "(Ljava/lang/Object;)Ljava/lang/Object;");
        
        // Create Double object for 1.0
        jclass doubleClass = env->FindClass("java/lang/Double");
        jmethodID doubleConstructor = env->GetMethodID(doubleClass, "<init>", "(D)V");
        jobject doubleObj = env->NewObject(doubleClass, doubleConstructor, 1.0);
        
        env->CallObjectMethod(progress_callback, invokeMethod, doubleObj);
        env->DeleteLocalRef(doubleObj);
        env->DeleteLocalRef(callbackClass);
    }

    const auto load_end = std::chrono::steady_clock::now();
    const double load_sec = std::chrono::duration<double>(load_end - load_start).count();
    LOGI("Model loaded in %.2fs (VmRSS=%lldMB, RssAnon=%lldMB, RssFile=%lldMB, VmSwap=%lldMB)",
         load_sec,
         readProcSelfStatusKb("VmRSS:") / 1024LL,
         readProcSelfStatusKb("RssAnon:") / 1024LL,
         readProcSelfStatusKb("RssFile:") / 1024LL,
         readProcSelfStatusKb("VmSwap:") / 1024LL);
}

static jobject g_token_callback = nullptr;

extern "C" JNIEXPORT void JNICALL
Java_com_aline_jier_jier_ai_LlamaJniBridge_nativeGenerate(
    JNIEnv* env, jobject thiz,
    jstring prompt, jlong max_tokens, 
    jdouble temperature, jdouble top_p, jlong top_k, jdouble min_p, jdouble typical_p,
    jdouble repeat_penalty, jdouble frequency_penalty, jdouble presence_penalty, jlong repeat_last_n,
    jlong mirostat, jdouble mirostat_tau, jdouble mirostat_eta,
    jlong seed, jboolean penalize_newline,
    jobject token_callback) {
    
    std::lock_guard<std::mutex> lock(g_jni_mutex);
    // Pin Thread 0 (the calling Dispatchers.IO / Service thread) onto the Big/Prime cluster during active inference
    // so it never stalls the ggml barrier on a Little core, and restore its original mask on scope exit.
#if defined(__linux__)
    // Save caller thread's original CPU affinity so ggml_graph_compute's 1-to-1 workers[0] pinning
    // does not remain permanently locked onto a single CPU core after JNI returns to Kotlin Dispatchers.IO.
    cpu_set_t prev_cpu_mask;
    CPU_ZERO(&prev_cpu_mask);
    const bool saved_prev_affinity = (sched_getaffinity(0, sizeof(cpu_set_t), &prev_cpu_mask) == 0);
    struct ThreadAffinityRestoreGuard {
        bool active;
        cpu_set_t mask;
        ~ThreadAffinityRestoreGuard() {
            setpriority(PRIO_PROCESS, 0, 0);
            if (active) {
                sched_setaffinity(0, sizeof(cpu_set_t), &mask);
            }
        }
    } affinity_guard{saved_prev_affinity, prev_cpu_mask};
#endif

    if (g_token_callback != nullptr) {
        env->DeleteGlobalRef(g_token_callback);
        g_token_callback = nullptr;
    }
    g_token_callback = env->NewGlobalRef(token_callback);
    
    if (!g_model || !g_ctx || !g_vocab) {
        jclass exception = env->FindClass("java/lang/IllegalStateException");
        env->ThrowNew(exception, "Model not loaded");
        return;
    }

    // Clear memory from previous generation to start fresh
    const char* prompt_str = env->GetStringUTFChars(prompt, nullptr);
    g_stop_flag = false;
    
    const int prompt_len = strlen(prompt_str);
    LOGI("Tokenizing prompt (length: %d bytes)", prompt_len);

    // Sanitize the UTF-8 string before tokenizing
    std::string sanitized_prompt = sanitizeUTF8(prompt_str, prompt_len);
    const char* sanitized_cstr = sanitized_prompt.c_str();
    const int sanitized_len = sanitized_prompt.length();
    
    // Tokenize prompt - when tokens is NULL, llama_tokenize returns NEGATIVE count
    const int n_prompt_tokens = -llama_tokenize(g_vocab, sanitized_cstr, sanitized_len, nullptr, 0, true, true);
    LOGI("Token count: %d", n_prompt_tokens);
    
    if (n_prompt_tokens <= 0) {
        env->ReleaseStringUTFChars(prompt, prompt_str);
        jclass exception = env->FindClass("java/lang/RuntimeException");
        char error_msg[256];
        snprintf(error_msg, sizeof(error_msg), "Failed to tokenize prompt (got %d tokens)", n_prompt_tokens);
        env->ThrowNew(exception, error_msg);
        return;
    }
    std::vector<llama_token> tokens(n_prompt_tokens);
    const int actual_tokens = llama_tokenize(g_vocab, sanitized_cstr, sanitized_len, tokens.data(), tokens.size(), true, true);
    if (actual_tokens < 0) {
        env->ReleaseStringUTFChars(prompt, prompt_str);
        jclass exception = env->FindClass("java/lang/RuntimeException");
        env->ThrowNew(exception, "Failed to tokenize prompt");
        return;
    }
    tokens.resize(actual_tokens);
    env->ReleaseStringUTFChars(prompt, prompt_str);

    const int n_ctx = llama_n_ctx(g_ctx);
    llama_memory_t mem = llama_get_memory(g_ctx);

    // SWA-safe KV cache prefix reuse:
    // Gemma 4 uses hybrid full_attention + 512-token sliding_attention layers.
    // Reuse shared system/digest prefix [0..common) only when SWA ring buffer has not evicted
    // past `common` (evicted tail < 448 tokens) and total prompt + max_tokens fits in n_ctx.
    int common = 0;
    const int max_reusable = std::min((int)g_cached_tokens.size(), (int)tokens.size() - 1);
    while (common < max_reusable && g_cached_tokens[common] == tokens[common]) {
        common++;
    }
    const int evicted_tail = g_n_past - common;
    const bool can_reuse_prefix =
        mem != nullptr &&
        common > 0 &&
        evicted_tail >= 0 &&
        evicted_tail < 448 &&
        ((int)tokens.size() + (int)max_tokens + 16 <= n_ctx);

    if (can_reuse_prefix && llama_memory_seq_rm(mem, 0, common, -1)) {
        g_cached_tokens.resize(common);
        g_n_past = common;
        LOGI("KV prefix reuse hit: reused %d/%d prompt tokens (trimmed %d tail tokens)",
             common, (int)tokens.size(), evicted_tail);
    } else {
        if (mem != nullptr) {
            llama_memory_seq_rm(mem, 0, 0, -1);
        }
        g_cached_tokens.clear();
        g_n_past = 0;
        common = 0;
    }
    const int reused_prefix_tokens = common;

    // Process only uncached suffix tokens[common .. tokens.size()) in batches capped to llama_n_batch(g_ctx)
    const int ctx_n_batch = static_cast<int>(llama_n_batch(g_ctx));
    const int max_batch_size = (ctx_n_batch > 0) ? std::min(512, ctx_n_batch) : 256;
    int tokens_processed = common;
    const int new_prompt_tokens = (int)tokens.size() - common;

    llama_batch batch = llama_batch_init(max_batch_size, 0, 1);

    LOGI("Context size: %d, decoding %d new tokens from pos %d", n_ctx, new_prompt_tokens, common);
    const auto prefill_start = std::chrono::steady_clock::now();

    while (tokens_processed < (int)tokens.size()) {
        batch.n_tokens = 0;
        int batch_size = std::min((int)tokens.size() - tokens_processed, max_batch_size);

        for (int i = 0; i < batch_size; i++) {
            batch.token[batch.n_tokens] = tokens[tokens_processed + i];
            batch.pos[batch.n_tokens] = tokens_processed + i;
            batch.n_seq_id[batch.n_tokens] = 1;
            batch.seq_id[batch.n_tokens][0] = 0;
            batch.logits[batch.n_tokens] = (tokens_processed + i == (int)tokens.size() - 1);
            batch.n_tokens++;
        }

        int decode_result = llama_decode(g_ctx, batch);
        if (decode_result != 0) {
            if (mem != nullptr) llama_memory_seq_rm(mem, 0, 0, -1);
            g_cached_tokens.clear();
            g_n_past = 0;
            if (g_token_callback != nullptr) { env->DeleteGlobalRef(g_token_callback); g_token_callback = nullptr; }
            LOGE("DECODE FAILED! Result code: %d", decode_result);
            llama_batch_free(batch);
            jclass exception = env->FindClass("java/lang/RuntimeException");
            env->ThrowNew(exception, "Failed to decode prompt");
            return;
        }
        for (int i = 0; i < batch_size; i++) {
            g_cached_tokens.push_back(tokens[tokens_processed + i]);
        }
        tokens_processed += batch_size;
    }

    const auto prefill_end = std::chrono::steady_clock::now();
    const double prefill_sec = std::chrono::duration<double>(prefill_end - prefill_start).count();
    const double prefill_tps = (prefill_sec > 0.001 && new_prompt_tokens > 0) ? (new_prompt_tokens / prefill_sec) : 0.0;
    LOGI("Decode successful! Processed %d new prompt tokens (reused %d) in %.2fs (%.1f t/s)",
         new_prompt_tokens, reused_prefix_tokens, prefill_sec, prefill_tps);

    // Update position counter after decoding the whole prompt
    g_n_past = (int)tokens.size();

    // Create sampler chain with all parameters
    if (g_sampler) {
        llama_sampler_free(g_sampler);
    }
    
    // Use seed or current time
    uint32_t sampler_seed = (seed >= 0) ? static_cast<uint32_t>(seed) : static_cast<uint32_t>(time(nullptr));
    
    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    g_sampler = llama_sampler_chain_init(sparams);

    // IMPORTANT for Gemma 4's 262,144-token vocabulary (see llama.h warning on llama_sampler_init_penalties):
    // Apply top-k truncation FIRST so penalties/top-p/min-p/softmax operate on ~40 candidates instead of 262,144!
    if (temperature <= 0.05f) {
        if (repeat_penalty != 1.0f || frequency_penalty != 0.0f || presence_penalty != 0.0f) {
            llama_sampler_chain_add(g_sampler, llama_sampler_init_top_k(top_k > 0 ? static_cast<int32_t>(top_k) : 32));
            llama_sampler_chain_add(g_sampler, llama_sampler_init_penalties(
                repeat_last_n,
                repeat_penalty,
                frequency_penalty,
                presence_penalty
            ));
        }
        llama_sampler_chain_add(g_sampler, llama_sampler_init_greedy());
    } else {
        if (mirostat == 1) {
            if (repeat_penalty != 1.0f || frequency_penalty != 0.0f || presence_penalty != 0.0f) {
                llama_sampler_chain_add(g_sampler, llama_sampler_init_penalties(
                    repeat_last_n, repeat_penalty, frequency_penalty, presence_penalty));
            }
            llama_sampler_chain_add(g_sampler, llama_sampler_init_mirostat(
                llama_vocab_n_tokens(g_vocab),
                sampler_seed,
                mirostat_tau,
                mirostat_eta,
                100
            ));
        } else if (mirostat == 2) {
            if (repeat_penalty != 1.0f || frequency_penalty != 0.0f || presence_penalty != 0.0f) {
                llama_sampler_chain_add(g_sampler, llama_sampler_init_penalties(
                    repeat_last_n, repeat_penalty, frequency_penalty, presence_penalty));
            }
            llama_sampler_chain_add(g_sampler, llama_sampler_init_mirostat_v2(
                sampler_seed,
                mirostat_tau,
                mirostat_eta
            ));
        } else {
            const int32_t effective_top_k = (top_k > 0) ? static_cast<int32_t>(top_k) : 64;
            llama_sampler_chain_add(g_sampler, llama_sampler_init_top_k(effective_top_k));
            if (repeat_penalty != 1.0f || frequency_penalty != 0.0f || presence_penalty != 0.0f) {
                llama_sampler_chain_add(g_sampler, llama_sampler_init_penalties(
                    repeat_last_n,
                    repeat_penalty,
                    frequency_penalty,
                    presence_penalty
                ));
            }
            if (typical_p < 1.0f) {
                llama_sampler_chain_add(g_sampler, llama_sampler_init_typical(typical_p, 1));
            }
            if (top_p < 1.0f) {
                llama_sampler_chain_add(g_sampler, llama_sampler_init_top_p(top_p, 1));
            }
            if (min_p > 0.0f && min_p < 1.0f) {
                llama_sampler_chain_add(g_sampler, llama_sampler_init_min_p(min_p, 1));
            }
            llama_sampler_chain_add(g_sampler, llama_sampler_init_temp(temperature));
            llama_sampler_chain_add(g_sampler, llama_sampler_init_dist(sampler_seed));
        }
    }

    // Get callback method
    jclass callbackClass = env->GetObjectClass(token_callback);
    jmethodID invokeMethod = env->GetMethodID(callbackClass, "invoke", "(Ljava/lang/Object;)Ljava/lang/Object;");

    // Buffer incomplete multi-byte UTF-8 sequences across tokens so CJK & emoji never turn into U+FFFD
    std::string pending_utf8;
    std::vector<char> piece_buf(256);
    std::vector<jchar> utf16_out;

    // Generation loop
    LOGI("Starting generation loop: max_tokens=%lld", static_cast<long long>(max_tokens));
    const auto gen_start = std::chrono::steady_clock::now();
    int generated_tokens = 0;
    for (int i = 0; i < max_tokens && !g_stop_flag; i++) {
        // Sample next token
        llama_token new_token_id = llama_sampler_sample(g_sampler, g_ctx, -1);

        // Check for end of generation (EOS/EOD tokens)
        if (llama_vocab_is_eog(g_vocab, new_token_id)) {
            LOGI("EOS token detected, ending generation.");
            break;
        }

        generated_tokens++;

        // Decode token to raw bytes (with dynamic sizing if piece > 256 bytes)
        int32_t length = llama_token_to_piece(g_vocab, new_token_id, piece_buf.data(), static_cast<int32_t>(piece_buf.size()), 0, true);
        if (length < 0) {
            const int32_t needed = -length;
            if (needed > 0 && needed <= 4096) {
                piece_buf.resize(static_cast<size_t>(needed));
                length = llama_token_to_piece(g_vocab, new_token_id, piece_buf.data(), needed, 0, true);
            }
        }

        if (length > 0) {
            if (isChatStopPiece(piece_buf.data(), length)) {
                LOGI("Chat stop token piece detected, ending generation.");
                break;
            }
            pending_utf8.append(piece_buf.data(), static_cast<size_t>(length));
            consumeCompleteUtf8ToUtf16(pending_utf8, utf16_out);
            if (!utf16_out.empty()) {
                jstring token_str = env->NewString(utf16_out.data(), static_cast<jsize>(utf16_out.size()));
                if (token_str != nullptr) {
                    env->CallObjectMethod(g_token_callback, invokeMethod, token_str);
                    env->DeleteLocalRef(token_str);
                }
            }
        }

        if (i + 1 >= max_tokens || g_stop_flag) {
            break;
        }

        // Prepare next batch
        batch.n_tokens = 0;
        batch.token[batch.n_tokens] = new_token_id;
        batch.pos[batch.n_tokens] = g_n_past;
        batch.n_seq_id[batch.n_tokens] = 1;
        batch.seq_id[batch.n_tokens][0] = 0;
        batch.logits[batch.n_tokens] = true;
        batch.n_tokens++;

        if (llama_decode(g_ctx, batch) != 0) {
            LOGE("Failed to decode after sampling token %d", i + 1);
            break;
        }

        g_cached_tokens.push_back(new_token_id);
        g_n_past++;
    }
    const auto gen_end = std::chrono::steady_clock::now();
    const double gen_sec = std::chrono::duration<double>(gen_end - gen_start).count();
    const double gen_tps = (gen_sec > 0.001 && generated_tokens > 0) ? (generated_tokens / gen_sec) : 0.0;
    {
        char perf_buf[160];
        if (reused_prefix_tokens > 0) {
            snprintf(perf_buf, sizeof(perf_buf), "KV复用 %dt · 首字 %.1f t/s · 生成 %.1f t/s", reused_prefix_tokens, prefill_tps, gen_tps);
        } else {
            snprintf(perf_buf, sizeof(perf_buf), "首字读入 %.1f t/s · 生成 %.1f t/s", prefill_tps, gen_tps);
        }
        g_last_perf_summary = perf_buf;
    }
    LOGI("Generation loop finished: %d tokens in %.2fs (%.1f t/s)", generated_tokens, gen_sec, gen_tps);

    if (g_threadpool_pause_fn != nullptr) {
        if (g_threadpool != nullptr) g_threadpool_pause_fn(g_threadpool);
        if (g_threadpool_batch != nullptr && g_threadpool_batch != g_threadpool) g_threadpool_pause_fn(g_threadpool_batch);
    }

    if (g_token_callback != nullptr) {
        env->DeleteGlobalRef(g_token_callback);
        g_token_callback = nullptr;
    }

    // After generation completion, ensure the KV cache is properly managed
    // In some llama.cpp versions, KV cache management may be needed between generations
    // For chat applications, we want to maintain conversation context
    
    llama_batch_free(batch);
    env->DeleteLocalRef(callbackClass);
}

extern "C" JNIEXPORT void JNICALL
Java_com_aline_jier_jier_ai_LlamaJniBridge_nativeStop(
    JNIEnv* env, jobject thiz) {
    g_stop_flag = true;
    // When stopping generation, we just set the flag - KV cache management handled by llama.cpp
}

extern "C" JNIEXPORT void JNICALL
Java_com_aline_jier_jier_ai_LlamaJniBridge_nativeFreeModel(
    JNIEnv* env, jobject thiz) {
    
    std::lock_guard<std::mutex> lock(g_jni_mutex);
    destroyPersistentThreadpools();
    if (g_sampler) {
        llama_sampler_free(g_sampler);
        g_sampler = nullptr;
    }
    if (g_ctx) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_vocab = nullptr;
    g_n_past = 0;  // Reset position counter
    g_cached_tokens.clear();
    
    LOGI("Model freed");
}

extern "C" JNIEXPORT jint JNICALL
Java_com_aline_jier_jier_ai_LlamaJniBridge_nativeGetTokensUsed(
    JNIEnv* env, jobject thiz) {
    return g_n_past;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_aline_jier_jier_ai_LlamaJniBridge_nativeGetContextSize(
    JNIEnv* env, jobject thiz) {
    return g_ctx ? llama_n_ctx(g_ctx) : 0;
}

extern "C" JNIEXPORT void JNICALL
Java_com_aline_jier_jier_ai_LlamaJniBridge_nativeClearContext(
    JNIEnv* env, jobject thiz) {
    std::lock_guard<std::mutex> lock(g_jni_mutex);
    if (!g_ctx) {
        LOGE("Cannot clear context: context is null");
        return;
    }
    
    llama_memory_t mem = llama_get_memory(g_ctx);
    if (mem) {
        llama_memory_seq_rm(mem, 0, 0, -1);
        g_n_past = 0;
        g_cached_tokens.clear();
        LOGI("Context cleared, g_n_past reset to 0");
    } else {
        LOGE("Failed to get memory object from context");
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_aline_jier_jier_ai_LlamaJniBridge_nativeSetSystemPromptLength(
    JNIEnv* env, jobject thiz, jint length) {
    // Currently not used but available for future smart context management
    LOGI("System prompt length set to: %d tokens (currently unused)", length);
}
