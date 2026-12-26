package com.example.pdfannotator

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.util.LruCache
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.OverScroller
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class Tool { PAN, PEN, HIGHLIGHT, TEXT, MATH, ERASER }

/**
 * Continuous vertical reader. "Document" coordinates are all pages stacked top to bottom;
 * annotations use coordinates local to their own page.
 */
class ReaderView(context: Context) : View(context) {
    var tool = Tool.PAN
    var inkColor = Color.RED
    var penWidth = 2.5f
    var markerWidth = 14f
    var onResized: (() -> Unit)? = null
    var night = false
        set(value) { field = value; invalidate() }
    var onTextRequest: ((Int, Float, Float) -> Unit)? = null
    var onPageChanged: ((Int) -> Unit)? = null
    var onTap: (() -> Unit)? = null

    private var source: PdfDocumentSource? = null
    var store: AnnotationStore? = null
        private set

    private var pages = emptyList<RectF>()
    private var docWidth = 1f
    private var docHeight = 1f
    private val gap = 8f

    // Space kept free for the floating island and dock.
    private val padTop = 84f * context.resources.displayMetrics.density
    private val padBottom = 92f * context.resources.displayMetrics.density
    private val shadowPaint = Paint().apply { color = 0x40000000 }
    private var zoom = 1f
    private var scrollXpx = 0f
    private var scrollYpx = 0f
    private val scale get() = width / docWidth * zoom

    var currentPage = 0
        private set
    private var pendingPage: Int? = null

    private class Cached(val bitmap: Bitmap, val scale: Float)

    private val cacheBytes = (Runtime.getRuntime().maxMemory() / 4).toInt()
    private val cache = object : LruCache<Int, Cached>(cacheBytes) {
        override fun sizeOf(key: Int, value: Cached) = value.bitmap.allocationByteCount
    }
    private val renderThread = Executors.newSingleThreadExecutor()
    private val pending = mutableSetOf<Int>()
    private val failed = mutableSetOf<Int>()
    @Volatile private var visible = IntRange.EMPTY

