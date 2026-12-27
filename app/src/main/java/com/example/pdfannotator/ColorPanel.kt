package com.example.pdfannotator

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/** A hue and saturation disc: the angle picks the hue, the distance from the centre the saturation. */
class ColorWheel(context: Context) : View(context) {
    var hue = 0f
        set(value) {
            field = value
            invalidate()
        }
    var sat = 1f
        set(value) {
            field = value
            invalidate()
        }
    var brightness = 1f
        set(value) {
            field = value
            invalidate()
        }
    var onPick: (() -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private var cx = 0f
    private var cy = 0f
    private var radius = 0f
    private val huePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val satPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val limit = (240 * density).toInt()
        val size = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            limit
        } else {
            min(limit, MeasureSpec.getSize(widthMeasureSpec))
        }
        setMeasuredDimension(size, size)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        cx = w / 2f
        cy = h / 2f
        radius = min(w, h) / 2f - 14 * density
        val hues = IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f)) }
        huePaint.shader = SweepGradient(cx, cy, hues, null)
        satPaint.shader = RadialGradient(cx, cy, radius, Color.WHITE, 0x00FFFFFF, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawCircle(cx, cy, radius, huePaint)
        canvas.drawCircle(cx, cy, radius, satPaint)
        dimPaint.color = Color.argb(((1f - brightness) * 255).toInt(), 0, 0, 0)
        canvas.drawCircle(cx, cy, radius, dimPaint)

        val angle = Math.toRadians(hue.toDouble()).toFloat()
        val x = cx + cos(angle) * sat * radius
        val y = cy + sin(angle) * sat * radius
        fill.color = Color.HSVToColor(floatArrayOf(hue, sat, brightness))
        canvas.drawCircle(x, y, 11 * density, fill)
        line.color = Color.WHITE
        line.strokeWidth = 3 * density
        canvas.drawCircle(x, y, 11 * density, line)
        line.color = 0x66000000
        line.strokeWidth = 1 * density
        canvas.drawCircle(x, y, 13 * density, line)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                // Keep the scroll view from taking over the drag.
                parent?.requestDisallowInterceptTouchEvent(true)
                val dx = event.x - cx
                val dy = event.y - cy
                var degrees = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
                if (degrees < 0f) degrees += 360f
                hue = degrees
                sat = (hypot(dx, dy) / radius).coerceIn(0f, 1f)
                onPick?.invoke()
            }
            MotionEvent.ACTION_UP -> performClick()
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

/** Limits the height of the content so the panel always fits on screen. */
private class CappedScrollView(context: Context) : ScrollView(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Stay below the island (about 150dp) and leave room for the title row.
        val screen = resources.displayMetrics.heightPixels
        val density = resources.displayMetrics.density
        val cap = maxOf((120 * density).toInt(), min((screen * 0.62f).toInt(), screen - (240 * density).toInt()))
        val limit = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            cap
        } else {
            min(cap, MeasureSpec.getSize(heightMeasureSpec))
        }
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
    }
}

/** A colour picker: wheel, brightness, hex code, saved colours and a set of basic colours. */
class ColorPanel(context: Context) : LinearLayout(context) {
    var onColor: ((Int) -> Unit)? = null
    var onClose: (() -> Unit)? = null

    private val wheel = ColorWheel(context)
    private val brightness = SeekBar(context)
    private val preview = View(context)
    private val hex = EditText(context)
    private val savedRow = LinearLayout(context)
    private val prefs = context.getSharedPreferences("colors", Context.MODE_PRIVATE)
    private var updatingHex = false

    private val basics = intArrayOf(
        0xFFE53935.toInt(), 0xFFFB8C00.toInt(), 0xFFFFB300.toInt(), 0xFFFDD835.toInt(), 0xFF9CCC27.toInt(), 0xFF2E9E4F.toInt(),
        0xFF00A99D.toInt(), 0xFF00B8D9.toInt(), 0xFF4FA3F7.toInt(), 0xFF1E5BD6.toInt(), 0xFF4B3FBF.toInt(), 0xFF8E44AD.toInt(),
        0xFFE91E8C.toInt(), 0xFFF48FB1.toInt(), 0xFF795548.toInt(), 0xFF000000.toInt(), 0xFF888888.toInt(), 0xFFFFFFFF.toInt())

