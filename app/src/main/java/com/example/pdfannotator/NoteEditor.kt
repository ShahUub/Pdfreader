package com.example.pdfannotator

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/** Live preview of typed math, drawn the way it will appear on the page. */
class MathPreview(context: Context) : View(context) {
    var expr: String = ""
        set(value) {
            field = value
            invalidate()
        }
    var ink: Int = Color.BLACK
        set(value) {
            field = value
            invalidate()
        }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val density = resources.displayMetrics.density
        if (expr.isBlank()) {
            paint.style = Paint.Style.FILL
            paint.typeface = Typeface.DEFAULT
            paint.color = Color.GRAY
            paint.textSize = 14f * density
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText("Preview", width / 2f, height / 2f + 5f * density, paint)
            paint.textAlign = Paint.Align.LEFT
            return
        }
        val box = MathLayout.build(expr, 28f * density)
        val fitWidth = (width - 24f * density) / maxOf(box.w, 1f)
        val fitHeight = (height - 12f * density) / maxOf(box.asc + box.desc, 1f)
        val scale = minOf(1f, fitWidth, fitHeight)
        paint.color = ink
        canvas.save()
        canvas.translate((width - box.w * scale) / 2f, height / 2f + (box.asc - box.desc) / 2f * scale)
        canvas.scale(scale, scale)
        box.draw(canvas, 0f, 0f, paint)
        canvas.restore()
    }
}

/** A panel that slides in above the keyboard for typing a note or an equation. */
class NoteEditor(context: Context) : LinearLayout(context) {
    var onDone: ((String) -> Unit)? = null
    var onCancel: (() -> Unit)? = null
    var onTextChange: (() -> Unit)? = null
    var onSize: ((Float) -> Unit)? = null

    private class Chip(val label: String, val insert: String, val cursor: Int = insert.length)

    private val title = TextView(context)
    private val preview = MathPreview(context)
    private val symbols = HorizontalScrollView(context)
    private val help = TextView(context)
    private val field = EditText(context)
    private val place = TextView(context)

    private val sizes = listOf("S" to 12f, "M" to 18f, "L" to 26f, "XL" to 36f)
    private val sizeViews = mutableListOf<TextView>()
    private var size = 18f

    private val chips = listOf(
        Chip("a/b", "()/()", 1), Chip("x²", "^()", 2), Chip("x₂", "_()", 2), Chip("√", "√()", 2),
        Chip("∑", "∑_(i=1)^(n)"), Chip("∫", "∫_(a)^(b)"), Chip("( )", "()", 1),
        Chip("π", "π"), Chip("θ", "θ"), Chip("α", "α"), Chip("β", "β"), Chip("λ", "λ"),
        Chip("Δ", "Δ"), Chip("∞", "∞"), Chip("±", "±"), Chip("×", "×"), Chip("÷", "÷"),
        Chip("≤", "≤"), Chip("≥", "≥"), Chip("≠", "≠"), Chip("≈", "≈"), Chip("→", "→"), Chip("°", "°"))

    init {
        orientation = LinearLayout.VERTICAL
        background = context.rounded(Palette.surface, 24, 0x30FFFFFF)
        elevation = context.dp(16).toFloat()
        val pad = context.dp(14)
        setPadding(pad, pad, pad, pad)
        // Stops touches on the panel from reaching the page underneath.
        isClickable = true

        title.apply {
            textSize = 15f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        }
        val sizeRow = LinearLayout(context)
        sizes.forEachIndexed { i, (label, value) ->
            val chip = TextView(context).apply {
                text = label
                textSize = 12f + i
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isClickable = true
                onTap {
                    size = value
                    refreshSizes()
                    onSize?.invoke(value)
                }
            }
            sizeViews.add(chip)
            sizeRow.addView(chip, LinearLayout.LayoutParams(context.dp(40), context.dp(34)).apply {
                marginStart = context.dp(4)
            })
        }
        val header = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(sizeRow)
        }
        addView(header)

