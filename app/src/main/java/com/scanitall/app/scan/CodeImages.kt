package com.scanitall.app.scan

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

object CodeImages {
    val formats = linkedMapOf(
        "QR code" to BarcodeFormat.QR_CODE, "Code 128" to BarcodeFormat.CODE_128, "EAN-13" to BarcodeFormat.EAN_13,
        "EAN-8" to BarcodeFormat.EAN_8, "UPC-A" to BarcodeFormat.UPC_A, "Code 39" to BarcodeFormat.CODE_39,
        "ITF" to BarcodeFormat.ITF, "Data Matrix" to BarcodeFormat.DATA_MATRIX, "Aztec" to BarcodeFormat.AZTEC,
        "PDF417" to BarcodeFormat.PDF_417,
    )
    private val square = setOf(BarcodeFormat.QR_CODE, BarcodeFormat.DATA_MATRIX, BarcodeFormat.AZTEC)

    /** Throws when [content] cannot be stored in [format]. */
    fun render(content: String, format: String, color: Int = Color.BLACK, size: Int = 1024): Bitmap {
        val f = formats[format] ?: BarcodeFormat.QR_CODE
        val hints = buildMap<EncodeHintType, Any> {
            put(EncodeHintType.MARGIN, if (f in square) 2 else 10)
            if (f in square || f == BarcodeFormat.PDF_417) put(EncodeHintType.CHARACTER_SET, "UTF-8")
            if (f == BarcodeFormat.QR_CODE) put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M)
        }
        val m = MultiFormatWriter().encode(content, f, size, if (f in square) size else size / 2, hints)
        // Some formats ignore the requested size, so scale small results up with sharp edges.
        val scale = (size / m.width).coerceAtLeast(1)
        val w = m.width * scale
        val h = m.height * scale
        val px = IntArray(w * h) { if (m[(it % w) / scale, (it / w) / scale]) color else Color.WHITE }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }
}
