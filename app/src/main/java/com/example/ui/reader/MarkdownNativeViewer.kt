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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

sealed class MdBlock {
    data class Heading(val level: Int, val text: String, val anchorId: String) : MdBlock()
    data class Paragraph(val text: String) : MdBlock()
    data class ListItem(val marker: String, val text: String) : MdBlock()
    data class Blockquote(val text: String) : MdBlock()
    data class CodeBlock(val code: String, val language: String = "") : MdBlock()
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock()
    data object Rule : MdBlock()
}

internal data class CodeFenceOpen(val char: Char, val length: Int, val language: String)

private const val INLINE_CODE_TAG = "inline_code"

/**
 * Matches CommonMark-style opening code fence:
 * - up to 3 leading spaces
 * - 3 or more consecutive `` ` `` or `~`
 * - optional language tag (first whitespace-delimited token)
 * - for backtick fences, the info string cannot contain backticks
 */
internal fun parseOpeningCodeFence(line: String): CodeFenceOpen? {
    var leadingSpaces = 0
    while (leadingSpaces < line.length && leadingSpaces <= 3 && line[leadingSpaces] == ' ') {
        leadingSpaces++
    }
    if (leadingSpaces > 3 || leadingSpaces >= line.length) return null
    val ch = line[leadingSpaces]
    if (ch != '`' && ch != '~') return null
    var len = 0
    while (leadingSpaces + len < line.length && line[leadingSpaces + len] == ch) {
        len++
    }
    if (len < 3) return null
    val info = line.substring(leadingSpaces + len)
    if (ch == '`' && info.indexOf('`') >= 0) return null
    val language = info.trim().split(Regex("\\s+")).firstOrNull().orEmpty()
    return CodeFenceOpen(char = ch, length = len, language = language)
}

/**
 * Matches CommonMark-style closing code fence:
 * - up to 3 leading spaces
 * - at least `open.length` consecutive `open.char`
 * - followed only by optional whitespace
 */
internal fun isClosingCodeFence(line: String, fenceChar: Char, minLength: Int): Boolean {
    var leadingSpaces = 0
    while (leadingSpaces < line.length && leadingSpaces <= 3 && line[leadingSpaces] == ' ') {
        leadingSpaces++
    }
    if (leadingSpaces > 3 || leadingSpaces >= line.length) return false
    if (line[leadingSpaces] != fenceChar) return false
    var len = 0
    while (leadingSpaces + len < line.length && line[leadingSpaces + len] == fenceChar) {
        len++
    }
    if (len < minLength) return false
    for (i in (leadingSpaces + len) until line.length) {
        if (!line[i].isWhitespace()) return false
    }
    return true
}

