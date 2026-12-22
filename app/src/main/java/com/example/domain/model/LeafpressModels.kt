package com.example.domain.model

import java.util.UUID

enum class DocumentType {
    PDF,
    DOC,
    DOCX,
    RTF,
    ODT,
    XLSX,
    XLS,
    XLSB,
    ODS,
    CSV,
    TSV,
    PPTX,
    PPT,
    POTX,
    PPSX,
    EPUB,
    MARKDOWN,
    HTML,
    TEXT
}

val DocumentType.isWordFamily: Boolean
    get() = this == DocumentType.DOC ||
        this == DocumentType.DOCX ||
        this == DocumentType.RTF ||
        this == DocumentType.ODT

val DocumentType.isSpreadsheetFamily: Boolean
    get() = this == DocumentType.XLSX ||
        this == DocumentType.XLS ||
        this == DocumentType.XLSB ||
        this == DocumentType.ODS ||
        this == DocumentType.CSV ||
        this == DocumentType.TSV

val DocumentType.isPresentationFamily: Boolean
    get() = this == DocumentType.PPTX ||
        this == DocumentType.PPT ||
        this == DocumentType.POTX ||
        this == DocumentType.PPSX

enum class RecentFilter(val label: String) {
    ALL("All"),
    PDF("PDF"),
    EPUB("EPUB"),
    DOCX("Word"),
    SPREADSHEET("Sheets"),
    PRESENTATION("Slides"),
    MARKDOWN("Markdown"),
    HTML("HTML"),
    TEXT("Text")
}

enum class ReaderPaperTheme(val label: String) {
    LIGHT("Light"),
    SEPIA("Warm Sepia"),
    DARK("Dark"),
    PURE_BLACK("Pure Black")
}

enum class ReaderFontFamily(val label: String) {
    SERIF("Serif"),
    SANS("Sans")
}

enum class TxtFontFamily(val label: String) {
    SANS("Sans"),
    SERIF("Serif"),
    MONOSPACE("Mono")
}

data class ReaderComfortSettings(
    val paperTheme: ReaderPaperTheme = ReaderPaperTheme.LIGHT,
    val brightness: Float = -1f, // -1f = follow system brightness, 0.05f..1.0f = manual override
    val fontSizeSp: Float = 18f,
    val lineHeightMultiplier: Float = 1.65f,
    val epubFontFamily: ReaderFontFamily = ReaderFontFamily.SERIF,
    val txtFontSizeSp: Float = 16f,
    val txtLineHeightMultiplier: Float = 1.55f,
    val txtFontFamily: TxtFontFamily = TxtFontFamily.SANS,
    val htmlApplyLeafpressTheme: Boolean = true
)

data class RecentDocument(
    val id: String,
    val uriString: String,
    val localFilePath: String?,
    val displayName: String,
    val type: DocumentType,
    val pageCount: Int,
    val sizeBytes: Long,
    val lastOpenedMillis: Long,
    val lastPageIndex: Int = 0,
    val scrollFraction: Float = 0f,
    val author: String? = null,
    val coverImagePath: String? = null,
    val lastChapterTitle: String? = null,
    val isFavorite: Boolean = false,
    val isDemo: Boolean = false
) {
    private val isOnEpubCover: Boolean
        get() = type == DocumentType.EPUB &&
            (lastChapterTitle.equals("Cover", ignoreCase = true) ||
                (lastPageIndex == 0 && !coverImagePath.isNullOrBlank()))

    val readingProgress: Float
        get() {
            if (isOnEpubCover) return 0f
            val totalUnits = pageCount.coerceAtLeast(1)
            if (type == DocumentType.EPUB) {
                val chapterIdxZeroBased = if (!coverImagePath.isNullOrBlank()) {
                    (lastPageIndex - 1).coerceIn(0, totalUnits - 1)
                } else {
                    lastPageIndex.coerceIn(0, totalUnits - 1)
                }
                val frac = (chapterIdxZeroBased + scrollFraction.coerceIn(0f, 1f)) / totalUnits.toFloat()
                return (if (chapterIdxZeroBased == 0 && scrollFraction <= 0.02f) 1f / totalUnits.toFloat() else frac)
                    .coerceIn(0.04f, 1f)
            }
            if (totalUnits <= 1) {
                return scrollFraction.coerceIn(0.05f, 1f)
            }
            val discreteFallback = (lastPageIndex + 1).toFloat() / totalUnits.toFloat()
            return discreteFallback.coerceIn(0.04f, 1f)
        }

    val readingProgressPercent: Int
        get() = if (isOnEpubCover) 0 else (readingProgress * 100f).toInt().coerceIn(1, 100)

    val progressSummary: String
        get() = when (type) {
            DocumentType.PDF -> "Page ${(lastPageIndex + 1).coerceIn(1, pageCount.coerceAtLeast(1))} of ${pageCount.coerceAtLeast(1)} • ${readingProgressPercent}%"
            DocumentType.EPUB -> {
                if (isOnEpubCover) {
                    "Cover"
                } else {
                    val totalChapters = pageCount.coerceAtLeast(1)
                    val chapterNum = if (!coverImagePath.isNullOrBlank()) {
                        lastPageIndex.coerceIn(1, totalChapters)
                    } else {
                        (lastPageIndex + 1).coerceIn(1, totalChapters)
                    }
                    "Chapter $chapterNum of $totalChapters • ${readingProgressPercent}%"
                }
            }
            else -> "${readingProgressPercent}% read"
        }

    /** Compact single-line progress label for 2-column book grid cards (e.g., "P. 1/3 · 33%"). */
    val compactProgressSummary: String
        get() = when (type) {
            DocumentType.PDF -> {
                val total = pageCount.coerceAtLeast(1)
                val current = (lastPageIndex + 1).coerceIn(1, total)
                "P. $current/$total · ${readingProgressPercent}%"
            }
            DocumentType.EPUB -> {
                if (isOnEpubCover) {
                    "Cover"
                } else {
                    val totalChapters = pageCount.coerceAtLeast(1)
                    val chapterNum = if (!coverImagePath.isNullOrBlank()) {
                        lastPageIndex.coerceIn(1, totalChapters)
                    } else {
                        (lastPageIndex + 1).coerceIn(1, totalChapters)
                    }
                    "Ch. $chapterNum/$totalChapters · ${readingProgressPercent}%"
                }
            }
            else -> "${readingProgressPercent}% read"
        }
}

