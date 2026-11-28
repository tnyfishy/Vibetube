package vibe.tube.youtube.player

import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import vibe.tube.core.AppError
import vibe.tube.core.Clock
import vibe.tube.core.PlaybackFailure
import vibe.tube.network.ClientProfile
import vibe.tube.network.InnerTubeClient
import vibe.tube.network.RequestAuth
import vibe.tube.youtube.model.ContentLocale
import vibe.tube.youtube.parser.arr
import vibe.tube.youtube.parser.at
import vibe.tube.youtube.parser.bool
import vibe.tube.youtube.parser.firstObject
import vibe.tube.youtube.parser.int
import vibe.tube.youtube.parser.list
import vibe.tube.youtube.parser.path
import vibe.tube.youtube.parser.str
import vibe.tube.youtube.parser.textOf
import vibe.tube.youtube.potoken.BotGuardCodec
import vibe.tube.youtube.potoken.PoTokenMinter
import okhttp3.HttpUrl.Companion.toHttpUrl
import vibe.tube.youtube.cipher.CipherDeobfuscator
import vibe.tube.youtube.cipher.PipePipeNsigDecoder
import vibe.tube.player.sabr.core.SabrBase64
import vibe.tube.player.sabr.integration.SabrFormat
import vibe.tube.player.sabr.integration.SabrOffer

interface KidsChannelStore {
    fun read(): Set<String>
    fun write(channels: Set<String>)
}

interface WebTokenModeStore {
    fun read(): String?
    fun write(mode: String?)
}

