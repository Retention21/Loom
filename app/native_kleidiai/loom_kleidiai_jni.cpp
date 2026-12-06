#include <android/log.h>
#include <jni.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstring>
#include <memory>
#include <mutex>
#include <sstream>
#include <string>
#include <vector>

#include "chat.h"
#include "common.h"
#include "ggml-backend.h"
#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"
#include "sampling.h"

#define LOG_TAG "LoomKleidiai"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

constexpr int DEFAULT_BATCH_SIZE = 512;
constexpr int OVERFLOW_HEADROOM = 8;

std::mutex g_mutex;
std::mutex g_error_mutex;
std::string g_last_error;

llama_model * g_model = nullptr;
llama_context * g_context = nullptr;
common_batch g_batch;
common_chat_templates_ptr g_chat_templates;
common_sampler * g_sampler = nullptr;

llama_model * g_draft_model = nullptr;
llama_context * g_draft_context = nullptr;
common_batch g_draft_batch;
common_sampler * g_draft_sampler = nullptr;
int g_draft_n_ctx = 1024;
llama_pos g_draft_cur_pos = 0;
int g_speculative_draft_tokens = 4;

int g_n_ctx = 2048;
int g_n_batch = DEFAULT_BATCH_SIZE;
int g_n_ubatch = DEFAULT_BATCH_SIZE;
int g_n_threads = 4;
int g_flash_attn_mode = 0;
int g_n_gpu_layers = 0;
bool g_vulkan_active = false;
llama_pos g_cur_pos = 0;
mtmd_context * g_mtmd = nullptr;
bool g_mtmd_supports_audio = false;
bool g_mtmd_supports_gen_audio = false;
int g_mtmd_audio_sample_rate = 16000;
std::atomic<bool> g_cancel_requested{false};
std::atomic<bool> g_backend_initialized{false};

std::vector<ggml_backend_dev_t> collect_cpu_only_devices() {
    std::vector<ggml_backend_dev_t> devs;
    const size_t count = ggml_backend_dev_count();
    for (size_t i = 0; i < count; ++i) {
        ggml_backend_dev_t dev = ggml_backend_dev_get(i);
        if (dev && ggml_backend_dev_type(dev) == GGML_BACKEND_DEVICE_TYPE_CPU) {
            devs.push_back(dev);
        }
    }
    if (!devs.empty()) {
        devs.push_back(nullptr);
    }
    return devs;
}

std::string query_vulkan_device_description() {
#if LOOM_VULKAN_ENABLED
    if (!llama_supports_gpu_offload()) {
        return "";
    }
    const size_t count = ggml_backend_dev_count();
    for (size_t i = 0; i < count; ++i) {
        ggml_backend_dev_t dev = ggml_backend_dev_get(i);
        if (!dev) continue;
        const auto dtype = ggml_backend_dev_type(dev);
        if (dtype == GGML_BACKEND_DEVICE_TYPE_GPU || dtype == GGML_BACKEND_DEVICE_TYPE_IGPU) {
            const char * name = ggml_backend_dev_name(dev);
            const char * desc = ggml_backend_dev_description(dev);
            const std::string name_s = name ? name : "";
            const std::string desc_s = desc ? desc : "";
            if (name_s.find("Vulkan") != std::string::npos ||
                desc_s.find("Vulkan") != std::string::npos ||
                desc_s.find("Mali") != std::string::npos ||
                desc_s.find("Adreno") != std::string::npos ||
                !desc_s.empty()) {
                return desc_s.empty() ? name_s : desc_s;
            }
        }
    }
#endif
    return "";
}

void set_last_error(const std::string & msg) {
    std::lock_guard<std::mutex> lock(g_error_mutex);
    g_last_error = msg;
}

void clear_last_error() {
    std::lock_guard<std::mutex> lock(g_error_mutex);
    g_last_error.clear();
}

void kleidiai_log_callback(enum ggml_log_level level, const char * text, void * /*user*/) {
    if (!text) return;
    int prio = ANDROID_LOG_INFO;
    if (level == GGML_LOG_LEVEL_ERROR) {
        prio = ANDROID_LOG_ERROR;
        std::string cleaned(text);
        while (!cleaned.empty() && (cleaned.back() == '\n' || cleaned.back() == '\r')) {
            cleaned.pop_back();
        }
        if (!cleaned.empty()) {
            set_last_error(cleaned);
        }
    } else if (level == GGML_LOG_LEVEL_WARN) {
        prio = ANDROID_LOG_WARN;
    } else if (level == GGML_LOG_LEVEL_DEBUG) {
        return;
    }
    __android_log_write(prio, LOG_TAG, text);
}

bool is_valid_utf8(const char * str) {
    if (!str) return true;
    const auto * bytes = reinterpret_cast<const unsigned char *>(str);
    while (*bytes != 0x00) {
        int num = 1;
        if ((*bytes & 0x80) == 0x00) num = 1;
        else if ((*bytes & 0xE0) == 0xC0) num = 2;
        else if ((*bytes & 0xF0) == 0xE0) num = 3;
        else if ((*bytes & 0xF8) == 0xF0) num = 4;
        else return false;
        bytes += 1;
        for (int i = 1; i < num; ++i) {
            if ((*bytes & 0xC0) != 0x80) return false;
            bytes += 1;
        }
    }
    return true;
}

void release_draft_locked() {
    if (g_draft_sampler) {
        common_sampler_free(g_draft_sampler);
        g_draft_sampler = nullptr;
    }
    g_draft_batch = common_batch();
    if (g_draft_context) {
        llama_free(g_draft_context);
        g_draft_context = nullptr;
    }
    if (g_draft_model) {
        llama_model_free(g_draft_model);
        g_draft_model = nullptr;
    }
    g_draft_cur_pos = 0;
}

void release_mmproj_locked() {
    if (g_mtmd) {
        mtmd_free(g_mtmd);
        g_mtmd = nullptr;
    }
    g_mtmd_supports_audio = false;
    g_mtmd_supports_gen_audio = false;
    g_mtmd_audio_sample_rate = 16000;
}

void release_locked() {
    release_mmproj_locked();
    release_draft_locked();
    if (g_sampler) {
        common_sampler_free(g_sampler);
        g_sampler = nullptr;
    }
    g_chat_templates.reset();
    g_batch = common_batch();
    if (g_context) {
        llama_free(g_context);
        g_context = nullptr;
    }
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_cur_pos = 0;
    g_n_gpu_layers = 0;
    g_vulkan_active = false;
}

bool write_pcm_f32_to_wav16(const std::string & path, const std::vector<float> & pcm, int sample_rate) {
    if (path.empty() || pcm.empty() || sample_rate <= 0) return false;
    FILE * f = std::fopen(path.c_str(), "wb");
    if (!f) return false;
    const uint32_t data_bytes = static_cast<uint32_t>(pcm.size() * sizeof(int16_t));
    const uint32_t riff_size = 36u + data_bytes;
    const uint16_t audio_fmt = 1u;
    const uint16_t num_channels = 1u;
    const uint32_t sr = static_cast<uint32_t>(sample_rate);
    const uint32_t byte_rate = sr * num_channels * 2u;
    const uint16_t block_align = num_channels * 2u;
    const uint16_t bits_per_sample = 16u;
    std::fwrite("RIFF", 1, 4, f);
    std::fwrite(&riff_size, 4, 1, f);
    std::fwrite("WAVE", 1, 4, f);
    std::fwrite("fmt ", 1, 4, f);
    const uint32_t fmt_size = 16u;
    std::fwrite(&fmt_size, 4, 1, f);
    std::fwrite(&audio_fmt, 2, 1, f);
    std::fwrite(&num_channels, 2, 1, f);
    std::fwrite(&sr, 4, 1, f);
    std::fwrite(&byte_rate, 4, 1, f);
    std::fwrite(&block_align, 2, 1, f);
    std::fwrite(&bits_per_sample, 2, 1, f);
    std::fwrite("data", 1, 4, f);
    std::fwrite(&data_bytes, 4, 1, f);
    std::vector<int16_t> pcm16(pcm.size());
    for (size_t i = 0; i < pcm.size(); ++i) {
        const float clamped = std::max(-1.0f, std::min(1.0f, pcm[i]));
        pcm16[i] = static_cast<int16_t>(clamped * 32767.0f);
    }
    std::fwrite(pcm16.data(), sizeof(int16_t), pcm16.size(), f);
    std::fclose(f);
    return true;
}

