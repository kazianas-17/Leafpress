package com.leafpress.app.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class GridBorder(val widthPt: Float, val colorHex: String)

data class GridCellStyle(
    val fontSizePt: Float = 11f,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val strike: Boolean = false,
    val underline: Boolean = false,
    val fgHex: String? = null,
    val bgHex: String? = null,
    val hAlign: String = "g", // g, l, c, r, j
    val vAlign: String = "b", // t, c, b
    val wrap: Boolean = false,
    val borderTop: GridBorder? = null,
    val borderBottom: GridBorder? = null,
    val borderLeft: GridBorder? = null,
    val borderRight: GridBorder? = null
)

data class GridCellData(
    val row: Int,
    val col: Int,
    val text: String,
    val styleIndex: Int,
    val isNumeric: Boolean = false,
    val fgOverrideHex: String? = null,
    val hyperlink: String? = null,
    val hyperlinkExternal: Boolean = false
)

data class GridMergeSpan(
    val startRow: Int,
    val startCol: Int,
    val endRow: Int,
    val endCol: Int
)

data class GridImageOverlay(
    val col: Int,
    val row: Int,
    val dxPt: Float,
    val dyPt: Float,
    val widthPt: Float,
    val heightPt: Float,
    val imagePath: String
)

data class GridSheetModel(
    val name: String,
    val rowCount: Int,
    val colCount: Int,
    val totalRows: Int,
    val totalCols: Int,
    val truncated: Boolean,
    val showGridlines: Boolean,
    val showHeadings: Boolean,
    val defaultColWidth: Float,
    val defaultRowHeight: Float,
    val freezeRows: Int,
    val freezeCols: Int,
    val colWidths: FloatArray,
    val rowHeights: FloatArray,
    val customRows: BooleanArray,
    val merges: List<GridMergeSpan>,
    val styles: List<GridCellStyle>,
    val cells: List<GridCellData>,
    val images: List<GridImageOverlay>
)

object GridNativeBridge {

