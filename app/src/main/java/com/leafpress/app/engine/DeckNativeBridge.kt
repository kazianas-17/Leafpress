package com.leafpress.app.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

sealed class DeckLinkTarget {
    data class Uri(val url: String) : DeckLinkTarget()
    data class GoToSlide(val slideIndex: Int) : DeckLinkTarget()
}

data class DeckSlideLink(
    val x1: Float, // normalized 0f..1f
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val target: DeckLinkTarget
)

data class DeckMetadata(
    val slideCount: Int,
    val widthPt: Float,
    val heightPt: Float,
    val hiddenSlides: List<Boolean>
)

data class RenderedDeckSlide(
    val pngFile: File,
    val widthPx: Int,
    val heightPx: Int,
    val links: List<DeckSlideLink>
)

object DeckNativeBridge {

    val isAvailable: Boolean = try {
        System.loadLibrary("leafpress_deck")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    @JvmStatic
    private external fun nativeOpenDeck(inputPath: String, fontDir: String): String

    @JvmStatic
    private external fun nativeRenderSlide(
        inputPath: String,
        slideIndex: Int,
        targetWidthPx: Int,
        outputPngPath: String,
        fontDir: String
    ): String

    @JvmStatic
    private external fun nativeCloseDeck()

    suspend fun openDeck(inputFile: File, fontDir: File): Result<DeckMetadata> =
        withContext(Dispatchers.IO) {
            if (!isAvailable) {
                return@withContext Result.failure(IllegalStateException("Native presentation engine is not bundled in this build."))
            }
            val raw = nativeOpenDeck(inputFile.absolutePath, fontDir.absolutePath)
            val root = runCatching { JSONObject(raw) }.getOrNull()
                ?: return@withContext Result.failure(RuntimeException("Invalid presentation metadata response."))
            if (!root.optBoolean("ok", false)) {
                return@withContext Result.failure(RuntimeException(root.optString("error", "Failed to open presentation.")))
            }
            val hiddenArr = root.optJSONArray("hiddenSlides")
            val hidden = buildList {
                if (hiddenArr != null) {
                    for (i in 0 until hiddenArr.length()) add(hiddenArr.optBoolean(i, false))
                }
            }
            Result.success(
                DeckMetadata(
                    slideCount = root.optInt("slideCount", 0),
                    widthPt = root.optDouble("widthPt", 960.0).toFloat().coerceAtLeast(1f),
                    heightPt = root.optDouble("heightPt", 540.0).toFloat().coerceAtLeast(1f),
                    hiddenSlides = hidden
                )
            )
        }

    suspend fun renderSlide(
        inputFile: File,
        slideIndex: Int,
        targetWidthPx: Int,
        outputPngFile: File,
        fontDir: File
    ): Result<RenderedDeckSlide> = withContext(Dispatchers.IO) {
        if (!isAvailable) {
            return@withContext Result.failure(IllegalStateException("Native presentation engine is not bundled in this build."))
        }
        outputPngFile.parentFile?.mkdirs()
        val raw = nativeRenderSlide(
            inputFile.absolutePath,
            slideIndex,
            targetWidthPx,
            outputPngFile.absolutePath,
            fontDir.absolutePath
        )
        val root = runCatching { JSONObject(raw) }.getOrNull()
            ?: return@withContext Result.failure(RuntimeException("Invalid slide render response."))
        if (!root.optBoolean("ok", false)) {
            return@withContext Result.failure(RuntimeException(root.optString("error", "Failed to render slide.")))
        }
        val linksArr = root.optJSONArray("links")
        val links = buildList {
            if (linksArr != null) {
                for (i in 0 until linksArr.length()) {
                    val obj = linksArr.optJSONObject(i) ?: continue
                    val target = when (obj.optString("type")) {
                        "uri" -> obj.optString("url").trim().takeIf { it.isNotEmpty() }?.let { DeckLinkTarget.Uri(it) }
                        "slide" -> obj.optInt("slide", -1).takeIf { it >= 0 }?.let { DeckLinkTarget.GoToSlide(it) }
                        else -> null
                    } ?: continue
                    add(
                        DeckSlideLink(
                            x1 = obj.optDouble("x1", 0.0).toFloat(),
                            y1 = obj.optDouble("y1", 0.0).toFloat(),
                            x2 = obj.optDouble("x2", 0.0).toFloat(),
                            y2 = obj.optDouble("y2", 0.0).toFloat(),
                            target = target
                        )
                    )
                }
            }
        }
        Result.success(
            RenderedDeckSlide(
                pngFile = outputPngFile,
                widthPx = root.optInt("width", targetWidthPx),
                heightPx = root.optInt("height", 1),
                links = links
            )
        )
    }

    fun closeDeck() {
        if (isAvailable) {
            runCatching { nativeCloseDeck() }
        }
    }
}
