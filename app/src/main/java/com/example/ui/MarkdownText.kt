package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.*

sealed class MarkdownBlock {
    data class Paragraph(val text: String) : MarkdownBlock()
    data class Header(val level: Int, val text: String) : MarkdownBlock()
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock()
    data class Blockquote(val text: String) : MarkdownBlock()
    data class ListItem(val bullet: String, val text: String, val depth: Int = 0) : MarkdownBlock()

    /** Pipe table already laid out as padded monospace text. */
    data class Table(val text: String) : MarkdownBlock()
    object HorizontalRule : MarkdownBlock()
}

/** Spacing depends on the pair of blocks: list items sit tight, sections breathe. */
private fun gapBetween(previous: MarkdownBlock?, current: MarkdownBlock): Dp = when {
    previous == null -> 0.dp
    previous is MarkdownBlock.ListItem && current is MarkdownBlock.ListItem -> 3.dp
    current is MarkdownBlock.HorizontalRule || previous is MarkdownBlock.HorizontalRule -> 10.dp
    current is MarkdownBlock.Header -> 12.dp
    previous is MarkdownBlock.Header -> 8.dp
    current is MarkdownBlock.Table || previous is MarkdownBlock.Table -> 10.dp
    current is MarkdownBlock.CodeBlock || previous is MarkdownBlock.CodeBlock -> 8.dp
    current is MarkdownBlock.ListItem || previous is MarkdownBlock.ListItem -> 6.dp
    else -> 8.dp
}

private fun openUrlAt(uriHandler: UriHandler, annotated: AnnotatedString, offset: Int) {
    annotated.getStringAnnotations(tag = "URL", start = offset, end = offset)
        .firstOrNull()?.let { annotation ->
            try {
                uriHandler.openUri(annotation.item)
            } catch (_: Exception) {
            }
        }
}

@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    isDark: Boolean = true
) {
    val blocks = remember(text) { parseMarkdownBlocks(text) }
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    // Theme-aware colours for inline links and inline code (computed once per
    // composition; parseInlineMarkdown itself is a pure, non-composable function).
    val palette = com.example.ui.theme.LocalHexPalette.current
    val mdLinkColor = if (isDark) palette.accentLight else palette.accent
    val mdCodeBg = palette.surfaceHover
    val mdCodeColor = if (isDark) palette.accentLight else palette.accent

    Column(modifier = modifier) {
        blocks.forEachIndexed { index, block ->
            val gap = gapBetween(blocks.getOrNull(index - 1), block)
            if (gap > 0.dp) {
                Spacer(modifier = Modifier.height(gap))
            }
            when (block) {
                is MarkdownBlock.Header -> {
                    val fontSize = when (block.level) {
                        1 -> 18.sp
                        2 -> 16.sp
                        else -> 15.sp
                    }
                    // No fontSize inside the spans: it used to force every header
                    // down to 14sp and headers looked exactly like body text.
                    val headerAnnotated = remember(block.text, color, isDark, mdLinkColor, mdCodeBg, mdCodeColor) {
                        parseInlineMarkdown(block.text, color, isDark, mdLinkColor, mdCodeBg, mdCodeColor)
                    }
                    Text(
                        text = headerAnnotated,
                        fontSize = fontSize,
                        fontWeight = FontWeight.Bold,
                        color = color,
                        lineHeight = (fontSize.value * 1.25f).sp
                    )
                }
                is MarkdownBlock.CodeBlock -> {
                    val codeBg = if (isDark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.05f)
                    val codeTxtColor = if (isDark) HexTextPrimary else HexLightTextPrimary

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(codeBg)
                            .padding(8.dp)
                    ) {
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = block.language.ifBlank { "code" }.uppercase(),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isDark) HexShardTealLight else HexShardTeal
                                )
                                IconButton(
                                    onClick = {
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        val clip = ClipData.newPlainText("code snippet", block.code)
                                        clipboard.setPrimaryClip(clip)
                                        Toast.makeText(context, "Код скопирован", Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = "Copy code",
                                        tint = if (isDark) HexTextSecondary else HexLightTextSecondary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Box(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                                Text(
                                    text = block.code,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    color = codeTxtColor,
                                    lineHeight = 16.sp
                                )
                            }
                        }
                    }
                }
                is MarkdownBlock.Table -> {
                    val tableBg = if (isDark) HexDarkSurface else HexLightSurfaceInput
                    val tableTxt = if (isDark) HexTextPrimary else HexLightTextPrimary
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(tableBg)
                            .padding(8.dp)
                    ) {
                        Box(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            Text(
                                text = block.text,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                color = tableTxt
                            )
                        }
                    }
                }
                is MarkdownBlock.HorizontalRule -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(color.copy(alpha = 0.18f))
                    )
                }
                is MarkdownBlock.Blockquote -> {
                    val quoteBarColor = if (isDark) HexShardTealLight else HexShardTeal
                    val quoteBg = if (isDark) HexDarkSurfaceElevated else HexLightSurfaceElevated
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(quoteBg)
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(20.dp)
                                .background(quoteBarColor, RoundedCornerShape(2.dp))
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(modifier = Modifier.weight(1f)) {
                            val quoteAnnotated = remember(block.text, color, isDark, mdLinkColor, mdCodeBg, mdCodeColor) {
                                parseInlineMarkdown(block.text, color.copy(alpha = 0.9f), isDark, mdLinkColor, mdCodeBg, mdCodeColor)
                            }
                            ClickableText(
                                text = quoteAnnotated,
                                style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontFamily = HexFontFamily),
                                onClick = { offset -> openUrlAt(uriHandler, quoteAnnotated, offset) }
                            )
                        }
                    }
                }
                is MarkdownBlock.ListItem -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (block.depth.coerceIn(0, 3) * 12).dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = block.bullet,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isDark) HexShardTealLight else HexShardTeal
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        val itemAnnotated = remember(block.text, color, isDark, mdLinkColor, mdCodeBg, mdCodeColor) {
                            parseInlineMarkdown(block.text, color, isDark, mdLinkColor, mdCodeBg, mdCodeColor)
                        }
                        ClickableText(
                            text = itemAnnotated,
                            modifier = Modifier.weight(1f, fill = false),
                            style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontFamily = HexFontFamily),
                            onClick = { offset -> openUrlAt(uriHandler, itemAnnotated, offset) }
                        )
                    }
                }
                is MarkdownBlock.Paragraph -> {
                    val paragraphAnnotated = remember(block.text, color, isDark, mdLinkColor, mdCodeBg, mdCodeColor) {
                        parseInlineMarkdown(block.text, color, isDark, mdLinkColor, mdCodeBg, mdCodeColor)
                    }
                    ClickableText(
                        text = paragraphAnnotated,
                        style = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontFamily = HexFontFamily),
                        onClick = { offset -> openUrlAt(uriHandler, paragraphAnnotated, offset) }
                    )
                }
            }
        }
    }
}

