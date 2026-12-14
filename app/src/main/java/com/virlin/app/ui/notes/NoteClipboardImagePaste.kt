package com.virlin.app.ui.notes

import android.content.Context
import android.graphics.Color as AndroidColor
import android.graphics.Typeface as AndroidTypeface
import android.net.Uri
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.Layout
import android.text.Spannable
import android.text.SpannableString
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.EditText
import android.widget.TextView
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import com.virlin.app.data.noteimage.NoteImageStore
import com.virlin.app.domain.notedoc.NoteDocMark
import com.virlin.app.domain.notedoc.NoteDocRun
import com.virlin.app.domain.notedoc.NoteIllustrationPaste

/**
 * Clipboard / IME picture paste for note text fields on Compose BOM 2024.06.
 *
 * Value-based Compose BasicTextField never advertises image MIME types, so OEM clipboard
 * panels reject the paste. An EditText that wraps its InputConnection advertises those MIME
 * types and delivers:
 * - raster pictures through [NoteImageStore] → [NotesViewModel.insertImages]
 * - SVG drawings as CODE blocks → [NotesViewModel.insertSvgDrawings]
 * Text / HTML paste keep using the same ViewModel path.
 */
internal data class NoteClipboardVisuals(
    val imagePaths: List<String> = emptyList(),
    val svgMarkups: List<String> = emptyList(),
) {
    val hasContent: Boolean get() = imagePaths.isNotEmpty() || svgMarkups.isNotEmpty()
}

internal object NoteClipboardImagePasteHost {
    val MIME_TYPES: Array<String> = arrayOf(
        "image/*",
        "image/png",
        "image/jpeg",
        "image/jpg",
        "image/webp",
        "image/gif",
        "image/heic",
        "image/heif",
        "image/svg+xml",
        "image/svg",
    )

    private const val MAX_SVG_READ_BYTES = NoteIllustrationPaste.MAX_SVG_CHARS

    /** Import clipboard image URIs into durable note image names (raster only). */
    fun importUris(context: Context, uris: List<Uri>): Pair<List<String>, String?> {
        val (visuals, error) = importVisualUris(context, uris)
        return visuals.imagePaths to error
    }

    /**
     * Import clipboard URIs as raster images and/or SVG drawings. SVGs are kept as markup for
     * CODE drawing blocks — [NoteImageStore] cannot decode them as bitmaps.
     */
    fun importVisualUris(context: Context, uris: List<Uri>): Pair<NoteClipboardVisuals, String?> {
        val images = ArrayList<String>()
        val svgs = ArrayList<String>()
        var error: String? = null
        for (uri in uris) {
            when {
                isSvgUri(context, uri) || peekLooksLikeSvg(context, uri) -> {
                    val markup = runCatching { readSvgMarkup(context, uri) }.getOrElse {
                        error = it.message ?: "Could not paste the SVG drawing"
                        null
                    }
                    val drawing = markup?.let { NoteIllustrationPaste.codeDrawingFromMarkup(it) }
                    if (drawing != null) svgs += drawing.text
                    else if (markup != null) error = "That SVG has no drawable shapes to paste"
                    else if (error == null) error = "Could not paste the SVG drawing"
                }
                else -> {
                    runCatching { NoteImageStore.import(context, uri) }
                        .onSuccess { images += it }
                        .onFailure { error = it.message ?: "Could not paste the picture" }
                }
            }
        }
        return NoteClipboardVisuals(images, svgs.distinct()) to error
    }

    /** Raster images, SVG files, and SVG source text currently on the system clipboard. */
    fun importClipboardVisuals(context: Context): Pair<NoteClipboardVisuals, String?> {
        val clip = context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip
            ?: return NoteClipboardVisuals() to "The clipboard no longer holds a picture."
        val uris = NoteClipboardImages.imageUris(context, clip)
        val (fromUris, uriError) = importVisualUris(context, uris)
        val fromText = svgMarkupsFromClipText(clip)
        val merged = NoteClipboardVisuals(
            imagePaths = fromUris.imagePaths,
            svgMarkups = (fromUris.svgMarkups + fromText).distinct(),
        )
        val error = when {
            merged.hasContent -> uriError
            uriError != null -> uriError
            else -> "The clipboard no longer holds a picture or SVG drawing."
        }
        return merged to if (!merged.hasContent) error else uriError
    }

