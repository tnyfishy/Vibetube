package vibe.tube.player

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import vibe.tube.youtube.player.CaptionTrack

data class CaptionCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val words: List<TimedWord> = emptyList(),
    val secondaryText: String? = null,
) {
                                             
    fun textAt(positionMs: Long): String {
        if (words.isEmpty()) return text
        val spoken = buildString { for (w in words) if (w.atMs <= positionMs) append(w.text) }.trim()
        return when {
            spoken.isEmpty() -> text
            text.isEmpty() -> spoken
            else -> text + "\n" + spoken
        }
    }
}

data class ActiveCaption(val primary: String, val secondary: String? = null)

data class TimedWord(val atMs: Long, val text: String)

object CaptionUrls {

    fun timedText(baseUrl: String, translateTo: String?): String {
        val q = baseUrl.indexOf('?')
        val path = if (q >= 0) baseUrl.substring(0, q) else baseUrl
        val query = if (q >= 0) baseUrl.substring(q + 1) else ""
        val kept = query.split('&').filter { it.isNotEmpty() && !it.startsWith("fmt=") && !it.startsWith("tlang=") }
        val params = kept + "fmt=vtt" + listOfNotNull(translateTo?.let { "tlang=$it" })
        return "$path?${params.joinToString("&")}"
    }
}

object VttParser {
    private val timing = Regex("""(?:(\d+):)?(\d{1,2}):(\d{2})[.,](\d{3})\s*-->\s*(?:(\d+):)?(\d{1,2}):(\d{2})[.,](\d{3})""")
    private val tags = Regex("<[^>]*>")
    private val wordTime = Regex("""<(?:(\d+):)?(\d{1,2}):(\d{2})[.,](\d{3})>""")

    fun parse(body: String): List<CaptionCue> {
        val lines = body.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val cues = ArrayList<CaptionCue>()
        var i = 0
        while (i < lines.size) {
            val m = timing.find(lines[i])
            i++
            if (m == null) continue
            val g = m.groupValues
            val start = millis(g[1], g[2], g[3], g[4])
            val end = millis(g[5], g[6], g[7], g[8])
            val text = StringBuilder()
            var words = emptyList<TimedWord>()
            
            while (i < lines.size && lines[i].isNotEmpty()) {
                val raw = lines[i]
                if (wordTime.containsMatchIn(raw)) {
                    words = timedWords(raw, start)
                } else {
                    val line = clean(raw)
                    if (line.isNotEmpty()) {
                        if (text.isNotEmpty()) text.append('\n')
                        text.append(line)
                    }
                }
                i++
            }
            val hasContent = text.isNotEmpty() || words.any { it.text.isNotBlank() }
            if (hasContent && end - start >= 80) cues += CaptionCue(start, end, text.toString(), words)
        }
        cues.sortBy { it.startMs }
        return cues
    }

    private fun timedWords(raw: String, cueStart: Long): List<TimedWord> {
        val out = ArrayList<TimedWord>()
        var at = cueStart
        var last = 0
        for (m in wordTime.findAll(raw)) {
            val piece = clean(raw.substring(last, m.range.first), trim = false)
            if (piece.isNotEmpty()) out += TimedWord(at, piece)
            val g = m.groupValues
            at = millis(g[1], g[2], g[3], g[4])
            last = m.range.last + 1
        }
        val tail = clean(raw.substring(last), trim = false)
        if (tail.isNotEmpty()) out += TimedWord(at, tail)
        return out
    }

    private fun millis(h: String, m: String, s: String, ms: String): Long =
        (h.toLongOrNull() ?: 0L) * 3_600_000L + m.toLong() * 60_000L + s.toLong() * 1_000L + ms.toLong()

    private fun clean(line: String, trim: Boolean = true): String =
        tags.replace(line, "")
            .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ")
            .replace("&lrm;", "").replace("&rlm;", "")
            .let { if (trim) it.trim() else it }
}

fun List<CaptionCue>.textAt(positionMs: Long): String? = captionAt(positionMs)?.primary