private val HORIZONTAL_RULE_RE = Regex("^(?:-{3,}|\\*{3,}|_{3,})$")
private val NUMBERED_ITEM_RE = Regex("^(\\d+)\\.\\s+(.*)$")
private val TABLE_SEPARATOR_CELL_RE = Regex("^:?-{2,}:?$")

private fun isHorizontalRule(line: String): Boolean = HORIZONTAL_RULE_RE.matches(line)

private fun splitTableRow(line: String): List<String> {
    var body = line.trim()
    if (body.startsWith("|")) body = body.substring(1)
    if (body.endsWith("|")) body = body.dropLast(1)
    return body.split("|").map { cell ->
        // Inline markers have no meaning inside a monospace table — strip them so
        // cells show clean values instead of raw ** and backticks.
        cell.trim().replace("**", "").replace("`", "")
    }
}

private fun isTableSeparator(line: String): Boolean {
    val trimmed = line.trim()
    if (!trimmed.contains("|")) return false
    val cells = splitTableRow(trimmed)
    if (cells.isEmpty()) return false
    return cells.all { TABLE_SEPARATOR_CELL_RE.matches(it) }
}

private fun renderTableText(header: List<String>, rows: List<List<String>>): String {
    val columns = maxOf(header.size, rows.maxOfOrNull { it.size } ?: 0)
    if (columns == 0) return ""
    val widths = (0 until columns).map { column ->
        val headerLen = header.getOrNull(column)?.length ?: 0
        val rowLen = rows.maxOfOrNull { it.getOrNull(column)?.length ?: 0 } ?: 0
        maxOf(headerLen, rowLen, 3).coerceAtMost(40)
    }
    fun padRow(cells: List<String>): String = (0 until columns).joinToString("  ") { column ->
        // Never truncate: a long cell may push its row wider, but no value is lost.
        (cells.getOrNull(column) ?: "").padEnd(widths[column])
    }
    val builder = StringBuilder()
    builder.append(padRow(header))
    builder.append('\n')
    builder.append((0 until columns).joinToString("  ") { "-".repeat(widths[it]) })
    for (row in rows) {
        builder.append('\n')
        builder.append(padRow(row))
    }
    return builder.toString()
}

