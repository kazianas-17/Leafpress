package com.example.data.reader

import com.example.data.docx.DocxThemeTokens

/**
 * Lightweight, 100% pure-Kotlin Markdown-to-HTML converter.
 * Supports headings (#-######), bold, italic, strikethrough, ordered/unordered lists,
 * blockquotes, inline & fenced code blocks, horizontal rules, and GitHub-style pipe tables.
 */
object MarkdownToHtmlConverter {

    fun convertToBodyHtml(markdown: String): String {
        val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').lines()
        val sb = StringBuilder()

        var inCodeFence = false
        var codeFenceChar = '`'
        var codeFenceLen = 3
        var codeFenceLang = ""
        val codeBuffer = StringBuilder()

        var inUl = false
        var inOl = false
        var inBlockquote = false

        fun closeOpenBlocks() {
            if (inUl) {
                sb.append("</ul>\n")
                inUl = false
            }
            if (inOl) {
                sb.append("</ol>\n")
                inOl = false
            }
            if (inBlockquote) {
                sb.append("</blockquote>\n")
                inBlockquote = false
            }
        }

        var i = 0
        while (i < lines.size) {
            val rawLine = lines[i]
            val trimmed = rawLine.trim()

            // Inside an open fenced code block: collect raw lines verbatim until matching closing fence
            if (inCodeFence) {
                if (isClosingFence(rawLine, codeFenceChar, codeFenceLen)) {
                    val langAttr = if (codeFenceLang.isNotBlank()) {
                        " class=\"language-${escapeHtml(codeFenceLang)}\""
                    } else ""
                    sb.append("<pre><code").append(langAttr).append(">")
                        .append(escapeHtml(codeBuffer.toString().removeSuffix("\n")))
                        .append("</code></pre>\n")
                    inCodeFence = false
                    codeFenceLang = ""
                    codeBuffer.setLength(0)
                } else {
                    codeBuffer.append(rawLine).append('\n')
                }
                i++
                continue
            }

            // Opening fenced code block (``` or ~~~ with up to 3 leading spaces)
            val openingFence = parseOpeningFence(rawLine)
            if (openingFence != null) {
                closeOpenBlocks()
                inCodeFence = true
                codeFenceChar = openingFence.first
                codeFenceLen = openingFence.second
                codeFenceLang = openingFence.third
                codeBuffer.setLength(0)
                i++
                continue
            }

            // Blank line closes active lists / blockquotes
            if (trimmed.isEmpty()) {
                closeOpenBlocks()
                i++
                continue
            }

            // Horizontal rule (---, ***, ___)
            if (isHorizontalRule(trimmed)) {
                closeOpenBlocks()
                sb.append("<hr/>\n")
                i++
                continue
            }

            // Headings (# to ######)
            val headingMatch = HEADING_REGEX.matchEntire(trimmed)
            if (headingMatch != null) {
                closeOpenBlocks()
                val level = headingMatch.groupValues[1].length.coerceIn(1, 6)
                val text = headingMatch.groupValues[2].trim().trimEnd('#').trim()
                sb.append("<h").append(level).append(">")
                    .append(formatInline(text))
                    .append("</h").append(level).append(">\n")
                i++
                continue
            }

            // GitHub-style Markdown table: header row followed by separator row (|---|---|)
            if (trimmed.contains('|') && i + 1 < lines.size && isTableSeparator(lines[i + 1].trim())) {
                closeOpenBlocks()
                val headers = splitTableCells(trimmed)
                sb.append("<div class=\"table-wrap\"><table><thead><tr>")
                for (h in headers) {
                    sb.append("<th>").append(formatInline(h)).append("</th>")
                }
                sb.append("</tr></thead><tbody>\n")
                i += 2 // skip header and separator
                while (i < lines.size) {
                    val rowLine = lines[i].trim()
                    if (rowLine.isEmpty() || !rowLine.contains('|')) break
                    val cells = splitTableCells(rowLine)
                    sb.append("<tr>")
                    for (c in cells) {
                        sb.append("<td>").append(formatInline(c)).append("</td>")
                    }
                    sb.append("</tr>\n")
                    i++
                }
                sb.append("</tbody></table></div>\n")
                continue
            }

            // Blockquote (> ...)
            if (trimmed.startsWith(">")) {
                if (inUl) { sb.append("</ul>\n"); inUl = false }
                if (inOl) { sb.append("</ol>\n"); inOl = false }
                if (!inBlockquote) {
                    sb.append("<blockquote>\n")
                    inBlockquote = true
                }
                val quoteText = trimmed.removePrefix(">").trim()
                if (quoteText.isNotEmpty()) {
                    sb.append("<p>").append(formatInline(quoteText)).append("</p>\n")
                }
                i++
                continue
            }

            // Unordered list (-, *, +)
            val ulMatch = UL_REGEX.matchEntire(trimmed)
            if (ulMatch != null) {
                if (inOl) { sb.append("</ol>\n"); inOl = false }
                if (inBlockquote) { sb.append("</blockquote>\n"); inBlockquote = false }
                if (!inUl) {
                    sb.append("<ul>\n")
                    inUl = true
                }
                sb.append("<li>").append(formatInline(ulMatch.groupValues[1])).append("</li>\n")
                i++
                continue
            }

            // Ordered list (1. , 2. )
            val olMatch = OL_REGEX.matchEntire(trimmed)
            if (olMatch != null) {
                if (inUl) { sb.append("</ul>\n"); inUl = false }
                if (inBlockquote) { sb.append("</blockquote>\n"); inBlockquote = false }
                if (!inOl) {
                    sb.append("<ol>\n")
                    inOl = true
                }
                sb.append("<li>").append(formatInline(olMatch.groupValues[1])).append("</li>\n")
                i++
                continue
            }

            // Standard paragraph (coalesce consecutive plain text lines)
            closeOpenBlocks()
            val paraLines = mutableListOf(trimmed)
            var nextIdx = i + 1
            while (nextIdx < lines.size) {
                val peek = lines[nextIdx].trim()
                if (peek.isEmpty() ||
                    parseOpeningFence(lines[nextIdx]) != null ||
                    peek.startsWith(">") ||
                    isHorizontalRule(peek) ||
                    HEADING_REGEX.matches(peek) ||
                    UL_REGEX.matches(peek) ||
                    OL_REGEX.matches(peek) ||
                    (peek.contains('|') && nextIdx + 1 < lines.size && isTableSeparator(lines[nextIdx + 1].trim()))
                ) {
                    break
                }
                paraLines.add(peek)
                nextIdx++
            }
            sb.append("<p>").append(formatInline(paraLines.joinToString(" "))).append("</p>\n")
            i = nextIdx
        }

        if (inCodeFence) {
            sb.append("<pre><code>").append(escapeHtml(codeBuffer.toString().trimEnd('\n'))).append("</code></pre>\n")
        }
        closeOpenBlocks()

        val result = sb.toString()
        return if (result.isBlank()) "<p><em>Empty Markdown document</em></p>" else result
    }

