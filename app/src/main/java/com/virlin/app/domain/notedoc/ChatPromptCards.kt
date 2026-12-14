package com.virlin.app.domain.notedoc

/**
 * Recognises chat assistants' copyable prompt cards in an already-parsed paste.
 *
 * Baseline (GitHub `749633c` / Virlin-Android-App notes prompt-card paste): a trailing
 * **"Copy prompt"** label wraps the text blocks above it into one PROMPT block; the short
 * header line becomes the title. Pastes without that label were left unchanged.
 *
 * ChatGPT Writing cards have since moved the chrome to a header (**Writing** + **Copy** /
 * **Share**, often icon-only via aria-label) and Android copies often drop that chrome. This
 * object keeps the GitHub behaviour and adds only what those modern pastes need:
 * - SVG / citation images beside the card do not stop recognition
 * - one-line code snippets (hash / filename) inside the card are absorbed; multi-line fences,
 *   math, headings and tables still stop absorption
 * - Writing + Copy/Share header cards collect the body below the buttons
 * - when chrome is missing, a *focused* "… prompt" heading plus a card title line (or snippets)
 *   still rebuilds the card; chat lead-in stays outside
 */
internal object ChatPromptCards {
    private val BODY_TYPES = setOf(NoteDocBlockType.PARAGRAPH, NoteDocBlockType.BULLET,
        NoteDocBlockType.NUMBERED, NoteDocBlockType.CHECKLIST, NoteDocBlockType.QUOTE)

    /** Matches IFET / Cursor handoff headings like "Give Cursor this focused completion prompt". */
    private val FOCUSED_PROMPT_HEADING = Regex(
        """(?i)\b(?:give|focused|follow-?up|completion)\b.*\bprompt\b|\bprompt\b.*\b(?:give|focused|follow-?up|completion)\b""",
    )

    fun group(blocks: List<NoteDocBlock>): List<NoteDocBlock> {
        val marked = groupByMarkers(expandTrailingMarkers(blocks))
        return groupByPromptHeading(marked)
    }

    // —— GitHub baseline path (marker above / beside body), with modern absorb rules ——

    private fun groupByMarkers(source: List<NoteDocBlock>): List<NoteDocBlock> {
        if (source.none { isClassicMarker(it) || isLooseCopy(it) }) return source
        val out = ArrayList<NoteDocBlock>(source.size)
        var i = 0
        while (i < source.size) {
            val block = source[i]
            val next = source.getOrNull(i + 1)
            if (!isActiveMarker(block, out.lastOrNull(), next)) {
                out += block
                i++
                continue
            }
            var after = i + 1
            if (next != null && isShareChrome(next)) after = i + 2

            var start = out.size
            while (start > 0) {
                val prev = out[start - 1]
                if (isClassicMarker(prev) || isLooseCopy(prev) || isShareChrome(prev)) break
                if (isAbsorbable(prev)) {
                    start--
                    continue
                }
                break
            }
            val above = out.subList(start, out.size).toList()
            val labelAt = above.indices.firstOrNull { isLabel(above[it]) }
            val aboveBody = when {
                labelAt != null -> above.drop(labelAt + 1)
                else -> above
            }.filter { !isShareChrome(it) && !isLooseCopy(it) && !isClassicMarker(it) }

            val forward = mutableListOf<NoteDocBlock>()
            if (aboveBody.none { isPromptContent(it) }) {
                var seenSnippet = false
                while (after < source.size) {
                    val n = source[after]
                    if (isActiveMarker(n, forward.lastOrNull() ?: above.lastOrNull(),
                            source.getOrNull(after + 1))) break
                    if (isShareChrome(n)) { after++; continue }
                    if (seenSnippet && isTerminalProse(n)) break
                    if (isAbsorbable(n)) {
                        if (isPromptSnippetCode(n)) seenSnippet = true
                        forward += n
                        after++
                        continue
                    }
                    break
                }
            }
            val rawBody = if (forward.isNotEmpty()) forward else aboveBody
            val body = rawBody.filter { isPromptContent(it) }
            val peeled = rawBody.filter { isSkippableBesidePrompt(it) }
            if (body.isEmpty()) {
                out += block
                i++
                continue
            }
            val keep = when {
                labelAt != null -> above.take(labelAt)
                forward.isNotEmpty() -> above.filter {
                    !isLabel(it) && !isShareChrome(it) && !isLooseCopy(it) && !isClassicMarker(it)
                }
                else -> emptyList()
            }
            val title = when {
                labelAt != null -> above[labelAt].text.trim()
                forward.isNotEmpty() -> above.lastOrNull(::isLabel)?.text?.trim()
                else -> null
            }
            repeat(out.size - start) { out.removeAt(out.lastIndex) }
            out += keep
            out += peeled
            out += prompt(title, body)
            i = after
        }
        return out
    }