fun parseMarkdownBlocks(input: String): List<MarkdownBlock> {
    val blocks = mutableListOf<MarkdownBlock>()
    val lines = input.lines()
    var i = 0
    val totalLines = lines.size

    while (i < totalLines) {
        val line = lines[i]
        val trimmed = line.trim()

        if (trimmed.startsWith("```")) {
            val language = trimmed.removePrefix("```").trim()
            val codeLines = mutableListOf<String>()
            i++
            while (i < totalLines && !lines[i].trim().startsWith("```")) {
                codeLines.add(lines[i])
                i++
            }
            if (i < totalLines && lines[i].trim().startsWith("```")) {
                i++
            }
            blocks.add(MarkdownBlock.CodeBlock(language, codeLines.joinToString("\n")))
            continue
        }

        if (isHorizontalRule(trimmed)) {
            blocks.add(MarkdownBlock.HorizontalRule)
            i++
            continue
        }

        if (trimmed.startsWith("|") && i + 1 < totalLines && isTableSeparator(lines[i + 1])) {
            val header = splitTableRow(trimmed)
            val rows = mutableListOf<List<String>>()
            i += 2
            while (i < totalLines && lines[i].trim().startsWith("|")) {
                rows.add(splitTableRow(lines[i].trim()))
                i++
            }
            blocks.add(MarkdownBlock.Table(renderTableText(header, rows)))
            continue
        }

        if (trimmed.startsWith("#")) {
            val level = trimmed.takeWhile { it == '#' }.length
            val content = trimmed.drop(level).trim()
            blocks.add(MarkdownBlock.Header(level, content))
            i++
            continue
        }

        if (trimmed.startsWith(">")) {
            val content = trimmed.removePrefix(">").trim()
            blocks.add(MarkdownBlock.Blockquote(content))
            i++
            continue
        }

        if (trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ")) {
            val depth = ((line.length - line.trimStart().length) / 2).coerceIn(0, 3)
            val bullet = if (depth == 0) "•" else "◦"
            val content = trimmed.drop(2).trim()
            blocks.add(MarkdownBlock.ListItem(bullet, content, depth))
            i++
            continue
        }

        val numberedMatch = NUMBERED_ITEM_RE.find(trimmed)
        if (numberedMatch != null) {
            val depth = ((line.length - line.trimStart().length) / 2).coerceIn(0, 3)
            blocks.add(MarkdownBlock.ListItem(numberedMatch.groupValues[1] + ".", numberedMatch.groupValues[2], depth))
            i++
            continue
        }

        if (trimmed.isBlank()) {
            i++
            continue
        }

        // Collect continuous paragraph lines
        val paragraphLines = mutableListOf<String>()
        while (i < totalLines) {
            val curr = lines[i]
            val currTrimmed = curr.trim()
            if (currTrimmed.isBlank() || currTrimmed.startsWith("```") ||
                currTrimmed.startsWith("#") || currTrimmed.startsWith(">") ||
                currTrimmed.startsWith("|") ||
                currTrimmed.startsWith("- ") || currTrimmed.startsWith("* ") ||
                currTrimmed.startsWith("+ ") ||
                isHorizontalRule(currTrimmed) ||
                NUMBERED_ITEM_RE.matches(currTrimmed)
            ) {
                break
            }
            paragraphLines.add(curr)
            i++
        }
        if (paragraphLines.isNotEmpty()) {
            blocks.add(MarkdownBlock.Paragraph(paragraphLines.joinToString("\n")))
        }
    }

    if (blocks.isEmpty()) {
        blocks.add(MarkdownBlock.Paragraph(input))
    }

    return blocks
}

