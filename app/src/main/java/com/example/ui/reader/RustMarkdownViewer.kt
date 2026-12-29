package com.example.ui.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leafpress.app.engine.WordNativeBridge
import kotlinx.coroutines.delay

private const val RUST_MD_INLINE_CODE_TAG = "rust_md_inline_code"

/**
 * Returns the ordered indices of blocks whose visible text contains [query] (case-insensitive).
 */
internal fun findRustMarkdownMatchBlockIndices(
    blocks: List<WordNativeBridge.MdBlock>,
    query: String
): List<Int> {
    val needle = query.trim()
    if (needle.isEmpty()) return emptyList()
    val matches = mutableListOf<Int>()
    blocks.forEachIndexed { idx, block ->
        val hit = when (block) {
            is WordNativeBridge.MdBlock.Heading -> block.spans.joinToString("") { it.text }.contains(needle, ignoreCase = true)
            is WordNativeBridge.MdBlock.Paragraph -> block.spans.joinToString("") { it.text }.contains(needle, ignoreCase = true)
            is WordNativeBridge.MdBlock.Code -> block.text.contains(needle, ignoreCase = true) || block.lang.contains(needle, ignoreCase = true)
            is WordNativeBridge.MdBlock.Quote -> block.spans.joinToString("") { it.text }.contains(needle, ignoreCase = true)
            is WordNativeBridge.MdBlock.ListItem -> block.spans.joinToString("") { it.text }.contains(needle, ignoreCase = true)
            is WordNativeBridge.MdBlock.Table -> {
                block.headers.any { cell -> cell.joinToString("") { it.text }.contains(needle, ignoreCase = true) } ||
                    block.rows.any { row ->
                        row.any { cell -> cell.joinToString("") { it.text }.contains(needle, ignoreCase = true) }
                    }
            }
            WordNativeBridge.MdBlock.Rule -> false
        }
        if (hit) matches.add(idx)
    }
    return matches
}

/**
 * Native Compose renderer for GitHub-Flavored Markdown parsed by the Rust `pulldown-cmark` engine
 * via [WordNativeBridge.parseMarkdownFile].
 */
