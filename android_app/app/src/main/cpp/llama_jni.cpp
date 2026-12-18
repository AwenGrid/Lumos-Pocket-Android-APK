#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdio>
#include <mutex>
#include <string>
#include <vector>

#include "llama.h"

#define LOG_TAG "LumosLlamaJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
std::mutex g_mutex;
llama_model * g_model = nullptr;
llama_context * g_ctx = nullptr;
uint32_t g_n_ctx = 4096;
std::vector<llama_token> g_cached_tokens;
std::atomic<bool> g_stop_flag{false};
std::atomic<float> g_last_tok_per_sec{0.0f};
bool g_backend_init = false;

void unload_locked() {
    g_cached_tokens.clear();
    if (g_ctx != nullptr) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model != nullptr) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
}

void emit_bytes(JNIEnv * env, jobject cb, jmethodID method, const char * data, int32_t len) {
    if (!cb || !method || len <= 0) return;
    jbyteArray arr = env->NewByteArray(len);
    if (!arr) return;
    env->SetByteArrayRegion(arr, 0, len, reinterpret_cast<const jbyte *>(data));
    env->CallVoidMethod(cb, method, arr);
    env->DeleteLocalRef(arr);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
    }
}

void emit_status(JNIEnv * env, jobject cb, jmethodID statusMethod, const std::string & msg) {
    if (!cb || !statusMethod) return;
    jstring jMsg = env->NewStringUTF(msg.c_str());
    if (!jMsg) return;
    env->CallVoidMethod(cb, statusMethod, jMsg);
    env->DeleteLocalRef(jMsg);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
    }
}
} // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_com_awengrid_lumospocket_core_LlamaNativeBridge_nativeInitBackend(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_backend_init) {
        llama_backend_init();
        g_backend_init = true;
        LOGI("llama.cpp backend initialized (v1.4.1 ARMv8.2 dotprod+fp16 + FlashAttn + Q8_0 KV).");
    }
}

JNIEXPORT jboolean JNICALL
Java_com_awengrid_lumospocket_core_LlamaNativeBridge_nativeLoadModel(
        JNIEnv * env,
        jobject,
        jstring jPath,
        jint nCtx,
        jint nThreads) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_backend_init) {
        llama_backend_init();
        g_backend_init = true;
    }
    unload_locked();

    const char * path = env->GetStringUTFChars(jPath, nullptr);
    if (!path) return JNI_FALSE;

    llama_model_params mparams = llama_model_default_params();
    g_model = llama_model_load_from_file(path, mparams);
    env->ReleaseStringUTFChars(jPath, path);

    if (!g_model) {
        LOGE("Failed to load GGUF model.");
        return JNI_FALSE;
    }

    llama_context_params cparams = llama_context_default_params();
    g_n_ctx = (nCtx >= 1024 && nCtx <= 8192) ? static_cast<uint32_t>(nCtx) : 4096;
    cparams.n_ctx = g_n_ctx;
    cparams.n_batch = 512;
    cparams.n_ubatch = 256;
    // Smart big-core threading: 4 performance cores for memory-bound decode, up to 6 for compute-bound prefill
    int32_t decode_threads = std::max(2, std::min(4, static_cast<int32_t>(nThreads > 0 ? nThreads : 4)));
    int32_t batch_threads = std::max(decode_threads, std::min(6, decode_threads + 2));
    cparams.n_threads = decode_threads;
    cparams.n_threads_batch = batch_threads;
    // v1.4.1 Mobile Speed & RAM Optimization: Flash Attention + Q8_0 Quantized KV Cache (~50% KV RAM reduction)
    cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_ENABLED;
    cparams.type_k = GGML_TYPE_Q8_0;
    cparams.type_v = GGML_TYPE_Q8_0;

    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) {
        // Graceful fallback to FP16 KV / Auto FlashAttn if a specific architecture rejects Q8_0 KV
        LOGI("Retrying context init with default KV cache type...");
        cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
        cparams.type_k = GGML_TYPE_F16;
        cparams.type_v = GGML_TYPE_F16;
        g_ctx = llama_init_from_model(g_model, cparams);
    }
    if (!g_ctx) {
        LOGE("Failed to initialize llama_context.");
        unload_locked();
        return JNI_FALSE;
    }

    g_cached_tokens.clear();
    LOGI("GGUF model loaded (ctx=%u, decode_t=%d, batch_t=%d, FA=%d).",
         cparams.n_ctx, cparams.n_threads, cparams.n_threads_batch, static_cast<int>(cparams.flash_attn_type));
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_awengrid_lumospocket_core_LlamaNativeBridge_nativeUnloadModel(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_stop_flag.store(true);
    unload_locked();
}

