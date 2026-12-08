package com.duckchat

import android.content.Context
import androidx.appcompat.app.AppCompatActivity
import com.duckchat.settings.ChatFragment
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class DuckChatPlugin : Plugin() {
    override fun load(context: Context) {
        DuckChatProvider.context = context
        val sharedPref = context.getSharedPreferences("DuckChat", Context.MODE_PRIVATE)
        ChatStore.init(sharedPref)
        registerMainAPI(DuckChatProvider())
        openSettings = { ctx ->
            val activity = ctx as? AppCompatActivity
            activity?.let { ChatFragment().show(it.supportFragmentManager, "DuckChat") }
        }
    }
}