void shift_context_sliding() {
    if (!g_context || g_cur_pos <= 64) return;
    const int n_keep = std::min(64, g_cur_pos / 4);
    const int n_discard = std::max(32, (g_cur_pos - n_keep) / 2);
    llama_memory_seq_rm(llama_get_memory(g_context), 0, n_keep, n_keep + n_discard);
    llama_memory_seq_add(llama_get_memory(g_context), 0, n_keep + n_discard, g_cur_pos, -n_discard);
    g_cur_pos -= n_discard;
}

int decode_tokens_in_batches(const llama_tokens & tokens, bool want_last_logit) {
    const int step_batch = std::max(32, g_n_batch);
    for (int i = 0; i < static_cast<int>(tokens.size()); i += step_batch) {
        if (g_cancel_requested.load(std::memory_order_acquire)) {
            return -2;
        }
        const int cur = std::min(static_cast<int>(tokens.size()) - i, step_batch);
        while (g_cur_pos + cur >= g_n_ctx - OVERFLOW_HEADROOM) {
            shift_context_sliding();
            if (g_cur_pos + cur >= g_n_ctx - OVERFLOW_HEADROOM) {
                break;
            }
        }
        g_batch.clear();
        for (int j = 0; j < cur; ++j) {
            const bool is_last = want_last_logit && (i + j == static_cast<int>(tokens.size()) - 1);
            g_batch.add(tokens[i + j], g_cur_pos + j, 0, is_last);
        }
        if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, g_batch.get()) != 0) {
            return -1;
        }
        g_cur_pos += cur;
    }
    return 0;
}

int decode_draft_tokens_in_batches(const llama_tokens & tokens) {
    if (!g_draft_context) return -1;
    const int step_batch = std::max(32, std::min(DEFAULT_BATCH_SIZE, g_draft_n_ctx));
    for (int i = 0; i < static_cast<int>(tokens.size()); i += step_batch) {
        if (g_cancel_requested.load(std::memory_order_acquire)) {
            return -2;
        }
        const int cur = std::min(static_cast<int>(tokens.size()) - i, step_batch);
        if (g_draft_cur_pos + cur >= g_draft_n_ctx - OVERFLOW_HEADROOM) {
            return -1;
        }
        g_draft_batch.clear();
        for (int j = 0; j < cur; ++j) {
            g_draft_batch.add(tokens[i + j], g_draft_cur_pos + j, 0, false);
        }
        if (llama_process(g_draft_context, LLAMA_PROCESS_TYPE_DECODE, g_draft_batch.get()) != 0) {
            return -1;
        }
        g_draft_cur_pos += cur;
    }
    return 0;
}

bool decode_single_draft_token(llama_token tok, bool want_logit) {
    if (!g_draft_context || g_draft_cur_pos + 1 >= g_draft_n_ctx - OVERFLOW_HEADROOM) {
        return false;
    }
    g_draft_batch.clear();
    g_draft_batch.add(tok, g_draft_cur_pos, 0, want_logit);
    if (llama_process(g_draft_context, LLAMA_PROCESS_TYPE_DECODE, g_draft_batch.get()) != 0) {
        return false;
    }
    g_draft_cur_pos += 1;
    return true;
}

int load_model_internal(
    const std::string & model_path,
    int n_ctx,
    int n_threads,
    bool use_mmap,
    bool half_kv_cache,
    int n_batch,
    int n_ubatch,
    int flash_attn_mode,
    int n_gpu_layers = 0
) {
    clear_last_error();
    if (!g_backend_initialized.exchange(true)) {
        llama_log_set(kleidiai_log_callback, nullptr);
        ggml_backend_load_all();
        llama_backend_init();
    }
    release_locked();

    const std::string vulkan_desc = query_vulkan_device_description();
    const bool vulkan_ready = !vulkan_desc.empty() && llama_supports_gpu_offload();
    const int safe_gpu_layers = (vulkan_ready && n_gpu_layers > 0)
        ? std::min(n_gpu_layers, 999)
        : 0;

    llama_model_params mparams = llama_model_default_params();
    mparams.load_mode = use_mmap ? LLAMA_LOAD_MODE_AUTO : LLAMA_LOAD_MODE_NONE;
    mparams.use_extra_bufts = true;
    mparams.n_gpu_layers = safe_gpu_layers;

    // When n_gpu_layers == 0, strictly isolate execution to CPU devices so KleidiAI repacking runs untouched.
    std::vector<ggml_backend_dev_t> cpu_only_devs;
    if (safe_gpu_layers == 0) {
        cpu_only_devs = collect_cpu_only_devices();
        if (!cpu_only_devs.empty()) {
            mparams.devices = cpu_only_devs.data();
        }
    }

    g_model = llama_model_load_from_file(model_path.c_str(), mparams);
    if (!g_model) {
        LOGE("llama_model_load_from_file failed for %s (ngl=%d)", model_path.c_str(), safe_gpu_layers);
        if (g_last_error.empty()) {
            set_last_error("llama_model_load_from_file returned null for " + model_path);
        }
        return 2;
    }

    const int safe_ctx = std::max(256, n_ctx);
    const int safe_threads = std::max(1, std::min(12, n_threads));
    const int safe_batch = std::max(64, std::min(n_batch, safe_ctx));
    const int safe_ubatch = std::max(32, std::min(n_ubatch, safe_batch));

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = safe_ctx;
    cparams.n_batch = safe_batch;
    cparams.n_ubatch = safe_ubatch;
    cparams.n_threads = safe_threads;
    cparams.n_threads_batch = safe_threads;
    cparams.flash_attn_type = (flash_attn_mode == 1)
        ? LLAMA_FLASH_ATTN_TYPE_ENABLED
        : (flash_attn_mode == 2 ? LLAMA_FLASH_ATTN_TYPE_DISABLED : LLAMA_FLASH_ATTN_TYPE_AUTO);
    if (half_kv_cache) {
        cparams.type_k = GGML_TYPE_Q8_0;
        cparams.type_v = GGML_TYPE_Q8_0;
    }

    g_context = llama_init_from_model(g_model, cparams);
    if (!g_context) {
        LOGE("llama_init_from_model failed (n_ctx=%d, n_batch=%d, n_ubatch=%d, ngl=%d)", safe_ctx, safe_batch, safe_ubatch, safe_gpu_layers);
        if (g_last_error.empty()) {
            set_last_error("llama_init_from_model returned null (reduce context length or disable Half KV Cache)");
        }
        release_locked();
        return 3;
    }

    g_n_ctx = static_cast<int>(llama_n_ctx(g_context));
    g_n_batch = safe_batch;
    g_n_ubatch = safe_ubatch;
    g_n_threads = safe_threads;
    g_flash_attn_mode = flash_attn_mode;
    g_n_gpu_layers = safe_gpu_layers;
    g_vulkan_active = (safe_gpu_layers > 0 && vulkan_ready);
    g_cur_pos = 0;
    g_batch = common_batch(g_context);
    try {
        g_chat_templates = common_chat_templates_init(g_model, "");
    } catch (const std::exception & e) {
        LOGW("common_chat_templates_init fallback: %s", e.what());
        g_chat_templates.reset();
    } catch (...) {
        g_chat_templates.reset();
    }
    g_cancel_requested.store(false, std::memory_order_release);

    LOGI("Loaded model cleanly: n_ctx=%d n_batch=%d n_ubatch=%d flash_attn=%d threads=%d q8_kv=%d ngl=%d vulkan=%d",
         g_n_ctx, g_n_batch, g_n_ubatch, g_flash_attn_mode, safe_threads, half_kv_cache ? 1 : 0, g_n_gpu_layers, g_vulkan_active ? 1 : 0);
    return 0;
}

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeInitBackend(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    try {
        clear_last_error();
        if (!g_backend_initialized.exchange(true)) {
            llama_log_set(kleidiai_log_callback, nullptr);
            ggml_backend_load_all();
            llama_backend_init();
            LOGI("KleidiAI native backend initialized. System info: %s", llama_print_system_info());
        }
        return JNI_TRUE;
    } catch (const std::exception & e) {
        set_last_error(e.what());
        LOGE("nativeInitBackend failed: %s", e.what());
        return JNI_FALSE;
    } catch (...) {
        set_last_error("Unknown nativeInitBackend error");
        return JNI_FALSE;
    }
}

