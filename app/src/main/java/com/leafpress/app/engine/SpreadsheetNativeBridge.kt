package com.leafpress.app.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

data class SpreadsheetSheet(
    val name: String,
    val rowCount: Int,
    val colCount: Int,
    val truncated: Boolean,
    val rows: List<List<String>>
)

object SpreadsheetNativeBridge {

    val isAvailable: Boolean
        get() = WordNativeBridge.isAvailable

    @JvmStatic
    private external fun nativeReadSpreadsheet(inputPath: String, maxRowsPerSheet: Int): String

    suspend fun readSpreadsheet(
        file: File,
        maxRowsPerSheet: Int = 5000
    ): Result<List<SpreadsheetSheet>> = withContext(Dispatchers.IO) {
        if (!isAvailable) {
            return@withContext Result.failure(IllegalStateException("Native spreadsheet engine is not bundled in this build."))
        }
        if (!file.exists() || file.length() == 0L) {
            return@withContext Result.failure(IllegalArgumentException("Spreadsheet file not found."))
        }
        val raw = nativeReadSpreadsheet(file.absolutePath, maxRowsPerSheet)
        val root = runCatching { JSONObject(raw) }.getOrNull()
            ?: return@withContext Result.failure(RuntimeException("Invalid spreadsheet response."))
        if (!root.optBoolean("ok", false)) {
            return@withContext Result.failure(RuntimeException(root.optString("error", "Failed to read spreadsheet.")))
        }

        val sheetsArr = root.optJSONArray("sheets") ?: return@withContext Result.success(emptyList())
        val sheets = buildList {
            for (s in 0 until sheetsArr.length()) {
                val obj = sheetsArr.optJSONObject(s) ?: continue
                val rowsArr = obj.optJSONArray("rows")
                val rows = buildList {
                    if (rowsArr != null) {
                        for (r in 0 until rowsArr.length()) {
                            val rowArr = rowsArr.optJSONArray(r) ?: continue
                            add(List(rowArr.length()) { c -> rowArr.optString(c, "") })
                        }
                    }
                }
                add(
                    SpreadsheetSheet(
                        name = obj.optString("name", "Sheet ${s + 1}"),
                        rowCount = obj.optInt("rowCount", rows.size),
                        colCount = obj.optInt("colCount", rows.maxOfOrNull { it.size } ?: 0),
                        truncated = obj.optBoolean("truncated", false),
                        rows = rows
                    )
                )
            }
        }
        Result.success(sheets)
    }
}
