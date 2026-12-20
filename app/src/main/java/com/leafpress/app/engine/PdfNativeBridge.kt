package com.leafpress.app.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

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
}
