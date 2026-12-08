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
int g_n_threads_prefill = 4;
int g_flash_attn_mode = 0;
int g_n_gpu_layers = 0;
bool g_vulkan_active = false;
bool g_is_recurrent = false;
bool g_is_hybrid = false;
bool g_memory_can_shift = true;
bool g_has_explicit_template = false;
bool g_fla_fallback_used = false;
bool g_vulkan_fallback_used = false;
std::string g_arch_name;
std::string g_model_meta_name;
std::string g_load_fallback_reason;
llama_pos g_cur_pos = 0;
std::vector<std::string> g_template_stops;
std::vector<std::string> g_custom_stops;
std::atomic<bool> g_cancel_requested{false};
std::atomic<bool> g_backend_initialized{false};

std::string sanitize_single_line(std::string s) {
    for (char & c : s) {
        if (c == '\n' || c == '\r') c = ' ';
    }
    return s;
}

std::string query_model_meta_str(const llama_model * model, const char * key) {
    if (!model || !key) return "";
    char buf[256] = {0};
    const int32_t rc = llama_model_meta_val_str(model, key, buf, sizeof(buf));
    if (rc < 0) return "";
    return sanitize_single_line(std::string(buf));
}

bool is_chat_stop_sequence(const std::string & s, const std::vector<std::string> & extra_stops) {
    if (s.empty()) return false;
    static const char * const kTurnStops[] = {
        "<|im_end|>",
        "<|im_start|>",
        "<end_of_turn>",
        "<start_of_turn>",
        "<|eot_id|>",
        "<|eom_id|>",
        "<|start_header_id|>",
        "<|end_of_text|>",
        "<|endoftext|>",
        "<|return|>",
        "<|turn|>",
        "<turn|>",
        "<|end|>",
        "<|user|>",
        "<|assistant|>",
        "<|User|>",
        "<|Assistant|>",
        "</s>",
    };
    for (const char * stop : kTurnStops) {
        if (s == stop) return true;
    }
    for (const auto & stop : extra_stops) {
        if (!stop.empty() && s == stop) return true;
    }
    for (const auto & stop : g_custom_stops) {
        if (!stop.empty() && s == stop) return true;
    }
    return false;
}

std::string find_trailing_stop_match(const std::string & tail, const std::vector<std::string> & extra_stops) {
    if (tail.empty()) return "";
    static const char * const kTurnStops[] = {
        "<|im_end|>",
        "<|im_start|>",
        "<end_of_turn>",
        "<start_of_turn>",
        "<|eot_id|>",
        "<|eom_id|>",
        "<|start_header_id|>",
        "<|end_of_text|>",
        "<|endoftext|>",
        "<|return|>",
        "<|turn|>",
        "<turn|>",
        "<|end|>",
        "</s>",
    };
    auto ends_with = [&](const std::string & suffix) -> bool {
        return !suffix.empty() &&
               tail.size() >= suffix.size() &&
               tail.compare(tail.size() - suffix.size(), suffix.size(), suffix) == 0;
    };
    for (const char * stop : kTurnStops) {
        std::string s(stop);
        if (ends_with(s)) return s;
    }
    for (const auto & stop : extra_stops) {
        if (ends_with(stop)) return stop;
    }
    for (const auto & stop : g_custom_stops) {
        if (ends_with(stop)) return stop;
    }
    return "";
}