        place.apply {
            text = "Tap anywhere on the page to move it there. The dashed box shows where it will be."
            textSize = 12f
            setTextColor(Palette.muted)
        }
        addView(place, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = context.dp(4)
        })

        preview.background = context.rounded(Color.WHITE, 14)
        addView(preview, LinearLayout.LayoutParams(MATCH_PARENT, context.dp(76)).apply {
            topMargin = context.dp(10)
        })

        val chipRow = LinearLayout(context)
        chips.forEach { chip ->
            chipRow.addView(TextView(context).apply {
                text = chip.label
                textSize = 18f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = context.ripple(context.rounded(Palette.background, 12), 12)
                isClickable = true
                onTap { insert(chip) }
            }, LinearLayout.LayoutParams(context.dp(46), context.dp(44)).apply {
                setMargins(context.dp(3), 0, context.dp(3), 0)
            })
        }
        symbols.isHorizontalScrollBarEnabled = false
        symbols.addView(chipRow)
        addView(symbols, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = context.dp(8)
        })

        field.apply {
            textSize = 16f
            setTextColor(Color.WHITE)
            setHintTextColor(Palette.muted)
            background = context.rounded(Palette.background, 14)
            setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
            maxLines = 4
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    preview.expr = s?.toString() ?: ""
                    onTextChange?.invoke()
                }
            })
        }
        addView(field, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = context.dp(8)
        })

        help.apply {
            text = "/ makes a fraction, ^ a power, _ a subscript, sqrt( ) a root. " +
                "You can also type pi, theta, sum, int, <=, >=."
            textSize = 12f
            setTextColor(Palette.muted)
        }
        addView(help, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = context.dp(6)
        })

        val cancel = TextView(context).apply {
            text = "Cancel"
            textSize = 15f
            setTextColor(Palette.muted)
            gravity = Gravity.CENTER
            setPadding(context.dp(18), context.dp(12), context.dp(18), context.dp(12))
            background = context.ripple(null, 20)
            isClickable = true
            onTap { onCancel?.invoke() }
        }
        val add = TextView(context).apply {
            text = "Add"
            textSize = 15f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(context.dp(26), context.dp(12), context.dp(26), context.dp(12))
            background = context.ripple(context.gradient(20), 20)
            isClickable = true
            onTap { submit() }
        }
        val buttons = LinearLayout(context).apply {
            gravity = Gravity.END
            addView(cancel)
            addView(add, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginStart = context.dp(8)
            })
        }
        addView(buttons, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = context.dp(10)
        })
    }

    private fun insert(chip: Chip) {
        val length = field.length()
        val a = field.selectionStart.let { if (it < 0) length else it }
        val b = field.selectionEnd.let { if (it < 0) length else it }
        val start = minOf(a, b)
        field.text.replace(start, maxOf(a, b), chip.insert)
        field.setSelection(start + chip.cursor)
    }

    private fun submit() {
        val text = field.text.toString().trim()
        if (text.isEmpty()) onCancel?.invoke() else onDone?.invoke(text)
    }

    fun text(): String = field.text.toString()

    fun setSize(value: Float) {
        size = value
        refreshSizes()
    }

    private fun refreshSizes() {
        sizeViews.forEachIndexed { i, view ->
            val on = sizes[i].second == size
            view.background = context.ripple(
                if (on) context.gradient(10) else context.rounded(Palette.background, 10), 10)
        }
    }

    fun open(math: Boolean, ink: Int, initialSize: Float) {
        size = initialSize
        refreshSizes()
        title.text = if (math) "Add math" else "Add text"
        val mathVisibility = if (math) View.VISIBLE else View.GONE
        preview.visibility = mathVisibility
        symbols.visibility = mathVisibility
        help.visibility = mathVisibility
        field.hint = if (math) "(a+b)/2 + x^2 + sqrt(3)" else "Type your note"
        field.inputType = if (math) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        } else {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        field.setText("")
        preview.ink = ink
        preview.expr = ""
        visibility = View.VISIBLE
        field.requestFocus()
        field.post {
            val keyboard = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            keyboard.showSoftInput(field, 0)
        }
    }

    fun close() {
        val keyboard = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        keyboard.hideSoftInputFromWindow(windowToken, 0)
        visibility = View.GONE
        field.setText("")
    }
}