JNIEXPORT jboolean JNICALL
Java_com_awengrid_lumospocket_core_LlamaNativeBridge_nativeIsModelLoaded(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return (g_model != nullptr && g_ctx != nullptr) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_awengrid_lumospocket_core_LlamaNativeBridge_nativeStopGeneration(JNIEnv *, jobject) {
    g_stop_flag.store(true);
}

JNIEXPORT jfloat JNICALL
Java_com_awengrid_lumospocket_core_LlamaNativeBridge_nativeLastTokPerSec(JNIEnv *, jobject) {
    return g_last_tok_per_sec.load();
}

JNIEXPORT jstring JNICALL
Java_com_awengrid_lumospocket_core_LlamaNativeBridge_nativeBackendInfo(JNIEnv * env, jobject) {
    return env->NewStringUTF("llama.cpp arm64v8.2 dotprod+fp16 | FA + Q8_0 KV");
}

/**
 * Formats (systemPrompt, userPrompt) using the loaded GGUF's native embedded Jinja/chat template
 * (Gemma 4 `<start_of_turn>`, Bonsai/Qwen `<|im_start|>`, Llama 3.2 `<|start_header_id|>`),
 * falling back cleanly to ChatML if the model has no embedded template.
 */
JNIEXPORT jstring JNICALL
Java_com_awengrid_lumospocket_core_LlamaNativeBridge_nativeFormatChatPrompt(
        JNIEnv * env,
        jobject,
        jstring jSystem,
        jstring jUser) {
    std::lock_guard<std::mutex> lock(g_mutex);
    const char * sys_c = env->GetStringUTFChars(jSystem, nullptr);
    const char * usr_c = env->GetStringUTFChars(jUser, nullptr);
    std::string sys_str(sys_c ? sys_c : "");
    std::string usr_str(usr_c ? usr_c : "");
    if (sys_c) env->ReleaseStringUTFChars(jSystem, sys_c);
    if (usr_c) env->ReleaseStringUTFChars(jUser, usr_c);

    if (g_model != nullptr) {
        const char * tmpl = llama_model_chat_template(g_model, nullptr);
        if (tmpl != nullptr && tmpl[0] != '\0') {
            llama_chat_message msgs[2] = {
                {"system", sys_str.c_str()},
                {"user", usr_str.c_str()}
            };
            int32_t needed = llama_chat_apply_template(tmpl, msgs, 2, true, nullptr, 0);
            if (needed > 0) {
                std::vector<char> buf(static_cast<size_t>(needed) + 16, 0);
                int32_t written = llama_chat_apply_template(tmpl, msgs, 2, true, buf.data(), static_cast<int32_t>(buf.size()));
                if (written > 0) {
                    return env->NewStringUTF(std::string(buf.data(), static_cast<size_t>(written)).c_str());
                }
            }
        }
    }

    std::string fallback = "<|im_start|>system\n" + sys_str + "<|im_end|>\n"
                         + "<|im_start|>user\n" + usr_str + "<|im_end|>\n"
                         + "<|im_start|>assistant\n";
    return env->NewStringUTF(fallback.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_awengrid_lumospocket_core_LlamaNativeBridge_nativeGenerate(
        JNIEnv * env,
        jobject,
        jstring jPrompt,
        jint maxTokens,
        jfloat temperature,
        jobject callbackObj) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_ctx) {
        return env->NewStringUTF("[Error: No GGUF model loaded]");
    }
    g_stop_flag.store(false);
    g_last_tok_per_sec.store(0.0f);

    jclass cbClass = callbackObj ? env->GetObjectClass(callbackObj) : nullptr;
    jmethodID onBytesMethod = cbClass ? env->GetMethodID(cbClass, "onTokenBytes", "([B)V") : nullptr;
    jmethodID onStatusMethod = cbClass ? env->GetMethodID(cbClass, "onStatus", "(Ljava/lang/String;)V") : nullptr;

    const char * prompt_cstr = env->GetStringUTFChars(jPrompt, nullptr);
    std::string prompt(prompt_cstr ? prompt_cstr : "");
    if (prompt_cstr) env->ReleaseStringUTFChars(jPrompt, prompt_cstr);

    const llama_vocab * vocab = llama_model_get_vocab(g_model);
    if (!vocab) {
        if (cbClass) env->DeleteLocalRef(cbClass);
        return env->NewStringUTF("[Error: Model vocab unavailable]");
    }

    // Tokenize prompt
    int32_t max_prompt_tokens = static_cast<int32_t>(prompt.size()) + 16;
    std::vector<llama_token> tokens(max_prompt_tokens);
    int32_t n_tokens = llama_tokenize(
            vocab,
            prompt.c_str(),
            static_cast<int32_t>(prompt.size()),
            tokens.data(),
            max_prompt_tokens,
            true,
            true);
    if (n_tokens < 0) {
        tokens.resize(-n_tokens);
        n_tokens = llama_tokenize(
                vocab,
                prompt.c_str(),
                static_cast<int32_t>(prompt.size()),
                tokens.data(),
                static_cast<int32_t>(tokens.size()),
                true,
                true);
    }
    if (n_tokens <= 0) {
        if (cbClass) env->DeleteLocalRef(cbClass);
        return env->NewStringUTF("[Error: Failed to tokenize prompt]");
    }
    tokens.resize(n_tokens);

    // Guard against context overflow: keep headroom for generation tokens
    const int32_t max_allowed_prompt = static_cast<int32_t>(g_n_ctx) - 256;
    if (n_tokens > max_allowed_prompt && max_allowed_prompt > 64) {
        const int32_t keep_tail = 160;
        const int32_t keep_head = max_allowed_prompt - keep_tail;
        std::vector<llama_token> trimmed;
        trimmed.reserve(max_allowed_prompt);
        trimmed.insert(trimmed.end(), tokens.begin(), tokens.begin() + keep_head);
        trimmed.insert(trimmed.end(), tokens.end() - keep_tail, tokens.end());
        tokens.swap(trimmed);
        n_tokens = static_cast<int32_t>(tokens.size());
    }

    // v1.4.1 Persistent Prefix KV-Cache Reuse: keep matching system-prompt/lens token prefix hot!
    llama_memory_t mem = llama_get_memory(g_ctx);
    int32_t common_prefix = 0;
    if (mem && !g_cached_tokens.empty()) {
        int32_t max_cmp = std::min(static_cast<int32_t>(g_cached_tokens.size()), n_tokens - 1);
        while (common_prefix < max_cmp && g_cached_tokens[common_prefix] == tokens[common_prefix]) {
            ++common_prefix;
        }
        if (common_prefix > 0) {
            if (!llama_memory_seq_rm(mem, 0, common_prefix, -1)) {
                common_prefix = 0;
                llama_memory_clear(mem, true);
                g_cached_tokens.clear();
            } else {
                g_cached_tokens.resize(common_prefix);
            }
        } else {
            llama_memory_clear(mem, true);
            g_cached_tokens.clear();
        }
    } else if (mem) {
        llama_memory_clear(mem, true);
        g_cached_tokens.clear();
    }

    // Evaluate only the new prompt tokens after common_prefix in chunks of 256
    const int32_t batch_cap = 256;
    auto prefill_from = [&](int32_t start_pos) -> bool {
        for (int32_t pos = start_pos; pos < n_tokens; pos += batch_cap) {
            if (g_stop_flag.load()) return true;
            int32_t chunk = std::min(batch_cap, n_tokens - pos);
            char sbuf[112];
            if (start_pos > 0) {
                std::snprintf(sbuf, sizeof(sbuf), "KV Prefix Hit (%d cached) | Prefilling %d / %d...",
                              start_pos, pos + chunk, n_tokens);
            } else {
                std::snprintf(sbuf, sizeof(sbuf), "Prefilling prompt: %d / %d tokens...", pos + chunk, n_tokens);
            }
            emit_status(env, callbackObj, onStatusMethod, sbuf);

            llama_batch batch = llama_batch_get_one(tokens.data() + pos, chunk);
            if (llama_decode(g_ctx, batch) != 0) {
                return false;
            }
        }
        return true;
    };

    if (!prefill_from(common_prefix)) {
        // Clean full retry from 0 if prefix resume failed for any reason
        if (common_prefix > 0 && mem) {
            llama_memory_clear(mem, true);
            g_cached_tokens.clear();
            if (!prefill_from(0)) {
                LOGE("Prompt decode failed after full KV reset (n_tokens=%d)", n_tokens);
                if (cbClass) env->DeleteLocalRef(cbClass);
                return env->NewStringUTF("[Decode Error: Prompt exceeded mobile KV context]");
            }
        } else {
            LOGE("Prompt decode failed (n_tokens=%d)", n_tokens);
            if (cbClass) env->DeleteLocalRef(cbClass);
            return env->NewStringUTF("[Decode Error: Prompt exceeded mobile KV context]");
        }
    }
    g_cached_tokens = tokens;

    emit_status(env, callbackObj, onStatusMethod, "Streaming response...");

    // v1.4.1 Anti-Loop Mobile Sampler Chain: repeat_penalty + top_p + min_p + temp + dist
    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(
            llama_vocab_n_tokens(vocab),
            64,     // penalty_last_n
            1.10f,  // penalty_repeat
            0.0f,   // penalty_freq
            0.0f    // penalty_present
    ));
    if (temperature <= 0.05f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.90f, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_min_p(0.05f, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    // Seed repeat-penalty window with the tail of the prompt
    int32_t seed_start = std::max(0, n_tokens - 64);
    for (int32_t i = seed_start; i < n_tokens; ++i) {
        llama_sampler_accept(smpl, tokens[i]);
    }

    std::string full_output;
    const int32_t limit = maxTokens > 0 ? maxTokens : 512;
    char piece_buf[256];
    int32_t generated_count = 0;
    auto t_decode_start = std::chrono::steady_clock::now();

    for (int32_t step = 0; step < limit; ++step) {
        if (g_stop_flag.load()) break;
        llama_token tok = llama_sampler_sample(smpl, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, tok)) break;

        int32_t n_piece = llama_token_to_piece(vocab, tok, piece_buf, sizeof(piece_buf) - 1, 0, false);
        if (n_piece > 0) {
            full_output.append(piece_buf, n_piece);
            emit_bytes(env, callbackObj, onBytesMethod, piece_buf, n_piece);
        }
        ++generated_count;

        llama_batch next_batch = llama_batch_get_one(&tok, 1);
        if (llama_decode(g_ctx, next_batch) != 0) {
            break;
        }
        g_cached_tokens.push_back(tok);
    }

    auto t_decode_end = std::chrono::steady_clock::now();
    double elapsed_s = std::chrono::duration<double>(t_decode_end - t_decode_start).count();
    if (generated_count > 0 && elapsed_s > 1e-4) {
        g_last_tok_per_sec.store(static_cast<float>(generated_count / elapsed_s));
    }

    llama_sampler_free(smpl);
    if (cbClass) env->DeleteLocalRef(cbClass);
    return env->NewStringUTF(full_output.c_str());
}

} // extern "C"
