package net.grafm.pdfcompressor

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.concurrent.thread

class MainActivity : FlutterActivity() {
    private var pendingResult: MethodChannel.Result? = null
    private var pendingPath: String? = null

    // PDF-Rendering läuft nacheinander auf einem eigenen Hintergrund-Thread,
    // PdfRenderer ist nicht thread-sicher. Es ist höchstens ein Dokument offen.
    private val pdfExecutor = Executors.newSingleThreadExecutor()
    private var pdf: PdfPageRenderer? = null

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, CHANNEL)
            .setMethodCallHandler { call, result ->
                when (call.method) {
                    "openUrl" -> {
                        openUrl(call.argument<String>("url"), result)
                        return@setMethodCallHandler
                    }
                    "openPdf", "renderPage", "closePdf" -> {
                        handlePdfCall(call.method, call.arguments as? Map<*, *>, result)
                        return@setMethodCallHandler
                    }
                }
                if (call.method != "saveFile") {
                    result.notImplemented()
                    return@setMethodCallHandler
                }
                if (pendingResult != null) {
                    result.error("busy", "Another save dialog is already open", null)
                    return@setMethodCallHandler
                }
                pendingResult = result
                pendingPath = call.argument<String>("path")
                // "Speichern unter"-Dialog des Systems (Storage Access Framework)
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/pdf"
                    putExtra(Intent.EXTRA_TITLE, call.argument<String>("name"))
                }
                @Suppress("DEPRECATION")
                startActivityForResult(intent, REQUEST_SAVE)
            }
    }

    @Deprecated("Deprecated in Android, still required by FlutterActivity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_SAVE) return

        val result = pendingResult ?: return
        val path = pendingPath
        pendingResult = null
        pendingPath = null

        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri == null || path == null) {
            result.success(false)
            return
        }
        // Datei per Datenstrom kopieren, damit auch sehr große PDFs nicht
        // komplett im Speicher landen. Läuft im Hintergrund.
        thread {
            try {
                val out = contentResolver.openOutputStream(uri, "wt")
                    ?: throw IllegalStateException("Cannot open $uri")
                out.use { o -> File(path).inputStream().use { it.copyTo(o, 64 * 1024) } }
                runOnUiThread { result.success(true) }
            } catch (e: Exception) {
                runOnUiThread { result.error("io", e.message, null) }
            }
        }
    }

    // Link im Browser öffnen. Die App selbst braucht dafür keine
    // Internet-Berechtigung, der Browser lädt die Seite.
    private fun openUrl(url: String?, result: MethodChannel.Result) {
        val uri = url?.let(Uri::parse)
        if (uri == null || uri.scheme != "https") {
            result.success(false)
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
            result.success(true)
        } catch (e: ActivityNotFoundException) {
            result.success(false)
        }
    }

    private fun handlePdfCall(method: String, args: Map<*, *>?, result: MethodChannel.Result) {
        pdfExecutor.execute {
            try {
                val value: Any? = when (method) {
                    "openPdf" -> {
                        pdf?.close()
                        pdf = null
                        val renderer = PdfPageRenderer(args?.get("path") as String)
                        pdf = renderer
                        renderer.pageCount
                    }
                    "renderPage" -> {
                        val renderer = pdf ?: throw IllegalStateException("No PDF open")
                        val page = renderer.render(
                            index = (args?.get("index") as Number).toInt(),
                            dpi = (args["dpi"] as Number).toDouble(),
                            maxPixels = (args["maxPixels"] as Number).toInt(),
                            quality = (args["quality"] as Number).toInt(),
                        )
                        mapOf(
                            "jpeg" to page.jpeg,
                            "pixelWidth" to page.pixelWidth,
                            "pixelHeight" to page.pixelHeight,
                            "pageWidth" to page.pageWidth,
                            "pageHeight" to page.pageHeight,
                        )
                    }
                    else -> {
                        pdf?.close()
                        pdf = null
                        null
                    }
                }
                runOnUiThread { result.success(value) }
            } catch (e: SecurityException) {
                runOnUiThread { result.error("password", e.message, null) }
            } catch (e: IOException) {
                runOnUiThread { result.error("invalid", e.message, null) }
            } catch (e: Throwable) {
                // Auch OutOfMemoryError: lieber eine Meldung als ein Absturz
                runOnUiThread { result.error("render", e.toString(), null) }
            }
        }
    }

    override fun onDestroy() {
        pdfExecutor.execute {
            pdf?.close()
            pdf = null
        }
        pdfExecutor.shutdown()
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL = "net.grafm.pdfcompressor/platform"
        const val REQUEST_SAVE = 0x5AFE
    }
}