fun parseInlineMarkdown(
    text: String,
    defaultColor: Color,
    isDark: Boolean,
    linkColor: Color = Color.Unspecified,
    codeInlineBg: Color = Color.Unspecified,
    codeInlineColor: Color = Color.Unspecified
): AnnotatedString {
    val resolvedLinkColor = if (linkColor != Color.Unspecified) linkColor else if (isDark) Color(0xFF9CBBF8) else Color(0xFF2F63C7)
    val resolvedCodeBg = if (codeInlineBg != Color.Unspecified) codeInlineBg else if (isDark) Color(0xFF282826) else Color(0xFFEFEDE9)
    val resolvedCodeColor = if (codeInlineColor != Color.Unspecified) codeInlineColor else if (isDark) Color(0xFF9CBBF8) else Color(0xFF2F63C7)

    // Models sometimes emit stray/truncated HTML (<bf4>, <b>, <br>). Compose renders
    // no HTML, so raw tags would just pollute the bubble — drop them before parsing.
    val sanitized = text.replace(Regex("</?[a-zA-Z][^>\\n]{0,120}>"), "")

    return buildAnnotatedString {
        var cursor = 0
        val len = sanitized.length

        while (cursor < len) {
            // Check for links [label](url) — http/https only, never intent/content/file
            if (sanitized[cursor] == '[') {
                val closeBracket = sanitized.indexOf(']', cursor)
                if (closeBracket != -1 && closeBracket + 1 < len && sanitized[closeBracket + 1] == '(') {
                    val closeParen = sanitized.indexOf(')', closeBracket + 1)
                    if (closeParen != -1) {
                        val label = sanitized.substring(cursor + 1, closeBracket)
                        val url = sanitized.substring(closeBracket + 2, closeParen)
                        val safeUrl = url.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                        if (safeUrl != null) {
                            val start = length
                            append(label)
                            addStyle(
                                style = SpanStyle(
                                    color = resolvedLinkColor,
                                    textDecoration = TextDecoration.Underline,
                                    fontWeight = FontWeight.Medium
                                ),
                                start = start,
                                end = length
                            )
                            addStringAnnotation(
                                tag = "URL",
                                annotation = safeUrl,
                                start = start,
                                end = length
                            )
                        } else {
                            append(label)
                        }
                        cursor = closeParen + 1
                        continue
                    }
                }
            }

            // Check for inline code `code`
            if (sanitized[cursor] == '`') {
                val nextBacktick = sanitized.indexOf('`', cursor + 1)
                if (nextBacktick != -1) {
                    val codeContent = sanitized.substring(cursor + 1, nextBacktick)
                    val start = length
                    append(codeContent)
                    addStyle(
                        style = SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = resolvedCodeBg,
                            color = resolvedCodeColor,
                            fontSize = 12.sp
                        ),
                        start = start,
                        end = length
                    )
                    cursor = nextBacktick + 1
                    continue
                }
            }

            // Check for bold **text** or __text__ — inner parsed recursively so
            // nested emphasis keeps working instead of leaking raw asterisks.
            if ((sanitized.startsWith("**", cursor) || sanitized.startsWith("__", cursor)) && cursor + 2 < len) {
                val token = sanitized.substring(cursor, cursor + 2)
                val closeIdx = sanitized.indexOf(token, cursor + 2)
                if (closeIdx != -1) {
                    val inner = sanitized.substring(cursor + 2, closeIdx)
                    val start = length
                    append(parseInlineMarkdown(inner, defaultColor, isDark, resolvedLinkColor, resolvedCodeBg, resolvedCodeColor))
                    addStyle(
                        style = SpanStyle(fontWeight = FontWeight.Bold),
                        start = start,
                        end = length
                    )
                    cursor = closeIdx + 2
                    continue
                }
                // Unpaired ** markers: drop them instead of printing raw asterisks.
                cursor += 2
                continue
            }

            // Check for italic *text* or _text_ — underscores must not swallow
            // snake_case identifiers (my_var_name stays intact).
            val ch = sanitized[cursor]
            if ((ch == '*' || ch == '_') && cursor + 1 < len && sanitized[cursor + 1] != '*' && sanitized[cursor + 1] != '_') {
                val boundaryOk = cursor == 0 || !sanitized[cursor - 1].isLetterOrDigit()
                val closeIdx = if (boundaryOk) sanitized.indexOf(ch, cursor + 1) else -1
                val closeBoundaryOk = closeIdx != -1 &&
                    (closeIdx == cursor + 1 || !sanitized[closeIdx - 1].isWhitespace()) &&
                    (closeIdx + 1 >= len || !sanitized[closeIdx + 1].isLetterOrDigit())
                if (closeIdx != -1 && closeIdx > cursor + 1 && closeBoundaryOk) {
                    val inner = sanitized.substring(cursor + 1, closeIdx)
                    val start = length
                    append(inner)
                    addStyle(
                        style = SpanStyle(fontStyle = FontStyle.Italic, color = defaultColor),
                        start = start,
                        end = length
                    )
                    cursor = closeIdx + 1
                    continue
                }
            }

            // Plain character. No fontSize here: the Text/ClickableText style owns
            // it, otherwise headers and every other block got pinned to 14sp.
            val start = length
            append(sanitized[cursor])
            addStyle(
                style = SpanStyle(color = defaultColor),
                start = start,
                end = length
            )
            cursor++
        }
    }
}