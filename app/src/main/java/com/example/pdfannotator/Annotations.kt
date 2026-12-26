package com.example.pdfannotator

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot

/** All coordinates and sizes are in PDF page units, so zoom never moves annotations. */
sealed class Annotation {
    abstract val color: Int
    abstract fun draw(canvas: Canvas)
    abstract fun hits(x: Float, y: Float, radius: Float): Boolean
    abstract fun toJson(): JSONObject

    /** The area a text-like annotation covers, or null for drawings. */
    open fun bounds(): RectF? = null

    class Stroke(
        override val color: Int,
        val width: Float,
        val points: MutableList<PointF> = mutableListOf()
    ) : Annotation() {
        override fun draw(canvas: Canvas) {
            if (points.isEmpty()) return
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).also {
                it.color = color
                it.strokeWidth = width
                it.style = Paint.Style.STROKE
                it.strokeCap = Paint.Cap.ROUND
                it.strokeJoin = Paint.Join.ROUND
            }
            val path = Path()
            path.moveTo(points[0].x, points[0].y)
            // A tiny segment makes a single tap visible as a dot.
            if (points.size == 1) path.lineTo(points[0].x + 0.1f, points[0].y)
            for (i in 1 until points.size) path.lineTo(points[i].x, points[i].y)
            canvas.drawPath(path, paint)
        }

        override fun hits(x: Float, y: Float, radius: Float): Boolean {
            val limit = radius + width / 2
            if (points.size == 1) return hypot(x - points[0].x, y - points[0].y) <= limit
            return points.zipWithNext().any { (a, b) -> distance(x, y, a, b) <= limit }
        }

        private fun distance(x: Float, y: Float, a: PointF, b: PointF): Float {
            val dx = b.x - a.x
            val dy = b.y - a.y
            val len = dx * dx + dy * dy
            val t = if (len == 0f) 0f else (((x - a.x) * dx + (y - a.y) * dy) / len).coerceIn(0f, 1f)
            return hypot(x - a.x - t * dx, y - a.y - t * dy)
        }

        override fun toJson(): JSONObject {
            val array = JSONArray()
            points.forEach { array.put(it.x.toDouble()).put(it.y.toDouble()) }
            return JSONObject().put("type", "stroke").put("color", color)
                .put("width", width.toDouble()).put("points", array)
        }
    }

    class Note(
        override val color: Int,
        val x: Float,
        val y: Float,
        val text: String,
        val size: Float
    ) : Annotation() {
        private fun paint() = Paint(Paint.ANTI_ALIAS_FLAG).also {
            it.color = color
            it.textSize = size
        }

        override fun draw(canvas: Canvas) {
            val paint = paint()
            text.split("\n").forEachIndexed { i, line ->
                canvas.drawText(line, x, y + i * size * 1.2f, paint)
            }
        }

        override fun bounds(): RectF {
            val paint = paint()
            val lines = text.split("\n")
            val width = lines.maxOf { paint.measureText(it) }
            return RectF(x, y - size, x + width, y + (lines.size - 1) * size * 1.2f + size * 0.3f)
        }

        override fun hits(x: Float, y: Float, radius: Float): Boolean {
            val box = bounds()
            box.inset(-radius, -radius)
            return box.contains(x, y)
        }

        override fun toJson(): JSONObject = JSONObject().put("type", "note").put("color", color)
            .put("x", x.toDouble()).put("y", y.toDouble()).put("text", text).put("size", size.toDouble())
    }

    /** Typeset math. See [MathLayout] for the typing rules. */
    class MathNote(
        override val color: Int,
        val x: Float,
        val y: Float,
        val text: String,
        val size: Float
    ) : Annotation() {
        private val box by lazy { MathLayout.build(text, size) }

        override fun draw(canvas: Canvas) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).also { it.color = color }
            box.draw(canvas, x, y, paint)
        }

        override fun bounds(): RectF = RectF(x, y - box.asc, x + box.w, y + box.desc)

        override fun hits(x: Float, y: Float, radius: Float): Boolean {
            val area = bounds()
            area.inset(-radius, -radius)
            return area.contains(x, y)
        }

        override fun toJson(): JSONObject = JSONObject().put("type", "math").put("color", color)
            .put("x", x.toDouble()).put("y", y.toDouble()).put("text", text).put("size", size.toDouble())
    }

    companion object {
        fun fromJson(o: JSONObject): Annotation =
            if (o.getString("type") == "math") {
                MathNote(o.getInt("color"), o.getDouble("x").toFloat(), o.getDouble("y").toFloat(),
                    o.getString("text"), o.getDouble("size").toFloat())
            } else if (o.getString("type") == "note") {
                Note(o.getInt("color"), o.getDouble("x").toFloat(), o.getDouble("y").toFloat(),
                    o.getString("text"), o.getDouble("size").toFloat())
            } else {
                val a = o.getJSONArray("points")
                val points = MutableList(a.length() / 2) {
                    PointF(a.getDouble(it * 2).toFloat(), a.getDouble(it * 2 + 1).toFloat())
                }
                Stroke(o.getInt("color"), o.getDouble("width").toFloat(), points)
            }
    }
}
