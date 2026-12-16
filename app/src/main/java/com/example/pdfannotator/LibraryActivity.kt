package com.example.pdfannotator

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

/** Home screen: recent documents. */
class LibraryActivity : Activity() {
    private lateinit var library: Library
    private lateinit var cards: LinearLayout
    private val loading = mutableSetOf<String>()
    private val worker = Executors.newSingleThreadExecutor()
    private var importing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        library = Library(this)
        cards = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(100))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = gradient(28)
            setPadding(dp(24), dp(28), dp(24), dp(28))
            addView(label("My Library", 30f, Color.WHITE, true))
            addView(label("Read, highlight and sketch on your PDFs", 14f, Color.WHITE, false))
        }

        val openButton = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = ripple(gradient(30), 30)
            elevation = dp(10).toFloat()
            setPadding(dp(22), dp(14), dp(26), dp(14))
            addView(ImageView(context).apply { setImageResource(R.drawable.ic_plus) },
                LinearLayout.LayoutParams(dp(24), dp(24)))
            addView(label("  Open PDF", 16f, Color.WHITE, true))
            isClickable = true
            isFocusable = true
            onTap { pickPdf() }
        }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                setMargins(dp(16), dp(12), dp(16), dp(8))
            })
            addView(ScrollView(context).apply { addView(cards) },
                LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }

        setScreen(FrameLayout(this).apply {
            addView(column)
            addView(openButton, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(20) })
        })
        if (savedInstanceState == null) intent?.data?.let { import(it) }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun label(value: String, size: Float, tint: Int, bold: Boolean) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(tint)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun refresh() {
        cards.removeAllViews()
        val books = library.books()
        if (books.isEmpty()) {
            cards.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_document)
                setColorFilter(Palette.accent)
            }, LinearLayout.LayoutParams(MATCH_PARENT, dp(120)).apply { topMargin = dp(60) })
            cards.addView(label("No documents yet\nTap Open PDF to start", 16f, Palette.muted, false)
                .apply { gravity = Gravity.CENTER })
        }
        books.forEach { book ->
            cards.addView(card(book), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                .apply { topMargin = dp(12) })
            if (book.pages == 0 || !library.coverFile(book.key).exists()) loadCover(book.key)
        }
    }

    private fun card(book: Book): View {
        val cover = ImageView(this).apply {
            background = rounded(Color.WHITE, 8)
            clipToOutline = true
            scaleType = ImageView.ScaleType.CENTER_CROP
            val file = library.coverFile(book.key)
            if (file.exists()) setImageBitmap(BitmapFactory.decodeFile(file.path))
        }
        val details = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, 0, 0)
            addView(label(book.name, 16f, Color.WHITE, true).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            val total = if (book.pages > 0) " of ${book.pages}" else ""
            addView(label("Page ${book.lastPage + 1}$total", 13f, Palette.muted, false).apply {
                setPadding(0, dp(8), 0, dp(8))
            })
            addView(ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = book.pages.coerceAtLeast(1)
                progress = if (book.pages > 0) book.lastPage + 1 else 0
                progressTintList = ColorStateList.valueOf(Palette.accent)
            }, LinearLayout.LayoutParams(MATCH_PARENT, dp(6)))
        }
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = ripple(rounded(Palette.surface, 20), 20)
            setPadding(dp(14), dp(14), dp(18), dp(14))
            addView(cover, LinearLayout.LayoutParams(dp(68), dp(92)))
            addView(details, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            isClickable = true
            isFocusable = true
            onTap { read(book) }
            setOnLongClickListener { confirmRemove(book); true }
        }
    }

    private fun loadCover(key: String) {
        if (!loading.add(key)) return
        worker.execute {
            val result = runCatching { library.makeCover(key) }
            runOnUiThread {
                // A failed key stays in the set, so it is not retried in a loop.
                result.onSuccess { count ->
                    loading.remove(key)
                    library.book(key)?.let { library.update(it.copy(pages = count)) }
                    // Preferences are updated in memory at once, so the new count is visible.
                    if (!isDestroyed) refresh()
                }
            }
        }
    }

    private fun pickPdf() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf"), 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode == RESULT_OK) data?.data?.let { import(it) }
    }

    private fun import(uri: Uri) {
        if (importing) return
        importing = true
        worker.execute {
            val result = runCatching { library.import(uri) }
            runOnUiThread {
                importing = false
                if (!isDestroyed) result.onSuccess { read(it) }.onFailure {
                    Toast.makeText(this, "Could not open PDF: ${it.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun read(book: Book) {
        library.moveToTop(book)
        startActivity(Intent(this, ReaderActivity::class.java).putExtra(ReaderActivity.KEY, book.key))
    }

    private fun confirmRemove(book: Book) {
        AlertDialog.Builder(this).setTitle("Remove from library?")
            .setMessage("${book.name}\n\nThis deletes the app's copy, annotations and bookmarks. " +
                "Your original file and exported PDFs are not changed.")
            .setPositiveButton("Remove") { _, _ -> library.remove(book.key); refresh() }
            .setNegativeButton("Cancel", null).show()
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }
}