    val isAvailable: Boolean = try {
        System.loadLibrary("leafpress_grid")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    @JvmStatic
    private external fun nativeReadWorkbook(
        inputPath: String,
        imageCacheDir: String,
        maxRowsPerSheet: Int,
        maxColsPerSheet: Int
    ): String

    private fun parseBorder(arr: JSONArray?): GridBorder? {
        if (arr == null || arr.length() < 2) return null
        return GridBorder(
            widthPt = arr.optDouble(0, 1.0).toFloat(),
            colorHex = arr.optString(1, "#555555")
        )
    }

    suspend fun readWorkbook(
        inputFile: File,
        imageCacheDir: File,
        maxRowsPerSheet: Int = 5000,
        maxColsPerSheet: Int = 200
    ): Result<List<GridSheetModel>> = withContext(Dispatchers.IO) {
        if (!isAvailable) {
            return@withContext Result.failure(IllegalStateException("Native spreadsheet engine is not bundled in this build."))
        }
        imageCacheDir.mkdirs()
        val raw = nativeReadWorkbook(
            inputFile.absolutePath,
            imageCacheDir.absolutePath,
            maxRowsPerSheet,
            maxColsPerSheet
        )
        val root = runCatching { JSONObject(raw) }.getOrNull()
            ?: return@withContext Result.failure(RuntimeException("Invalid workbook response."))
        if (!root.optBoolean("ok", false)) {
            return@withContext Result.failure(RuntimeException(root.optString("error", "Failed to read spreadsheet.")))
        }

        val sheetsArr = root.optJSONArray("sheets") ?: return@withContext Result.success(emptyList())
        val sheets = buildList {
            for (s in 0 until sheetsArr.length()) {
                val obj = sheetsArr.optJSONObject(s) ?: continue

                val cwArr = obj.optJSONArray("colWidths")
                val colWidths = FloatArray(cwArr?.length() ?: 0) { cwArr!!.optDouble(it, 64.0).toFloat() }

                val rhArr = obj.optJSONArray("rowHeights")
                val rowHeights = FloatArray(rhArr?.length() ?: 0) { rhArr!!.optDouble(it, 20.0).toFloat() }

                val crArr = obj.optJSONArray("customRows")
                val customRows = BooleanArray(crArr?.length() ?: 0) { crArr!!.optBoolean(it, false) }

                val mergesArr = obj.optJSONArray("merges")
                val merges = buildList {
                    if (mergesArr != null) {
                        for (i in 0 until mergesArr.length()) {
                            val m = mergesArr.optJSONArray(i) ?: continue
                            if (m.length() >= 4) {
                                add(GridMergeSpan(m.optInt(0), m.optInt(1), m.optInt(2), m.optInt(3)))
                            }
                        }
                    }
                }

                val stylesArr = obj.optJSONArray("styles")
                val styles = buildList {
                    if (stylesArr != null) {
                        for (i in 0 until stylesArr.length()) {
                            val st = stylesArr.optJSONObject(i) ?: continue
                            add(
                                GridCellStyle(
                                    fontSizePt = st.optDouble("sz", 11.0).toFloat(),
                                    bold = st.optBoolean("b", false),
                                    italic = st.optBoolean("i", false),
                                    strike = st.optBoolean("st", false),
                                    underline = st.optBoolean("u", false),
                                    fgHex = st.optString("fg").takeIf { it.isNotEmpty() },
                                    bgHex = st.optString("bg").takeIf { it.isNotEmpty() },
                                    hAlign = st.optString("h", "g"),
                                    vAlign = st.optString("v", "b"),
                                    wrap = st.optBoolean("wrap", false),
                                    borderTop = parseBorder(st.optJSONArray("bt")),
                                    borderBottom = parseBorder(st.optJSONArray("bb")),
                                    borderLeft = parseBorder(st.optJSONArray("bl")),
                                    borderRight = parseBorder(st.optJSONArray("br"))
                                )
                            )
                        }
                    }
                }

                val cellsArr = obj.optJSONArray("cells")
                val cells = buildList {
                    if (cellsArr != null) {
                        for (i in 0 until cellsArr.length()) {
                            val c = cellsArr.optJSONObject(i) ?: continue
                            add(
                                GridCellData(
                                    row = c.optInt("r", 0),
                                    col = c.optInt("c", 0),
                                    text = c.optString("v", ""),
                                    styleIndex = c.optInt("s", 0),
                                    isNumeric = c.optBoolean("n", false),
                                    fgOverrideHex = c.optString("fg").takeIf { it.isNotEmpty() },
                                    hyperlink = c.optString("link").takeIf { it.isNotEmpty() },
                                    hyperlinkExternal = c.optBoolean("linkExt", false)
                                )
                            )
                        }
                    }
                }

                val imgsArr = obj.optJSONArray("images")
                val images = buildList {
                    if (imgsArr != null) {
                        for (i in 0 until imgsArr.length()) {
                            val im = imgsArr.optJSONObject(i) ?: continue
                            val path = im.optString("path", "")
                            if (path.isNotEmpty()) {
                                add(
                                    GridImageOverlay(
                                        col = im.optInt("col", 0),
                                        row = im.optInt("row", 0),
                                        dxPt = im.optDouble("dx", 0.0).toFloat(),
                                        dyPt = im.optDouble("dy", 0.0).toFloat(),
                                        widthPt = im.optDouble("w", 1.0).toFloat(),
                                        heightPt = im.optDouble("h", 1.0).toFloat(),
                                        imagePath = path
                                    )
                                )
                            }
                        }
                    }
                }

                add(
                    GridSheetModel(
                        name = obj.optString("name", "Sheet ${s + 1}"),
                        rowCount = obj.optInt("rowCount", rowHeights.size),
                        colCount = obj.optInt("colCount", colWidths.size),
                        totalRows = obj.optInt("totalRows", rowHeights.size),
                        totalCols = obj.optInt("totalCols", colWidths.size),
                        truncated = obj.optBoolean("truncated", false),
                        showGridlines = obj.optBoolean("showGridlines", true),
                        showHeadings = obj.optBoolean("showHeadings", true),
                        defaultColWidth = obj.optDouble("defaultColWidth", 64.0).toFloat(),
                        defaultRowHeight = obj.optDouble("defaultRowHeight", 20.0).toFloat(),
                        freezeRows = obj.optInt("freezeRows", 0),
                        freezeCols = obj.optInt("freezeCols", 0),
                        colWidths = colWidths,
                        rowHeights = rowHeights,
                        customRows = customRows,
                        merges = merges,
                        styles = styles,
                        cells = cells,
                        images = images
                    )
                )
            }
        }
        Result.success(sheets)
    }
}
