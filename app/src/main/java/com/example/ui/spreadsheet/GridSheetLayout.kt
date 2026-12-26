package com.example.ui.spreadsheet

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.leafpress.app.engine.GridCellData
import com.leafpress.app.engine.GridCellStyle
import com.leafpress.app.engine.GridMergeSpan
import com.leafpress.app.engine.GridSheetModel
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal fun cellKey(row: Int, col: Int): Long =
    (row.toLong() shl 32) or (col.toLong() and 0xFFFFFFFFL)

internal data class InternalCellJump(
    val sheetIndex: Int,
    val row: Int,
    val col: Int
)

internal class PreparedGridSheet(
    val model: GridSheetModel,
    val colLeft: FloatArray,
    val rowTop: FloatArray,
    val cellsByKey: HashMap<Long, GridCellData>,
    val mergesByCellKey: HashMap<Long, GridMergeSpan>,
    val totalWidthPt: Float,
    val totalHeightPt: Float,
    val freezeWidthPt: Float,
    val freezeHeightPt: Float,
    val searchOrderCells: List<GridCellData>
) {
    val rowCount: Int get() = model.rowCount
    val colCount: Int get() = model.colCount

    fun cellAt(row: Int, col: Int): GridCellData? = cellsByKey[cellKey(row, col)]

    fun mergeAt(row: Int, col: Int): GridMergeSpan? = mergesByCellKey[cellKey(row, col)]

    fun resolveAnchor(row: Int, col: Int): Pair<Int, Int> {
        val m = mergeAt(row, col) ?: return row to col
        return m.startRow to m.startCol
    }

    fun isHiddenMergedSlave(row: Int, col: Int): Boolean {
        val m = mergeAt(row, col) ?: return false
        return row != m.startRow || col != m.startCol
    }

    fun styleFor(cell: GridCellData?): GridCellStyle {
        if (cell == null || model.styles.isEmpty()) return DEFAULT_CELL_STYLE
        return model.styles.getOrNull(cell.styleIndex) ?: DEFAULT_CELL_STYLE
    }

    fun colWidthPt(col: Int): Float {
        if (col !in 0 until colCount) return model.defaultColWidth
        return (colLeft[col + 1] - colLeft[col]).coerceAtLeast(0f)
    }

    fun rowHeightPt(row: Int): Float {
        if (row !in 0 until rowCount) return model.defaultRowHeight
        return (rowTop[row + 1] - rowTop[row]).coerceAtLeast(0f)
    }

    fun spanRightPt(startCol: Int, endCol: Int): Float =
        colLeft[(endCol + 1).coerceIn(0, colLeft.lastIndex)]

    fun spanBottomPt(startRow: Int, endRow: Int): Float =
        rowTop[(endRow + 1).coerceIn(0, rowTop.lastIndex)]

    fun cellRangeLabel(row: Int, col: Int): String {
        val m = mergeAt(row, col)
        return if (m != null && (m.startRow != m.endRow || m.startCol != m.endCol)) {
            "${excelColumnLabel(m.startCol)}${m.startRow + 1}:${excelColumnLabel(m.endCol)}${m.endRow + 1}"
        } else {
            "${excelColumnLabel(col)}${row + 1}"
        }
    }

    fun isCellTrulyEmpty(row: Int, col: Int): Boolean {
        if (isHiddenMergedSlave(row, col)) return false
        val c = cellAt(row, col) ?: return true
        if (c.text.isNotEmpty()) return false
        val st = styleFor(c)
        return st.bgHex == null
    }
}

private val DEFAULT_CELL_STYLE = GridCellStyle()

/**
 * Builds sparse lookup maps, merge maps, cumulative column offsets, and auto-fitted row heights
 * using [StaticLayout] so wrapped and multiline cells are never clipped to a single line.
 */
