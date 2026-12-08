package com.duckchat.settings

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.widget.TextView

/**
 * Shared palette and small view factories for the chat screen. Everything is
 * code-drawn: no XML resources, no external assets.
 */
internal object ChatTheme {
    val BG = Color.parseColor("#0E0F13")
    val SURFACE = Color.parseColor("#171A20")
    val SURFACE_HI = Color.parseColor("#242833")
    val STROKE = Color.parseColor("#2A2F38")
    val TEXT = Color.parseColor("#F4F6F9")
    val SUBTLE = Color.parseColor("#9AA1AD")
    val FAINT = Color.parseColor("#6B7280")
    val ACCENT = Color.parseColor("#DE5833")
    val ACCENT_HI = Color.parseColor("#F0703F")
    val ACCENT_DIM = (0x3D shl 24) or (ACCENT and 0x00FFFFFF)
    val PRESS = Color.parseColor("#33FFFFFF")
    val ERROR = Color.parseColor("#E57373")
}

internal fun Context.dp(v: Int): Int =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

/** Plain label with the shared text style. */
internal fun Context.text(s: String, size: Float, color: Int, bold: Boolean = false) =
    TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

internal fun Context.shape(fill: Int, radius: Int, stroke: Int = 0, strokeColor: Int = 0) =
    GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        if (stroke > 0) setStroke(dp(stroke), strokeColor)
    }

internal fun states(focused: Drawable, pressed: Drawable?, normal: Drawable) = StateListDrawable().apply {
    addState(intArrayOf(android.R.attr.state_focused), focused)
    pressed?.let { addState(intArrayOf(android.R.attr.state_pressed), it) }
    addState(intArrayOf(), normal)
}

/** Transparent at rest, press tint + white ring on focus - for icon controls. */
internal fun Context.ghost(radius: Int = 12): Drawable = states(
    shape(ChatTheme.PRESS, radius, 2, Color.WHITE),
    shape(ChatTheme.PRESS, radius),
    shape(Color.TRANSPARENT, radius),
)

/** Round icon-button background: visible disc at rest, white ring on focus. */
internal fun Context.buttonBg(radius: Int = 12): Drawable = states(
    shape(ChatTheme.SURFACE_HI, radius, 2, Color.WHITE),
    shape(ChatTheme.SURFACE_HI, radius),
    shape(ChatTheme.SURFACE, radius, 1, ChatTheme.STROKE),
)

/** Accent-filled round button for the primary action. */
internal fun Context.accentBg(radius: Int = 22): Drawable = states(
    shape(ChatTheme.ACCENT_HI, radius, 2, Color.WHITE),
    shape(ChatTheme.ACCENT_HI, radius),
    shape(ChatTheme.ACCENT, radius),
)
