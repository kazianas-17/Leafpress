package com.example.domain.model

import java.util.UUID

enum class DocumentType {
    PDF,
    DOCX
}

enum class RecentFilter {
    ALL,
    PDF,
    DOCX
}

data class RecentDocument(
    val id: String,
    val uriString: String,
    val localFilePath: String?,
    val displayName: String,
    val type: DocumentType,
    val pageCount: Int,
    val sizeBytes: Long,
    val lastOpenedMillis: Long,
    val isDemo: Boolean = false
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
