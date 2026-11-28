package vibe.tube.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import vibe.tube.youtube.player.Storyboard

class StoryboardTest {
    private val spec = "https://i.ytimg.com/sb/abc/storyboard3_L\$L/\$N.jpg?sqp=x" +
        "|48#27#100#10#10#0#default#rs\$A" +
        "|80#45#107#10#10#2000#M\$M#rs\$B" +
        "|160#90#107#5#5#2000#M\$M#rs\$C"

    @Test fun picksTheLargestLevelThatFits() {
        val board = Storyboard.parse(spec)!!
        assertEquals(3, board.levels.size)
        assertEquals(160, board.level(400)!!.width)
        assertEquals(80, board.level(120)!!.width)
        assertEquals(48, board.level(10)!!.width)
    }

    @Test fun findsTheFrameOnItsSheet() {
        val board = Storyboard.parse(spec)!!
        val level = board.level(400)!!
        // 61s at one frame per 2s is frame 30: sheet 1 (25 per sheet), cell 5, row 1 column 0.
        val frame = board.frameAt(level, 61_000, 214_000)!!
        assertEquals("https://i.ytimg.com/sb/abc/storyboard3_L2/M1.jpg?sqp=x&sigh=rs\$C", frame.url)
        assertEquals(0, frame.x)
        assertEquals(90, frame.y)
        // Past the end stays on the last frame.
        assertEquals(board.frameAt(level, 213_000, 214_000), board.frameAt(level, 999_000, 214_000))
    }

    @Test fun rejectsMalformedSpecs() {
        assertNull(Storyboard.parse(null))
        assertNull(Storyboard.parse("not a spec"))
    }
}
