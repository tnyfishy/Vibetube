package vibe.tube.feature.watch

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import vibe.tube.data.translate.Translation
import vibe.tube.youtube.model.TextEmoji

class CommentBodyTest {
    private val label = ":eyes-purple-crying:"
    private val emoji = TextEmoji(3, 3 + label.length, "https://example.com/emoji.png", label)

    @Test fun inlineImagesKeepLinksOnTextFollowingAnEmoji() {
        val base = buildAnnotatedString {
            append("Hi $label link")
            addLink(LinkAnnotation.Url("https://example.com"), 4 + label.length, length)
        }
        val (text, images) = commentEmojiContent(base, listOf(emoji))
        assertEquals(1, images.size)
        assertEquals(" link", text.text.takeLast(5))
        val link = text.getLinkAnnotations(0, text.length).single()
        assertEquals("link", text.text.substring(link.start, link.end))
    }

    @Test fun translationProtectsEmojiAndRejectsResultsThatDropIt() = runTest {
        val text = "Hi $label"
        val translated = translateWithEmojis(text, listOf(emoji)) { Translation(it.replace("Hi", "Xin chào"), "en") }!!
        assertEquals("Xin chào $label", translated.text)
        assertEquals(9, translatedEmojis(translated.text, listOf(emoji)).single().start)
        assertNull(translateWithEmojis(text, listOf(emoji)) { Translation("Xin chào", "en") })
    }
}