@Composable
fun RustMarkdownViewer(
    blocks: List<WordNativeBridge.MdBlock>,
    listState: LazyListState,
    fontScale: Float,
    searchQuery: String,
    activeMatchBlockIndex: Int?,
    topContentPadding: Dp,
    onExternalUrlClick: (String) -> Unit,
    onToggleChrome: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.surface.luminance() < 0.5f
    val primaryColor = colorScheme.primary

    val inlineCodeBg = if (isDark) Color(0xFF23302B) else Color(0xFFE4ECE8)
    val inlineCodeFg = if (isDark) Color(0xFFB5EAD0) else Color(0xFF144B34)
    val quoteBg = if (isDark) colorScheme.surfaceContainerLow else colorScheme.primaryContainer.copy(alpha = 0.25f)
    val matchHighlightBg = if (isDark) Color(0xFF6B5313) else Color(0xFFFFE58F)
    val activeMatchHighlightBg = if (isDark) Color(0xFFB57C0F) else Color(0xFFFFB74D)
    val matchHighlightFg = if (isDark) Color(0xFFFFF8E1) else Color(0xFF1D1A0E)

    val linkStyles = remember(primaryColor) {
        TextLinkStyles(
            style = SpanStyle(
                color = primaryColor,
                textDecoration = TextDecoration.Underline,
                fontWeight = FontWeight.Medium
            )
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colorScheme.surface)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggleChrome
            )
    ) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = topContentPadding,
                bottom = 96.dp
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .align(Alignment.TopCenter)
                .widthIn(max = 740.dp)
                .testTag("rust_markdown_list")
        ) {
            itemsIndexed(blocks, key = { index, _ -> index }) { index, block ->
                val isActiveBlock = activeMatchBlockIndex == index
                val highlightBg = if (isActiveBlock) activeMatchHighlightBg else matchHighlightBg

                when (block) {
                    is WordNativeBridge.MdBlock.Heading -> {
                        val baseStyle = when (block.level) {
                            1 -> MaterialTheme.typography.headlineMedium.copy(
                                fontSize = (26f * fontScale).sp,
                                lineHeight = (33f * fontScale).sp,
                                color = primaryColor,
                                fontWeight = FontWeight.Bold
                            )
                            2 -> MaterialTheme.typography.headlineSmall.copy(
                                fontSize = (22f * fontScale).sp,
                                lineHeight = (29f * fontScale).sp,
                                color = primaryColor,
                                fontWeight = FontWeight.Bold
                            )
                            3 -> MaterialTheme.typography.titleLarge.copy(
                                fontSize = (19f * fontScale).sp,
                                lineHeight = (25f * fontScale).sp,
                                color = primaryColor,
                                fontWeight = FontWeight.SemiBold
                            )
                            4 -> MaterialTheme.typography.titleMedium.copy(
                                fontSize = (17f * fontScale).sp,
                                lineHeight = (23f * fontScale).sp,
                                color = colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold
                            )
                            5 -> MaterialTheme.typography.titleSmall.copy(
                                fontSize = (15f * fontScale).sp,
                                lineHeight = (21f * fontScale).sp,
                                color = colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold
                            )
                            else -> MaterialTheme.typography.labelLarge.copy(
                                fontSize = (14f * fontScale).sp,
                                lineHeight = (20f * fontScale).sp,
                                color = colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        val annotated = remember(block.spans, primaryColor, inlineCodeFg, searchQuery, isActiveBlock) {
                            buildRustMdAnnotatedString(
                                spans = block.spans,
                                linkStyles = linkStyles,
                                inlineCodeColor = inlineCodeFg,
                                searchQuery = searchQuery,
                                highlightBg = highlightBg,
                                highlightFg = matchHighlightFg,
                                onExternalUrl = onExternalUrlClick
                            )
                        }
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Spacer(Modifier.height(if (block.level <= 2) 10.dp else 4.dp))
                            SelectionContainer {
                                RustMdInlineCodeText(
                                    text = annotated,
                                    style = baseStyle,
                                    inlineCodeBg = inlineCodeBg
                                )
                            }
                            if (block.level <= 2) {
                                Spacer(Modifier.height(6.dp))
                                HorizontalDivider(
                                    thickness = if (block.level == 1) 1.5.dp else 1.dp,
                                    color = colorScheme.outlineVariant
                                )
                            }
                        }
                    }

                    is WordNativeBridge.MdBlock.Paragraph -> {
                        val bodyStyle = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = (16f * fontScale).sp,
                            lineHeight = (24f * fontScale).sp,
                            color = colorScheme.onSurface
                        )
                        val annotated = remember(block.spans, primaryColor, inlineCodeFg, searchQuery, isActiveBlock) {
                            buildRustMdAnnotatedString(
                                spans = block.spans,
                                linkStyles = linkStyles,
                                inlineCodeColor = inlineCodeFg,
                                searchQuery = searchQuery,
                                highlightBg = highlightBg,
                                highlightFg = matchHighlightFg,
                                onExternalUrl = onExternalUrlClick
                            )
                        }
                        SelectionContainer {
                            RustMdInlineCodeText(
                                text = annotated,
                                style = bodyStyle,
                                inlineCodeBg = inlineCodeBg
                            )
                        }
                    }

                    is WordNativeBridge.MdBlock.Code -> {
                        RustMdCodeBlockCard(
                            code = block.text,
                            language = block.lang,
                            fontScale = fontScale,
                            isDark = isDark,
                            searchQuery = searchQuery,
                            highlightBg = highlightBg,
                            highlightFg = matchHighlightFg,
                            testTag = "rust_md_code_$index"
                        )
                    }

                    is WordNativeBridge.MdBlock.Quote -> {
                        val quoteStyle = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = (15.5f * fontScale).sp,
                            lineHeight = (23f * fontScale).sp,
                            color = colorScheme.onSurfaceVariant,
                            fontStyle = FontStyle.Italic
                        )
                        val annotated = remember(block.spans, primaryColor, inlineCodeFg, searchQuery, isActiveBlock) {
                            buildRustMdAnnotatedString(
                                spans = block.spans,
                                linkStyles = linkStyles,
                                inlineCodeColor = inlineCodeFg,
                                searchQuery = searchQuery,
                                highlightBg = highlightBg,
                                highlightFg = matchHighlightFg,
                                onExternalUrl = onExternalUrlClick
                            )
                        }
                        val barCount = block.depth.coerceIn(1, 4)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(topEnd = 8.dp, bottomEnd = 8.dp))
                                .background(quoteBg)
                                .height(IntrinsicSize.Min)
                        ) {
                            repeat(barCount) { bIdx ->
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .fillMaxHeight()
                                        .background(primaryColor.copy(alpha = (1f - bIdx * 0.2f).coerceAtLeast(0.4f)))
                                )
                                if (bIdx < barCount - 1) {
                                    Spacer(Modifier.width(4.dp))
                                }
                            }
                            SelectionContainer(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                RustMdInlineCodeText(
                                    text = annotated,
                                    style = quoteStyle,
                                    inlineCodeBg = inlineCodeBg
                                )
                            }
                        }
                    }

                    is WordNativeBridge.MdBlock.ListItem -> {
                        val itemStyle = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = (16f * fontScale).sp,
                            lineHeight = (24f * fontScale).sp,
                            color = colorScheme.onSurface
                        )
                        val markerText = when {
                            block.checked == true -> "☑"
                            block.checked == false -> "☐"
                            block.ordered -> "${block.index}."
                            else -> "•"
                        }
                        val annotated = remember(block.spans, primaryColor, inlineCodeFg, searchQuery, isActiveBlock) {
                            buildRustMdAnnotatedString(
                                spans = block.spans,
                                linkStyles = linkStyles,
                                inlineCodeColor = inlineCodeFg,
                                searchQuery = searchQuery,
                                highlightBg = highlightBg,
                                highlightFg = matchHighlightFg,
                                onExternalUrl = onExternalUrlClick
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = (block.depth.coerceIn(0, 6) * 16).dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = markerText,
                                style = itemStyle.copy(
                                    color = if (block.checked == true) primaryColor else colorScheme.onSurfaceVariant,
                                    fontWeight = if (block.ordered) FontWeight.Medium else FontWeight.Bold
                                ),
                                modifier = Modifier.widthIn(min = 20.dp)
                            )
                            SelectionContainer(modifier = Modifier.weight(1f)) {
                                RustMdInlineCodeText(
                                    text = annotated,
                                    style = itemStyle.copy(
                                        textDecoration = if (block.checked == true) TextDecoration.LineThrough else TextDecoration.None
                                    ),
                                    inlineCodeBg = inlineCodeBg
                                )
                            }
                        }
                    }

                    is WordNativeBridge.MdBlock.Table -> {
                        RustMdTableCard(
                            headers = block.headers,
                            rows = block.rows,
                            fontScale = fontScale,
                            linkStyles = linkStyles,
                            inlineCodeBg = inlineCodeBg,
                            inlineCodeColor = inlineCodeFg,
                            searchQuery = searchQuery,
                            highlightBg = highlightBg,
                            highlightFg = matchHighlightFg,
                            onExternalUrl = onExternalUrlClick
                        )
                    }

                    WordNativeBridge.MdBlock.Rule -> {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 8.dp),
                            color = colorScheme.outlineVariant
                        )
                    }
                }
            }
        }
    }
}