bool has_pending_stop_prefix(const std::string & pending, const std::vector<std::string> & extra_stops) {
    if (pending.size() < 2) return false;
    static const char * const kTurnStops[] = {
        "<|im_end|>",
        "<|im_start|>",
        "<end_of_turn>",
        "<start_of_turn>",
        "<|eot_id|>",
        "<|eom_id|>",
        "<|start_header_id|>",
        "<|end_of_text|>",
        "<|endoftext|>",
        "<|return|>",
        "<|turn|>",
        "<turn|>",
        "<|end|>",
        "</s>",
    };
    auto is_suffix_prefix_of = [&](const std::string & stop) -> bool {
        const size_t max_len = std::min(pending.size(), stop.size() > 0 ? stop.size() - 1 : size_t(0));
        for (size_t k = 2; k <= max_len; ++k) {
            if (pending.compare(pending.size() - k, k, stop, 0, k) == 0) {
                return true;
            }
        }
        return false;
    };
    for (const char * stop : kTurnStops) {
        if (is_suffix_prefix_of(stop)) return true;
    }
    for (const auto & stop : extra_stops) {
        if (stop.size() >= 3 && is_suffix_prefix_of(stop)) return true;
    }
    for (const auto & stop : g_custom_stops) {
        if (stop.size() >= 3 && is_suffix_prefix_of(stop)) return true;
    }
    return false;
}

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

void release_locked() {
    release_draft_locked();
    if (g_sampler) {
        common_sampler_free(g_sampler);
        g_sampler = nullptr;
    }
    g_chat_templates.reset();
    g_template_stops.clear();
    g_custom_stops.clear();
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
    g_is_recurrent = false;
    g_is_hybrid = false;
    g_memory_can_shift = true;
    g_has_explicit_template = false;
    g_fla_fallback_used = false;
    g_vulkan_fallback_used = false;
    g_arch_name.clear();
    g_model_meta_name.clear();
    g_load_fallback_reason.clear();
}

