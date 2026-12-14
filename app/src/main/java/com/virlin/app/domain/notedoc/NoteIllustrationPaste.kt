package com.virlin.app.domain.notedoc

import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/**
 * Safe paste recovery for AI "illustration" / citation cards (ChatGPT and similar).
 *
 * Interactive widgets (canvas / live diagrams) are almost never placed on the Android clipboard —
 * only surrounding text is. This layer never invents a fake interactive diagram. It only:
 * - keeps SVG drawings that the clipboard did include (as a durable CODE block),
 * - keeps SVG word labels,
 * - inserts an honest citation placeholder when HTML clearly had an illustration shell but no
 *   picture or drawing survived,
 * - appends separate clipboard image files the text paste would otherwise ignore.
 */
object NoteIllustrationPaste {
    /** Visible when the source showed an illustration that never reached the clipboard. */
    const val MISSING_CITATION =
        "Illustration (not included in the clipboard copy)"

    const val MAX_SVG_CHARS = 80_000
    private val SHAPE = Regex(
        "<(?:path|circle|ellipse|rect|line|polyline|polygon|use)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val ILLUSTRATION_SHELL = Regex(
        """(?:<(?:canvas)\b)|(?:\baria-label\s*=\s*["'][^"']*illustration)|(?:\bclass\s*=\s*["'][^"']*illustration)|(?:\bdata-(?:testid|type)\s*=\s*["'][^"']*illustration)""",
        RegexOption.IGNORE_CASE,
    )

    fun isSvgDrawing(block: NoteDocBlock): Boolean =
        block.type == NoteDocBlockType.CODE &&
            block.text.trimStart().startsWith("<svg", ignoreCase = true)

    fun isMissingCitation(block: NoteDocBlock): Boolean =
        block.type == NoteDocBlockType.QUOTE &&
            block.text.trim() == MISSING_CITATION

    /** IMAGE followed by a math equation — the ChatGPT-style collapsed citation card. */
    fun isCitationLead(block: NoteDocBlock, next: NoteDocBlock?): Boolean =
        block.type == NoteDocBlockType.IMAGE &&
            !block.imagePath.isNullOrBlank() &&
            next != null &&
            NoteMath.isEquation(next)

    fun isCitationTrail(block: NoteDocBlock, previous: NoteDocBlock?): Boolean =
        previous != null && isCitationLead(previous, block)

    /**
     * After ordinary HTML/Markdown import: recover drawings the walker kept only as words (or
     * dropped), mark missing illustration shells, and append any extra clipboard pictures.
     */
    fun enrich(
        html: String?,
        blocks: List<NoteDocBlock>,
        extraImagePaths: List<String> = emptyList(),
    ): List<NoteDocBlock> {
        var out = blocks
        if (!html.isNullOrBlank()) {
            out = recoverSvgDrawings(html, out)
            out = insertMissingCitation(html, out)
        }
        return appendExtraImages(out, extraImagePaths)
    }

    /** SVG → CODE drawing block (and keep word labels). Used by the HTML walker. */
    fun svgBlocks(svg: Element): List<NoteDocBlock> {
        val labels = svg.getElementsByTag("text").map { it.text().trim() }.filter(String::isNotEmpty)
        val labelBlock = if (labels.isEmpty()) null
        else NoteDocBlock(id = "", type = NoteDocBlockType.PARAGRAPH, text = labels.joinToString("\n"))
        val markup = svg.outerHtml()
        val drawing = codeDrawingFromMarkup(markup)
        return listOfNotNull(labelBlock, drawing)
    }

    /**
     * Turns raw SVG markup (a file, clipboard URI, or pasted source) into the same CODE drawing
     * block the HTML walker keeps. Null when the markup is empty, huge, or has no drawable shapes.
     */
    fun codeDrawingFromMarkup(markup: String): NoteDocBlock? {
        val svg = runCatching {
            Jsoup.parseBodyFragment(markup).selectFirst("svg")?.outerHtml()
        }.getOrNull() ?: return null
        if (svg.length !in 1..MAX_SVG_CHARS || !SHAPE.containsMatchIn(svg)) return null
        return NoteDocBlock(id = "", type = NoteDocBlockType.CODE, text = svg, mathMode = false)
    }

    fun htmlHintsMissingIllustration(html: String): Boolean =
        ILLUSTRATION_SHELL.containsMatchIn(html) ||
            (Regex("<svg\\b", RegexOption.IGNORE_CASE).containsMatchIn(html) &&
                Regex("<(?:path|circle|ellipse|rect|line|polyline|polygon)\\b", RegexOption.IGNORE_CASE)
                    .containsMatchIn(html).not() &&
                Regex("<text\\b", RegexOption.IGNORE_CASE).containsMatchIn(html).not())

    private fun recoverSvgDrawings(html: String, blocks: List<NoteDocBlock>): List<NoteDocBlock> {
        if (blocks.any(::isSvgDrawing)) return blocks
        val recovered = runCatching {
            Jsoup.parseBodyFragment(html).select("svg").flatMap(::svgBlocks)
        }.getOrDefault(emptyList())
        if (recovered.isEmpty()) return blocks
        // Prefer drawings/labels that the first pass already kept as paragraph labels only —
        // replace those label-only paragraphs when the recovered set is richer.
        val already = blocks.map { contentKey(it) }.toHashSet()
        val fresh = recovered.filter { contentKey(it) !in already && it.type == NoteDocBlockType.CODE }
        if (fresh.isEmpty()) return blocks
        val firstMath = blocks.indexOfFirst { NoteMath.isEquation(it) }
        val at = if (firstMath >= 0) firstMath else blocks.size
        return blocks.take(at) + fresh + blocks.drop(at)
    }

    private fun insertMissingCitation(html: String, blocks: List<NoteDocBlock>): List<NoteDocBlock> {
        if (!htmlHintsMissingIllustration(html)) return blocks
        if (blocks.any { it.type == NoteDocBlockType.IMAGE || isSvgDrawing(it) || isMissingCitation(it) })
            return blocks
        val stub = NoteDocBlock(id = "", type = NoteDocBlockType.QUOTE, text = MISSING_CITATION)
        val firstMath = blocks.indexOfFirst { NoteMath.isEquation(it) }
        return if (firstMath >= 0) blocks.take(firstMath) + stub + blocks.drop(firstMath)
        else blocks + stub
    }

    private fun appendExtraImages(blocks: List<NoteDocBlock>, paths: List<String>): List<NoteDocBlock> {
        val existing = blocks.mapNotNull { it.imagePath }.toHashSet()
        val fresh = paths.filter { it.isNotBlank() && it !in existing }
            .map { NoteDocBlock(id = "", type = NoteDocBlockType.IMAGE, imagePath = it) }
        if (fresh.isEmpty()) return blocks
        val firstMath = blocks.indexOfFirst { NoteMath.isEquation(it) }
        return if (firstMath >= 0) blocks.take(firstMath) + fresh + blocks.drop(firstMath)
        else blocks + fresh
    }

    private fun contentKey(block: NoteDocBlock): String =
        (block.text + block.imagePath.orEmpty()).filter(Char::isLetterOrDigit).lowercase()
}
