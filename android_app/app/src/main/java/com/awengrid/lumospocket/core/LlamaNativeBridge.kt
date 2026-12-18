package com.awengrid.lumospocket.core

interface LlamaTokenCallback {
    fun onTokenBytes(utf8Bytes: ByteArray)
    fun onStatus(status: String)
}

/**
 * Native JNI bridge to embedded `llama.cpp` (`liblumos_llama.so`, compiled for arm64-v8a -O3 NEON).
 * Zero external server required for Offline Pocket Mode.
 */
object LlamaNativeBridge {
    @Volatile
    var isNativeAvailable: Boolean = false
        private set

    init {
        isNativeAvailable = try {
            System.loadLibrary("lumos_llama")
            true
        } catch (_: Throwable) {
            false
        }
    }

    external fun nativeInitBackend()
    external fun nativeLoadModel(modelPath: String, nCtx: Int, nThreads: Int): Boolean
    external fun nativeUnloadModel()
    external fun nativeIsModelLoaded(): Boolean
    external fun nativeGenerate(
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        callback: LlamaTokenCallback
    ): String
    external fun nativeStopGeneration()
    external fun nativeBackendInfo(): String
    external fun nativeFormatChatPrompt(systemPrompt: String, userPrompt: String): String
    external fun nativeLastTokPerSec(): Float
}