JNIEXPORT jboolean JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeHasKleidiai(JNIEnv *, jobject) {
#if LOOM_KLEIDIAI_ENABLED
    const char * info = llama_print_system_info();
    if (info != nullptr && std::strstr(info, "KLEIDIAI") != nullptr) {
        return JNI_TRUE;
    }
    return JNI_FALSE;
#else
    return JNI_FALSE;
#endif
}

JNIEXPORT jstring JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeGetSystemInfo(JNIEnv * env, jobject) {
    const char * info = llama_print_system_info();
    return env->NewStringUTF(info ? info : "");
}

JNIEXPORT jstring JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeGetLastError(JNIEnv * env, jobject) {
    std::lock_guard<std::mutex> lock(g_error_mutex);
    return env->NewStringUTF(g_last_error.c_str());
}

JNIEXPORT jboolean JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeSupportsThinkingTemplate(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_chat_templates) {
        return JNI_FALSE;
    }
    try {
        if (common_chat_templates_support_enable_thinking(g_chat_templates.get())) {
            return JNI_TRUE;
        }
    } catch (...) {
    }
    return JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeHasExtendedControls(JNIEnv *, jobject) {
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeHasVulkanSupport(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
#if LOOM_VULKAN_ENABLED
    if (!g_backend_initialized.exchange(true)) {
        llama_log_set(kleidiai_log_callback, nullptr);
        ggml_backend_load_all();
        llama_backend_init();
    }
    return query_vulkan_device_description().empty() ? JNI_FALSE : JNI_TRUE;
#else
    return JNI_FALSE;
#endif
}

JNIEXPORT jstring JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeGetVulkanDeviceName(JNIEnv * env, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
#if LOOM_VULKAN_ENABLED
    if (!g_backend_initialized.exchange(true)) {
        llama_log_set(kleidiai_log_callback, nullptr);
        ggml_backend_load_all();
        llama_backend_init();
    }
    const std::string desc = query_vulkan_device_description();
    return env->NewStringUTF(desc.c_str());
#else
    return env->NewStringUTF("");
#endif
}

JNIEXPORT jboolean JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeIsVulkanActive(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return (g_model != nullptr && g_context != nullptr && g_vulkan_active) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeLoadModel(
    JNIEnv * env,
    jobject,
    jstring j_path,
    jint n_ctx,
    jint n_threads,
    jboolean use_mmap,
    jboolean half_kv_cache
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    try {
        const char * path = env->GetStringUTFChars(j_path, nullptr);
        if (!path) {
            set_last_error("Invalid null model path");
            return 1;
        }
        std::string model_path(path);
        env->ReleaseStringUTFChars(j_path, path);

        return load_model_internal(
            model_path,
            static_cast<int>(n_ctx),
            static_cast<int>(n_threads),
            use_mmap == JNI_TRUE,
            half_kv_cache == JNI_TRUE,
            DEFAULT_BATCH_SIZE,
            DEFAULT_BATCH_SIZE,
            0
        );
    } catch (const std::exception & e) {
        set_last_error(e.what());
        LOGE("nativeLoadModel exception: %s", e.what());
        release_locked();
        return -2;
    } catch (...) {
        set_last_error("Unknown C++ exception during nativeLoadModel");
        release_locked();
        return -2;
    }
}

JNIEXPORT jint JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeLoadModelEx(
    JNIEnv * env,
    jobject,
    jstring j_path,
    jint n_ctx,
    jint n_threads,
    jboolean use_mmap,
    jboolean half_kv_cache,
    jint n_batch,
    jint n_ubatch,
    jint flash_attn_mode
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    try {
        const char * path = env->GetStringUTFChars(j_path, nullptr);
        if (!path) {
            set_last_error("Invalid null model path");
            return 1;
        }
        std::string model_path(path);
        env->ReleaseStringUTFChars(j_path, path);

        return load_model_internal(
            model_path,
            static_cast<int>(n_ctx),
            static_cast<int>(n_threads),
            use_mmap == JNI_TRUE,
            half_kv_cache == JNI_TRUE,
            static_cast<int>(n_batch),
            static_cast<int>(n_ubatch),
            static_cast<int>(flash_attn_mode),
            0
        );
    } catch (const std::exception & e) {
        set_last_error(e.what());
        LOGE("nativeLoadModelEx exception: %s", e.what());
        release_locked();
        return -2;
    } catch (...) {
        set_last_error("Unknown C++ exception during nativeLoadModelEx");
        release_locked();
        return -2;
    }
}

JNIEXPORT jint JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeLoadModelVulkanEx(
    JNIEnv * env,
    jobject,
    jstring j_path,
    jint n_ctx,
    jint n_threads,
    jboolean use_mmap,
    jboolean half_kv_cache,
    jint n_batch,
    jint n_ubatch,
    jint flash_attn_mode,
    jint n_gpu_layers
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    try {
        const char * path = env->GetStringUTFChars(j_path, nullptr);
        if (!path) {
            set_last_error("Invalid null model path");
            return 1;
        }
        std::string model_path(path);
        env->ReleaseStringUTFChars(j_path, path);

        return load_model_internal(
            model_path,
            static_cast<int>(n_ctx),
            static_cast<int>(n_threads),
            use_mmap == JNI_TRUE,
            half_kv_cache == JNI_TRUE,
            static_cast<int>(n_batch),
            static_cast<int>(n_ubatch),
            static_cast<int>(flash_attn_mode),
            static_cast<int>(n_gpu_layers)
        );
    } catch (const std::exception & e) {
        set_last_error(e.what());
        LOGE("nativeLoadModelVulkanEx exception: %s", e.what());
        release_locked();
        return -2;
    } catch (...) {
        set_last_error("Unknown C++ exception during nativeLoadModelVulkanEx");
        release_locked();
        return -2;
    }
}

JNIEXPORT jint JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeGetCurrentKvPos(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return static_cast<jint>(g_cur_pos);
}

JNIEXPORT jboolean JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeRewindKvToPrefix(JNIEnv *, jobject, jint prefix_pos) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_context || prefix_pos < 0 || prefix_pos > g_cur_pos) {
        return JNI_FALSE;
    }
    llama_memory_seq_rm(llama_get_memory(g_context), 0, prefix_pos, -1);
    g_cur_pos = static_cast<llama_pos>(prefix_pos);
    if (g_draft_context && prefix_pos <= g_draft_cur_pos) {
        llama_memory_seq_rm(llama_get_memory(g_draft_context), 0, prefix_pos, -1);
        g_draft_cur_pos = static_cast<llama_pos>(prefix_pos);
    } else if (g_draft_context) {
        llama_memory_clear(llama_get_memory(g_draft_context), false);
        g_draft_cur_pos = 0;
    }
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeSetSpeculativeDraftTokens(JNIEnv *, jobject, jint draft_tokens) {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_speculative_draft_tokens = std::max(2, std::min(8, static_cast<int>(draft_tokens)));
}

JNIEXPORT jint JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeLoadDraftModel(
    JNIEnv * env,
    jobject,
    jstring j_path,
    jint n_ctx,
    jint n_threads,
    jboolean use_mmap
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    try {
        release_draft_locked();
        const char * path = env->GetStringUTFChars(j_path, nullptr);
        if (!path) {
            set_last_error("Invalid null draft model path");
            return 1;
        }
        std::string draft_path(path);
        env->ReleaseStringUTFChars(j_path, path);

        llama_model_params mparams = llama_model_default_params();
        mparams.load_mode = (use_mmap == JNI_TRUE) ? LLAMA_LOAD_MODE_AUTO : LLAMA_LOAD_MODE_NONE;
        mparams.use_extra_bufts = true;
        mparams.n_gpu_layers = 0;
        std::vector<ggml_backend_dev_t> cpu_only_devs = collect_cpu_only_devices();
        if (!cpu_only_devs.empty()) {
            mparams.devices = cpu_only_devs.data();
        }

        g_draft_model = llama_model_load_from_file(draft_path.c_str(), mparams);
        if (!g_draft_model) {
            set_last_error("Failed to load GGUF draft model: " + draft_path);
            return 2;
        }

        const int safe_ctx = std::max(256, std::min(static_cast<int>(n_ctx), 8192));
        const int safe_threads = std::max(1, std::min(12, static_cast<int>(n_threads)));
        llama_context_params cparams = llama_context_default_params();
        cparams.n_ctx = safe_ctx;
        cparams.n_batch = std::min(DEFAULT_BATCH_SIZE, safe_ctx);
        cparams.n_ubatch = std::min(256, safe_ctx);
        cparams.n_threads = safe_threads;
        cparams.n_threads_batch = safe_threads;
        cparams.type_k = GGML_TYPE_Q8_0;
        cparams.type_v = GGML_TYPE_Q8_0;

        g_draft_context = llama_init_from_model(g_draft_model, cparams);
        if (!g_draft_context) {
            release_draft_locked();
            set_last_error("Failed to initialize draft model context");
            return 3;
        }
        g_draft_n_ctx = safe_ctx;
        g_draft_cur_pos = 0;
        g_draft_batch = common_batch(g_draft_context);
        LOGI("Loaded GGUF draft model: n_ctx=%d threads=%d k=%d", g_draft_n_ctx, safe_threads, g_speculative_draft_tokens);
        return 0;
    } catch (...) {
        release_draft_locked();
        return -2;
    }
}

JNIEXPORT void JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeReleaseDraftModel(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    release_draft_locked();
}

JNIEXPORT jboolean JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeHasDraftLoaded(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return (g_draft_model != nullptr && g_draft_context != nullptr) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeFormatChatPrompt(
    JNIEnv * env,
    jobject,
    jobjectArray j_roles,
    jobjectArray j_contents,
    jboolean add_generation_prompt,
    jboolean enable_thinking
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_chat_templates) {
        return env->NewStringUTF("");
    }
    if (!common_chat_templates_was_explicit(g_chat_templates.get())) {
        return env->NewStringUTF("");
    }

    const jsize count = env->GetArrayLength(j_roles);
    if (count <= 0 || env->GetArrayLength(j_contents) != count) {
        return env->NewStringUTF("");
    }

    common_chat_templates_inputs inputs;
    inputs.add_generation_prompt = (add_generation_prompt == JNI_TRUE);
    inputs.use_jinja = true;
    inputs.enable_thinking = (enable_thinking == JNI_TRUE);

    for (jsize i = 0; i < count; ++i) {
        auto j_role = static_cast<jstring>(env->GetObjectArrayElement(j_roles, i));
        auto j_content = static_cast<jstring>(env->GetObjectArrayElement(j_contents, i));
        const char * r_cstr = j_role ? env->GetStringUTFChars(j_role, nullptr) : "";
        const char * c_cstr = j_content ? env->GetStringUTFChars(j_content, nullptr) : "";
        common_chat_msg msg;
        msg.role = r_cstr ? r_cstr : "";
        msg.content = c_cstr ? c_cstr : "";
        inputs.messages.push_back(std::move(msg));
        if (j_role && r_cstr) env->ReleaseStringUTFChars(j_role, r_cstr);
        if (j_content && c_cstr) env->ReleaseStringUTFChars(j_content, c_cstr);
        if (j_role) env->DeleteLocalRef(j_role);
        if (j_content) env->DeleteLocalRef(j_content);
    }

    try {
        auto params = common_chat_templates_apply(g_chat_templates.get(), inputs);
        return env->NewStringUTF(params.prompt.str().c_str());
    } catch (...) {
        try {
            inputs.use_jinja = false;
            auto params = common_chat_templates_apply(g_chat_templates.get(), inputs);
            return env->NewStringUTF(params.prompt.str().c_str());
        } catch (...) {
            return env->NewStringUTF("");
        }
    }
}

JNIEXPORT jint JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeLoadMmproj(
    JNIEnv * env,
    jobject,
    jstring j_path
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    try {
        release_mmproj_locked();
        if (!g_model || !g_context) {
            set_last_error("Load base GGUF model before loading mmproj.");
            return 1;
        }
        const char * path = j_path ? env->GetStringUTFChars(j_path, nullptr) : nullptr;
        if (!path || path[0] == '\0') {
            if (path) env->ReleaseStringUTFChars(j_path, path);
            set_last_error("Invalid empty mmproj path.");
            return 2;
        }
        std::string mmproj_path(path);
        env->ReleaseStringUTFChars(j_path, path);

        mtmd_context_params mparams = mtmd_context_params_default();
        mparams.use_gpu = g_vulkan_active;
        mparams.n_threads = std::max(1, std::min(8, g_n_threads));
        mparams.print_timings = false;
        g_mtmd = mtmd_init_from_file(mmproj_path.c_str(), g_model, mparams);
        if (!g_mtmd) {
            set_last_error("mtmd_init_from_file failed for " + mmproj_path);
            LOGE("mtmd_init_from_file failed for %s", mmproj_path.c_str());
            return 3;
        }

        g_mtmd_supports_audio = mtmd_support_audio(g_mtmd);
        g_mtmd_supports_gen_audio = (mtmd_gen_audio_get_info(g_mtmd).type != MTMD_GEN_AUDIO_TYPE_NONE);
        g_mtmd_audio_sample_rate = mtmd_get_audio_sample_rate(g_mtmd);
        LOGI("Loaded mmproj cleanly: audio_in=%d audio_gen=%d sample_rate=%d gpu=%d",
             g_mtmd_supports_audio ? 1 : 0,
             g_mtmd_supports_gen_audio ? 1 : 0,
             g_mtmd_audio_sample_rate,
             mparams.use_gpu ? 1 : 0);
        return 0;
    } catch (const std::exception & e) {
        release_mmproj_locked();
        set_last_error(e.what());
        return -2;
    } catch (...) {
        release_mmproj_locked();
        set_last_error("Unknown exception during nativeLoadMmproj");
        return -2;
    }
}

JNIEXPORT void JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeUnloadMmproj(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    release_mmproj_locked();
}

JNIEXPORT jboolean JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeHasAudioMmproj(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return (g_mtmd != nullptr && g_mtmd_supports_audio) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeSupportsAudioGen(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return (g_mtmd != nullptr && g_mtmd_supports_gen_audio) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeGetDefaultMediaMarker(JNIEnv * env, jobject) {
    const char * marker = mtmd_default_marker();
    return env->NewStringUTF(marker ? marker : "<__media__>");
}

JNIEXPORT void JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeResetKv(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_context) {
        llama_memory_clear(llama_get_memory(g_context), false);
    }
    if (g_draft_context) {
        llama_memory_clear(llama_get_memory(g_draft_context), false);
    }
    g_cur_pos = 0;
    g_draft_cur_pos = 0;
}

JNIEXPORT void JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeCancel(JNIEnv *, jobject) {
    g_cancel_requested.store(true, std::memory_order_release);
}

JNIEXPORT void JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeGenerateStream(
    JNIEnv * env,
    jobject,
    jstring j_prompt,
    jboolean reset_kv,
    jfloat temperature,
    jint top_k,
    jfloat top_p,
    jfloat repeat_penalty,
    jint max_tokens,
    jint n_threads,
    jobject j_callback
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_context || !g_model || !j_callback) {
        return;
    }

    jclass cb_cls = env->GetObjectClass(j_callback);
    jmethodID on_delta = env->GetMethodID(cb_cls, "onDelta", "(Ljava/lang/String;)V");
    jmethodID on_benchmark = env->GetMethodID(cb_cls, "onBenchmark", "(JIDID)V");
    jmethodID on_complete = env->GetMethodID(cb_cls, "onComplete", "()V");
    jmethodID on_error = env->GetMethodID(cb_cls, "onError", "(Ljava/lang/String;)V");

    auto emit_error = [&](const char * msg) {
        if (on_error) {
            jstring jmsg = env->NewStringUTF(msg ? msg : "Native generation error");
            env->CallVoidMethod(j_callback, on_error, jmsg);
            env->DeleteLocalRef(jmsg);
        }
    };

    try {
        const char * prompt_cstr = env->GetStringUTFChars(j_prompt, nullptr);
        std::string prompt(prompt_cstr ? prompt_cstr : "");
        if (prompt_cstr) env->ReleaseStringUTFChars(j_prompt, prompt_cstr);

        g_cancel_requested.store(false, std::memory_order_release);
        const int safe_threads = std::max(1, std::min(12, static_cast<int>(n_threads)));
        llama_set_n_threads(g_context, safe_threads, safe_threads);

        if (reset_kv == JNI_TRUE) {
            llama_memory_clear(llama_get_memory(g_context), false);
            g_cur_pos = 0;
            if (g_draft_context) {
                llama_memory_clear(llama_get_memory(g_draft_context), false);
                g_draft_cur_pos = 0;
            }
        }

        auto tokens = common_tokenize(
            g_context,
            prompt,
            /* add_special = */ (reset_kv == JNI_TRUE),
            /* parse_special = */ true
        );
        if (tokens.empty()) {
            emit_error("Prompt tokenized to 0 tokens.");
            return;
        }

        const int max_prompt_tokens = std::max(64, g_n_ctx - OVERFLOW_HEADROOM - 16);
        if (static_cast<int>(tokens.size()) > max_prompt_tokens) {
            tokens.erase(tokens.begin(), tokens.begin() + (tokens.size() - max_prompt_tokens));
        }

        const auto t_start = std::chrono::steady_clock::now();
        const int decode_rc = decode_tokens_in_batches(tokens, /*want_last_logit=*/true);
        if (decode_rc == -2) {
            if (on_complete) env->CallVoidMethod(j_callback, on_complete);
            return;
        }
        if (decode_rc != 0) {
            emit_error("Failed during prompt evaluation (llama_process).");
            return;
        }

        bool draft_active = (g_draft_model != nullptr && g_draft_context != nullptr &&
                             g_cur_pos == g_draft_cur_pos + static_cast<llama_pos>(tokens.size()) &&
                             g_draft_cur_pos + static_cast<llama_pos>(tokens.size()) + 16 < g_draft_n_ctx);
        if (draft_active) {
            if (decode_draft_tokens_in_batches(tokens) != 0) {
                draft_active = false;
            }
        }

        const auto t_prefill_end = std::chrono::steady_clock::now();

        if (g_sampler) {
            common_sampler_free(g_sampler);
            g_sampler = nullptr;
        }
        common_params_sampling sparams;
        sparams.temp = std::max(0.0f, static_cast<float>(temperature));
        sparams.top_k = std::max(1, static_cast<int>(top_k));
        sparams.top_p = std::max(0.05f, std::min(1.0f, static_cast<float>(top_p)));
        sparams.penalty_repeat = std::max(1.0f, static_cast<float>(repeat_penalty));
        sparams.penalty_last_n = 64;
        g_sampler = common_sampler_init(g_model, sparams);
        if (!g_sampler) {
            emit_error("Failed to initialize KleidiAI sampler.");
            return;
        }

        if (draft_active) {
            if (g_draft_sampler) {
                common_sampler_free(g_draft_sampler);
                g_draft_sampler = nullptr;
            }
            common_params_sampling dparams;
            dparams.temp = 0.0f; // greedy draft proposal for fast low-overhead speculative steps
            dparams.top_k = 1;
            dparams.top_p = 1.0f;
            dparams.penalty_repeat = 1.0f;
            g_draft_sampler = common_sampler_init(g_draft_model, dparams);
            if (!g_draft_sampler) {
                draft_active = false;
            }
        }

        const auto * vocab = llama_model_get_vocab(g_model);
        const auto * vocab_dft = draft_active ? llama_model_get_vocab(g_draft_model) : nullptr;
        const int vocab_n = llama_vocab_n_tokens(vocab);
        const int safe_max_tokens = std::max(32, static_cast<int>(max_tokens));
        const int draft_k = std::max(2, std::min(8, g_speculative_draft_tokens));

        std::string pending_utf8;
        int generated_tokens = 0;
        bool recorded_first_token = false;
        auto t_first_token = t_prefill_end;
        bool hit_eog = false;

        auto emit_token = [&](llama_token tok) -> bool {
            if (llama_vocab_is_eog(vocab, tok)) {
                hit_eog = true;
                return false;
            }
            const std::string piece = common_token_to_piece(g_context, tok);
            pending_utf8 += piece;
            generated_tokens += 1;
            if (!recorded_first_token) {
                t_first_token = std::chrono::steady_clock::now();
                recorded_first_token = true;
            }
            if (is_valid_utf8(pending_utf8.c_str()) && !pending_utf8.empty()) {
                jstring jchunk = env->NewStringUTF(pending_utf8.c_str());
                if (jchunk && on_delta) {
                    env->CallVoidMethod(j_callback, on_delta, jchunk);
                }
                if (jchunk) env->DeleteLocalRef(jchunk);
                pending_utf8.clear();
            }
            return generated_tokens < safe_max_tokens;
        };

        // Initial token sampled cleanly from prompt prefill logits
        llama_token id_last = common_sampler_sample(g_sampler, g_context, -1);
        common_sampler_accept(g_sampler, id_last, true);
        bool last_id_in_kv = false;
        bool keep_going = emit_token(id_last);

        while (keep_going && !g_cancel_requested.load(std::memory_order_acquire)) {
            if (draft_active &&
                (g_draft_cur_pos + draft_k + 4 >= g_draft_n_ctx - OVERFLOW_HEADROOM ||
                 g_cur_pos + draft_k + 4 >= g_n_ctx - OVERFLOW_HEADROOM)) {
                draft_active = false;
            }

            if (draft_active) {
                const llama_pos dft_pos_before = g_draft_cur_pos;
                if (!decode_single_draft_token(id_last, true)) {
                    draft_active = false;
                    continue;
                }

                llama_tokens draft_tokens;
                draft_tokens.reserve(draft_k);
                for (int d = 0; d < draft_k; ++d) {
                    const llama_token dft_tok = common_sampler_sample(g_draft_sampler, g_draft_context, -1);
                    if (dft_tok < 0 || dft_tok >= vocab_n || llama_vocab_is_eog(vocab_dft, dft_tok)) {
                        break;
                    }
                    draft_tokens.push_back(dft_tok);
                    if (d + 1 < draft_k) {
                        if (!decode_single_draft_token(dft_tok, true)) {
                            break;
                        }
                    }
                }

                const llama_pos tgt_pos_before = g_cur_pos;
                g_batch.clear();
                g_batch.add(id_last, tgt_pos_before, 0, true);
                for (size_t i = 0; i < draft_tokens.size(); ++i) {
                    g_batch.add(draft_tokens[i], tgt_pos_before + 1 + static_cast<llama_pos>(i), 0, true);
                }
                if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, g_batch.get()) != 0) {
                    emit_error("Decode failed during speculative verification.");
                    return;
                }

                const auto accepted = common_sampler_sample_and_accept_n(g_sampler, g_context, draft_tokens);
                const int n_accepted_draft = std::max(0, static_cast<int>(accepted.size()) - 1);
                const int drafted_count = static_cast<int>(draft_tokens.size());

                const llama_pos tgt_keep_end = tgt_pos_before + 1 + n_accepted_draft;
                if (n_accepted_draft < drafted_count) {
                    llama_memory_seq_rm(llama_get_memory(g_context), 0, tgt_keep_end, -1);
                }
                g_cur_pos = tgt_keep_end;

                const llama_pos dft_keep_end = dft_pos_before + 1 + n_accepted_draft;
                if (n_accepted_draft < drafted_count) {
                    llama_memory_seq_rm(llama_get_memory(g_draft_context), 0, dft_keep_end, -1);
                    g_draft_cur_pos = dft_keep_end;
                } else if (drafted_count > 0) {
                    // All drafted tokens accepted; push final un-decoded draft token into draft KV so parity matches g_cur_pos
                    if (!decode_single_draft_token(draft_tokens.back(), false)) {
                        draft_active = false;
                    }
                }

                for (size_t i = 0; i < accepted.size(); ++i) {
                    const llama_token tok = accepted[i];
                    id_last = tok;
                    last_id_in_kv = (static_cast<int>(i) < n_accepted_draft);
                    keep_going = emit_token(tok);
                    if (!keep_going) {
                        const int emitted_in_kv = std::min(static_cast<int>(i + 1), n_accepted_draft);
                        if (emitted_in_kv < n_accepted_draft) {
                            const llama_pos exact_tgt_end = tgt_pos_before + 1 + emitted_in_kv;
                            llama_memory_seq_rm(llama_get_memory(g_context), 0, exact_tgt_end, -1);
                            g_cur_pos = exact_tgt_end;
                            if (g_draft_context) {
                                const llama_pos exact_dft_end = dft_pos_before + 1 + emitted_in_kv;
                                llama_memory_seq_rm(llama_get_memory(g_draft_context), 0, exact_dft_end, -1);
                                g_draft_cur_pos = exact_dft_end;
                            }
                        }
                        break;
                    }
                }
            } else {
                if (g_cur_pos >= g_n_ctx - OVERFLOW_HEADROOM) {
                    shift_context_sliding();
                }
                g_batch.clear();
                g_batch.add(id_last, g_cur_pos, 0, true);
                if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, g_batch.get()) != 0) {
                    emit_error("Decode failed during token generation.");
                    return;
                }
                g_cur_pos += 1;
                if (g_draft_context && g_draft_cur_pos + 1 < g_draft_n_ctx - OVERFLOW_HEADROOM) {
                    decode_single_draft_token(id_last, false);
                }

                id_last = common_sampler_sample(g_sampler, g_context, -1);
                common_sampler_accept(g_sampler, id_last, true);
                last_id_in_kv = false;
                keep_going = emit_token(id_last);
            }
        }

        // Flush any final non-EOG emitted token into KV so incremental multi-turn prefix caching stays exact
        if (!hit_eog && !last_id_in_kv && !g_cancel_requested.load(std::memory_order_acquire) && g_cur_pos < g_n_ctx - OVERFLOW_HEADROOM) {
            g_batch.clear();
            g_batch.add(id_last, g_cur_pos, 0, false);
            if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, g_batch.get()) == 0) {
                g_cur_pos += 1;
                if (g_draft_context && g_draft_cur_pos + 1 < g_draft_n_ctx - OVERFLOW_HEADROOM) {
                    decode_single_draft_token(id_last, false);
                }
            }
        }

        if (!pending_utf8.empty() && is_valid_utf8(pending_utf8.c_str())) {
            jstring jchunk = env->NewStringUTF(pending_utf8.c_str());
            if (jchunk && on_delta) {
                env->CallVoidMethod(j_callback, on_delta, jchunk);
            }
            if (jchunk) env->DeleteLocalRef(jchunk);
            pending_utf8.clear();
        }

        const auto t_end = std::chrono::steady_clock::now();
        const long long ttft_ms = std::max(1LL, std::chrono::duration_cast<std::chrono::milliseconds>(t_first_token - t_start).count());
        const double prefill_sec = std::max(0.001, std::chrono::duration<double>(t_prefill_end - t_start).count());
        const double prefill_tps = static_cast<double>(tokens.size()) / prefill_sec;
        const double decode_sec = std::max(0.001, std::chrono::duration<double>(t_end - t_first_token).count());
        const double decode_tps = (generated_tokens > 1)
            ? static_cast<double>(generated_tokens - 1) / decode_sec
            : 0.0;

        if (on_benchmark) {
            env->CallVoidMethod(
                j_callback,
                on_benchmark,
                static_cast<jlong>(ttft_ms),
                static_cast<jint>(generated_tokens),
                static_cast<jdouble>(decode_tps),
                static_cast<jint>(tokens.size()),
                static_cast<jdouble>(prefill_tps)
            );
        }
        if (on_complete) {
            env->CallVoidMethod(j_callback, on_complete);
        }
    } catch (const std::exception & e) {
        set_last_error(e.what());
        emit_error(e.what());
    } catch (...) {
        set_last_error("Unknown native generation exception");
        emit_error("Unknown native generation exception.");
    }
}

