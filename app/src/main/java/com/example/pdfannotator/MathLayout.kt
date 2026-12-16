package com.example.pdfannotator

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface

/**
 * Typesets simple typed math, for example: (a+b)/2, x^2, a_n, sqrt(x+1), ∑_(i=1)^(n) i, pi.
 * Every box is measured around a baseline: [asc] above it and [desc] below it.
 */
object MathLayout {
    abstract class Box(val w: Float, val asc: Float, val desc: Float) {
        abstract fun draw(canvas: Canvas, x: Float, y: Float, paint: Paint)
    }

    private enum class Kind { VAR, UP, OP, BIG, FUNC }

    private sealed class Node
    private class Str(val s: String, val kind: Kind) : Node()
    private class Seq(val items: List<Node>) : Node()
    private class Group(val inner: Node) : Node()
    private class Frac(val top: Node, val bottom: Node) : Node()
    private class Script(val base: Node, val sup: Node?, val sub: Node?) : Node()
    private class Root(val inner: Node) : Node()

    private val upright: Typeface = Typeface.SERIF
    private val italic: Typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)

    private val greek = mapOf(
        "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ε",
        "theta" to "θ", "lambda" to "λ", "mu" to "μ", "pi" to "π", "sigma" to "σ",
        "phi" to "φ", "omega" to "ω", "Delta" to "Δ", "Sigma" to "Σ", "Omega" to "Ω",
        "infty" to "∞", "inf" to "∞")
    private val functions = listOf("sin", "cos", "tan", "cot", "sec", "csc", "log", "ln",
        "lim", "exp", "min", "max", "det")
    private val bigOperators = mapOf("sum" to "∑", "prod" to "∏", "int" to "∫")
    private val names: List<String> =
        (greek.keys + functions + bigOperators.keys + "sqrt").sortedByDescending { it.length }

    fun build(expr: String, size: Float): Box = layout(Parser(expr).parse(), size)

    // ---------------------------------------------------------------- parsing

    private fun strip(node: Node): Node = if (node is Group) node.inner else node

    private class Parser(private val src: String) {
        private var i = 0

        fun parse(): Node = seq(false)

        private fun peek(): Char? {
            while (i < src.length && src[i].isWhitespace()) i++
            return src.getOrNull(i)
        }

        private fun seq(inParen: Boolean): Node {
            val items = mutableListOf<Node>()
            while (true) {
                val c = peek() ?: break
                if (c == ')') {
                    if (inParen) break
                    i++
                    items.add(Str(")", Kind.UP))
                    continue
                }
                items.add(fraction())
            }
            return if (items.size == 1) items[0] else Seq(items)
        }

        /** a/b, where each side is one item: a number, a letter, a power or a (group). */
        private fun fraction(): Node {
            var left = script()
            while (peek() == '/') {
                i++
                val right = script()
                left = Frac(strip(left), strip(right))
            }
            return left
        }

        private fun script(): Node {
            val base = atom()
            var sup: Node? = null
            var sub: Node? = null
            while (true) {
                val c = peek()
                if (c == '^' && sup == null) {
                    i++
                    sup = strip(atom())
                } else if (c == '_' && sub == null) {
                    i++
                    sub = strip(atom())
                } else {
                    break
                }
            }
            return if (sup == null && sub == null) base else Script(base, sup, sub)
        }

        private fun atom(): Node {
            val c = peek() ?: return Seq(emptyList())
            return when {
                c == '(' -> {
                    i++
                    val inner = seq(true)
                    if (peek() == ')') i++
                    Group(inner)
                }
                c == ')' -> Seq(emptyList())
                c.isDigit() || c == '.' -> {
                    val start = i
                    while (i < src.length && (src[i].isDigit() || src[i] == '.')) i++
                    Str(src.substring(start, i), Kind.UP)
                }
                c.isLetter() -> word()
                c == '√' -> {
                    i++
                    Root(strip(atom()))
                }
                c == '∑' || c == '∏' || c == '∫' -> {
                    i++
                    Str(c.toString(), Kind.BIG)
                }
                else -> symbol()
            }
        }

        private fun word(): Node {
            val rest = src.substring(i)
            val name = names.firstOrNull { rest.startsWith(it) }
            if (name == null) {
                val c = src[i]
                i++
                return Str(c.toString(), Kind.VAR)
            }
            i += name.length
            return when {
                name == "sqrt" -> Root(strip(atom()))
                name in functions -> {
                    val fn = Str(name, Kind.FUNC)
                    // sin(x) stays together, so sin(x)/cos(x) is a fraction of two calls.
                    if (peek() == '(') Seq(listOf(fn, atom())) else fn
                }
                name in bigOperators -> Str(bigOperators.getValue(name), Kind.BIG)
                else -> {
                    val glyph = greek.getValue(name)
                    Str(glyph, if (glyph == "∞") Kind.UP else Kind.VAR)
                }
            }
        }

        private fun symbol(): Node {
            val c = src[i]
            val next = src.getOrNull(i + 1)
            i++
            fun op(s: String): Node = Str(s, Kind.OP)
            return when {
                c == '<' && next == '=' -> { i++; op("≤") }
                c == '>' && next == '=' -> { i++; op("≥") }
                c == '!' && next == '=' -> { i++; op("≠") }
                c == '-' && next == '>' -> { i++; op("→") }
                c == '-' -> op("−")
                c == '*' -> op("·")
                c in "+=<>±×÷≤≥≠≈→·" -> op(c.toString())
                c == ',' -> Str(",", Kind.FUNC)
                else -> Str(c.toString(), Kind.UP)
            }
        }
    }

    // ----------------------------------------------------------------- layout

    private fun layout(node: Node, size: Float): Box = when (node) {
        is Str -> textBox(node, size)
        is Seq -> seqBox(node.items.map { layout(it, size) })
        is Group -> {
            val inner = layout(node.inner, size)
            seqBox(listOf(parenBox("(", inner, size), inner, parenBox(")", inner, size)))
        }
        is Frac -> {
            val small = maxOf(size * 0.9f, 5f)
            fracBox(layout(node.top, small), layout(node.bottom, small), size)
        }
        is Script -> {
            val small = maxOf(size * 0.65f, 5f)
            scriptBox(layout(node.base, size), node.sup?.let { layout(it, small) },
                node.sub?.let { layout(it, small) }, size)
        }
        is Root -> rootBox(layout(node.inner, size), size)
    }

    private fun textBox(n: Str, size: Float): Box {
        val big = n.kind == Kind.BIG
        val s = if (big) size * 1.4f else size
        val face = if (n.kind == Kind.VAR) italic else upright
        val meter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = face
            textSize = s
        }
        val textWidth = meter.measureText(n.s)
        val padLeft = if (n.kind == Kind.OP) size * 0.22f else 0f
        val padRight = when (n.kind) {
            Kind.OP -> size * 0.22f
            Kind.FUNC -> size * 0.12f
            else -> 0f
        }
        // Big operators sit lower, so they are centred on the line of the fraction bars.
        val drop = if (big) size * 0.2f else 0f
        val asc = if (big) s * 0.7f else s * 0.78f
        val desc = if (big) s * 0.35f else s * 0.25f
        return object : Box(padLeft + textWidth + padRight, asc, desc) {
            override fun draw(canvas: Canvas, x: Float, y: Float, paint: Paint) {
                paint.style = Paint.Style.FILL
                paint.typeface = face
                paint.textSize = s
                canvas.drawText(n.s, x + padLeft, y + drop, paint)
            }
        }
    }

    /** A bracket that grows to match tall content such as a fraction. */
    private fun parenBox(ch: String, inner: Box, size: Float): Box {
        val k = ((inner.asc + inner.desc) / size).coerceIn(1f, 2.6f)
        if (k < 1.25f) return textBox(Str(ch, Kind.UP), size)
        val s = size * k
        val meter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = upright
            textSize = s
        }
        val drop = -(inner.asc - inner.desc) / 2 + 0.25f * s
        return object : Box(meter.measureText(ch), inner.asc, inner.desc) {
            override fun draw(canvas: Canvas, x: Float, y: Float, paint: Paint) {
                paint.style = Paint.Style.FILL
                paint.typeface = upright
                paint.textSize = s
                canvas.drawText(ch, x, y + drop, paint)
            }
        }
    }

    private fun seqBox(parts: List<Box>): Box {
        if (parts.size == 1) return parts[0]
        var w = 0f
        var asc = 0f
        var desc = 0f
        for (p in parts) {
            w += p.w
            asc = maxOf(asc, p.asc)
            desc = maxOf(desc, p.desc)
        }
        return object : Box(w, asc, desc) {
            override fun draw(canvas: Canvas, x: Float, y: Float, paint: Paint) {
                var cx = x
                for (p in parts) {
                    p.draw(canvas, cx, y, paint)
                    cx += p.w
                }
            }
        }
    }

    private fun fracBox(top: Box, bottom: Box, size: Float): Box {
        val axis = size * 0.3f
        val gap = size * 0.14f
        val pad = size * 0.12f
        val w = maxOf(top.w, bottom.w) + 2 * pad
        val asc = axis + gap + top.desc + top.asc
        val desc = maxOf(0f, bottom.asc + bottom.desc + gap - axis)
        return object : Box(w, asc, desc) {
            override fun draw(canvas: Canvas, x: Float, y: Float, paint: Paint) {
                top.draw(canvas, x + (w - top.w) / 2, y - axis - gap - top.desc, paint)
                bottom.draw(canvas, x + (w - bottom.w) / 2, y - axis + gap + bottom.asc, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = size * 0.06f
                paint.strokeCap = Paint.Cap.BUTT
                canvas.drawLine(x + pad * 0.4f, y - axis, x + w - pad * 0.4f, y - axis, paint)
            }
        }
    }

    private fun scriptBox(base: Box, sup: Box?, sub: Box?, size: Float): Box {
        val gap = size * 0.04f
        val supY = if (sup == null) 0f else -(maxOf(size * 0.4f, base.asc * 0.55f) + sup.desc)
        val subY = if (sub == null) 0f else maxOf(size * 0.18f, base.desc * 0.9f) + sub.asc * 0.35f
        val side = maxOf(sup?.w ?: 0f, sub?.w ?: 0f)
        val asc = maxOf(base.asc, if (sup == null) 0f else sup.asc - supY)
        val desc = maxOf(base.desc, if (sub == null) 0f else subY + sub.desc)
        return object : Box(base.w + gap + side, asc, desc) {
            override fun draw(canvas: Canvas, x: Float, y: Float, paint: Paint) {
                base.draw(canvas, x, y, paint)
                sup?.draw(canvas, x + base.w + gap, y + supY, paint)
                sub?.draw(canvas, x + base.w + gap, y + subY, paint)
            }
        }
    }

    private fun rootBox(inner: Box, size: Float): Box {
        val gap = size * 0.12f
        val hook = size * 0.6f
        val stroke = size * 0.07f
        val asc = inner.asc + gap + stroke
        return object : Box(hook + inner.w + gap, asc, inner.desc) {
            override fun draw(canvas: Canvas, x: Float, y: Float, paint: Paint) {
                val barY = y - inner.asc - gap
                val bottom = y + inner.desc
                val path = Path()
                path.moveTo(x, barY + (bottom - barY) * 0.6f)
                path.lineTo(x + hook * 0.35f, bottom)
                path.lineTo(x + hook, barY)
                path.lineTo(x + hook + inner.w + gap, barY)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = stroke
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeJoin = Paint.Join.ROUND
                canvas.drawPath(path, paint)
                inner.draw(canvas, x + hook, y, paint)
            }
        }
    }
}
