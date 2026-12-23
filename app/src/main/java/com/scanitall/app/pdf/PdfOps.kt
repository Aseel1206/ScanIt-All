package com.scanitall.app.pdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Collections
import java.util.IdentityHashMap

/** [restricted]: opens without a password, but its owner has not allowed changes. */
class LockedPdfException(val restricted: Boolean) : Exception()

class PdfInfo(val pages: Int, val wasLocked: Boolean, val signed: Boolean)

enum class Compression(val label: String, val detail: String, val maxSide: Int, val quality: Int) {
    LIGHT("Best quality", "Good for printing", 2400, 80),
    MEDIUM("Balanced", "Good for email and reading", 1600, 65),
    STRONG("Smallest file", "Pictures will look softer", 1000, 45),
}

/** All PDF editing. Every function reads one file and writes another; the input is never changed. */
class PdfOps(private val tempDir: File) {
    private fun load(file: File, password: String = ""): PDDocument =
        PDDocument.load(file, password, MemoryUsageSetting.setupMixed(24L * 1024 * 1024).setTempDir(tempDir))

    private fun <T> edit(input: File, out: File, block: (PDDocument) -> T): T = load(input).use { d ->
        val result = block(d)
        d.save(out)
        result
    }

    private fun loadAllowed(file: File, password: String): PDDocument {
        val d = try { load(file, password) } catch (_: InvalidPasswordException) { throw LockedPdfException(false) }
        if (d.isEncrypted && password.isEmpty()) {
            val may = d.currentAccessPermission
            if (!may.isOwnerPermission && !(may.canAssembleDocument() && may.canModify() && may.canExtractContent())) {
                d.close()
                throw LockedPdfException(true)
            }
        }
        return d
    }

    /** Makes an unprotected working copy, which the preview and all other functions need. */
    fun open(input: File, password: String, out: File): PdfInfo = loadAllowed(input, password).use { d ->
        require(d.numberOfPages > 0)
        val info = PdfInfo(d.numberOfPages, d.isEncrypted, runCatching { d.signatureDictionaries.isNotEmpty() }.getOrDefault(false))
        if (d.isEncrypted) {
            d.isAllSecurityToBeRemoved = true
            d.save(out)
        } else {
            input.copyTo(out, overwrite = true)
        }
        info
    }

    /** Keeps only the pages in [order] (0-based), in that order. */
    fun arrange(input: File, out: File, order: List<Int>) = edit(input, out) { d ->
        require(order.isNotEmpty())
        val pages = d.pages.toList()
        pages.forEach { p ->
            // These may be inherited from the old page tree, which is about to be replaced.
            p.resources?.let { p.cosObject.setItem(COSName.RESOURCES, it) }
            val media = p.mediaBox
            val crop = p.cropBox
            val rotation = p.rotation
            p.mediaBox = media
            p.cropBox = crop
            p.rotation = rotation
        }
        val keep = order.toSet()
        val removed = pages.filterIndexed { i, _ -> i !in keep }
        if (removed.isNotEmpty()) erase(d, removed)

        val root = COSDictionary()
        val kids = COSArray()
        order.forEach { i ->
            val page = pages[i].cosObject
            page.setItem(COSName.PARENT, root)
            kids.add(page)
        }
        root.setItem(COSName.TYPE, COSName.PAGES)
        root.setItem(COSName.KIDS, kids)
        root.setInt(COSName.COUNT, order.size)
        d.documentCatalog.cosObject.setItem(COSName.PAGES, root)
    }

