package vibe.tube.youtube.parser

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import vibe.tube.youtube.model.TextEmoji

/** YouTube uses both attributed image runs and legacy emoji runs in comments. */
internal fun JsonElement?.emojiRunText(): String = at("text").str
    ?: at("emoji").let { emoji ->
        emoji.at("emojiId").str?.takeIf { emoji.at("isCustomEmoji").bool != true && '/' !in it }
            ?: emoji.at("shortcuts").list().firstOrNull().str
            ?: emoji.at("emojiId").str?.substringAfterLast('/')?.let { ":$it:" }
    }.orEmpty()

internal fun JsonElement?.emojiImageUrl(): String? {
    val image = at("image") ?: this
    val candidates = image.at("sources").list() + image.at("thumbnails").list()
    return candidates.lastOrNull()?.at("url").str?.let(::normalizeUrl)
        ?.takeIf { it.startsWith("https://") }
}

internal fun emojiCatalog(root: JsonElement): Map<String, String> = buildMap {
    putAll(YouTubeEmojis.images)
    fun collect(node: JsonElement) {
        when (node) {
            is JsonObject -> {
                if (node.at("emojiId").str != null) {
                    val url = node.emojiImageUrl()
                    if (url != null) node.at("shortcuts").list().mapNotNull { it.str }.forEach { put(it, url) }
                }
                node.values.forEach(::collect)
            }
            is JsonArray -> node.forEach(::collect)
            else -> Unit
        }
    }
    collect(root)
}

internal fun JsonElement?.textEmojis(catalog: Map<String, String>): List<TextEmoji> {
    val text = textOf() ?: return emptyList()
    val result = mutableListOf<TextEmoji>()
    at("imageRuns").list().forEach { run ->
        val start = run.at("startIndex").int ?: return@forEach
        val end = start + (run.at("length").int ?: return@forEach)
        val url = run.emojiImageUrl() ?: return@forEach
        if (start >= 0 && end > start && end <= text.length) result += TextEmoji(start, end, url, text.substring(start, end))
    }
    var offset = 0
    at("runs").list().forEach { run ->
        val content = run.emojiRunText()
        val url = run.at("emoji").emojiImageUrl()
        if (url != null && content.isNotEmpty()) result += TextEmoji(offset, offset + content.length, url, content)
        offset += content.length
    }
    Regex(":[A-Za-z0-9_-]+:").findAll(text).forEach { match ->
        catalog[match.value]?.let { url ->
            if (result.none { match.range.first < it.end && match.range.last + 1 > it.start }) {
                result += TextEmoji(match.range.first, match.range.last + 1, url, match.value)
            }
        }
    }
    return result.sortedBy { it.start }.distinctBy { it.start }
}
