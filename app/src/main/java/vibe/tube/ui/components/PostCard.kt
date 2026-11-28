package vibe.tube.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import vibe.tube.data.settings.ThumbnailQuality
import vibe.tube.feature.watch.localizedCount
import vibe.tube.ui.VIcon
import vibe.tube.ui.theme.Spacing
import vibe.tube.ui.theme.VibeShape
import vibe.tube.youtube.model.PostItem
import vibe.tube.youtube.model.Thumb
import vibe.tube.youtube.model.best
import vibe.tube.youtube.model.bestFor

/**
 * A community post: author, text, its images, attached video or poll, and its like and comment counts. In a list it
 * opens the post's own page; [expanded] shows the whole text, for that page.
 */
@Composable
fun PostCard(post: PostItem, modifier: Modifier = Modifier, expanded: Boolean = false, onOpen: (() -> Unit)? = null) {
    val actions = LocalVideoActions.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = VibeShape.card,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        onClick = onOpen ?: {},
        enabled = onOpen != null,
    ) {
        Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Row(
                Modifier.clip(MaterialTheme.shapes.small).clickable(enabled = post.channelId != null) { post.channelId?.let(actions::openChannel) },
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(post.channelAvatar, 36.dp, channelId = post.channelId)
                Column {
                    Text(post.channelName.orEmpty(), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    post.publishedText?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
            }
            if (post.text.isNotBlank()) {
                var open by remember(post.id) { mutableStateOf(expanded) }
                Text(
                    post.text,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (open) Int.MAX_VALUE else 6,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (expanded) Modifier else Modifier.clickable { open = !open },
                )
            }
            PostImages(post.images)
            post.video?.let { video -> VideoRow(video, listOf(video)) }
            if (post.pollChoices.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    post.pollChoices.forEach { choice ->
                        Text(
                            choice,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.fillMaxWidth()
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
                                .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                        )
                    }
                    post.pollVotesText?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.lg), verticalAlignment = Alignment.CenterVertically) {
                PostLikeButton(post)
                PostCount(VIcon.Comment, localizedCount(post.commentCountText) ?: post.commentCountText)
            }
        }
    }
}

/** Likes the post at once, rolling back if YouTube refuses; a plain number count follows the tap. */
@Composable
private fun PostLikeButton(post: PostItem) {
    val actions = LocalVideoActions.current
    var liked by remember(post.id, post.liked) { mutableStateOf(post.liked) }
    var busy by remember(post.id) { mutableStateOf(false) }
    val base = post.likeCountText?.trim()
    val exact = base?.toLongOrNull()
    val shown = if (exact != null) (exact + (if (liked) 1 else 0) - (if (post.liked) 1 else 0)).coerceAtLeast(0).toString() else base
    androidx.compose.material3.FilledTonalToggleButton(
        checked = liked,
        onCheckedChange = { want ->
            if (busy) return@FilledTonalToggleButton
            busy = true
            liked = want
            actions.likePost(post, want) { ok ->
                busy = false
                if (!ok) liked = !want
            }
        },
        modifier = Modifier.height(36.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
    ) {
        SelectableSymbol(VIcon.ThumbUp, VIcon.ThumbUpFilled, liked, stringResource(vibe.tube.R.string.action_like), Modifier.size(18.dp), tint = androidx.compose.material3.LocalContentColor.current)
        val text = localizedCount(shown) ?: shown
        if (!text.isNullOrBlank()) {
            androidx.compose.foundation.layout.Spacer(Modifier.width(6.dp))
            Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

@Composable
private fun PostCount(icon: Int, text: String?) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        VIconImage(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!text.isNullOrBlank()) Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** One image fills the card; several scroll sideways, each nearly the card's width. Sizes follow the thumbnail setting. */
@Composable
private fun PostImages(images: List<List<Thumb>>) {
    if (images.isEmpty()) return
    val quality = ThumbnailPreference.quality
    fun url(sizes: List<Thumb>) = when (quality) {
        ThumbnailQuality.Highest -> sizes.best()
        ThumbnailQuality.Medium -> sizes.bestFor(640)
        ThumbnailQuality.Low -> sizes.bestFor(320)
    }
    val imageModifier = Modifier.clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainerHighest)
    if (images.size == 1) {
        RemoteImage(url(images.first()), null, imageModifier.fillMaxWidth().aspectRatio(1f))
        return
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        itemsIndexed(
            items = images,
            key = { index, sizes -> sizes.firstOrNull()?.url ?: "img_$index" },
            contentType = { _, _ -> "post_image" },
        ) { _, sizes ->
            RemoteImage(url(sizes), null, imageModifier.fillParentMaxWidth(0.86f).aspectRatio(1f))
        }
    }
}
