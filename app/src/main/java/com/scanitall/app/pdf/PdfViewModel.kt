package com.scanitall.app.pdf

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.scanitall.app.ScanApp
import com.scanitall.app.data.Toggle
import com.scanitall.app.data.loadBitmap
import com.scanitall.app.scan.Recognizers
import com.scanitall.app.ui.safeFileName
import com.scanitall.app.ui.sharedFile
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/** Draws pages of an unprotected PDF. Android's renderer handles one page at a time, hence the lock. */
class PdfPreview(file: File) {
    private val renderer = PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))
    private val lock = Mutex()
    private var closed = false
    val count = renderer.pageCount

    /** The page about [size] pixels on its longer side, or null once the document has been closed. */
    suspend fun render(index: Int, size: Int): Bitmap? = withContext(Dispatchers.IO) {
        lock.withLock {
            if (closed || index !in 0 until count) return@withLock null
            renderer.openPage(index).use { p ->
                val scale = size.toFloat() / maxOf(p.width, p.height)
                val b = Bitmap.createBitmap(
                    (p.width * scale).toInt().coerceAtLeast(1), (p.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888,
                )
                b.eraseColor(Color.WHITE)
                p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                b
            }
        }
    }

    suspend fun close() = withContext(Dispatchers.IO) {
        lock.withLock { if (!closed) { closed = true; renderer.close() } }
    }
}

/** What to show as soon as a PDF chosen from the tools list has opened. */
enum class PdfTool { PAGES, COMPRESS, SPLIT, LOCK, UNLOCK, SIGN, WATERMARK, NUMBERS, PICTURES, TEXT }

class PdfVersion(val file: File, val preview: PdfPreview)

/** A finished file waiting for the user to save or share it. */
class ReadyFile(val file: File, val name: String, val size: String, val isWholeDocument: Boolean)

class PasswordRequest(val file: File, val name: String, val tool: PdfTool, val restricted: Boolean, val wrong: Boolean)

class PdfViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as ScanApp
    private val dir = File(app.cacheDir, "pdf")
    private val ops = PdfOps(dir)

    var name by mutableStateOf("")
        private set
    var current by mutableStateOf<PdfVersion?>(null)
        private set
    var selected by mutableStateOf<Set<Int>>(emptySet())
    var busy by mutableStateOf<String?>(null)
        private set
    var tool by mutableStateOf<PdfTool?>(null)
    var ready by mutableStateOf<ReadyFile?>(null)
    var text by mutableStateOf<String?>(null)
    var passwordRequest by mutableStateOf<PasswordRequest?>(null)
    var canUndo by mutableStateOf(false)
        private set
    var unsaved by mutableStateOf(false)
        private set
    private val history = ArrayDeque<PdfVersion>()

    private fun temp(extension: String = "pdf") = File(dir.apply { mkdirs() }, "${UUID.randomUUID()}.$extension")

    private fun work(label: String, problem: String, block: suspend () -> Unit) {
        if (busy != null) return
        busy = label
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { PDFBoxResourceLoader.init(app) }
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: LockedPdfException) {
                app.say(if (e.restricted) "The owner of that PDF doesn't allow changes" else "That PDF has a password. Unlock it first.")
            } catch (_: OutOfMemoryError) {
                app.say("This PDF is too big for the memory on this phone")
            } catch (_: Exception) {
                app.say(problem)
            } finally {
                busy = null
            }
        }
    }

    private fun displayName(uri: Uri): String = runCatching {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()?.removeSuffix(".pdf")?.removeSuffix(".PDF")?.ifBlank { null } ?: "Document"

    private suspend fun copy(uri: Uri): File = withContext(Dispatchers.IO) {
        temp().also { f -> (app.contentResolver.openInputStream(uri) ?: throw IOException()).use { i -> f.outputStream().use(i::copyTo) } }
    }

    fun open(uri: Uri, then: PdfTool = PdfTool.PAGES) {
        if (unsaved) return app.say("Save or close the PDF you're editing first")
        work("Opening", "That file couldn't be opened as a PDF") {
            reset()
            start(copy(uri), displayName(uri), "", then)
        }
    }

    fun openMerged(uris: List<Uri>) {
        if (unsaved) return app.say("Save or close the PDF you're editing first")
        work("Joining ${uris.size} PDFs", "Those PDFs couldn't be joined") {
            reset()
            val files = uris.map { copy(it) }
            val out = temp()
            withContext(Dispatchers.IO) {
                val first = temp()
                ops.open(files.first(), "", first)
                ops.append(first, out, files.drop(1))
            }
            begin(out, displayName(uris.first()) + " merged", PdfTool.PAGES)
            unsaved = true
        }
    }

    fun openPhotos(uris: List<Uri>) {
        if (unsaved) return app.say("Save or close the PDF you're editing first")
        work("Making a PDF", "Those pictures couldn't be added") {
            reset()
            val out = temp()
            val jpegs = jpegs(uris)
            withContext(Dispatchers.IO) { ops.appendPhotos(null, out, jpegs) }
            begin(out, "Pictures", PdfTool.PAGES)
            unsaved = true
        }
    }

    /** Opens one of the app's own scanned documents. */
    fun openScan(docId: Long, title: String) {
        if (unsaved) return app.say("Save or close the PDF you're editing first")
        work("Opening", "That document couldn't be opened") {
            reset()
            val f = temp()
            f.outputStream().buffered().use { app.documents.writePdf(docId, it) }
            begin(f, title, PdfTool.PAGES)
        }
    }

    fun submitPassword(password: String) {
        val r = passwordRequest ?: return
        passwordRequest = null
        work("Unlocking", "That file couldn't be opened as a PDF") { start(r.file, r.name, password, r.tool) }
    }

    private suspend fun start(source: File, title: String, password: String, then: PdfTool) {
        val out = temp()
        val info = try {
            withContext(Dispatchers.IO) { ops.open(source, password, out) }
        } catch (e: LockedPdfException) {
            passwordRequest = PasswordRequest(source, title, then, e.restricted, password.isNotEmpty())
            return
        }
        source.delete()
        begin(out, title, then)
        when {
            info.wasLocked -> { unsaved = true; app.say("Password removed from this copy. The original is unchanged.") }
            then == PdfTool.UNLOCK -> app.say("This PDF has no password")
            info.signed -> app.say("This PDF is digitally signed. Changing it makes the signature invalid.")
        }
    }

    private suspend fun begin(file: File, title: String, then: PdfTool) {
        current = PdfVersion(file, withContext(Dispatchers.IO) { PdfPreview(file) })
        name = title
        tool = then.takeIf { it != PdfTool.PAGES && it != PdfTool.UNLOCK }
    }

    private suspend fun reset() {
        (history + listOfNotNull(current)).forEach { it.preview.close() }
        history.clear()
        current = null
        selected = emptySet()
        tool = null
        ready = null
        text = null
        canUndo = false
        unsaved = false
        withContext(Dispatchers.IO) { dir.deleteRecursively(); dir.mkdirs() }
    }

    fun close() { viewModelScope.launch { reset() } }

    /** Runs one edit, keeping the previous version for undo. */
    private fun change(label: String, problem: String, edit: suspend (File, File) -> Unit, after: (Long, Long) -> Unit = { _, _ -> }) =
        work(label, problem) {
            val from = current ?: return@work
            val out = temp()
            withContext(Dispatchers.IO) { edit(from.file, out) }
            val next = PdfVersion(out, withContext(Dispatchers.IO) { PdfPreview(out) })
            history.addLast(from)
            if (history.size > 15) history.removeFirst().let { it.preview.close(); it.file.delete() }
            current = next
            selected = emptySet()
            canUndo = true
            unsaved = true
            after(from.file.length(), out.length())
        }

    fun undo() {
        if (busy != null) return
        val old = current ?: return
        current = history.removeLastOrNull() ?: return
        selected = emptySet()
        canUndo = history.isNotEmpty()
        unsaved = true
        viewModelScope.launch { old.preview.close(); old.file.delete() }
    }

    private val count get() = current?.preview?.count ?: 0

    fun removeSelected() {
        val gone = selected
        if (gone.size >= count) return app.say("A PDF needs at least one page")
        val keep = (0 until count).filter { it !in gone }
        change("Removing", "Those pages couldn't be removed", { a, b -> ops.arrange(a, b, keep) }) { _, _ -> app.say(if (gone.size == 1) "1 page removed" else "${gone.size} pages removed") }
    }

    fun rotateSelected() = selected.let { s -> change("Rotating", "Those pages couldn't be rotated", { a, b -> ops.rotate(a, b, s) }) }

    fun moveSelected(target: Int) {
        val order = PageMath.move(count, selected, target)
        change("Moving", "Those pages couldn't be moved", { a, b -> ops.arrange(a, b, order) })
    }

    fun extractSelected() = work("Copying pages", "Those pages couldn't be copied") {
        val from = current ?: return@work
        val pages = selected.sorted()
        val out = temp()
        withContext(Dispatchers.IO) { ops.arrange(from.file, out, pages) }
        val label = if (pages.size == 1) "page ${pages[0] + 1}" else "${pages.size} pages"
        offer(out, "$name $label", false)
    }

    fun addPdfs(uris: List<Uri>) = change("Adding", "Those PDFs couldn't be added", { a, b -> ops.append(a, b, uris.map { copy(it) }) })

    fun addPhotos(uris: List<Uri>) = change("Adding", "Those pictures couldn't be added", { a, b -> ops.appendPhotos(a, b, jpegs(uris)) })

    private suspend fun jpegs(uris: List<Uri>) = uris.map { uri ->
        val bitmap = loadBitmap(app, uri)
        temp("jpg").also { f -> withContext(Dispatchers.IO) { f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) } } }
    }

    fun compress(level: Compression) = work("Compressing", "This PDF couldn't be compressed") {
        val from = current ?: return@work
        val out = temp()
        withContext(Dispatchers.IO) { ops.compress(from.file, out, level) }
        val before = from.file.length()
        val after = out.length()
        // Saving again can make text-only files slightly bigger; never hand back something worse.
        if (after > before * 0.98) {
            out.delete()
            app.say("Already as small as it gets. There are no large pictures to shrink.")
            return@work
        }
        val next = PdfVersion(out, withContext(Dispatchers.IO) { PdfPreview(out) })
        history.addLast(from)
        current = next
        selected = emptySet()
        canUndo = true
        unsaved = true
        app.say("${size(before)} is now ${size(after)}, ${100 - after * 100 / before}% smaller")
    }

    fun watermark(words: String) = change("Adding watermark", "The watermark couldn't be added", { a, b -> ops.watermark(a, b, textPicture(words)) })

    fun pageNumbers(right: Boolean) = change("Numbering pages", "Page numbers couldn't be added", { a, b -> ops.pageNumbers(a, b, right) })

    fun sign(page: Int, picture: Bitmap, x: Float, y: Float, width: Float) =
        change("Adding signature", "The signature couldn't be added", { a, b -> ops.stamp(a, b, page, picture, x, y, width) })

    /** Android draws the letters, so any language works. */
    private fun textPicture(words: String): Bitmap {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 160f; color = Color.DKGRAY; typeface = Typeface.DEFAULT_BOLD }
        val width = paint.measureText(words)
        if (width > 2400) paint.textSize *= 2400 / width
        val m = paint.fontMetrics
        // Short words get side room so they don't fill the page.
        val w = maxOf(paint.measureText(words), (m.descent - m.ascent) * 3).toInt() + 20
        return Bitmap.createBitmap(w, (m.descent - m.ascent).toInt() + 10, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawText(words, (w - paint.measureText(words)) / 2, 5 - m.ascent, paint)
        }
    }

    fun lock(password: String) = work("Locking", "The password couldn't be added") {
        val from = current ?: return@work
        val out = temp()
        withContext(Dispatchers.IO) { ops.lock(from.file, out, password) }
        offer(out, "$name locked", true)
    }

    fun prepareSave() = work("Getting ready", "The PDF couldn't be prepared") {
        current?.let { offer(it.file, if (unsaved) "$name edited" else name, true) }
    }

    private suspend fun offer(file: File, title: String, whole: Boolean) {
        val out = app.sharedFile(safeFileName(title) + ".pdf")
        withContext(Dispatchers.IO) { file.copyTo(out, overwrite = true) }
        ready = ReadyFile(out, out.name, size(out.length()), whole)
    }

    fun saveReady(uri: Uri) {
        val r = ready ?: return
        work("Saving", "The PDF couldn't be saved") {
            withContext(Dispatchers.IO) {
                (app.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()).use { o -> r.file.inputStream().use { it.copyTo(o) } }
            }
            if (r.isWholeDocument) unsaved = false
            ready = null
            app.say("PDF saved")
        }
    }

    fun split(folder: Uri, every: Int) = work("Splitting", "The PDF couldn't be split") {
        val from = current ?: return@work
        val parts = (0 until count).chunked(every)
        parts.forEachIndexed { i, pages ->
            busy = "Writing file ${i + 1} of ${parts.size}"
            val out = temp()
            withContext(Dispatchers.IO) { ops.arrange(from.file, out, pages) }
            write(folder, "${safeFileName(name)} part ${i + 1}.pdf", "application/pdf") { o -> out.inputStream().use { it.copyTo(o) } }
            out.delete()
        }
        app.say("${parts.size} PDFs saved")
    }

    fun savePictures(folder: Uri) = work("Saving pictures", "The pictures couldn't be saved") {
        val from = current ?: return@work
        val pages = selected.sorted().ifEmpty { (0 until count).toList() }
        pages.forEachIndexed { i, page ->
            busy = "Saving picture ${i + 1} of ${pages.size}"
            val bitmap = from.preview.render(page, 2400) ?: throw IOException()
            write(folder, "${safeFileName(name)} ${page + 1}.jpg", "image/jpeg") { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        }
        app.say(if (pages.size == 1) "1 picture saved" else "${pages.size} pictures saved")
    }

    private suspend fun write(folder: Uri, fileName: String, mime: String, block: (java.io.OutputStream) -> Unit) = withContext(Dispatchers.IO) {
        val parent = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
        val uri = DocumentsContract.createDocument(app.contentResolver, parent, mime, fileName) ?: throw IOException()
        (app.contentResolver.openOutputStream(uri) ?: throw IOException()).use(block)
    }

    /** Uses the PDF's own text; scanned PDFs have none, so their pages are read as pictures. */
    fun readText() = work("Reading text", "The text couldn't be read") {
        val from = current ?: return@work
        var found = withContext(Dispatchers.IO) { ops.text(from.file) }
        if (found.isBlank()) {
            val hindi = app.settings.flow.first()[Toggle.HINDI]
            val parts = mutableListOf<String>()
            for (i in 0 until count) {
                busy = "Reading page ${i + 1} of $count"
                from.preview.render(i, 2200)?.let { parts += Recognizers.text(it, hindi).text }
            }
            found = parts.filter(String::isNotBlank).joinToString("\n\n")
        }
        if (found.isBlank()) app.say("No text found in this PDF") else text = found
    }

    private fun size(bytes: Long) = Formatter.formatShortFileSize(app, bytes)
}