    fun isImageUri(context: Context, uri: Uri): Boolean {
        if (uri.scheme != "content" && uri.scheme != "file") return false
        val type = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        return type == null || type.startsWith("image/")
    }

    fun isSvgUri(context: Context, uri: Uri): Boolean {
        val type = runCatching { context.contentResolver.getType(uri) }.getOrNull()?.lowercase()
        if (type == "image/svg+xml" || type == "image/svg") return true
        if (type == "text/xml" && uri.toString().contains(".svg", ignoreCase = true)) return true
        val path = uri.lastPathSegment.orEmpty()
        return path.endsWith(".svg", ignoreCase = true)
    }

    fun readSvgMarkup(context: Context, uri: Uri): String {
        val input = context.contentResolver.openInputStream(uri) ?: error("Cannot open SVG")
        return input.bufferedReader().use { reader ->
            val buffer = StringBuilder()
            val chunk = CharArray(8_192)
            var total = 0
            while (true) {
                val n = reader.read(chunk)
                if (n < 0) break
                total += n
                require(total <= MAX_SVG_READ_BYTES) {
                    "SVG drawing is too large (${NoteIllustrationPaste.MAX_SVG_CHARS} characters maximum)"
                }
                buffer.append(chunk, 0, n)
            }
            buffer.toString()
        }
    }

    private fun peekLooksLikeSvg(context: Context, uri: Uri): Boolean {
        if (isSvgUri(context, uri)) return true
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val bytes = ByteArray(256)
                val n = input.read(bytes)
                if (n <= 0) return@use false
                val head = bytes.decodeToString(0, n).trimStart()
                head.startsWith("<svg", ignoreCase = true) ||
                    (head.startsWith("<?xml", ignoreCase = true) &&
                        head.contains("<svg", ignoreCase = true))
            } == true
        }.getOrDefault(false)
    }

    private fun svgMarkupsFromClipText(clip: android.content.ClipData): List<String> {
        val out = ArrayList<String>()
        for (i in 0 until clip.itemCount) {
            val item = clip.getItemAt(i)
            val candidates = listOfNotNull(item.text?.toString(), item.htmlText)
            for (raw in candidates) {
                val drawing = NoteIllustrationPaste.codeDrawingFromMarkup(raw) ?: continue
                out += drawing.text
            }
        }
        return out.distinct()
    }
}

/**
 * Multiline note editor that accepts image commitContent / receive-content while preserving
 * normal typing. Created once per block and updated from Compose.
 */
internal class NoteImageCapableEditText(context: Context) : EditText(context) {
    var onVisualsImported: ((NoteClipboardVisuals) -> Unit)? = null
    var onImageFailure: ((String) -> Unit)? = null
    var onBackspaceAtStart: (() -> Boolean)? = null
    var onTextEdited: ((String, TextRange) -> Unit)? = null
    var suppressCallbacks: Boolean = false
    /** Last text + run/token style fingerprint applied from Compose, to avoid caret fights. */
    var appliedStyleKey: Triple<String, Int, Int>? = null

