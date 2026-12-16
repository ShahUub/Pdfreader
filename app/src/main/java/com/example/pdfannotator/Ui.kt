package com.example.pdfannotator

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowInsets
import android.widget.ImageView

object Palette {
    val background = Color.rgb(15, 16, 32)
    val surface = Color.rgb(30, 31, 54)
    val island = Color.argb(245, 8, 8, 12)
    val accent = Color.rgb(124, 92, 255)
    val pink = Color.rgb(255, 92, 122)
    val muted = Color.rgb(160, 162, 190)
}

fun Context.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

fun Context.rounded(fill: Int, radius: Int, outline: Int? = null) = GradientDrawable().apply {
    setColor(fill)
    cornerRadius = dp(radius).toFloat()
    if (outline != null) setStroke(dp(1), outline)
}

fun Context.gradient(radius: Int) = GradientDrawable(
    GradientDrawable.Orientation.TL_BR, intArrayOf(Palette.accent, Palette.pink)
).apply { cornerRadius = dp(radius).toFloat() }

/** Adds a touch ripple on top of an optional background. */
fun Context.ripple(content: Drawable?, radius: Int): Drawable = RippleDrawable(
    ColorStateList.valueOf(0x40FFFFFF), content, rounded(Color.WHITE, radius))

fun View.onTap(action: () -> Unit) = setOnClickListener {
    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    action()
}

fun Context.iconButton(icon: Int, label: String, action: () -> Unit) = ImageView(this).apply {
    setImageResource(icon)
    contentDescription = label
    if (Build.VERSION.SDK_INT >= 26) tooltipText = label
    val pad = context.dp(11)
    setPadding(pad, pad, pad, pad)
    background = context.ripple(null, 23)
    isClickable = true
    isFocusable = true
    onTap(action)
}

/** Sets the content and keeps it clear of system bars and the keyboard. */
fun Activity.setScreen(root: View) {
    root.setBackgroundColor(Palette.background)
    root.setOnApplyWindowInsetsListener { v, insets ->
        if (Build.VERSION.SDK_INT >= 30) {
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsets.CONSUMED
        } else {
            @Suppress("DEPRECATION")
            v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
            insets
        }
    }
    @Suppress("DEPRECATION")
    window.statusBarColor = Palette.background
    @Suppress("DEPRECATION")
    window.navigationBarColor = Palette.background
    setContentView(root)
}