internal fun prepareGridSheet(model: GridSheetModel): PreparedGridSheet {
    val colCount = max(0, model.colCount)
    val rowCount = max(0, model.rowCount)

    val colLeft = FloatArray(colCount + 1)
    for (c in 0 until colCount) {
        val rawW = model.colWidths.getOrNull(c) ?: model.defaultColWidth
        val w = if (rawW <= 0f) 0f else rawW.coerceIn(8f, 1200f)
        colLeft[c + 1] = colLeft[c] + w
    }

    val cellsByKey = HashMap<Long, GridCellData>(model.cells.size * 2 + 16)
    for (cell in model.cells) {
        if (cell.row in 0 until rowCount && cell.col in 0 until colCount) {
            cellsByKey[cellKey(cell.row, cell.col)] = cell
        }
    }

    val mergesByCellKey = HashMap<Long, GridMergeSpan>(model.merges.size * 4 + 16)
    for (m in model.merges) {
        val sr = m.startRow.coerceIn(0, max(0, rowCount - 1))
        val er = m.endRow.coerceIn(sr, max(0, rowCount - 1))
        val sc = m.startCol.coerceIn(0, max(0, colCount - 1))
        val ec = m.endCol.coerceIn(sc, max(0, colCount - 1))
        if (rowCount == 0 || colCount == 0) continue
        val clamped = GridMergeSpan(sr, sc, er, ec)
        for (r in sr..er) {
            for (c in sc..ec) {
                mergesByCellKey[cellKey(r, c)] = clamped
            }
        }
    }

    val effectiveRowHeights = FloatArray(rowCount) { r ->
        val rawH = model.rowHeights.getOrNull(r) ?: model.defaultRowHeight
        if (rawH <= 0f) 0f else rawH.coerceIn(10f, 1200f)
    }

    // Measure wrapped & newline cells with StaticLayout to expand rows when needed
    val measurePaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG)
    val horizontalPadPt = 4f
    val verticalPadPt = 4f
    for (cell in model.cells) {
        val r = cell.row
        val c = cell.col
        if (r !in 0 until rowCount || c !in 0 until colCount) continue
        if (effectiveRowHeights[r] <= 0f) continue
        val text = cell.text
        if (text.isEmpty()) continue

        val style = model.styles.getOrNull(cell.styleIndex) ?: DEFAULT_CELL_STYLE
        val hasNewline = text.indexOf('\n') >= 0
        if (!style.wrap && !hasNewline) continue

        val isCustom = model.customRows.getOrNull(r) == true
        if (isCustom && !hasNewline) continue

        val merge = mergesByCellKey[cellKey(r, c)]
        if (merge != null && (merge.startRow != r || merge.startCol != c)) continue

        val spanEndCol = merge?.endCol ?: c
        val spanWidthPt = (colLeft[(spanEndCol + 1).coerceIn(0, colCount)] - colLeft[c]).coerceAtLeast(16f)
        val availableWidth = max(10, (spanWidthPt - horizontalPadPt * 2f).roundToInt())

        val fontSize = style.fontSizePt.coerceIn(7f, 40f)
        measurePaint.textSize = fontSize
        measurePaint.typeface = typefaceForStyle(style)

        val measuredHeight = runCatching {
            StaticLayout.Builder
                .obtain(text, 0, text.length, measurePaint, availableWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .build()
                .height
                .toFloat()
        }.getOrElse {
            val lineCount = text.count { it == '\n' } + 1
            lineCount * fontSize * 1.3f
        }

        val neededTotalPt = (measuredHeight + verticalPadPt * 2f).coerceAtMost(800f)
        if (merge != null && merge.endRow > merge.startRow) {
            val currentSpanH = (merge.startRow..merge.endRow).sumOf { effectiveRowHeights[it].toDouble() }.toFloat()
            if (neededTotalPt > currentSpanH && (!isCustom || hasNewline)) {
                val deficit = neededTotalPt - currentSpanH
                val lastRow = merge.endRow
                if (effectiveRowHeights[lastRow] > 0f) {
                    effectiveRowHeights[lastRow] += deficit
                }
            }
        } else if (neededTotalPt > effectiveRowHeights[r]) {
            effectiveRowHeights[r] = neededTotalPt
        }
    }

    val rowTop = FloatArray(rowCount + 1)
    for (r in 0 until rowCount) {
        rowTop[r + 1] = rowTop[r] + effectiveRowHeights[r]
    }

    val freezeRows = model.freezeRows.coerceIn(0, rowCount)
    val freezeCols = model.freezeCols.coerceIn(0, colCount)

    val sortedCells = model.cells
        .filter { it.row in 0 until rowCount && it.col in 0 until colCount && it.text.isNotEmpty() }
        .sortedWith(compareBy({ it.row }, { it.col }))

    return PreparedGridSheet(
        model = model,
        colLeft = colLeft,
        rowTop = rowTop,
        cellsByKey = cellsByKey,
        mergesByCellKey = mergesByCellKey,
        totalWidthPt = colLeft[colCount],
        totalHeightPt = rowTop[rowCount],
        freezeWidthPt = colLeft[freezeCols],
        freezeHeightPt = rowTop[freezeRows],
        searchOrderCells = sortedCells
    )
}

internal fun typefaceForStyle(style: GridCellStyle): Typeface {
    val flags = when {
        style.bold && style.italic -> Typeface.BOLD_ITALIC
        style.bold -> Typeface.BOLD
        style.italic -> Typeface.ITALIC
        else -> Typeface.NORMAL
    }
    return Typeface.create(Typeface.DEFAULT, flags)
}

/**
 * Binary search returning the largest index `i` such that `offsets[i] <= value`,
 * clamped to `0..(offsets.size - 2)`.
 */
