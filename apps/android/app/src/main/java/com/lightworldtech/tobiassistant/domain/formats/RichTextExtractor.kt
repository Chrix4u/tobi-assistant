package com.lightworldtech.tobiassistant.domain.formats

import com.lightworldtech.tobiassistant.domain.BlockKind
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.ZipInputStream

/** One extracted paragraph / heading / list item. Kotlin twin of ExtractedBlock.cs. */
data class ExtractedBlock(val kind: BlockKind, val text: String)

data class ExtractedPage(val title: String, val blocks: List<ExtractedBlock>)

data class ExtractedDocument(val title: String, val pages: List<ExtractedPage>, val warnings: List<String>, val format: String)

/**
 * TA-008 "Learn" formats (Kotlin twin of RichTextExtractor.cs): text extraction
 * for DOCX, XLSX, PPTX, HTML, EPUB and plain text — ZIP + XML scanned with a
 * tolerant reader that only looks at element names and text.
 */
object RichTextExtractor {
    val EXTENSIONS = listOf(".docx", ".xlsx", ".pptx", ".html", ".htm", ".epub", ".txt", ".md")
    const val BLOCKS_PER_PAGE = 60

    fun isSupported(fileName: String?): Boolean {
        val name = fileName ?: return false
        val dot = name.lastIndexOf('.')
        if (dot < 0) return false
        return EXTENSIONS.contains(name.substring(dot).lowercase(Locale.ROOT))
    }

    fun extract(fileName: String, bytes: ByteArray): ExtractedDocument {
        val ext = "." + fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val title = fileName.substringBeforeLast('.')
        return try {
            when (ext) {
                ".docx", ".xlsx", ".pptx", ".epub" -> fromZip(ext, title, bytes)
                ".html", ".htm" -> ExtractedDocument(titleFromHtml(bytes) ?: title, paginate(htmlBlocks(bytes)), emptyList(), "html")
                ".txt", ".md" -> plainText(title, bytes)
                else -> ExtractedDocument(title, emptyList(), listOf("Unsupported file type."), ext.trimStart('.'))
            }
        } catch (e: Exception) {
            if (e is kotlin.coroutines.cancellation.CancellationException) throw e
            ExtractedDocument(title, emptyList(), listOf("The file could not be read: ${e.message ?: e.javaClass.simpleName}"), ext.trimStart('.'))
        }
    }

    // ---------------------------------------------------------------- zip

