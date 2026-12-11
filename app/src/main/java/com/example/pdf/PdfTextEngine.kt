package com.example.pdf

import android.util.LruCache
import com.example.model.NormRect
import com.example.model.PdfOutlineItem
import com.example.model.PdfSearchResult
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

data class PdfGlyphBox(
    val charIndex: Int,
    val char: Char,
    val rect: NormRect
)

data class PdfWordSpan(
    val text: String,
    val startCharIndex: Int,
    val endCharIndex: Int,
    val rect: NormRect
)

data class PdfPageTextData(
    val pageIndex: Int,
    val fullText: String,
    val glyphs: List<PdfGlyphBox>,
    val words: List<PdfWordSpan>
) {
    fun buildSelectionRects(startChar: Int, endChar: Int): List<NormRect> {
        if (glyphs.isEmpty()) return emptyList()
        val lo = minOf(startChar, endChar).coerceIn(0, glyphs.lastIndex)
        val hi = maxOf(startChar, endChar).coerceIn(0, glyphs.lastIndex)
        val slice = glyphs.subList(lo, hi + 1).filter { !it.char.isWhitespace() }
        if (slice.isEmpty()) return emptyList()

        // Group glyphs into line-level bounding boxes
        val lines = mutableListOf<MutableList<PdfGlyphBox>>()
        for (g in slice) {
            val lastLine = lines.lastOrNull()
            if (lastLine == null) {
                lines.add(mutableListOf(g))
            } else {
                val avgMidY = lastLine.map { (it.rect.top + it.rect.bottom) / 2f }.average().toFloat()
                val avgH = lastLine.map { it.rect.height }.average().toFloat().coerceAtLeast(0.01f)
                val curMidY = (g.rect.top + g.rect.bottom) / 2f
                if (kotlin.math.abs(curMidY - avgMidY) <= avgH * 0.65f) {
                    lastLine.add(g)
                } else {
                    lines.add(mutableListOf(g))
                }
            }
        }
        return lines.map { line ->
            NormRect(
                left = line.minOf { it.rect.left },
                top = line.minOf { it.rect.top },
                right = line.maxOf { it.rect.right },
                bottom = line.maxOf { it.rect.bottom }
            )
        }
    }

    fun extractTextRange(startChar: Int, endChar: Int): String {
        if (glyphs.isEmpty()) return ""
        val lo = minOf(startChar, endChar).coerceIn(0, glyphs.lastIndex)
        val hi = maxOf(startChar, endChar).coerceIn(0, glyphs.lastIndex)
        return glyphs.subList(lo, hi + 1).joinToString("") { it.char.toString() }.trim()
    }

    fun findWordAt(nx: Float, ny: Float): PdfWordSpan? {
        // Exact match first
        words.firstOrNull { it.rect.contains(nx, ny, padding = 0.012f) }?.let { return it }
        // Fallback nearest word within reasonable distance
        return words.minByOrNull { word ->
            val dx = (word.rect.centerX - nx)
            val dy = (word.rect.centerY - ny)
            dx * dx + dy * dy
        }?.takeIf { word ->
            val dx = kotlin.math.abs(word.rect.centerX - nx)
            val dy = kotlin.math.abs(word.rect.centerY - ny)
            dx < 0.08f && dy < 0.04f
        }
    }

    fun findNearestCharIndex(nx: Float, ny: Float): Int? {
        if (glyphs.isEmpty()) return null
        val candidates = glyphs.filter { !it.char.isWhitespace() }.ifEmpty { glyphs }
        val sameLineCandidates = candidates.filter { g ->
            val halfBand = g.rect.height.coerceAtLeast(0.015f) * 1.15f
            kotlin.math.abs(g.rect.centerY - ny) <= halfBand
        }
        val pool = sameLineCandidates.ifEmpty { candidates }
        return pool.minByOrNull { g ->
            val dx = g.rect.centerX - nx
            val dy = g.rect.centerY - ny
            dx * dx + dy * dy * 9f
        }?.charIndex
    }
}

