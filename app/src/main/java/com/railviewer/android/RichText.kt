package com.railviewer.android

import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.LinkInteractionListener
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import java.net.URI

private val htmlTag = Regex("</?(?:p|br|div|strong|b|em|i|u|s|strike|span|font|a|ul|ol|li|h[1-6]|blockquote|pre|code|table|tr|td|th|img|script|style)(?:\\s[^>]*|/?)>", RegexOption.IGNORE_CASE)
private val hiddenHtml = Regex("<(script|style)\\b[^>]*>.*?</\\1\\s*>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val imageHtml = Regex("<img\\b[^>]*>", RegexOption.IGNORE_CASE)
private val webLink = Regex("https?://[^\\s<>\"]+", RegexOption.IGNORE_CASE)

internal fun isHtml(value: String): Boolean = htmlTag.containsMatchIn(value)

internal fun isWebLink(value: String): Boolean = runCatching {
    val uri = URI(value)
    uri.scheme.lowercase() in setOf("https", "http") && !uri.host.isNullOrBlank() && uri.userInfo == null
}.getOrDefault(false)

/** Native text only: no WebView, scripts, image downloads, or authenticated browser requests. */
internal fun railText(content: String, linkColor: Color = Color.Unspecified,
    listener: LinkInteractionListener? = null): AnnotatedString {
    val parsed = if (isHtml(content)) AnnotatedString.fromHtml(
        imageHtml.replace(hiddenHtml.replace(content, ""), "[Image]")) else AnnotatedString(content)
    val start = parsed.text.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
    val end = (parsed.text.indexOfLast { !it.isWhitespace() } + 1).coerceAtLeast(start)
    val text = parsed.subSequence(start, end)
    val result = AnnotatedString.Builder(text.text)
    // Keep emphasis but use the app palette so imported HTML stays readable in every theme.
    text.spanStyles.forEach { result.addStyle(it.item.copy(color = Color.Unspecified, background = Color.Unspecified), it.start, it.end) }
    text.paragraphStyles.forEach { result.addStyle(it.item, it.start, it.end) }
    val styles = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
    val links = text.getLinkAnnotations(0, text.length)
    links.forEach { range ->
        val url = (range.item as? LinkAnnotation.Url)?.url
        if (url != null && isWebLink(url)) result.addLink(LinkAnnotation.Url(url, styles, listener), range.start, range.end)
    }
    webLink.findAll(text.text).forEach { match ->
        val url = match.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']')
        val from = match.range.first
        val to = from + url.length
        if (isWebLink(url) && links.none { it.start < to && it.end > from })
            result.addLink(LinkAnnotation.Url(url, styles, listener), from, to)
    }
    return result.toAnnotatedString()
}

@Composable
internal fun RichText(content: String, modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    color: Color = MaterialTheme.colorScheme.onSurface, maxLines: Int = Int.MAX_VALUE) {
    val handler = LocalUriHandler.current
    val context = LocalContext.current
    val linkColor = MaterialTheme.colorScheme.primary
    val listener = remember(handler, context) { LinkInteractionListener { link ->
        val url = (link as? LinkAnnotation.Url)?.url
        if (url != null && isWebLink(url)) {
            try { handler.openUri(url) }
            catch (_: android.content.ActivityNotFoundException) {
                android.widget.Toast.makeText(context, "No browser available to open this link", android.widget.Toast.LENGTH_SHORT).show()
            } catch (_: IllegalArgumentException) {
                android.widget.Toast.makeText(context, "This link could not be opened", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    } }
    val text = remember(content, linkColor, listener) { railText(content, linkColor, listener) }
    SelectionContainer { Text(text, modifier, color = color, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis) }
}