fun List<CaptionCue>.captionAt(positionMs: Long): ActiveCaption? {
    if (isEmpty()) return null
    var lo = 0
    var hi = size - 1
    var last = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (this[mid].startMs <= positionMs) {
            last = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    if (last < 0) return null
    var first = last
    while (first > 0 && last - first < 3 && this[first - 1].endMs > positionMs) first--
    val activeCues = (first..last).map { this[it] }.filter { it.endMs > positionMs }
    val primaryLines = activeCues.map { it.textAt(positionMs) }.filter { it.isNotBlank() }.distinctBy { it.trim() }
    if (primaryLines.isEmpty()) return null
    val secondaryLines = activeCues.mapNotNull { it.secondaryText?.takeIf(String::isNotBlank) }.distinctBy { it.trim() }
    return ActiveCaption(
        primary = primaryLines.joinToString("\n"),
        secondary = secondaryLines.takeIf { it.isNotEmpty() }?.joinToString("\n"),
    )
}

/**
 * Turns a caption track into whole passages, each shown at once for as long as it is being said, instead of words
 * appearing one by one. YouTube's automatic captions come word by word with timings: they are joined into sentences,
 * broken at sentence ends, at pauses in the speech, at commas once a line is long, and before a passage outgrows two
 * lines. Written captions already come in phrases; a phrase that runs on into the next without a pause is joined to it.
 */
object CaptionSegments {
    private const val MAX_CHARS = 84
    private const val SOFT_CHARS = 52
    private const val MIN_SENTENCE_CHARS = 18
    private const val PAUSE_MS = 650L
    private const val MAX_SPAN_MS = 7_000L
    private const val LINGER_MS = 1_200L
    private val sentenceEnd = Regex("""[.!?…。！？]["')\]]*$""")
    private val softEnd = Regex("""[,;:，、]$""")

    fun build(cues: List<CaptionCue>): List<CaptionCue> =
        if (cues.any { it.words.isNotEmpty() }) fromWords(cues) else joinPhrases(cues)

    private class Token(val atMs: Long, val text: String, val cueEndMs: Long)

    private fun fromWords(cues: List<CaptionCue>): List<CaptionCue> {
        val tokens = ArrayList<Token>()
        for (cue in cues) for (w in cue.words) {
            val t = w.text.trim()
            if (t.isNotEmpty()) tokens += Token(w.atMs, t, cue.endMs)
        }
        tokens.sortBy { it.atMs }
        if (tokens.isEmpty()) return joinPhrases(cues.map { it.copy(words = emptyList()) })
        class Draft(val start: Long) { val text = StringBuilder(); var lastAt = start; var lastCueEnd = start }
        val drafts = ArrayList<Draft>()
        var cur: Draft? = null
        for (tok in tokens) {
            val d = cur
            if (d != null) {
                val len = d.text.length
                val last = d.text.toString()
                val split = (sentenceEnd.containsMatchIn(last) && len >= MIN_SENTENCE_CHARS) ||
                    (tok.atMs - d.lastAt >= PAUSE_MS && len >= 12) ||
                    (softEnd.containsMatchIn(last) && len >= SOFT_CHARS) ||
                    len + 1 + tok.text.length > MAX_CHARS ||
                    tok.atMs - d.start > MAX_SPAN_MS
                if (split) cur = null
            }
            val draft = cur ?: Draft(tok.atMs).also { drafts += it; cur = it }
            if (draft.text.isNotEmpty()) draft.text.append(' ')
            draft.text.append(tok.text)
            draft.lastAt = tok.atMs
            draft.lastCueEnd = maxOf(draft.lastCueEnd, tok.cueEndMs)
        }
        return drafts.mapIndexed { i, d ->
            val next = drafts.getOrNull(i + 1)?.start
            val spoken = maxOf(d.lastAt + 400, minOf(d.lastCueEnd, d.lastAt + 2_500))
            val end = if (next != null) minOf(next, spoken + LINGER_MS).coerceAtLeast(minOf(next, d.lastAt + 800)) else spoken + LINGER_MS
            CaptionCue(d.start, end, d.text.toString())
        }
    }

    private fun joinPhrases(cues: List<CaptionCue>): List<CaptionCue> {
        val out = ArrayList<CaptionCue>()
        for (cue in cues) {
            val prev = out.lastOrNull()
            val text = cue.text.trim()
            if (text.isEmpty()) continue
            val joinable = prev != null &&
                !sentenceEnd.containsMatchIn(prev.text) &&
                cue.startMs - prev.endMs <= 300 &&
                cue.startMs >= prev.startMs &&
                prev.text.length + 1 + text.length <= MAX_CHARS &&
                cue.endMs - prev.startMs <= MAX_SPAN_MS &&
                !dialogue(prev.text) && !dialogue(text)
            if (joinable && prev != null) {
                out[out.lastIndex] = CaptionCue(prev.startMs, maxOf(prev.endMs, cue.endMs), (prev.text.replace('\n', ' ') + " " + text.replace('\n', ' ')).trim())
            } else {
                out += cue.copy(text = text, words = emptyList())
            }
        }
        return out
    }

    /** Lines marking speakers or sounds ("- Hi", "[music]") are kept as written. */
    private fun dialogue(text: String) = text.lineSequence().any { it.trimStart().startsWith("-") || it.trimStart().startsWith("[") || it.trimStart().startsWith("♪") }
}

class CaptionLoader(private val http: OkHttpClient) {
                                                                                              
    suspend fun load(track: CaptionTrack, userAgent: String): List<CaptionCue> = withContext(Dispatchers.IO) {
        val url = CaptionUrls.timedText(track.url, if (track.isTranslation) track.languageCode else null)
        val request = Request.Builder().url(url).header("User-Agent", userAgent).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) emptyList() else CaptionSegments.build(VttParser.parse(response.body?.string().orEmpty()))
        }
    }
}