internal fun parseMarkdownBlocks(raw: String): Pair<List<MdBlock>, Map<String, Int>> {
    val lines = raw.replace("\r\n", "\n").replace('\r', '\n').lines()
    val blocks = mutableListOf<MdBlock>()
    val anchors = mutableMapOf<String, Int>()

    var activeFence: CodeFenceOpen? = null
    val fenceBuf = StringBuilder()

    val headingRegex = Regex("^(#{1,6})\\s+(.+?)\\s*#*$")
    val orderedRegex = Regex("^(\\d+[.)])\\s+(.+)$")
    val unorderedRegex = Regex("^[-*+]\\s+(.+)$")
    val ruleRegex = Regex("^([\\-*_])(\\s*\\1){2,}$")

    val paragraphBuf = mutableListOf<String>()
    fun flushParagraph() {
        if (paragraphBuf.isNotEmpty()) {
            blocks.add(MdBlock.Paragraph(paragraphBuf.joinToString(" ")))
            paragraphBuf.clear()
        }
    }

    var idx = 0
    while (idx < lines.size) {
        val line = lines[idx]

        // Inside an open fenced code block: collect every line verbatim until matching close fence or EOF
        val openFence = activeFence
        if (openFence != null) {
            if (isClosingCodeFence(line, openFence.char, openFence.length)) {
                blocks.add(
                    MdBlock.CodeBlock(
                        code = fenceBuf.toString().removeSuffix("\n"),
                        language = openFence.language
                    )
                )
                activeFence = null
                fenceBuf.setLength(0)
            } else {
                fenceBuf.append(line).append('\n')
            }
            idx++
            continue
        }

        // Check for opening fenced code block (``` or ~~~ with up to 3 leading spaces)
        val maybeOpen = parseOpeningCodeFence(line)
        if (maybeOpen != null) {
            flushParagraph()
            activeFence = maybeOpen
            fenceBuf.setLength(0)
            idx++
            continue
        }

        val trimmed = line.trim()
        if (trimmed.isEmpty()) {
            flushParagraph()
            idx++
            continue
        }
        if (ruleRegex.matches(trimmed)) {
            flushParagraph()
            blocks.add(MdBlock.Rule)
            idx++
            continue
        }
        val hMatch = headingRegex.matchEntire(trimmed)
        if (hMatch != null) {
            flushParagraph()
            val level = hMatch.groupValues[1].length
            val text = hMatch.groupValues[2].trim()
            val anchor = slugifyAnchor(text)
            anchors.putIfAbsent(anchor, blocks.size)
            blocks.add(MdBlock.Heading(level, text, anchor))
            idx++
            continue
        }
        // GitHub-style pipe table: header row + separator row
        if (trimmed.contains('|') && idx + 1 < lines.size && isMdTableSeparator(lines[idx + 1].trim())) {
            flushParagraph()
            val headers = splitMdTableCells(trimmed)
            val rows = mutableListOf<List<String>>()
            idx += 2
            while (idx < lines.size) {
                val rowTrim = lines[idx].trim()
                if (rowTrim.isEmpty() || !rowTrim.contains('|')) break
                if (parseOpeningCodeFence(lines[idx]) != null) break
                rows.add(splitMdTableCells(rowTrim))
                idx++
            }
            blocks.add(MdBlock.Table(headers = headers, rows = rows))
            continue
        }
        if (trimmed.startsWith(">")) {
            flushParagraph()
            blocks.add(MdBlock.Blockquote(trimmed.removePrefix(">").trim()))
            idx++
            continue
        }
        val olMatch = orderedRegex.matchEntire(trimmed)
        if (olMatch != null) {
            flushParagraph()
            blocks.add(MdBlock.ListItem(olMatch.groupValues[1], olMatch.groupValues[2]))
            idx++
            continue
        }
        val ulMatch = unorderedRegex.matchEntire(trimmed)
        if (ulMatch != null) {
            flushParagraph()
            blocks.add(MdBlock.ListItem("•", ulMatch.groupValues[1]))
            idx++
            continue
        }
        paragraphBuf.add(trimmed)
        idx++
    }
    flushParagraph()
    val trailingFence = activeFence
    if (trailingFence != null) {
        blocks.add(
            MdBlock.CodeBlock(
                code = fenceBuf.toString().removeSuffix("\n"),
                language = trailingFence.language
            )
        )
    }
    return blocks to anchors
}

private fun isMdTableSeparator(trimmed: String): Boolean {
    if (!trimmed.contains('-')) return false
    val cells = splitMdTableCells(trimmed)
    return cells.isNotEmpty() && cells.all { cell ->
        val c = cell.trim()
        c.isNotEmpty() && c.all { it == '-' || it == ':' }
    }
}

private fun splitMdTableCells(line: String): List<String> {
    var s = line.trim()
    if (s.startsWith('|')) s = s.drop(1)
    if (s.endsWith('|')) s = s.dropLast(1)
    return s.split('|').map { it.trim() }
}

internal fun slugifyAnchor(text: String): String {
    return text.lowercase(Locale.US)
        .replace(Regex("\\[([^]]+)]\\([^)]+\\)"), "$1")
        .replace(Regex("[^a-z0-9\\s-]"), "")
        .trim()
        .replace(Regex("\\s+"), "-")
}