class StreamResolver(
    private val client: InnerTubeClient,
    private val clock: Clock = Clock.System,
    private val profiles: List<ClientProfile> = DEFAULT_PROFILES,

    private val profileTimeoutMs: Long = PROFILE_TIMEOUT_MS,
    val gates: ClientGateRegistry = ClientGateRegistry(clockMs = { clock.nowMillis() }),
    private val fallback: (suspend (videoId: String, locale: ContentLocale) -> ResolvedMedia)? = null,
    private val fallbackTimeoutMs: Long = FALLBACK_TIMEOUT_MS,
    private val poTokens: PoTokenMinter? = null,
    private val streamProbe: StreamAvailabilityProbe = StreamAvailabilityProbe(),
    private val embedConfigs: EmbedConfigFetcher = EmbedConfigFetcher(),
    private val kidsChannelStore: KidsChannelStore? = null,
    private val webTokenModeStore: WebTokenModeStore? = null,
) {
    private enum class WebTokenMode { VideoBound, VisitorBound }

    private sealed interface WebDirectOutcome {
        class Playable(val result: ResolveResult.Playable) : WebDirectOutcome
        data object Refused : WebDirectOutcome
        data object Unavailable : WebDirectOutcome
    }

    private data class PrestartOutcome(val result: ResolveResult?, val error: AppError?)

    @Volatile private var lastKidsWinner: String? = null
    @Volatile private var lastGeneralWinner: String? = null
    @Volatile private var webDirectTokenMode: WebTokenMode? = null
    @Volatile private var cachedVisitorPot: Triple<String, String, Long>? = null

    private val kidsVideos = object : LinkedHashMap<String, Boolean>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 500
    }

    private val kidsChannels = object : LinkedHashMap<String, Boolean>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 200
    }

    init {
        kidsChannelStore?.read()?.forEach { ch ->
            if (ch.isNotBlank()) kidsChannels[ch] = true
        }
        webDirectTokenMode = webTokenModeStore?.read()?.let { saved ->
            WebTokenMode.entries.firstOrNull { it.name == saved }
        }
        // GVS walls these two per visitor, not per client: a fresh visitor is served on them again.
        gates.onGated = { client ->
            if (client == lastKidsWinner) lastKidsWinner = null
            if (client == lastGeneralWinner) lastGeneralWinner = null
            if (client == WEB_DIRECT_CLIENT) setWebTokenMode(null)
            if (client in VISITOR_WALLED_CLIENTS) { rerollVisitor(); gates.clear() }
        }
    }

    private fun setWebTokenMode(mode: WebTokenMode?) {
        webDirectTokenMode = mode
        webTokenModeStore?.write(mode?.name)
    }

    /**
     * The client ladder, then two last chances before giving up: a fresh visitor identity when every
     * client was walled by the bot check, and the independent extractor when the ladder resolved
     * nothing playable. Each runs at most once.
     */
    suspend fun resolve(
        videoId: String,
        locale: ContentLocale,
        auth: RequestAuth?,
        skipClients: Set<String> = emptySet(),
        audioOnly: Boolean = false,
        channelId: String? = null,
        allowSabr: Boolean = true,
    ): ResolveResult {
        val key = ResolveKey(videoId, locale, auth?.accountId, skipClients, audioOnly, allowSabr)
        // A queued-next prefetch and the load that follows it join one ladder instead of opening two.
        return coalescer.run(key) {
            if (skipClients.isEmpty()) {
                resolvedCache.get(key)?.let {
                    android.util.Log.i("Resolver", "$videoId cache: playable client=${it.clientName}")
                    return@run ResolveResult.Playable(it)
                }
            } else {
                resolvedCache.remove(key.copy(skip = emptySet()))
            }
            val generation = resolvedCache.generation
            val result = resolveOnce(videoId, locale, auth, skipClients, audioOnly, channelId, allowSabr)
            if (result is ResolveResult.Playable && skipClients.isEmpty()) resolvedCache.put(key, result.media, generation)
            result
        }
    }

    private data class ResolveKey(
        val videoId: String,
        val locale: ContentLocale,
        val accountId: String?,
        val skip: Set<String>,
        val audioOnly: Boolean,
        val allowSabr: Boolean,
    )
    private val resolvedCache = ResolvedMediaCache<ResolveKey>(clock)

    private val coalescer = InFlightRequestCoalescer<ResolveKey, ResolveResult>(
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO),
    )

    private suspend fun resolveOnce(
        videoId: String,
        locale: ContentLocale,
        auth: RequestAuth?,
        skipClients: Set<String>,
        audioOnly: Boolean,
        channelId: String? = null,
        allowSabr: Boolean = true,
    ): ResolveResult {
        var outcome = ladder(videoId, locale, auth, skipClients, audioOnly, channelId)
        if (outcome is ResolveResult.Blocked && outcome.failure == PlaybackFailure.BotCheck) {
            android.util.Log.w("Resolver", "$videoId: every client was bot-walled, retrying with a fresh visitor")
            rerollVisitor()
            val retry = try {
                ladder(videoId, locale, auth, skipClients, audioOnly, channelId)
            } catch (e: AppError.Network) {
                null
            } catch (e: AppError.Parse) {
                null
            }
            if (retry != null) outcome = retry
        }
        if (!audioOnly && allowSabr && outcome is ResolveResult.Blocked && outcome.failure !in TERMINAL_FAILURES && SABR_ENABLED && poTokens != null && SABR_CLIENT !in skipClients) {
            // Nothing direct plays: a durable web session is worth more than the extractor unattested URLs.
            val offer = try {
                withTimeoutOrNull(SABR_LAST_RESORT_MS) { resolveSabr(videoId, locale) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (offer != null) {
                android.util.Log.i("Resolver", "$videoId sabr-only: playable at ${offer.maxHeight}p")
                return sabrOnly(videoId, offer)
            }
        }
        if (outcome is ResolveResult.Blocked && outcome.failure !in TERMINAL_FAILURES &&
            fallback != null && FALLBACK_CLIENT !in skipClients
        ) {
            val media = try {
                withTimeoutOrNull(fallbackTimeoutMs) { fallback.invoke(videoId, locale) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("Resolver", "$videoId fallback: ${e.javaClass.simpleName}")
                null
            }
            if (media != null && (if (audioOnly) media.audioOnly.isNotEmpty() || media.isLive else media.muxed.isNotEmpty() || media.videoOnly.isNotEmpty() || media.audioOnly.isNotEmpty() || media.hlsUrl != null)) {
                android.util.Log.i("Resolver", "$videoId fallback: playable")
                return ResolveResult.Playable(media)
            }
        }
        if (outcome is ResolveResult.Playable && !audioOnly) return upgradeIfLow(outcome, videoId, locale, skipClients, isKids = isKidsVideo(videoId, channelId), allowSabr = allowSabr)
        return outcome
    }

    /**
     * YouTube increasingly serves the high rungs without direct URLs, so a client can succeed while exposing only a
     * low ladder. The independent extractor gets a short budget to do better; the direct result survives unless it does.
     */
    private suspend fun upgradeIfLow(
        direct: ResolveResult.Playable,
        videoId: String,
        locale: ContentLocale,
        skipClients: Set<String>,
        isKids: Boolean = false,
        allowSabr: Boolean = true,
    ): ResolveResult {
        val media = direct.media
        if (media.isLive || media.clientName == FALLBACK_CLIENT) return direct
        val directHeight = MediaPlanner.availableHeights(media).firstOrNull() ?: 0
        if (directHeight >= UPGRADE_FLOOR) return direct
        val wantSabr = allowSabr && SABR_ENABLED && poTokens != null && SABR_CLIENT !in skipClients
        val wantExtractor = fallback != null && FALLBACK_CLIENT !in skipClients && !(isKids && !wantSabr)
        if (!wantExtractor && !wantSabr) return direct
        // The extractor and a SABR session race inside one budget; as soon as either reaches the floor we ship immediately.
        val (extracted, offer) = kotlinx.coroutines.coroutineScope {
            val ext = async {
                if (!wantExtractor) null else try {
                    withTimeoutOrNull(UPGRADE_BUDGET_MS) { fallback!!.invoke(videoId, locale) }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            }
            val sabr = async {
                if (!wantSabr) null else try {
                    withTimeoutOrNull(UPGRADE_BUDGET_MS) { resolveSabr(videoId, locale) }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            }
            if (!wantExtractor) null to sabr.await()
            else if (!wantSabr) ext.await() to null
            else {
                var extDone: ResolvedMedia? = null
                var sabrDone: SabrOffer? = null
                var earlyWinner: Pair<ResolvedMedia?, SabrOffer?>? = null
                val firstExt = select<Boolean> {
                    ext.onAwait { res -> extDone = res; true }
                    sabr.onAwait { res -> sabrDone = res; false }
                }
                if (firstExt) {
                    val h = extDone?.let { MediaPlanner.availableHeights(it).firstOrNull() } ?: 0
                    if (h >= UPGRADE_FLOOR) {
                        sabr.cancel()
                        earlyWinner = extDone to null
                    }
                } else {
                    if ((sabrDone?.maxHeight ?: 0) >= UPGRADE_FLOOR) {
                        ext.cancel()
                        earlyWinner = null to sabrDone
                    }
                }
                earlyWinner ?: if (firstExt) extDone to sabr.await() else ext.await() to sabrDone
            }
        }
        val extractedHeight = extracted?.let { MediaPlanner.availableHeights(it).firstOrNull() } ?: 0
        val base = if (extracted != null && extractedHeight > directHeight) extracted else media
        val baseHeight = maxOf(directHeight, extractedHeight)
        val withOffer = if (offer != null && offer.maxHeight > baseHeight) base.copy(sabr = offer) else base
        if (withOffer === media) return direct
        android.util.Log.i("Resolver", "$videoId upgraded ${directHeight}p -> extractor=${extractedHeight}p sabr=${offer?.maxHeight ?: 0}p")
        return ResolveResult.Playable(withOffer)
    }

    private fun sabrOnly(videoId: String, offer: SabrOffer) = ResolveResult.Playable(
        ResolvedMedia(
            videoId = videoId, title = null, author = null, durationSeconds = offer.durationMs / 1000,
            isLive = false, hlsUrl = null, muxed = emptyList(), videoOnly = emptyList(), audioOnly = emptyList(),
            captions = emptyList(), expiresAtMillis = null, clientName = SABR_CLIENT,
            userAgent = offer.clientUserAgent, skippedCipherFormats = 0, sabr = offer,
        ),
    )

    /** Pre-warms both web and native visitor identities in parallel at app startup so the first video needs no `/visitor_id` round trip. */
    suspend fun warmUp(locale: ContentLocale = ContentLocale.Default) {
        try {
            kotlinx.coroutines.coroutineScope {
                launch {
                    try {
                        webVisitorData(liveProfile(SABR_PROFILES.first()), locale)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
                launch {
                    try {
                        profiles.firstOrNull { it.nativeApp }?.let { nativeProfile ->
                            nativeVisitorData(nativeProfile.copy(userAgent = nativeUserAgent(nativeProfile, locale)), locale)
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    /** A bot wall is a verdict about one visitor identity; start the next attempt from a new one. */
    fun rerollVisitor() {
        resolvedCache.clear()
        lastKidsWinner = null
        lastGeneralWinner = null
        setWebTokenMode(null)
        cachedVisitorPot = null
        nativeVisitor = null
        webVisitor = null
        client.resetGuestVisitor()
    }

    private suspend fun safeRequest(
        videoId: String,
        locale: ContentLocale,
        auth: RequestAuth?,
        profile: ClientProfile,
        audioOnly: Boolean,
    ): PrestartOutcome = try {
        PrestartOutcome(request(videoId, locale, auth, profile, audioOnly), null)
    } catch (e: AppError.Network) {
        PrestartOutcome(null, e)
    } catch (e: AppError.Parse) {
        PrestartOutcome(null, e)
    }

    private suspend fun ladder(
        videoId: String,
        locale: ContentLocale,
        auth: RequestAuth?,
        skipClients: Set<String>,
        audioOnly: Boolean,
        channelId: String? = null,
        learnChannelOnSuccess: Boolean = false,
    ): ResolveResult {
        var firstBlocked: ResolveResult.Blocked? = null
        var lastError: AppError? = null
        var webTried = false
        // A request the web attempt started early for the next client; the ladder takes it up in its turn.
        val ahead = kotlinx.coroutines.CoroutineScope(kotlin.coroutines.coroutineContext + kotlinx.coroutines.SupervisorJob(kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]))
        var prestarted: Pair<String, kotlinx.coroutines.Deferred<ResolveResult?>>? = null
        var webTask: kotlinx.coroutines.Deferred<WebDirectOutcome>? = null
        if (WEB_DIRECT_CLIENT in skipClients) setWebTokenMode(null)
        val kids = isKidsVideo(videoId, channelId)
        val order = gates.demoted(profiles) { it.name }.let { base ->
            if (kids) kidsOrder(base) else promoteWinner(base, lastGeneralWinner)
        }
        val includeSabr = !audioOnly && SABR_ENABLED && SABR_CLIENT !in skipClients
        try {
            // Kids/label videos: race MWEB directly against WEB_EMBEDDED_PLAYER / TVHTML5 rather than
            // blocking behind MWEB's budget while a fast embed response is already waiting.
            if (kids && !webTried && poTokens != null && WEB_DIRECT_CLIENT !in skipClients && !gates.isGated(WEB_DIRECT_CLIENT)) {
                webTried = true
                webTask = ahead.async { webDirect(videoId, locale, audioOnly, includeSabr) }
            }
            for ((index, profile) in order.withIndex()) {
                if (profile.name in skipClients) continue
                val started = clock.nowMillis()
                val early = prestarted?.takeIf { it.first == profile.name }?.second
                prestarted = null
                val activeWeb = webTask
                val result: ResolveResult?
                if (activeWeb != null) {
                    val profileTask = ahead.async {
                        if (early != null) {
                            try {
                                PrestartOutcome(early.await(), null)
                            } catch (e: AppError.Network) {
                                PrestartOutcome(null, e)
                            } catch (e: AppError.Parse) {
                                PrestartOutcome(null, e)
                            }
                        } else {
                            safeRequest(videoId, locale, null, profile, audioOnly)
                        }
                    }
                    val webWonSelect = select<Boolean> {
                        activeWeb.onAwait { true }
                        profileTask.onAwait { false }
                    }
                    if (webWonSelect) {
                        val outcome = activeWeb.await()
                        webTask = null
                        if (outcome is WebDirectOutcome.Playable) {
                            profileTask.cancel()
                            lastKidsWinner = WEB_DIRECT_CLIENT
                            if (learnChannelOnSuccess) markKidsChannel(channelId ?: outcome.result.media.channelId)
                            return outcome.result
                        }
                        val profOutcome = profileTask.await()
                        if (profOutcome.error != null) {
                            when (val err = profOutcome.error) {
                                is AppError.Network -> android.util.Log.w("Resolver", "$videoId ${profile.name}: network ${err.httpCode ?: err.message}")
                                is AppError.Parse -> android.util.Log.w("Resolver", "$videoId ${profile.name}: unreadable response")
                                else -> Unit
                            }
                            lastError = profOutcome.error
                            continue
                        }
                        result = profOutcome.result
                    } else {
                        val profOutcome = profileTask.await()
                        if (profOutcome.error != null) {
                            when (val err = profOutcome.error) {
                                is AppError.Network -> android.util.Log.w("Resolver", "$videoId ${profile.name}: network ${err.httpCode ?: err.message}")
                                is AppError.Parse -> android.util.Log.w("Resolver", "$videoId ${profile.name}: unreadable response")
                                else -> Unit
                            }
                            lastError = profOutcome.error
                            continue
                        }
                        result = profOutcome.result
                        if (result is ResolveResult.Playable && (!audioOnly || result.media.audioOnly.isNotEmpty() || result.media.isLive)) {
                            val hasPrerollHold = result.media.prerollDeadlineMs > clock.nowMillis()
                            if (hasPrerollHold) {
                                val graceMs = minOf(KIDS_PREROLL_RACE_GRACE_MS, (result.media.prerollDeadlineMs - clock.nowMillis()).coerceAtLeast(0L))
                                val webGrace = withTimeoutOrNull(graceMs) { activeWeb.await() }
                                if (webGrace is WebDirectOutcome.Playable) {
                                    lastKidsWinner = WEB_DIRECT_CLIENT
                                    if (learnChannelOnSuccess) markKidsChannel(channelId ?: webGrace.result.media.channelId)
                                    return webGrace.result
                                }
                                if (webGrace != null) webTask = null
                            }
                            webTask?.cancel()
                            webTask = null
                            lastKidsWinner = profile.name
                            if (learnChannelOnSuccess) markKidsChannel(channelId ?: result.media.channelId)
                            android.util.Log.i("Resolver", "$videoId ${profile.name}: playable (kids-race)")
                            return result
                        }
                        if (result is ResolveResult.Blocked && result.failure in TERMINAL_FAILURES) {
                            activeWeb.cancel()
                            webTask = null
                            return result
                        }
                    }
                } else {
                    result = try {
                        if (early != null) early.await() else request(videoId, locale, null, profile, audioOnly)
                    } catch (e: AppError.Network) {
                        android.util.Log.w("Resolver", "$videoId ${profile.name}: network ${e.httpCode ?: e.message}")
                        lastError = e
                        continue
                    } catch (e: AppError.Parse) {
                        android.util.Log.w("Resolver", "$videoId ${profile.name}: unreadable response")
                        lastError = e
                        continue
                    }
                }
                if (result == null) {
                    android.util.Log.w("Resolver", "$videoId ${profile.name}: timeout after ${clock.nowMillis() - started}ms")
                    lastError = AppError.Network(null, "timeout")
                    continue
                }
                when (result) {
                    is ResolveResult.Playable -> {
                        if (audioOnly && result.media.audioOnly.isEmpty() && !result.media.isLive) {
                            if (firstBlocked == null) firstBlocked = ResolveResult.Blocked(PlaybackFailure.Unavailable, "no audio stream", profile.name)
                            continue
                        }
                        if (kids) {
                            lastKidsWinner = profile.name
                            if (learnChannelOnSuccess) markKidsChannel(channelId ?: result.media.channelId)
                        } else if (!gates.isGated(profile.name) && profiles.size >= 4) {
                            lastGeneralWinner = profile.name
                        }
                        android.util.Log.i("Resolver", "$videoId ${profile.name}: playable")
                        return result
                    }
                    is ResolveResult.Blocked -> {
                        android.util.Log.w("Resolver", "$videoId ${profile.name}: blocked ${result.failure} ${result.detail}")
                        if (firstBlocked == null || firstBlocked.failure == PlaybackFailure.BotCheck) firstBlocked = result
                        if (result.failure in TERMINAL_FAILURES) return result
                        // The first app client to call it unavailable marks a kids or label video: the rest of this
                        // resolve follows the kids order instead of walking every app client.
                        if (!kids && profile.nativeApp && result.failure == PlaybackFailure.Unavailable) {
                            markKidsVideo(videoId)
                            android.util.Log.i("Resolver", "$videoId: unavailable on app clients, using the kids order")
                            return ladder(videoId, locale, auth, skipClients + profile.name, audioOnly, channelId, learnChannelOnSuccess = true)
                        }
                        // Kids and label videos are UNPLAYABLE on the app clients. A web session serves them at once, where
                        // the TV client holds every byte until its pre-roll window has passed.
                        if (result.failure == PlaybackFailure.Unavailable && !webTried && poTokens != null && WEB_DIRECT_CLIENT !in skipClients && !gates.isGated(WEB_DIRECT_CLIENT)) {
                            webTried = true
                            // The web answer can still be refused by the host, and the TV client behind it waits out a
                            // pre-roll window; that window runs while the web attempt is decided, not after it.
                            val next = order.drop(index + 1).firstOrNull { it.name !in skipClients }
                            prestarted = next?.let { n -> n.name to ahead.async { request(videoId, locale, null, n, audioOnly) } }
                            val webOutcome = webDirect(videoId, locale, audioOnly, includeSabr)
                            if (webOutcome is WebDirectOutcome.Playable) {
                                if (kids) lastKidsWinner = WEB_DIRECT_CLIENT
                                if (learnChannelOnSuccess) markKidsChannel(channelId ?: webOutcome.result.media.channelId)
                                return webOutcome.result
                            }
                        }
                    }
                }
            }
            webTask?.let { pendingWeb ->
                val webOutcome = pendingWeb.await()
                if (webOutcome is WebDirectOutcome.Playable) {
                    lastKidsWinner = WEB_DIRECT_CLIENT
                    if (learnChannelOnSuccess) markKidsChannel(channelId ?: webOutcome.result.media.channelId)
                    return webOutcome.result
                }
            }
        } finally {
            ahead.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        }
        if (auth != null && client.clientConfig.clientName !in skipClients) {
            val authenticated = try {
                request(videoId, locale, auth, null, audioOnly)
                    .also { if (it == null) lastError = AppError.Network(null, "timeout") }
            } catch (e: AppError.SessionExpired) {
                throw e
            } catch (e: AppError.Network) {
                lastError = e
                null
            } catch (e: AppError.Parse) {
                lastError = e
                null
            }
            if (authenticated is ResolveResult.Playable && (!audioOnly || authenticated.media.audioOnly.isNotEmpty() || authenticated.media.isLive)) return authenticated
            if (authenticated is ResolveResult.Blocked && (firstBlocked == null || firstBlocked.failure == PlaybackFailure.BotCheck)) {
                firstBlocked = authenticated
            }
        }
        firstBlocked?.let { return it }
        throw lastError ?: AppError.Playback(PlaybackFailure.Unavailable)
    }

    /** Remembers [videoId] (and optionally [channelId]) as made for kids or a label video. */
    fun markKidsVideo(videoId: String, channelId: String? = null) {
        synchronized(kidsVideos) { kidsVideos[videoId] = true }
        markKidsChannel(channelId)
    }

    fun markKidsChannel(channelId: String?) {
        val clean = channelId?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val snapshot = synchronized(kidsChannels) {
            if (kidsChannels[clean] == true) return
            kidsChannels[clean] = true
            kidsChannels.keys.toSet()
        }
        kidsChannelStore?.write(snapshot)
    }

    fun isKidsVideo(videoId: String, channelId: String? = null): Boolean {
        if (synchronized(kidsVideos) { kidsVideos[videoId] == true }) return true
        val clean = channelId?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        return synchronized(kidsChannels) { kidsChannels[clean] == true }
    }

    private fun promoteWinner(order: List<ClientProfile>, winner: String?): List<ClientProfile> {
        if (winner == null || profiles.size < 4 || gates.isGated(winner)) return order
        val index = order.indexOfFirst { it.name == winner }
        if (index <= 0) return order
        return listOf(order[index]) + order.filterIndexed { i, _ -> i != index }
    }

    /** Kids and label videos race TVHTML5 (direct HD adaptive, 0 PoToken) and embed web clients alongside MWEB over blocked app clients. */
    private fun kidsOrder(order: List<ClientProfile>): List<ClientProfile> {
        val (solvers, rest) = order.partition { it.solvesFormats }
        val preferredNames = listOfNotNull(lastKidsWinner, "TVHTML5", "WEB_EMBEDDED_PLAYER").distinct()
        val orderedSolvers = buildList {
            for (name in preferredNames) {
                solvers.firstOrNull { it.name == name && !gates.isGated(name) }?.let(::add)
            }
            solvers.filterTo(this) { it !in this }
        }
        val (apps, others) = rest.partition { it.nativeApp || it.name == "ANDROID_VR" }
        return orderedSolvers + others + apps
    }

    private suspend fun mintVisitorPot(visitor: String): String? {
        val visitorId = BotGuardCodec.visitorId(visitor) ?: return null
        val now = clock.nowMillis()
        cachedVisitorPot?.takeIf { it.first == visitorId && now - it.third < VISITOR_POT_TTL_MS }?.let { return it.second }
        val minted = withTimeoutOrNull(POT_WAIT_MS) { poTokens?.mint(visitorId) } ?: return null
        cachedVisitorPot = Triple(visitorId, minted, clock.nowMillis())
        return minted
    }

    private fun rebindPot(media: ResolvedMedia, pot: String): ResolvedMedia {
        fun rebind(format: StreamFormat) = format.copy(
            url = format.url.toHttpUrl().newBuilder().setQueryParameter("pot", pot).build().toString(),
        )
        return media.copy(
            videoOnly = media.videoOnly.map(::rebind),
            audioOnly = media.audioOnly.map(::rebind),
            muxed = media.muxed.map(::rebind),
        )
    }

    /**
     * GVS binding varies with the web client's experiment. When unknown, probe both video-bound
     * and visitor-bound tokens in parallel so only one network probe round trip is paid.
     */
    private suspend fun webDirect(videoId: String, locale: ContentLocale, audioOnly: Boolean, includeSabr: Boolean = false): WebDirectOutcome {
        val started = clock.nowMillis()
        var result: ResolveResult? = null
        var refusedByHost = false
        val playable = try {
            withTimeoutOrNull(WEB_DIRECT_BUDGET_MS) {
                val answer = requestWebDirect(videoId, locale, includeSabr) ?: return@withTimeoutOrNull null
                result = answer.result
                val direct = answer.result as? ResolveResult.Playable ?: return@withTimeoutOrNull null
                if (audioOnly && direct.media.audioOnly.isEmpty()) return@withTimeoutOrNull null
                // When MWEB already returned an HD SABR offer above the 360p direct muxed stream,
                // MediaPlanner will pick SABR (which uses its own visitor-bound PoToken), so paying a
                // 300ms StreamProbe round trip on the unused 360p itag=18 URL adds pure cold-start lag.
                val directHeight = MediaPlanner.availableHeights(direct.media.copy(sabr = null)).firstOrNull() ?: 0
                if (!audioOnly && includeSabr && direct.media.sabr != null && direct.media.sabr.maxHeight > directHeight && directHeight < UPGRADE_FLOOR) {
                    val fastMedia = if (webDirectTokenMode == WebTokenMode.VisitorBound) {
                        val visitorPot = mintVisitorPot(answer.visitor)
                        if (visitorPot != null) rebindPot(direct.media, visitorPot) else direct.media
                    } else {
                        direct.media
                    }
                    android.util.Log.d("Resolver", "$videoId $WEB_DIRECT_CLIENT: fast-path sabr offer (${direct.media.sabr.maxHeight}p)")
                    return@withTimeoutOrNull ResolveResult.Playable(fastMedia)
                }
                when (webDirectTokenMode) {
                    WebTokenMode.VideoBound -> {
                        android.util.Log.d("Resolver", "$videoId $WEB_DIRECT_CLIENT: fast-path video-bound token")
                        return@withTimeoutOrNull direct
                    }
                    WebTokenMode.VisitorBound -> {
                        val visitorPot = mintVisitorPot(answer.visitor)
                        if (visitorPot != null) {
                            android.util.Log.d("Resolver", "$videoId $WEB_DIRECT_CLIENT: fast-path visitor-bound token")
                            return@withTimeoutOrNull ResolveResult.Playable(rebindPot(direct.media, visitorPot))
                        }
                    }
                    null -> Unit
                }
                kotlinx.coroutines.coroutineScope {
                    val videoProbe = async { isServed(direct.media, audioOnly) }
                    val visitorCandidate = async {
                        val vPot = mintVisitorPot(answer.visitor) ?: return@async null
                        val rebound = rebindPot(direct.media, vPot)
                        if (isServed(rebound, audioOnly)) rebound else null
                    }
                    val videoFirst = select<Boolean> {
                        videoProbe.onAwait { true }
                        visitorCandidate.onAwait { false }
                    }
                    if (videoFirst) {
                        if (videoProbe.await()) {
                            visitorCandidate.cancel()
                            setWebTokenMode(WebTokenMode.VideoBound)
                            android.util.Log.d("Resolver", "$videoId $WEB_DIRECT_CLIENT: accepted video-bound token")
                            direct
                        } else {
                            visitorCandidate.await()?.let { rebound ->
                                setWebTokenMode(WebTokenMode.VisitorBound)
                                android.util.Log.d("Resolver", "$videoId $WEB_DIRECT_CLIENT: accepted visitor-bound token")
                                ResolveResult.Playable(rebound)
                            } ?: run {
                                refusedByHost = true
                                null
                            }
                        }
                    } else {
                        val rebound = visitorCandidate.await()
                        if (rebound != null) {
                            videoProbe.cancel()
                            setWebTokenMode(WebTokenMode.VisitorBound)
                            android.util.Log.d("Resolver", "$videoId $WEB_DIRECT_CLIENT: accepted visitor-bound token")
                            ResolveResult.Playable(rebound)
                        } else if (videoProbe.await()) {
                            setWebTokenMode(WebTokenMode.VideoBound)
                            android.util.Log.d("Resolver", "$videoId $WEB_DIRECT_CLIENT: accepted video-bound token")
                            direct
                        } else {
                            refusedByHost = true
                            null
                        }
                    }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (playable == null) {
            android.util.Log.w("Resolver", "$videoId $WEB_DIRECT_CLIENT: ${(result as? ResolveResult.Blocked)?.failure ?: if (refusedByHost) "refused by host" else "unavailable"} after ${clock.nowMillis() - started}ms")
            if (refusedByHost) {
                gates.reportRefused(WEB_DIRECT_CLIENT)
                return WebDirectOutcome.Refused
            }
            return WebDirectOutcome.Unavailable
        }
        gates.reportSuccess(WEB_DIRECT_CLIENT)
        android.util.Log.i("Resolver", "$videoId $WEB_DIRECT_CLIENT: playable +${clock.nowMillis() - started}ms")
        return WebDirectOutcome.Playable(playable)
    }

    private data class StampedSource(val sts: Int, val fromRemote: Boolean)

    private suspend fun resolveSignatureTimestamp(): StampedSource? {
        val local = try {
            withTimeoutOrNull(SIGNATURE_TIMESTAMP_WAIT_MS) { CipherDeobfuscator.ensureSignatureTimestamp() }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (local != null) return StampedSource(local, fromRemote = false)
        val remote = try {
            withTimeoutOrNull(SIGNATURE_TIMESTAMP_WAIT_MS) { PipePipeNsigDecoder.signatureTimestamp() }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        return remote?.let { StampedSource(it, fromRemote = true) }
    }

    private data class WebAnswer(val result: ResolveResult, val visitor: String)

    private suspend fun requestWebDirect(videoId: String, locale: ContentLocale, includeSabr: Boolean = false): WebAnswer? {
        val minter = poTokens ?: return null
        val profile = liveProfile(SABR_PROFILES.first { it.name == WEB_DIRECT_CLIENT })
        return kotlinx.coroutines.coroutineScope {
            val visitorDeferred = async { webVisitorData(profile, locale) }
            val potDeferred = async { withTimeoutOrNull(POT_WAIT_MS) { minter.mint(videoId) } }
            val stsDeferred = async { resolveSignatureTimestamp() }
            val warm = async { CipherDeobfuscator.warmUp() }
            val visitor = visitorDeferred.await()
            val pot = if (visitor != null) potDeferred.await() else null
            val stamped = if (visitor != null && pot != null) stsDeferred.await() else null
            if (visitor == null || pot == null || stamped == null) {
                visitorDeferred.cancel()
                potDeferred.cancel()
                stsDeferred.cancel()
                warm.cancel()
                return@coroutineScope null
            }
            val cpn = randomToken(16)
            val response = client.post(
                "player", playerBody(videoId, cpn, false, pot, stamped.sts), locale, null,
                skipLoggedOutCheck = true, profile = profile, visitorOverride = visitor,
            )
            if (stamped.fromRemote) warm.cancel() else warm.await()
            val parsed = parse(FormatSolver.solve(response.root, preferRemote = stamped.fromRemote), videoId, WEB_DIRECT_CLIENT, profile.userAgent, cpn, pot)
            val enriched = if (includeSabr && parsed is ResolveResult.Playable &&
                response.root.path("streamingData", "serverAbrStreamingUrl").str?.isNotEmpty() == true
            ) {
                val sessionPot = mintVisitorPot(visitor) ?: pot
                val offer = extractSabrOffer(response.root, profile, visitor, sessionPot, cpn)
                if (offer != null) ResolveResult.Playable(parsed.media.copy(sabr = offer)) else parsed
            } else parsed
            WebAnswer(enriched, visitor)
        }
    }

    suspend fun alternateCaptions(videoId: String, locale: ContentLocale, excludeClient: String): ResolvedMedia? {
        for (profile in profiles) {
            if (profile.name == excludeClient) continue
            val media = try {
                (request(videoId, locale, null, profile) as? ResolveResult.Playable)?.media
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (media != null && media.captions.isNotEmpty()) return media
        }
        return null
    }

    @Volatile private var nativeVisitor: Pair<String, Long>? = null
    @Volatile private var webVisitor: Pair<String, Long>? = null

    private suspend fun nativeVisitorData(profile: ClientProfile, locale: ContentLocale): String? {
        val cached = nativeVisitor
        if (cached != null && clock.nowMillis() - cached.second < VISITOR_TTL_MS) return cached.first
        val fresh = try {
            client.post("visitor_id", JsonObject(emptyMap()), locale, null, skipLoggedOutCheck = true, profile = profile, withoutVisitor = true).visitorData
        } catch (e: kotlinx.coroutines.CancellationException) {
            
            throw e
        } catch (e: Exception) {
            null
        }
        if (fresh != null) nativeVisitor = fresh to clock.nowMillis()
        return fresh
    }

    private data class ClientAnswer(val result: ResolveResult, val waitMs: Long)

    private fun liveProfile(profile: ClientProfile): ClientProfile =
        if (profile.name == "MWEB") profile.copy(userAgent = ClientUserAgents.mweb()) else profile

    private suspend fun request(videoId: String, locale: ContentLocale, auth: RequestAuth?, profile: ClientProfile?, audioOnly: Boolean = false): ResolveResult? {
        val answer = withTimeoutOrNull(profileTimeoutMs) { requestAnswer(videoId, locale, auth, profile) } ?: return null
        val result = answer.result
        if (result is ResolveResult.Playable && answer.waitMs > 0) {
            return ResolveResult.Playable(result.media.copy(prerollDeadlineMs = clock.nowMillis() + answer.waitMs))
        }
        return result
    }

    private suspend fun requestAnswer(videoId: String, locale: ContentLocale, auth: RequestAuth?, rawProfile: ClientProfile?): ClientAnswer {
        val profile = rawProfile?.let(::liveProfile)
        val native = profile?.nativeApp == true
        val cpn = if (native) randomToken(16) else null
        val isEmbedded = profile?.name == "WEB_EMBEDDED_PLAYER"
        val (tokens, embedConfig, stamped) = kotlinx.coroutines.coroutineScope {
            val tokensDeferred = async {
                if (profile?.poToken == true && profile.name in WEB_TOKEN_CLIENTS) tokensFor(videoId, profile, locale) else null
            }
            val embedDeferred = async {
                if (isEmbedded) embedConfigs.fetch(videoId, locale) else null
            }
            val stsDeferred = async {
                if (profile?.signatureTimestamp == true) resolveSignatureTimestamp() else null
            }
            val fetchedEmbed = embedDeferred.await()
            val resolvedSts = stsDeferred.await() ?: fetchedEmbed?.signatureTimestamp?.let { StampedSource(it, fromRemote = false) }
            Triple(tokensDeferred.await(), fetchedEmbed, resolvedSts)
        }
        if (profile?.signatureTimestamp == true && stamped == null) {
            return ClientAnswer(ResolveResult.Blocked(PlaybackFailure.Unavailable, "no signature timestamp", profile.name), 0)
        }
        val sts = stamped?.sts
        val body = playerBody(
            videoId = videoId,
            cpn = cpn,
            native = native,
            playerPot = tokens?.player,
            sts = sts,
            isEmbeddedPlayer = isEmbedded,
            encryptedHostFlags = embedConfig?.encryptedHostFlags,
        )
        val response = if (native && profile != null) {
            val ua = nativeUserAgent(profile, locale)
            val tuned = profile.copy(userAgent = ua)
            client.post(
                "player", body, locale, auth, skipLoggedOutCheck = true, profile = tuned,
                query = mapOf("t" to randomToken(12), "id" to videoId),
                visitorOverride = tokens?.visitor ?: nativeVisitorData(tuned, locale),
            )
        } else {
            client.post(
                "player", body, locale, auth, skipLoggedOutCheck = true, profile = profile,
                visitorOverride = tokens?.visitor,
            )
        }
        val name = profile?.name ?: client.clientConfig.clientName
        val ua = if (native && profile != null) nativeUserAgent(profile, locale) else profile?.userAgent ?: client.clientConfig.userAgent
        val answeredAt = System.nanoTime()
        val root = if (profile?.solvesFormats == true) FormatSolver.solve(response.root, preferRemote = stamped?.fromRemote == true) else response.root
        val result = parse(root, videoId, name, ua, cpn, tokens?.stream)
        val waitMs = if (result is ResolveResult.Playable && profile?.solvesFormats == true) {
            PrerollWait.of(root["adPlacements"] as? kotlinx.serialization.json.JsonArray) - (System.nanoTime() - answeredAt) / 1_000_000
        } else 0L
        return ClientAnswer(result, waitMs.coerceAtLeast(0))
    }

    private class RequestTokens(val visitor: String, val player: String?, val stream: String?)

    /**
     * The tokens for one request. The player token is bound to the video and the stream token to the
     * visitor the request carries, so the visitor is fixed first and sent with the request: a token
     * minted for any other visitor is refused by the stream host. Null means "go without".
     */
    private suspend fun tokensFor(videoId: String, profile: ClientProfile, locale: ContentLocale): RequestTokens? {
        val minter = poTokens ?: return null
        val visitor = webVisitorData(profile, locale) ?: return null
        return kotlinx.coroutines.coroutineScope {
            val playerDef = async { withTimeoutOrNull(POT_WAIT_MS) { minter.mint(videoId) } }
            val streamDef = async { mintVisitorPot(visitor) }
            val player = playerDef.await()
            val stream = streamDef.await()
            android.util.Log.d("Resolver", "$videoId ${profile.name}: pot player=${player != null} stream=${stream != null}")
            RequestTokens(visitor, player, stream)
        }
    }

    private fun playerBody(
        videoId: String,
        cpn: String?,
        native: Boolean,
        playerPot: String?,
        sts: Int? = null,
        reloadToken: String? = null,
        isEmbeddedPlayer: Boolean = false,
        encryptedHostFlags: String? = null,
    ) = buildJsonObject {
        put("videoId", videoId)
        if (cpn != null) put("cpn", cpn)
        put("contentCheckOk", true)
        put("racyCheckOk", true)
        if (!native) {
            put("playbackContext", buildJsonObject {
                put("contentPlaybackContext", buildJsonObject {
                    put("html5Preference", "HTML5_PREF_WANTS")
                    put("referer", if (isEmbeddedPlayer) "https://www.youtube.com/embed/$videoId" else "https://www.youtube.com/watch?v=$videoId")
                    put("vis", 0)
                    put("splay", false)
                    put("lactMilliseconds", "-1")
                    if (sts != null) put("signatureTimestamp", sts)
                    if (encryptedHostFlags != null) put("encryptedHostFlags", encryptedHostFlags)
                })
                if (reloadToken != null) {
                    put("reloadPlaybackContext", buildJsonObject {
                        put("reloadPlaybackParams", buildJsonObject { put("token", reloadToken) })
                    })
                }
            })
            if (isEmbeddedPlayer) {
                put("thirdParty", buildJsonObject {
                    put("embedUrl", "https://www.youtube.com/embed/$videoId")
                })
            }
        }
        if (playerPot != null) {
            put("serviceIntegrityDimensions", buildJsonObject { put("poToken", playerPot) })
        }
    }

    /**
     * A SABR-capable answer from a web client: the player request carries the video-bound token and the signature
     * timestamp, and the answer's `serverAbrStreamingUrl` and ustreamer config open the streaming session. Null when
     * any step is unavailable; callers keep whatever they had.
     *
     * @param reloadToken set when the streaming host demanded a fresh player response mid-session.
     * @param cpn the session playback nonce, kept stable across reloads.
     */
    suspend fun resolveSabr(
        videoId: String,
        locale: ContentLocale,
        reloadToken: String? = null,
        cpn: String? = null,
        clientNameId: Int = MWEB_NAME_ID,
    ): SabrOffer? {
        val minter = poTokens ?: return null
        val profile = liveProfile(SABR_PROFILES.firstOrNull { it.nameId == clientNameId.toString() } ?: SABR_PROFILES.first())
        val prep = kotlinx.coroutines.coroutineScope {
            val visitorDef = async { webVisitorData(profile, locale) }
            val potDef = async { withTimeoutOrNull(POT_WAIT_MS) { minter.mint(videoId) } }
            val stsDef = async { resolveSignatureTimestamp()?.sts }
            val v = visitorDef.await()
            val p = if (v != null) potDef.await() else null
            if (v == null || p == null) {
                visitorDef.cancel()
                potDef.cancel()
                stsDef.cancel()
                return@coroutineScope null
            }
            Triple(v, p, stsDef.await())
        } ?: return null
        val (visitor, pot, sts) = prep
        val sessionCpn = cpn ?: randomToken(16)
        // The streaming host binds its token to the visitor, the player endpoint binds its to the video.
        val sessionPot = mintVisitorPot(visitor) ?: pot
        val response = try {
            withTimeoutOrNull(WEB_PLAYER_TIMEOUT_MS) {
                client.post(
                    "player", playerBody(videoId, sessionCpn, false, pot, sts, reloadToken), locale, null,
                    skipLoggedOutCheck = true, profile = profile, visitorOverride = visitor,
                )
            }
        } catch (e: AppError.Network) {
            null
        } catch (e: AppError.Parse) {
            null
        } ?: return null
        val root = response.root
        return extractSabrOffer(root, profile, visitor, sessionPot, sessionCpn)
    }

    private suspend fun extractSabrOffer(
        root: JsonObject,
        profile: ClientProfile,
        visitor: String,
        sessionPot: String,
        sessionCpn: String,
    ): SabrOffer? {
        if (root.path("playabilityStatus", "status").str != "OK") return null
        val streaming = root.at("streamingData") ?: return null
        val rawUrl = streaming.at("serverAbrStreamingUrl").str?.takeIf { it.isNotEmpty() } ?: return null
        val config = root.path("playerConfig", "mediaCommonConfig", "mediaUstreamerRequestConfig", "videoPlaybackUstreamerConfig").str
            ?.takeIf { it.isNotEmpty() }?.let(SabrBase64::decode)?.takeIf { it.isNotEmpty() } ?: return null
        val formats = streaming.at("adaptiveFormats").list().mapNotNull { f ->
            SabrFormat(
                itag = f.at("itag").int ?: return@mapNotNull null,
                lastModified = f.at("lastModified").str?.toLongOrNull() ?: 0L,
                xtags = f.at("xtags").str.orEmpty(),
                mimeType = f.at("mimeType").str ?: return@mapNotNull null,
                bitrate = f.at("averageBitrate").int ?: f.at("bitrate").int ?: 0,
                height = f.at("height").int ?: 0,
                audioTrackId = f.path("audioTrack", "id").str,
                isAutoDubbed = f.path("audioTrack", "isAutoDubbed").bool == true,
                isAudio = (f.at("mimeType").str ?: "").startsWith("audio/"),
            )
        }
        if (formats.none { !it.isAudio } || formats.none { it.isAudio }) return null
        // The streaming URL carries a throttling `n` like any other web URL.
        val url = CipherDeobfuscator.transformNParamInUrl(rawUrl).takeIf { it != rawUrl }
            ?: if (PipePipeNsigDecoder.rawN(rawUrl) != null) PipePipeNsigDecoder.deobfuscateUrl(rawUrl) ?: rawUrl else rawUrl
        val durationMs = streaming.at("adaptiveFormats").list().firstNotNullOfOrNull { it.at("approxDurationMs").str?.toLongOrNull() }
            ?: root.path("videoDetails", "lengthSeconds").str?.toLongOrNull()?.times(1000L) ?: 0L
        return SabrOffer(
            streamingUrl = url,
            ustreamerConfig = config,
            poToken = sessionPot,
            visitorId = visitor,
            cpn = sessionCpn,
            clientNameId = profile.nameId.toInt(),
            clientVersion = profile.version,
            clientUserAgent = profile.userAgent,
            durationMs = durationMs,
            formats = formats,
        )
    }

    private suspend fun webVisitorData(profile: ClientProfile, locale: ContentLocale): String? {
        val cached = webVisitor
        if (cached != null && clock.nowMillis() - cached.second < VISITOR_TTL_MS) return cached.first
        val fresh = try {
            client.post("visitor_id", JsonObject(emptyMap()), locale, null, skipLoggedOutCheck = true, profile = profile, withoutVisitor = true).visitorData
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (fresh != null) webVisitor = fresh to clock.nowMillis()
        return fresh
    }

    /** A visitor identity for callers outside the ladder (the fallback extractor), so its tokens match what it sends. */
    suspend fun visitorData(locale: ContentLocale = ContentLocale.Default): String? =
        profiles.firstOrNull { it.nativeApp }?.let { nativeVisitorData(it.copy(userAgent = nativeUserAgent(it, locale)), locale) }

    /** The stream host refused a token it was given; the next attempt must attest again. */
    fun reportTokenRejected() {
        resolvedCache.clear()
        setWebTokenMode(null)
        cachedVisitorPot = null
        poTokens?.invalidate()
    }

    private suspend fun isServed(media: ResolvedMedia, audioOnly: Boolean = false): Boolean {
        val url = (if (audioOnly) media.audioOnly else media.videoOnly + media.muxed + media.audioOnly).firstOrNull()?.url ?: return !audioOnly
        return streamProbe.isServed(url, media.userAgent)
    }

    private fun nativeUserAgent(profile: ClientProfile, locale: ContentLocale): String =
        profile.userAgent.replace("{region}", locale.region)

    fun parse(root: JsonElement, videoId: String, clientName: String, userAgent: String, cpn: String? = null, pot: String? = null): ResolveResult {
        val status = root.path("playabilityStatus", "status").str
        val reason = root.path("playabilityStatus", "reason").str
            ?: root.firstObject("playerErrorMessageRenderer").at("reason").textOf()
        if (status != "OK" && status != null) {
            val scheduled = root.path("playabilityStatus", "liveStreamability", "liveStreamabilityRenderer", "offlineSlate", "liveStreamOfflineSlateRenderer", "scheduledStartTime")
                .str?.toLongOrNull()?.times(1000L)
            return ResolveResult.Blocked(classify(status, reason, root), reason, clientName, scheduled)
        }
        val streaming = root.at("streamingData")
        if (streaming == null) {
            return ResolveResult.Blocked(PlaybackFailure.Unavailable, reason, clientName)
        }
        if (root.toString().contains("\"drmFamilies\"") || streaming.toString().contains("\"drmTrackType\"")) {
            return ResolveResult.Blocked(PlaybackFailure.DrmUnsupported, reason, clientName)
        }
        android.util.Log.d(
            "Resolver",
            "$videoId $clientName: formats direct=${streaming.at("formats").list().count { it.at("url").str != null } + streaming.at("adaptiveFormats").list().count { it.at("url").str != null }} " +
                "ciphered=${streaming.at("formats").list().count { it.at("signatureCipher") != null } + streaming.at("adaptiveFormats").list().count { it.at("signatureCipher") != null }} " +
                "abr=${streaming.at("serverAbrStreamingUrl").str != null} hls=${streaming.at("hlsManifestUrl").str != null}",
        )
        var skipped = 0
        fun parseFormats(key: String): List<StreamFormat> = streaming.at(key).list().mapNotNull { f ->
            val url = f.at("url").str?.let { raw -> raw + (if (cpn != null) "&cpn=$cpn" else "") + (if (pot != null) "&pot=$pot" else "") }
            if (url == null) {
                if (f.at("signatureCipher") != null || f.at("cipher") != null) skipped++
                return@mapNotNull null
            }
            val mime = f.at("mimeType").str ?: return@mapNotNull null
            StreamFormat(
                itag = f.at("itag").int ?: return@mapNotNull null,
                url = url,
                mimeType = mime.substringBefore(';').trim(),
                codecs = Regex("codecs=\"([^\"]+)\"").find(mime)?.groupValues?.get(1),
                bitrate = f.at("bitrate").int ?: f.at("averageBitrate").int ?: 0,
                width = f.at("width").int,
                height = f.at("height").int,
                fps = f.at("fps").int,
                qualityLabel = f.at("qualityLabel").str,
                audioTrackId = f.path("audioTrack", "id").str,
                audioTrackName = f.path("audioTrack", "displayName").str,
                isDefaultAudio = f.path("audioTrack", "audioIsDefault").bool == true,
                contentLength = f.at("contentLength").str?.toLongOrNull(),
                audioQuality = f.at("audioQuality").str,
                audioSampleRate = f.at("audioSampleRate").str?.toIntOrNull(),
                audioChannels = f.at("audioChannels").int,
                isDrc = f.at("isDrc").bool == true || f.at("xtags").str?.contains("drc") == true,
                initStart = f.path("initRange", "start").str?.toLongOrNull(),
                initEnd = f.path("initRange", "end").str?.toLongOrNull(),
                indexStart = f.path("indexRange", "start").str?.toLongOrNull(),
                indexEnd = f.path("indexRange", "end").str?.toLongOrNull(),
            )
        }
        val muxed = parseFormats("formats")
        val adaptive = parseFormats("adaptiveFormats")
        val details = root.at("videoDetails")
        val isLive = details.at("isLive").bool == true || details.at("isLiveContent").bool == true && streaming.at("hlsManifestUrl") != null
        val hls = streaming.at("hlsManifestUrl").str
        if (muxed.isEmpty() && adaptive.isEmpty() && hls == null && streaming.at("dashManifestUrl").str == null) {
            return ResolveResult.Blocked(
                if (skipped > 0) PlaybackFailure.CipherUnsupported else PlaybackFailure.NoCompatibleStream,
                reason,
                clientName,
            )
        }
        val expires = streaming.at("expiresInSeconds").str?.toLongOrNull()?.let { clock.nowMillis() + it * 1000 }
        val captions = root.path("captions", "playerCaptionsTracklistRenderer", "captionTracks").list().mapNotNull { c ->
            val base = c.at("baseUrl").str ?: return@mapNotNull null
            CaptionTrack(
                languageCode = c.at("languageCode").str ?: return@mapNotNull null,
                name = c.at("name").textOf() ?: c.at("languageCode").str.orEmpty(),
                url = base,
                isAutoGenerated = c.at("kind").str == "asr",
                isTranslatable = c.at("isTranslatable").bool == true,
            )
        }
        val captionTranslations = root.path("captions", "playerCaptionsTracklistRenderer", "translationLanguages").list()
            .mapNotNull { it.at("languageCode").str }
        return ResolveResult.Playable(
            ResolvedMedia(
                videoId = videoId,
                title = details.at("title").str,
                author = details.at("author").str,
                durationSeconds = details.at("lengthSeconds").str?.toLongOrNull(),
                isLive = isLive,
                hlsUrl = hls,
                dashUrl = streaming.at("dashManifestUrl").str,
                muxed = muxed.filter { it.isVideo },
                videoOnly = adaptive.filter { it.isVideo },
                audioOnly = adaptive.filter { it.isAudio },
                captions = captions,
                captionTranslations = captionTranslations,
                storyboard = Storyboard.parse(root.path("storyboards", "playerStoryboardSpecRenderer", "spec").str),
                expiresAtMillis = expires,
                loudnessDb = root.path("playerConfig", "audioConfig", "loudnessDb")?.toString()?.toDoubleOrNull(),
                clientName = clientName,
                userAgent = userAgent,
                skippedCipherFormats = skipped,
                publishedAt = root.path("microformat", "playerMicroformatRenderer", "publishDate").str
                    ?: root.path("microformat", "playerMicroformatRenderer", "uploadDate").str,
                channelId = details.at("channelId").str,
            ),
        )
    }

    companion object {
        private const val VISITOR_TTL_MS = 60L * 60 * 1000
        private const val VISITOR_POT_TTL_MS = 45L * 60 * 1000
        const val PROFILE_TIMEOUT_MS = 7_000L
        const val FALLBACK_TIMEOUT_MS = 12_000L
        private const val POT_WAIT_MS = 3_000L
        private const val KIDS_PREROLL_RACE_GRACE_MS = 1_200L
        private const val WEB_PLAYER_TIMEOUT_MS = 10_000L
        private const val MWEB_NAME_ID = 2

        /** Skip-list entry that keeps a failed SABR session from being offered again for the same video. */
        const val SABR_CLIENT = "SABR"

        /** Web clients whose token the app can mint; MWEB first, as it carries every dubbed audio track. */
        val SABR_PROFILES: List<ClientProfile> = listOf(
            ClientProfile(
                name = "MWEB",
                version = "2.20250122.04.00",
                nameId = "2",
                userAgent = ClientUserAgents.MWEB,
                platform = "MOBILE",
                signatureTimestamp = true,
                extraHeaders = mapOf("X-Goog-Api-Format-Version" to "1", "Referer" to "https://www.youtube.com/"),
                extras = mapOf("utcOffsetMinutes" to JsonPrimitive(0)),
            ),
            ClientProfile(
                name = "WEB",
                version = "2.20260710.06.00",
                nameId = "1",
                userAgent = ClientUserAgents.WEB,
                platform = "DESKTOP",
                signatureTimestamp = true,
                extraHeaders = mapOf("X-Goog-Api-Format-Version" to "1", "Referer" to "https://www.youtube.com/"),
                extras = mapOf("utcOffsetMinutes" to JsonPrimitive(0)),
            ),
        )
        const val UPGRADE_FLOOR = 720
        const val SABR_ENABLED = true
        private const val SABR_LAST_RESORT_MS = 12_000L

        /** Kids and label videos go to the web player before the TV client; see [webDirect]. */
        const val WEB_DIRECT_CLIENT = "MWEB"
        private const val WEB_DIRECT_BUDGET_MS = 4_000L
        const val UPGRADE_BUDGET_MS = 3_000L
        private val VISITOR_WALLED_CLIENTS = setOf("VISIONOS", "ANDROID_VR")
        private val WEB_TOKEN_CLIENTS = setOf("WEB", "MWEB", "WEB_REMIX", "WEB_CREATOR", "WEB_EMBEDDED_PLAYER")
        private const val SIGNATURE_TIMESTAMP_WAIT_MS = 4_000L

        /** The name the fallback extractor stamps on its media, so a failed one can be skipped on the next load. */
        const val FALLBACK_CLIENT = "NewPipeExtractor"
        private const val TOKEN_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

        private val random = java.security.SecureRandom()

        private fun randomToken(length: Int): String =
            buildString(length) { repeat(length) { append(TOKEN_ALPHABET[random.nextInt(TOKEN_ALPHABET.length)]) } }

        private val TERMINAL_FAILURES = setOf(
            PlaybackFailure.Private,
            PlaybackFailure.MembersOnly,
            PlaybackFailure.Removed,
            PlaybackFailure.RegionBlocked,
            PlaybackFailure.DrmUnsupported,
            PlaybackFailure.Upcoming,
        )

        fun classify(status: String, reason: String?, root: JsonElement): PlaybackFailure {
            val text = (reason ?: "").lowercase()
            return when {
                text.contains("members-only") || text.contains("members only") || text.contains("join this channel") || text.contains("hội viên") -> PlaybackFailure.MembersOnly
                text.contains("not a bot") || text.contains("bot") -> PlaybackFailure.BotCheck
                text.contains("age") || status == "AGE_VERIFICATION_REQUIRED" || status == "CONTENT_CHECK_REQUIRED" -> PlaybackFailure.AgeRestricted
                text.contains("private") -> PlaybackFailure.Private
                text.contains("country") || text.contains("region") || text.contains("location") -> PlaybackFailure.RegionBlocked
                text.contains("removed") || text.contains("deleted") || text.contains("terminated") || text.contains("no longer available") -> PlaybackFailure.Removed
                status == "LOGIN_REQUIRED" -> PlaybackFailure.LoginRequired
                status == "LIVE_STREAM_OFFLINE" || text.contains("premiere") || text.contains("will begin") || text.contains("công chiếu") -> PlaybackFailure.Upcoming
                else -> PlaybackFailure.Unavailable
            }
        }

        /**
         * Native fallback clients cannot use this app's web BotGuard token. They remain unattested,
         * below the TV and web paths that can serve the complete video.
         */
        private fun vrProfile(version: String, osVersion: String, model: String, userAgent: String) = ClientProfile(
            name = "ANDROID_VR",
            version = version,
            nameId = "28",
            userAgent = userAgent,
            extras = mapOf(
                "deviceMake" to JsonPrimitive("Oculus"),
                "deviceModel" to JsonPrimitive("Quest 3"),
                "osName" to JsonPrimitive("Android"),
                "osVersion" to JsonPrimitive(osVersion),
                "androidSdkVersion" to JsonPrimitive(32),
            ),
        )

        val DEFAULT_PROFILES: List<ClientProfile> = listOf(
            
            ClientProfile(
                name = "VISIONOS",
                version = "1.04",
                nameId = "101",
                userAgent = ClientUserAgents.VISIONOS,
                platform = "MOBILE",
                baseUrl = "https://youtubei.googleapis.com/",
                nativeApp = true,
                extraHeaders = mapOf("X-Goog-Api-Format-Version" to "2"),
                extras = mapOf(
                    "clientScreen" to JsonPrimitive("WATCH"),
                    "deviceMake" to JsonPrimitive("Apple"),
                    "deviceModel" to JsonPrimitive("RealityDevice17,1"),
                    "osName" to JsonPrimitive("visionOS"),
                    "osVersion" to JsonPrimitive("26.6.0.23O770"),
                    "utcOffsetMinutes" to JsonPrimitive(0),
                ),
            ),
            // Keeps serving a visitor the app clients have been walled for; every format is signed, so the
            // signature timestamp and the solve are part of the request.
            ClientProfile(
                name = "TVHTML5",
                version = "5.20260707",
                nameId = "7",
                userAgent = ClientUserAgents.TV_TIZEN,
                signatureTimestamp = true,
                solvesFormats = true,
                extras = mapOf(
                    "osName" to JsonPrimitive("Tizen"),
                    "osVersion" to JsonPrimitive("2.4.0"),
                    "deviceMake" to JsonPrimitive("Samsung"),
                    "deviceModel" to JsonPrimitive("SmartTV"),
                ),
            ),
            ClientProfile(
                name = "WEB_EMBEDDED_PLAYER",
                version = "1.20260710.01.00",
                nameId = "56",
                userAgent = ClientUserAgents.WEB,
                signatureTimestamp = true,
                solvesFormats = true,
                extraHeaders = mapOf(
                    "X-Goog-Api-Format-Version" to "1",
                    "Origin" to "https://www.youtube.com",
                    "Referer" to "https://www.youtube.com/",
                ),
                extras = mapOf("utcOffsetMinutes" to JsonPrimitive(0)),
            ),
            ClientProfile(
                name = "WEB_CREATOR",
                version = "1.20260710.01.00",
                nameId = "62",
                userAgent = ClientUserAgents.WEB,
                signatureTimestamp = true,
                solvesFormats = true,
                poToken = true,
                extraHeaders = mapOf(
                    "X-Goog-Api-Format-Version" to "1",
                    "Referer" to "https://www.youtube.com/",
                ),
                extras = mapOf("utcOffsetMinutes" to JsonPrimitive(0)),
            ),
            ClientProfile(
                name = "IOS",
                version = "20.10.4",
                nameId = "5",
                userAgent = ClientUserAgents.IOS,
                extras = mapOf(
                    "deviceMake" to JsonPrimitive("Apple"),
                    "deviceModel" to JsonPrimitive("iPhone16,2"),
                    "osName" to JsonPrimitive("iPhone"),
                    "osVersion" to JsonPrimitive("18.3.2.22D82"),
                ),
            ),
            ClientProfile(
                name = "ANDROID",
                version = "20.10.38",
                nameId = "3",
                userAgent = ClientUserAgents.ANDROID,
                extras = mapOf(
                    "osName" to JsonPrimitive("Android"),
                    "osVersion" to JsonPrimitive("11"),
                    "androidSdkVersion" to JsonPrimitive(30),
                ),
            ),
            vrProfile("1.65.10", "12L", "eureka-user", ClientUserAgents.ANDROID_VR),
            vrProfile("1.61.48", "12", "Quest 3", ClientUserAgents.ANDROID_VR_1_61_48),
            vrProfile("1.43.32", "12", "Quest 3", ClientUserAgents.ANDROID_VR_1_43_32),
        )
    }
}
