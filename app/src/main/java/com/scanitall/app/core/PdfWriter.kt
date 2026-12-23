package com.scanitall.app.core

import java.io.OutputStream
import java.util.Locale

/** A line of recognised text; coordinates are fractions (0..1) of the page, origin top-left. */
data class OcrLine(val text: String, val x: Float, val y: Float, val w: Float, val h: Float)

class PdfPage(val lines: List<OcrLine>, val jpeg: () -> ByteArray)

/**
 * Minimal PDF writer. JPEGs are embedded as-is (no quality loss, small files) and recognised text is placed
 * invisibly on top so the PDF can be searched and copied from. Only Latin text can go in that layer.
 */
class PdfWriter(private val out: OutputStream) {
    private var pos = 0L
    private val offsets = sortedMapOf<Int, Long>()

    private fun write(b: ByteArray) { out.write(b); pos += b.size }
    private fun write(s: String) = write(s.toByteArray(Charsets.ISO_8859_1))

    private fun obj(id: Int, body: () -> Unit) {
        offsets[id] = pos
        write("$id 0 obj\n"); body(); write("\nendobj\n")
    }

    private fun stream(id: Int, dict: String, data: ByteArray) = obj(id) {
        write("<< $dict /Length ${data.size} >>\nstream\n"); write(data); write("\nendstream")
    }

    fun writeDocument(pages: List<PdfPage>) {
        require(pages.isNotEmpty())
        write("%PDF-1.4\n%\u00E2\u00E3\u00CF\u00D3\n")
        val kids = pages.indices.joinToString(" ") { "${4 + it * 3} 0 R" }
        obj(1) { write("<< /Type /Catalog /Pages 2 0 R >>") }
        obj(2) { write("<< /Type /Pages /Count ${pages.size} /Kids [$kids] >>") }
        obj(3) { write("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>") }
        pages.forEachIndexed { i, page ->
            val id = 4 + i * 3
            val data = page.jpeg()
            val info = JpegInfo.read(data)
            val w = if (info.width <= info.height) 595f else 842f
            val h = w * info.height / info.width
            obj(id) {
                write(
                    "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${n(w)} ${n(h)}] /Contents ${id + 1} 0 R " +
                        "/Resources << /Font << /F1 3 0 R >> /XObject << /Im ${id + 2} 0 R >> >> >>",
                )
            }
            stream(id + 1, "", content(page.lines, w, h).toByteArray(Charsets.ISO_8859_1))
            val color = when (info.components) { 1 -> "/DeviceGray"; 4 -> "/DeviceCMYK"; else -> "/DeviceRGB" }
            stream(
                id + 2,
                "/Type /XObject /Subtype /Image /Width ${info.width} /Height ${info.height} " +
                    "/ColorSpace $color /BitsPerComponent 8 /Filter /DCTDecode",
                data,
            )
        }
        val xref = pos
        write("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
        offsets.values.forEach { write(String.format(Locale.US, "%010d 00000 n \n", it)) }
        write("trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        out.flush()
    }

    private fun content(lines: List<OcrLine>, w: Float, h: Float) = buildString {
        append("q ${n(w)} 0 0 ${n(h)} 0 0 cm /Im Do Q\n")
        lines.forEach { l ->
            val text = latin(l.text) ?: return@forEach
            val size = (l.h * h).coerceIn(1f, 200f)
            // Helvetica averages about half an em per character; stretch so the text spans the printed line.
            val stretch = (l.w * w / (0.5f * size * text.length) * 100).coerceIn(10f, 500f)
            append("BT /F1 ${n(size)} Tf 3 Tr ${n(stretch)} Tz ${n(l.x * w)} ${n(h - (l.y + l.h * 0.8f) * h)} Td (")
            text.forEach { if (it in "()\\") append('\\'); append(it) }
            append(") Tj ET\n")
        }
    }

    private fun latin(s: String): String? {
        val t = s.replace(Regex("[‘’]"), "'").replace(Regex("[“”]"), "\"").replace(Regex("[–—]"), "-").trim()
        fun ok(c: Char) = c.code in 32..126 || c.code in 160..255
        if (t.isEmpty() || t.count(::ok) * 2 < t.length) return null
        return t.map { if (ok(it)) it else '?' }.joinToString("")
    }

    private fun n(f: Float) = String.format(Locale.US, "%.2f", f)
}

class JpegInfo(val width: Int, val height: Int, val components: Int) {
    companion object {
        fun read(b: ByteArray): JpegInfo {
            fun u(i: Int) = b[i].toInt() and 0xFF
            fun u16(i: Int) = (u(i) shl 8) or u(i + 1)
            require(b.size > 4 && u16(0) == 0xFFD8) { "Not a JPEG" }
            var i = 2
            while (i + 9 < b.size) {
                val m = u(i + 1)
                if (u(i) != 0xFF || m == 0xFF) { i++; continue }
                val isFrame = m in 0xC0..0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC
                if (isFrame) return JpegInfo(width = u16(i + 7), height = u16(i + 5), components = u(i + 9))
                i += if (m == 0x01 || m in 0xD0..0xD7) 2 else 2 + u16(i + 2)
            }
            error("JPEG has no size")
        }
    }
}
