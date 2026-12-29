package com.leafpress.app.engine

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

sealed class PdfLinkTarget {
    data class Uri(val url: String) : PdfLinkTarget()
    data class GoToPage(val pageIndex: Int) : PdfLinkTarget()
}

data class PdfPageLink(
    val x1: Float, // normalized 0f..1f left
    val y1: Float, // normalized 0f..1f top
    val x2: Float, // normalized 0f..1f right
    val y2: Float, // normalized 0f..1f bottom
    val target: PdfLinkTarget
)

data class PdfPageOperation(
    val pageOneBased: Int,
    val rotateDeltaDegrees: Int = 0
)

data class PdfEncryptionInfo(
    val encrypted: Boolean,
    val requiresPassword: Boolean
)

data class PdfOpResult(
    val ok: Boolean,
    val wrongPassword: Boolean = false,
    val pageCount: Int = 0,
    val removedCount: Int = 0,
    val error: String? = null
)

object PdfNativeBridge {

    val isAvailable: Boolean
        get() = WordNativeBridge.isAvailable

    @JvmStatic
    private external fun nativeGetPdfPageLinks(pdfPath: String, pageIndex: Int): String

    @JvmStatic
    private external fun nativeMergePdfs(inputPathsJson: String, outputPath: String): String

    @JvmStatic
    private external fun nativeTransformPdfPages(
        inputPath: String,
        outputPath: String,
        operationsJson: String
    ): String

    @JvmStatic
    private external fun nativeCompressPdf(inputPath: String, outputPath: String): String