void shift_context_sliding() {
    if (!g_context || g_cur_pos <= 64 || !g_memory_can_shift || g_is_recurrent || g_is_hybrid) {
        return;
    }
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
        if (g_memory_can_shift && !g_is_recurrent && !g_is_hybrid) {
            while (g_cur_pos + cur >= g_n_ctx - OVERFLOW_HEADROOM) {
                const llama_pos prev_pos = g_cur_pos;
                shift_context_sliding();
                if (g_cur_pos >= prev_pos || g_cur_pos + cur >= g_n_ctx - OVERFLOW_HEADROOM) {
                    break;
                }
            }
        } else if (g_is_hybrid && g_cur_pos + cur >= g_n_ctx - OVERFLOW_HEADROOM) {
            // Hybrid recurrent+attention models cannot middle-shift attention KV safely without desyncing state.
            return -3;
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
    int safe_gpu_layers = (vulkan_ready && n_gpu_layers > 0)
        ? std::min(n_gpu_layers, 999)
        : 0;
    bool vulkan_fallback_used = false;
    bool fla_fallback_used = false;
    std::vector<std::string> fallback_reasons;

    auto load_model_attempt = [&](int target_ngl) -> llama_model * {
        llama_model_params mparams = llama_model_default_params();
        mparams.load_mode = use_mmap ? LLAMA_LOAD_MODE_AUTO : LLAMA_LOAD_MODE_NONE;
        mparams.use_extra_bufts = true;
        mparams.n_gpu_layers = target_ngl;

        std::vector<ggml_backend_dev_t> cpu_only_devs;
        if (target_ngl == 0) {
            cpu_only_devs = collect_cpu_only_devices();
            if (!cpu_only_devs.empty()) {
                mparams.devices = cpu_only_devs.data();
            }
        }
        return llama_model_load_from_file(model_path.c_str(), mparams);
    };

    g_model = load_model_attempt(safe_gpu_layers);
    if (!g_model && safe_gpu_layers > 0) {
        LOGW("Vulkan model load failed (ngl=%d); retrying on KleidiAI CPU", safe_gpu_layers);
        vulkan_fallback_used = true;
        fallback_reasons.push_back("Vulkan load failed -> KleidiAI CPU");
        safe_gpu_layers = 0;
        clear_last_error();
        g_model = load_model_attempt(0);
    }

    if (!g_model) {
        LOGE("llama_model_load_from_file failed for %s (ngl=%d)", model_path.c_str(), safe_gpu_layers);
        if (g_last_error.empty()) {
            set_last_error("llama_model_load_from_file returned null for " + model_path);
        }
        return 2;
    }

    const bool is_recurrent = llama_model_is_recurrent(g_model);
    const bool is_hybrid = llama_model_is_hybrid(g_model);
    const std::string arch_name = query_model_meta_str(g_model, "general.architecture");
    const std::string model_meta_name = query_model_meta_str(g_model, "general.name");

    const int safe_ctx = std::max(256, n_ctx);
    const int safe_decode_threads = std::max(1, std::min(12, n_threads));
    const int safe_prefill_threads = std::max(safe_decode_threads, std::min(12, g_n_threads_prefill));
    const int safe_batch = std::max(64, std::min(n_batch, safe_ctx));
    const int safe_ubatch = std::max(32, std::min(n_ubatch, safe_batch));

    const bool apply_q8_kv = half_kv_cache && (!is_recurrent || is_hybrid);
    const enum llama_flash_attn_type requested_fa = (flash_attn_mode == 1)
        ? LLAMA_FLASH_ATTN_TYPE_ENABLED
        : (flash_attn_mode == 2 ? LLAMA_FLASH_ATTN_TYPE_DISABLED : LLAMA_FLASH_ATTN_TYPE_AUTO);

    auto init_context_attempt = [&](enum llama_flash_attn_type fa_type, bool q8_kv) -> llama_context * {
        llama_context_params cparams = llama_context_default_params();
        cparams.n_ctx = safe_ctx;
        cparams.n_batch = safe_batch;
        cparams.n_ubatch = safe_ubatch;
        cparams.n_threads = safe_decode_threads;
        cparams.n_threads_batch = safe_prefill_threads;
        cparams.flash_attn_type = fa_type;
        if (q8_kv && fa_type != LLAMA_FLASH_ATTN_TYPE_DISABLED) {
            cparams.type_k = GGML_TYPE_Q8_0;
            cparams.type_v = GGML_TYPE_Q8_0;
        }
        return llama_init_from_model(g_model, cparams);
    };

    g_context = init_context_attempt(requested_fa, apply_q8_kv);
    int effective_fa_mode = flash_attn_mode;

    if (!g_context && requested_fa != LLAMA_FLASH_ATTN_TYPE_DISABLED) {
        LOGW("Context init with FA/FLA mode=%d failed (arch=%s); retrying with Flash Attention DISABLED",
             flash_attn_mode, arch_name.c_str());
        clear_last_error();
        g_context = init_context_attempt(LLAMA_FLASH_ATTN_TYPE_DISABLED, false);
        if (g_context) {
            fla_fallback_used = true;
            effective_fa_mode = 2;
            fallback_reasons.push_back("Flash Linear Attention unsupported -> Standard kernel");
        }
    }

    if (!g_context && safe_gpu_layers > 0) {
        LOGW("Context init failed with Vulkan ngl=%d; reloading on KleidiAI CPU", safe_gpu_layers);
        llama_model_free(g_model);
        g_model = nullptr;
        vulkan_fallback_used = true;
        fallback_reasons.push_back("Vulkan context OOM/error -> KleidiAI CPU");
        safe_gpu_layers = 0;
        clear_last_error();
        g_model = load_model_attempt(0);
        if (g_model) {
            g_context = init_context_attempt(requested_fa, apply_q8_kv);
            if (!g_context && requested_fa != LLAMA_FLASH_ATTN_TYPE_DISABLED) {
                g_context = init_context_attempt(LLAMA_FLASH_ATTN_TYPE_DISABLED, false);
                if (g_context) {
                    fla_fallback_used = true;
                    effective_fa_mode = 2;
                    fallback_reasons.push_back("Flash Linear Attention unsupported -> Standard kernel");
                }
            }
        }
    }

    if (!g_context) {
        LOGE("llama_init_from_model failed (n_ctx=%d, n_batch=%d, n_ubatch=%d, ngl=%d, arch=%s)",
             safe_ctx, safe_batch, safe_ubatch, safe_gpu_layers, arch_name.c_str());
        if (g_last_error.empty()) {
            set_last_error("llama_init_from_model returned null (reduce context length or disable Half KV Cache)");
        }
        release_locked();
        return 3;
    }

    g_n_ctx = static_cast<int>(llama_n_ctx(g_context));
    g_n_batch = safe_batch;
    g_n_ubatch = safe_ubatch;
    g_n_threads = safe_decode_threads;
    g_n_threads_prefill = safe_prefill_threads;
    g_flash_attn_mode = effective_fa_mode;
    g_n_gpu_layers = safe_gpu_layers;
    g_vulkan_active = (safe_gpu_layers > 0 && vulkan_ready);
    g_is_recurrent = is_recurrent;
    g_is_hybrid = is_hybrid;
    g_memory_can_shift = (!is_recurrent && !is_hybrid && llama_memory_can_shift(llama_get_memory(g_context)));
    g_fla_fallback_used = fla_fallback_used;
    g_vulkan_fallback_used = vulkan_fallback_used;
    g_arch_name = arch_name;
    g_model_meta_name = model_meta_name;
    g_load_fallback_reason.clear();
    for (size_t i = 0; i < fallback_reasons.size(); ++i) {
        if (i > 0) g_load_fallback_reason += " | ";
        g_load_fallback_reason += fallback_reasons[i];
    }
    g_cur_pos = 0;
    g_batch = common_batch(g_context);
    try {
        g_chat_templates = common_chat_templates_init(g_model, "");
        g_has_explicit_template = g_chat_templates && common_chat_templates_was_explicit(g_chat_templates.get());
    } catch (const std::exception & e) {
        LOGW("common_chat_templates_init fallback: %s", e.what());
        g_chat_templates.reset();
        g_has_explicit_template = false;
    } catch (...) {
        g_chat_templates.reset();
        g_has_explicit_template = false;
    }
    g_cancel_requested.store(false, std::memory_order_release);

    LOGI("Loaded model cleanly: arch=%s recurrent=%d hybrid=%d can_shift=%d n_ctx=%d n_batch=%d n_ubatch=%d fa=%d thr=%d/%d ngl=%d vulkan=%d fallback=%s",
         g_arch_name.c_str(), g_is_recurrent ? 1 : 0, g_is_hybrid ? 1 : 0, g_memory_can_shift ? 1 : 0,
         g_n_ctx, g_n_batch, g_n_ubatch, g_flash_attn_mode, safe_decode_threads, safe_prefill_threads,
         g_n_gpu_layers, g_vulkan_active ? 1 : 0,
         g_load_fallback_reason.empty() ? "none" : g_load_fallback_reason.c_str());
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

JNIEXPORT jstring JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeGetLoadedArchitectureInfo(JNIEnv * env, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_context) {
        return env->NewStringUTF("");
    }
    const auto * vocab = llama_model_get_vocab(g_model);
    const bool add_bos = vocab && llama_vocab_get_add_bos(vocab);
    bool supports_thinking = false;
    if (g_chat_templates) {
        try {
            supports_thinking = common_chat_templates_support_enable_thinking(g_chat_templates.get());
        } catch (...) {
            supports_thinking = false;
        }
    }
#if LOOM_KLEIDIAI_ENABLED
    const char * sys_info = llama_print_system_info();
    const bool kleidiai_active = (sys_info != nullptr && std::strstr(sys_info, "KLEIDIAI") != nullptr);
#else
    const bool kleidiai_active = false;
#endif
    std::ostringstream os;
    os << "arch=" << g_arch_name << "\n"
       << "name=" << g_model_meta_name << "\n"
       << "isRecurrent=" << (g_is_recurrent ? 1 : 0) << "\n"
       << "isHybrid=" << (g_is_hybrid ? 1 : 0) << "\n"
       << "canShift=" << (g_memory_can_shift ? 1 : 0) << "\n"
       << "hasExplicitTemplate=" << (g_has_explicit_template ? 1 : 0) << "\n"
       << "supportsThinking=" << (supports_thinking ? 1 : 0) << "\n"
       << "addBos=" << (add_bos ? 1 : 0) << "\n"
       << "vulkanActive=" << (g_vulkan_active ? 1 : 0) << "\n"
       << "kleidiaiActive=" << (kleidiai_active ? 1 : 0) << "\n"
       << "flaFallback=" << (g_fla_fallback_used ? 1 : 0) << "\n"
       << "vulkanFallback=" << (g_vulkan_fallback_used ? 1 : 0) << "\n"
       << "fallbackReason=" << sanitize_single_line(g_load_fallback_reason) << "\n"
       << "nCtx=" << g_n_ctx << "\n"
       << "curPos=" << g_cur_pos << "\n";
    return env->NewStringUTF(os.str().c_str());
}

JNIEXPORT void JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeSetThreadSchedule(
    JNIEnv *,
    jobject,
    jint decode_threads,
    jint prefill_threads
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    const int d_thr = std::max(1, std::min(12, static_cast<int>(decode_threads)));
    const int p_thr = std::max(d_thr, std::min(12, static_cast<int>(prefill_threads)));
    g_n_threads = d_thr;
    g_n_threads_prefill = p_thr;
    if (g_context) {
        llama_set_n_threads(g_context, d_thr, p_thr);
    }
}

JNIEXPORT void JNICALL
Java_com_example_llm_LoomKleidiaiBridge_nativeSetCustomStops(
    JNIEnv * env,
    jobject,
    jobjectArray j_stops
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_custom_stops.clear();
    if (!j_stops) return;
    const jsize count = env->GetArrayLength(j_stops);
    for (jsize i = 0; i < count; ++i) {
        auto j_stop = static_cast<jstring>(env->GetObjectArrayElement(j_stops, i));
        if (!j_stop) continue;
        const char * s_cstr = env->GetStringUTFChars(j_stop, nullptr);
        if (s_cstr && s_cstr[0] != '\0') {
            g_custom_stops.emplace_back(s_cstr);
        }
        if (s_cstr) env->ReleaseStringUTFChars(j_stop, s_cstr);
        env->DeleteLocalRef(j_stop);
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
    if (prefix_pos == g_cur_pos) {
        return JNI_TRUE;
    }
    if (!g_memory_can_shift || g_is_recurrent || g_is_hybrid) {
        // Recurrent/hybrid states cannot safely rewind past the last micro-batch snapshot window.
        if (!llama_memory_seq_rm(llama_get_memory(g_context), 0, prefix_pos, -1)) {
            return JNI_FALSE;
        }
    } else {
        llama_memory_seq_rm(llama_get_memory(g_context), 0, prefix_pos, -1);
    }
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
        g_template_stops = params.additional_stops;
        return env->NewStringUTF(params.prompt.str().c_str());
    } catch (...) {
        try {
            inputs.use_jinja = false;
            auto params = common_chat_templates_apply(g_chat_templates.get(), inputs);
            g_template_stops = params.additional_stops;
            return env->NewStringUTF(params.prompt.str().c_str());
        } catch (...) {
            g_template_stops.clear();
            return env->NewStringUTF("");
        }
    }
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
        const int safe_decode_threads = std::max(1, std::min(12, static_cast<int>(n_threads)));
        const int safe_prefill_threads = std::max(safe_decode_threads, std::min(12, g_n_threads_prefill));
        llama_set_n_threads(g_context, safe_decode_threads, safe_prefill_threads);

        if (reset_kv == JNI_TRUE) {
            llama_memory_clear(llama_get_memory(g_context), false);
            g_cur_pos = 0;
            if (g_draft_context) {
                llama_memory_clear(llama_get_memory(g_draft_context), false);
                g_draft_cur_pos = 0;
            }
        }

        const auto * vocab = llama_model_get_vocab(g_model);
        bool add_bos = false;
        if (reset_kv == JNI_TRUE && vocab && llama_vocab_get_add_bos(vocab)) {
            const llama_token bos_tok = llama_vocab_bos(vocab);
            const llama_token eos_tok = llama_vocab_eos(vocab);
            if (bos_tok != LLAMA_TOKEN_NULL && bos_tok != eos_tok && !llama_vocab_is_eog(vocab, bos_tok)) {
                add_bos = true;
                const std::string bos_str = common_token_to_piece(g_context, bos_tok, /*special=*/true);
                if (!bos_str.empty() && prompt.rfind(bos_str, 0) == 0) {
                    add_bos = false;
                }
            }
        }

        auto tokens = common_tokenize(
            g_context,
            prompt,
            /* add_special = */ add_bos,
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
        if (decode_rc == -3) {
            emit_error("LOOM_CONTEXT_LIMIT_NON_SHIFTABLE: Recurrent/hybrid context capacity reached.");
            return;
        }
        if (decode_rc != 0) {
            emit_error("Failed during prompt evaluation (llama_process).");
            return;
        }

        bool draft_active = (!g_is_recurrent && !g_is_hybrid && g_memory_can_shift &&
                             g_draft_model != nullptr && g_draft_context != nullptr &&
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

        const auto * vocab_dft = draft_active ? llama_model_get_vocab(g_draft_model) : nullptr;
        const int vocab_n = llama_vocab_n_tokens(vocab);
        const int safe_max_tokens = std::max(32, static_cast<int>(max_tokens));
        const int draft_k = std::max(2, std::min(8, g_speculative_draft_tokens));

        std::string pending_utf8;
        std::string tail_window;
        int generated_tokens = 0;
        bool recorded_first_token = false;
        auto t_first_token = t_prefill_end;
        bool hit_eog = false;

        auto flush_valid_prefix = [&](const std::string & text) {
            if (!text.empty() && is_valid_utf8(text.c_str())) {
                jstring jchunk = env->NewStringUTF(text.c_str());
                if (jchunk && on_delta) {
                    env->CallVoidMethod(j_callback, on_delta, jchunk);
                }
                if (jchunk) env->DeleteLocalRef(jchunk);
            }
        };

        auto emit_token = [&](llama_token tok) -> bool {
            if (llama_vocab_is_eog(vocab, tok)) {
                hit_eog = true;
                return false;
            }

            const std::string special_piece = common_token_to_piece(g_context, tok, /*special=*/true);
            if (is_chat_stop_sequence(special_piece, g_template_stops)) {
                hit_eog = true;
                return false;
            }

            const std::string piece = common_token_to_piece(g_context, tok, /*special=*/false);
            if (!piece.empty()) {
                pending_utf8 += piece;
                tail_window += piece;
                if (tail_window.size() > 96) {
                    tail_window.erase(0, tail_window.size() - 96);
                }

                const std::string matched_stop = find_trailing_stop_match(tail_window, g_template_stops);
                if (!matched_stop.empty()) {
                    if (pending_utf8.size() >= matched_stop.size()) {
                        pending_utf8.erase(pending_utf8.size() - matched_stop.size());
                    } else {
                        pending_utf8.clear();
                    }
                    flush_valid_prefix(pending_utf8);
                    pending_utf8.clear();
                    hit_eog = true;
                    return false;
                }
            }

            generated_tokens += 1;
            if (!recorded_first_token && !piece.empty()) {
                t_first_token = std::chrono::steady_clock::now();
                recorded_first_token = true;
            }
            if (!pending_utf8.empty() &&
                is_valid_utf8(pending_utf8.c_str()) &&
                !has_pending_stop_prefix(pending_utf8, g_template_stops)) {
                flush_valid_prefix(pending_utf8);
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
                    if (g_memory_can_shift && !g_is_recurrent && !g_is_hybrid) {
                        shift_context_sliding();
                    } else if (g_is_hybrid) {
                        break;
                    }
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
Java_com_example_llm_LoomKleidiaiBridge_nativeRelease(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    release_locked();
}

} // extern "C"
