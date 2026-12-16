package com.example.pdfannotator

import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Holds annotations per page, with undo/redo and autosave. */
class AnnotationStore(file: File) {
    private val storage = AtomicFile(file)
    private val pages = mutableMapOf<Int, MutableList<Annotation>>()

    private class Edit(val page: Int, val item: Annotation, val index: Int, val added: Boolean)

    private val undoStack = ArrayDeque<Edit>()
    private val redoStack = ArrayDeque<Edit>()

    var onChange: (() -> Unit)? = null
    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    init { load() }

    fun page(index: Int): List<Annotation> = pages[index] ?: emptyList()

    fun snapshot(): Map<Int, List<Annotation>> = pages.mapValues { it.value.toList() }

    fun add(page: Int, item: Annotation) {
        val list = pages.getOrPut(page) { mutableListOf() }
        record(Edit(page, item, list.size, true))
        list.add(item)
        save()
        onChange?.invoke()
    }

    fun eraseAt(page: Int, x: Float, y: Float, radius: Float): Boolean {
        val list = pages[page] ?: return false
        val index = list.indexOfLast { it.hits(x, y, radius) }
        if (index < 0) return false
        record(Edit(page, list.removeAt(index), index, false))
        save()
        onChange?.invoke()
        return true
    }

    private fun record(edit: Edit) {
        undoStack.addLast(edit)
        redoStack.clear()
    }

    /** Returns the changed page, or null if there was nothing to undo. */
    fun undo(): Int? {
        val edit = undoStack.removeLastOrNull() ?: return null
        apply(edit, !edit.added)
        redoStack.addLast(edit)
        onChange?.invoke()
        return edit.page
    }

    fun redo(): Int? {
        val edit = redoStack.removeLastOrNull() ?: return null
        apply(edit, edit.added)
        undoStack.addLast(edit)
        onChange?.invoke()
        return edit.page
    }

    private fun apply(edit: Edit, insert: Boolean) {
        val list = pages.getOrPut(edit.page) { mutableListOf() }
        if (insert) list.add(edit.index.coerceAtMost(list.size), edit.item) else list.remove(edit.item)
        save()
    }

    private fun save() {
        val root = JSONObject()
        pages.forEach { (page, list) ->
            root.put(page.toString(), JSONArray().also { a -> list.forEach { a.put(it.toJson()) } })
        }
        val out = storage.startWrite()
        try {
            out.write(root.toString().toByteArray())
            storage.finishWrite(out)
        } catch (e: Exception) {
            storage.failWrite(out)
        }
    }

    private fun load() {
        try {
            val root = JSONObject(String(storage.readFully()))
            root.keys().forEach { key ->
                val a = root.getJSONArray(key)
                pages[key.toInt()] = MutableList(a.length()) { Annotation.fromJson(a.getJSONObject(it)) }
            }
        } catch (e: Exception) {
            pages.clear() // No saved annotations yet, or the file is unreadable.
        }
    }
}