    suspend fun getPageLinks(pdfFile: File, pageIndex: Int): List<PdfPageLink> =
        withContext(Dispatchers.IO) {
            if (!isAvailable || !pdfFile.exists()) return@withContext emptyList()
            val raw = runCatching { nativeGetPdfPageLinks(pdfFile.absolutePath, pageIndex) }
                .getOrNull() ?: return@withContext emptyList()
            val root = runCatching { JSONObject(raw) }.getOrNull() ?: return@withContext emptyList()
            if (!root.optBoolean("ok", false)) return@withContext emptyList()

            val arr = root.optJSONArray("links") ?: return@withContext emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val x1 = item.optDouble("x1", 0.0).toFloat()
                    val y1 = item.optDouble("y1", 0.0).toFloat()
                    val x2 = item.optDouble("x2", 0.0).toFloat()
                    val y2 = item.optDouble("y2", 0.0).toFloat()
                    val target = when (item.optString("type")) {
                        "uri" -> {
                            val url = item.optString("url").trim()
                            if (url.isNotEmpty()) PdfLinkTarget.Uri(url) else null
                        }
                        "goto" -> {
                            val page = item.optInt("page", -1)
                            if (page >= 0) PdfLinkTarget.GoToPage(page) else null
                        }
                        else -> null
                    } ?: continue
                    add(PdfPageLink(x1, y1, x2, y2, target))
                }
            }
        }

    suspend fun mergePdfs(inputFiles: List<File>, outputFile: File): Result<File> =
        withContext(Dispatchers.IO) {
            if (!isAvailable) {
                return@withContext Result.failure(IllegalStateException("Native PDF engine is not bundled in this build."))
            }
            outputFile.parentFile?.mkdirs()
            val arr = JSONArray()
            inputFiles.forEach { arr.put(it.absolutePath) }
            val error = nativeMergePdfs(arr.toString(), outputFile.absolutePath)
            if (error.isEmpty() && outputFile.exists() && outputFile.length() > 0L) {
                Result.success(outputFile)
            } else {
                outputFile.delete()
                Result.failure(RuntimeException(error.ifBlank { "PDF merge failed." }))
            }
        }

    suspend fun transformPages(
        inputFile: File,
        outputFile: File,
        operations: List<PdfPageOperation>
    ): Result<File> = withContext(Dispatchers.IO) {
        if (!isAvailable) {
            return@withContext Result.failure(IllegalStateException("Native PDF engine is not bundled in this build."))
        }
        outputFile.parentFile?.mkdirs()
        val arr = JSONArray()
        operations.forEach { op ->
            arr.put(JSONObject().apply {
                put("page", op.pageOneBased)
                put("rotate", op.rotateDeltaDegrees)
            })
        }
        val error = nativeTransformPdfPages(inputFile.absolutePath, outputFile.absolutePath, arr.toString())
        if (error.isEmpty() && outputFile.exists() && outputFile.length() > 0L) {
            Result.success(outputFile)
        } else {
            outputFile.delete()
            Result.failure(RuntimeException(error.ifBlank { "PDF page transform failed." }))
        }
    }

    suspend fun compressPdf(inputFile: File, outputFile: File): Result<File> =
        withContext(Dispatchers.IO) {
            if (!isAvailable) {
                return@withContext Result.failure(IllegalStateException("Native PDF engine is not bundled in this build."))
            }
            outputFile.parentFile?.mkdirs()
            val error = nativeCompressPdf(inputFile.absolutePath, outputFile.absolutePath)
            if (error.isEmpty() && outputFile.exists() && outputFile.length() > 0L) {
                Result.success(outputFile)
            } else {
                outputFile.delete()
                Result.failure(RuntimeException(error.ifBlank { "PDF compression failed." }))
            }
        }

    // ---- Phase 1 Expanded Offline PDF Toolkit (lopdf JNI) ----

    @JvmStatic
    private external fun nativeCheckPdfEncryption(inputPath: String): String

    @JvmStatic
    private external fun nativeUnlockPdf(inputPath: String, password: String, outputPath: String): String

    @JvmStatic
    private external fun nativeSetPdfPassword(inputPath: String, outputPath: String, optionsJson: String): String

    @JvmStatic
    private external fun nativeRemovePdfPassword(inputPath: String, password: String, outputPath: String): String

    @JvmStatic
    private external fun nativeNUpPdf(inputPath: String, outputPath: String, optionsJson: String): String

    @JvmStatic
    private external fun nativeAddWatermark(inputPath: String, outputPath: String, optionsJson: String): String

    @JvmStatic
    private external fun nativeRemoveWatermark(inputPath: String, outputPath: String, optionsJson: String): String

    @JvmStatic
    private external fun nativeAddPageNumbers(inputPath: String, outputPath: String, optionsJson: String): String

    @JvmStatic
    private external fun nativeRemovePageNumbers(inputPath: String, outputPath: String, optionsJson: String): String

    private const val ENGINE_UNAVAILABLE_MSG = "Native PDF engine is not bundled in this build."

    private fun parsePdfOpResult(raw: String?, outputFile: File? = null): PdfOpResult {
        if (raw.isNullOrBlank()) {
            outputFile?.delete()
            return PdfOpResult(ok = false, error = "PDF operation returned no response.")
        }
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: run {
            outputFile?.delete()
            return PdfOpResult(ok = false, error = raw.ifBlank { "PDF operation failed." })
        }
        val ok = obj.optBoolean("ok", false)
        val wrongPassword = obj.optBoolean("wrongPassword", false)
        val pageCount = obj.optInt("pageCount", 0)
        val removedCount = obj.optInt("removedCount", 0)
        val error = obj.optString("error").takeIf { it.isNotBlank() }
        if (!ok) {
            outputFile?.delete()
        } else if (outputFile != null && (!outputFile.exists() || outputFile.length() == 0L)) {
            return PdfOpResult(ok = false, error = error ?: "Output PDF file was not created.")
        }
        return PdfOpResult(
            ok = ok,
            wrongPassword = wrongPassword,
            pageCount = pageCount,
            removedCount = removedCount,
            error = error
        )
    }

    suspend fun checkPdfEncryption(inputFile: File): PdfEncryptionInfo =
        withContext(Dispatchers.IO) {
            if (!isAvailable || !inputFile.exists()) {
                return@withContext PdfEncryptionInfo(encrypted = false, requiresPassword = false)
            }
            val raw = runCatching { nativeCheckPdfEncryption(inputFile.absolutePath) }
                .getOrNull() ?: return@withContext PdfEncryptionInfo(false, false)
            val obj = runCatching { JSONObject(raw) }.getOrNull()
                ?: return@withContext PdfEncryptionInfo(false, false)
            PdfEncryptionInfo(
                encrypted = obj.optBoolean("encrypted", false),
                requiresPassword = obj.optBoolean("requiresPassword", false)
            )
        }

    suspend fun unlockPdf(inputFile: File, password: String, outputFile: File): PdfOpResult =
        withContext(Dispatchers.IO) {
            if (!isAvailable) {
                return@withContext PdfOpResult(ok = false, error = ENGINE_UNAVAILABLE_MSG)
            }
            outputFile.parentFile?.mkdirs()
            val raw = runCatching {
                nativeUnlockPdf(inputFile.absolutePath, password, outputFile.absolutePath)
            }.getOrElse { e ->
                outputFile.delete()
                return@withContext PdfOpResult(ok = false, error = e.message ?: "Unlock failed.")
            }
            parsePdfOpResult(raw, outputFile)
        }

    suspend fun setPdfPassword(
        inputFile: File,
        outputFile: File,
        currentPassword: String,
        userPassword: String,
        ownerPassword: String,
        allowPrint: Boolean,
        allowCopy: Boolean,
        allowModify: Boolean
    ): PdfOpResult = withContext(Dispatchers.IO) {
        if (!isAvailable) {
            return@withContext PdfOpResult(ok = false, error = ENGINE_UNAVAILABLE_MSG)
        }
        outputFile.parentFile?.mkdirs()
        val opts = JSONObject().apply {
            put("currentPassword", currentPassword)
            put("userPassword", userPassword)
            put("ownerPassword", ownerPassword)
            put("allowPrint", allowPrint)
            put("allowCopy", allowCopy)
            put("allowModify", allowModify)
        }
        val raw = runCatching {
            nativeSetPdfPassword(inputFile.absolutePath, outputFile.absolutePath, opts.toString())
        }.getOrElse { e ->
            outputFile.delete()
            return@withContext PdfOpResult(ok = false, error = e.message ?: "Could not lock PDF.")
        }
        parsePdfOpResult(raw, outputFile)
    }

    suspend fun removePdfPassword(inputFile: File, password: String, outputFile: File): PdfOpResult =
        withContext(Dispatchers.IO) {
            if (!isAvailable) {
                return@withContext PdfOpResult(ok = false, error = ENGINE_UNAVAILABLE_MSG)
            }
            outputFile.parentFile?.mkdirs()
            val raw = runCatching {
                nativeRemovePdfPassword(inputFile.absolutePath, password, outputFile.absolutePath)
            }.getOrElse { e ->
                outputFile.delete()
                return@withContext PdfOpResult(ok = false, error = e.message ?: "Could not remove password.")
            }
            parsePdfOpResult(raw, outputFile)
        }

    suspend fun nUpPdf(
        inputFile: File,
        outputFile: File,
        password: String,
        pagesPerSheet: Int,
        landscape: Boolean,
        marginPt: Float,
        gutterPt: Float,
        drawBorder: Boolean
    ): PdfOpResult = withContext(Dispatchers.IO) {
        if (!isAvailable) {
            return@withContext PdfOpResult(ok = false, error = ENGINE_UNAVAILABLE_MSG)
        }
        outputFile.parentFile?.mkdirs()
        val opts = JSONObject().apply {
            put("password", password)
            put("pagesPerSheet", pagesPerSheet)
            put("landscape", landscape)
            put("marginPt", marginPt.toDouble())
            put("gutterPt", gutterPt.toDouble())
            put("drawBorder", drawBorder)
        }
        val raw = runCatching {
            nativeNUpPdf(inputFile.absolutePath, outputFile.absolutePath, opts.toString())
        }.getOrElse { e ->
            outputFile.delete()
            return@withContext PdfOpResult(ok = false, error = e.message ?: "Could not create multi-page PDF.")
        }
        parsePdfOpResult(raw, outputFile)
    }

    suspend fun addWatermark(
        inputFile: File,
        outputFile: File,
        password: String,
        text: String,
        rgbaPath: String,
        fontSize: Float,
        opacity: Float,
        rotationDeg: Float,
        colorHex: String,
        tiled: Boolean,
        position: String,
        imageScale: Float
    ): PdfOpResult = withContext(Dispatchers.IO) {
        if (!isAvailable) {
            return@withContext PdfOpResult(ok = false, error = ENGINE_UNAVAILABLE_MSG)
        }
        outputFile.parentFile?.mkdirs()
        val opts = JSONObject().apply {
            put("password", password)
            put("text", text)
            put("rgbaPath", rgbaPath)
            put("fontSize", fontSize.toDouble())
            put("opacity", opacity.toDouble())
            put("rotationDeg", rotationDeg.toDouble())
            put("colorHex", colorHex)
            put("tiled", tiled)
            put("position", position)
            put("imageScale", imageScale.toDouble())
        }
        val raw = runCatching {
            nativeAddWatermark(inputFile.absolutePath, outputFile.absolutePath, opts.toString())
        }.getOrElse { e ->
            outputFile.delete()
            return@withContext PdfOpResult(ok = false, error = e.message ?: "Could not add watermark.")
        }
        parsePdfOpResult(raw, outputFile)
    }

    suspend fun removeWatermark(
        inputFile: File,
        outputFile: File,
        password: String,
        aggressive: Boolean
    ): PdfOpResult = withContext(Dispatchers.IO) {
        if (!isAvailable) {
            return@withContext PdfOpResult(ok = false, error = ENGINE_UNAVAILABLE_MSG)
        }
        outputFile.parentFile?.mkdirs()
        val opts = JSONObject().apply {
            put("password", password)
            put("aggressive", aggressive)
        }
        val raw = runCatching {
            nativeRemoveWatermark(inputFile.absolutePath, outputFile.absolutePath, opts.toString())
        }.getOrElse { e ->
            outputFile.delete()
            return@withContext PdfOpResult(ok = false, error = e.message ?: "Could not remove watermark.")
        }
        parsePdfOpResult(raw, outputFile)
    }

    suspend fun addPageNumbers(
        inputFile: File,
        outputFile: File,
        password: String,
        position: String,
        format: String,
        startNumber: Int,
        skipFirstPage: Boolean,
        fontSize: Float,
        marginPt: Float,
        colorHex: String
    ): PdfOpResult = withContext(Dispatchers.IO) {
        if (!isAvailable) {
            return@withContext PdfOpResult(ok = false, error = ENGINE_UNAVAILABLE_MSG)
        }
        outputFile.parentFile?.mkdirs()
        val opts = JSONObject().apply {
            put("password", password)
            put("position", position)
            put("format", format)
            put("startNumber", startNumber)
            put("skipFirstPage", skipFirstPage)
            put("fontSize", fontSize.toDouble())
            put("marginPt", marginPt.toDouble())
            put("colorHex", colorHex)
        }
        val raw = runCatching {
            nativeAddPageNumbers(inputFile.absolutePath, outputFile.absolutePath, opts.toString())
        }.getOrElse { e ->
            outputFile.delete()
            return@withContext PdfOpResult(ok = false, error = e.message ?: "Could not add page numbers.")
        }
        parsePdfOpResult(raw, outputFile)
    }

    suspend fun removePageNumbers(
        inputFile: File,
        outputFile: File,
        password: String
    ): PdfOpResult = withContext(Dispatchers.IO) {
        if (!isAvailable) {
            return@withContext PdfOpResult(ok = false, error = ENGINE_UNAVAILABLE_MSG)
        }
        outputFile.parentFile?.mkdirs()
        val opts = JSONObject().apply {
            put("password", password)
        }
        val raw = runCatching {
            nativeRemovePageNumbers(inputFile.absolutePath, outputFile.absolutePath, opts.toString())
        }.getOrElse { e ->
            outputFile.delete()
            return@withContext PdfOpResult(ok = false, error = e.message ?: "Could not remove page numbers.")
        }
        parsePdfOpResult(raw, outputFile)
    }

    /**
     * Writes an Android [Bitmap] into a compact binary file format consumed by the native Rust engine:
     * 4-byte little-endian width, 4-byte little-endian height, followed by raw unpremultiplied
     * R, G, B, A bytes row-major from top-left to bottom-right.
     */
    fun writeBitmapToRawRgbaFile(bitmap: Bitmap, outFile: File) {
        val width = bitmap.width
        val height = bitmap.height
        require(width > 0 && height > 0) { "Bitmap dimensions must be positive." }

        val argbBitmap = if (bitmap.config == Bitmap.Config.ARGB_8888) {
            bitmap
        } else {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        }
        try {
            val pixels = IntArray(width * height)
            argbBitmap.getPixels(pixels, 0, width, 0, 0, width, height)

            outFile.parentFile?.mkdirs()
            val header = ByteBuffer.allocate(8)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putInt(width)
                .putInt(height)
                .array()

            val rowBytes = ByteArray(width * 4)
            BufferedOutputStream(FileOutputStream(outFile), 64 * 1024).use { out ->
                out.write(header)
                for (y in 0 until height) {
                    val rowStart = y * width
                    var dst = 0
                    for (x in 0 until width) {
                        val c = pixels[rowStart + x]
                        val a = (c ushr 24) and 0xFF
                        val r = (c ushr 16) and 0xFF
                        val g = (c ushr 8) and 0xFF
                        val b = c and 0xFF
                        rowBytes[dst] = r.toByte()
                        rowBytes[dst + 1] = g.toByte()
                        rowBytes[dst + 2] = b.toByte()
                        rowBytes[dst + 3] = a.toByte()
                        dst += 4
                    }
                    out.write(rowBytes)
                }
                out.flush()
            }
        } finally {
            if (argbBitmap !== bitmap) {
                argbBitmap.recycle()
            }
        }
    }

    // ---- Phase 2 PDF Tools: Fill & Sign + True Redact (lopdf JNI) ----

    @JvmStatic
    private external fun nativeApplyFillAndSign(
        inputPath: String,
        outputPath: String,
        optionsJson: String
    ): String

    @JvmStatic
    private external fun nativeApplyTrueRedactions(
        inputPath: String,
        outputPath: String,
        optionsJson: String
    ): String

    data class FillAndSignResult(
        val ok: Boolean,
        val stampedCount: Int = 0,
        val touchedPages: Int = 0,
        val wrongPassword: Boolean = false,
        val error: String? = null
    )

    data class RedactResult(
        val ok: Boolean,
        val redactedPages: Int = 0,
        val removedAnnots: Int = 0,
        val removedFormFields: Int = 0,
        val removedObjects: Int = 0,
        val metadataScrubbed: Boolean = false,
        val wrongPassword: Boolean = false,
        val error: String? = null
    )

    /**
     * Writes [bitmap] with an 8-byte little-endian `(width: Int, height: Int)` header followed by
     * raw unpremultiplied `R, G, B, A` bytes matching Rust's `embed_rgba_xobject`.
     */
    fun writeBitmapAsRgbaFile(bitmap: Bitmap, outFile: File) {
        writeBitmapToRawRgbaFile(bitmap, outFile)
    }

    suspend fun applyFillAndSign(
        inputFile: File,
        outputFile: File,
        optionsJson: String
    ): FillAndSignResult = withContext(Dispatchers.IO) {
        if (!isAvailable) {
            return@withContext FillAndSignResult(ok = false, error = ENGINE_UNAVAILABLE_MSG)
        }
        outputFile.parentFile?.mkdirs()
        val raw = runCatching {
            nativeApplyFillAndSign(inputFile.absolutePath, outputFile.absolutePath, optionsJson)
        }.getOrElse { t ->
            outputFile.delete()
            return@withContext FillAndSignResult(
                ok = false,
                error = t.message ?: "Fill & Sign operation failed."
            )
        }
        if (raw.isBlank()) {
            outputFile.delete()
            return@withContext FillAndSignResult(ok = false, error = "Fill & Sign returned no response.")
        }
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: run {
            outputFile.delete()
            return@withContext FillAndSignResult(ok = false, error = raw)
        }
        val ok = obj.optBoolean("ok", false)
        val wrongPassword = obj.optBoolean("wrongPassword", false)
        val error = obj.optString("error").takeIf { it.isNotBlank() }
        if (!ok) {
            outputFile.delete()
        } else if (!outputFile.exists() || outputFile.length() == 0L) {
            return@withContext FillAndSignResult(
                ok = false,
                error = error ?: "Signed PDF output file was not created."
            )
        }
        FillAndSignResult(
            ok = ok,
            stampedCount = obj.optInt("stampedCount", 0),
            touchedPages = obj.optInt("touchedPages", 0),
            wrongPassword = wrongPassword,
            error = error
        )
    }

    suspend fun applyTrueRedactions(
        inputFile: File,
        outputFile: File,
        optionsJson: String
    ): RedactResult = withContext(Dispatchers.IO) {
        if (!isAvailable) {
            return@withContext RedactResult(ok = false, error = ENGINE_UNAVAILABLE_MSG)
        }
        outputFile.parentFile?.mkdirs()
        val raw = runCatching {
            nativeApplyTrueRedactions(inputFile.absolutePath, outputFile.absolutePath, optionsJson)
        }.getOrElse { t ->
            outputFile.delete()
            return@withContext RedactResult(
                ok = false,
                error = t.message ?: "Redaction operation failed."
            )
        }
        if (raw.isBlank()) {
            outputFile.delete()
            return@withContext RedactResult(ok = false, error = "Redaction returned no response.")
        }
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: run {
            outputFile.delete()
            return@withContext RedactResult(ok = false, error = raw)
        }
        val ok = obj.optBoolean("ok", false)
        val wrongPassword = obj.optBoolean("wrongPassword", false)
        val error = obj.optString("error").takeIf { it.isNotBlank() }
        if (!ok) {
            outputFile.delete()
        } else if (!outputFile.exists() || outputFile.length() == 0L) {
            return@withContext RedactResult(
                ok = false,
                error = error ?: "Redacted PDF output file was not created."
            )
        }
        RedactResult(
            ok = ok,
            redactedPages = obj.optInt("redactedPages", 0),
            removedAnnots = obj.optInt("removedAnnots", 0),
            removedFormFields = obj.optInt("removedFormFields", 0),
            removedObjects = obj.optInt("removedObjects", 0),
            metadataScrubbed = obj.optBoolean("metadataScrubbed", false),
            wrongPassword = wrongPassword,
            error = error
        )
    }
}