    /**
     * Chrome-less Android paste: focused "… prompt" heading + card title (or snippets).
     * Does not run when a marker pass already produced a PROMPT in that region.
     */
    private fun groupByPromptHeading(blocks: List<NoteDocBlock>): List<NoteDocBlock> {
        if (blocks.none { isFocusedPromptHeading(it) }) return blocks
        val out = ArrayList<NoteDocBlock>(blocks.size)
        var i = 0
        while (i < blocks.size) {
            val block = blocks[i]
            if (!isFocusedPromptHeading(block)) {
                out += block
                i++
                continue
            }
            out += block
            i++
            val region = mutableListOf<NoteDocBlock>()
            while (i < blocks.size && !isHeading(blocks[i]) && blocks[i].type != NoteDocBlockType.PROMPT) {
                val next = blocks[i]
                if (isClassicMarker(next) || isLooseCopy(next) || isShareChrome(next)) {
                    i++
                    continue
                }
                region += next
                i++
            }
            val labelAt = region.indexOfFirst { isLabel(it) }
            val hasSnippets = region.any(::isPromptSnippetCode)
            if (labelAt < 0 && !hasSnippets) {
                out += region
                continue
            }

            // Card title line (Writing / TASK …) or, for snippet-only regions, optional lead-in skip.
            val leadEnd: Int
            val bodyStart: Int
            val cardTitle: String?
            if (labelAt >= 0) {
                leadEnd = labelAt
                bodyStart = labelAt + 1
                cardTitle = region[labelAt].text.trim()
            } else {
                leadEnd = if (region.size >= 2 && isTerminalProse(region[0]) && isTerminalProse(region[1])) 1 else 0
                bodyStart = leadEnd
                cardTitle = null
            }

            var end = region.size
            val lastSnippet = region.indexOfLast(::isPromptSnippetCode)
            if (lastSnippet >= bodyStart) {
                var j = lastSnippet + 1
                while (j < region.size && !isTerminalProse(region[j]) && isAbsorbable(region[j])) j++
                end = j
            }
            end = end.coerceAtLeast(bodyStart)

            val lead = region.subList(0, leadEnd)
            val bodyBlocks = region.subList(bodyStart, end)
            val afterRegion = region.subList(end, region.size)
            val body = bodyBlocks.filter { isPromptContent(it) }
            val peeled = bodyBlocks.filter { isSkippableBesidePrompt(it) }
            if (body.isEmpty()) {
                out += region
            } else {
                out += lead
                out += peeled
                out += prompt(cardTitle, body)
                out += afterRegion
            }
        }
        return out
    }

    private fun isHeading(block: NoteDocBlock) =
        block.type == NoteDocBlockType.HEADING_1 ||
            block.type == NoteDocBlockType.HEADING_2 ||
            block.type == NoteDocBlockType.HEADING_3

    private fun isFocusedPromptHeading(block: NoteDocBlock) =
        isHeading(block) && FOCUSED_PROMPT_HEADING.containsMatchIn(block.text)

    private fun isAbsorbable(block: NoteDocBlock): Boolean =
        block.type in BODY_TYPES || isSkippableBesidePrompt(block) || isPromptSnippetCode(block)

    private fun isPromptContent(block: NoteDocBlock): Boolean =
        block.type in BODY_TYPES || isPromptSnippetCode(block)

    private fun isSkippableBesidePrompt(block: NoteDocBlock): Boolean =
        NoteIllustrationPaste.isSvgDrawing(block) ||
            block.type == NoteDocBlockType.IMAGE ||
            NoteIllustrationPaste.isMissingCitation(block)

