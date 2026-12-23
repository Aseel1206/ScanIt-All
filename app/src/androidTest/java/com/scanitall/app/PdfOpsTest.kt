package com.scanitall.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.scanitall.app.pdf.Compression
import com.scanitall.app.pdf.LockedPdfException
import com.scanitall.app.pdf.PdfOps
import com.scanitall.app.pdf.PdfPreview
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Random

@RunWith(AndroidJUnit4::class)
class PdfOpsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "pdftest").apply { deleteRecursively(); mkdirs() }
    private val ops = PdfOps(dir)
    private val a = File(dir, "a.pdf")
    private val b = File(dir, "b.pdf")

    @Before fun setUp() = PDFBoxResourceLoader.init(context)

    /** Uncompressed page text, so the raw bytes can be searched. Resources and size are inherited from the page tree. */
    private fun make(file: File, vararg words: String, extra: (PDDocument) -> Unit = {}) = PDDocument().use { d ->
        words.forEach { w ->
            val p = PDPage(PDRectangle.A4)
            d.addPage(p)
            PDPageContentStream(d, p, PDPageContentStream.AppendMode.OVERWRITE, false).use {
                it.beginText(); it.setFont(PDType1Font.HELVETICA, 40f); it.newLineAtOffset(80f, 600f); it.showText(w); it.endText()
            }
        }
        val root = d.pages.cosObject
        d.pages.forEach { p ->
            root.setItem(COSName.RESOURCES, p.cosObject.getItem(COSName.RESOURCES))
            root.setItem(COSName.MEDIA_BOX, p.cosObject.getItem(COSName.MEDIA_BOX))
        }
        // One shared font under the same name, so every page can inherit the last page's resources.
        d.pages.forEach { it.cosObject.removeItem(COSName.RESOURCES); it.cosObject.removeItem(COSName.MEDIA_BOX) }
        extra(d)
        d.save(file)
    }

    private fun words(f: File) = ops.text(f).split(Regex("\\s+")).filter(String::isNotEmpty)
    private fun raw(f: File) = String(f.readBytes(), Charsets.ISO_8859_1)

    /** Share of dark pixels in a region given as fractions of the rendered page. */
    private fun dark(f: File, page: Int, l: Float, t: Float, r: Float, bottom: Float, below: Int = 200): Float = runBlocking {
        val preview = PdfPreview(f)
        val m = preview.render(page, 800)!!
        preview.close()
        var n = 0
        var total = 0
        for (y in (t * m.height).toInt() until (bottom * m.height).toInt()) for (x in (l * m.width).toInt() until (r * m.width).toInt()) {
            total++
            if (Color.red(m.getPixel(x, y)) < below) n++
        }
        n.toFloat() / total
    }

    @Test fun reorderKeepsInheritedSettings() {
        make(a, "Alpha", "Bravo", "Charlie")
        ops.arrange(a, b, listOf(2, 0, 1))
        assertEquals(listOf("Charlie", "Alpha", "Bravo"), words(b))
        assertTrue("page still draws", dark(b, 0, .1f, .2f, .6f, .35f) > .01f)
    }

    @Test fun removedPageLeavesNoTrace() {
        make(a, "Keepme", "Secretword", "Alsokeep") { d ->
            val gone = d.getPage(1)
            d.documentCatalog.documentOutline = PDDocumentOutline().apply {
                addLast(PDOutlineItem().apply { title = "Secretbookmark"; destination = PDPageFitDestination().apply { page = gone } })
            }
            val form = PDAcroForm(d)
            d.documentCatalog.acroForm = form
            listOf(0 to "Keptfield", 1 to "Secretfield").forEach { (page, name) ->
                val field = PDTextField(form).apply { partialName = name }
                form.fields.add(field)
                (form.cosObject.getDictionaryObject(COSName.FIELDS) as? COSArray ?: COSArray().also { form.cosObject.setItem(COSName.FIELDS, it) })
                    .let { arr -> if ((0 until arr.size()).none { arr.getObject(it) === field.cosObject }) arr.add(field.cosObject) }
                val widget = field.widgets[0]
                widget.rectangle = PDRectangle(50f, 50f, 100f, 20f)
                widget.page = d.getPage(page)
                d.getPage(page).annotations = listOf(widget)
                field.cosObject.setString(COSName.V, "${name}value")
            }
            val link = COSDictionary().apply {
                setItem(COSName.TYPE, COSName.ANNOT); setItem(COSName.SUBTYPE, COSName.getPDFName("Link"))
                setItem(COSName.DEST, COSArray().apply { add(gone.cosObject); add(COSName.getPDFName("Fit")) })
            }
            d.getPage(2).cosObject.setItem(COSName.ANNOTS, COSArray().apply { add(link) })
        }
        listOf("Secretword", "Secretbookmark", "Secretfield", "Keptfield").forEach { assertTrue(it, it in raw(a)) }
        ops.arrange(a, b, listOf(0, 2))
        assertEquals(listOf("Keepme", "Alsokeep"), words(b))
        assertFalse("removed content is still in the file", "Secret" in raw(b))
        assertTrue("other form fields survive", "Keptfieldvalue" in raw(b))
    }

    @Test fun rotateAndMerge() {
        make(a, "One", "Two")
        val c = File(dir, "c.pdf")
        make(c, "Three")
        ops.rotate(a, b, setOf(1))
        val out = File(dir, "out.pdf")
        ops.append(b, out, listOf(c, c))
        // Text on a sideways page is read one letter per line.
        assertEquals("OneTwoThreeThree", words(out).joinToString(""))
        PDDocument.load(out).use { assertEquals(listOf(0, 90, 0, 0), it.pages.map { p -> p.rotation }) }
    }

    @Test fun passwordRoundTrip() {
        make(a, "Private")
        ops.lock(a, b, "correct horse")
        assertFalse("Private" in raw(b))
        PDDocument.load(b, "correct horse").use { assertEquals(256, it.encryption.length) }
        listOf("", "wrong").forEach { p ->
            try { ops.open(b, p, File(dir, "x.pdf")); fail("opened with '$p'") } catch (e: LockedPdfException) { assertFalse(e.restricted) }
        }
        val c = File(dir, "c.pdf")
        assertTrue(ops.open(b, "correct horse", c).wasLocked)
        PDDocument.load(c).use { assertFalse(it.isEncrypted) }
        assertEquals(listOf("Private"), words(c))
    }

    @Test fun ownerRestrictionsAreRespected() {
        make(a, "Restricted")
        PDDocument.load(a).use { d ->
            d.protect(StandardProtectionPolicy("owner", "", AccessPermission().apply { setCanModify(false); setCanAssembleDocument(false) }))
            d.save(b)
        }
        try { ops.open(b, "", File(dir, "x.pdf")); fail("restrictions ignored") } catch (e: LockedPdfException) { assertTrue(e.restricted) }
        assertEquals(1, ops.open(b, "owner", File(dir, "y.pdf")).pages)
    }

    private fun photo(alpha: Boolean) = Bitmap.createBitmap(1800, 2400, Bitmap.Config.ARGB_8888).also { m ->
        val r = Random(1)
        val px = IntArray(1800 * 2400) { i ->
            val v = ((i % 1800) / 8 + r.nextInt(30)).coerceIn(0, 255)
            Color.argb(if (alpha && i % 1800 < 900) 0 else 255, v, 90, 160)
        }
        m.setPixels(px, 0, 1800, 0, 0, 1800, 2400)
    }

    @Test fun compressShrinksPicturesAndKeepsTheRest() {
        make(a, "Caption") { d ->
            val jpeg = JPEGFactory.createFromImage(d, photo(false), .95f)
            val clear = LosslessFactory.createFromImage(d, photo(true))
            repeat(2) {
                val p = PDPage(PDRectangle.A4)
                d.addPage(p)
                PDPageContentStream(d, p).use { c -> c.drawImage(jpeg, 0f, 420f, 595f, 420f); c.drawImage(clear, 0f, 0f, 595f, 420f) }
            }
        }
        val sizes = Compression.entries.map { level ->
            ops.compress(a, b, level)
            assertEquals(listOf("Caption"), words(b))
            // The see-through half must stay see-through, the solid half must stay visible.
            assertTrue(dark(b, 1, .05f, .55f, .45f, .95f) < .01f)
            assertTrue(dark(b, 1, .55f, .55f, .7f, .95f) > .5f)
            b.length()
        }
        assertTrue("$sizes from ${a.length()}", sizes[0] < a.length() / 2 && sizes[1] < sizes[0] && sizes[2] < sizes[1])
    }

    @Test fun signatureLandsWherePlacedOnRotatedPages() {
        make(a, "x", "x", "x", "x")
        PDDocument.load(a).use { d ->
            d.pages.forEachIndexed { i, p -> p.rotation = i * 90; p.cropBox = PDRectangle(40f, 60f, 500f, 700f) }
            d.save(b)
        }
        val black = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        for (page in 0..3) {
            val out = File(dir, "s$page.pdf")
            ops.stamp(b, out, page, black, .6f, .7f, .3f)
            assertTrue("page $page", dark(out, page, .62f, .71f, .88f, .77f) > .98f)
            assertTrue("page $page", dark(out, page, .62f, .5f, .88f, .68f) < .05f)
        }
    }

    @Test fun numbersWatermarkPhotosAndPreview() {
        make(a, "Body", "Body")
        ops.pageNumbers(a, b, false)
        assertEquals("Body 1 / 2 Body 2 / 2", ops.text(b).replace(Regex("\\s+"), " "))
        val mark = Bitmap.createBitmap(600, 150, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        val c = File(dir, "c.pdf")
        ops.watermark(b, c, mark)
        val at = dark(c, 0, .45f, .47f, .55f, .53f, below = 215)
        assertTrue("watermark is visible: $at", at > .9f)
        assertTrue("watermark is see-through", dark(c, 0, .45f, .47f, .55f, .53f, below = 180) < .01f)
        assertTrue("corners stay clean", dark(c, 0, .02f, .02f, .2f, .1f, below = 250) < .01f)
        val jpg = File(dir, "p.jpg")
        jpg.outputStream().use { photo(false).compress(Bitmap.CompressFormat.JPEG, 80, it) }
        ops.appendPhotos(null, b, listOf(jpg))
        ops.appendPhotos(c, a, listOf(jpg, jpg))
        assertEquals(1, runBlocking { PdfPreview(b).run { count.also { close() } } })
        assertEquals(4, runBlocking { PdfPreview(a).run { count.also { close() } } })
    }
}
