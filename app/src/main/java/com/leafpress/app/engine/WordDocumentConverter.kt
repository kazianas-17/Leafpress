package com.leafpress.app.engine

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * Caching Word/Office-to-PDF converter for `.doc`, `.docx`, `.rtf`, and `.odt` documents.
 *
 * - Copies the source into `cacheDir/word_tmp/` with its required lowercase extension while
 *   computing a SHA-256 hash of `(bytes + fileSize + "wordcraft_v1")`.
 * - Returns an existing cached PDF from `cacheDir/word_pdf_cache/<hash>.pdf` immediately if present.
 * - Pre-processes `.docx` archives with [BijoyToUnicodePreProcessor] before invoking
 *   [WordNativeBridge.convertToPdf].
 * - Cleans up all temporary files in `finally` and evicts oldest cached PDFs when the cache
 *   exceeds 100 MB.
 */
object WordDocumentConverter {

    private const val CACHE_SCHEMA_SALT = "wordcraft_v2"
    private const val CACHE_DIR_NAME = "word_pdf_cache"
    private const val TEMP_DIR_NAME = "word_tmp"
    private const val MAX_CACHE_BYTES = 100L * 1024L * 1024L // 100 MB cap

    val SUPPORTED_EXTENSIONS = setOf(".doc", ".docx", ".rtf", ".odt")

    private fun normalizeBijoyMode(bijoyMode: String): String =
        when (bijoyMode.lowercase(Locale.US)) {
            "force", "off", "auto" -> bijoyMode.lowercase(Locale.US)
            else -> "auto"
        }

    suspend fun convertToCachedPdf(
        context: Context,
        uri: Uri,
        displayName: String? = null,
        bijoyMode: String = "auto"
    ): Result<File> = withContext(Dispatchers.IO) {
        val mode = normalizeBijoyMode(bijoyMode)
        if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            val localFile = File(uri.path!!)
            if (localFile.exists() && localFile.isFile) {
                return@withContext convertToCachedPdf(
                    context = context,
                    inputFile = localFile,
                    displayName = displayName ?: localFile.name,
                    bijoyMode = mode
                )
            }
        }

        val resolvedName = displayName?.takeIf { it.isNotBlank() } ?: queryDisplayName(context, uri)
        val ext = resolveExtension(
            context = context,
            uri = uri,
            displayName = resolvedName,
            file = null
        ) ?: return@withContext Result.failure(
            IllegalArgumentException("Unsupported document format: ${resolvedName ?: uri.lastPathSegment}")
        )

        val tempDir = File(context.cacheDir, TEMP_DIR_NAME).apply { mkdirs() }
        val cacheDir = File(context.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
        val tempInput = File.createTempFile("word_src_", ext, tempDir)
        var preparedFile: File? = null
        val tempOutPdf = File.createTempFile("word_out_", ".pdf", tempDir)

        try {
            val hash = context.contentResolver.openInputStream(uri)?.use { stream ->
                copyAndHashToTempFile(stream, tempInput, mode)
            } ?: return@withContext Result.failure(
                IllegalStateException("Unable to open source document stream.")
            )

            if (tempInput.length() == 0L) {
                return@withContext Result.failure(
                    IllegalArgumentException("Source document is empty.")
                )
            }

            val cachedPdf = File(cacheDir, "${hash}_$mode.pdf")
            if (cachedPdf.exists() && cachedPdf.length() > 0L) {
                cachedPdf.setLastModified(System.currentTimeMillis())
                return@withContext Result.success(cachedPdf)
            }

            val fontDir = WordNativeBridge.ensureFontsDir(context)
            val conversionResult = WordNativeBridge.convertToPdfWithOptions(
                inputFile = tempInput,
                outputFile = tempOutPdf,
                fontDir = fontDir,
                bijoyMode = mode
            )
            if (conversionResult.isFailure) {
                return@withContext Result.failure(
                    conversionResult.exceptionOrNull()
                        ?: RuntimeException("WordCraft PDF conversion failed.")
                )
            }

            moveAtomically(tempOutPdf, cachedPdf)
            cachedPdf.setLastModified(System.currentTimeMillis())
            evictCacheIfNeeded(cacheDir, MAX_CACHE_BYTES)
            Result.success(cachedPdf)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            if (preparedFile != null && preparedFile != tempInput) {
                preparedFile.delete()
            }
            tempInput.delete()
            tempOutPdf.delete()
        }
    }

