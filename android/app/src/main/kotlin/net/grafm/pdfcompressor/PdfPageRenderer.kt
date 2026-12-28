package net.grafm.pdfcompressor

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Rendert PDF-Seiten mit dem in Android eingebauten [PdfRenderer] und kodiert
 * sie als JPEG. Die Datei wird direkt von der Festplatte gelesen, es liegt
 * immer nur eine Seite als Bild im Speicher.
 *
 * Nicht thread-sicher: alle Aufrufe müssen nacheinander auf demselben
 * Hintergrund-Thread laufen.
 */
class PdfPageRenderer(path: String) : AutoCloseable {
    private val descriptor =
        ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)

    // Wirft SecurityException bei passwortgeschützten und IOException bei
    // beschädigten PDFs; der Deskriptor wird dann wieder geschlossen.
    private val renderer: PdfRenderer = try {
        PdfRenderer(descriptor)
    } catch (e: Exception) {
        descriptor.close()
        throw e
    }

    val pageCount: Int get() = renderer.pageCount

    /** Ergebnis einer gerenderten Seite. Seitengröße in Punkt (1/72 Zoll). */
    class RenderedPage(
        val jpeg: ByteArray,
        val pixelWidth: Int,
        val pixelHeight: Int,
        val pageWidth: Int,
        val pageHeight: Int,
    )

    /**
     * Rendert Seite [index] (ab 0) mit [dpi], die längere Bildseite höchstens
     * [maxPixels] Pixel, als JPEG mit [quality] (0–100) auf weißem Hintergrund.
     */
    fun render(index: Int, dpi: Double, maxPixels: Int, quality: Int): RenderedPage {
        renderer.openPage(index).use { page ->
            // PdfRenderer liefert die Seitengröße in Punkt
            var scale = dpi / 72.0
            val longest = max(page.width, page.height) * scale
            if (longest > maxPixels) scale *= maxPixels / longest
            val width = max(1, (page.width * scale).roundToInt())
            val height = max(1, (page.height * scale).roundToInt())

            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                // Ohne Hintergrund wären leere Flächen transparent (im JPEG schwarz)
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                return RenderedPage(out.toByteArray(), width, height, page.width, page.height)
            } finally {
                bitmap.recycle()
            }
        }
    }

    override fun close() {
        renderer.close()
        descriptor.close()
    }
}
