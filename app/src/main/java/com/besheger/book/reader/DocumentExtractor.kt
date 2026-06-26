package com.besheger.book.reader

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

data class TextBlock(
    val text: String,
    val isChapterHeading: Boolean = false,
    val pageNumber: Int? = null,
    val chapterName: String? = null
)

data class DocumentInfo(
    val title: String,
    val content: List<TextBlock>, // List of text blocks
    val estimatedMinutes: Int,
    val sectionsCount: Int = 1,
    val detectedLanguage: String? = null
)

object DocumentExtractor {
    suspend fun extractText(context: Context, uri: Uri, mimeType: String?, name: String?, onProgress: (Float) -> Unit = {}): DocumentInfo = withContext(Dispatchers.IO) {
        val title = name ?: "Unknown Document"
        var sectionsCount = 1
        var blocks = mutableListOf<TextBlock>()

        when {
            mimeType == "application/pdf" || name?.endsWith(".pdf", ignoreCase = true) == true -> {
                blocks = extractFromPdf(context, uri, onProgress).toMutableList()
            }
            mimeType == "application/epub+zip" || name?.endsWith(".epub", ignoreCase = true) == true -> {
                val epubResult = extractFromEpubWithSections(context, uri, onProgress)
                sectionsCount = epubResult.second
                blocks = epubResult.first.toMutableList()
            }
            mimeType == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" || 
            mimeType == "application/msword" || 
            name?.endsWith(".docx", ignoreCase = true) == true || 
            name?.endsWith(".doc", ignoreCase = true) == true -> {
                blocks = extractFromDocx(context, uri, onProgress).toMutableList()
            }
            else -> {
                blocks = extractFromText(context, uri, onProgress).toMutableList()
            }
        }
        
        val wordCount = blocks.sumOf { it.text.split(Regex("\\s+")).size }
        val estimatedMinutes = (wordCount / 238.0).toInt().coerceAtLeast(1)

        DocumentInfo(title, blocks, estimatedMinutes, sectionsCount)
    }

    private fun isLikelyHeading(text: String): Boolean {
        if (text.length > 100) return false
        val words = text.split(Regex("\\s+"))
        if (words.size > 12) return false
        // Lines that end with a sentence-terminating character are body text, not headings
        if (text.endsWith("?") || text.endsWith("!") || text.endsWith(",")) return false
        // All-caps short lines are almost certainly headings
        if (words.size <= 6 && text == text.uppercase()) return true
        return true
    }

    /**
     * Normalises a heading string:
     * - If the heading is a single word (no spaces) and does not already end with a
     *   sentence-terminating character, a period is appended so that TTS engines
     *   pause correctly after reading it.
     */
    private fun normalizeHeading(text: String): String {
        val trimmed = text.trim()
        val words = trimmed.split(Regex("\\s+"))
        val endsWithPunctuation = trimmed.last().let { it == '.' || it == '!' || it == '?' || it == ':' }
        return if (words.size == 1 && !endsWithPunctuation) "$trimmed." else trimmed
    }

    private fun extractFromPdf(context: Context, uri: Uri, onProgress: (Float) -> Unit): List<TextBlock> {
        val blocks = mutableListOf<TextBlock>()
        context.contentResolver.openInputStream(uri)?.use { inputStream ->
            val document = PDDocument.load(inputStream)
            val pdfStripper = PDFTextStripper()
            pdfStripper.sortByPosition = true
            pdfStripper.paragraphEnd = "\n\n"
            
            for (page in 1..document.numberOfPages) {
                onProgress(page.toFloat() / document.numberOfPages.toFloat())
                pdfStripper.startPage = page
                pdfStripper.endPage = page
                val text = pdfStripper.getText(document)
                
                val paragraphs = extractParagraphsWithLists(text)
                    
                for (paragraph in paragraphs) {
                    val isHeading = isLikelyHeading(paragraph)
                    val displayText = if (isHeading) normalizeHeading(paragraph) else paragraph
                    blocks.add(TextBlock(text = displayText, pageNumber = page, isChapterHeading = isHeading))
                }
            }
            document.close()
        }
        return blocks
    }

    private fun extractParagraphsWithLists(text: String): List<String> {
        val unhyphenatedText = text.replace(Regex("-\\s*\\n\\s*"), "")
        val rawBlocks = unhyphenatedText.split(Regex("\\n\\s*\\n+"))

        val paragraphs = mutableListOf<String>()
        val listPattern = Regex("^(\\d+[.)]|[-•*◦➢➤\\uF0B7\\u2022\\u2023\\u25E6\\u2043\\u2219]|[a-zA-Z][.)])\\s*.*")

        for (block in rawBlocks) {
            val lines = block.split('\n').map { it.trim() }
            val currentParagraph = StringBuilder()
            var prevLineLength = 0

            for (line in lines) {
                if (line.isEmpty()) continue
                val isListItem = listPattern.matches(line)
                val isHeadingLine = isLikelyHeading(line) && line.split(Regex("\\s+")).size <= 8
                val prevLineEndedSentence = currentParagraph.isNotEmpty() &&
                    listOf('.', ':', ';', '!', '?').contains(currentParagraph.last())
                val prevLineShort = prevLineLength in 1..65

                if (isHeadingLine) {
                    // Flush any accumulated paragraph first, then emit heading on its own line
                    if (currentParagraph.isNotEmpty()) {
                        paragraphs.add(currentParagraph.toString().trim())
                        currentParagraph.clear()
                    }
                    paragraphs.add(line)
                    prevLineLength = 0
                } else if (isListItem || (prevLineShort && prevLineEndedSentence)) {
                    if (currentParagraph.isNotEmpty()) {
                        paragraphs.add(currentParagraph.toString().trim())
                        currentParagraph.clear()
                    }
                    currentParagraph.append(line)
                    prevLineLength = line.length
                } else {
                    if (currentParagraph.isNotEmpty()) {
                        currentParagraph.append(" ")
                    }
                    currentParagraph.append(line)
                    prevLineLength = line.length
                }
            }
            if (currentParagraph.isNotEmpty()) {
                paragraphs.add(currentParagraph.toString().trim())
            }
        }
        return paragraphs
    }