/**
 * Native Compose Markdown viewer with:
 * - Multiline fenced code blocks rendered in modern M3 cards with language badge, copy button,
 *   horizontal scrolling, and selection support.
 * - Inline code spans rendered with monospace typography and rounded tinted pill backgrounds.
 * - Pipe tables, headings, blockquotes, lists, rules, clickable URLs, and internal `#heading` links.
 * - Each block is an independent `LazyColumn` item for smooth performance on large documents.
 */
@Composable
fun MarkdownNativeLinkViewer(
    rawMarkdown: String,
    onExternalUrlClick: (String) -> Unit,
    onToggleChrome: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (blocks, anchors) = remember(rawMarkdown) { parseMarkdownBlocks(rawMarkdown) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.surface.luminance() < 0.5f
    val primaryColor = colorScheme.primary

    val inlineCodeBg = if (isDark) Color(0xFF23302B) else Color(0xFFE4ECE8)
    val inlineCodeFg = if (isDark) Color(0xFFB5EAD0) else Color(0xFF144B34)

    val linkStyles = remember(primaryColor) {
        TextLinkStyles(
            style = SpanStyle(
                color = primaryColor,
                textDecoration = TextDecoration.Underline,
                fontWeight = FontWeight.Medium
            )
        )
    }

    val onInternalAnchor: (String) -> Unit = { anchor ->
        val slug = anchor.removePrefix("#").lowercase(Locale.US)
        val idx = anchors[slug]
        if (idx != null) {
            scope.launch { listState.animateScrollToItem(idx) }
        }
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
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 76.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .align(Alignment.TopCenter)
                .widthIn(max = 720.dp)
                .testTag("markdown_native_list")
        ) {
            itemsIndexed(blocks) { index, block ->
                when (block) {
                    is MdBlock.Heading -> {
                        val style = when (block.level) {
                            1 -> MaterialTheme.typography.headlineMedium.copy(
                                color = primaryColor,
                                fontWeight = FontWeight.Bold
                            )
                            2 -> MaterialTheme.typography.headlineSmall.copy(
                                color = primaryColor,
                                fontWeight = FontWeight.Bold
                            )
                            3 -> MaterialTheme.typography.titleLarge.copy(
                                color = primaryColor,
                                fontWeight = FontWeight.SemiBold
                            )
                            else -> MaterialTheme.typography.titleMedium.copy(
                                color = primaryColor,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        val annotated = remember(block.text, primaryColor, inlineCodeFg) {
                            buildMarkdownAnnotatedString(
                                input = block.text,
                                linkStyles = linkStyles,
                                inlineCodeColor = inlineCodeFg,
                                onExternalUrl = onExternalUrlClick,
                                onInternalAnchor = onInternalAnchor
                            )
                        }
                        Spacer(Modifier.height(if (block.level <= 2) 8.dp else 4.dp))
                        MarkdownInlineCodeText(
                            text = annotated,
                            style = style,
                            inlineCodeBg = inlineCodeBg
                        )
                        if (block.level == 2) {
                            HorizontalDivider(
                                modifier = Modifier.padding(top = 4.dp),
                                color = colorScheme.outlineVariant
                            )
                        }
                    }

                    is MdBlock.Paragraph -> {
                        val annotated = remember(block.text, primaryColor, inlineCodeFg) {
                            buildMarkdownAnnotatedString(
                                input = block.text,
                                linkStyles = linkStyles,
                                inlineCodeColor = inlineCodeFg,
                                onExternalUrl = onExternalUrlClick,
                                onInternalAnchor = onInternalAnchor
                            )
                        }
                        MarkdownInlineCodeText(
                            text = annotated,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                color = colorScheme.onSurface,
                                lineHeight = 25.sp
                            ),
                            inlineCodeBg = inlineCodeBg
                        )
                    }

                    is MdBlock.ListItem -> {
                        val annotated = remember(block.text, primaryColor, inlineCodeFg) {
                            buildMarkdownAnnotatedString(
                                input = block.text,
                                linkStyles = linkStyles,
                                inlineCodeColor = inlineCodeFg,
                                onExternalUrl = onExternalUrlClick,
                                onInternalAnchor = onInternalAnchor
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth().padding(start = 6.dp)) {
                            Text(
                                text = block.marker,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    color = primaryColor,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                modifier = Modifier.width(22.dp)
                            )
                            MarkdownInlineCodeText(
                                text = annotated,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    color = colorScheme.onSurface,
                                    lineHeight = 24.sp
                                ),
                                inlineCodeBg = inlineCodeBg,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    is MdBlock.Blockquote -> {
                        val annotated = remember(block.text, primaryColor, inlineCodeFg) {
                            buildMarkdownAnnotatedString(
                                input = block.text,
                                linkStyles = linkStyles,
                                inlineCodeColor = inlineCodeFg,
                                onExternalUrl = onExternalUrlClick,
                                onInternalAnchor = onInternalAnchor
                            )
                        }
                        val quoteBg = colorScheme.surfaceContainerLow
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    quoteBg,
                                    RoundedCornerShape(topEnd = 10.dp, bottomEnd = 10.dp)
                                )
                                .drawBehind {
                                    drawLine(
                                        color = primaryColor,
                                        start = Offset(2f, 0f),
                                        end = Offset(2f, size.height),
                                        strokeWidth = 6f
                                    )
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            MarkdownInlineCodeText(
                                text = annotated,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    color = colorScheme.onSurfaceVariant,
                                    fontStyle = FontStyle.Italic
                                ),
                                inlineCodeBg = inlineCodeBg
                            )
                        }
                    }

                    is MdBlock.CodeBlock -> {
                        MarkdownCodeBlockCard(
                            code = block.code,
                            language = block.language,
                            isDark = isDark,
                            testTag = "markdown_code_block_$index"
                        )
                    }

                    is MdBlock.Table -> {
                        MarkdownTableCard(
                            headers = block.headers,
                            rows = block.rows,
                            linkStyles = linkStyles,
                            inlineCodeBg = inlineCodeBg,
                            inlineCodeColor = inlineCodeFg,
                            onExternalUrl = onExternalUrlClick,
                            onInternalAnchor = onInternalAnchor
                        )
                    }

                    MdBlock.Rule -> {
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

@Composable
private fun MarkdownCodeBlockCard(
    code: String,
    language: String,
    isDark: Boolean,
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
            // Compact header strip with language badge and one-tap Copy button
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

            // Verbatim horizontally scrollable selectable code body
            SelectionContainer {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = code,
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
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
private fun MarkdownTableCard(
    headers: List<String>,
    rows: List<List<String>>,
    linkStyles: TextLinkStyles,
    inlineCodeBg: Color,
    inlineCodeColor: Color,
    onExternalUrl: (String) -> Unit,
    onInternalAnchor: (String) -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val colCount = maxOf(headers.size, rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
    val colWidths = remember(headers, rows, colCount) {
        List(colCount) { col ->
            val headerLen = headers.getOrNull(col)?.length ?: 0
            val maxRowLen = rows.maxOfOrNull { row ->
                row.getOrNull(col)?.length ?: 0
            } ?: 0
            val maxChars = maxOf(headerLen, maxRowLen)
            (maxChars * 8.5f + 28f).dp.coerceIn(96.dp, 260.dp)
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
                        val cell = headers.getOrElse(c) { "" }
                        val annotated = remember(cell, inlineCodeColor) {
                            buildMarkdownAnnotatedString(
                                input = cell,
                                linkStyles = linkStyles,
                                inlineCodeColor = inlineCodeColor,
                                onExternalUrl = onExternalUrl,
                                onInternalAnchor = onInternalAnchor
                            )
                        }
                        MarkdownInlineCodeText(
                            text = annotated,
                            style = MaterialTheme.typography.labelLarge.copy(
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
                        val cell = row.getOrElse(c) { "" }
                        val annotated = remember(cell, inlineCodeColor) {
                            buildMarkdownAnnotatedString(
                                input = cell,
                                linkStyles = linkStyles,
                                inlineCodeColor = inlineCodeColor,
                                onExternalUrl = onExternalUrl,
                                onInternalAnchor = onInternalAnchor
                            )
                        }
                        MarkdownInlineCodeText(
                            text = annotated,
                            style = MaterialTheme.typography.bodyMedium.copy(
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

/**
 * Renders Markdown [AnnotatedString] with rounded tinted pill backgrounds behind inline code spans
 * while preserving native text rendering, links, and smooth wrapping.
 */
@Composable
private fun MarkdownInlineCodeText(
    text: AnnotatedString,
    style: TextStyle,
    inlineCodeBg: Color,
    modifier: Modifier = Modifier
) {
    val hasInlineCode = remember(text) {
        text.getStringAnnotations(tag = INLINE_CODE_TAG, start = 0, end = text.length).isNotEmpty()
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
                    tag = INLINE_CODE_TAG,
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

private val INLINE_TOKEN_REGEX = Regex(
    "(\\[([^]]+)]\\(([^)\\s]+)\\))|" + // 1: full md link, 2: label, 3: url
        "(``\\s*([^`]+?)\\s*``|`([^`\n]+)`)|" + // 4: full inline code, 5: double-bt, 6: single-bt
        "(\\*\\*([^*]+)\\*\\*)|" + // 7: full bold, 8: bold text
        "(\\*([^*]+)\\*)|" + // 9: full italic, 10: italic text
        "(https?://[^\\s<>\"'()\\]]+|mailto:[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,})" // 11: bare url
)

internal fun buildMarkdownAnnotatedString(
    input: String,
    linkStyles: TextLinkStyles,
    inlineCodeColor: Color,
    onExternalUrl: (String) -> Unit,
    onInternalAnchor: (String) -> Unit
): AnnotatedString = buildAnnotatedString {
    var lastIdx = 0
    for (match in INLINE_TOKEN_REGEX.findAll(input)) {
        if (match.range.first > lastIdx) {
            append(input.substring(lastIdx, match.range.first))
        }
        when {
            match.groups[1] != null -> {
                val label = match.groupValues[2]
                val target = match.groupValues[3].trim()
                val start = length
                append(label)
                val end = length
                if (target.startsWith("#")) {
                    addLink(
                        clickable = LinkAnnotation.Clickable(
                            tag = "anchor:$target",
                            styles = linkStyles,
                            linkInteractionListener = { onInternalAnchor(target) }
                        ),
                        start = start,
                        end = end
                    )
                } else {
                    addLink(
                        url = LinkAnnotation.Url(
                            url = target,
                            styles = linkStyles,
                            linkInteractionListener = { onExternalUrl(target) }
                        ),
                        start = start,
                        end = end
                    )
                }
            }

            match.groups[4] != null -> {
                val codeText = match.groupValues[5].ifEmpty { match.groupValues[6] }
                val start = length
                // Subtle narrow padding inside the pill background
                append("\u2009")
                append(codeText)
                append("\u2009")
                val end = length
                addStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        color = inlineCodeColor,
                        fontSize = 14.sp
                    ),
                    start,
                    end
                )
                addStringAnnotation(
                    tag = INLINE_CODE_TAG,
                    annotation = codeText,
                    start = start,
                    end = end
                )
            }

            match.groups[7] != null -> {
                val boldText = match.groupValues[8]
                val start = length
                append(boldText)
                addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, length)
            }

            match.groups[9] != null -> {
                val italicText = match.groupValues[10]
                val start = length
                append(italicText)
                addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, length)
            }

            match.groups[11] != null -> {
                val rawUrl = match.groupValues[11].trimEnd('.', ',', ';', ':', '!', '?')
                val trailing = match.groupValues[11].removePrefix(rawUrl)
                val start = length
                append(rawUrl)
                val end = length
                addLink(
                    url = LinkAnnotation.Url(
                        url = rawUrl,
                        styles = linkStyles,
                        linkInteractionListener = { onExternalUrl(rawUrl) }
                    ),
                    start = start,
                    end = end
                )
                if (trailing.isNotEmpty()) append(trailing)
            }
        }
        lastIdx = match.range.last + 1
    }
    if (lastIdx < input.length) {
        append(input.substring(lastIdx))
    }
}