    private fun isPromptSnippetCode(block: NoteDocBlock): Boolean {
        if (block.type != NoteDocBlockType.CODE || block.mathMode == true) return false
        if (NoteIllustrationPaste.isSvgDrawing(block)) return false
        val text = block.text.trimEnd()
        return text.isNotEmpty() && '\n' !in text && text.length <= 200
    }

    private fun isClassicMarker(block: NoteDocBlock) =
        block.type == NoteDocBlockType.PARAGRAPH &&
            block.text.trim().equals("copy prompt", ignoreCase = true)

    private fun isLooseCopy(block: NoteDocBlock) =
        block.type == NoteDocBlockType.PARAGRAPH &&
            block.text.trim().equals("copy", ignoreCase = true)

    private fun isShareChrome(block: NoteDocBlock) =
        block.type == NoteDocBlockType.PARAGRAPH &&
            block.text.trim().equals("share", ignoreCase = true)

    private fun isActiveMarker(
        block: NoteDocBlock,
        previous: NoteDocBlock?,
        next: NoteDocBlock?,
    ): Boolean {
        if (isClassicMarker(block)) return true
        if (!isLooseCopy(block)) return false
        return (previous != null && isLabel(previous)) || (next != null && isShareChrome(next))
    }

    private fun trailingMarker(block: NoteDocBlock): Boolean {
        if (block.type != NoteDocBlockType.PARAGRAPH || '\n' !in block.text) return false
        val lines = block.text.trimEnd().lines()
        return lines.size > 1 && lines.last().trim().equals("copy prompt", ignoreCase = true)
    }

    private fun expandTrailingMarkers(blocks: List<NoteDocBlock>): List<NoteDocBlock> = blocks.flatMap { block ->
        if (!trailingMarker(block)) return@flatMap listOf(block)
        val text = block.text.trimEnd()
        val head = text.substring(0, text.lastIndexOf('\n')).trimEnd()
        listOf(block.copy(text = head, runs = NoteRuns.normalize(block.runs, head.length)),
            NoteDocBlock(id = "", type = NoteDocBlockType.PARAGRAPH, text = "Copy prompt"))
    }

    private fun isLabel(block: NoteDocBlock): Boolean {
        if (block.type != NoteDocBlockType.PARAGRAPH) return false
        val text = block.text.trim()
        return text.isNotEmpty() && text.length <= 60 && '\n' !in text && text.any(Char::isLetter) &&
            text.last() !in ".!?:;,"
    }

    private fun isTerminalProse(block: NoteDocBlock): Boolean {
        if (block.type != NoteDocBlockType.PARAGRAPH) return false
        val text = block.text.trim()
        return text.length > 20 && text.last() in ".!?"
    }

    private fun prompt(title: String?, body: List<NoteDocBlock>): NoteDocBlock {
        val text = StringBuilder()
        val runs = ArrayList<NoteDocRun>()
        var number = 0
        body.forEachIndexed { index, block ->
            val listItem = block.type != NoteDocBlockType.PARAGRAPH &&
                block.type != NoteDocBlockType.QUOTE &&
                block.type != NoteDocBlockType.CODE
            if (index > 0) text.append(if (listItem && body[index - 1].type == block.type) "\n" else "\n\n")
            number = if (block.type == NoteDocBlockType.NUMBERED) {
                if (index > 0 && body[index - 1].type == NoteDocBlockType.NUMBERED) number + 1 else 1
            } else 0
            val prefix = "  ".repeat(block.indent.coerceAtLeast(0)) + when (block.type) {
                NoteDocBlockType.BULLET -> "- "
                NoteDocBlockType.NUMBERED -> "$number. "
                NoteDocBlockType.CHECKLIST -> if (block.checked) "- [x] " else "- [ ] "
                else -> ""
            }
            text.append(prefix)
            val offset = text.length
            text.append(block.text)
            block.runs.forEach { runs += it.copy(start = it.start + offset, end = it.end + offset) }
        }
        val value = text.toString()
        return NoteDocBlock(id = "", type = NoteDocBlockType.PROMPT, text = value,
            runs = NoteRuns.normalize(runs, value.length), promptTitle = title)
    }
}