object CaptionPicker {
    private fun base(tag: String): String = tag.substringBefore('-').substringBefore('_').lowercase()

    fun translation(captions: List<CaptionTrack>, target: String, name: String): CaptionTrack? {
        val source = captions.firstOrNull { it.isTranslatable && !it.isAutoGenerated && !it.isTranslation }
            ?: captions.firstOrNull { it.isTranslatable && !it.isTranslation }
            ?: return null
        return CaptionTrack(
            languageCode = target,
            name = name,
            url = source.url,
            isAutoGenerated = true,
            isTranslation = true,
        )
    }

    fun choices(captions: List<CaptionTrack>, translations: List<String>, wanted: String, translatedName: (String) -> String): List<CaptionTrack> {
        if (captions.isEmpty()) return emptyList()
        val ordered = captions.sortedBy { it.isAutoGenerated }
        val target = translations.firstOrNull { base(it) == base(wanted) } ?: return ordered
        if (ordered.any { base(it.languageCode) == base(target) }) return ordered
        val extra = translation(ordered, target, translatedName(target)) ?: return ordered
        return ordered + extra
    }

    fun sameLanguage(a: String, b: String): Boolean = base(a) == base(b)

    /**
     * The track to show when subtitles come on: one in the viewer's language when the video has it (written over
     * automatic); otherwise the video's own language, which its automatic track names (a written track in that language
     * over the automatic one), so AI can translate what is actually said. YouTube's machine translations are never
     * picked on their own.
     */
    fun pick(all: List<CaptionTrack>, wanted: String): CaptionTrack? {
        val originals = all.filterNot { it.isTranslation }
        val w = base(wanted)
        originals.firstOrNull { base(it.languageCode) == w && !it.isAutoGenerated }?.let { return it }
        originals.firstOrNull { base(it.languageCode) == w }?.let { return it }
        val spoken = originals.firstOrNull { it.isAutoGenerated }?.languageCode
        if (spoken != null) {
            return originals.firstOrNull { !it.isAutoGenerated && base(it.languageCode) == base(spoken) }
                ?: originals.first { it.isAutoGenerated }
        }
        return originals.firstOrNull() ?: all.firstOrNull()
    }
}
