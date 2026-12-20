package com.example.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.util.Locale

sealed class MdBlock {
    data class Heading(val level: Int, val text: String, val anchorId: String) : MdBlock()
    data class Paragraph(val text: String) : MdBlock()
    data class ListItem(val marker: String, val text: String) : MdBlock()
    data class Blockquote(val text: String) : MdBlock()
    data class CodeBlock(val code: String) : MdBlock()
    data object Rule : MdBlock()
}

internal fun parseMarkdownBlocks(raw: String): Pair<List<MdBlock>, Map<String, Int>> {
    val lines = raw.replace("\r\n", "\n").replace('\r', '\n').lines()
    val blocks = mutableListOf<MdBlock>()
    val anchors = mutableMapOf<String, Int>()

    var inFence = false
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

    for (line in lines) {
        val trimmed = line.trim()
        if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
            if (!inFence) {
                flushParagraph()
                inFence = true
                fenceBuf.setLength(0)
            } else {
                blocks.add(MdBlock.CodeBlock(fenceBuf.toString().trimEnd('\n')))
                inFence = false
                fenceBuf.setLength(0)
            }
            continue
        }
        if (inFence) {
            fenceBuf.append(line).append('\n')
            continue
        }
        if (trimmed.isEmpty()) {
            flushParagraph()
            continue
        }
        if (ruleRegex.matches(trimmed)) {
            flushParagraph()
            blocks.add(MdBlock.Rule)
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
            continue
        }
        if (trimmed.startsWith(">")) {
            flushParagraph()
            blocks.add(MdBlock.Blockquote(trimmed.removePrefix(">").trim()))
            continue
        }
        val olMatch = orderedRegex.matchEntire(trimmed)
        if (olMatch != null) {
            flushParagraph()
            blocks.add(MdBlock.ListItem(olMatch.groupValues[1], olMatch.groupValues[2]))
            continue
        }
        val ulMatch = unorderedRegex.matchEntire(trimmed)
        if (ulMatch != null) {
            flushParagraph()
            blocks.add(MdBlock.ListItem("•", ulMatch.groupValues[1]))
            continue
        }
        paragraphBuf.add(trimmed)
    }
    flushParagraph()
    if (inFence && fenceBuf.isNotEmpty()) {
        blocks.add(MdBlock.CodeBlock(fenceBuf.toString().trimEnd('\n')))
    }
    return blocks to anchors
}

internal fun slugifyAnchor(text: String): String {
    return text.lowercase(Locale.US)
        .replace(Regex("\\[([^]]+)]\\([^)]+\\)"), "$1")
        .replace(Regex("[^a-z0-9\\s-]"), "")
        .trim()
        .replace(Regex("\\s+"), "-")
}

/**
 * Native Compose Markdown viewer with real clickable `LinkAnnotation.Url` external hyperlinks
 * and `LinkAnnotation.Clickable` internal `#heading` anchor scrolling.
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
    val primaryColor = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHighest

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
            .background(MaterialTheme.colorScheme.surface)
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
            itemsIndexed(blocks) { _, block ->
                when (block) {
                    is MdBlock.Heading -> {
                        val style = when (block.level) {
                            1 -> MaterialTheme.typography.headlineMedium.copy(color = primaryColor, fontWeight = FontWeight.Bold)
                            2 -> MaterialTheme.typography.headlineSmall.copy(color = primaryColor, fontWeight = FontWeight.Bold)
                            3 -> MaterialTheme.typography.titleLarge.copy(color = primaryColor, fontWeight = FontWeight.SemiBold)
                            else -> MaterialTheme.typography.titleMedium.copy(color = primaryColor, fontWeight = FontWeight.SemiBold)
                        }
                        val annotated = remember(block.text, primaryColor, codeBg) {
                            buildMarkdownAnnotatedString(block.text, linkStyles, codeBg, onExternalUrlClick, onInternalAnchor)
                        }
                        Spacer(Modifier.height(if (block.level <= 2) 8.dp else 4.dp))
                        Text(text = annotated, style = style)
                        if (block.level == 2) {
                            HorizontalDivider(
                                modifier = Modifier.padding(top = 4.dp),
                                color = MaterialTheme.colorScheme.outlineVariant
                            )
                        }
                    }
                    is MdBlock.Paragraph -> {
                        val annotated = remember(block.text, primaryColor, codeBg) {
                            buildMarkdownAnnotatedString(block.text, linkStyles, codeBg, onExternalUrlClick, onInternalAnchor)
                        }
                        Text(
                            text = annotated,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                                lineHeight = 25.sp
                            )
                        )
                    }
                    is MdBlock.ListItem -> {
                        val annotated = remember(block.text, primaryColor, codeBg) {
                            buildMarkdownAnnotatedString(block.text, linkStyles, codeBg, onExternalUrlClick, onInternalAnchor)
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
                            Text(
                                text = annotated,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    color = MaterialTheme.colorScheme.onSurface,
                                    lineHeight = 24.sp
                                ),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    is MdBlock.Blockquote -> {
                        val annotated = remember(block.text, primaryColor, codeBg) {
                            buildMarkdownAnnotatedString(block.text, linkStyles, codeBg, onExternalUrlClick, onInternalAnchor)
                        }
                        val quoteBg = MaterialTheme.colorScheme.surfaceContainerLow
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(quoteBg, RoundedCornerShape(topEnd = 10.dp, bottomEnd = 10.dp))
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
                            Text(
                                text = annotated,
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontStyle = FontStyle.Italic
                                )
                            )
                        }
                    }
                    is MdBlock.CodeBlock -> {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = block.code,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    lineHeight = 19.sp
                                ),
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }
                    MdBlock.Rule -> {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 8.dp),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                    }
                }
            }
        }
    }
}

private val INLINE_TOKEN_REGEX = Regex(
    "(\\[([^]]+)]\\(([^)\\s]+)\\))|" + // 1: full md link, 2: label, 3: url
        "(`([^`]+)`)|" + // 4: full code, 5: code text
        "(\\*\\*([^*]+)\\*\\*)|" + // 6: full bold, 7: bold text
        "(\\*([^*]+)\\*)|" + // 8: full italic, 9: italic text
        "(https?://[^\\s<>\"'()\\]]+|mailto:[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,})" // 10: bare url
)

internal fun buildMarkdownAnnotatedString(
    input: String,
    linkStyles: TextLinkStyles,
    codeBg: Color,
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
                val codeText = match.groupValues[5]
                val start = length
                append(codeText)
                addStyle(
                    SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg),
                    start,
                    length
                )
            }
            match.groups[6] != null -> {
                val boldText = match.groupValues[7]
                val start = length
                append(boldText)
                addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, length)
            }
            match.groups[8] != null -> {
                val italicText = match.groupValues[9]
                val start = length
                append(italicText)
                addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, length)
            }
            match.groups[10] != null -> {
                val rawUrl = match.groupValues[10].trimEnd('.', ',', ';', ':', '!', '?')
                val trailing = match.groupValues[10].removePrefix(rawUrl)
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
