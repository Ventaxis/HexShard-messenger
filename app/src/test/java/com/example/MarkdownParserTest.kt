package com.example

import androidx.compose.ui.graphics.Color
import com.example.ui.MarkdownBlock
import com.example.ui.parseInlineMarkdown
import com.example.ui.parseMarkdownBlocks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pure-Kotlin tests for the AI message renderer: the parser must turn model
 * output into real blocks instead of leaking raw pipes/asterisks into the bubble.
 * Robolectric is needed only because compose-ui's Color class resolves through
 * Android framework stubs in the JVM test environment.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MarkdownParserTest {

    @Test
    fun headerKeepsItsLevelAndText() {
        val blocks = parseMarkdownBlocks("## Заголовок")
        val header = blocks.single() as MarkdownBlock.Header
        assertEquals(2, header.level)
        assertEquals("Заголовок", header.text)
    }

    @Test
    fun horizontalRuleIsItsOwnBlockNotAParagraph() {
        val blocks = parseMarkdownBlocks("Текст\n\n---\n\nЕщё текст")
        assertTrue(blocks.any { it is MarkdownBlock.HorizontalRule })
        // The rule must not be swallowed into a paragraph.
        assertTrue(blocks.filterIsInstance<MarkdownBlock.Paragraph>().none { it.text.contains("---") })
    }

    @Test
    fun pipeTableBecomesOnePaddedTableBlock() {
        val blocks = parseMarkdownBlocks(
            "| Имя | Роль |\n|---|---|\n| Макс | владелец |\n| Ня | кот |"
        )
        val table = blocks.single() as MarkdownBlock.Table
        assertTrue(table.text.contains("Имя"))
        assertTrue(table.text.contains("владелец"))
        assertTrue(table.text.contains("кот"))
        // Separator row is replaced by an underline of dashes, not shown raw.
        assertTrue(table.text.lines().size >= 4)
    }

    @Test
    fun nestedListItemsKeepTheirDepth() {
        val blocks = parseMarkdownBlocks("- верх\n  - вложенный")
        val items = blocks.filterIsInstance<MarkdownBlock.ListItem>()
        assertEquals(2, items.size)
        assertEquals(0, items[0].depth)
        assertEquals(1, items[1].depth)
    }

    @Test
    fun unclosedBoldMarkerNeverLeaksAsterisks() {
        val annotated = parseInlineMarkdown("**жирный** и **сломанный", Color.Black, true)
        assertEquals("жирный и сломанный", annotated.text)
    }

    @Test
    fun codeBlockIsIsolatedFromParagraphs() {
        val blocks = parseMarkdownBlocks("До\n```kotlin\nval x = 1\n```\nПосле")
        val code = blocks.filterIsInstance<MarkdownBlock.CodeBlock>().single()
        assertEquals("kotlin", code.language)
        assertEquals("val x = 1", code.code)
        assertTrue(blocks.filterIsInstance<MarkdownBlock.Paragraph>().none { it.text.contains("val x") })
    }
}