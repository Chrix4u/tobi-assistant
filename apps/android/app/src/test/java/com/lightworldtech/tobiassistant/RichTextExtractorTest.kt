package com.lightworldtech.tobiassistant

import com.lightworldtech.tobiassistant.domain.BlockKind
import com.lightworldtech.tobiassistant.domain.formats.ExtractedDocument
import com.lightworldtech.tobiassistant.domain.formats.RichTextExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** TA-008 Learn formats — Kotlin twin of RichTextExtractorTests.cs over the same fixtures. */
class RichTextExtractorTest {
    private fun fixture(name: String): ByteArray {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, ".git").exists()) dir = dir.parentFile
        return File(dir ?: File("."), "tests/fixtures/formats/$name").readBytes()
    }
    private fun texts(d: ExtractedDocument) = d.pages.flatMap { it.blocks }.map { it.text }
    private fun kinds(d: ExtractedDocument) = d.pages.flatMap { it.blocks }.map { it.kind }

    @Test
    fun docx_headings_list_items_and_table_rows_keep_their_roles() {
        val d = RichTextExtractor.extract("sample.docx", fixture("sample.docx"))
        assertTrue(d.warnings.isEmpty())
        assertEquals(listOf(
            "Lease Agreement", "1. Parties",
            "This Lease Agreement is made on 12 January 2027 between Kofi Mensah (Landlord) and Ama Boakye (Tenant).",
            "Premises: Plot 7, Ring Road East, Accra", "Term: two years from 1 February 2027", "Monthly rent: GH¢2,000.00",
            "Item | Amount", "Rent | 2,000.00", "After a tab"
        ), texts(d))
        val k = kinds(d)
        assertEquals(BlockKind.HEADING, k[0]); assertEquals(BlockKind.HEADING, k[1]); assertEquals(BlockKind.PARAGRAPH, k[2])
        assertEquals(BlockKind.LIST_ITEM, k[3]); assertEquals(BlockKind.LIST_ITEM, k[6])
        assertEquals("docx", d.format); assertEquals("sample", d.title)
    }

    @Test
    fun xlsx_reads_shared_strings_numbers_and_inline_strings_per_sheet() {
        val d = RichTextExtractor.extract("sample.xlsx", fixture("sample.xlsx"))
        assertEquals(2, d.pages.size)
        assertEquals("Rent", d.pages[0].title)
        assertEquals(listOf("Sheet: Rent", "Item | Amount | Due", "Rent | 2000 | 2027-02-01", "Utilities | 150.5"), d.pages[0].blocks.map { it.text })
        assertEquals(BlockKind.HEADING, d.pages[0].blocks[0].kind)
        assertEquals(BlockKind.LIST_ITEM, d.pages[0].blocks[1].kind)
        assertEquals(listOf("Sheet: Notes", "Kept for & signed"), d.pages[1].blocks.map { it.text })
    }

    @Test
    fun pptx_one_page_per_slide_with_the_first_text_as_heading() {
        val d = RichTextExtractor.extract("sample.pptx", fixture("sample.pptx"))
        assertEquals(2, d.pages.size)
        assertEquals("Slide 2", d.pages[1].title)
        assertEquals(listOf("Lease Summary", "Prepared for Ama Boakye"), d.pages[0].blocks.map { it.text })
        assertEquals(BlockKind.HEADING, d.pages[0].blocks[0].kind)
        assertEquals("GH¢2,000 monthly", d.pages[1].blocks[2].text)
    }

    @Test
    fun html_ignores_scripts_styles_and_keeps_tables() {
        val d = RichTextExtractor.extract("sample.html", fixture("sample.html"))
        assertEquals("Lease notes", d.title)
        val t = texts(d)
        assertEquals(listOf("Parties", "Kofi Mensah & Ama Boakye", "Landlord", "Tenant", "Item | Amount", "Rent | 2000", "After the script"), t)
        assertFalse(t.any { it.contains("delete everything") || it.contains("alert") })
        assertEquals(BlockKind.HEADING, kinds(d)[0]); assertEquals(BlockKind.LIST_ITEM, kinds(d)[2])
    }

    @Test
    fun epub_follows_the_spine_and_reports_missing_chapters() {
        val d = RichTextExtractor.extract("sample.epub", fixture("sample.epub"))
        assertEquals("Tenancy Handbook", d.title)
        assertEquals(2, d.pages.size)
        assertEquals("Chapter One", d.pages[0].title)
        assertEquals(listOf("Chapter One", "Rent is payable on the first day of each month.", "Late payment attracts 12.5 per cent per annum."), d.pages[0].blocks.map { it.text })
        assertEquals(listOf("A chapter listed in the book was not found."), d.warnings)
    }

    @Test
    fun plain_text_paragraphs_and_empty_files_are_reported() {
        val d = RichTextExtractor.extract("notes.txt", fixture("sample.txt"))
        assertEquals(listOf("First paragraph line one\nline two.", "Second paragraph."), texts(d))
        val empty = RichTextExtractor.extract("empty.docx", byteArrayOf(1, 2, 3))
        assertTrue(empty.pages.isEmpty()); assertEquals(1, empty.warnings.size)
        assertFalse(RichTextExtractor.isSupported("photo.png"))
        assertTrue(RichTextExtractor.isSupported("Brief.DOCX"))
    }

    @Test
    fun long_documents_are_paginated() {
        val text = (1..150).joinToString("\n\n") { "Paragraph $it." }
        val d = RichTextExtractor.extract("long.txt", text.toByteArray())
        assertEquals(3, d.pages.size)
        assertEquals(60, d.pages[0].blocks.size)
        assertEquals("Page 3", d.pages[2].title)
    }
}
