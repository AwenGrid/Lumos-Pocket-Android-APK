#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <atomic>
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
std::atomic<bool> g_stop_flag{false};
bool g_backend_init = false;

void unload_locked() {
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
        LOGI("llama.cpp backend initialized (Release -O3 NEON).");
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
    cparams.n_threads = nThreads > 0 ? nThreads : 4;
    cparams.n_threads_batch = cparams.n_threads;

    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) {
        LOGE("Failed to initialize llama_context.");
        unload_locked();
        return JNI_FALSE;
    }

    LOGI("GGUF model loaded (ctx=%u, threads=%d).", cparams.n_ctx, cparams.n_threads);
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

JNIEXPORT jstring JNICALL
Java_com_awengrid_lumospocket_core_LlamaNativeBridge_nativeBackendInfo(JNIEnv * env, jobject) {
    return env->NewStringUTF("llama.cpp arm64 -O3 NEON");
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

    // Clear KV cache for clean stateless/RAG turn
    llama_memory_t mem = llama_get_memory(g_ctx);
    if (mem) {
        llama_memory_clear(mem, true);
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
        // Keep beginning (system) + end (user query)
        const int32_t keep_tail = 160;
        const int32_t keep_head = max_allowed_prompt - keep_tail;
        std::vector<llama_token> trimmed;
        trimmed.reserve(max_allowed_prompt);
        trimmed.insert(trimmed.end(), tokens.begin(), tokens.begin() + keep_head);
        trimmed.insert(trimmed.end(), tokens.end() - keep_tail, tokens.end());
        tokens.swap(trimmed);
        n_tokens = static_cast<int32_t>(tokens.size());
    }

    // Evaluate prompt in chunks of 256 tokens with live progress updates
    const int32_t batch_cap = 256;
    for (int32_t pos = 0; pos < n_tokens; pos += batch_cap) {
        if (g_stop_flag.load()) break;
        int32_t chunk = std::min(batch_cap, n_tokens - pos);
        char sbuf[96];
        std::snprintf(sbuf, sizeof(sbuf), "Prefilling prompt: %d / %d tokens...", pos + chunk, n_tokens);
        emit_status(env, callbackObj, onStatusMethod, sbuf);

        llama_batch batch = llama_batch_get_one(tokens.data() + pos, chunk);
        if (llama_decode(g_ctx, batch) != 0) {
            LOGE("Prompt decode failed at pos=%d (n_tokens=%d)", pos, n_tokens);
            if (cbClass) env->DeleteLocalRef(cbClass);
            return env->NewStringUTF("[Decode Error: Prompt exceeded mobile KV context]");
        }
    }

    emit_status(env, callbackObj, onStatusMethod, "Streaming response...");

    // Configure sampler chain
    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sparams);
    if (temperature <= 0.05f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    std::string full_output;
    const int32_t limit = maxTokens > 0 ? maxTokens : 512;
    char piece_buf[256];

    for (int32_t step = 0; step < limit; ++step) {
        if (g_stop_flag.load()) break;
        llama_token tok = llama_sampler_sample(smpl, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, tok)) break;

        int32_t n_piece = llama_token_to_piece(vocab, tok, piece_buf, sizeof(piece_buf) - 1, 0, false);
        if (n_piece > 0) {
            full_output.append(piece_buf, n_piece);
            emit_bytes(env, callbackObj, onBytesMethod, piece_buf, n_piece);
        }

        llama_batch next_batch = llama_batch_get_one(&tok, 1);
        if (llama_decode(g_ctx, next_batch) != 0) {
            break;
        }
    }

    llama_sampler_free(smpl);
    if (cbClass) env->DeleteLocalRef(cbClass);
    return env->NewStringUTF(full_output.c_str());
}

} // extern "C"
