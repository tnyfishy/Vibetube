package vibe.tube.feature.watch

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.em
import coil3.compose.AsyncImage
import vibe.tube.youtube.model.TextEmoji
import vibe.tube.data.translate.Translation

internal suspend fun translateWithEmojis(text: String, emojis: List<TextEmoji>, translate: suspend (String) -> Translation?): Translation? {
    if (emojis.isEmpty()) return translate(text)
    val labels = emojis.map { it.label }.distinct().sortedByDescending { it.length }
    val tokens = labels.mapIndexed { index, label -> label to "__VT_EMOJI_${index}__" }
    var protected = text
    tokens.forEach { (label, token) -> protected = protected.replace(label, token) }
    val result = translate(protected) ?: return null
    // A provider that changes or drops an emoji token cannot supply a faithful translation.
    if (tokens.any { (_, token) -> result.text.windowed(token.length).count { it == token } != protected.windowed(token.length).count { it == token } }) return null
    var restored = result.text
    tokens.forEach { (label, token) -> restored = restored.replace(token, label) }
    return result.copy(text = restored)
}

internal fun commentEmojiContent(base: AnnotatedString, emojis: List<TextEmoji>): Pair<AnnotatedString, Map<String, InlineTextContent>> {
    val inline = mutableMapOf<String, InlineTextContent>()
    val text = buildAnnotatedString {
        var cursor = 0
        emojis.sortedBy { it.start }.forEachIndexed { index, emoji ->
            if (emoji.start < cursor || emoji.end > base.length || emoji.end <= emoji.start) return@forEachIndexed
            append(base.subSequence(cursor, emoji.start))
            val key = "emoji-$index"
            inline[key] = InlineTextContent(Placeholder(1.4.em, 1.4.em, PlaceholderVerticalAlign.TextCenter)) {
                AsyncImage(emoji.url, contentDescription = emoji.label.trim(':'), modifier = Modifier.fillMaxSize())
            }
            appendInlineContent(key, emoji.label)
            cursor = emoji.end
        }
        append(base.subSequence(cursor, base.length))
    }
    return text to inline
}

/** Re-find emoji labels after translation, whose offsets differ from the original text. */
internal fun translatedEmojis(text: String, emojis: List<TextEmoji>): List<TextEmoji> =
    emojis.distinctBy { it.label }.flatMap { emoji ->
        Regex(Regex.escape(emoji.label)).findAll(text).map { match ->
            emoji.copy(start = match.range.first, end = match.range.last + 1)
        }.toList()
    }.sortedBy { it.start }

@Composable
internal fun CommentBody(base: AnnotatedString, emojis: List<TextEmoji>, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) {
    val content = remember(base, emojis) { commentEmojiContent(base, emojis) }
    Text(content.first, modifier, style = MaterialTheme.typography.bodyMedium, inlineContent = content.second,
        maxLines = maxLines, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
}