data class BookBookmark(
    val id: String = UUID.randomUUID().toString(),
    val documentUri: String,
    val unitIndex: Int, // pageIndex for PDF, chapterIndex for EPUB
    val scrollFraction: Float = 0f,
    val label: String,
    val createdAtMillis: Long = System.currentTimeMillis()
)

data class BookNoteHighlight(
    val id: String = UUID.randomUUID().toString(),
    val documentUri: String,
    val unitIndex: Int,
    val quotedText: String,
    val noteText: String,
    val colorArgb: Long = 0xFFFFE066L,
    val createdAtMillis: Long = System.currentTimeMillis()
)

enum class AnnotationTool {
    NONE,
    INK,
    HIGHLIGHT,
    TEXT
}

data class NormalizedPoint(
    val x: Float,
    val y: Float
)

data class StrokeAnnotation(
    val id: String = UUID.randomUUID().toString(),
    val pageIndex: Int,
    val points: List<NormalizedPoint>,
    val colorArgb: Long,
    val strokeWidthFraction: Float,
    val isHighlighter: Boolean
)

data class TextNoteAnnotation(
    val id: String = UUID.randomUUID().toString(),
    val pageIndex: Int,
    val x: Float,
    val y: Float,
    val text: String,
    val colorArgb: Long,
    val fontSizeFraction: Float = 0.024f
)

data class DocumentAnnotations(
    val strokes: List<StrokeAnnotation> = emptyList(),
    val textNotes: List<TextNoteAnnotation> = emptyList()
) {
    val isEmpty: Boolean
        get() = strokes.isEmpty() && textNotes.isEmpty()
}

data class OrganizerPageItem(
    val id: String = UUID.randomUUID().toString(),
    val originalPageIndex: Int,
    val rotationDegrees: Int = 0,
    val isSelected: Boolean = false
)

data class NormalizedCropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f
) {
    val width: Float get() = (right - left).coerceAtLeast(0.05f)
    val height: Float get() = (bottom - top).coerceAtLeast(0.05f)
    val isFullPage: Boolean
        get() = left <= 0.002f && top <= 0.002f && right >= 0.998f && bottom >= 0.998f
}

enum class CropScope {
    CURRENT_PAGE,
    ALL_PAGES,
    ODD_PAGES,
    EVEN_PAGES
}

enum class CropPreset {
    AUTO_TRIM,
    FULL_PAGE,
    TRIM_6_PERCENT,
    RATIO_4_3,
    RATIO_16_9
}

enum class SplitMode {
    CUSTOM_RANGES,
    EVERY_N_PAGES,
    INDIVIDUAL_PAGES
}

enum class CombinePageSize {
    FIT_TO_IMAGE,
    A4,
    LETTER
}

data class CombineSourceItem(
    val id: String = UUID.randomUUID().toString(),
    val uriString: String,
    val displayName: String,
    val isPdf: Boolean,
    val pageCount: Int = 1
)

data class MergeSourceItem(
    val id: String = UUID.randomUUID().toString(),
    val uriString: String,
    val displayName: String,
    val pageCount: Int = 0,
    val sizeBytes: Long = 0L
)