    fun buildStyledDocument(markdown: String, tokens: DocxThemeTokens): String {
        val bodyHtml = convertToBodyHtml(markdown)
        return buildStyledHtmlWrapper(bodyHtml, tokens)
    }

    fun buildStyledHtmlWrapper(bodyHtml: String, tokens: DocxThemeTokens): String {
        return """
            <!DOCTYPE html>
            <html lang="en">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=4.0, user-scalable=yes" />
              <style>
                :root { color-scheme: light dark; }
                * { box-sizing: border-box; }
                html, body {
                  margin: 0;
                  padding: 0;
                  background-color: ${tokens.surfaceHex};
                  color: ${tokens.onSurfaceHex};
                  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
                  font-size: 16px;
                  line-height: 1.68;
                  -webkit-font-smoothing: antialiased;
                }
                main {
                  max-width: 760px;
                  margin: 0 auto;
                  padding: 20px 18px 96px 18px;
                  word-wrap: break-word;
                  overflow-wrap: break-word;
                }
                h1, h2, h3, h4, h5, h6 {
                  color: ${tokens.primaryHex};
                  line-height: 1.28;
                  margin-top: 1.35em;
                  margin-bottom: 0.5em;
                  font-weight: 700;
                }
                h1 { font-size: 1.78em; margin-top: 0.25em; }
                h2 { font-size: 1.38em; border-bottom: 1px solid ${tokens.outlineVariantHex}; padding-bottom: 6px; }
                h3 { font-size: 1.18em; }
                h4, h5, h6 { font-size: 1.02em; }
                p { margin: 0 0 0.95em 0; }
                ul, ol { margin: 0 0 1em 0; padding-left: 1.45em; }
                li { margin-bottom: 0.35em; }
                hr {
                  border: 0;
                  border-top: 1px solid ${tokens.outlineVariantHex};
                  margin: 1.5em 0;
                }
                blockquote {
                  margin: 1em 0;
                  padding: 10px 14px;
                  border-left: 4px solid ${tokens.primaryHex};
                  background-color: ${tokens.surfaceContainerHex};
                  border-radius: 0 10px 10px 0;
                }
                blockquote p:last-child { margin-bottom: 0; }
                code {
                  font-family: "JetBrains Mono", ui-monospace, monospace;
                  font-size: 0.88em;
                  padding: 2px 6px;
                  border-radius: 6px;
                  background-color: ${tokens.surfaceContainerHex};
                  border: 1px solid ${tokens.outlineVariantHex};
                }
                pre {
                  background-color: ${tokens.surfaceContainerHex};
                  border: 1px solid ${tokens.outlineVariantHex};
                  border-radius: 12px;
                  padding: 14px;
                  overflow-x: auto;
                  margin: 1em 0;
                }
                pre code {
                  background: transparent;
                  border: none;
                  padding: 0;
                  font-size: 0.86em;
                  line-height: 1.55;
                  white-space: pre;
                }
                .table-wrap {
                  width: 100%;
                  overflow-x: auto;
                  margin: 1.1em 0;
                  border-radius: 10px;
                  border: 1px solid ${tokens.outlineVariantHex};
                }
                table {
                  width: 100%;
                  border-collapse: collapse;
                  font-size: 0.94em;
                }
                th, td {
                  border-bottom: 1px solid ${tokens.outlineVariantHex};
                  border-right: 1px solid ${tokens.outlineVariantHex};
                  padding: 9px 11px;
                  text-align: left;
                }
                th:last-child, td:last-child { border-right: none; }
                tr:last-child td { border-bottom: none; }
                th {
                  background-color: ${tokens.surfaceContainerHex};
                  font-weight: 700;
                }
                img {
                  max-width: 100%;
                  height: auto;
                  border-radius: 8px;
                }
                a {
                  color: ${tokens.primaryHex};
                  text-decoration: underline;
                }
                del { opacity: 0.72; }
              </style>
            </head>
            <body>
              <main>
                $bodyHtml
              </main>
            </body>
            </html>
        """.trimIndent()
    }