    /**
     * Makes sure removed pages are really gone. Bookmarks, form data and accessibility tags can keep a page's content in
     * the file after it has left the page list, so those links are dropped and the page itself is emptied.
     */
    private fun erase(d: PDDocument, removed: List<PDPage>) {
        val catalog = d.documentCatalog.cosObject
        listOf("StructTreeRoot", "MarkInfo", "PageLabels", "Outlines", "OpenAction", "Dests", "Threads", "AA").forEach {
            catalog.removeItem(COSName.getPDFName(it))
        }
        (catalog.getDictionaryObject(COSName.NAMES) as? COSDictionary)?.removeItem(COSName.DESTS)

        val gone: MutableSet<COSBase> = Collections.newSetFromMap(IdentityHashMap())
        removed.forEach { p ->
            (p.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray)?.let { a ->
                for (i in 0 until a.size()) (a.getObject(i) as? COSDictionary)?.let(gone::add)
            }
        }
        (catalog.getDictionaryObject(COSName.ACRO_FORM) as? COSDictionary)?.let { form ->
            form.removeItem(COSName.getPDFName("XFA"))
            form.removeItem(COSName.getPDFName("CO"))
            (form.getDictionaryObject(COSName.FIELDS) as? COSArray)?.let { prune(it, gone) }
        }
        gone.forEach { (it as COSDictionary).clear() }
        removed.forEach { it.cosObject.clear() }
    }

    private fun prune(fields: COSArray, gone: Set<COSBase>) {
        for (i in fields.size() - 1 downTo 0) {
            val field = fields.getObject(i) as? COSDictionary ?: continue
            val kids = field.getDictionaryObject(COSName.KIDS) as? COSArray
            if (field in gone) {
                fields.remove(i)
            } else if (kids != null && kids.size() > 0) {
                prune(kids, gone)
                if (kids.size() == 0) fields.remove(i)
            }
        }
    }

    fun rotate(input: File, out: File, pages: Set<Int>) = edit(input, out) { d ->
        pages.forEach { d.getPage(it).run { rotation = (rotation + 90) % 360 } }
    }

    fun append(input: File, out: File, others: List<File>) {
        val open = mutableListOf<PDDocument>()
        try {
            edit(input, out) { d ->
                val merger = PDFMergerUtility()
                // Sources must stay open until the result has been saved.
                others.forEach { f ->
                    val other = loadAllowed(f, "")
                    open += other
                    other.isAllSecurityToBeRemoved = true
                    merger.appendDocument(d, other)
                }
            }
        } finally { open.forEach { runCatching { it.close() } } }
    }

    /** Adds one page per JPEG, after the pages of [input] if there is one. */
    fun appendPhotos(input: File?, out: File, jpegs: List<File>) {
        (if (input == null) PDDocument(MemoryUsageSetting.setupMixed(24L * 1024 * 1024).setTempDir(tempDir)) else load(input)).use { d ->
            jpegs.forEach { f ->
                val image = JPEGFactory.createFromByteArray(d, f.readBytes())
                val w = if (image.width <= image.height) 595f else 842f
                val page = PDPage(PDRectangle(w, w * image.height / image.width))
                d.addPage(page)
                PDPageContentStream(d, page).use { it.drawImage(image, 0f, 0f, page.mediaBox.width, page.mediaBox.height) }
            }
            d.save(out)
        }
    }

    /** Shrinks pictures inside the PDF. Text and drawings stay sharp because they are not touched. */
    fun compress(input: File, out: File, level: Compression) = edit(input, out) { d ->
        val images = IdentityHashMap<COSStream, PDImageXObject?>()
        val seen: MutableSet<COSBase> = Collections.newSetFromMap(IdentityHashMap())
        d.pages.forEach { p ->
            p.cosObject.removeItem(COSName.getPDFName("Thumb"))
            shrink(d, p.resources, level, images, seen)
        }
    }

