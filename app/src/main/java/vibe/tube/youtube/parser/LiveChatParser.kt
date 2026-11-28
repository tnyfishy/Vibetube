package vibe.tube.youtube.parser

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import vibe.tube.youtube.model.LiveChatBadge
import vibe.tube.youtube.model.LiveChatFilter
import vibe.tube.youtube.model.LiveChatMessage
import vibe.tube.youtube.model.LiveChatPage

internal data class WatchLiveChatInfo(
    val token: String? = null,
    val filters: List<LiveChatFilter> = emptyList(),
    val isReplay: Boolean = false,
)

internal object LiveChatParser {

    fun extractWatchLiveChat(root: JsonElement): WatchLiveChatInfo {
        val renderer = root.path("contents", "twoColumnWatchNextResults", "conversationBar", "liveChatRenderer")
            ?: root.firstObject("liveChatRenderer")
            ?: return WatchLiveChatInfo()
        val continuations = renderer.at("continuations").list()
        val isReplay = renderer.at("isReplay").bool == true ||
            continuations.any { it.at("liveChatReplayContinuationData") != null }
        val directContinuation = continuations.firstNotNullOfOrNull(::continuationToken)
        if (directContinuation != null) {
            // In `/next`, `liveChatRenderer.header...subMenuItems` carries short placeholder tokens
            // without video context (HTTP 400 on `live_chat/get_live_chat`). Real video-bound filter
            // tokens arrive on the first live chat response via `parsePage`.
            return WatchLiveChatInfo(directContinuation, emptyList(), isReplay)
        }
        val filters = parseFilters(renderer)
        val fallbackContinuation = filters.firstOrNull { it.selected }?.token
            ?: filters.firstOrNull()?.token
        return WatchLiveChatInfo(fallbackContinuation, filters, isReplay)
    }

    fun parsePage(root: JsonElement): LiveChatPage {
        val lc = root.path("continuationContents", "liveChatContinuation") ?: return LiveChatPage()
        val catalog = emojiCatalog(lc)
        val filters = parseFilters(lc)
        val parsedCont = parseContinuation(lc)
        val deletedIds = linkedSetOf<String>()
        val messages = mutableListOf<LiveChatMessage>()
        val seenIds = hashSetOf<String>()
        var sawReplayAction = false

        fun processAction(action: JsonElement, videoOffsetMs: Long? = null) {
            action.path("markChatItemAsDeletedAction", "targetItemId").str?.let { deletedIds += it }
            action.path("removeChatItemAction", "targetItemId").str?.let { deletedIds += it }
            action.at("replayChatItemAction")?.let { replay ->
                sawReplayAction = true
                val offset = replay.at("videoOffsetTimeMsec").longValue() ?: videoOffsetMs
                replay.at("actions").list().forEach { processAction(it, offset) }
                return
            }
            val item = action.path("addChatItemAction", "item") ?: return
            parseItem(item, catalog, videoOffsetMs)?.let { msg ->
                if (seenIds.add(msg.id)) messages += msg
            }
        }

        lc.at("actions").list().forEach { processAction(it) }
        return LiveChatPage(
            messages = messages,
            deletedIds = deletedIds,
            continuation = parsedCont.token,
            pollDelayMs = parsedCont.pollDelayMs,
            filters = filters,
            seekContinuation = parsedCont.seekToken,
            isReplay = parsedCont.isReplay || sawReplayAction,
        )
    }

    private data class ParsedContinuation(
        val token: String? = null,
        val pollDelayMs: Long = LiveChatPage.DEFAULT_POLL_MS,
        val seekToken: String? = null,
        val isReplay: Boolean = false,
    )

    private fun parseFilters(container: JsonElement): List<LiveChatFilter> {
        val menu = container.path("header", "liveChatHeaderRenderer", "viewSelector", "sortFilterSubMenuRenderer", "subMenuItems")
            ?: container.firstObject("sortFilterSubMenuRenderer").at("subMenuItems")
        return menu.list().mapNotNull { item ->
            val title = item.at("title").textOf() ?: return@mapNotNull null
            val token = continuationToken(item) ?: return@mapNotNull null
            LiveChatFilter(
                title = title,
                token = token,
                selected = item.at("selected").bool == true,
            )
        }
    }

    private fun parseContinuation(lc: JsonElement): ParsedContinuation {
        var nextToken: String? = null
        var pollDelayMs = LiveChatPage.DEFAULT_POLL_MS
        var seekToken: String? = null
        var isReplay = false
        for (entry in lc.at("continuations").list()) {
            entry.path("playerSeekContinuationData", "continuation").str
                ?.takeIf { it.isNotBlank() }
                ?.let { seekToken = it; isReplay = true }
            if (nextToken != null) continue
            val replayData = entry.at("liveChatReplayContinuationData")
            val data = entry.at("invalidationContinuationData")
                ?: entry.at("timedContinuationData")
                ?: entry.at("reloadContinuationData")
                ?: replayData
                ?: continue
            val token = data.at("continuation").str?.takeIf { it.isNotBlank() } ?: continue
            nextToken = token
            if (replayData != null) isReplay = true
            val rawTimeout = data.at("timeoutMs").int?.toLong()
                ?: data.at("timeUntilLastMessageMsec").int?.toLong()
            pollDelayMs = rawTimeout?.coerceIn(2_000L, 12_000L) ?: LiveChatPage.DEFAULT_POLL_MS
        }
        return ParsedContinuation(nextToken, pollDelayMs, seekToken, isReplay)
    }