    private fun formatInline(text: String): String {
        // Protect inline code spans first so markdown symbols inside backticks aren't touched
        val codePlaceholders = mutableListOf<String>()
        var working = INLINE_CODE_REGEX.replace(text) { match ->
            val idx = codePlaceholders.size
            codePlaceholders.add("<code>${escapeHtml(match.groupValues[1])}</code>")
            "\u0000CODE${idx}\u0000"
        }

        working = escapeHtml(working)

        // Links [label](url) - rendered as styled text or safe non-JS anchor
        working = LINK_REGEX.replace(working) { match ->
            val label = match.groupValues[1]
            "<span style=\"text-decoration:underline;\">$label</span>"
        }

        // Bold + Italic ***text***
        working = BOLD_ITALIC_REGEX.replace(working, "<strong><em>$1</em></strong>")
        // Bold **text** or __text__
        working = BOLD_STAR_REGEX.replace(working, "<strong>$1</strong>")
        working = BOLD_UNDER_REGEX.replace(working, "<strong>$1</strong>")
        // Strikethrough ~~text~~
        working = STRIKE_REGEX.replace(working, "<del>$1</del>")
        // Italic *text* or _text_
        working = ITALIC_STAR_REGEX.replace(working, "<em>$1</em>")
        working = ITALIC_UNDER_REGEX.replace(working, "$1<em>$2</em>")

        // Restore inline code placeholders
        for (idx in codePlaceholders.indices) {
            working = working.replace("\u0000CODE${idx}\u0000", codePlaceholders[idx])
        }
        return working
    }

