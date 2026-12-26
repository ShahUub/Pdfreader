package com.example.pdfannotator

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.min

/**
 * The row of annotation tools. It is drawn by hand so every cell has exactly the same size
 * and the highlight on the selected tool can never spill outside the island.
 */
class ToolStrip(context: Context) : View(context) {
    class Item(val tool: Tool, val icon: Int, val label: String)

    var items: List<Item> = emptyList()
        set(value) {
            field = value
            requestLayout()
            invalidate()
        }
    var selected: Tool = Tool.PAN
        set(value) {
            field = value
            invalidate()
        }
    var onSelect: ((Tool) -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private var cell = 0f
    private val icons = HashMap<Int, Drawable>()
    private val highlight = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, 10.5f, context.resources.displayMetrics)
    }

    init {
        contentDescription = "Tools"
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val ideal = 54f * density
        val available = MeasureSpec.getSize(widthMeasureSpec).toFloat()
        cell = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED || items.isEmpty()) {
            ideal
        } else {
            min(ideal, available / items.size)
        }
        setMeasuredDimension((cell * items.size).toInt(), (58f * density).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val inset = 3f * density
        val iconSize = (24f * density).toInt()
        items.forEachIndexed { i, item ->
            val left = i * cell
            if (item.tool == selected) {
                highlight.shader = LinearGradient(left, 0f, left + cell, h,
                    Palette.green, Palette.blue, Shader.TileMode.CLAMP)
                canvas.drawRoundRect(left + inset, inset, left + cell - inset, h - inset,
                    16f * density, 16f * density, highlight)
            }
            val icon = icons.getOrPut(item.icon) { context.getDrawable(item.icon)!!.mutate() }
            val centerX = left + cell / 2f
            val top = (8f * density).toInt()
            icon.setBounds((centerX - iconSize / 2f).toInt(), top,
                (centerX + iconSize / 2f).toInt(), top + iconSize)
            icon.draw(canvas)
            canvas.drawText(item.label, centerX, top + iconSize + 13f * density, labelPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP && cell > 0f) {
            val index = (event.x / cell).toInt()
            if (index in items.indices && event.y in 0f..height.toFloat()) {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onSelect?.invoke(items[index].tool)
                performClick()
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
