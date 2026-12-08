package com.duckchat.settings

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.DialogFragment
import com.duckchat.ChatMessage
import com.duckchat.ChatStore
import com.duckchat.DuckChatProvider
import com.duckchat.DuckClient
import com.duckchat.DuckModels
import com.duckchat.PendingFile

/**
 * The chat screen, one full-screen dialog built entirely in code (no XML).
 * Opens from the provider settings: pick a model, type, attach a file, chat.
 * The whole conversation is replayed on every send because the service keeps
 * no server-side state for guests.
 */
class ChatFragment : DialogFragment() {

    private val main = Handler(Looper.getMainLooper())
    private var client: DuckClient? = null
    private val messages = mutableListOf<ChatMessage>()
    private var attachment: PendingFile? = null
    private var streaming = false

    private lateinit var listBox: LinearLayout
    private lateinit var emptyBox: View
    private lateinit var counter: TextView
    private lateinit var modelTitle: TextView
    private lateinit var effortChip: TextView
    private lateinit var attachChipRow: LinearLayout
    private lateinit var inputField: EditText
    private lateinit var sendButton: ImageView

    // live references into the streaming bubble
    private var streamThinking: TextView? = null
    private var streamThinkingHeader: TextView? = null
    private var streamAnswer: TextView? = null
    private var streamFooter: TextView? = null

