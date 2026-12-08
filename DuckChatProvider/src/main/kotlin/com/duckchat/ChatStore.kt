package com.duckchat

import android.content.SharedPreferences
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.fasterxml.jackson.core.type.TypeReference

/** Persists the conversation, the selected model and the effort level. */
object ChatStore {

    private lateinit var prefs: SharedPreferences
    private val mapper = jacksonObjectMapper()

    fun init(prefs: SharedPreferences) {
        this.prefs = prefs
    }

    var modelSlug: String
        get() = prefs.getString("model", DuckModels.DEFAULT.slug) ?: DuckModels.DEFAULT.slug
        set(value) = prefs.edit().putString("model", value).apply()

    var effort: String
        get() = prefs.getString("effort", "none") ?: "none"
        set(value) = prefs.edit().putString("effort", value).apply()

    fun loadMessages(): MutableList<ChatMessage> {
        return try {
            val json = prefs.getString("messages", null) ?: return mutableListOf()
            mapper.readValue<MutableList<ChatMessage>>(json)
        } catch (e: Exception) {
            mutableListOf()
        }
    }

    fun saveMessages(messages: List<ChatMessage>) {
        try {
            prefs.edit().putString("messages", mapper.writeValueAsString(messages)).apply()
        } catch (e: Exception) {
            // ignore persistence failures, the live chat still works
        }
    }

    fun clearMessages() {
        prefs.edit().remove("messages").apply()
    }
}