    private fun shrink(
        d: PDDocument, resources: PDResources?, level: Compression,
        images: IdentityHashMap<COSStream, PDImageXObject?>, seen: MutableSet<COSBase>,
    ) {
        if (resources == null || !seen.add(resources.cosObject)) return
        val dict = resources.cosObject.getDictionaryObject(COSName.XOBJECT) as? COSDictionary ?: return
        dict.keySet().toList().forEach { name ->
            val raw = dict.getDictionaryObject(name) as? COSStream ?: return@forEach
            if (!images.containsKey(raw)) {
                val x = runCatching { resources.getXObject(name) }.getOrNull()
                if (x is PDFormXObject) shrink(d, x.resources, level, images, seen)
                // A picture that can't be handled is simply left as it was.
                images[raw] = (x as? PDImageXObject)?.let { runCatching { smaller(d, it, raw, level) }.getOrNull() }
            }
            images[raw]?.let { dict.setItem(name, it) }
        }
    }

    private fun smaller(d: PDDocument, image: PDImageXObject, raw: COSStream, level: Compression): PDImageXObject? {
        val size = raw.length
        // 1-bit scans and stencils are already compact, and JPEG would make them worse.
        if (size < 20_000 || image.isStencil || image.bitsPerComponent != 8 || image.decode != null) return null
        if (image.colorKeyMask != null) return null
        val longest = maxOf(image.width, image.height)
        val filters = raw.filters
        val isJpeg = filters == COSName.DCT_DECODE || (filters is COSArray && filters.size() == 1 && filters.getObject(0) == COSName.DCT_DECODE)
        if (!safeColours(raw, isJpeg)) return null
        val bitmap = if (isJpeg) {
            var sample = 1
            while (longest / (sample * 2) >= level.maxSide) sample *= 2
            val bytes = raw.createRawInputStream().use { it.readBytes() }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } else {
            if (image.width.toLong() * image.height > 16_000_000) return null
            image.opaqueImage
        } ?: return null
        val scale = level.maxSide.toFloat() / maxOf(bitmap.width, bitmap.height)
        val fitted = if (scale >= 1f) bitmap
        else Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true)
        val jpeg = ByteArrayOutputStream().also { fitted.compress(Bitmap.CompressFormat.JPEG, level.quality, it) }.toByteArray()
        if (jpeg.size > size * 0.9) return null
        return JPEGFactory.createFromByteArray(d, jpeg).also { new ->
            // Transparency and layer settings belong to the old picture entry, so carry them over.
            listOf(COSName.SMASK, COSName.MASK, COSName.OC).forEach { k -> raw.getItem(k)?.let { new.cosObject.setItem(k, it) } }
        }
    }

    /**
     * PDFBox for Android quietly reads colour types it doesn't know as RGB, which would ruin the picture, so the type is
     * checked in the file itself. Android decodes JPEGs on its own and only needs them to be grey or RGB (not CMYK).
     */
    private fun safeColours(raw: COSStream, isJpeg: Boolean): Boolean {
        val space = raw.getDictionaryObject(COSName.COLORSPACE)
        val kind = (space as? COSArray)?.takeIf { it.size() > 0 }?.getObject(0) ?: space
        val parts = ((space as? COSArray)?.takeIf { it.size() > 1 }?.getObject(1) as? COSDictionary)?.getInt(COSName.N)
        return when (kind) {
            COSName.DEVICERGB, COSName.DEVICEGRAY -> true
            COSName.ICCBASED -> parts == 3 || (isJpeg && parts == 1)
            COSName.CALRGB, COSName.CALGRAY -> isJpeg
            else -> false
        }
    }

    /** Puts [text], already drawn as a see-through picture, diagonally across every page. */
    fun watermark(input: File, out: File, text: Bitmap) = edit(input, out) { d ->
        val image = LosslessFactory.createFromImage(d, text)
        d.pages.forEach { page ->
            onPage(d, page) { c, w, h ->
                val diagonal = Math.hypot(w.toDouble(), h.toDouble()).toFloat()
                val iw = diagonal * .7f
                val ih = iw * text.height / text.width
                c.setGraphicsStateParameters(PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = .22f })
                c.transform(Matrix.getRotateInstance(Math.atan2(h.toDouble(), w.toDouble()), w / 2, h / 2))
                c.drawImage(image, -iw / 2, -ih / 2, iw, ih)
            }
        }
    }

    fun pageNumbers(input: File, out: File, right: Boolean) = edit(input, out) { d ->
        val total = d.numberOfPages
        d.pages.forEachIndexed { i, page ->
            onPage(d, page) { c, w, h ->
                val label = "${i + 1} / $total"
                val size = (minOf(w, h) * .018f).coerceIn(8f, 40f)
                val width = PDType1Font.HELVETICA.getStringWidth(label) / 1000 * size
                c.beginText()
                c.setNonStrokingColor(60, 60, 60)
                c.setFont(PDType1Font.HELVETICA, size)
                c.newLineAtOffset(if (right) w - width - size * 2.5f else (w - width) / 2, size * 1.8f)
                c.showText(label)
                c.endText()
            }
        }
    }

    /** Places [picture] on a page. [x], [y] and [width] are fractions of the page as seen on screen, from the top left. */
    fun stamp(input: File, out: File, page: Int, picture: Bitmap, x: Float, y: Float, width: Float) = edit(input, out) { d ->
        val image = LosslessFactory.createFromImage(d, picture)
        onPage(d, d.getPage(page)) { c, w, h ->
            val iw = width * w
            val ih = iw * picture.height / picture.width
            c.drawImage(image, x * w, h - y * h - ih, iw, ih)
        }
    }

    /** Draws over a page in the upright orientation the reader sees, whatever its stored rotation or crop. */
    private fun onPage(d: PDDocument, page: PDPage, draw: (PDPageContentStream, Float, Float) -> Unit) {
        val box = page.cropBox
        val w = box.width
        val h = box.height
        val x = box.lowerLeftX
        val y = box.lowerLeftY
        val rotation = ((page.rotation % 360) + 360) % 360
        PDPageContentStream(d, page, PDPageContentStream.AppendMode.APPEND, true, true).use { c ->
            c.transform(
                when (rotation) {
                    90 -> Matrix(0f, 1f, -1f, 0f, x + w, y)
                    180 -> Matrix(-1f, 0f, 0f, -1f, x + w, y + h)
                    270 -> Matrix(0f, -1f, 1f, 0f, x, y + h)
                    else -> Matrix(1f, 0f, 0f, 1f, x, y)
                },
            )
            if (rotation % 180 == 0) draw(c, w, h) else draw(c, h, w)
        }
    }

    fun lock(input: File, out: File, password: String) = edit(input, out) { d ->
        require(password.isNotEmpty())
        d.protect(StandardProtectionPolicy(password, password, AccessPermission()).apply { encryptionKeyLength = 256 })
    }

    fun text(input: File): String = load(input).use { PDFTextStripper().getText(it).trim() }
}

/** Page-list arithmetic, kept free of Android code so it can be unit tested. Pages are 0-based, typed text is 1-based. */
object PageMath {
    /** Reads "2-5, 8" as pages. Null if it doesn't make sense for a document with [count] pages. */
    fun parse(text: String, count: Int): Set<Int>? {
        val result = sortedSetOf<Int>()
        text.split(',').map(String::trim).filter(String::isNotEmpty).forEach { part ->
            val ends = part.split('-').map { it.trim().toIntOrNull() ?: return null }
            if (ends.size > 2 || ends.first() > ends.last() || ends.first() < 1 || ends.last() > count) return null
            for (p in ends.first()..ends.last()) result += p - 1
        }
        return result.takeIf { it.isNotEmpty() }
    }

    /** New page order after moving [selected] together so the first of them becomes page [target] (1-based). */
    fun move(count: Int, selected: Set<Int>, target: Int): List<Int> {
        val (moving, rest) = (0 until count).partition { it in selected }
        val at = (target - 1).coerceIn(0, rest.size)
        return rest.take(at) + moving + rest.drop(at)
    }
}
