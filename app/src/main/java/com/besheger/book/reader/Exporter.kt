package com.besheger.book.reader

import android.content.Context
import android.graphics.Canvas
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.besheger.book.reader.TextBlock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object Exporter {
    suspend fun exportPdf(context: Context, title: String, content: List<TextBlock>): File = withContext(Dispatchers.IO) {
        val file = File(context.cacheDir, "${title.replace(Regex("[^a-zA-Z0-9.-]"), "_")}.pdf")
        val pdfDocument = PdfDocument()
        val textPaint = TextPaint().apply {
            textSize = 14f
            color = android.graphics.Color.BLACK
        }
        val headingPaint = TextPaint().apply {
            textSize = 18f
            color = android.graphics.Color.BLACK
            isFakeBoldText = true
        }

        // Build the full text as a Spannable? No, StaticLayout can take simple text, but we have headings.
        // It's easier to just construct a single long String and use StaticLayout.
        // Or we can construct an android.text.SpannableStringBuilder to support bold headings.
        val sb = android.text.SpannableStringBuilder()
        sb.append(title, android.text.style.AbsoluteSizeSpan(24, true), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.append("\n\n")
        
        for (block in content) {
            val start = sb.length
            sb.append(block.text)
            sb.append("\n\n")
            if (block.isChapterHeading) {
                sb.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, start + block.text.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(android.text.style.AbsoluteSizeSpan(18, true), start, start + block.text.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }

        val pageWidth = 595
        val pageHeight = 842
        val margin = 50
        val contentWidth = pageWidth - margin * 2
        val contentHeight = pageHeight - margin * 2

        val builder = StaticLayout.Builder.obtain(sb, 0, sb.length, textPaint, contentWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(1f, 1f)
            .setIncludePad(false)
        val layout = builder.build()

        var currentY = 0
        var pageNum = 1
        val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create()

        while (currentY < layout.height) {
            val page = pdfDocument.startPage(pageInfo)
            val canvas = page.canvas
            canvas.save()
            canvas.translate(margin.toFloat(), margin.toFloat() - currentY)
            
            // Clip to content area so we don't draw outside the margins
            canvas.clipRect(0, currentY, contentWidth, currentY + contentHeight)
            layout.draw(canvas)
            canvas.restore()
            pdfDocument.finishPage(page)
            currentY += contentHeight
            pageNum++
        }

        val fos = FileOutputStream(file)
        pdfDocument.writeTo(fos)
        pdfDocument.close()
        fos.close()
        file
    }

    suspend fun exportWord(context: Context, title: String, content: List<TextBlock>): File = withContext(Dispatchers.IO) {
        val file = File(context.cacheDir, "${title.replace(Regex("[^a-zA-Z0-9.-]"), "_")}.doc")
        val html = buildString {
            append("<html><body>")
            append("<h1>${escapeHtml(title)}</h1>")
            content.forEach { block ->
                if (block.isChapterHeading) {
                    append("<h2>${escapeHtml(block.text)}</h2>")
                } else {
                    append("<p>${escapeHtml(block.text)}</p>")
                }
            }
            append("</body></html>")
        }
        file.writeText(html, Charsets.UTF_8)
        file
    }

    suspend fun exportEpub(context: Context, title: String, content: List<TextBlock>): File = withContext(Dispatchers.IO) {
        val file = File(context.cacheDir, "${title.replace(Regex("[^a-zA-Z0-9.-]"), "_")}.epub")
        val fos = FileOutputStream(file)
        val zos = ZipOutputStream(fos)

        fun writeEntry(name: String, data: ByteArray, stored: Boolean = false) {
            val entry = ZipEntry(name)
            if (stored) {
                entry.method = ZipEntry.STORED
                entry.size = data.size.toLong()
                entry.compressedSize = data.size.toLong()
                val crc32 = CRC32()
                crc32.update(data)
                entry.crc = crc32.value
            }
            zos.putNextEntry(entry)
            zos.write(data)
            zos.closeEntry()
        }

        // mimetype
        writeEntry("mimetype", "application/epub+zip".toByteArray(Charsets.UTF_8), stored = true)

        // container.xml
        val containerXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles>
                <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
              </rootfiles>
            </container>
        """.trimIndent()
        writeEntry("META-INF/container.xml", containerXml.toByteArray(Charsets.UTF_8))

        // content.opf
        val contentOpf = """
            <?xml version="1.0" encoding="UTF-8"?>
            <package version="2.0" xmlns="http://www.idpf.org/2007/opf" unique-identifier="BookId">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:title>${escapeHtml(title)}</dc:title>
                <dc:language>en</dc:language>
                <dc:identifier id="BookId">urn:uuid:12345</dc:identifier>
              </metadata>
              <manifest>
                <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                <item id="chapter1" href="chapter1.xhtml" media-type="application/xhtml+xml"/>
              </manifest>
              <spine toc="ncx">
                <itemref idref="chapter1"/>
              </spine>
            </package>
        """.trimIndent()
        writeEntry("OEBPS/content.opf", contentOpf.toByteArray(Charsets.UTF_8))

        // toc.ncx
        val tocNcx = """
            <?xml version="1.0" encoding="UTF-8"?>
            <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
              <head>
                <meta name="dtb:uid" content="urn:uuid:12345"/>
              </head>
              <docTitle><text>${escapeHtml(title)}</text></docTitle>
              <navMap>
                <navPoint id="navPoint-1" playOrder="1">
                  <navLabel><text>Start</text></navLabel>
                  <content src="chapter1.xhtml"/>
                </navPoint>
              </navMap>
            </ncx>
        """.trimIndent()
        writeEntry("OEBPS/toc.ncx", tocNcx.toByteArray(Charsets.UTF_8))

        // chapter1.xhtml
        val chapterHtml = buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            append("<!DOCTYPE html PUBLIC \"-//W3C//DTD XHTML 1.1//EN\" \"http://www.w3.org/TR/xhtml11/DTD/xhtml11.dtd\">\n")
            append("<html xmlns=\"http://www.w3.org/1999/xhtml\">\n")
            append("<head><title>${escapeHtml(title)}</title></head>\n")
            append("<body>\n")
            append("<h1>${escapeHtml(title)}</h1>\n")
            content.forEach { block ->
                if (block.isChapterHeading) {
                    append("<h2>${escapeHtml(block.text)}</h2>\n")
                } else {
                    append("<p>${escapeHtml(block.text)}</p>\n")
                }
            }
            append("</body>\n</html>")
        }
        writeEntry("OEBPS/chapter1.xhtml", chapterHtml.toByteArray(Charsets.UTF_8))

        zos.close()
        fos.close()
        file
    }

    private fun escapeHtml(text: String): String {
        return text.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")
    }
}
