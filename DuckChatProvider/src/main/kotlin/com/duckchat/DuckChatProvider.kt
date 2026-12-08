package com.duckchat

import android.content.Context
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvType

/**
 * A chat client front-end. The provider itself lists no content: everything
 * happens in the provider settings screen, which hosts the chat interface.
 * Tap the provider entry in CloudStream's extension settings to open it.
 */
class DuckChatProvider : MainAPI() {
    companion object {
        var context: Context? = null
    }

    override var mainUrl = "https://duck.ai"
    override var name = "Duck Chat"
    override var lang = "en"
    override val hasMainPage = false
    override var supportedTypes = setOf(TvType.Movie)

    override suspend fun search(query: String): List<SearchResponse> = emptyList()
}