    private fun continuationToken(node: JsonElement): String? {
        val cont = node.at("continuation") ?: node
        return cont.path("reloadContinuationData", "continuation").str
            ?: cont.path("invalidationContinuationData", "continuation").str
            ?: cont.path("timedContinuationData", "continuation").str
            ?: cont.path("liveChatReplayContinuationData", "continuation").str
    }

    private fun parseItem(item: JsonElement, catalog: Map<String, String>, videoOffsetMs: Long?): LiveChatMessage? {
        item.at("liveChatTextMessageRenderer")?.let { return parseTextMessage(it, catalog, videoOffsetMs) }
        item.at("liveChatPaidMessageRenderer")?.let { return parsePaidMessage(it, catalog, videoOffsetMs) }
        item.at("liveChatMembershipItemRenderer")?.let { return parseMembershipMessage(it, catalog, videoOffsetMs) }
        return null
    }

    private fun parseTextMessage(r: JsonElement, catalog: Map<String, String>, videoOffsetMs: Long?): LiveChatMessage? {
        val id = r.at("id").str ?: return null
        val author = r.at("authorName").textOf() ?: return null
        val msgNode = r.at("message")
        val text = msgNode.textOf().orEmpty()
        if (text.isBlank()) return null
        return LiveChatMessage(
            id = id,
            authorName = author,
            authorChannelId = r.at("authorExternalChannelId").str,
            authorAvatar = bestThumb(r.at("authorPhoto")),
            text = text,
            timestampText = r.at("timestampText").textOf(),
            badges = parseBadges(r.at("authorBadges")),
            emojis = msgNode.textEmojis(catalog),
            videoOffsetMs = videoOffsetMs,
        )
    }

    private fun parsePaidMessage(r: JsonElement, catalog: Map<String, String>, videoOffsetMs: Long?): LiveChatMessage? {
        val id = r.at("id").str ?: return null
        val author = r.at("authorName").textOf() ?: return null
        val msgNode = r.at("message")
        val amount = r.at("purchaseAmountText").textOf()
        val bodyText = msgNode.textOf().orEmpty()
        if (amount.isNullOrBlank() && bodyText.isBlank()) return null
        val rawColor = r.at("headerBackgroundColor").longValue()
            ?: r.at("bodyBackgroundColor").longValue()
        return LiveChatMessage(
            id = id,
            authorName = author,
            authorChannelId = r.at("authorExternalChannelId").str,
            authorAvatar = bestThumb(r.at("authorPhoto")),
            text = bodyText,
            timestampText = r.at("timestampText").textOf(),
            badges = parseBadges(r.at("authorBadges")),
            emojis = msgNode.textEmojis(catalog),
            superChatAmount = amount,
            accentColor = rawColor?.let { it and 0xFFFFFFFFL },
            videoOffsetMs = videoOffsetMs,
        )
    }

    private fun parseMembershipMessage(r: JsonElement, catalog: Map<String, String>, videoOffsetMs: Long?): LiveChatMessage? {
        val id = r.at("id").str ?: return null
        val author = r.at("authorName").textOf() ?: return null
        val subtext = r.at("headerSubtext").textOf() ?: r.at("headerPrimaryText").textOf()
        val msgNode = r.at("message")
        val body = msgNode.textOf()
        val text = listOfNotNull(subtext?.takeIf { it.isNotBlank() }, body?.takeIf { it.isNotBlank() })
            .joinToString(" · ")
        if (text.isBlank()) return null
        return LiveChatMessage(
            id = id,
            authorName = author,
            authorChannelId = r.at("authorExternalChannelId").str,
            authorAvatar = bestThumb(r.at("authorPhoto")),
            text = text,
            timestampText = r.at("timestampText").textOf(),
            badges = parseBadges(r.at("authorBadges")).ifEmpty { listOf(LiveChatBadge.Member) },
            emojis = if (subtext == null) msgNode.textEmojis(catalog) else emptyList(),
            isMembership = true,
            videoOffsetMs = videoOffsetMs,
        )
    }

    private fun parseBadges(badgesNode: JsonElement?): List<LiveChatBadge> =
        badgesNode.list().mapNotNull { entry ->
            val renderer = entry.at("liveChatAuthorBadgeRenderer") ?: return@mapNotNull null
            val iconType = renderer.path("icon", "iconType").str?.uppercase()
            when {
                iconType == "OWNER" -> LiveChatBadge.Owner
                iconType == "MODERATOR" -> LiveChatBadge.Moderator
                iconType == "VERIFIED" -> LiveChatBadge.Verified
                iconType == "MEMBER" || renderer.at("customThumbnail") != null -> LiveChatBadge.Member
                else -> null
            }
        }.distinct()

    private fun JsonElement?.longValue(): Long? = (this as? JsonPrimitive)?.content?.toLongOrNull()

    private fun bestThumb(photoNode: JsonElement?): String? =
        photoNode.at("thumbnails").list().lastOrNull()?.at("url").str?.let(::normalizeUrl)
}
