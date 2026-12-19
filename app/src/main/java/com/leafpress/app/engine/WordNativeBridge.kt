package com.leafpress.app.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object WordNativeBridge {

    val isAvailable: Boolean = try {
        System.loadLibrary("leafpress_word")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    @JvmStatic
    private external fun nativeConvertToPdf(
        inputPath: String,
        outputPath: String,
        fontDir: String
    ): String

    private fun ensureFontsExtracted(context: Context): File {
        val targetDir = File(context.filesDir, "word-fonts")
        if (!targetDir.exists()) {
            targetDir.mkdirs()
        }
        val assetFonts = runCatching { context.assets.list("word-fonts").orEmpty() }
            .getOrDefault(emptyArray())

        for (fileName in assetFonts) {
            val outFile = File(targetDir, fileName)
            if (!outFile.exists() || outFile.length() == 0L) {
                context.assets.open("word-fonts/$fileName").use { input ->
                    outFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
        }
        return targetDir
    }

    suspend fun convertToPdf(
        context: Context,
        inputFile: File,
        outputPdf: File
    ): Result<File> = withContext(Dispatchers.IO) {
        if (!isAvailable) {
            return@withContext Result.failure(
                IllegalStateException("Native Word engine is not bundled in this build.")
            )
        }
        if (!inputFile.exists() || inputFile.length() == 0L) {
            return@withContext Result.failure(
                IllegalArgumentException("Source document does not exist: ${inputFile.name}")
            )
        }

        outputPdf.parentFile?.mkdirs()
        val fontDir = ensureFontsExtracted(context)
        val error = nativeConvertToPdf(
            inputPath = inputFile.absolutePath,
            outputPath = outputPdf.absolutePath,
            fontDir = fontDir.absolutePath
        )

        if (error.isEmpty() && outputPdf.exists() && outputPdf.length() > 0L) {
            Result.success(outputPdf)
        } else {
            outputPdf.delete()
            Result.failure(RuntimeException(error.ifBlank { "WordCraft PDF conversion failed." }))
        }
    }
}
