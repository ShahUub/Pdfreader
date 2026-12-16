package com.example.pdfannotator

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

data class Book(
    val key: String,
    val name: String,
    val lastPage: Int = 0,
    val bookmarks: Set<Int> = emptySet(),
    val pages: Int = 0
)

/** Recent documents, newest first. Call update, import and remove carefully: they write to storage. */
class Library(private val context: Context) {
    private val prefs = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    private val dir = File(context.filesDir, "documents").apply { mkdirs() }

    fun pdfFile(key: String) = File(dir, "$key.pdf")
    fun annotationFile(key: String) = File(dir, "$key.json")
    fun coverFile(key: String) = File(dir, "$key.png")

    fun books(): List<Book> {
        val array = JSONArray(prefs.getString("books", "[]"))
        return List(array.length()) { i ->
            val o = array.getJSONObject(i)
            val marks = o.getJSONArray("bookmarks")
            Book(o.getString("key"), o.getString("name"), o.getInt("lastPage"),
                List(marks.length()) { marks.getInt(it) }.toSet(), o.optInt("pages"))
        }
    }

    fun book(key: String) = books().firstOrNull { it.key == key }

    private fun write(books: List<Book>) {
        val array = JSONArray()
        books.forEach {
            array.put(JSONObject().put("key", it.key).put("name", it.name)
                .put("lastPage", it.lastPage).put("pages", it.pages).put("bookmarks", JSONArray(it.bookmarks.sorted())))
        }
        prefs.edit().putString("books", array.toString()).apply()
    }

    /** Saves changes without changing the list order. */
    fun update(book: Book) = write(books().map { if (it.key == book.key) book else it })

    fun moveToTop(book: Book) = write(listOf(book) + books().filter { it.key != book.key })

    fun remove(key: String) {
        pdfFile(key).delete()
        coverFile(key).delete()
        annotationFile(key).delete()
        File(dir, "$key.json.bak").delete()
        write(books().filter { it.key != key })
    }

    /** Copies a PDF into app storage. The content hash links it to its saved annotations. */
    fun import(uri: Uri): Book {
        val temp = File.createTempFile("import", ".tmp", dir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            context.contentResolver.openInputStream(uri)!!.use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        digest.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                    }
                }
            }
            // Fails here for damaged or password-protected files, before they are listed.
            PdfDocumentSource(temp).close()
            val key = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            if (!pdfFile(key).exists()) check(temp.renameTo(pdfFile(key))) { "Could not store the file" }
            return book(key) ?: Book(key, displayName(uri))
        } finally {
            temp.delete()
        }
    }

    /** Saves a thumbnail of page one and returns the page count. Slow: call off the UI thread. */
    fun makeCover(key: String): Int {
        val source = PdfDocumentSource(pdfFile(key))
        try {
            val image = source.render(0, 240f / source.pageSizes[0].width)
            coverFile(key).outputStream().use {
                image.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            return source.pageCount
        } finally {
            source.close()
        }
    }

    private fun displayName(uri: Uri): String {
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
        return name ?: uri.lastPathSegment ?: "Document.pdf"
    }
}