    init {
        orientation = LinearLayout.VERTICAL
        background = context.rounded(Palette.surface, 24, 0x30FFFFFF)
        elevation = context.dp(20).toFloat()
        val pad = context.dp(14)
        setPadding(pad, pad, pad, pad)
        // Stops touches on the panel from reaching the page underneath.
        isClickable = true

        val title = TextView(context).apply {
            text = "Color"
            textSize = 15f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        }
        val done = TextView(context).apply {
            text = "Done"
            textSize = 14f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(context.dp(20), context.dp(8), context.dp(20), context.dp(8))
            background = context.ripple(context.gradient(18), 18)
            isClickable = true
            onTap { onClose?.invoke() }
        }
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(done)
        })

        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        content.addView(wheel, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = context.dp(6)
        })
        wheel.onPick = { changed() }

        brightness.apply {
            max = 100
            progressDrawable = ColorDrawable(Color.TRANSPARENT)
            thumbTintList = ColorStateList.valueOf(Color.WHITE)
            setPadding(context.dp(14), 0, context.dp(14), 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        wheel.brightness = progress / 100f
                        changed()
                    }
                }

                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        }
        content.addView(brightness, LinearLayout.LayoutParams(MATCH_PARENT, context.dp(30)).apply {
            topMargin = context.dp(4)
        })

        hex.apply {
            textSize = 15f
            setTextColor(Color.WHITE)
            typeface = Typeface.MONOSPACE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            filters = arrayOf(InputFilter.LengthFilter(7))
            background = context.rounded(Palette.background, 12)
            setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
            setSingleLine()
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (updatingHex) return
                    val text = s?.toString()?.trim() ?: return
                    val code = if (text.startsWith("#")) text else "#$text"
                    if (code.length == 7) {
                        try {
                            setFrom(Color.parseColor(code), fromHex = true)
                        } catch (e: IllegalArgumentException) {
                            // Not a valid code yet: wait for more typing.
                        }
                    }
                }
            })
        }
        val save = TextView(context).apply {
            text = "Save"
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(context.dp(16), context.dp(8), context.dp(16), context.dp(8))
            background = context.ripple(context.rounded(Palette.background, 12), 12)
            isClickable = true
            onTap { saveCurrent() }
        }
        content.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(preview, LinearLayout.LayoutParams(context.dp(40), context.dp(40)))
            addView(hex, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                setMargins(context.dp(10), 0, context.dp(10), 0)
            })
            addView(save)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(8) })

        content.addView(label("Saved (hold a colour to remove it)"))
        savedRow.gravity = Gravity.CENTER_VERTICAL
        content.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(savedRow)
        })

        content.addView(label("Basic colours"))
        for (rowStart in basics.indices step 6) {
            content.addView(LinearLayout(context).apply {
                for (i in rowStart until min(rowStart + 6, basics.size)) {
                    addView(swatch(basics[i], null) { setFrom(basics[i]) },
                        LinearLayout.LayoutParams(context.dp(38), context.dp(38)).apply {
                            setMargins(context.dp(3), context.dp(3), context.dp(3), context.dp(3))
                        })
                }
            })
        }

        addView(CappedScrollView(context).apply { addView(content) },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(4) })
    }

    private fun label(text: String) = TextView(context).apply {
        this.text = text
        textSize = 12f
        setTextColor(Palette.muted)
        setPadding(0, context.dp(12), 0, context.dp(4))
    }

    private fun swatch(color: Int, onLong: (() -> Unit)?, onClick: () -> Unit): View = View(context).apply {
        background = context.ripple(context.rounded(color, 19, 0x66FFFFFF), 19)
        isClickable = true
        onTap(onClick)
        if (onLong != null) {
            setOnLongClickListener {
                onLong()
                true
            }
        }
    }

    private fun current(): Int = Color.HSVToColor(floatArrayOf(wheel.hue, wheel.sat, wheel.brightness))

    /** Moves the wheel, the bar and the hex box to a colour, and reports it. */
    private fun setFrom(color: Int, fromHex: Boolean = false) {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        wheel.hue = hsv[0]
        wheel.sat = hsv[1]
        wheel.brightness = hsv[2]
        brightness.progress = (hsv[2] * 100).toInt()
        changed(fromHex)
    }

    private fun changed(fromHex: Boolean = false) {
        val color = current()
        preview.background = context.rounded(color, 20, Color.WHITE)
        val bright = Color.HSVToColor(floatArrayOf(wheel.hue, wheel.sat, 1f))
        brightness.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.BLACK, bright)).apply { cornerRadius = context.dp(15).toFloat() }
        if (!fromHex) {
            updatingHex = true
            hex.setText("#%06X".format(color and 0xFFFFFF))
            updatingHex = false
        }
        onColor?.invoke(color)
    }

    private fun saved(): List<Int> =
        (prefs.getString("saved", "") ?: "").split(",").mapNotNull { it.toIntOrNull() }

    private fun saveCurrent() {
        val color = current()
        val list = (listOf(color) + saved().filter { it != color }).take(12)
        prefs.edit().putString("saved", list.joinToString(",")).apply()
        refreshSaved()
    }

    private fun refreshSaved() {
        savedRow.removeAllViews()
        val list = saved()
        if (list.isEmpty()) {
            savedRow.addView(TextView(context).apply {
                text = "Nothing saved yet. Tap Save to keep a colour."
                textSize = 12f
                setTextColor(Palette.muted)
                setPadding(0, context.dp(8), 0, context.dp(8))
            })
        }
        list.forEach { color ->
            savedRow.addView(swatch(color, {
                prefs.edit().putString("saved", saved().filter { it != color }.joinToString(",")).apply()
                refreshSaved()
            }) { setFrom(color) }, LinearLayout.LayoutParams(context.dp(38), context.dp(38)).apply {
                setMargins(context.dp(3), context.dp(3), context.dp(3), context.dp(3))
            })
        }
    }

    fun close() {
        hex.clearFocus()
        val keyboard = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        keyboard.hideSoftInputFromWindow(windowToken, 0)
        visibility = View.GONE
    }

    fun open(color: Int) {
        refreshSaved()
        // Show the colour without reporting it back as a change.
        val callback = onColor
        onColor = null
        setFrom(color)
        onColor = callback
        visibility = View.VISIBLE
    }
}