    private val nightPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f)))
    }
    private val dayPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private var stroke: Annotation.Stroke? = null
    private var strokePage = -1
    private var multiTouch = false
    private var lastX = 0f
    private var lastY = 0f

    private val scroller = OverScroller(context)

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (tool != Tool.PAN || multiTouch) return false
            scroller.fling(scrollXpx.toInt(), scrollYpx.toInt(), -vx.toInt(), -vy.toInt(),
                0, maxScrollX().toInt(), 0, maxScrollY().toInt())
            postInvalidateOnAnimation()
            return true
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (tool == Tool.PAN) onTap?.invoke()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (tool != Tool.PAN) return false
            zoomTo(if (zoom > 1.1f) 1f else 2.5f, e.x, e.y)
            return true
        }
    })

    private val pinch = ScaleGestureDetector(context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                zoomTo(zoom * d.scaleFactor, d.focusX, d.focusY)
                return true
            }
        })

    init {
        // Quick scale (double tap and drag) would clash with drawing.
        pinch.isQuickScaleEnabled = false
    }

    fun open(source: PdfDocumentSource, store: AnnotationStore, startPage: Int) {
        this.source = source
        this.store = store
        docWidth = source.pageSizes.maxOfOrNull { it.width }?.toFloat() ?: 1f
        var top = 0f
        pages = source.pageSizes.map { size ->
            val left = (docWidth - size.width) / 2
            RectF(left, top, left + size.width, top + size.height).also { top = it.bottom + gap }
        }
        docHeight = max(1f, top - gap)
        goToPage(startPage)
    }

    fun goToPage(index: Int) {
        if (pages.isEmpty()) return
        val page = index.coerceIn(0, pages.size - 1)
        scroller.forceFinished(true)
        if (width == 0) {
            pendingPage = page
            return
        }
        scrollYpx = pages[page].top * scale
        clamp()
        currentPage = page
        onPageChanged?.invoke(page)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val waiting = pendingPage
        if (waiting != null) {
            pendingPage = null
            goToPage(waiting)
            return
        }
        if (oldw > 0 && w != oldw) {
            // Keep the reading position after rotation.
            val ratio = w.toFloat() / oldw
            scrollXpx *= ratio
            scrollYpx *= ratio
        }
        clamp()
        onResized?.invoke()
    }

    private fun maxScrollX() = max(0f, docWidth * scale - width)
    private fun maxScrollY() = max(0f, docHeight * scale + padTop + padBottom + extraBottom - height)

    // ---- the note being typed: shown on the page with an outline and a target
    private var draft: Annotation? = null
    private var draftPage = -1
    private var draftX = 0f
    private var draftY = 0f
    private var extraBottom = 0f
    private val draftFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val draftLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    fun setDraft(page: Int, x: Float, y: Float, note: Annotation?) {
        draftPage = page
        draftX = x
        draftY = y
        draft = note
        invalidate()
    }

    fun clearDraft() {
        draft = null
        draftPage = -1
        extraBottom = 0f
        clamp()
        invalidate()
    }

    /** Scrolls so a point is not hidden behind the editor panel or the keyboard. */
    fun reveal(page: Int, x: Float, y: Float, coverBottom: Float) {
        if (width == 0 || page !in pages.indices) return
        val density = resources.displayMetrics.density
        extraBottom = max(0f, coverBottom - padBottom)
        clamp()
        val rect = pages[page]
        val visibleBottom = height - coverBottom
        val screenY = originY() + (rect.top + y) * scale
        if (screenY < padTop + 24 * density || screenY > visibleBottom - 56 * density) {
            scrollYpx += screenY - (padTop + (visibleBottom - padTop) * 0.4f)
        }
        val screenX = (rect.left + x) * scale - scrollXpx
        if (screenX < 24 * density || screenX > width - 24 * density) {
            scrollXpx += screenX - width / 2f
        }
        clamp()
        invalidate()
    }

    private fun drawDraft(canvas: Canvas) {
        val unit = resources.displayMetrics.density / scale
        draft?.let { note ->
            note.draw(canvas)
            note.bounds()?.let { box ->
                val area = RectF(box)
                area.inset(-5 * unit, -4 * unit)
                draftFill.color = (Palette.accent and 0x00FFFFFF) or 0x30000000
                canvas.drawRoundRect(area, 4 * unit, 4 * unit, draftFill)
                draftLine.color = Palette.accent
                draftLine.strokeWidth = 1.5f * unit
                draftLine.pathEffect = DashPathEffect(floatArrayOf(6 * unit, 4 * unit), 0f)
                canvas.drawRoundRect(area, 4 * unit, 4 * unit, draftLine)
            }
        }
        // A target on the exact point where the text will start.
        draftLine.pathEffect = null
        draftLine.color = Palette.accent
        draftLine.strokeWidth = 2f * unit
        val ring = 7 * unit
        canvas.drawCircle(draftX, draftY, ring, draftLine)
        canvas.drawLine(draftX - ring * 1.9f, draftY, draftX + ring * 1.9f, draftY, draftLine)
        canvas.drawLine(draftX, draftY - ring * 1.9f, draftX, draftY + ring * 1.9f, draftLine)
    }

    private fun clamp() {
        scrollXpx = scrollXpx.coerceIn(0f, maxScrollX())
        scrollYpx = scrollYpx.coerceIn(0f, maxScrollY())
    }

    private fun zoomTo(target: Float, focusX: Float, focusY: Float) {
        if (width == 0) return
        val old = scale
        val documentY = (focusY - originY()) / old
        zoom = target.coerceIn(1f, 6f)
        scrollXpx = (scrollXpx + focusX) * scale / old - focusX
        scrollYpx = padTop + documentY * scale - focusY
        clamp()
        invalidate()
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollXpx = scroller.currX.toFloat()
            scrollYpx = scroller.currY.toFloat()
            clamp()
            postInvalidateOnAnimation()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (pages.isEmpty() || width == 0) return
        val s = scale
        val top = -originY() / s
        val bottom = (height - originY()) / s
        val first = pages.indexOfFirst { it.bottom >= top }
        if (first < 0) return
        var last = first
        while (last + 1 < pages.size && pages[last + 1].top <= bottom) last++
        visible = first..last

        canvas.save()
        // Center the document when it is shorter than the screen.
        canvas.translate(-scrollXpx, originY())
        canvas.scale(s, s)
        for (i in first..last) {
            val rect = pages[i]
            val cached = cache.get(i)
            canvas.drawRect(rect.left + 2f, rect.top + 3f, rect.right + 2f, rect.bottom + 3f, shadowPaint)
            if (cached == null) {
                canvas.drawRect(rect, Paint().apply { color = if (night) Color.BLACK else Color.WHITE })
            } else {
                canvas.drawBitmap(cached.bitmap, null, rect, if (night) nightPaint else dayPaint)
            }
            val wanted = renderScale(rect)
            if (cached == null || abs(cached.scale - wanted) > wanted * 0.25f) requestRender(i, wanted)

            canvas.save()
            canvas.clipRect(rect)
            canvas.translate(rect.left, rect.top)
            store?.page(i)?.forEach { it.draw(canvas) }
            if (i == strokePage) stroke?.draw(canvas)
            if (i == draftPage) drawDraft(canvas)
            canvas.restore()
        }
        canvas.restore()

        // The page crossing the upper third of the screen counts as current.
        val probe = (height / 3f - originY()) / s
        val page = pages.indexOfFirst { it.bottom >= probe }.let { if (it < 0) pages.size - 1 else it }
        if (page != currentPage) {
            currentPage = page
            post { onPageChanged?.invoke(currentPage) }
        }
    }

    private fun originY(): Float {
        val free = height - padTop - padBottom - extraBottom
        val content = docHeight * scale
        return if (content < free) padTop + (free - content) / 2 else padTop - scrollYpx
    }

    /** Match screen resolution, but keep a single page within a third of the cache. */
    private fun renderScale(rect: RectF) =
        min(scale, sqrt(min(6_000_000f, cacheBytes / 12f) / (rect.width() * rect.height())))

    private fun requestRender(index: Int, wanted: Float) {
        val doc = source ?: return
        if (index in failed || !pending.add(index)) return
        renderThread.execute {
            // Skip pages that scrolled away while waiting in the queue.
            val skip = index !in visible
            val image = if (skip) null else runCatching { doc.render(index, wanted) }.getOrNull()
            post {
                pending.remove(index)
                if (image != null) cache.put(index, Cached(image.bitmap, wanted))
                else if (!skip) failed.add(index)
                invalidate()
            }
        }
    }

    private fun pageAt(x: Float, y: Float): Int {
        val dx = (x + scrollXpx) / scale
        val dy = (y - originY()) / scale
        return pages.indexOfFirst { it.contains(dx, dy) }
    }

    private fun local(page: Int, x: Float, y: Float): PointF {
        val rect = pages[page]
        return PointF(((x + scrollXpx) / scale - rect.left).coerceIn(0f, rect.width()),
            ((y - originY()) / scale - rect.top).coerceIn(0f, rect.height()))
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (pages.isEmpty()) return false
        pinch.onTouchEvent(event)
        gestures.onTouchEvent(event)

        val lifting = if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) event.actionIndex else -1
        var fx = 0f
        var fy = 0f
        var count = 0
        for (i in 0 until event.pointerCount) {
            if (i != lifting) {
                fx += event.getX(i)
                fy += event.getY(i)
                count++
            }
        }
        fx /= count
        fy /= count

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                multiTouch = false
                val page = pageAt(fx, fy)
                if (page >= 0 && (tool == Tool.PEN || tool == Tool.HIGHLIGHT)) {
                    val highlight = tool == Tool.HIGHLIGHT
                    val color = if (highlight) (inkColor and 0x00FFFFFF) or 0x55000000 else inkColor
                    strokePage = page
                    stroke = Annotation.Stroke(color, if (highlight) markerWidth else penWidth,
                        mutableListOf(local(page, fx, fy)))
                } else if (tool == Tool.ERASER) {
                    erase(fx, fy)
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                multiTouch = true
                stroke = null
            }
            MotionEvent.ACTION_MOVE -> {
                if (multiTouch || tool == Tool.PAN) {
                    scrollXpx -= fx - lastX
                    scrollYpx -= fy - lastY
                    clamp()
                } else if (tool == Tool.ERASER) {
                    erase(fx, fy)
                } else {
                    stroke?.points?.add(local(strokePage, fx, fy))
                }
            }
            MotionEvent.ACTION_UP -> {
                stroke?.let { store?.add(strokePage, it) }
                stroke = null
                val page = pageAt(fx, fy)
                if (!multiTouch && (tool == Tool.TEXT || tool == Tool.MATH) && page >= 0) {
                    val point = local(page, fx, fy)
                    onTextRequest?.invoke(page, point.x, point.y)
                }
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> stroke = null
        }
        lastX = fx
        lastY = fy
        invalidate()
        return true
    }

    private fun erase(x: Float, y: Float) {
        val page = pageAt(x, y)
        if (page < 0) return
        val point = local(page, x, y)
        store?.eraseAt(page, point.x, point.y, 12f * resources.displayMetrics.density / scale)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    fun release() {
        visible = IntRange.EMPTY
        source = null
        renderThread.shutdown()
        cache.evictAll()
    }
}