    suspend fun convertToCachedPdf(
        context: Context,
        inputFile: File,
        displayName: String? = null,
        bijoyMode: String = "auto"
    ): Result<File> = withContext(Dispatchers.IO) {
        val mode = normalizeBijoyMode(bijoyMode)
        if (!inputFile.exists() || inputFile.length() == 0L) {
            return@withContext Result.failure(
                IllegalArgumentException("Source document does not exist: ${inputFile.name}")
            )
        }

        val ext = resolveExtension(
            context = context,
            uri = Uri.fromFile(inputFile),
            displayName = displayName ?: inputFile.name,
            file = inputFile
        ) ?: return@withContext Result.failure(
            IllegalArgumentException("Unsupported document format: ${displayName ?: inputFile.name}")
        )

        val tempDir = File(context.cacheDir, TEMP_DIR_NAME).apply { mkdirs() }
        val cacheDir = File(context.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
        val tempInput = File.createTempFile("word_src_", ext, tempDir)
        var preparedFile: File? = null
        val tempOutPdf = File.createTempFile("word_out_", ".pdf", tempDir)

        try {
            val hash = FileInputStream(inputFile).use { stream ->
                copyAndHashToTempFile(stream, tempInput, mode)
            }

            val cachedPdf = File(cacheDir, "${hash}_$mode.pdf")
            if (cachedPdf.exists() && cachedPdf.length() > 0L) {
                cachedPdf.setLastModified(System.currentTimeMillis())
                return@withContext Result.success(cachedPdf)
            }

            val fontDir = WordNativeBridge.ensureFontsDir(context)
            val conversionResult = WordNativeBridge.convertToPdfWithOptions(
                inputFile = tempInput,
                outputFile = tempOutPdf,
                fontDir = fontDir,
                bijoyMode = mode
            )
            if (conversionResult.isFailure) {
                return@withContext Result.failure(
                    conversionResult.exceptionOrNull()
                        ?: RuntimeException("WordCraft PDF conversion failed.")
                )
            }

            moveAtomically(tempOutPdf, cachedPdf)
            cachedPdf.setLastModified(System.currentTimeMillis())
            evictCacheIfNeeded(cacheDir, MAX_CACHE_BYTES)
            Result.success(cachedPdf)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            if (preparedFile != null && preparedFile != tempInput) {
                preparedFile.delete()
            }
            tempInput.delete()
            tempOutPdf.delete()
        }
    }

    /**
     * Resolves a supported lowercase WordCraft extension (`.doc`, `.docx`, `.rtf`, `.odt`)
     * from [displayName], [file] path, or `ContentResolver` MIME type.
     */
    fun resolveExtension(
        context: Context?,
        uri: Uri?,
        displayName: String?,
        file: File? = null
    ): String? {
        val candidates = listOfNotNull(
            displayName,
            file?.name,
            uri?.lastPathSegment
        )
        for (name in candidates) {
            val lower = name.lowercase(Locale.US)
            for (ext in listOf(".docx", ".doc", ".rtf", ".odt")) {
                if (lower.endsWith(ext)) return ext
            }
        }

        val mime = if (context != null && uri != null) {
            runCatching { context.contentResolver.getType(uri) }.getOrNull()
        } else {
            null
        }?.lowercase(Locale.US).orEmpty()

        return when {
            mime.contains("wordprocessingml") -> ".docx"
            mime == "application/msword" -> ".doc"
            mime == "application/rtf" || mime == "text/rtf" -> ".rtf"
            mime == "application/vnd.oasis.opendocument.text" -> ".odt"
            else -> null
        }
    }

    /**
     * Computes SHA-256 of `(sourceBytes + fileSize + "wordcraft_v2_<bijoyMode>")` while copying to [destFile].
     */
    internal fun copyAndHashToTempFile(
        input: InputStream,
        destFile: File,
        bijoyMode: String = "auto"
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        var totalBytes = 0L
        FileOutputStream(destFile).use { output ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
                output.write(buffer, 0, read)
                totalBytes += read
            }
            output.flush()
        }
        digest.update(totalBytes.toString().toByteArray(Charsets.UTF_8))
        digest.update("${CACHE_SCHEMA_SALT}_${normalizeBijoyMode(bijoyMode)}".toByteArray(Charsets.UTF_8))
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    internal fun evictCacheIfNeeded(cacheDir: File, maxCacheBytes: Long = MAX_CACHE_BYTES) {
        val files = cacheDir.listFiles()?.filter { it.isFile }.orEmpty()
        var total = files.sumOf { it.length() }
        if (total <= maxCacheBytes) return

        val sortedOldestFirst = files.sortedBy { it.lastModified() }
        for (file in sortedOldestFirst) {
            if (total <= maxCacheBytes) break
            val size = file.length()
            if (file.delete()) {
                total -= size
            }
        }
    }

    private fun moveAtomically(src: File, dst: File) {
        if (dst.exists()) {
            dst.delete()
        }
        if (!src.renameTo(dst)) {
            src.copyTo(dst, overwrite = true)
            src.delete()
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else null
                    } else null
                }
        }.getOrNull()
    }
}