private fun buildRustMdAnnotatedString(
    spans: List<WordNativeBridge.MdSpan>,
    linkStyles: TextLinkStyles,
    inlineCodeColor: Color,
    searchQuery: String,
    highlightBg: Color,
    highlightFg: Color,
    onExternalUrl: (String) -> Unit
): AnnotatedString = buildAnnotatedString {
    for (span in spans) {
        if (span.text.isEmpty()) continue
        val start = length
        append(span.text)
        val end = length

        val decoration = when {
            span.strike -> TextDecoration.LineThrough
            span.url.isNotEmpty() -> TextDecoration.Underline
            else -> null
        }

        if (span.bold || span.italic || span.strike || span.code) {
            addStyle(
                style = SpanStyle(
                    fontWeight = if (span.bold) FontWeight.Bold else null,
                    fontStyle = if (span.italic) FontStyle.Italic else null,
                    textDecoration = decoration,
                    fontFamily = if (span.code) FontFamily.Monospace else null,
                    fontSize = if (span.code) 0.92.emIfPossible() else androidx.compose.ui.unit.TextUnit.Unspecified,
                    color = if (span.code) inlineCodeColor else Color.Unspecified
                ),
                start = start,
                end = end
            )
        }

        if (span.code) {
            addStringAnnotation(
                tag = RUST_MD_INLINE_CODE_TAG,
                annotation = "code",
                start = start,
                end = end
            )
        }

        if (span.url.isNotEmpty()) {
            addLink(
                url = LinkAnnotation.Url(
                    url = span.url,
                    styles = linkStyles,
                    linkInteractionListener = {
                        onExternalUrl(span.url)
                    }
                ),
                start = start,
                end = end
            )
        }
    }

    val needle = searchQuery.trim()
    if (needle.isNotEmpty()) {
        val fullText = toAnnotatedString().text
        var searchIdx = 0
        while (searchIdx < fullText.length) {
            val found = fullText.indexOf(needle, startIndex = searchIdx, ignoreCase = true)
            if (found < 0) break
            addStyle(
                style = SpanStyle(background = highlightBg, color = highlightFg),
                start = found,
                end = (found + needle.length).coerceAtMost(fullText.length)
            )
            searchIdx = found + needle.length.coerceAtLeast(1)
        }
    }
}