    private fun extractFromDocx(context: Context, uri: Uri, onProgress: (Float) -> Unit): List<TextBlock> {
        val blocks = mutableListOf<TextBlock>()
        var foundDocxContent = false
        try {
            context.contentResolver.openInputStream(uri)?.use { inputStream ->
                val zis = ZipInputStream(inputStream)
                var entry = zis.nextEntry
                while (entry != null) {
                    if (entry.name == "word/document.xml") {
                        foundDocxContent = true
                        val bytes = zis.readBytes()
                        onProgress(0.5f)
                        val xmlContent = String(bytes)
                        val document = Jsoup.parse(xmlContent, "", org.jsoup.parser.Parser.xmlParser())
                        val paragraphs = document.select("w|p")
                        val total = paragraphs.size
                        var current = 0
                        for (p in paragraphs) {
                            current++
                            if (current % 50 == 0) onProgress(0.5f + (current.toFloat() / total.toFloat() * 0.5f))
                            val texts = p.select("w|t")
                            val pText = texts.joinToString("") { it.text() }.trim()
                            if (pText.isNotBlank()) {
                                val isHeading = isLikelyHeading(pText)
                                val displayText = if (isHeading) normalizeHeading(pText) else pText
                                blocks.add(TextBlock(text = displayText, isChapterHeading = isHeading))
                            }
                        }
                        break
                    }
                    entry = zis.nextEntry
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        
        if (!foundDocxContent) {
            blocks.add(TextBlock(text = "This appears to be an older Word format (.doc) or a corrupted file. Please save the document as a modern Word format (.docx) and try again."))
        }
        return blocks
    }

    private fun extractFromEpubWithSections(context: Context, uri: Uri, onProgress: (Float) -> Unit): Pair<List<TextBlock>, Int> {
        val blocks = mutableListOf<TextBlock>()
        var sectionsCount = 0
        context.contentResolver.openInputStream(uri)?.use { inputStream ->
            val zis = java.util.zip.ZipInputStream(inputStream)
            var entry: java.util.zip.ZipEntry? = zis.nextEntry
            val htmlContents = mutableListOf<String>()
            
            while (entry != null) {
                if (!entry.isDirectory) {
                    val entryName = entry.name.lowercase()
                    if (entryName.endsWith(".html") || entryName.endsWith(".htm") || entryName.endsWith(".xhtml")) {
                        val bytes = zis.readBytes()
                        htmlContents.add(String(bytes))
                        sectionsCount++
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
            
            onProgress(0.3f)
            var chapterNum = 1
            val total = htmlContents.size
            for (html in htmlContents) {
                onProgress(0.3f + (chapterNum.toFloat() / total.toFloat() * 0.7f))
                val doc = Jsoup.parse(html)
                val rawChapterTitle = doc.select("h1, h2, h3, title").firstOrNull()?.text() ?: "Chapter $chapterNum"
                val chapterTitle = normalizeHeading(rawChapterTitle)

                blocks.add(TextBlock(text = chapterTitle, isChapterHeading = true, chapterName = chapterTitle))
                
                val elements = doc.select("p, h1, h2, h3, h4, h5, h6, li")
                if (elements.isEmpty()) {
                    val text = doc.text()
                    val paragraphs = extractParagraphsWithLists(text)
                    for (paragraph in paragraphs) {
                        blocks.add(TextBlock(text = paragraph, chapterName = chapterTitle))
                    }
                } else {
                    for (element in elements) {
                        val text = element.text().trim()
                        if (text.isNotBlank()) {
                            if (element.tagName().startsWith("h")) {
                                val normText = normalizeHeading(text)
                                if (normText != chapterTitle) {
                                    blocks.add(TextBlock(text = normText, isChapterHeading = true, chapterName = chapterTitle))
                                }
                            } else {
                                val paragraph = text.replace('\n', ' ')
                                blocks.add(TextBlock(text = paragraph, chapterName = chapterTitle))
                            }
                        }
                    }
                }
                chapterNum++
            }
        }
        return Pair(blocks, sectionsCount)
    }

    private fun extractFromText(context: Context, uri: Uri, onProgress: (Float) -> Unit): List<TextBlock> {
        val blocks = mutableListOf<TextBlock>()
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
            val text = reader.readText()
            onProgress(0.3f)
            
            val paragraphs = extractParagraphsWithLists(text)
            val total = paragraphs.size
            var current = 0
            for (paragraph in paragraphs) {
                current++
                if (current % 100 == 0) onProgress(0.3f + (current.toFloat() / total.toFloat() * 0.7f))
                val isHeading = isLikelyHeading(paragraph)
                val displayText = if (isHeading) normalizeHeading(paragraph) else paragraph
                blocks.add(TextBlock(text = displayText, isChapterHeading = isHeading))
            }
        }
        return blocks
    }
}