    private fun dp(v: Int) = requireContext().dp(v)
    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) =
        requireContext().text(s, size, color, bold)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_TITLE, 0)
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0f)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        val dm = ctx.resources.displayMetrics
        val contentWidth = minOf(ctx.dp(640), (dm.widthPixels * 0.96f).toInt())

        val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        column.addView(toolbar(ctx))
        column.addView(attachmentRow(ctx))
        column.addView(attachChipRow(ctx))

        val listScroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            listBox = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(6), dp(16), dp(10))
            }
            addView(listBox)
        }
        emptyBox = emptyState(ctx)
        val listArea = FrameLayout(ctx).apply {
            addView(listScroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(emptyBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        column.addView(listArea, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        column.addView(inputBar(ctx))

        val root = FrameLayout(ctx).apply {
            background = ColorDrawable(ChatTheme.BG)
            addView(column, FrameLayout.LayoutParams(contentWidth, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL))
        }

        restoreConversation()
        rebuildList()
        return root
    }

    override fun onDestroyView() {
        client?.cancel()
        ChatStore.saveMessages(messages.filter { it.content.isNotBlank() || !it.reasoning.isNullOrBlank() })
        super.onDestroyView()
    }

    // ===================== toolbar =====================

    private fun toolbar(ctx: Context): View {
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(14), dp(12), dp(10))
        }
        bar.addView(
            iconButton(IconDrawable.Kind.BACK, ChatTheme.SUBTLE, "Back") { dismiss() },
            LinearLayout.LayoutParams(dp(40), dp(40)),
        )

        val titles = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, 0, 0)
            isClickable = true
            isFocusable = true
            background = ctx.ghost(10)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        modelTitle = text(currentModel().label, 19f, ChatTheme.TEXT, true)
        titles.addView(modelTitle)
        counter = text(subtitleLine(), 10f, ChatTheme.FAINT).apply {
            letterSpacing = 0.12f
            setPadding(0, dp(2), 0, 0)
        }
        titles.addView(counter)
        titles.setOnClickListener { showModelPicker() }
        bar.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        effortChip = text(DuckModels.effortLabel(ChatStore.effort), 12f, ChatTheme.ACCENT_HI, true).apply {
            background = ctx.shape(ChatTheme.ACCENT_DIM, 12, 1, ChatTheme.ACCENT)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            isClickable = true
            isFocusable = true
        }
        (effortChip as TextView).setOnClickListener { showEffortPicker() }
        bar.addView(effortChip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })

        bar.addView(
            iconButton(IconDrawable.Kind.NEW_CHAT, ChatTheme.SUBTLE, "New chat") { confirmNewChat() },
            LinearLayout.LayoutParams(dp(40), dp(40)),
        )
        return bar
    }

    private fun subtitleLine(): String {
        val model = currentModel()
        return "${model.vendor.uppercase()} · GUEST · NO ACCOUNT"
    }

    private fun currentModel() = DuckModels.bySlug(ChatStore.modelSlug) ?: DuckModels.DEFAULT

    // ===================== attachment row =====================

    private fun attachmentRow(ctx: Context): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(2), dp(16), dp(0))
        }
        return row
    }

    private fun attachChipRow(ctx: Context): LinearLayout {
        attachChipRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(6), dp(16), dp(0))
            visibility = View.GONE
        }
        return attachChipRow
    }

    private fun renderAttachmentChip() {
        attachChipRow.removeAllViews()
        val file = attachment
        if (file == null) {
            attachChipRow.visibility = View.GONE
            return
        }
        val ctx = requireContext()
        val chip = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ctx.shape(ChatTheme.SURFACE, 12, 1, ChatTheme.STROKE)
            setPadding(dp(12), dp(6), dp(4), dp(6))
        }
        chip.addView(
            ImageView(ctx).apply {
                setImageDrawable(IconDrawable(IconDrawable.Kind.ATTACH, ChatTheme.ACCENT_HI))
                scaleType = ImageView.ScaleType.FIT_CENTER
            },
            LinearLayout.LayoutParams(dp(16), dp(16)),
        )
        chip.addView(
            text(file.name, 12f, ChatTheme.TEXT).apply { maxLines = 1 },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) },
        )
        chip.addView(
            iconButton(IconDrawable.Kind.BACK, ChatTheme.FAINT, "Remove attachment") {
                attachment = null
                renderAttachmentChip()
            },
            LinearLayout.LayoutParams(dp(28), dp(28)),
        )
        attachChipRow.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        attachChipRow.visibility = View.VISIBLE
    }

    // ===================== empty state =====================

    private fun emptyState(ctx: Context): View {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(30), 0, dp(30), 0)
        }
        box.addView(
            ImageView(ctx).apply {
                setImageDrawable(IconDrawable(IconDrawable.Kind.THINK, ChatTheme.ACCENT))
                scaleType = ImageView.ScaleType.FIT_CENTER
            },
            LinearLayout.LayoutParams(dp(44), dp(44)).apply { bottomMargin = dp(14) },
        )
        box.addView(
            text("Duck Chat", 20f, ChatTheme.TEXT, true).apply { gravity = Gravity.CENTER_HORIZONTAL },
        )
        box.addView(
            text("Anonymous AI chat with no account.\nPick a model above and ask anything.", 13f, ChatTheme.SUBTLE).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, dp(6), 0, 0)
            },
        )
        return box
    }

    // ===================== message list =====================

    private fun restoreConversation() {
        if (messages.isEmpty()) {
            messages.addAll(ChatStore.loadMessages())
        }
    }

    private fun rebuildList() {
        listBox.removeAllViews()
        streamThinking = null
        streamAnswer = null
        streamFooter = null
        emptyBox.visibility = if (messages.isEmpty()) View.VISIBLE else View.GONE
        messages.forEach { addBubbleFor(it) }
        scrollDown()
    }

    private fun addBubbleFor(message: ChatMessage) {
        if (message.role == "user") {
            listBox.addView(userBubble(message))
        } else {
            listBox.addView(assistantBubble(message))
        }
    }

    private fun userBubble(message: ChatMessage): View {
        val ctx = requireContext()
        val bubble = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = ctx.shape(ChatTheme.ACCENT_DIM, 14, 1, ChatTheme.ACCENT)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        bubble.addView(text(message.content, 15f, ChatTheme.TEXT))
        bubble.addView(
            text("YOU", 9f, ChatTheme.FAINT, true).apply { letterSpacing = 0.14f },
        )
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        row.gravity = Gravity.END
        row.addView(bubble, LinearLayout.LayoutParams((contentWidth() * 0.8f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
        return row
    }

    @SuppressLint("SetTextI18n")
    private fun assistantBubble(message: ChatMessage): View {
        val ctx = requireContext()
        val bubble = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = ctx.shape(ChatTheme.SURFACE, 14, 1, ChatTheme.STROKE)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }

        // thinking block (collapsible)
        val reasoningText = message.reasoning
        if (reasoningText != null) {
            val header = text("THINKING", 9f, ChatTheme.FAINT, true).apply {
                letterSpacing = 0.14f
                isClickable = true
                isFocusable = true
            }
            val body = text(reasoningText, 13f, ChatTheme.SUBTLE).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                isClickable = true
            }
            body.maxLines = if (expandedThinking.contains(message.timestamp)) Int.MAX_VALUE else 3
            body.ellipsize = android.text.TextUtils.TruncateAt.END
            val toggle = {
                expandedThinking.add(message.timestamp)
                body.maxLines = Int.MAX_VALUE
                body.invalidate()
            }
            header.setOnClickListener { toggle() }
            body.setOnClickListener { toggle() }
            bubble.addView(header.apply { setPadding(0, 0, 0, dp(2)) })
            bubble.addView(body)
            if (message == messages.lastOrNull()) {
                streamThinking = body
                streamThinkingHeader = header
            }
        }

        val answer = text(message.content, 15f, ChatTheme.TEXT)
        bubble.addView(answer)
        if (message.content.isBlank() && message == messages.lastOrNull()) {
            answer.text = "..."
        }
        if (message == messages.lastOrNull()) {
            streamAnswer = answer
        }

        val footer = text(footerLine(message), 9f, ChatTheme.FAINT).apply { letterSpacing = 0.12f }
        bubble.addView(footer.apply { setPadding(0, dp(4), 0, 0) })
        if (message == messages.lastOrNull()) {
            streamFooter = footer
        }

        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(bubble, LinearLayout.LayoutParams((contentWidth() * 0.86f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
        return row
    }

    private fun footerLine(message: ChatMessage): String {
        val model = DuckModels.bySlug(message.model ?: "") ?: return ""
        return "${model.label.uppercase()} · ${DuckModels.effortLabel(ChatStore.effort).uppercase()}"
    }

    private fun contentWidth(): Int {
        val dm = requireContext().resources.displayMetrics
        return minOf(dp(640), (dm.widthPixels * 0.96f).toInt()) - dp(32)
    }

    private val expandedThinking = mutableSetOf<Long>()

    private fun scrollDown() {
        listBox.post {
            val parent = listBox.parent as? ScrollView ?: return@post
            parent.fullScroll(View.FOCUS_DOWN)
        }
    }

    // ===================== input bar =====================

    private fun inputBar(ctx: Context): View {
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(10))
        }
        bar.addView(
            iconButton(IconDrawable.Kind.ATTACH, ChatTheme.SUBTLE, "Attach a file") { pickFile() },
            LinearLayout.LayoutParams(dp(42), dp(42)),
        )

        inputField = EditText(ctx).apply {
            setBackgroundDrawable(null)
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT
            hint = "Message Duck Chat"
            setHintTextColor(ChatTheme.FAINT)
            setTextColor(ChatTheme.TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setOnEditorActionListener { _, actionId, event ->
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND ||
                    (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
                ) {
                    sendMessage()
                    true
                } else {
                    false
                }
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    updateSendButton()
                }
            })
        }
        bar.addView(inputField, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })

        sendButton = ImageView(ctx).apply {
            setImageDrawable(IconDrawable(IconDrawable.Kind.SEND, Color.WHITE))
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = ctx.accentBg()
            setPadding(dp(11), dp(11), dp(11), dp(11))
            isClickable = true
            isFocusable = true
            contentDescription = "Send"
            setOnClickListener { if (streaming) client?.cancel() else sendMessage() }
        }
        bar.addView(sendButton, LinearLayout.LayoutParams(dp(44), dp(44)))
        inputField.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
        return bar
    }

    private fun updateSendButton() {
        val ctx = requireContext()
        if (streaming) {
            sendButton.setImageDrawable(IconDrawable(IconDrawable.Kind.STOP, Color.WHITE))
            sendButton.background = ctx.buttonBg()
        } else {
            sendButton.setImageDrawable(IconDrawable(IconDrawable.Kind.SEND, Color.WHITE))
            sendButton.background = ctx.accentBg()
            sendButton.isEnabled = inputField.text.isNotBlank()
        }
        sendButton.alpha = if (streaming || inputField.text.isNotBlank()) 1f else 0.45f
    }

    // ===================== sending =====================

    private fun sendMessage() {
        if (streaming) return
        val prompt = inputField.text.toString().trim()
        if (prompt.isEmpty()) return

        val imm = requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(inputField.windowToken, 0)

        val userMessage = ChatMessage(role = "user", content = prompt)
        val reply = ChatMessage(role = "assistant", content = "", model = ChatStore.modelSlug)
        val pendingFile = attachment
        messages.add(userMessage)
        messages.add(reply)
        inputField.setText("")
        setAttachment(null)
        rebuildList()
        setStreaming(true)

        val history = ArrayList<ChatMessage>(messages.size)
        for (i in 0 until messages.size - 1) {
            val m = messages[i]
            if (m.content.isBlank()) continue
            history.add(m)
        }

        val duck = DuckClient(object : DuckClient.Listener {
            override fun onThinking(delta: String) {
                main.post { appendThinking(delta) }
            }

            override fun onAnswer(delta: String) {
                main.post { appendAnswer(delta) }
            }

            override fun onCompleted() {
                main.post {
                    setStreaming(false)
                    finalizeStream()
                }
            }

            override fun onError(message: String) {
                main.post {
                    setStreaming(false)
                    failStream(message)
                }
            }
        })
        client = duck

        Thread {
            try {
                DuckChatProvider.context?.let { ctx ->
                    val prefs = ctx.getSharedPreferences("DuckChat", Context.MODE_PRIVATE)
                    if (!prefs.getBoolean("bootstrapped", false)) {
                        duck.bootstrap()
                        prefs.edit().putBoolean("bootstrapped", true).apply()
                    }
                }
            } catch (e: Exception) {
                // bootstrap is best effort
            }
            duck.sendMessage(ChatStore.modelSlug, ChatStore.effort, history, pendingFile)
        }.start()
    }

    private fun appendThinking(delta: String) {
        val last = messages.lastOrNull() ?: return
        if (last.role != "assistant") return
        if (last.reasoning == null) {
            // first reasoning delta: swap the bubble to include the block
            last.reasoning = delta
            rebuildList()
        } else {
            last.reasoning += delta
            streamThinking?.text = last.reasoning
            scrollDown()
        }
    }

    private fun appendAnswer(delta: String) {
        val last = messages.lastOrNull() ?: return
        if (last.role != "assistant") return
        last.content += delta
        if (streamAnswer?.text.toString() == "...") {
            streamAnswer?.text = ""
        }
        streamAnswer?.append(delta)
        scrollDown()
    }

    private fun finalizeStream() {
        val last = messages.lastOrNull() ?: return
        if (last.role == "assistant" && last.content.isBlank()) {
            last.content = "(no answer)"
        }
        ChatStore.saveMessages(messages)
        rebuildList()
    }

    private fun failStream(message: String) {
        val last = messages.lastOrNull() ?: return
        if (last.role == "assistant" && last.content.isBlank()) {
            last.content = message
        }
        ChatStore.saveMessages(messages)
        rebuildList()
        android.widget.Toast.makeText(requireContext(), message, android.widget.Toast.LENGTH_LONG).show()
    }

    private fun setStreaming(active: Boolean) {
        streaming = active
        inputField.isEnabled = !active
        updateSendButton()
    }

    // ===================== attachment =====================

    private fun pickFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        @Suppress("DEPRECATION")
        startActivityForResult(Intent.createChooser(intent, "Choose a file"), 4242)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != 4242) return
        val uri = data?.data ?: return
        val ctx = requireContext()
        Thread {
            try {
                val resolver = ctx.contentResolver
                var name = uri.lastPathSegment ?: "file"
                resolver.query(uri, null, null, null, null)?.use { cursor ->
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0 && cursor.moveToFirst()) {
                        cursor.getString(idx)?.let { name = it }
                    }
                }
                val mime = resolver.getType(uri) ?: guessMime(name)
                val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("cannot read the file")
                if (bytes.size > 8 * 1024 * 1024) {
                    main.post {
                        android.widget.Toast.makeText(ctx, "File too large (limit 8 MB)", android.widget.Toast.LENGTH_LONG).show()
                    }
                    return@Thread
                }
                val pending = PendingFile(
                    name = name,
                    mimeType = mime,
                    base64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP),
                )
                main.post { setAttachment(pending) }
            } catch (e: Exception) {
                main.post {
                    android.widget.Toast.makeText(ctx, "Could not read the file", android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun setAttachment(file: PendingFile?) {
        attachment = file
        renderAttachmentChip()
    }

    private fun guessMime(name: String): String {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".pdf") -> "application/pdf"
            lower.endsWith(".txt") -> "text/plain"
            lower.endsWith(".md") -> "text/markdown"
            lower.endsWith(".csv") -> "text/csv"
            lower.endsWith(".json") -> "application/json"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".webp") -> "image/webp"
            lower.endsWith(".gif") -> "image/gif"
            lower.endsWith(".html") || lower.endsWith(".htm") -> "text/html"
            lower.endsWith(".doc") || lower.endsWith(".docx") -> "application/msword"
            else -> "application/octet-stream"
        }
    }

    // ===================== pickers =====================

    private fun showModelPicker() {
        val ctx = requireContext()
        val models = DuckModels.CATALOG
        val labels = models.map { "${it.label}  ·  ${it.vendor}" }.toTypedArray()
        val checked = models.indexOfFirst { it.slug == ChatStore.modelSlug }
        AlertDialog.Builder(ctx)
            .setTitle("Model")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                val picked = models[which]
                ChatStore.modelSlug = picked.slug
                if (picked.efforts.contains(ChatStore.effort).not()) {
                    ChatStore.effort = picked.efforts.firstOrNull() ?: "none"
                }
                modelTitle.text = picked.label
                counter.text = subtitleLine()
                effortChip.text = DuckModels.effortLabel(ChatStore.effort)
                dialog.dismiss()
                if (picked.efforts.size > 1) showEffortPicker()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showEffortPicker() {
        val ctx = requireContext()
        val model = currentModel()
        val labels = model.efforts.map { DuckModels.effortLabel(it) }.toTypedArray()
        val checked = model.efforts.indexOf(ChatStore.effort)
        AlertDialog.Builder(ctx)
            .setTitle("Thinking level")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                ChatStore.effort = model.efforts[which]
                effortChip.text = DuckModels.effortLabel(ChatStore.effort)
                dialog.dismiss()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun confirmNewChat() {
        val ctx = requireContext()
        if (messages.isEmpty()) return
        AlertDialog.Builder(ctx)
            .setTitle("Start a new chat?")
            .setMessage("The current conversation will be cleared.")
            .setPositiveButton("New chat") { _, _ ->
                client?.cancel()
                messages.clear()
                ChatStore.clearMessages()
                expandedThinking.clear()
                setAttachment(null)
                rebuildList()
            }
            .setNegativeButton("Keep", null)
            .show()
    }

    // ===================== helpers =====================

    private fun iconButton(kind: IconDrawable.Kind, color: Int, description: String, onClick: () -> Unit): View {
        val ctx = requireContext()
        return ImageView(ctx).apply {
            setImageDrawable(IconDrawable(kind, color))
            scaleType = ImageView.ScaleType.FIT_CENTER
            isClickable = true
            isFocusable = true
            background = ctx.buttonBg()
            setPadding(dp(9), dp(9), dp(9), dp(9))
            contentDescription = description
            setOnClickListener { onClick() }
        }
    }
}