internal fun findFirstVisibleIndex(offsets: FloatArray, value: Float): Int {
    val maxIdx = offsets.size - 2
    if (maxIdx < 0) return 0
    if (value <= offsets[0]) return 0
    if (value >= offsets[maxIdx]) return maxIdx

    var low = 0
    var high = maxIdx
    while (low <= high) {
        val mid = (low + high) ushr 1
        val midStart = offsets[mid]
        val midEnd = offsets[mid + 1]
        when {
            value < midStart -> high = mid - 1
            value >= midEnd -> low = mid + 1
            else -> return mid
        }
    }
    return low.coerceIn(0, maxIdx)
}

/**
 * Parses internal spreadsheet links like `Sheet2!A1`, `'Q4 Summary'!$B$12`, `#Sheet1!C4`, or `D10`.
 */
internal fun parseInternalCellJump(
    rawLink: String,
    activeSheetIndex: Int,
    sheets: List<GridSheetModel>
): InternalCellJump? {
    val cleaned = rawLink.trim().removePrefix("#").trim()
    if (cleaned.isEmpty()) return null

    val bangIdx = cleaned.lastIndexOf('!')
    val sheetIdx: Int
    val cellPart: String
    if (bangIdx >= 0) {
        val rawSheetName = cleaned.substring(0, bangIdx).trim()
            .removeSurrounding("'")
            .replace("''", "'")
        sheetIdx = sheets.indexOfFirst { it.name.equals(rawSheetName, ignoreCase = true) }
        if (sheetIdx < 0) return null
        cellPart = cleaned.substring(bangIdx + 1).trim()
    } else {
        sheetIdx = activeSheetIndex.coerceIn(0, (sheets.size - 1).coerceAtLeast(0))
        cellPart = cleaned
    }

    val firstRef = cellPart.substringBefore(':').replace("$", "").trim()
    val match = Regex("^([A-Za-z]{1,3})(\\d{1,7})$").matchEntire(firstRef) ?: return null
    val col = excelColumnIndexFromLabel(match.groupValues[1])
    val row = match.groupValues[2].toIntOrNull()?.minus(1) ?: return null
    if (row < 0 || col < 0) return null
    return InternalCellJump(sheetIndex = sheetIdx, row = row, col = col)
}

internal fun excelColumnIndexFromLabel(label: String): Int {
    var result = 0
    for (ch in label.uppercase(Locale.US)) {
        if (ch !in 'A'..'Z') return -1
        result = result * 26 + (ch - 'A' + 1)
    }
    return result - 1
}

internal fun parseHexColorOrNull(hex: String?): Int? {
    val raw = hex?.trim()?.removePrefix("#") ?: return null
    if (raw.isEmpty()) return null
    val expanded = when (raw.length) {
        3 -> buildString {
            raw.forEach { ch -> append(ch).append(ch) }
        }
        6 -> raw
        8 -> raw
        else -> return null
    }
    return runCatching {
        Color.parseColor("#$expanded")
    }.getOrNull()
}

internal fun colorLuminance(argb: Int): Float {
    val r = Color.red(argb) / 255f
    val g = Color.green(argb) / 255f
    val b = Color.blue(argb) / 255f
    return 0.299f * r + 0.587f * g + 0.114f * b
}

internal fun resolveCellBackgroundColor(style: GridCellStyle, adaptiveDark: Boolean): Int? {
    val explicit = parseHexColorOrNull(style.bgHex)
    if (explicit != null) {
        if (Color.alpha(explicit) == 0) return null
        return explicit
    }
    return null
}

internal fun resolveCellTextColor(
    style: GridCellStyle,
    fgOverrideHex: String?,
    hasLink: Boolean,
    effectiveBgArgb: Int,
    adaptiveDark: Boolean
): Int {
    val explicit = parseHexColorOrNull(fgOverrideHex) ?: parseHexColorOrNull(style.fgHex)
    val bgLuma = colorLuminance(effectiveBgArgb)
    val bgIsDark = bgLuma < 0.48f

    if (hasLink && explicit == null) {
        return if (bgIsDark) Color.rgb(122, 183, 255) else Color.rgb(18, 92, 196)
    }

    if (explicit != null) {
        val fgLuma = colorLuminance(explicit)
        // Ensure legibility in Adaptive Dark mode when cell has no explicit background
        if (adaptiveDark && parseHexColorOrNull(style.bgHex) == null && fgLuma < 0.35f) {
            return Color.rgb(232, 237, 242)
        }
        // Guard against unreadable ink on explicit fills
        if (kotlin.math.abs(fgLuma - bgLuma) < 0.18f) {
            return if (bgIsDark) Color.rgb(240, 244, 248) else Color.rgb(24, 28, 34)
        }
        return explicit
    }

    return if (bgIsDark) Color.rgb(232, 237, 242) else Color.rgb(0x1A, 0x1D, 0x21)
}

internal fun decodeSampledImageSafe(path: String, maxDimPx: Int = 1280): Bitmap? {
    val file = File(path)
    if (!file.exists() || file.length() == 0L) return null
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return@runCatching null
        var sample = 1
        while (max(w / sample, h / sample) > maxDimPx) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeFile(file.absolutePath, opts)
    }.getOrNull()
}
