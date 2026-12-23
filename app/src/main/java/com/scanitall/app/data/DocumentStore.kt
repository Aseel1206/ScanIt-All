package com.scanitall.app.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.toBitmap
import com.scanitall.app.core.OcrLine
import com.scanitall.app.core.PdfPage
import com.scanitall.app.core.PdfWriter
import com.scanitall.app.scan.Recognizers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID

/** Loads an image upright (EXIF applied) and no larger than needed for recognition. */
suspend fun loadBitmap(context: Context, data: Any, maxSize: Int = 2600): Bitmap {
    val request = ImageRequest.Builder(context).data(data).size(maxSize).precision(Precision.INEXACT)
        .memoryCachePolicy(CachePolicy.DISABLED).allowHardware(false).build()
    val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult
        ?: throw IOException("Couldn't open that image")
    return result.image.toBitmap()
}

class DocumentStore(private val context: Context, private val dao: DocDao) {
    private val root = File(context.filesDir, "documents").apply { mkdirs() }

    fun file(name: String) = File(root, name)

    /** Adds pages to [docId], or to a new document when null. Returns the document id. */
    suspend fun addPages(docId: Long?, title: String, uris: List<Uri>): Long = withContext(Dispatchers.IO) {
        val files = mutableListOf<File>()
        try {
            uris.forEach { uri ->
                val f = file("${UUID.randomUUID()}.jpg")
                files += f
                val bitmap = loadBitmap(context, uri)
                f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            }
        } catch (e: Exception) {
            files.forEach(File::delete)
            throw e
        }
        val id = docId ?: dao.insert(Doc(title = title))
        val start = (dao.pagesNow(id).maxOfOrNull { it.position } ?: -1) + 1
        files.forEachIndexed { i, f -> dao.insertPage(Page(docId = id, fileName = f.name, position = start + i)) }
        id
    }

    /** Reads the text of pages that have not been processed yet. */
    suspend fun recognizeText(docId: Long, hindi: Boolean) = withContext(Dispatchers.Default) {
        dao.pagesNow(docId).filter { it.linesJson.isEmpty() }.forEach { p ->
            val r = Recognizers.text(loadBitmap(context, file(p.fileName)), hindi)
            val json = JSONArray()
            r.lines.forEach { l ->
                json.put(JSONArray().put(l.text).put(l.x.toDouble()).put(l.y.toDouble()).put(l.w.toDouble()).put(l.h.toDouble()))
            }
            dao.setText(p.id, r.text, json.toString())
        }
    }

    suspend fun writePdf(docId: Long, out: OutputStream) = withContext(Dispatchers.IO) {
        val pages = dao.pagesNow(docId).map { p -> PdfPage(lines(p.linesJson)) { file(p.fileName).readBytes() } }
        PdfWriter(out).writeDocument(pages)
    }

    private fun lines(json: String): List<OcrLine> {
        if (json.isEmpty()) return emptyList()
        val a = JSONArray(json)
        return (0 until a.length()).map { i ->
            val l = a.getJSONArray(i)
            fun f(n: Int) = l.getDouble(n).toFloat()
            OcrLine(l.getString(0), f(1), f(2), f(3), f(4))
        }
    }

    suspend fun deletePage(page: Page) {
        dao.deletePage(page.id)
        file(page.fileName).delete()
    }

    suspend fun delete(docId: Long) {
        val files = dao.pagesNow(docId).map { file(it.fileName) }
        dao.delete(docId)
        files.forEach(File::delete)
    }
}
