package com.example.ui.tools

import android.content.Context
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.max

/**
 * Persisted offline signature or initials stored inside `context.filesDir/signatures/signatures.json`.
 * For drawn signatures, [strokes] are normalized `0f..1f` points relative to the tight bounding box
 * of the drawing so they scale cleanly at any aspect ratio on any PDF page.
 */
data class SavedSignature(
    val id: String = UUID.randomUUID().toString(),
    val label: String = "Signature",
    val isTyped: Boolean = false,
    val typedText: String = "",
    val colorHex: String = "#111827",
    val strokeWidthPt: Float = 2.5f,
    val aspectRatio: Float = 2.8f,
    val strokes: List<List<Offset>> = emptyList()
)

data class SignatureInkSwatch(
    val label: String,
    val hex: String,
    val colorArgb: Long
)

val SIGNATURE_INK_SWATCHES = listOf(
    SignatureInkSwatch("Black", "#111827", 0xFF111827),
    SignatureInkSwatch("Blue", "#1D4ED8", 0xFF1D4ED8),
    SignatureInkSwatch("Forest Green", "#14532D", 0xFF14532D),
    SignatureInkSwatch("Red", "#B91C1C", 0xFFB91C1C)
)

object SignatureStore {

    private const val DIR_NAME = "signatures"
    private const val FILE_NAME = "signatures.json"

    private fun storeFile(context: Context): File {
        val dir = File(context.filesDir, DIR_NAME).apply { mkdirs() }
        return File(dir, FILE_NAME)
    }

    suspend fun loadSignatures(context: Context): List<SavedSignature> = withContext(Dispatchers.IO) {
        val file = storeFile(context)
        if (!file.exists() || file.length() == 0L) return@withContext emptyList()
        runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").ifBlank { UUID.randomUUID().toString() }
                    val label = obj.optString("label", "Signature").ifBlank { "Signature" }
                    val isTyped = obj.optBoolean("isTyped", false)
                    val typedText = obj.optString("typedText", "")
                    val colorHex = obj.optString("colorHex", "#111827").ifBlank { "#111827" }
                    val strokeWidthPt = obj.optDouble("strokeWidthPt", 2.5).toFloat().coerceIn(0.8f, 10f)
                    val aspectRatio = obj.optDouble("aspectRatio", 2.8).toFloat().coerceIn(0.35f, 8f)
                    val strokesJson = obj.optJSONArray("strokes") ?: JSONArray()
                    val strokes = mutableListOf<List<Offset>>()
                    for (s in 0 until strokesJson.length()) {
                        val ptsJson = strokesJson.optJSONArray(s) ?: continue
                        val pts = mutableListOf<Offset>()
                        for (p in 0 until ptsJson.length()) {
                            val pt = ptsJson.optJSONArray(p) ?: continue
                            if (pt.length() >= 2) {
                                pts.add(
                                    Offset(
                                        x = pt.optDouble(0, 0.0).toFloat().coerceIn(0f, 1f),
                                        y = pt.optDouble(1, 0.0).toFloat().coerceIn(0f, 1f)
                                    )
                                )
                            }
                        }
                        if (pts.isNotEmpty()) strokes.add(pts)
                    }
                    add(
                        SavedSignature(
                            id = id,
                            label = label,
                            isTyped = isTyped,
                            typedText = typedText,
                            colorHex = colorHex,
                            strokeWidthPt = strokeWidthPt,
                            aspectRatio = aspectRatio,
                            strokes = strokes
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun saveSignature(context: Context, signature: SavedSignature): List<SavedSignature> =
        withContext(Dispatchers.IO) {
            val existing = loadSignatures(context).toMutableList()
            existing.removeAll { it.id == signature.id }
            existing.add(0, signature)
            writeAll(context, existing)
            existing
        }

    suspend fun deleteSignature(context: Context, id: String): List<SavedSignature> =
        withContext(Dispatchers.IO) {
            val existing = loadSignatures(context).filterNot { it.id == id }
            writeAll(context, existing)
            existing
        }

    private fun writeAll(context: Context, list: List<SavedSignature>) {
        val arr = JSONArray()
        for (sig in list) {
            val strokesArr = JSONArray()
            for (stroke in sig.strokes) {
                val ptsArr = JSONArray()
                for (pt in stroke) {
                    ptsArr.put(JSONArray().apply {
                        put(pt.x.toDouble())
                        put(pt.y.toDouble())
                    })
                }
                strokesArr.put(ptsArr)
            }
            arr.put(JSONObject().apply {
                put("id", sig.id)
                put("label", sig.label)
                put("isTyped", sig.isTyped)
                put("typedText", sig.typedText)
                put("colorHex", sig.colorHex)
                put("strokeWidthPt", sig.strokeWidthPt.toDouble())
                put("aspectRatio", sig.aspectRatio.toDouble())
                put("strokes", strokesArr)
            })
        }
        val file = storeFile(context)
        val tmp = File(file.parentFile, "$FILE_NAME.tmp")
        tmp.writeText(arr.toString(), Charsets.UTF_8)
        if (file.exists()) file.delete()
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    /**
     * Normalizes raw canvas strokes to `0f..1f` relative to their tight bounding box with small padding.
     * Returns `(normalizedStrokes, aspectRatio)` where `aspectRatio = width / height`.
     */
    fun normalizeDrawingStrokes(
        rawStrokes: List<List<Offset>>,
        paddingFraction: Float = 0.06f
    ): Pair<List<List<Offset>>, Float> {
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (stroke in rawStrokes) {
            for (pt in stroke) {
                if (pt.x < minX) minX = pt.x
                if (pt.x > maxX) maxX = pt.x
                if (pt.y < minY) minY = pt.y
                if (pt.y > maxY) maxY = pt.y
            }
        }
        if (!minX.isFinite() || !minY.isFinite()) {
            return emptyList<List<Offset>>() to 2.8f
        }
        val rawW = max(maxX - minX, 12f)
        val rawH = max(maxY - minY, 12f)
        val padX = rawW * paddingFraction
        val padY = rawH * paddingFraction
        val boxW = rawW + padX * 2f
        val boxH = rawH + padY * 2f
        val originX = minX - padX
        val originY = minY - padY

        val normalized = rawStrokes.mapNotNull { stroke ->
            if (stroke.isEmpty()) null
            else stroke.map { pt ->
                Offset(
                    x = ((pt.x - originX) / boxW).coerceIn(0f, 1f),
                    y = ((pt.y - originY) / boxH).coerceIn(0f, 1f)
                )
            }
        }
        val aspect = (boxW / boxH).coerceIn(0.4f, 6.0f)
        return normalized to aspect
    }
}
