package vibe.tube.youtube.parser

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import vibe.tube.youtube.model.FeedItem
import vibe.tube.youtube.model.HomeChip
import vibe.tube.youtube.model.Page
import vibe.tube.youtube.model.PlaylistItem
import vibe.tube.youtube.model.VideoItem

object FeedParser {

    fun parse(root: JsonElement, hideShorts: Boolean = false): Page<FeedItem> {
        val chips = ArrayList<HomeChip>()
        val items = LinkedHashMap<String, FeedItem>()
        var continuation: String? = null
        var adsSkipped = 0

        fun visitEntry(key: String, value: JsonElement, sectionTitle: String?): Boolean {
            return when {
                ItemParsers.isAdKey(key) -> {
                    adsSkipped++
                    false
                }
                key == "chipCloudChipRenderer" -> {
                    val title = value.at("text").textOf()
                    val endpoint = value.at("navigationEndpoint")
                    val browse = endpoint.at("browseEndpoint")
                    val token = endpoint.firstObject("continuationCommand").at("token").str
                    if (title != null && (browse != null || token != null)) chips += HomeChip(
                        title, browse.at("browseId").str, browse.at("params").str, token, value.at("isSelected").bool == true,
                    )
                    false
                }
                key == "chipViewModel" -> {
                    val title = value.at("text").textOf()
                    val command = value.path("onTap", "innertubeCommand") ?: value
                    val browse = command.firstObject("browseEndpoint")
                    val token = command.firstObject("continuationCommand").at("token").str
                    if (title != null && (browse != null || token != null)) chips += HomeChip(
                        title, browse.at("browseId").str, browse.at("params").str, token, value.at("selected").bool == true,
                    )
                    false
                }
                key == "continuationItemRenderer" || key == "continuationItemViewModel" -> {
                    tokenOf(key, value)?.let { continuation = it }
                    false
                }
                key == "nextContinuationData" || key == "reloadContinuationData" -> {
                    value.at("continuation").str?.let { continuation = it }
                    false
                }
                key in ItemParsers.itemKeys -> {
                    ItemParsers.parse(key, value)?.let { parsed ->
                        val item = if (parsed is VideoItem && sectionTitle != null) {
                            parsed.copy(historyGroup = sectionTitle)
                        } else {
                            parsed
                        }
                        val unique = if (item is PlaylistItem) "pl:${item.id}" else item.id
                        val existing = items[unique]
                        if (existing == null) {
                            items[unique] = item
                        } else if (existing is VideoItem && existing.historyGroup == null && sectionTitle != null) {
                            items[unique] = existing.copy(historyGroup = sectionTitle)
                        }
                    }
                    false
                }
                else -> true
            }
        }

        fun traverse(element: JsonElement, sectionTitle: String?) {
            when (element) {
                is JsonObject -> for ((k, v) in element) {
                    if (k == "itemSectionRenderer") {
                        val headerTitle = v.at("header").firstObject("itemSectionHeaderRenderer").at("title").textOf()
                            ?: v.at("header").firstObject("headerRenderer").at("title").textOf()
                        if (v is JsonObject) {
                            for ((childKey, childValue) in v) {
                                val nextSection = if (childKey == "contents" && headerTitle != null) headerTitle else sectionTitle
                                if (visitEntry(childKey, childValue, nextSection)) {
                                    traverse(childValue, nextSection)
                                }
                            }
                        }
                    } else if (visitEntry(k, v, sectionTitle)) {
                        traverse(v, sectionTitle)
                    }
                }
                is JsonArray -> for (v in element) {
                    if (v is JsonObject || v is JsonArray) traverse(v, sectionTitle)
                }
                else -> Unit
            }
        }

        traverse(root, null)
        val filtered = if (!hideShorts) items.values.toList()
        else items.values.filter { !(it is VideoItem && it.isShort) }
        return Page(items = filtered, continuation = continuation, adsSkipped = adsSkipped, chips = chips.distinctBy { it.key })
    }

    fun tokenOf(key: String, value: JsonElement): String? = when (key) {
        "continuationItemRenderer" ->
            value.at("continuationEndpoint").at("continuationCommand").at("token").str
                ?: value.firstString("token")
        "continuationItemViewModel" ->
            value.at("continuationCommand").at("innertubeCommand").at("continuationCommand").at("token").str
                ?: value.firstString("token")
        else -> null
    }
}