class PdfTextEngine(
    private val pdfFile: File,
    private val cacheDir: File? = null
) {

    private val pageCache = LruCache<Int, PdfPageTextData>(12)

    private fun getCachedPage(pageIndex: Int): PdfPageTextData? =
        synchronized(pageCache) { pageCache.get(pageIndex) }

    private fun putCachedPage(pageIndex: Int, data: PdfPageTextData) {
        synchronized(pageCache) { pageCache.put(pageIndex, data) }
    }

    private fun openDocument(): PDDocument {
        val memorySetting = MemoryUsageSetting.setupTempFileOnly().apply {
            if (cacheDir != null && (cacheDir.exists() || cacheDir.mkdirs())) {
                tempDir = cacheDir
            }
        }
        return PDDocument.load(pdfFile, memorySetting)
    }

    suspend fun getPageText(pageIndex: Int): PdfPageTextData = withContext(Dispatchers.IO) {
        getCachedPage(pageIndex)?.let { return@withContext it }
        try {
            openDocument().use { document ->
                if (pageIndex !in 0 until document.numberOfPages) {
                    return@withContext PdfPageTextData(pageIndex, "", emptyList(), emptyList())
                }
                val extracted = extractSinglePage(document, pageIndex)
                putCachedPage(pageIndex, extracted)
                extracted
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            PdfPageTextData(pageIndex, "", emptyList(), emptyList())
        }
    }

    suspend fun searchDocument(query: String): List<PdfSearchResult> = withContext(Dispatchers.IO) {
        val needle = query.trim()
        if (needle.isEmpty()) return@withContext emptyList()
        val results = mutableListOf<PdfSearchResult>()

        try {
            openDocument().use { document ->
                val count = document.numberOfPages
                for (pageIndex in 0 until count) {
                    coroutineContext.ensureActive()
                    val pageData = getCachedPage(pageIndex) ?: extractSinglePage(document, pageIndex).also {
                        putCachedPage(pageIndex, it)
                    }
                    val haystack = pageData.fullText
                    var searchFrom = 0
                    while (searchFrom < haystack.length) {
                        val idx = haystack.indexOf(needle, startIndex = searchFrom, ignoreCase = true)
                        if (idx < 0) break
                        val snippetStart = (idx - 28).coerceAtLeast(0)
                        val snippetEnd = (idx + needle.length + 36).coerceAtMost(haystack.length)
                        val prefix = if (snippetStart > 0) "…" else ""
                        val suffix = if (snippetEnd < haystack.length) "…" else ""
                        val snippet = prefix + haystack.substring(snippetStart, snippetEnd).replace('\n', ' ') + suffix
                        val rects = pageData.buildSelectionRects(idx, (idx + needle.length - 1).coerceAtLeast(idx))
                        results.add(PdfSearchResult(pageIndex, snippet, rects))
                        searchFrom = idx + needle.length
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
        }
        results
    }

    suspend fun extractOutline(): List<PdfOutlineItem> = withContext(Dispatchers.IO) {
        val items = mutableListOf<PdfOutlineItem>()
        try {
            openDocument().use { document ->
                val outline = document.documentCatalog?.documentOutline ?: return@withContext emptyList()
                fun walk(node: PDOutlineItem?, depth: Int) {
                    var current = node
                    while (current != null) {
                        val title = current.title?.trim().orEmpty()
                        val pageIdx = try {
                            val dest = current.findDestinationPage(document)
                            if (dest != null) document.pages.indexOf(dest) else {
                                val rawDest = current.destination
                                if (rawDest is PDPageDestination) {
                                    rawDest.retrievePageNumber().coerceAtLeast(0)
                                } else -1
                            }
                        } catch (_: Exception) {
                            -1
                        }
                        if (title.isNotBlank() && pageIdx >= 0) {
                            items.add(PdfOutlineItem(title, pageIdx, depth))
                        }
                        walk(current.firstChild, depth + 1)
                        current = current.nextSibling
                    }
                }
                walk(outline.firstChild, 0)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
        }
        items
    }

    private fun extractSinglePage(document: PDDocument, pageIndex: Int): PdfPageTextData {
        val page = document.getPage(pageIndex)
        val cropBox = page.cropBox ?: page.mediaBox
        val pageWidth = cropBox.width.coerceAtLeast(1f)
        val pageHeight = cropBox.height.coerceAtLeast(1f)
        val rotation = page.rotation
        val visualWidth = if (rotation % 180 == 0) pageWidth else pageHeight
        val visualHeight = if (rotation % 180 == 0) pageHeight else pageWidth

        val glyphs = mutableListOf<PdfGlyphBox>()
        val textBuilder = StringBuilder()

        val stripper = object : PDFTextStripper() {
            override fun writeString(text: String, textPositions: MutableList<TextPosition>) {
                for (tp in textPositions) {
                    val ch = tp.unicode?.firstOrNull() ?: continue
                    val x = (tp.xDirAdj / visualWidth).coerceIn(0f, 1f)
                    val h = (tp.heightDir.coerceAtLeast(8f) / visualHeight).coerceIn(0.006f, 0.25f)
                    val w = (tp.widthDirAdj.coerceAtLeast(2f) / visualWidth).coerceIn(0.002f, 0.5f)
                    val bottom = (tp.yDirAdj / visualHeight).coerceIn(0f, 1f)
                    val top = (bottom - h).coerceIn(0f, bottom)
                    val right = (x + w).coerceIn(x, 1f)
                    val idx = glyphs.size
                    glyphs.add(PdfGlyphBox(idx, ch, NormRect(x, top, right, bottom)))
                    textBuilder.append(ch)
                }
            }

            override fun writeWordSeparator() {
                val idx = glyphs.size
                val prevRect = glyphs.lastOrNull()?.rect ?: NormRect(0f, 0f, 0f, 0f)
                glyphs.add(PdfGlyphBox(idx, ' ', prevRect))
                textBuilder.append(' ')
            }

            override fun writeLineSeparator() {
                val idx = glyphs.size
                val prevRect = glyphs.lastOrNull()?.rect ?: NormRect(0f, 0f, 0f, 0f)
                glyphs.add(PdfGlyphBox(idx, '\n', prevRect))
                textBuilder.append('\n')
            }
        }
        stripper.startPage = pageIndex + 1
        stripper.endPage = pageIndex + 1
        stripper.sortByPosition = true
        stripper.getText(document)

        // Build word spans from contiguous non-whitespace glyphs
        val words = mutableListOf<PdfWordSpan>()
        var wordStart = -1
        for (i in glyphs.indices) {
            val g = glyphs[i]
            if (!g.char.isWhitespace()) {
                if (wordStart < 0) wordStart = i
            } else if (wordStart >= 0) {
                addWordSpan(glyphs, wordStart, i - 1, words)
                wordStart = -1
            }
        }
        if (wordStart >= 0) {
            addWordSpan(glyphs, wordStart, glyphs.lastIndex, words)
        }

        return PdfPageTextData(
            pageIndex = pageIndex,
            fullText = textBuilder.toString(),
            glyphs = glyphs,
            words = words
        )
    }

    private fun addWordSpan(
        glyphs: List<PdfGlyphBox>,
        start: Int,
        end: Int,
        out: MutableList<PdfWordSpan>
    ) {
        val slice = glyphs.subList(start, end + 1)
        val wordText = slice.joinToString("") { it.char.toString() }
        val rect = NormRect(
            left = slice.minOf { it.rect.left },
            top = slice.minOf { it.rect.top },
            right = slice.maxOf { it.rect.right },
            bottom = slice.maxOf { it.rect.bottom }
        )
        out.add(PdfWordSpan(wordText, start, end, rect))
    }
}