private fun Double.emIfPossible(): androidx.compose.ui.unit.TextUnit =
    androidx.compose.ui.unit.TextUnit(this.toFloat(), androidx.compose.ui.unit.TextUnitType.Em)

@Composable
private fun RustMdCodeBlockCard(
    code: String,
    language: String,
    fontScale: Float,
    isDark: Boolean,
    searchQuery: String,
    highlightBg: Color,
    highlightFg: Color,
    testTag: String
) {
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var copied by remember(code) { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500L)
            copied = false
        }
    }

    val surfaceColor = if (isDark) Color(0xFF101613) else Color(0xFFF3F6F5)
    val headerBg = if (isDark) Color(0xFF18221D) else Color(0xFFE7EEEC)
    val borderColor = if (isDark) Color(0xFF2B3A33) else Color(0xFFCFD9D5)
    val textColor = if (isDark) Color(0xFFE6EEEA) else Color(0xFF18221E)
    val badgeColor = if (isDark) Color(0xFF9ED4B6) else Color(0xFF1C5B40)
    val badgeBg = if (isDark) Color(0xFF20332A) else Color(0xFFD7EAE1)
    val actionColor = if (copied) badgeColor else if (isDark) Color(0xFFC2CFC9) else Color(0xFF3E4D47)

    val label = language.trim().ifEmpty { "code" }
    val annotatedCode = remember(code, searchQuery, highlightBg, highlightFg) {
        val needle = searchQuery.trim()
        if (needle.isEmpty()) {
            AnnotatedString(code)
        } else {
            buildAnnotatedString {
                append(code)
                var idx = 0
                while (idx < code.length) {
                    val found = code.indexOf(needle, startIndex = idx, ignoreCase = true)
                    if (found < 0) break
                    addStyle(
                        SpanStyle(background = highlightBg, color = highlightFg),
                        found,
                        (found + needle.length).coerceAtMost(code.length)
                    )
                    idx = found + needle.length.coerceAtLeast(1)
                }
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = surfaceColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .testTag(testTag)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerBg)
                    .padding(start = 12.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = badgeBg
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            color = badgeColor
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) {
                            clipboard.setText(AnnotatedString(code))
                            copied = true
                        }
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .testTag("${testTag}_copy")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                            contentDescription = if (copied) "Copied" else "Copy code",
                            tint = actionColor,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = if (copied) "Copied" else "Copy",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.Medium,
                                color = actionColor
                            )
                        )
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = borderColor)

            SelectionContainer {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = annotatedCode,
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = (13f * fontScale).sp,
                            lineHeight = (19f * fontScale).sp,
                            color = textColor
                        ),
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun RustMdTableCard(
    headers: List<List<WordNativeBridge.MdSpan>>,
    rows: List<List<List<WordNativeBridge.MdSpan>>>,
    fontScale: Float,
    linkStyles: TextLinkStyles,
    inlineCodeBg: Color,
    inlineCodeColor: Color,
    searchQuery: String,
    highlightBg: Color,
    highlightFg: Color,
    onExternalUrl: (String) -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val colCount = maxOf(headers.size, rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
    val colWidths = remember(headers, rows, colCount, fontScale) {
        List(colCount) { col ->
            val headerLen = headers.getOrNull(col)?.sumOf { it.text.length } ?: 0
            val maxRowLen = rows.maxOfOrNull { row ->
                row.getOrNull(col)?.sumOf { it.text.length } ?: 0
            } ?: 0
            val maxChars = maxOf(headerLen, maxRowLen)
            ((maxChars * 8.5f * fontScale) + 28f).dp.coerceIn(96.dp, 260.dp)
        }
    }
    val totalTableWidth = remember(colWidths) {
        colWidths.fold(0.dp) { acc, w -> acc + w }
    }
    val tableShape = RoundedCornerShape(12.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(tableShape)
            .border(1.dp, colorScheme.outlineVariant, tableShape)
            .background(colorScheme.surface)
            .horizontalScroll(rememberScrollState())
    ) {
        Column(modifier = Modifier.width(totalTableWidth)) {
            if (headers.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colorScheme.surfaceContainerHigh)
                ) {
                    for (c in 0 until colCount) {
                        val cell = headers.getOrElse(c) { emptyList() }
                        val annotated = remember(cell, inlineCodeColor, searchQuery, highlightBg) {
                            buildRustMdAnnotatedString(
                                spans = cell,
                                linkStyles = linkStyles,
                                inlineCodeColor = inlineCodeColor,
                                searchQuery = searchQuery,
                                highlightBg = highlightBg,
                                highlightFg = highlightFg,
                                onExternalUrl = onExternalUrl
                            )
                        }
                        RustMdInlineCodeText(
                            text = annotated,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontSize = (14f * fontScale).sp,
                                lineHeight = (20f * fontScale).sp,
                                fontWeight = FontWeight.Bold,
                                color = colorScheme.onSurface
                            ),
                            inlineCodeBg = inlineCodeBg,
                            modifier = Modifier
                                .width(colWidths[c])
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        )
                    }
                }
            }
            rows.forEachIndexed { rowIdx, row ->
                if (headers.isNotEmpty() || rowIdx > 0) {
                    HorizontalDivider(
                        modifier = Modifier.fillMaxWidth(),
                        color = colorScheme.outlineVariant.copy(alpha = 0.7f)
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (rowIdx % 2 == 1) colorScheme.surfaceContainerLowest
                            else colorScheme.surface
                        )
                ) {
                    for (c in 0 until colCount) {
                        val cell = row.getOrElse(c) { emptyList() }
                        val annotated = remember(cell, inlineCodeColor, searchQuery, highlightBg) {
                            buildRustMdAnnotatedString(
                                spans = cell,
                                linkStyles = linkStyles,
                                inlineCodeColor = inlineCodeColor,
                                searchQuery = searchQuery,
                                highlightBg = highlightBg,
                                highlightFg = highlightFg,
                                onExternalUrl = onExternalUrl
                            )
                        }
                        RustMdInlineCodeText(
                            text = annotated,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = (14f * fontScale).sp,
                                lineHeight = (20f * fontScale).sp,
                                color = colorScheme.onSurface
                            ),
                            inlineCodeBg = inlineCodeBg,
                            modifier = Modifier
                                .width(colWidths[c])
                                .padding(horizontal = 12.dp, vertical = 9.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RustMdInlineCodeText(
    text: AnnotatedString,
    style: TextStyle,
    inlineCodeBg: Color,
    modifier: Modifier = Modifier
) {
    val hasInlineCode = remember(text) {
        text.getStringAnnotations(tag = RUST_MD_INLINE_CODE_TAG, start = 0, end = text.length).isNotEmpty()
    }
    var layoutResult by remember(text) { mutableStateOf<TextLayoutResult?>(null) }

    Text(
        text = text,
        style = style,
        onTextLayout = if (hasInlineCode) {
            { res -> layoutResult = res }
        } else {
            {}
        },
        modifier = if (hasInlineCode) {
            modifier.drawBehind {
                val layout = layoutResult ?: return@drawBehind
                val annotations = text.getStringAnnotations(
                    tag = RUST_MD_INLINE_CODE_TAG,
                    start = 0,
                    end = text.length
                )
                val padX = 3.dp.toPx()
                val padY = 1.dp.toPx()
                val radius = CornerRadius(5.dp.toPx(), 5.dp.toPx())
                for (ann in annotations) {
                    val safeStart = ann.start.coerceIn(0, (text.length - 1).coerceAtLeast(0))
                    val safeEnd = (ann.end - 1).coerceIn(safeStart, (text.length - 1).coerceAtLeast(0))
                    val startLine = layout.getLineForOffset(safeStart)
                    val endLine = layout.getLineForOffset(safeEnd)
                    for (line in startLine..endLine) {
                        val lineStart = maxOf(safeStart, layout.getLineStart(line))
                        val lineEndExclusive = minOf(safeEnd + 1, layout.getLineEnd(line, visibleEnd = true))
                        if (lineEndExclusive <= lineStart) continue
                        val firstBox = layout.getBoundingBox(lineStart)
                        val lastBox = layout.getBoundingBox(lineEndExclusive - 1)
                        val left = minOf(firstBox.left, lastBox.left) - padX
                        val right = maxOf(firstBox.right, lastBox.right) + padX
                        val top = minOf(firstBox.top, lastBox.top) + padY
                        val bottom = maxOf(firstBox.bottom, lastBox.bottom) - padY
                        if (right > left && bottom > top) {
                            drawRoundRect(
                                color = inlineCodeBg,
                                topLeft = Offset(left, top),
                                size = Size(right - left, bottom - top),
                                cornerRadius = radius
                            )
                        }
                    }
                }
            }
        } else {
            modifier
        }
    )
}
