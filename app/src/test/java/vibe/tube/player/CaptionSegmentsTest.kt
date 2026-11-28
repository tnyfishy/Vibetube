package vibe.tube.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptionSegmentsTest {
    // Built line by line: the lone spaces after the timing lines are what YouTube sends and must survive.
    private val asr = listOf(
        "WEBVTT",
        "Kind: captions",
        "Language: en",
        "",
        "00:00:00.000 --> 00:00:02.000 align:start position:0%",
        " ",
        "hello<00:00:00.400><c> there</c><00:00:00.800><c> my</c><00:00:01.100><c> friend.</c>",
        "",
        "00:00:02.000 --> 00:00:02.010 align:start position:0%",
        "hello there my friend.",
        " ",
        "",
        "00:00:02.010 --> 00:00:05.000 align:start position:0%",
        "hello there my friend.",
        "this<00:00:02.300><c> is</c><00:00:02.500><c> the</c><00:00:02.800><c> second</c><00:00:03.100><c> sentence</c>",
        "",
        "00:00:05.000 --> 00:00:08.000 align:start position:0%",
        "this is the second sentence",
        "after<00:00:06.200><c> a</c><00:00:06.400><c> long</c><00:00:06.600><c> pause</c>",
    ).joinToString("\n")

    @Test
    fun automaticCaptionsBecomeWholeSentencesShownAtOnce() {
        val segments = CaptionSegments.build(VttParser.parse(asr))
        assertEquals(listOf("hello there my friend.", "this is the second sentence", "after a long pause"), segments.map { it.text })
        assertTrue(segments.all { it.words.isEmpty() })
        // The whole first sentence is on screen from its first word, not word by word.
        assertEquals("hello there my friend.", segments.textAt(100))
        assertEquals(0L, segments[0].startMs)
        assertEquals(2_010L, segments[1].startMs)
        assertTrue(segments[0].endMs <= segments[1].startMs)
    }

    @Test
    fun writtenPhrasesRunningOnAreJoinedButSentencesAndSpeakersAreKept() {
        val cues = listOf(
            CaptionCue(0, 1_500, "When I went"),
            CaptionCue(1_500, 3_000, "to the market,"),
            CaptionCue(3_000, 4_000, "I bought apples."),
            CaptionCue(4_000, 5_000, "Then I left."),
            CaptionCue(5_000, 6_000, "- Hi\n- Hello"),
        )
        val joined = CaptionSegments.build(cues).map { it.text }
        assertEquals(listOf("When I went to the market, I bought apples.", "Then I left.", "- Hi\n- Hello"), joined)
    }

    @Test
    fun longSpeechWithoutPunctuationIsBrokenBeforeItOutgrowsTwoLines() {
        val words = (0 until 40).map { TimedWord(it * 200L, " word$it") }
        val segments = CaptionSegments.build(listOf(CaptionCue(0, 8_000, "", words)))
        assertTrue(segments.size > 1)
        assertTrue(segments.all { it.text.length <= 84 })
    }
}