    private fun parseOpeningFence(line: String): Triple<Char, Int, String>? {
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
        val lang = info.trim().split(Regex("\\s+")).firstOrNull().orEmpty()
        return Triple(ch, len, lang)
    }

    private fun isClosingFence(line: String, fenceChar: Char, minLength: Int): Boolean {
        var leadingSpaces = 0
        while (leadingSpaces < line.length && leadingSpaces <= 3 && line[leadingSpaces] == ' ') {
            leadingSpaces++
        }
        if (leadingSpaces > 3 || leadingSpaces >= line.length || line[leadingSpaces] != fenceChar) return false
        var len = 0
        while (leadingSpaces + len < line.length && line[leadingSpaces + len] == fenceChar) {
            len++
        }
        if (len < minLength) return false
        for (idx in (leadingSpaces + len) until line.length) {
            if (!line[idx].isWhitespace()) return false
        }
        return true
    }

    private fun isHorizontalRule(trimmed: String): Boolean {
        if (trimmed.length < 3) return false
        val stripped = trimmed.replace(" ", "")
        return stripped.length >= 3 && (
            stripped.all { it == '-' } ||
                stripped.all { it == '*' } ||
                stripped.all { it == '_' }
            )
    }

    private fun isTableSeparator(trimmed: String): Boolean {
        if (!trimmed.contains('-')) return false
        val cells = splitTableCells(trimmed)
        if (cells.isEmpty()) return false
        return cells.all { cell ->
            val c = cell.trim()
            c.isNotEmpty() && c.all { it == '-' || it == ':' }
        }
    }

    private fun splitTableCells(line: String): List<String> {
        var s = line.trim()
        if (s.startsWith('|')) s = s.drop(1)
        if (s.endsWith('|')) s = s.dropLast(1)
        return s.split('|').map { it.trim() }
    }

    private fun escapeHtml(raw: String): String {
        val sb = StringBuilder(raw.length + 16)
        for (ch in raw) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&#39;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private val HEADING_REGEX = Regex("^(#{1,6})\\s+(.+)$")
    private val UL_REGEX = Regex("^[-*+]\\s+(.+)$")
    private val OL_REGEX = Regex("^\\d+\\.\\s+(.+)$")
    private val INLINE_CODE_REGEX = Regex("`([^`]+)`")
    private val LINK_REGEX = Regex("\\[([^\\]]+)]\\(([^)]+)\\)")
    private val BOLD_ITALIC_REGEX = Regex("\\*\\*\\*(.+?)\\*\\*\\*")
    private val BOLD_STAR_REGEX = Regex("\\*\\*(.+?)\\*\\*")
    private val BOLD_UNDER_REGEX = Regex("__(.+?)__")
    private val STRIKE_REGEX = Regex("~~(.+?)~~")
    private val ITALIC_STAR_REGEX = Regex("(?<!\\*)\\*(?!\\*)(.+?)(?<!\\*)\\*(?!\\*)")
    private val ITALIC_UNDER_REGEX = Regex("(^|\\s)_([^_]+)_(?=\\s|[.,;:!?]|$)")
}