JNIEXPORT void JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeGenerateMultimodalStream(
    JNIEnv * env,
    jobject,
    jstring j_prompt,
    jstring j_audio_path,
    jstring j_out_audio_path,
    jboolean reset_kv,
    jfloat temperature,
    jint top_k,
    jfloat top_p,
    jfloat repeat_penalty,
    jint max_tokens,
    jint n_threads,
    jobject j_callback
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_context || !g_model || !j_callback) {
        return;
    }

    jclass cb_cls = env->GetObjectClass(j_callback);
    jmethodID on_delta = env->GetMethodID(cb_cls, "onDelta", "(Ljava/lang/String;)V");
    jmethodID on_benchmark = env->GetMethodID(cb_cls, "onBenchmark", "(JIDID)V");
    jmethodID on_complete = env->GetMethodID(cb_cls, "onComplete", "()V");
    jmethodID on_error = env->GetMethodID(cb_cls, "onError", "(Ljava/lang/String;)V");

    auto emit_error = [&](const char * msg) {
        if (on_error) {
            jstring jmsg = env->NewStringUTF(msg ? msg : "Native multimodal generation error");
            env->CallVoidMethod(j_callback, on_error, jmsg);
            env->DeleteLocalRef(jmsg);
        }
    };

    try {
        const char * prompt_cstr = j_prompt ? env->GetStringUTFChars(j_prompt, nullptr) : nullptr;
        std::string prompt(prompt_cstr ? prompt_cstr : "");
        if (prompt_cstr) env->ReleaseStringUTFChars(j_prompt, prompt_cstr);

        const char * audio_cstr = j_audio_path ? env->GetStringUTFChars(j_audio_path, nullptr) : nullptr;
        std::string audio_path(audio_cstr ? audio_cstr : "");
        if (audio_cstr) env->ReleaseStringUTFChars(j_audio_path, audio_cstr);

        const char * out_audio_cstr = j_out_audio_path ? env->GetStringUTFChars(j_out_audio_path, nullptr) : nullptr;
        std::string out_audio_path(out_audio_cstr ? out_audio_cstr : "");
        if (out_audio_cstr) env->ReleaseStringUTFChars(j_out_audio_path, out_audio_cstr);

        g_cancel_requested.store(false, std::memory_order_release);
        const int safe_threads = std::max(1, std::min(12, static_cast<int>(n_threads)));
        llama_set_n_threads(g_context, safe_threads, safe_threads);

        if (reset_kv == JNI_TRUE) {
            llama_memory_clear(llama_get_memory(g_context), false);
            g_cur_pos = 0;
            if (g_draft_context) {
                llama_memory_clear(llama_get_memory(g_draft_context), false);
                g_draft_cur_pos = 0;
            }
        }

        if (!audio_path.empty() && (!g_mtmd || !g_mtmd_supports_audio)) {
            emit_error("No audio-capable mmproj loaded for this GGUF model.");
            return;
        }

        const bool wants_native_gen_audio = (!out_audio_path.empty() && g_mtmd != nullptr && g_mtmd_supports_gen_audio);
        mtmd_helper::gen_audio gen;
        bool gen_audio_active = false;
        if (wants_native_gen_audio) {
            gen.init(g_context, g_mtmd);
            gen_audio_active = gen.valid();
        }

        struct EmbeddingsModeGuard {
            llama_context * ctx = nullptr;
            bool enabled = false;
            void set(llama_context * c, bool on) {
                ctx = c;
                if (ctx && enabled != on) {
                    llama_set_embeddings(ctx, on);
                    enabled = on;
                }
            }
            ~EmbeddingsModeGuard() {
                if (ctx && enabled) {
                    llama_set_embeddings(ctx, false);
                }
            }
        } embd_guard;
        if (gen_audio_active) {
            embd_guard.set(g_context, true);
        }

        const auto t_start = std::chrono::steady_clock::now();
        int prompt_token_count = 0;
        std::string gen_tail;
        bool deferred_tail_tokens_only = false;
        llama_tokens deferred_tail_tokens;

        if (!audio_path.empty()) {
            const char * marker_cstr = mtmd_default_marker();
            const std::string marker = marker_cstr ? marker_cstr : "<__media__>";
            if (prompt.find(marker) == std::string::npos) {
                prompt = marker + "\n" + prompt;
            }

            std::string eval_prefix = prompt;
            if (gen_audio_active) {
                size_t split = prompt.rfind("<|im_start|>assistant");
                if (split == std::string::npos) {
                    split = prompt.rfind("<start_of_turn>model");
                }
                if (split == std::string::npos) {
                    split = prompt.rfind("<|start_header_id|>assistant");
                }
                if (split == std::string::npos) {
                    split = prompt.rfind("assistant\n");
                }
                if (split != std::string::npos && split > marker.size()) {
                    eval_prefix = prompt.substr(0, split);
                    gen_tail = prompt.substr(split);
                } else {
                    gen_audio_active = false;
                    embd_guard.set(g_context, false);
                }
            }

            mtmd_helper_init_opt init_opt = mtmd_helper_init_opt_default();
            mtmd_helper_bitmap_wrapper bmp_wrap = mtmd_helper_bitmap_init_from_file(
                g_mtmd, audio_path.c_str(), false, init_opt
            );
            if (!bmp_wrap.bitmap) {
                emit_error("Failed to decode WAV/audio input for mmproj.");
                return;
            }
            mtmd::bitmap bmp(bmp_wrap.bitmap);
            if (!mtmd_bitmap_is_audio(bmp.ptr.get())) {
                emit_error("Audio input file was not recognized as valid PCM audio.");
                return;
            }

            mtmd::input_chunks chunks(mtmd_input_chunks_init());
            mtmd_input_text text_inp{
                eval_prefix.c_str(),
                /* add_special = */ (reset_kv == JNI_TRUE),
                /* parse_special = */ true
            };
            const mtmd_bitmap * bmp_ptr = bmp.ptr.get();
            if (mtmd_tokenize(g_mtmd, chunks.ptr.get(), &text_inp, &bmp_ptr, 1) != 0) {
                emit_error("mtmd_tokenize failed on multimodal audio prompt.");
                return;
            }
            prompt_token_count = static_cast<int>(mtmd_helper_get_n_tokens(chunks.ptr.get()));
            llama_pos new_n_past = g_cur_pos;
            const bool eval_logits = !gen_audio_active;
            if (mtmd_helper_eval_chunks(
                    g_mtmd, g_context, chunks.ptr.get(), g_cur_pos, 0, g_n_batch, eval_logits, &new_n_past) != 0) {
                emit_error("mtmd_helper_eval_chunks failed evaluating audio embeddings.");
                return;
            }
            g_cur_pos = new_n_past;
        } else {
            auto tokens = common_tokenize(
                g_context,
                prompt,
                /* add_special = */ (reset_kv == JNI_TRUE),
                /* parse_special = */ true
            );
            if (tokens.empty()) {
                emit_error("Prompt tokenized to 0 tokens.");
                return;
            }
            const int max_prompt_tokens = std::max(64, g_n_ctx - OVERFLOW_HEADROOM - 16);
            if (static_cast<int>(tokens.size()) > max_prompt_tokens) {
                tokens.erase(tokens.begin(), tokens.begin() + (tokens.size() - max_prompt_tokens));
            }
            prompt_token_count = static_cast<int>(tokens.size());

            if (gen_audio_active) {
                if (g_cur_pos == 0 && tokens.size() >= 2) {
                    size_t split = prompt.rfind("<|im_start|>assistant");
                    if (split == std::string::npos) {
                        split = prompt.rfind("<start_of_turn>model");
                    }
                    if (split == std::string::npos) {
                        split = prompt.rfind("<|start_header_id|>assistant");
                    }
                    if (split != std::string::npos && split > 0) {
                        std::string prefix_str = prompt.substr(0, split);
                        std::string tail_str = prompt.substr(split);
                        auto prefix_tokens = common_tokenize(
                            g_context, prefix_str, /* add_special = */ (reset_kv == JNI_TRUE), /* parse_special = */ true);
                        auto tail_tokens = common_tokenize(
                            g_context, tail_str, /* add_special = */ false, /* parse_special = */ true);
                        if (!prefix_tokens.empty() && !tail_tokens.empty()) {
                            const int decode_rc = decode_tokens_in_batches(prefix_tokens, /*want_last_logit=*/false);
                            if (decode_rc != 0) {
                                emit_error("Failed during audio prompt prefix prefill.");
                                return;
                            }
                            gen_tail = std::move(tail_str);
                            deferred_tail_tokens_only = true;
                            deferred_tail_tokens = std::move(tail_tokens);
                        }
                    }
                    if (gen_tail.empty()) {
                        llama_tokens prefix_tokens(tokens.begin(), tokens.end() - 1);
                        const int decode_rc = decode_tokens_in_batches(prefix_tokens, /*want_last_logit=*/false);
                        if (decode_rc != 0) {
                            emit_error("Failed during audio prompt prefix prefill.");
                            return;
                        }
                        deferred_tail_tokens_only = true;
                        deferred_tail_tokens = { tokens.back() };
                        gen_tail = common_token_to_piece(g_context, tokens.back(), true);
                    }
                } else if (g_cur_pos > 0) {
                    gen_tail = prompt;
                    deferred_tail_tokens_only = true;
                    deferred_tail_tokens = tokens;
                } else {
                    gen_audio_active = false;
                    embd_guard.set(g_context, false);
                }
            }

            if (!gen_audio_active) {
                const int decode_rc = decode_tokens_in_batches(tokens, /*want_last_logit=*/true);
                if (decode_rc == -2) {
                    if (on_complete) env->CallVoidMethod(j_callback, on_complete);
                    return;
                }
                if (decode_rc != 0) {
                    emit_error("Failed during prompt evaluation.");
                    return;
                }
            }
        }

        common_params_sampling sparams;
        sparams.temp = std::max(0.0f, static_cast<float>(temperature));
        sparams.top_k = std::max(1, static_cast<int>(top_k));
        sparams.top_p = std::max(0.05f, std::min(1.0f, static_cast<float>(top_p)));
        sparams.penalty_repeat = std::max(1.0f, static_cast<float>(repeat_penalty));
        sparams.penalty_last_n = 64;

        std::vector<float> h_state;
        if (gen_audio_active) {
            mtmd_helper::gen_audio::inp ginp;
            ginp.set_prompt(gen_tail);
            ginp.data.seq_id = 0;
            ginp.data.n_past = std::max(0, static_cast<int32_t>(g_cur_pos));
            ginp.data.stream = true;
            ginp.data.out_type = MTMD_HELPER_GEN_AUDIO_OUTTYPE_PCM;
            ginp.data.out_mode = MTMD_HELPER_GEN_AUDIO_OUT_MIXED;
            ginp.data.temp = std::max(0.0f, static_cast<float>(temperature));
            if (gen.set_input(ginp.get()) != 0) {
                LOGW("mtmd gen.set_input returned non-zero; falling back to text generation.");
                gen_audio_active = false;
                embd_guard.set(g_context, false);
                if (deferred_tail_tokens_only && !deferred_tail_tokens.empty()) {
                    if (decode_tokens_in_batches(deferred_tail_tokens, /*want_last_logit=*/true) != 0) {
                        emit_error("Failed evaluating fallback tail tokens.");
                        return;
                    }
                } else if (!gen_tail.empty()) {
                    auto tail_toks = common_tokenize(g_context, gen_tail, /* add_special = */ false, /* parse_special = */ true);
                    if (!tail_toks.empty() && decode_tokens_in_batches(tail_toks, /*want_last_logit=*/true) != 0) {
                        emit_error("Failed evaluating multimodal fallback tail tokens.");
                        return;
                    }
                }
            } else {
                for (const auto & b : gen.logit_bias()) {
                    sparams.logit_bias.push_back(b);
                }
                int32_t rem = 0;
                while ((rem = gen.step_prompt(g_n_batch)) > 0) {
                }
                if (rem < 0) {
                    emit_error("Audio generation step_prompt failed.");
                    return;
                }
                const float * h = llama_get_embeddings_ith(g_context, -1);
                const int n_embd = llama_model_n_embd(g_model);
                if (!h || n_embd <= 0) {
                    LOGE("Audio generation missing hidden embeddings (n_embd=%d, cur_pos=%d, type=%d)",
                         n_embd, static_cast<int>(g_cur_pos), static_cast<int>(mtmd_gen_audio_get_info(g_mtmd).type));
                    emit_error("Audio generation missing hidden embeddings.");
                    return;
                }
                h_state.assign(h, h + n_embd);
            }
        }

        const auto t_prefill_end = std::chrono::steady_clock::now();

        if (g_sampler) {
            common_sampler_free(g_sampler);
            g_sampler = nullptr;
        }
        g_sampler = common_sampler_init(g_model, sparams);
        if (!g_sampler) {
            emit_error("Failed to initialize sampler.");
            return;
        }

        const auto * vocab = llama_model_get_vocab(g_model);
        const int safe_max_tokens = std::max(32, static_cast<int>(max_tokens));
        std::string pending_utf8;
        int generated_tokens = 0;
        bool recorded_first_token = false;
        auto t_first_token = t_prefill_end;

        auto emit_piece_tok = [&](llama_token tok, bool check_eog) -> bool {
            if (tok == LLAMA_TOKEN_NULL) return true;
            if (check_eog && llama_vocab_is_eog(vocab, tok)) {
                return false;
            }
            if (!llama_vocab_is_control(vocab, tok)) {
                const std::string piece = common_token_to_piece(g_context, tok);
                pending_utf8 += piece;
                if (!recorded_first_token) {
                    t_first_token = std::chrono::steady_clock::now();
                    recorded_first_token = true;
                }
                if (is_valid_utf8(pending_utf8.c_str()) && !pending_utf8.empty()) {
                    jstring jchunk = env->NewStringUTF(pending_utf8.c_str());
                    if (jchunk && on_delta) {
                        env->CallVoidMethod(j_callback, on_delta, jchunk);
                    }
                    if (jchunk) env->DeleteLocalRef(jchunk);
                    pending_utf8.clear();
                }
            }
            generated_tokens += 1;
            return generated_tokens < safe_max_tokens;
        };

        if (gen_audio_active) {
            std::vector<float> out_pcm;
            int32_t out_sample_rate = 24000;
            const int n_embd = llama_model_n_embd(g_model);
            auto sample_gen_next = [&]() -> llama_token {
                if (!gen.next_is_text()) {
                    return LLAMA_TOKEN_NULL;
                }
                llama_token tok = common_sampler_sample(g_sampler, g_context, -1);
                common_sampler_accept(g_sampler, tok, true);
                return tok;
            };
            llama_token sampled = sample_gen_next();
            const int max_gen_steps = std::max(safe_max_tokens * 8, 2048);
            int gen_steps = 0;

            while (!g_cancel_requested.load(std::memory_order_acquire) &&
                   generated_tokens < safe_max_tokens &&
                   gen_steps < max_gen_steps) {
                gen_steps++;
                bool stop = false;
                const float * h_next = nullptr;
                if (gen.step_gen(sampled, h_state.data(), &h_next, &stop) != 0) {
                    break;
                }
                if (sampled != LLAMA_TOKEN_NULL && !stop) {
                    emit_piece_tok(sampled, false);
                }
                if (h_next) {
                    h_state.assign(h_next, h_next + n_embd);
                }
                int32_t sr = 0;
                const char * data = nullptr;
                size_t data_len = 0;
                if (gen.get_output(&sr, &data, &data_len) == 0 && data_len > 0 && sr > 0) {
                    out_sample_rate = sr;
                    const auto * fptr = reinterpret_cast<const float *>(data);
                    out_pcm.insert(out_pcm.end(), fptr, fptr + data_len / sizeof(float));
                }
                const llama_pos max_pos = llama_memory_seq_pos_max(llama_get_memory(g_context), 0);
                if (stop || max_pos + 2 >= g_n_ctx) {
                    break;
                }
                sampled = sample_gen_next();
            }
            gen.flush();
            int32_t sr = 0;
            const char * data = nullptr;
            size_t data_len = 0;
            if (gen.get_output(&sr, &data, &data_len) == 0 && data_len > 0 && sr > 0) {
                out_sample_rate = sr;
                const auto * fptr = reinterpret_cast<const float *>(data);
                out_pcm.insert(out_pcm.end(), fptr, fptr + data_len / sizeof(float));
            }
            g_cur_pos = std::max(0, llama_memory_seq_pos_max(llama_get_memory(g_context), 0) + 1);
            if (!out_pcm.empty() && !out_audio_path.empty()) {
                write_pcm_f32_to_wav16(out_audio_path, out_pcm, out_sample_rate);
            }
        } else {
            llama_token id_last = common_sampler_sample(g_sampler, g_context, -1);
            common_sampler_accept(g_sampler, id_last, true);
            bool hit_eog = false;
            bool keep_going = true;
            if (llama_vocab_is_eog(vocab, id_last)) {
                hit_eog = true;
                keep_going = false;
            } else {
                keep_going = emit_piece_tok(id_last, true);
            }

            while (keep_going && !g_cancel_requested.load(std::memory_order_acquire)) {
                if (g_cur_pos >= g_n_ctx - OVERFLOW_HEADROOM) {
                    shift_context_sliding();
                }
                g_batch.clear();
                g_batch.add(id_last, g_cur_pos, 0, true);
                if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, g_batch.get()) != 0) {
                    emit_error("Decode failed during multimodal token generation.");
                    return;
                }
                g_cur_pos += 1;
                id_last = common_sampler_sample(g_sampler, g_context, -1);
                common_sampler_accept(g_sampler, id_last, true);
                if (llama_vocab_is_eog(vocab, id_last)) {
                    hit_eog = true;
                    break;
                }
                keep_going = emit_piece_tok(id_last, true);
            }
            if (!hit_eog && !g_cancel_requested.load(std::memory_order_acquire) && g_cur_pos < g_n_ctx - OVERFLOW_HEADROOM) {
                g_batch.clear();
                g_batch.add(id_last, g_cur_pos, 0, false);
                if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, g_batch.get()) == 0) {
                    g_cur_pos += 1;
                }
            }
        }

        if (!pending_utf8.empty() && is_valid_utf8(pending_utf8.c_str())) {
            jstring jchunk = env->NewStringUTF(pending_utf8.c_str());
            if (jchunk && on_delta) {
                env->CallVoidMethod(j_callback, on_delta, jchunk);
            }
            if (jchunk) env->DeleteLocalRef(jchunk);
            pending_utf8.clear();
        }

        const auto t_end = std::chrono::steady_clock::now();
        const long long ttft_ms = std::max(1LL, std::chrono::duration_cast<std::chrono::milliseconds>(t_first_token - t_start).count());
        const double prefill_sec = std::max(0.001, std::chrono::duration<double>(t_prefill_end - t_start).count());
        const double prefill_tps = static_cast<double>(std::max(1, prompt_token_count)) / prefill_sec;
        const double decode_sec = std::max(0.001, std::chrono::duration<double>(t_end - t_first_token).count());
        const double decode_tps = (generated_tokens > 1)
            ? static_cast<double>(generated_tokens - 1) / decode_sec
            : 0.0;

        if (on_benchmark) {
            env->CallVoidMethod(
                j_callback,
                on_benchmark,
                static_cast<jlong>(ttft_ms),
                static_cast<jint>(generated_tokens),
                static_cast<jdouble>(decode_tps),
                static_cast<jint>(prompt_token_count),
                static_cast<jdouble>(prefill_tps)
            );
        }
        if (on_complete) {
            env->CallVoidMethod(j_callback, on_complete);
        }
    } catch (const std::exception & e) {
        set_last_error(e.what());
        emit_error(e.what());
    } catch (...) {
        set_last_error("Unknown native multimodal generation exception");
        emit_error("Unknown native multimodal generation exception.");
    }
}

JNIEXPORT void JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeRelease(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    release_locked();
}

} // extern "C"
