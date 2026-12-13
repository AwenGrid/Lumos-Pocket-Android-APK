package com.awengrid.lumospocket.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI

enum class ExecutionMode {
    OFFLINE_POCKET,   // Embedded llama.cpp GGUF + local FTS5 SQLite (zero network)
    SOVEREIGN_LAN     // Local Wi-Fi to PC LM Studio / Ollama (RFC 1918 private LAN only)
}

/**
 * Dual-Mode Inference Router with strict Air-Gap SSRF Lock.
 *
 * Security Invariant:
 *  - OFFLINE_POCKET: never opens any socket.
 *  - SOVEREIGN_LAN: allows ONLY loopback (127.0.0.1/::1) or RFC 1918 private LAN IPs
 *    (10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16). Public IPs and external domains are blocked.
 */
object InferenceRouter {

    fun validateLanUrl(rawUrl: String): Pair<Boolean, String> {
        val uri = try {
            URI(rawUrl.trim())
        } catch (_: Exception) {
            return Pair(false, "Malformed URL.")
        }
        val scheme = uri.scheme?.lowercase() ?: ""
        if (scheme != "http" && scheme != "https") {
            return Pair(false, "Blocked non-HTTP scheme: $scheme")
        }
        val host = uri.host?.trim()?.lowercase() ?: return Pair(false, "Missing host.")
        if (host == "localhost" || host == "127.0.0.1" || host == "::1") {
            return Pair(true, "loopback")
        }
        // Reject domain names to avoid DNS rebinding or external leakage
        val ipv4Regex = Regex("^\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}$")
        if (!ipv4Regex.matches(host)) {
            return Pair(false, "Blocked external/non-IPv4 host in Sovereign LAN mode: $host")
        }
        val parts = host.split(".").mapNotNull { it.toIntOrNull() }
        if (parts.size != 4 || parts.any { it !in 0..255 }) {
            return Pair(false, "Invalid IPv4 address: $host")
        }
        val isPrivate = (parts[0] == 10) ||
            (parts[0] == 172 && parts[1] in 16..31) ||
            (parts[0] == 192 && parts[1] == 168) ||
            (parts[0] == 127)
        if (!isPrivate) {
            return Pair(false, "Blocked non-private public IP in air-gap mode: $host")
        }
        return Pair(true, "private_lan")
    }

    /**
     * Formats ChatML prompt cleanly for embedded GGUF models (Gemma / Qwen / TinyLlama / Llama-3).
     */
    fun buildChatPrompt(systemPrompt: String, userPrompt: String): String {
        return "<|im_start|>system\n$systemPrompt<|im_end|>\n" +
            "<|im_start|>user\n$userPrompt<|im_end|>\n" +
            "<|im_start|>assistant\n"
    }

    /**
     * Executes OpenAI-compatible SSE streaming or standard JSON completion against a validated LAN PC.
     */
    fun callSovereignLan(
        baseUrl: String,
        modelId: String,
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int = 1024,
        temperature: Float = 0.3f,
        onToken: (String) -> Unit
    ): String {
        val (ok, reason) = validateLanUrl(baseUrl)
        if (!ok) throw SecurityException("AIR-GAP SSRF BLOCK: $reason")

        val cleanBase = baseUrl.trim().trimEnd('/')
        val fullUrl = if (cleanBase.endsWith("/chat/completions")) cleanBase else "$cleanBase/chat/completions"

        val payload = JSONObject().apply {
            put("model", modelId)
            put("max_tokens", maxTokens)
            put("temperature", temperature.toDouble())
            put("stream", true)
            put(
                "messages",
                JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", systemPrompt))
                    put(JSONObject().put("role", "user").put("content", userPrompt))
                }
            )
        }.toString()

        val conn = (URI(fullUrl).toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8000
            readTimeout = 120000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "text/event-stream")
        }

        try {
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP $code"
                throw RuntimeException("LAN server error ($code): ${err.take(240)}")
            }

            val sb = StringBuilder()
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                var line: String? = reader.readLine()
                while (line != null) {
                    val trimmed = line.trim()
                    if (trimmed.startsWith("data:")) {
                        val data = trimmed.removePrefix("data:").trim()
                        if (data == "[DONE]") break
                        try {
                            val obj = JSONObject(data)
                            val choices = obj.optJSONArray("choices")
                            if (choices != null && choices.length() > 0) {
                                val delta = choices.getJSONObject(0).optJSONObject("delta")
                                val piece = delta?.optString("content", "") ?: ""
                                if (piece.isNotEmpty()) {
                                    sb.append(piece)
                                    onToken(piece)
                                }
                            }
                        } catch (_: Exception) {
                        }
                    } else if (trimmed.startsWith("{")) {
                        // Non-streaming JSON fallback
                        try {
                            val obj = JSONObject(trimmed)
                            val choices = obj.optJSONArray("choices")
                            if (choices != null && choices.length() > 0) {
                                val msg = choices.getJSONObject(0).optJSONObject("message")
                                val content = msg?.optString("content", "") ?: ""
                                if (content.isNotEmpty()) {
                                    sb.append(content)
                                    onToken(content)
                                }
                            }
                        } catch (_: Exception) {
                        }
                    }
                    line = reader.readLine()
                }
            }
            return sb.toString()
        } finally {
            conn.disconnect()
        }
    }
}
