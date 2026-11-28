package vibe.tube.youtube.parser

import kotlinx.serialization.json.JsonElement
import vibe.tube.youtube.model.PostDetail
import vibe.tube.youtube.model.PostItem
import vibe.tube.youtube.model.VideoItem

/** Community posts: `backstagePostThreadRenderer` / `backstagePostRenderer` on a channel's Posts tab and a post's own page. */
object PostParser {
    const val DETAIL_BROWSE_ID = "FEpost_detail"

    fun parse(node: JsonElement): PostItem? {
        val r = node.at("post").at("backstagePostRenderer") ?: node.at("backstagePostRenderer") ?: node
        val id = r.at("postId").str?.takeIf { it.isNotBlank() } ?: return null
        val attachment = r.at("backstageAttachment")
        val images = (attachment.at("postMultiImageRenderer").at("images").list().map { it.at("backstageImageRenderer") } +
            listOfNotNull(attachment.at("backstageImageRenderer")))
            .map { ItemParsers.thumbs(it.at("image")) }
            .filter { it.isNotEmpty() }
        val video = attachment.at("videoRenderer")?.let { ItemParsers.parse("videoRenderer", it) as? VideoItem }
        val poll = attachment.at("pollRenderer")
        val detail = r.firstObject("browseEndpoint")?.takeIf { it.at("browseId").str == DETAIL_BROWSE_ID }
            ?: r.at("publishedTimeText").firstObject("browseEndpoint")
        val author = r.at("authorEndpoint").at("browseEndpoint")
        // A post's like button is a comment action button: its endpoints carry `perform_comment_action` tokens.
        val like = r.at("actionButtons").firstObject("likeButton").at("toggleButtonRenderer")
        fun action(endpoint: String) = like.at(endpoint).firstObject("performCommentActionEndpoint").at("action").str?.takeIf { it.isNotBlank() }
        return PostItem(
            id = id,
            channelId = author.at("browseId").str,
            channelName = r.at("authorText").textOf(),
            channelAvatar = ItemParsers.thumbs(r.at("authorThumbnail")).lastOrNull()?.url,
            text = r.at("contentText").textOf().orEmpty(),
            publishedText = r.at("publishedTimeText").textOf(),
            likeCountText = r.at("voteCount").textOf()?.takeIf { it.any(Char::isDigit) },
            commentCountText = r.at("actionButtons").firstObject("replyButton").firstObject("buttonRenderer").at("text").textOf()
                ?.takeIf { it.any(Char::isDigit) },
            images = images,
            video = video,
            pollChoices = poll.at("choices").list().mapNotNull { it.at("text").textOf() },
            pollVotesText = poll.at("totalVotes").textOf(),
            detailParams = detail.at("params").str,
            liked = like.at("isToggled").bool == true,
            likeAction = action("defaultServiceEndpoint"),
            unlikeAction = action("toggledServiceEndpoint"),
        )
    }

    /** A post's own page: the post, and the token of its comment section. */
    fun parseDetail(root: JsonElement): PostDetail? {
        var post: PostItem? = null
        var comments: String? = null
        root.walk { key, value ->
            when (key) {
                "backstagePostThreadRenderer", "backstagePostRenderer" -> {
                    if (post == null) post = parse(value)
                    false
                }
                "itemSectionRenderer" -> {
                    if (value.at("sectionIdentifier").str == "comment-item-section") {
                        comments = value.firstObject("continuationCommand").at("token").str
                        false
                    } else true
                }
                else -> true
            }
        }
        return post?.let { PostDetail(it, comments) }
    }
}
