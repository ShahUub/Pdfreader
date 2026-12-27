package com.example.pdfannotator

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

class ReaderActivity : Activity() {
    private lateinit var library: Library
    private lateinit var book: Book
    private lateinit var reader: ReaderView
    private lateinit var screen: FrameLayout
    private lateinit var island: LinearLayout
    private lateinit var dock: LinearLayout
    private lateinit var editor: NoteEditor
    private lateinit var colorPanel: ColorPanel
    private lateinit var collapsed: LinearLayout
    private lateinit var expanded: LinearLayout
    private lateinit var options: LinearLayout
    private lateinit var colorDot: View
    private lateinit var undoButton: ImageView
    private lateinit var redoButton: ImageView
    private lateinit var bookmarkButton: ImageView
    private lateinit var nightButton: ImageView
    private lateinit var pageChip: TextView
    private lateinit var toolStrip: ToolStrip
    private var noteSize = 18f
    private var noteMath = false
    private var noteTarget: Triple<Int, Float, Float>? = null

    private val worker = Executors.newSingleThreadExecutor()
    private var document: PdfDocumentSource? = null
    private var annotating = false
    private var exporting = false
    private var pendingExport: Uri? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        library = Library(this)
        book = intent.getStringExtra(KEY)?.let { library.book(it) } ?: return finish()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        reader = ReaderView(this).apply {
            setBackgroundColor(Palette.background)
            night = getPreferences(MODE_PRIVATE).getBoolean("night", false)
            inkColor = getPreferences(MODE_PRIVATE).getInt("ink", Color.RED)
            onPageChanged = ::pageChanged
            onTextRequest = ::askForNote
            onTap = ::toggleBars
        }
        screen = FrameLayout(this)
        screen.addView(reader)
        island = buildIsland()
        screen.addView(island, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(10) })
        dock = buildDock()
        screen.addView(dock, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(14) })
        editor = NoteEditor(this).apply { visibility = View.GONE }
        screen.addView(editor, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(dp(10), 0, dp(10), dp(10))
        })
        colorPanel = ColorPanel(this).apply {
            visibility = View.GONE
            onColor = { color ->
                reader.inkColor = color
                getPreferences(MODE_PRIVATE).edit().putInt("ink", color).apply()
                updateColorDot()
                updateDraft()
            }
            onClose = { close() }
        }
        screen.addView(colorPanel, FrameLayout.LayoutParams(
            minOf(dp(330), resources.displayMetrics.widthPixels - dp(24)), WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(150) })
        editor.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (editor.visibility == View.VISIBLE && bottom - top != oldBottom - oldTop) revealNote()
        }
        reader.onResized = { if (editor.visibility == View.VISIBLE) revealNote() }
        setScreen(screen)
        selectTool(Tool.PAN)
        updateHistory()
        load()
    }

    private fun pill() = LinearLayout(this).apply {
        background = rounded(Palette.island, 28, 0x30FFFFFF)
        elevation = dp(12).toFloat()
        setPadding(dp(10), dp(10), dp(10), dp(10))
        clipChildren = false
        clipToPadding = false
        // Stop touches on gaps in the bar from drawing on the page underneath.
        isClickable = true
    }

    private fun square(size: Int) = LinearLayout.LayoutParams(dp(size), dp(size))

    private fun centered() = LinearLayout(this).apply { gravity = Gravity.CENTER }

    /** The island: a small capsule that expands into the annotation tools. */
    private fun buildIsland(): LinearLayout {
        collapsed = centered().apply {
            addView(TextView(context).apply {
                text = book.name
                textSize = 14f
                setTextColor(Color.WHITE)
                maxLines = 1
                maxWidth = dp(180)
                ellipsize = TextUtils.TruncateAt.MIDDLE
                setPadding(dp(14), 0, dp(14), 0)
            })
            addView(iconButton(R.drawable.ic_pen, "Annotate") { setAnnotating(true) }.apply {
                background = ripple(gradient(23), 23)
            }, square(46))
        }

        toolStrip = ToolStrip(this).apply {
            items = Tool.values().map { tool ->
                val (icon, name) = when (tool) {
                    Tool.PAN -> R.drawable.ic_move to "Move"
                    Tool.PEN -> R.drawable.ic_pen to "Pen"
                    Tool.HIGHLIGHT -> R.drawable.ic_highlight to "Marker"
                    Tool.TEXT -> R.drawable.ic_text to "Text"
                    Tool.MATH -> R.drawable.ic_math to "Math"
                    Tool.ERASER -> R.drawable.ic_eraser to "Erase"
                }
                ToolStrip.Item(tool, icon, name)
            }
            onSelect = { tool -> selectTool(tool) }
        }

        options = centered().apply { visibility = View.GONE }

        colorDot = View(this)
        val colorButton = FrameLayout(this).apply {
            contentDescription = "Color"
            background = ripple(null, 23)
            addView(colorDot, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
            isClickable = true
            isFocusable = true
            onTap { toggleColorPanel() }
        }
        updateColorDot()
        undoButton = iconButton(R.drawable.ic_undo, "Undo") { history(true) }
        redoButton = iconButton(R.drawable.ic_redo, "Redo") { history(false) }

        val actionRow = centered().apply {
            addView(colorButton, square(46))
            addView(iconButton(R.drawable.ic_width, "Size") { toggleOptions("width") }, square(46))
            addView(divider())
            addView(undoButton, square(46))
            addView(redoButton, square(46))
            addView(divider())
            addView(iconButton(R.drawable.ic_check, "Done") { setAnnotating(false) }.apply {
                background = ripple(gradient(23), 23)
            }, square(46))
        }

        expanded = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
            addView(toolStrip)
            addView(options, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
                .apply { topMargin = dp(6) })
            addView(actionRow, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
                .apply { topMargin = dp(6) })
        }

        return pill().apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(collapsed, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            addView(expanded, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(0x40FFFFFF)
        layoutParams = LinearLayout.LayoutParams(dp(1), dp(24)).apply { setMargins(dp(6), 0, dp(6), 0) }
    }

    private fun buildDock(): LinearLayout {
        pageChip = TextView(this).apply {
            text = "…"
            textSize = 13f
            maxLines = 1
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            minWidth = dp(64)
            setPadding(dp(10), 0, dp(10), 0)
            background = ripple(rounded(Palette.surface, 20), 20)
            contentDescription = "Go to page"
            isClickable = true
            isFocusable = true
            onTap { askForPage() }
        }
        bookmarkButton = iconButton(R.drawable.ic_bookmark, "Bookmark this page") { toggleBookmark() }
        nightButton = iconButton(R.drawable.ic_night, "Night mode") { toggleNight() }
        if (reader.night) nightButton.setColorFilter(Palette.accent)
        return pill().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(iconButton(R.drawable.ic_back, "Library") { finish() }, square(44))
            addView(pageChip, LinearLayout.LayoutParams(WRAP_CONTENT, dp(40)))
            addView(bookmarkButton, square(44))
            addView(iconButton(R.drawable.ic_list, "Bookmarks") { showBookmarks() }, square(44))
            addView(nightButton, square(44))
            addView(iconButton(R.drawable.ic_export, "Export PDF") { pickExportTarget() }, square(44))
        }
    }

    /** A short fade, used instead of animating view bounds, which could leave parts misaligned. */
    private fun fade(view: View) {
        view.alpha = 0f
        view.animate().alpha(1f).setDuration(160).start()
    }

    private fun toggleColorPanel() {
        if (colorPanel.visibility == View.VISIBLE) {
            colorPanel.close()
            return
        }
        options.visibility = View.GONE
        colorPanel.open(reader.inkColor)
        fade(colorPanel)
    }

    private fun toggleOptions(kind: String) {
        if (colorPanel.visibility == View.VISIBLE) colorPanel.close()
        if (options.visibility == View.VISIBLE && options.tag == kind) {
            options.visibility = View.GONE
            return
        }
        options.removeAllViews()
        options.tag = kind
        // The size button adjusts whichever tool is active, and never switches tools.
        when (reader.tool) {
            Tool.HIGHLIGHT -> sizeChoices(
                listOf("Thin" to 8f, "Medium" to 14f, "Thick" to 22f, "Extra thick" to 32f),
                reader.markerWidth) { reader.markerWidth = it }
            Tool.TEXT, Tool.MATH -> sizeChoices(
                listOf("Small" to 12f, "Medium" to 18f, "Large" to 26f, "Huge" to 36f),
                noteSize) {
                noteSize = it
                editor.setSize(it)
                updateDraft()
            }
            else -> sizeChoices(
                listOf("Fine" to 1f, "Medium" to 2.5f, "Thick" to 5f, "Extra thick" to 9f),
                reader.penWidth) { reader.penWidth = it }
        }
        options.visibility = View.VISIBLE
        fade(options)
    }

    private fun sizeChoices(choices: List<Pair<String, Float>>, current: Float, apply: (Float) -> Unit) {
        choices.forEachIndexed { i, (name, value) ->
            options.addView(swatch(name, Color.WHITE, 8 + i * 6, current == value) {
                apply(value)
                toggleOptions("width")
            }, square(48))
        }
    }

    /** A round choice, with a ring when selected. */
    private fun swatch(name: String, fill: Int, size: Int, selected: Boolean, action: () -> Unit) =
        FrameLayout(this).apply {
            contentDescription = name
            background = ripple(if (selected) rounded(0x20FFFFFF, 24, Color.WHITE) else null, 24)
            addView(View(context).apply { background = rounded(fill, 24, 0x80FFFFFF.toInt()) },
                FrameLayout.LayoutParams(dp(size), dp(size), Gravity.CENTER))
            isClickable = true
            isFocusable = true
            onTap(action)
        }

    private fun updateColorDot() {
        colorDot.background = rounded(reader.inkColor, 13, Color.WHITE)
    }

    private fun updateHistory() {
        val store = reader.store
        listOf(undoButton to (store?.canUndo == true), redoButton to (store?.canRedo == true))
            .forEach { (view, enabled) ->
                view.isEnabled = enabled
                view.alpha = if (enabled) 1f else 0.3f
            }
    }

    private fun load() {
        val key = book.key
        val startPage = book.lastPage
        worker.execute {
            val result = runCatching {
                PdfDocumentSource(library.pdfFile(key)) to AnnotationStore(library.annotationFile(key))
            }
            runOnUiThread {
                result.onSuccess { (source, store) ->
                    if (isDestroyed) {
                        source.close()
                    } else {
                        document = source
                        reader.open(source, store, startPage)
                        store.onChange = ::updateHistory
                        updateHistory()
                        pendingExport?.let { pendingExport = null; export(it) }
                    }
                }.onFailure {
                    toast("Could not open PDF: ${it.message}")
                    finish()
                }
            }
        }
    }

    private fun pageChanged(page: Int) {
        pageChip.text = "${page + 1} / ${document?.pageCount ?: 0}"
        val marked = page in book.bookmarks
        bookmarkButton.setImageResource(
            if (marked) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark)
        if (marked) bookmarkButton.setColorFilter(Palette.pink) else bookmarkButton.clearColorFilter()
        book = book.copy(lastPage = page)
    }

    private fun setAnnotating(value: Boolean) {
        annotating = value
        if (!value && editor.visibility == View.VISIBLE) finishNote()
        if (!value) colorPanel.close()
        collapsed.visibility = if (value) View.GONE else View.VISIBLE
        expanded.visibility = if (value) View.VISIBLE else View.GONE
        options.visibility = View.GONE
        fade(if (value) expanded else collapsed)
        // The dock steps aside while drawing.
        dock.visibility = if (value) View.GONE else View.VISIBLE
        selectTool(if (value) Tool.PEN else Tool.PAN)
    }

    private fun selectTool(tool: Tool) {
        if (editor.visibility == View.VISIBLE) {
            // Tapping the active tool again keeps what is being typed.
            if (tool == reader.tool) return
            finishNote()
        }
        reader.tool = tool
        toolStrip.selected = tool
        options.visibility = View.GONE
    }

    /** In reading mode, a tap hides or shows the floating bars. */
    private fun toggleBars() {
        if (annotating) return
        val next = if (dock.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        island.visibility = next
        dock.visibility = next
        if (next == View.VISIBLE) {
            fade(island)
            fade(dock)
        }
    }

    private fun toggleNight() {
        reader.night = !reader.night
        if (reader.night) nightButton.setColorFilter(Palette.accent) else nightButton.clearColorFilter()
        getPreferences(MODE_PRIVATE).edit().putBoolean("night", reader.night).apply()
    }

    private fun askForPage() {
        val count = document?.pageCount ?: return
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "1 – $count"
        }
        AlertDialog.Builder(this).setTitle("Go to page").setView(input)
            .setPositiveButton("Go") { _, _ ->
                input.text.toString().toIntOrNull()?.let { reader.goToPage(it - 1) }
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun toggleBookmark() {
        if (document == null) return
        val page = reader.currentPage
        book = book.copy(bookmarks = if (page in book.bookmarks) book.bookmarks - page else book.bookmarks + page)
        library.update(book)
        pageChanged(page)
    }

    private fun showBookmarks() {
        val marks = book.bookmarks.sorted()
        if (marks.isEmpty()) return toast("No bookmarks yet. Tap the bookmark icon to add one.")
        AlertDialog.Builder(this).setTitle("Bookmarks")
            .setItems(marks.map { "Page ${it + 1}" }.toTypedArray()) { _, i -> reader.goToPage(marks[i]) }
            .show()
    }

    private fun askForNote(page: Int, x: Float, y: Float) {
        val store = reader.store ?: return
        if (editor.visibility == View.VISIBLE) {
            // Tapping the page while typing moves the note there.
            noteTarget = Triple(page, x, y)
            updateDraft()
            revealNote()
            return
        }
        noteMath = reader.tool == Tool.MATH
        noteTarget = Triple(page, x, y)
        editor.onTextChange = { updateDraft() }
        editor.onSize = { size ->
            noteSize = size
            updateDraft()
        }
        editor.onDone = { text ->
            noteTarget?.let { (target, nx, ny) -> store.add(target, makeNote(text, nx, ny)) }
            finishNote()
        }
        editor.onCancel = { finishNote() }
        editor.open(noteMath, reader.inkColor, noteSize)
        updateDraft()
    }

    private fun makeNote(text: String, x: Float, y: Float): Annotation =
        if (noteMath) Annotation.MathNote(reader.inkColor, x, y, text, noteSize * 1.15f)
        else Annotation.Note(reader.inkColor, x, y, text, noteSize)

    /** Shows what is being typed on the page, at the spot that was tapped. */
    private fun updateDraft() {
        val (page, x, y) = noteTarget ?: return
        val text = editor.text()
        reader.setDraft(page, x, y, if (text.isBlank()) null else makeNote(text, x, y))
    }

    private fun revealNote() {
        val (page, x, y) = noteTarget ?: return
        reader.reveal(page, x, y, (editor.height + dp(10)).toFloat())
    }

    private fun finishNote() {
        editor.close()
        reader.clearDraft()
        noteTarget = null
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            colorPanel.visibility == View.VISIBLE -> colorPanel.close()
            editor.visibility == View.VISIBLE -> finishNote()
            else -> super.onBackPressed()
        }
    }

    private fun history(undo: Boolean) {
        val store = reader.store ?: return
        val changed = (if (undo) store.undo() else store.redo()) ?: return
        if (changed != reader.currentPage) reader.goToPage(changed) else reader.invalidate()
    }

    private fun pickExportTarget() {
        if (document == null || exporting) return
        val name = book.name.removeSuffix(".pdf") + "-annotated.pdf"
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf")
            .putExtra(Intent.EXTRA_TITLE, name), 2)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        // The screen may have been recreated, with the document still loading.
        if (document == null) pendingExport = uri else export(uri)
    }

    private fun export(uri: Uri) {
        val source = document ?: return
        val annotations = reader.store?.snapshot() ?: return
        exporting = true
        toast("Exporting… keep this screen open")
        worker.execute {
            val result = runCatching {
                contentResolver.openOutputStream(uri, "wt")!!.use { source.export(annotations, it) }
            }
            runOnUiThread {
                exporting = false
                result.onSuccess { toast("PDF exported") }
                    .onFailure { toast("Export failed: ${it.message}") }
            }
        }
    }

    private fun toast(message: String) = Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()

    override fun onPause() {
        super.onPause()
        if (document != null) library.update(book)
    }

    override fun onDestroy() {
        if (::reader.isInitialized) reader.release()
        val source = document
        // Queued after any export, so closing never interrupts it.
        worker.execute { source?.close() }
        worker.shutdown()
        super.onDestroy()
    }

    companion object {
        const val KEY = "book"
    }
}
