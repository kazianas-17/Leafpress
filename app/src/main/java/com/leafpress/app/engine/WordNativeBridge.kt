package com.leafpress.app.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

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

    @JvmStatic
    private external fun nativeConvertToPdfWithOptions(
        inputPath: String,
        outputPath: String,
        fontDir: String,
        bijoyMode: String
    ): String

    @JvmStatic
    private external fun nativeParseMarkdownFile(inputPath: String): String

    @JvmStatic
    private external fun nativeIndexTextFile(
        inputPath: String,
        linesPerChunk: Int
    ): String

    @JvmStatic
    private external fun nativeReadTextChunk(
        inputPath: String,
        startOffset: Long,
        endOffset: Long
    ): String

    @JvmStatic
    private external fun nativeSearchTextFile(
        inputPath: String,
        query: String,
        linesPerChunk: Int,
        maxResults: Int
    ): String

    data class MdSpan(
        val text: String,
        val bold: Boolean = false,
        val italic: Boolean = false,
        val code: Boolean = false,
        val strike: Boolean = false,
        val url: String = ""
    )

    sealed class MdBlock {
        data class Heading(val level: Int, val spans: List<MdSpan>) : MdBlock()
        data class Paragraph(val spans: List<MdSpan>) : MdBlock()
        data class Code(val lang: String, val text: String) : MdBlock()
        data class Quote(val depth: Int, val spans: List<MdSpan>) : MdBlock()
        data class ListItem(
            val ordered: Boolean,
            val index: Int,
            val depth: Int,
            val checked: Boolean?,
            val spans: List<MdSpan>
        ) : MdBlock()
        data class Table(
            val headers: List<List<MdSpan>>,
            val rows: List<List<List<MdSpan>>>
        ) : MdBlock()
        data object Rule : MdBlock()
    }

    data class TextFileIndex(
        val fileSize: Long,
        val totalLines: Long,
        val chunkCount: Int,
        val offsets: LongArray
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is TextFileIndex) return false
            return fileSize == other.fileSize &&
                totalLines == other.totalLines &&
                chunkCount == other.chunkCount &&
                offsets.contentEquals(other.offsets)
        }

        override fun hashCode(): Int {
            var result = fileSize.hashCode()
            result = 31 * result + totalLines.hashCode()
            result = 31 * result + chunkCount
            result = 31 * result + offsets.contentHashCode()
            return result
        }
    }

    data class TextSearchMatch(
        val chunkIndex: Int,
        val lineNumber: Int,
        val preview: String
    )

    fun ensureFontsDir(context: Context): File = ensureFontsExtracted(context)

    private fun ensureFontsExtracted(context: Context): File {
        val targetDir = File(context.filesDir, "word-fonts")
        if (!targetDir.exists()) {
            targetDir.mkdirs()
        }
        val assetDirs = listOf("word-fonts", "fonts")
        for (assetDir in assetDirs) {
            val assetFonts = runCatching { context.assets.list(assetDir).orEmpty() }
                .getOrDefault(emptyArray())
            for (fileName in assetFonts) {
                val lower = fileName.lowercase(Locale.US)
                if (!lower.endsWith(".ttf") && !lower.endsWith(".otf")) continue
                val assetPath = "$assetDir/$fileName"
                val outFile = File(targetDir, fileName)
                val assetSize = runCatching {
                    context.assets.openFd(assetPath).use { fd -> fd.length }
                }.getOrDefault(-1L)
                val needsCopy = !outFile.exists() ||
                    outFile.length() == 0L ||
                    (assetSize > 0L && outFile.length() != assetSize)
                if (needsCopy) {
                    runCatching {
                        val tmpFile = File(targetDir, "$fileName.tmp")
                        context.assets.open(assetPath).use { input ->
                            tmpFile.outputStream().use { output ->
                                input.copyTo(output)
                            }
                        }
                        if (tmpFile.exists() && tmpFile.length() > 0L) {
                            if (outFile.exists()) outFile.delete()
                            if (!tmpFile.renameTo(outFile)) {
                                tmpFile.copyTo(outFile, overwrite = true)
                                tmpFile.delete()
                            }
                        } else {
                            tmpFile.delete()
                        }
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

    suspend fun convertToPdfWithOptions(
        inputFile: File,
        outputFile: File,
        fontDir: File,
        bijoyMode: String = "auto"
    ): Result<Unit> = withContext(Dispatchers.IO) {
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
        outputFile.parentFile?.mkdirs()
        fontDir.mkdirs()
        val normalizedMode = when (bijoyMode.lowercase(Locale.US)) {
            "force", "off", "auto" -> bijoyMode.lowercase(Locale.US)
            else -> "auto"
        }
        val error = try {
            nativeConvertToPdfWithOptions(
                inputPath = inputFile.absolutePath,
                outputPath = outputFile.absolutePath,
                fontDir = fontDir.absolutePath,
                bijoyMode = normalizedMode
            )
        } catch (t: UnsatisfiedLinkError) {
            return@withContext Result.failure(
                IllegalStateException("Native Word options method unavailable: ${t.message}")
            )
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        }

        if (error.isEmpty() && outputFile.exists() && outputFile.length() > 0L) {
            Result.success(Unit)
        } else {
            outputFile.delete()
            Result.failure(RuntimeException(error.ifBlank { "WordCraft PDF conversion failed." }))
        }
    }

    suspend fun parseMarkdownFile(inputFile: File): Result<List<MdBlock>> = withContext(Dispatchers.IO) {
        if (!isAvailable) {
            return@withContext Result.failure(
                IllegalStateException("Native Markdown engine is not bundled in this build.")
            )
        }
        if (!inputFile.exists()) {
            return@withContext Result.failure(
                IllegalArgumentException("Markdown file does not exist: ${inputFile.name}")
            )
        }
        try {
            val rawJson = nativeParseMarkdownFile(inputFile.absolutePath)
            if (rawJson.isBlank()) {
                return@withContext Result.failure(IllegalStateException("Empty native Markdown response."))
            }
            val root = JSONObject(rawJson)
            if (!root.optBoolean("ok", false)) {
                val err = root.optString("error", "Native Markdown parse failed.")
                return@withContext Result.failure(RuntimeException(err))
            }
            val blocksJson = root.optJSONArray("blocks") ?: JSONArray()
            val blocks = ArrayList<MdBlock>(blocksJson.length())
            for (i in 0 until blocksJson.length()) {
                val obj = blocksJson.optJSONObject(i) ?: continue
                parseMdBlock(obj)?.let { blocks.add(it) }
            }
            Result.success(blocks)
        } catch (t: UnsatisfiedLinkError) {
            Result.failure(IllegalStateException("Native Markdown parser unavailable: ${t.message}"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun parseMdBlock(obj: JSONObject): MdBlock? {
        return when (obj.optString("type").lowercase(Locale.US)) {
            "heading" -> MdBlock.Heading(
                level = obj.optInt("level", 1).coerceIn(1, 6),
                spans = parseMdSpans(obj.optJSONArray("spans"))
            )
            "paragraph" -> MdBlock.Paragraph(
                spans = parseMdSpans(obj.optJSONArray("spans"))
            )
            "code" -> MdBlock.Code(
                lang = obj.optString("lang", ""),
                text = obj.optString("text", "")
            )
            "quote", "blockquote" -> MdBlock.Quote(
                depth = obj.optInt("depth", 1).coerceAtLeast(1),
                spans = parseMdSpans(obj.optJSONArray("spans"))
            )
            "list_item", "listitem", "list" -> MdBlock.ListItem(
                ordered = obj.optBoolean("ordered", false),
                index = obj.optInt("index", 1).coerceAtLeast(1),
                depth = obj.optInt("depth", 0).coerceAtLeast(0),
                checked = if (!obj.has("checked") || obj.isNull("checked")) null else obj.optBoolean("checked"),
                spans = parseMdSpans(obj.optJSONArray("spans"))
            )
            "table" -> {
                val headers = parseMdTableRow(obj.optJSONArray("headers"))
                val rowsArr = obj.optJSONArray("rows") ?: JSONArray()
                val rows = ArrayList<List<List<MdSpan>>>(rowsArr.length())
                for (r in 0 until rowsArr.length()) {
                    rows.add(parseMdTableRow(rowsArr.optJSONArray(r)))
                }
                MdBlock.Table(headers = headers, rows = rows)
            }
            "rule", "hr", "thematic_break" -> MdBlock.Rule
            else -> null
        }
    }

    private fun parseMdTableRow(arr: JSONArray?): List<List<MdSpan>> {
        if (arr == null) return emptyList()
        val cells = ArrayList<List<MdSpan>>(arr.length())
        for (c in 0 until arr.length()) {
            val item = arr.opt(c)
            when (item) {
                is JSONArray -> cells.add(parseMdSpans(item))
                is JSONObject -> {
                    val spansArr = item.optJSONArray("spans")
                    if (spansArr != null) {
                        cells.add(parseMdSpans(spansArr))
                    } else {
                        cells.add(listOf(parseMdSpan(item)))
                    }
                }
                is String -> cells.add(listOf(MdSpan(text = item)))
                else -> cells.add(emptyList())
            }
        }
        return cells
    }

    private fun parseMdSpans(arr: JSONArray?): List<MdSpan> {
        if (arr == null) return emptyList()
        val list = ArrayList<MdSpan>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i)
            if (obj != null) {
                val span = parseMdSpan(obj)
                if (span.text.isNotEmpty()) {
                    list.add(span)
                }
            } else {
                val str = if (arr.isNull(i)) "" else arr.optString(i, "")
                if (str.isNotEmpty()) {
                    list.add(MdSpan(text = str))
                }
            }
        }
        return list
    }

    private fun parseMdSpan(obj: JSONObject): MdSpan {
        val text = when {
            obj.has("t") && !obj.isNull("t") -> obj.optString("t", "")
            obj.has("text") && !obj.isNull("text") -> obj.optString("text", "")
            else -> ""
        }
        val url = when {
            obj.has("u") && !obj.isNull("u") -> obj.optString("u", "")
            obj.has("url") && !obj.isNull("url") -> obj.optString("url", "")
            else -> ""
        }
        return MdSpan(
            text = text,
            bold = obj.optBoolean("b", obj.optBoolean("bold", false)),
            italic = obj.optBoolean("i", obj.optBoolean("italic", false)),
            code = obj.optBoolean("c", obj.optBoolean("code", false)),
            strike = obj.optBoolean("s", obj.optBoolean("strike", false)),
            url = url
        )
    }

    suspend fun indexTextFile(
        inputFile: File,
        linesPerChunk: Int = 60
    ): Result<TextFileIndex> = withContext(Dispatchers.IO) {
        if (!isAvailable) {
            return@withContext Result.failure(
                IllegalStateException("Native text indexing engine is not bundled in this build.")
            )
        }
        if (!inputFile.exists()) {
            return@withContext Result.failure(
                IllegalArgumentException("Text file does not exist: ${inputFile.name}")
            )
        }
        try {
            val rawJson = nativeIndexTextFile(inputFile.absolutePath, linesPerChunk.coerceAtLeast(1))
            if (rawJson.isBlank()) {
                return@withContext Result.failure(IllegalStateException("Empty native text index response."))
            }
            val root = JSONObject(rawJson)
            if (!root.optBoolean("ok", false)) {
                return@withContext Result.failure(
                    RuntimeException(root.optString("error", "Native text indexing failed."))
                )
            }
            val offsetsJson = root.optJSONArray("offsets") ?: JSONArray()
            val offsets = LongArray(offsetsJson.length()) { idx -> offsetsJson.optLong(idx, 0L) }
            val chunkCount = root.optInt("chunk_count", (offsets.size - 1).coerceAtLeast(0))
            val fileSize = root.optLong("file_size", inputFile.length())
            val totalLines = root.optLong("total_lines", 0L)
            Result.success(
                TextFileIndex(
                    fileSize = fileSize,
                    totalLines = totalLines,
                    chunkCount = chunkCount,
                    offsets = offsets
                )
            )
        } catch (t: UnsatisfiedLinkError) {
            Result.failure(IllegalStateException("Native text indexer unavailable: ${t.message}"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun readTextChunk(
        inputFile: File,
        startOffset: Long,
        endOffset: Long
    ): String = withContext(Dispatchers.IO) {
        if (!isAvailable || !inputFile.exists() || endOffset <= startOffset) {
            return@withContext ""
        }
        runCatching {
            nativeReadTextChunk(inputFile.absolutePath, startOffset, endOffset)
        }.getOrDefault("")
    }

    suspend fun searchTextFile(
        inputFile: File,
        query: String,
        linesPerChunk: Int = 60,
        maxResults: Int = 200
    ): List<TextSearchMatch> = withContext(Dispatchers.IO) {
        if (!isAvailable || !inputFile.exists() || query.isBlank()) {
            return@withContext emptyList()
        }
        runCatching {
            val rawJson = nativeSearchTextFile(
                inputPath = inputFile.absolutePath,
                query = query,
                linesPerChunk = linesPerChunk.coerceAtLeast(1),
                maxResults = maxResults.coerceAtLeast(1)
            )
            if (rawJson.isBlank()) return@runCatching emptyList()
            val root = JSONObject(rawJson)
            if (!root.optBoolean("ok", false)) return@runCatching emptyList()
            val matchesJson = root.optJSONArray("matches") ?: return@runCatching emptyList()
            val results = ArrayList<TextSearchMatch>(matchesJson.length())
            for (i in 0 until matchesJson.length()) {
                val obj = matchesJson.optJSONObject(i) ?: continue
                results.add(
                    TextSearchMatch(
                        chunkIndex = obj.optInt("chunk_index", 0),
                        lineNumber = obj.optInt("line_number", 1),
                        preview = obj.optString("preview", "")
                    )
                )
            }
            results
        }.getOrDefault(emptyList())
    }
}
