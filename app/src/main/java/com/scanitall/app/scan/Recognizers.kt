package com.scanitall.app.scan

import android.graphics.Bitmap
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.ZoomSuggestionOptions
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.scanitall.app.core.OcrLine
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class FoundCode(val content: String, val format: String)

class OcrResult(val text: String, val lines: List<OcrLine>)

suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { c ->
    addOnSuccessListener { c.resume(it) }
    addOnFailureListener { c.resumeWithException(it) }
    addOnCanceledListener { c.cancel() }
}

object Recognizers {
    private fun formatName(format: Int) = when (format) {
        Barcode.FORMAT_QR_CODE -> "QR code"
        Barcode.FORMAT_AZTEC -> "Aztec"
        Barcode.FORMAT_DATA_MATRIX -> "Data Matrix"
        Barcode.FORMAT_PDF417 -> "PDF417"
        Barcode.FORMAT_EAN_13 -> "EAN-13"
        Barcode.FORMAT_EAN_8 -> "EAN-8"
        Barcode.FORMAT_UPC_A -> "UPC-A"
        Barcode.FORMAT_UPC_E -> "UPC-E"
        Barcode.FORMAT_CODE_128 -> "Code 128"
        Barcode.FORMAT_CODE_39 -> "Code 39"
        Barcode.FORMAT_CODE_93 -> "Code 93"
        Barcode.FORMAT_CODABAR -> "Codabar"
        Barcode.FORMAT_ITF -> "ITF"
        else -> "Code"
    }

    fun toFound(b: Barcode): FoundCode? =
        b.rawValue?.takeIf { it.isNotEmpty() }?.let { FoundCode(it, formatName(b.format)) }

    /** [onZoom] is asked to zoom in when a code is visible but too small to read. */
    fun barcodeScanner(onZoom: ((Float) -> Boolean)?): BarcodeScanner {
        val options = BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
        if (onZoom != null) {
            options.setZoomSuggestionOptions(
                ZoomSuggestionOptions.Builder { ratio -> onZoom(ratio) }.setMaxSupportedZoomRatio(5f).build(),
            )
        }
        return BarcodeScanning.getClient(options.build())
    }

    suspend fun codes(bitmap: Bitmap): List<FoundCode> {
        val scanner = barcodeScanner(null)
        return try {
            scanner.process(InputImage.fromBitmap(bitmap, 0)).await().mapNotNull(::toFound).distinct()
        } finally {
            scanner.close()
        }
    }

    suspend fun text(bitmap: Bitmap, hindi: Boolean): OcrResult {
        val client = TextRecognition.getClient(
            if (hindi) DevanagariTextRecognizerOptions.Builder().build() else TextRecognizerOptions.DEFAULT_OPTIONS,
        )
        try {
            val t = client.process(InputImage.fromBitmap(bitmap, 0)).await()
            val w = bitmap.width.toFloat()
            val h = bitmap.height.toFloat()
            val lines = t.textBlocks.flatMap { it.lines }.mapNotNull { l ->
                l.boundingBox?.let { OcrLine(l.text, it.left / w, it.top / h, it.width() / w, it.height() / h) }
            }
            return OcrResult(t.textBlocks.joinToString("\n\n") { it.text }, lines)
        } finally {
            client.close()
        }
    }
}