    private val watcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) {
            if (suppressCallbacks) return
            val next = s?.toString().orEmpty()
            onTextEdited?.invoke(
                next,
                TextRange(
                    selectionStart.coerceIn(0, next.length),
                    selectionEnd.coerceIn(0, next.length),
                ),
            )
        }
    }

    init {
        setBackgroundColor(AndroidColor.TRANSPARENT)
        setPadding(0, 0, 0, 0)
        minHeight = 0
        includeFontPadding = false
        setHorizontallyScrolling(false)
        isSingleLine = false
        maxLines = Integer.MAX_VALUE
        inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_FLAG_NO_ENTER_ACTION
        addTextChangedListener(watcher)
        ViewCompat.setOnReceiveContentListener(this, NoteClipboardImagePasteHost.MIME_TYPES) { _, payload ->
            val uris = ArrayList<Uri>()
            val split = payload.partition { item ->
                val uri = item.uri ?: return@partition false
                if (!NoteClipboardImagePasteHost.isImageUri(context, uri)) return@partition false
                uris += uri
                true
            }
            if (uris.isNotEmpty()) {
                val (visuals, error) = NoteClipboardImagePasteHost.importVisualUris(context, uris)
                if (visuals.hasContent) onVisualsImported?.invoke(visuals)
                if (error != null) onImageFailure?.invoke(error)
            }
            split.second
        }
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val base = super.onCreateInputConnection(outAttrs) ?: return null
        EditorInfoCompat.setContentMimeTypes(outAttrs, NoteClipboardImagePasteHost.MIME_TYPES)
        return InputConnectionCompat.createWrapper(this, base, outAttrs)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DEL && selectionStart == 0 && selectionEnd == 0) {
            if (onBackspaceAtStart?.invoke() == true) return true
        }
        return super.onKeyDown(keyCode, event)
    }

    fun setDocumentText(
        text: String,
        runs: List<NoteDocRun>,
        accent: Color,
        tokens: List<CodeToken>,
        blockBold: Boolean = false,
    ) {
        suppressCallbacks = true
        val styled = spannableForNoteText(text, runs, accent, tokens, blockBold = blockBold)
        // SPANNABLE keeps bold / italic / highlight marks while the field stays editable.
        setText(styled, TextView.BufferType.SPANNABLE)
        suppressCallbacks = false
    }

    fun applyTextStyle(textStyle: TextStyle) {
        val weight = textStyle.fontWeight?.weight ?: FontWeight.Normal.weight
        val style = when {
            textStyle.fontFamily == FontFamily.Monospace && weight >= FontWeight.Medium.weight ->
                AndroidTypeface.create(AndroidTypeface.MONOSPACE, AndroidTypeface.BOLD)
            textStyle.fontFamily == FontFamily.Monospace -> AndroidTypeface.MONOSPACE
            weight >= FontWeight.Bold.weight ->
                AndroidTypeface.create(AndroidTypeface.DEFAULT, AndroidTypeface.BOLD)
            weight >= FontWeight.Medium.weight ->
                // Headings use SemiBold in Compose; Android maps that to bold so H1–H5 match
                // the multi-select / reading projection.
                AndroidTypeface.create(AndroidTypeface.DEFAULT, AndroidTypeface.BOLD)
            else -> AndroidTypeface.create(AndroidTypeface.DEFAULT, AndroidTypeface.NORMAL)
        }
        typeface = style
        gravity = when (textStyle.textAlign) {
            TextAlign.Center -> Gravity.CENTER_HORIZONTAL
            TextAlign.End, TextAlign.Right -> Gravity.END
            else -> Gravity.START
        } or Gravity.TOP
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            justificationMode = if (textStyle.textAlign == TextAlign.Justify) {
                Layout.JUSTIFICATION_MODE_INTER_WORD
            } else {
                Layout.JUSTIFICATION_MODE_NONE
            }
        }
    }

    fun setDocumentSelection(selection: TextRange) {
        suppressCallbacks = true
        val length = text?.length ?: 0
        val start = selection.start.coerceIn(0, length)
        val end = selection.end.coerceIn(0, length)
        runCatching { setSelection(start, end) }
        suppressCallbacks = false
    }
}

/**
 * Apply stored note runs (and optional code tokens) as Android spans for the EditText.
 * [blockBold] mirrors Compose heading SemiBold so H1–H5 match multi-select / reading view.
 */
