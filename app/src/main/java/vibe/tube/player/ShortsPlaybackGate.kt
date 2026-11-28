package vibe.tube.player

/** Navigation visibility is independent of the outgoing screen's animated lifecycle. */
internal class ShortsPlaybackGate {
    var tabActive = false
    var resumed = false
    val canPlay: Boolean get() = tabActive && resumed
}
