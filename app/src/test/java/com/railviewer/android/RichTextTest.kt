package com.railviewer.android

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RichTextTest {
    @Test fun rendersStepsWithEmphasisAndParagraphs() {
        val text = railText("<p><strong>Area:</strong> Checkout</p><p>Verify the checkbox.</p>")
        assertEquals("Area: Checkout\nVerify the checkbox.", text.text)
        assertTrue(text.spanStyles.any { it.start == 0 && it.end == 5 && it.item.fontWeight == FontWeight.Bold })
    }

    @Test fun rendersAutomationCommentWithoutHtmlAttributes() {
        val text = railText("""<p>Ticket: <a href="https://example.test/browse/DEMO-42" title="[automation-result:internal-id]">DEMO-42</a><br>Status: failed<br>Attempt history: blocked -&gt; failed<br><br>Error: request returned 429</p>""")
        assertTrue(text.text.contains("Ticket: DEMO-42\nStatus: failed\nAttempt history: blocked -> failed"))
        assertFalse(text.text.contains("automation-result"))
        val link = text.getLinkAnnotations(0, text.length).single()
        assertEquals("DEMO-42", text.text.substring(link.start, link.end))
        assertEquals("https://example.test/browse/DEMO-42", (link.item as LinkAnnotation.Url).url)
    }

    @Test fun preservesPlainTextAndMakesBareWebLinksClickable() {
        val source = "Count < 5 && count > 0\nOpen https://example.test/case/42."
        val text = railText(source)
        assertEquals(source, text.text)
        assertEquals("https://example.test/case/42", (text.getLinkAnnotations(0, text.length).single().item as LinkAnnotation.Url).url)
    }

    @Test fun ignoresActiveContentAndUnsafeLinksAndUsesThemeColors() {
        val text = railText("""<script>alert('secret')</script><style>body {color:red}</style><p><font color="black">Readable</font> <a href="javascript:alert(1)">unsafe</a><img src="https://example.test/tracker.png"></p>""")
        assertEquals("Readable unsafe[Image]", text.text)
        assertTrue(text.getLinkAnnotations(0, text.length).isEmpty())
        assertTrue(text.spanStyles.all { it.item.color == Color.Unspecified })
        assertFalse(isWebLink("file:///sdcard/private"))
        assertFalse(isWebLink("intent://open"))
        assertFalse(isWebLink("https://user:secret@example.test"))
    }

    @Test fun handlesListsEntitiesAndIncompleteMarkup() {
        val text = railText("<ul><li>First &amp; second</li><li><b>Last</b></li></ul><p>Unclosed")
        assertTrue(text.text.contains("First & second"))
        assertTrue(text.text.contains("Last"))
        assertTrue(text.text.endsWith("Unclosed"))
        assertFalse(text.text.contains("<li>"))
    }
}