    private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory) {
                    val buffer = ByteArrayOutputStream()
                    val chunk = ByteArray(16 * 1024)
                    while (true) { val n = zip.read(chunk); if (n < 0) break; buffer.write(chunk, 0, n) }
                    out[entry.name] = buffer.toByteArray()
                }
                zip.closeEntry()
            }
        }
        if (out.isEmpty()) throw IllegalArgumentException("The file is empty or not a valid Office/EPUB file.")
        return out
    }

    private fun Map<String, ByteArray>.text(name: String): String? =
        (this[name] ?: entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value)?.toString(Charsets.UTF_8)

    private fun fromZip(ext: String, title: String, bytes: ByteArray): ExtractedDocument {
        val zip = unzip(bytes)
        return when (ext) {
            ".docx" -> docx(zip, title)
            ".xlsx" -> xlsx(zip, title)
            ".pptx" -> pptx(zip, title)
            else -> epub(zip, title)
        }
    }

    // ---------------------------------------------------------------- DOCX

    private fun docx(zip: Map<String, ByteArray>, title: String): ExtractedDocument {
        val xml = zip.text("word/document.xml") ?: throw IllegalArgumentException("Not a Word document (word/document.xml is missing).")
        val blocks = ArrayList<ExtractedBlock>()
        val para = StringBuilder()
        val cell = StringBuilder()
        val rowCells = ArrayList<String>()
        var kind = BlockKind.PARAGRAPH
        var inCell = false
        fun flushPara() {
            val text = clean(para)
            if (inCell) { if (text.isNotEmpty()) { if (cell.isNotEmpty()) cell.append('\n'); cell.append(text) } }
            else if (text.isNotEmpty()) blocks.add(ExtractedBlock(kind, text))
            para.setLength(0); kind = BlockKind.PARAGRAPH
        }
        for ((evt, name, value, owner) in xmlScan(xml)) {
            val local = local(name)
            when (evt) {
                XmlEvt.START -> when (local) {
                    "p" -> { para.setLength(0); kind = BlockKind.PARAGRAPH }
                    "numpr" -> kind = BlockKind.LIST_ITEM
                    "tab" -> para.append('\t')
                    "br", "cr" -> para.append('\n')
                    "tr" -> rowCells.clear()
                    "tc" -> { inCell = true; cell.setLength(0) }
                }
                XmlEvt.ATTR -> if (local(owner) == "pstyle" && local == "val" && value != null) {
                    val style = value.lowercase(Locale.ROOT)
                    if (style == "title" || style == "subtitle" || (style.startsWith("heading") && style.length <= 9 && style.last().isDigit())) kind = BlockKind.HEADING
                }
                XmlEvt.TEXT -> if (local(owner) == "t") para.append(value)
                XmlEvt.END -> when (local) {
                    "p" -> flushPara()
                    "tc" -> { inCell = false; rowCells.add(clean(cell)); cell.setLength(0) }
                    "tr" -> {
                        val row = rowCells.filter { it.isNotEmpty() }.joinToString(" | ")
                        if (row.isNotEmpty()) blocks.add(ExtractedBlock(BlockKind.LIST_ITEM, row))
                    }
                }
            }
        }
        val warnings = if (blocks.isEmpty()) listOf("No text was found in the document; it may consist of images only.") else emptyList()
        return ExtractedDocument(title, paginate(blocks), warnings, "docx")
    }

    // ---------------------------------------------------------------- XLSX

    private fun xlsx(zip: Map<String, ByteArray>, title: String): ExtractedDocument {
        val shared = ArrayList<String>()
        zip.text("xl/sharedStrings.xml")?.let { xml ->
            val current = StringBuilder()
            for ((evt, name, value, owner) in xmlScan(xml)) {
                if (evt == XmlEvt.TEXT && local(owner) == "t") current.append(value)
                else if (evt == XmlEvt.END && local(name) == "si") { shared.add(current.toString()); current.setLength(0) }
            }
        }
        val sheetNames = ArrayList<String>()
        zip.text("xl/workbook.xml")?.let { xml ->
            for ((evt, name, value, owner) in xmlScan(xml)) if (evt == XmlEvt.ATTR && local(name) == "name" && local(owner) == "sheet" && value != null) sheetNames.add(value)
        }
        val sheets = zip.keys.filter { it.startsWith("xl/worksheets/sheet", true) && it.endsWith(".xml", true) }
            .sortedBy { numberIn(it) }
        if (sheets.isEmpty()) return ExtractedDocument(title, emptyList(), listOf("No worksheets were found."), "xlsx")
        val pages = ArrayList<ExtractedPage>()
        val warnings = ArrayList<String>()
        for ((s, sheetPath) in sheets.withIndex()) {
            val xml = zip.text(sheetPath) ?: ""
            val blocks = ArrayList<ExtractedBlock>()
            val rowValues = ArrayList<String>()
            var cellType = ""
            var inValue = false
            val cellText = StringBuilder()
            for ((evt, name, value, owner) in xmlScan(xml)) {
                val local = local(name)
                when (evt) {
                    XmlEvt.START -> if (local == "c") { cellType = ""; cellText.setLength(0) } else if (local == "v" || local == "t") inValue = true
                    XmlEvt.ATTR -> if (local == "t" && local(owner) == "c") cellType = value ?: ""
                    XmlEvt.TEXT -> if (inValue || local(owner) == "v" || local(owner) == "t") cellText.append(value)
                    XmlEvt.END -> when (local) {
                        "v", "t" -> inValue = false
                        "c" -> {
                            val raw = cellText.toString()
                            val idx = raw.toIntOrNull()
                            val cell = if (cellType == "s" && idx != null && idx in shared.indices) shared[idx] else raw
                            rowValues.add(cell.trim())
                        }
                        "row" -> {
                            if (rowValues.any { it.isNotEmpty() }) blocks.add(ExtractedBlock(BlockKind.LIST_ITEM, rowValues.filter { it.isNotEmpty() }.joinToString(" | ")))
                            rowValues.clear()
                        }
                    }
                }
            }
            val sheetName = if (s < sheetNames.size) sheetNames[s] else "Sheet ${s + 1}"
            if (blocks.isEmpty()) warnings.add("Sheet \"$sheetName\" has no values.")
            pages.add(ExtractedPage(sheetName, listOf(ExtractedBlock(BlockKind.HEADING, "Sheet: $sheetName")) + blocks))
        }
        return ExtractedDocument(title, pages, warnings, "xlsx")
    }

    // ---------------------------------------------------------------- PPTX

    private fun pptx(zip: Map<String, ByteArray>, title: String): ExtractedDocument {
        val slides = zip.keys.filter { it.startsWith("ppt/slides/slide", true) && it.endsWith(".xml", true) }.sortedBy { numberIn(it) }
        if (slides.isEmpty()) return ExtractedDocument(title, emptyList(), listOf("No slides were found."), "pptx")
        val pages = ArrayList<ExtractedPage>()
        val warnings = ArrayList<String>()
        for ((i, path) in slides.withIndex()) {
            val xml = zip.text(path) ?: ""
            val blocks = ArrayList<ExtractedBlock>()
            val para = StringBuilder()
            var first = true
            for ((evt, name, value, owner) in xmlScan(xml)) {
                if (evt == XmlEvt.TEXT && local(owner) == "t") para.append(value)
                else if (evt == XmlEvt.END && local(name) == "p") {
                    val text = clean(para)
                    if (text.isNotEmpty()) { blocks.add(ExtractedBlock(if (first) BlockKind.HEADING else BlockKind.PARAGRAPH, text)); first = false }
                    para.setLength(0)
                }
            }
            if (blocks.isEmpty()) warnings.add("Slide ${i + 1} has no text (it may be a picture).")
            pages.add(ExtractedPage("Slide ${i + 1}", blocks))
        }
        return ExtractedDocument(title, pages, warnings, "pptx")
    }

    // ---------------------------------------------------------------- EPUB

    private fun epub(zip: Map<String, ByteArray>, title: String): ExtractedDocument {
        val container = zip.text("META-INF/container.xml") ?: throw IllegalArgumentException("Not an EPUB (META-INF/container.xml is missing).")
        val opfPath = firstAttr(container, "rootfile", "full-path") ?: throw IllegalArgumentException("The EPUB container has no root file.")
        val opf = zip.text(opfPath) ?: throw IllegalArgumentException("The EPUB package file is missing.")
        val opfDir = if (opfPath.contains('/')) opfPath.substring(0, opfPath.lastIndexOf('/') + 1) else ""
        val manifest = HashMap<String, String>()
        val spine = ArrayList<String>()
        val bookTitle = firstElementText(opf, "title") ?: title
        var currentId = ""
        var currentHref = ""
        for ((evt, name, value, owner) in xmlScan(opf)) {
            val local = local(name)
            when {
                evt == XmlEvt.ATTR && local(owner) == "item" -> when (local) { "id" -> currentId = value ?: ""; "href" -> currentHref = value ?: "" }
                evt == XmlEvt.END && local == "item" -> { if (currentId.isNotEmpty() && currentHref.isNotEmpty()) manifest[currentId] = currentHref; currentId = ""; currentHref = "" }
                evt == XmlEvt.ATTR && local == "idref" && value != null -> spine.add(value)
            }
        }
        val pages = ArrayList<ExtractedPage>()
        val warnings = ArrayList<String>()
        for (idref in spine) {
            val href = manifest[idref]
            if (href == null) { warnings.add("A chapter listed in the book was not found."); continue }
            val bytes = zip[resolve(opfDir, href)]
            if (bytes == null) { warnings.add("Chapter \"$href\" is missing."); continue }
            val chapterTitle = titleFromHtml(bytes) ?: href.substringBefore('#').substringAfterLast('/').substringBeforeLast('.')
            val blocks = htmlBlocks(bytes)
            if (blocks.isEmpty()) { warnings.add("Chapter \"$chapterTitle\" has no readable text."); continue }
            val withTitle = ArrayList<ExtractedBlock>()
            if (blocks[0].kind != BlockKind.HEADING || !blocks[0].text.equals(chapterTitle, ignoreCase = true)) withTitle.add(ExtractedBlock(BlockKind.HEADING, chapterTitle))
            withTitle.addAll(blocks)
            pages.add(ExtractedPage(chapterTitle, withTitle))
        }
        if (pages.isEmpty() && warnings.isEmpty()) warnings.add("No readable chapters were found.")
        return ExtractedDocument(bookTitle, pages, warnings, "epub")
    }

    private fun firstAttr(xml: String, element: String, attr: String): String? {
        for ((evt, name, value, owner) in xmlScan(xml)) if (evt == XmlEvt.ATTR && local(owner) == element && local(name) == attr && value != null) return value
        return null
    }

    private fun firstElementText(xml: String, element: String): String? {
        var inside = false
        val sb = StringBuilder()
        for ((evt, name, value, _) in xmlScan(xml)) {
            if (evt == XmlEvt.START && local(name) == element) inside = true
            else if (evt == XmlEvt.END && local(name) == element) { if (inside && sb.isNotEmpty()) return sb.toString(); inside = false }
            else if (evt == XmlEvt.TEXT && inside) sb.append(value)
        }
        return null
    }

    private fun resolve(baseDir: String, href: String): String {
        val parts = ArrayList<String>()
        for (seg in (baseDir + href.substringBefore('#')).split('/')) {
            if (seg.isEmpty() || seg == ".") continue
            if (seg == "..") { if (parts.isNotEmpty()) parts.removeAt(parts.size - 1); continue }
            parts.add(seg)
        }
        return parts.joinToString("/")
    }

    private fun numberIn(name: String): Int = name.filter { it.isDigit() }.toIntOrNull() ?: Int.MAX_VALUE

    // ---------------------------------------------------------------- HTML / plain text

    private val BLOCK_TAGS = setOf("p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "li", "tr", "table", "section", "article", "blockquote", "pre", "ul", "ol", "dd", "dt", "hr", "header", "footer", "figcaption")
    private val SKIP_TAGS = setOf("script", "style", "noscript", "head")

    fun htmlBlocks(html: ByteArray): List<ExtractedBlock> {
        val text = decodeBytes(html)
        val blocks = ArrayList<ExtractedBlock>()
        val current = StringBuilder()
        var kind = BlockKind.PARAGRAPH
        var skipDepth = 0
        var rowHasContent = false
        fun flush() {
            val t = clean(current)
            if (t.isNotEmpty()) blocks.add(ExtractedBlock(kind, t))
            current.setLength(0); kind = BlockKind.PARAGRAPH
        }
        var i = 0
        while (i < text.length) {
            val lt = text.indexOf('<', i)
            if (lt < 0) { if (skipDepth == 0) current.append(text.substring(i)); break }
            if (lt > i && skipDepth == 0) current.append(decode(text.substring(i, lt)))
            if (text.startsWith("<!--", lt)) { val e = text.indexOf("-->", lt); i = if (e < 0) text.length else e + 3; continue }
            val gt = text.indexOf('>', lt)
            if (gt < 0) break
            val tag = text.substring(lt + 1, gt).trim()
            i = gt + 1
            if (tag.isEmpty()) continue
            val closing = tag[0] == '/'
            val name = tag.trimStart('/').takeWhile { it.isLetterOrDigit() || it == '-' }.lowercase(Locale.ROOT)
            if (name.isEmpty()) continue
            if (closing) {
                if (skipDepth > 0) { if (name in SKIP_TAGS) skipDepth--; continue }
                if (name == "td" || name == "th") { rowHasContent = current.toString().trim().isNotEmpty() || rowHasContent; }
                if (name == "tr") rowHasContent = false
                if (name in BLOCK_TAGS) flush()
                continue
            }
            if (name in SKIP_TAGS) { skipDepth++; flush(); continue }
            if (name == "br") { current.append('\n'); continue }
            if (name == "td" || name == "th") { if (rowHasContent) current.append(" | "); continue }
            if (name in BLOCK_TAGS) {
                flush()
                kind = when {
                    name.length == 2 && name[0] == 'h' && name[1].isDigit() -> BlockKind.HEADING
                    name == "li" || name == "dd" || name == "dt" || name == "tr" || name == "td" -> BlockKind.LIST_ITEM
                    else -> BlockKind.PARAGRAPH
                }
            }
        }
        flush()
        return blocks
    }

    private fun decodeBytes(bytes: ByteArray): String =
        try { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString() }
        catch (_: Exception) { String(bytes, Charsets.ISO_8859_1) }

    private fun titleFromHtml(html: ByteArray): String? {
        val m = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(decodeBytes(html)) ?: return null
        val t = clean(StringBuilder(decode(m.groupValues[1])))
        return t.ifEmpty { null }
    }

    private fun plainText(title: String, bytes: ByteArray): ExtractedDocument {
        val blocks = decodeBytes(bytes).split(Regex("\r\n\r\n|\n\n|\r\r")).map { it.trim() }.filter { it.isNotEmpty() }
            .map { ExtractedBlock(BlockKind.PARAGRAPH, it.replace("\r\n", "\n").replace('\r', '\n')) }
        return ExtractedDocument(title, paginate(blocks), if (blocks.isEmpty()) listOf("The file is empty.") else emptyList(), "txt")
    }

    private fun paginate(blocks: List<ExtractedBlock>): List<ExtractedPage> {
        val pages = blocks.chunked(BLOCKS_PER_PAGE).mapIndexed { i, chunk -> ExtractedPage("Page ${i + 1}", chunk) }
        return pages.ifEmpty { listOf(ExtractedPage("Page 1", emptyList())) }
    }

    private fun clean(sb: StringBuilder): String =
        sb.toString().replace('\u00A0', ' ').split('\n').joinToString("\n") { line -> line.split(' ', '\t').filter { it.isNotEmpty() }.joinToString(" ") }.trim()

    private fun decode(s: String): String = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&nbsp;", " ")
        .replace(Regex("&#(\\d+);")) { m -> String(Character.toChars(m.groupValues[1].toInt())) }
        .replace(Regex("&#x([0-9a-fA-F]+);")) { m -> String(Character.toChars(m.groupValues[1].toInt(16))) }
        .replace("&amp;", "&")

    private fun local(name: String): String = name.substringAfterLast(':').lowercase(Locale.ROOT)

    // ---------------------------------------------------------------- minimal XML scanner

    enum class XmlEvt { START, ATTR, TEXT, END }

    private val ATTR = Regex("([\\w:.-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')")

    fun xmlScan(xml: String): Sequence<Tuple4> = sequence {
        var i = 0
        val n = xml.length
        var current = ""
        while (i < n) {
            val lt = xml.indexOf('<', i)
            if (lt < 0) { if (i < n) { val tail = decode(xml.substring(i)); if (tail.isNotBlank()) yield(Tuple4(XmlEvt.TEXT, "", tail, current)) }; break }
            if (lt > i) { val t = decode(xml.substring(i, lt)); if (t.isNotBlank()) yield(Tuple4(XmlEvt.TEXT, "", t, current)) }
            if (xml.startsWith("<!--", lt)) { val e = xml.indexOf("-->", lt); i = if (e < 0) n else e + 3; continue }
            if (xml.startsWith("<?", lt)) { val e = xml.indexOf('>', lt); i = if (e < 0) n else e + 1; continue }
            if (xml.startsWith("<![CDATA[", lt)) {
                val e = xml.indexOf("]]>", lt)
                yield(Tuple4(XmlEvt.TEXT, "", xml.substring(lt + 9, if (e < 0) n else e), current))
                i = if (e < 0) n else e + 3
                continue
            }
            if (xml.startsWith("<!", lt)) { val e = xml.indexOf('>', lt); i = if (e < 0) n else e + 1; continue }
            val gt = xml.indexOf('>', lt)
            if (gt < 0) break
            var tag = xml.substring(lt + 1, gt)
            i = gt + 1
            if (tag.startsWith('/')) { current = ""; yield(Tuple4(XmlEvt.END, tag.substring(1).trim(), null, "")); continue }
            val selfClosing = tag.endsWith("/")
            if (selfClosing) tag = tag.dropLast(1)
            val name = tag.takeWhile { !it.isWhitespace() }
            current = name
            yield(Tuple4(XmlEvt.START, name, null, name))
            for (a in ATTR.findAll(tag.substring(name.length))) yield(Tuple4(XmlEvt.ATTR, a.groupValues[1], decode(if (a.groups[2] != null) a.groupValues[2] else a.groupValues[3]), name))
            if (selfClosing) yield(Tuple4(XmlEvt.END, name, null, ""))
        }
    }

    data class Tuple4(val evt: XmlEvt, val name: String, val value: String?, val owner: String)
}
