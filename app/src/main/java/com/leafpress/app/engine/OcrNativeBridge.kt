package com.leafpress.app.engine

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

object OcrNativeBridge {

    private const val MIN_TRAINEDDATA_BYTES = 100L * 1024L
    private val REQUIRED_MODELS = listOf("eng.traineddata", "ben.traineddata")

    val isAvailable: Boolean = try {
        System.loadLibrary("leafpress_ocr")
        true
    } catch (_: Throwable) {
        false
    }

    @JvmStatic
    private external fun nativeRecognizeRgbaFile(
        tessdataDir: String,
        rgbaPath: String,
        lang: String,
        enhancePhoto: Boolean,
        dpi: Int
    ): String

    @JvmStatic
    private external fun nativeReleaseEngine()

    data class OcrWord(
        val text: String,
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float,
        val confidence: Float,
        val isNewLine: Boolean
    )

    data class OcrPageResult(
        val ok: Boolean,
        val text: String,
        val meanConfidence: Float,
        val wordCount: Int,
        val deskewAngle: Float,
        val inverted: Boolean,
        val words: List<OcrWord>,
        val error: String?
    )

    /**
     * Ensures `eng.traineddata` and `ben.traineddata` are extracted from app assets into
     * `filesDir/tessdata`. Skips files that already exist and exceed 100 KB.
     */
    suspend fun ensureTessdataReady(context: Context): File = withContext(Dispatchers.IO) {
        val targetDir = File(context.filesDir, "tessdata")
        if (!targetDir.exists()) {
            targetDir.mkdirs()
        }
        for (modelName in REQUIRED_MODELS) {
            val outFile = File(targetDir, modelName)
            if (outFile.exists() && outFile.length() > MIN_TRAINEDDATA_BYTES) {
                continue
            }
            val tmpFile = File(targetDir, "$modelName.tmp")
            try {
                context.assets.open("tessdata/$modelName").use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                        output.flush()
                    }
                }
                if (!tmpFile.exists() || tmpFile.length() <= MIN_TRAINEDDATA_BYTES) {
                    tmpFile.delete()
                    throw IllegalStateException("OCR model asset tessdata/$modelName is missing or incomplete.")
                }
                if (outFile.exists()) {
                    outFile.delete()
                }
                if (!tmpFile.renameTo(outFile)) {
                    tmpFile.copyTo(outFile, overwrite = true)
                    tmpFile.delete()
                }
            } catch (e: Exception) {
                tmpFile.delete()
                throw IllegalStateException(
                    "Offline OCR language data ($modelName) is missing from this build.",
                    e
                )
            }
            if (!outFile.exists() || outFile.length() <= MIN_TRAINEDDATA_BYTES) {
                throw IllegalStateException("Failed to prepare OCR model file: $modelName")
            }
        }
        targetDir
    }

    /**
     * Writes an Android [Bitmap] into the native raw RGBA binary format:
     * 4-byte little-endian width, 4-byte little-endian height, followed by raw unpremultiplied
     * R, G, B, A bytes row-major from top-left to bottom-right.
     */
    fun writeBitmapAsRgbaFile(bitmap: Bitmap, outFile: File) {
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

    suspend fun recognizeBitmap(
        context: Context,
        bitmap: Bitmap,
        lang: String = "eng+ben",
        enhancePhoto: Boolean = false,
        dpi: Int = 300
    ): OcrPageResult = withContext(Dispatchers.IO) {
        if (!isAvailable) {
            return@withContext OcrPageResult(
                ok = false,
                text = "",
                meanConfidence = 0f,
                wordCount = 0,
                deskewAngle = 0f,
                inverted = false,
                words = emptyList(),
                error = "Native OCR engine (libleafpress_ocr.so) is not bundled in this build."
            )
        }

        var tempRgba: File? = null
        try {
            val tessdataDir = ensureTessdataReady(context)
            val cacheDir = File(context.cacheDir, "ocr_tmp").apply { mkdirs() }
            tempRgba = File.createTempFile("ocr_page_", ".rgba", cacheDir)
            writeBitmapAsRgbaFile(bitmap, tempRgba)

            val rawJson = nativeRecognizeRgbaFile(
                tessdataDir = tessdataDir.absolutePath,
                rgbaPath = tempRgba.absolutePath,
                lang = lang.ifBlank { "eng+ben" },
                enhancePhoto = enhancePhoto,
                dpi = dpi.coerceIn(70, 600)
            )
            if (rawJson.isBlank()) {
                return@withContext OcrPageResult(
                    ok = false,
                    text = "",
                    meanConfidence = 0f,
                    wordCount = 0,
                    deskewAngle = 0f,
                    inverted = false,
                    words = emptyList(),
                    error = "OCR engine returned an empty response."
                )
            }

            val root = JSONObject(rawJson)
            val ok = root.optBoolean("ok", false)
            val err = if (root.has("error") && !root.isNull("error")) {
                root.optString("error", "").takeIf { it.isNotBlank() }
            } else null

            val wordsArr = root.optJSONArray("words")
            val words = if (wordsArr != null) {
                ArrayList<OcrWord>(wordsArr.length()).apply {
                    for (i in 0 until wordsArr.length()) {
                        val obj = wordsArr.optJSONObject(i) ?: continue
                        val wordText = if (obj.has("t") && !obj.isNull("t")) {
                            obj.optString("t", "")
                        } else ""
                        if (wordText.isEmpty()) continue
                        add(
                            OcrWord(
                                text = wordText,
                                x = obj.optDouble("x", 0.0).toFloat(),
                                y = obj.optDouble("y", 0.0).toFloat(),
                                w = obj.optDouble("w", 0.0).toFloat(),
                                h = obj.optDouble("h", 0.0).toFloat(),
                                confidence = obj.optDouble("c", 0.0).toFloat(),
                                isNewLine = obj.optBoolean("nl", false)
                            )
                        )
                    }
                }
            } else {
                emptyList()
            }

            val text = if (root.has("text") && !root.isNull("text")) {
                root.optString("text", "")
            } else ""

            OcrPageResult(
                ok = ok,
                text = text,
                meanConfidence = root.optDouble("meanConfidence", 0.0).toFloat(),
                wordCount = root.optInt("wordCount", words.size),
                deskewAngle = root.optDouble("deskewAngle", 0.0).toFloat(),
                inverted = root.optBoolean("inverted", false),
                words = words,
                error = err
            )
        } catch (t: Throwable) {
            OcrPageResult(
                ok = false,
                text = "",
                meanConfidence = 0f,
                wordCount = 0,
                deskewAngle = 0f,
                inverted = false,
                words = emptyList(),
                error = t.message ?: "Offline OCR failed unexpectedly."
            )
        } finally {
            runCatching { tempRgba?.delete() }
        }
    }

    fun releaseEngine() {
        if (!isAvailable) return
        runCatching { nativeReleaseEngine() }
    }
}
