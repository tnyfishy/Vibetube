package vibe.tube.youtube.player

/**
 * YouTube's seek-preview frames: sheets of small frames laid out in a grid, at a few sizes. The player answer's
 * `storyboards.playerStoryboardSpecRenderer.spec` reads `base|level0|level1|…`, each level
 * `width#height#count#columns#rows#intervalMs#name#sigh`; `$L` in the base is the level, `$N` the sheet name, whose
 * `$M` is the sheet number.
 */
data class Storyboard(val levels: List<Level>) {
    data class Level(
        val index: Int,
        val urlTemplate: String,
        val width: Int,
        val height: Int,
        val count: Int,
        val columns: Int,
        val rows: Int,
        val intervalMs: Long,
        val name: String,
        val sigh: String?,
    )

    /** One frame: the sheet it is on and where it sits in that sheet, in the sheet's pixels. */
    data class Frame(val url: String, val x: Int, val y: Int, val width: Int, val height: Int)

    /** The largest level no wider than [maxWidth] px, else the smallest one. */
    fun level(maxWidth: Int): Level? = levels.filter { it.width <= maxWidth }.maxByOrNull { it.width } ?: levels.minByOrNull { it.width }

    fun frameAt(level: Level, positionMs: Long, durationMs: Long): Frame? {
        if (level.count <= 0 || level.columns <= 0 || level.rows <= 0) return null
        val index = when {
            level.intervalMs > 0 -> positionMs / level.intervalMs
            durationMs > 0 -> positionMs * level.count / durationMs
            else -> 0L
        }.toInt().coerceIn(0, level.count - 1)
        val perSheet = level.columns * level.rows
        val sheet = index / perSheet
        val cell = index % perSheet
        val name = level.name.replace("\$M", sheet.toString())
        val url = level.urlTemplate.replace("\$L", level.index.toString()).replace("\$N", name) +
            (level.sigh?.let { "&sigh=$it" } ?: "")
        return Frame(url, (cell % level.columns) * level.width, (cell / level.columns) * level.height, level.width, level.height)
    }

    companion object {
        fun parse(spec: String?): Storyboard? {
            val parts = spec?.split('|')?.takeIf { it.size >= 2 } ?: return null
            val base = parts[0].takeIf { it.startsWith("http") } ?: return null
            val levels = parts.drop(1).mapIndexedNotNull { i, raw ->
                val f = raw.split('#')
                if (f.size < 7) return@mapIndexedNotNull null
                Storyboard.Level(
                    index = i,
                    urlTemplate = base,
                    width = f[0].toIntOrNull() ?: return@mapIndexedNotNull null,
                    height = f[1].toIntOrNull() ?: return@mapIndexedNotNull null,
                    count = f[2].toIntOrNull() ?: return@mapIndexedNotNull null,
                    columns = f[3].toIntOrNull() ?: return@mapIndexedNotNull null,
                    rows = f[4].toIntOrNull() ?: return@mapIndexedNotNull null,
                    intervalMs = f[5].toLongOrNull() ?: 0L,
                    name = f[6],
                    sigh = f.getOrNull(7)?.takeIf { it.isNotBlank() },
                )
            }
            return levels.takeIf { it.isNotEmpty() }?.let(::Storyboard)
        }
    }
}
