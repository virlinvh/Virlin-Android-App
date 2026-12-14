package com.virlin.app.ui.notes

import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.jsoup.Jsoup

/**
 * Offline SVG drawing viewer for pasted illustrations. Markup stays in the note model; the
 * WebView never loads remote content (scripts and network are blocked; dangerous SVG nodes
 * are stripped before display).
 */
@Composable
internal fun NoteSvgView(markup: String, modifier: Modifier = Modifier) {
    var height by remember(markup) { mutableIntStateOf(160) }
    val html = remember(markup) {
        val safe = sanitizeSvg(markup)
        """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
        <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; img-src data:">
        <style>
        html,body{margin:0;padding:0;background:transparent;overflow:hidden}
        #draw{display:flex;align-items:center;justify-content:center;padding:8px;box-sizing:border-box}
        #draw svg{max-width:100%;height:auto;display:block}
        </style></head><body><div id="draw">$safe</div></body></html>""".trimIndent()
    }
    AndroidView(
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.domStorageEnabled = false
                settings.setSupportZoom(false)
                settings.blockNetworkImage = true
                settings.blockNetworkLoads = true
                isHorizontalScrollBarEnabled = false
                isVerticalScrollBarEnabled = false
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                webViewClient = WebViewClient()
            }
        },
        update = { view ->
            if (view.tag != markup) {
                view.tag = markup
                height = 180
                view.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            }
        },
        modifier = modifier.fillMaxWidth().height(height.dp),
    )
}

internal fun sanitizeSvg(markup: String): String = runCatching {
    val fragment = Jsoup.parseBodyFragment(markup)
    fragment.select("script, foreignObject, iframe, object, embed, link, meta").remove()
    fragment.select("*").forEach { el ->
        el.attributes().asList().toList().forEach { attr ->
            val name = attr.key.lowercase()
            val value = attr.value
            if (name.startsWith("on") ||
                ((name == "href" || name == "xlink:href") &&
                    value.trim().startsWith("javascript:", ignoreCase = true))
            ) el.removeAttr(attr.key)
        }
    }
    val svg = fragment.selectFirst("svg") ?: return@runCatching ""
    svg.removeAttr("width")
    svg.removeAttr("height")
    svg.attr("style", "max-width:100%;height:auto;display:block")
    svg.outerHtml()
}.getOrDefault("")
