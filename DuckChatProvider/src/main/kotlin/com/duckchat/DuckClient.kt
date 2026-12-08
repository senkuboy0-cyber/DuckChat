package com.duckchat

import android.util.Base64
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import java.io.BufferedReader
import java.io.InputStreamReader
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

/**
 * HTTP client for the DuckDuckGo AI chat service.
 *
 * The flow of every message:
 *   1. guest bootstrap once per session (capabilities response sets the A/B
 *      experiment cookies),
 *   2. fetch a fresh anti-abuse challenge from the status endpoint,
 *   3. solve it into the x-vqd-hash-1 header,
 *   4. POST the conversation to the chat endpoint and consume the
 *      Server-Sent-Events answer stream.
 */
class DuckClient(private val listener: Listener) {

    interface Listener {
        /** The model is working through its reasoning. */
        fun onThinking(delta: String)

        /** A chunk of the answer text arrived. */
        fun onAnswer(delta: String)

        /** The stream ended normally. */
        fun onCompleted()

        /** Something failed; the message may be retried. */
        fun onError(message: String)
    }

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val BASE_URL = "https://duck.ai"
        private const val CONNECT_TIMEOUT = 15000
        private const val READ_TIMEOUT = 120000
        private const val MAX_FILE_BYTES = 8 * 1024 * 1024
    }

    private val mapper = ObjectMapper()
    private val random = SecureRandom()
    private val cookies = linkedMapOf<String, String>()

    @Volatile
    private var cancelled = false

    fun cancel() {
        cancelled = true
    }

    // ============================ guest session ============================

    /** One-time guest warm-up: fetches capabilities and the A/B cookies. */
    fun bootstrap() {
        try {
            request("GET", "/duckchat/v1/auth/token", mapOf("accept" to "application/json")).disconnect()
        } catch (e: Exception) {
            // the warm-up call is optional
        }
        try {
            request("GET", "/duckchat/v1/capabilities", mapOf("accept" to "application/json")).disconnect()
        } catch (e: Exception) {
            // capabilities is optional too; the chat still works without it
        }
    }

    /** Returns the base64 challenge issued by the status endpoint. */
    private fun fetchChallenge(): String {
        val conn = request(
            "GET",
            "/duckchat/v1/status",
            mapOf("x-vqd-accept" to "1", "accept" to "application/json"),
        )
        try {
            val status = conn.responseCode
            val challenge = conn.getHeaderField("x-vqd-hash-1")
            if (status != 200 || challenge.isNullOrBlank()) {
                throw IllegalStateException("challenge unavailable (status $status)")
            }
            return challenge
        } finally {
            conn.disconnect()
        }
    }

    // ============================ chat request ============================

    /**
     * Sends the whole conversation to the selected model and streams the
     * answer. History is replayed on every call because the service keeps
     * no server-side conversation state for guests.
     */
    fun sendMessage(
        model: String,
        effort: String,
        history: List<ChatMessage>,
        attachment: PendingFile?,
    ) {
        cancelled = false
        try {
            val challenge = fetchChallenge()
            val vqd = VqdSolver.solve(challenge)
            val body = buildBody(model, effort, history, attachment)
            postChat(vqd, body)
        } catch (e: Exception) {
            if (!cancelled) {
                listener.onError(readableError(e))
            }
        }
    }

    private fun buildBody(
        model: String,
        effort: String,
        history: List<ChatMessage>,
        attachment: PendingFile?,
    ): String {
        val root = mapper.createObjectNode()
        root.put("model", model)
        root.set<ObjectNode>("messages", buildMessages(history, attachment))
        root.put("canUseTools", true)
        root.put("reasoningEffort", effort)
        root.putNull("canUseApproxLocation")
        root.putNull("canDelegateImageGeneration")
        root.put("replySuggestionsVersion", 1)
        root.put("canShowGreeting", false)
        root.set<ObjectNode>("durableStream", durableStream())
        return root.toString()
    }

    /** The conversation as typed content parts; the file rides inline. */
    private fun buildMessages(history: List<ChatMessage>, attachment: PendingFile?): ArrayNode {
        val messages = mapper.createArrayNode()
        history.forEach { message ->
            val entry = mapper.createObjectNode()
            entry.put("role", message.role)
            val content = mapper.createArrayNode()
            if (message.role == "user" && message === history.lastOrNull()) {
                if (attachment != null) {
                    val filePart = mapper.createObjectNode()
                    filePart.put("type", "file")
                    filePart.put("content", attachment.base64)
                    filePart.put("encoding", "base64")
                    filePart.put("mimeType", attachment.mimeType)
                    filePart.put("filename", attachment.name)
                    content.add(filePart)
                }
            }
            val textPart = mapper.createObjectNode()
            textPart.put("type", "text")
            textPart.put("text", message.content)
            content.add(textPart)
            entry.set<ArrayNode>("content", content)
            messages.add(entry)
        }
        return messages
    }

    /**
     * Conversation identifiers plus a fresh RSA key. The site uses this to
     * encrypt chats for optional cross-device sync; guests send it too.
     */
    private fun durableStream(): ObjectNode {
        val node = mapper.createObjectNode()
        node.put("messageId", uuid())
        node.put("conversationId", uuid())
        node.set<ObjectNode>("publicKey", rsaJwk())
        return node
    }

    private fun rsaJwk(): ObjectNode {
        return try {
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, random) }.genKeyPair()
            var modulus = (pair.public as java.security.interfaces.RSAPublicKey).modulus.toByteArray()
            if (modulus.size == 257) {
                modulus = modulus.copyOfRange(1, 257) // drop the sign byte
            }
            val jwk = mapper.createObjectNode()
            jwk.put("alg", "RSA-OAEP-256")
            jwk.put("e", "AQAB")
            jwk.put("ext", true)
            jwk.set<ObjectNode>("key_ops", mapper.valueToTree(listOf("encrypt")))
            jwk.put("kty", "RSA")
            jwk.put("n", base64Url(modulus))
            jwk.put("use", "enc")
            jwk
        } catch (e: Exception) {
            // a dummy key still satisfies the request shape
            val jwk = mapper.createObjectNode()
            jwk.put("alg", "RSA-OAEP-256")
            jwk.put("e", "AQAB")
            jwk.put("ext", true)
            jwk.put("kty", "RSA")
            jwk.put("n", "0")
            jwk.put("use", "enc")
            jwk
        }
    }

    // ============================ chat stream ============================

    private fun postChat(vqdHeader: String, body: String) {
        val headers = mapOf(
            "accept" to "text/event-stream",
            "content-type" to "application/json",
            "x-vqd-hash-1" to vqdHeader,
            "x-fe-version" to feVersion(),
            "x-fe-signals" to feSignals(),
            "x-ddg-journey-id" to randomHex(32),
            "x-duckai-consent-purposes" to "user-location,image-generation,web-search",
            "x-duckai-continuation" to "resubmit-context",
            "x-duckai-tool-approval" to "web-search",
            "x-duckai-response-id" to uuid(),
        )
        var conn: HttpURLConnection? = null
        try {
            conn = request("POST", "/duckchat/v1/chat", headers, body)
            val status = conn.responseCode
            if (status != 200) {
                val errorBody = readAll(conn.errorStream ?: conn.inputStream)
                throw chatError(status, errorBody)
            }
            consumeStream(conn)
            if (!cancelled) {
                listener.onCompleted()
            }
        } finally {
            conn?.disconnect()
        }
    }

    /** Reads the SSE stream: JSON type events plus the plain control lines. */
    private fun consumeStream(conn: HttpURLConnection) {
        val reader = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8))
        while (!cancelled) {
            val line = reader.readLine() ?: break
            if (!line.startsWith("data:")) continue
            val payload = line.removePrefix("data:").trim()
            when {
                payload == "[DONE]" -> return
                payload == "[PING]" || payload.isEmpty() -> Unit
                payload.startsWith("[CHAT_TITLE:") -> Unit

                else -> {
                    val event = try {
                        mapper.readTree(payload)
                    } catch (e: Exception) {
                        null
                    } ?: continue

                    if (event.has("action") && event.get("action").asText("") == "error") {
                        throw chatError(event.get("status")?.asInt() ?: 500, payload)
                    }
                    when (event.get("type")?.asText("")) {
                        "text" -> listener.onAnswer(event.get("text")?.asText("") ?: "")
                        "reasoning" -> {
                            val state = event.get("state")?.asText("") ?: ""
                            val delta = event.get("text")?.asText("")
                            if ((state == "text-delta" || state == "part-start") && !delta.isNullOrEmpty()) {
                                listener.onThinking(delta)
                            }
                        }
                        // ui-component, tool-call, source and image events are
                        // informative only and can be skipped for a chat UI
                    }
                }
            }
        }
        if (cancelled) {
            try {
                conn.inputStream?.close()
            } catch (e: Exception) {
                // already closed
            }
        }
    }

    // ============================ plumbing ============================

    private fun request(
        method: String,
        path: String,
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
    ): HttpURLConnection {
        val conn = URL(BASE_URL + path).openConnection() as HttpsURLConnection
        conn.requestMethod = method
        conn.connectTimeout = CONNECT_TIMEOUT
        conn.readTimeout = READ_TIMEOUT
        conn.instanceFollowRedirects = false
        conn.setRequestProperty("user-agent", USER_AGENT)
        conn.setRequestProperty("origin", BASE_URL)
        conn.setRequestProperty("referer", "$BASE_URL/")
        if (cookies.isNotEmpty()) {
            conn.setRequestProperty("cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
        }
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        if (body != null) {
            conn.doOutput = true
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val fields = conn.headerFields ?: emptyMap()
        fields["set-cookie"]?.forEach { raw ->
            val pair = raw.substringBefore(';')
            val idx = pair.indexOf('=')
            if (idx > 0) {
                cookies[pair.substring(0, idx).trim()] = pair.substring(idx + 1).trim()
            }
        }
        return conn
    }

    private fun readAll(stream: java.io.InputStream?): String = try {
        stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText().orEmpty() } ?: ""
    } catch (e: Exception) {
        ""
    }

    private fun chatError(status: Int, body: String): IllegalStateException {
        val kind = try {
            mapper.readTree(body).get("type")?.asText("")
        } catch (e: Exception) {
            null
        }
        val message = when {
            status == 429 -> "Rate limited. Wait a moment and try again."
            status == 418 || kind == "ERR_BN_LIMIT" ->
                "The service refused this network (ERR_BN_LIMIT). Mobile and home networks work best; datacenter IPs are blocked."
            status == 401 || status == 403 -> "Session rejected. Sending again usually fixes it."
            kind == "ERR_VQD" -> "Challenge expired. Sending again usually fixes it."
            else -> "Chat request failed (status $status)."
        }
        return IllegalStateException(message)
    }

    private fun readableError(e: Exception): String {
        return if (e is IllegalStateException) e.message ?: "Chat request failed."
        else "Network error: ${e.message ?: e.javaClass.simpleName}"
    }

    // ============================ identifiers ============================

    private fun uuid(): String = UUID.randomUUID().toString()

    private fun randomHex(length: Int): String {
        val sb = StringBuilder(length)
        for (i in 0 until length) sb.append("0123456789abcdef"[random.nextInt(16)])
        return sb.toString()
    }

    /** Frontend version tag in the shape the web client sends. */
    private fun feVersion(): String {
        val now = java.time.LocalDateTime.now()
        val stamp = String.format(
            "%04d%02d%02d_%02d%02d%02d_ET",
            now.year, now.monthValue, now.dayOfMonth, now.hour, now.minute, now.second,
        )
        return "serp_${stamp}-${randomHex(40)}"
    }

    /** Behavioral timing fingerprint: a small base64 JSON of typed events. */
    private fun feSignals(): String {
        val start = System.currentTimeMillis() - 4000
        val node = mapper.createObjectNode()
        node.put("start", start)
        val events = mapper.createArrayNode()
        fun event(name: String, delta: Int, trusted: Boolean = false) {
            val e = mapper.createObjectNode()
            e.put("name", name)
            e.put("delta", delta)
            if (trusted) e.put("trusted", true)
            events.add(e)
        }
        event("onboarding_impression", 180)
        event("action", 900 + random.nextInt(400), true)
        event("startNewChat_free", 1300 + random.nextInt(400))
        node.set<ArrayNode>("events", events)
        node.put("end", 1700 + random.nextInt(400))
        return Base64.encodeToString(node.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    }

    private fun base64Url(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    /** Maximum attachment size this client is willing to inline. */
    fun maxFileBytes(): Int = MAX_FILE_BYTES
}