internal fun spannableForNoteText(
    text: String,
    runs: List<NoteDocRun>,
    accent: Color,
    tokens: List<CodeToken> = emptyList(),
    blockBold: Boolean = false,
): Spannable {
    val spannable = SpannableString(text)
    if (blockBold && text.isNotEmpty()) {
        spannable.setSpan(
            StyleSpan(AndroidTypeface.BOLD),
            0,
            text.length,
            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
    }
    tokens.forEach { token ->
        val start = token.start.coerceIn(0, text.length)
        val end = token.end.coerceIn(start, text.length)
        if (end > start) {
            val color = when (token.kind) {
                CodeTokenKind.KEYWORD -> 0xFFCF222E.toInt()
                CodeTokenKind.STRING -> 0xFF0A3069.toInt()
                CodeTokenKind.COMMENT -> 0xFF6E7781.toInt()
                CodeTokenKind.NUMBER, CodeTokenKind.CONSTANT, CodeTokenKind.PROPERTY -> 0xFF0550AE.toInt()
                CodeTokenKind.FUNCTION -> 0xFF8250DF.toInt()
                CodeTokenKind.TAG -> 0xFF116329.toInt()
                CodeTokenKind.DECORATOR -> 0xFF953800.toInt()
            }
            spannable.setSpan(ForegroundColorSpan(color), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    runs.forEach { run ->
        val start = run.start.coerceIn(0, text.length)
        val end = run.end.coerceIn(start, text.length)
        if (end <= start) return@forEach
        when {
            NoteDocMark.BOLD in run.marks && NoteDocMark.ITALIC in run.marks ->
                spannable.setSpan(StyleSpan(AndroidTypeface.BOLD_ITALIC), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            NoteDocMark.BOLD in run.marks ->
                spannable.setSpan(StyleSpan(AndroidTypeface.BOLD), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            NoteDocMark.ITALIC in run.marks ->
                spannable.setSpan(StyleSpan(AndroidTypeface.ITALIC), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (NoteDocMark.UNDERLINE in run.marks || run.linkUrl != null) {
            spannable.setSpan(UnderlineSpan(), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (NoteDocMark.STRIKE in run.marks) {
            spannable.setSpan(StrikethroughSpan(), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (NoteDocMark.CODE in run.marks) {
            spannable.setSpan(TypefaceSpan("monospace"), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val color = when {
            run.linkUrl != null -> accent.toArgb()
            run.color != null -> Color(run.color.toULong().toLong()).toArgb()
            else -> null
        }
        if (color != null) {
            spannable.setSpan(ForegroundColorSpan(color), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        run.highlight?.let { highlight ->
            spannable.setSpan(
                BackgroundColorSpan(Color(highlight.toULong().toLong()).toArgb()),
                start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
    }
    return spannable
}

/**
 * Editable note block backed by [NoteImageCapableEditText] so the system clipboard can paste
 * images directly. Text edits still flow through [onValueChange] like BasicTextField.
 */
@Composable
internal fun NoteImageCapableTextField(
    text: String,
    selection: TextRange,
    runs: List<NoteDocRun>,
    textStyle: TextStyle,
    accent: Color,
    readOnly: Boolean,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    testTag: String? = null,
    syntaxTokens: List<CodeToken> = emptyList(),
    placeholder: String = "",
    onValueChange: (text: String, selection: TextRange) -> Unit,
    onFocusChanged: (Boolean) -> Unit = {},
    onVisualsImported: (NoteClipboardVisuals) -> Unit,
    onImageFailure: (String) -> Unit = {},
    onBackspaceAtStart: () -> Boolean = { false },
) {
    val density = LocalDensity.current
    val valueLatest = rememberUpdatedState(onValueChange)
    val focusLatest = rememberUpdatedState(onFocusChanged)
    val visualsLatest = rememberUpdatedState(onVisualsImported)
    val failLatest = rememberUpdatedState(onImageFailure)
    val backspaceLatest = rememberUpdatedState(onBackspaceAtStart)
    val textSizePx = with(density) { textStyle.fontSize.toPx() }
    val lineHeightPx = with(density) {
        if (textStyle.lineHeight.isSp) textStyle.lineHeight.toPx() else textSizePx * 1.35f
    }
    val textColor = textStyle.color.toArgb()
    val blockBold = (textStyle.fontWeight?.weight ?: FontWeight.Normal.weight) >= FontWeight.Medium.weight

    val viewModifier = modifier
        .fillMaxWidth()
        .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
        .onFocusChanged { focusLatest.value(it.isFocused) }
        .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)

    AndroidView(
        factory = { context ->
            NoteImageCapableEditText(context).apply {
                setTextColor(textColor)
                highlightColor = accent.copy(alpha = 0.28f).toArgb()
                setHintTextColor((textColor and 0x00FFFFFF) or (0x66 shl 24))
                setTextSize(TypedValue.COMPLEX_UNIT_PX, textSizePx)
                setLineSpacing((lineHeightPx - textSizePx).coerceAtLeast(0f), 1f)
                applyTextStyle(textStyle)
                onTextEdited = { next, sel -> valueLatest.value(next, sel) }
                setOnFocusChangeListener { _, hasFocus -> focusLatest.value(hasFocus) }
            }
        },
        modifier = viewModifier,
        update = { edit ->
            edit.isEnabled = !readOnly
            edit.isFocusable = !readOnly
            edit.isFocusableInTouchMode = !readOnly
            edit.hint = placeholder
            edit.onVisualsImported = { visualsLatest.value(it) }
            edit.onImageFailure = { failLatest.value(it) }
            edit.onBackspaceAtStart = { backspaceLatest.value() }
            edit.onTextEdited = { next, sel -> valueLatest.value(next, sel) }
            edit.setTextColor(textColor)
            edit.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSizePx)
            edit.setLineSpacing((lineHeightPx - textSizePx).coerceAtLeast(0f), 1f)
            edit.applyTextStyle(textStyle)

            val runsHash = runs.hashCode()
            val tokensHash = syntaxTokens.hashCode()
            // Include blockBold so turning a paragraph into a heading restyles immediately.
            val styleKey = Triple(text, runsHash, 31 * tokensHash + if (blockBold) 1 else 0)
            val current = edit.text?.toString().orEmpty()
            val selChanged = edit.selectionStart != selection.start || edit.selectionEnd != selection.end
            val previous = edit.appliedStyleKey
            if (previous != styleKey) {
                when {
                    // Undo, structured paste, or another field changed the document.
                    current != text -> {
                        edit.setDocumentText(text, runs, accent, syntaxTokens, blockBold = blockBold)
                        edit.setDocumentSelection(selection)
                    }
                    // Same characters; marks / heading weight / syntax colours changed.
                    previous?.second != runsHash || previous.third != styleKey.third -> {
                        val caretStart = edit.selectionStart
                        val caretEnd = edit.selectionEnd
                        edit.setDocumentText(text, runs, accent, syntaxTokens, blockBold = blockBold)
                        edit.suppressCallbacks = true
                        runCatching {
                            edit.setSelection(
                                caretStart.coerceIn(0, text.length),
                                caretEnd.coerceIn(0, text.length),
                            )
                        }
                        edit.suppressCallbacks = false
                    }
                    // Text already matches because this EditText typed it — keep IME composition.
                }
                edit.appliedStyleKey = styleKey
            } else if (selChanged && !edit.isFocused) {
                edit.setDocumentSelection(selection)
            } else if (selChanged && edit.isFocused) {
                // Programmatic caret move (toolbar / merge) while this field keeps focus.
                edit.setDocumentSelection(selection)
            }
        },
    )
}

/** Import every image URI currently on the system clipboard into durable note image names. */
internal fun importClipboardImages(context: Context): List<String> =
    NoteClipboardImagePasteHost.importClipboardVisuals(context).first.imagePaths
