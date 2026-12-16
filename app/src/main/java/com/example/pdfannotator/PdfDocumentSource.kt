package com.example.pdfannotator

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Size
import java.io.File
import java.io.OutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class PageImage(val bitmap: Bitmap, val width: Int, val height: Int)

/** Thread-safe wrapper: PdfRenderer allows only one open page at a time. */
class PdfDocumentSource(file: File) {
    private val renderer: PdfRenderer
    private var closed = false

    init {
        val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        renderer = try {
            PdfRenderer(fd)
        } catch (e: Exception) {
            fd.close()
            throw e
        }
    }

    val pageCount = renderer.pageCount

    /** Page sizes, needed to lay out continuous scrolling. Read once, off the UI thread. */
    val pageSizes: List<Size> = List(pageCount) { i ->
        renderer.openPage(i).use { Size(it.width, it.height) }
    }

    @Synchronized
    fun render(index: Int, requestedScale: Float): PageImage {
        check(!closed) { "Document is closed" }
        renderer.openPage(index).use { page ->
            // Cap bitmap memory at about 6 megapixels.
            val scale = min(requestedScale, sqrt(6_000_000f / (page.width.toFloat() * page.height)))
            val bitmap = Bitmap.createBitmap(
                max(1, (page.width * scale).toInt()), max(1, (page.height * scale).toInt()),
                Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return PageImage(bitmap, page.width, page.height)
        }
    }

    /** Pages become images; annotations are drawn on top. */
    fun export(annotations: Map<Int, List<Annotation>>, out: OutputStream) {
        val output = PdfDocument()
        try {
            for (i in 0 until pageCount) {
                val image = render(i, 2f)
                val info = PdfDocument.PageInfo.Builder(image.width, image.height, i + 1).create()
                val page = output.startPage(info)
                page.canvas.drawBitmap(image.bitmap, null, Rect(0, 0, image.width, image.height), null)
                annotations[i]?.forEach { it.draw(page.canvas) }
                output.finishPage(page)
            }
            output.writeTo(out)
        } finally {
            output.close()
        }
    }

    @Synchronized
    fun close() {
        if (!closed) renderer.close()
        closed = true
    }
}
