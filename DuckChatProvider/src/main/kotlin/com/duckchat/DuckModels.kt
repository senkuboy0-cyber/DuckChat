package com.duckchat

/** One selectable model of the chat service. */
data class ChatModel(
    val slug: String,
    val label: String,
    val vendor: String,
    val efforts: List<String>,
)

/** One message of a conversation, persisted between sessions. */
data class ChatMessage(
    val role: String,
    var content: String,
    var reasoning: String? = null,
    val model: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
)

/** A file attached to the next outgoing message. */
data class PendingFile(
    val name: String,
    val mimeType: String,
    val base64: String,
)

object DuckModels {

    /** Model catalog with the reasoning efforts each one supports. */
    val CATALOG = listOf(
        ChatModel("gpt-6-luna", "6 Luna", "OpenAI", listOf("none", "low")),
        ChatModel("gpt-5.4-mini", "5.4 Mini", "OpenAI", listOf("none", "low", "medium")),
        ChatModel("gpt-6.1-terra", "6.1 Terra", "OpenAI", listOf("none", "low", "medium")),
        ChatModel("gpt-6.2-sol", "6.2 Sol", "OpenAI", listOf("none", "low", "medium")),
        ChatModel("claude-haiku-5-5", "Claude Haiku 5.5", "Anthropic", listOf("none", "low")),
        ChatModel("claude-sonnet-5-5", "Claude Sonnet 5.5", "Anthropic", listOf("none", "low")),
        ChatModel("claude-opus-5-5", "Claude Opus 5.5", "Anthropic", listOf("none", "low", "medium")),
        ChatModel("mistral-small-2603", "Mistral Small", "Mistral AI", listOf("none")),
        ChatModel("tinfoil/gpt-oss-120b", "gpt-oss 120B", "Tinfoil", listOf("low")),
        ChatModel("tinfoil/gemma4-31b", "Gemma 4 31B", "Tinfoil", listOf("none", "low")),
    )

    val DEFAULT = CATALOG.first()

    fun bySlug(slug: String): ChatModel? = CATALOG.firstOrNull { it.slug == slug }

    /** Short label for a reasoning effort level. */
    fun effortLabel(effort: String): String = when (effort) {
        "none" -> "Fast"
        "low" -> "Reasoning"
        "medium" -> "Extended"
        else -> effort
    }
}
