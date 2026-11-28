package vibe.tube.data.translate

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import vibe.tube.data.ai.*

class CommentTranslationRouterTest {
    @Test fun routesOnOffAndKeepsDefaultAndAiCachesSeparate() = runTest {
        val enabled = MutableStateFlow(false)
        var web = 0; var ai = 0
        val router = CommentTranslationRouter(enabled,
            { _, _ -> web++; Translation("default", "en") },
            { _, _ -> ai++; Translation("ai", "auto", isAi = true) })
        assertEquals("default", router.translate("Slang", "vi")!!.text)
        enabled.value = true
        assertTrue(router.translate("Slang", "vi")!!.isAi)
        assertTrue(router.translate("Slang", "vi")!!.isAi)
        assertEquals(1, ai)
        enabled.value = false
        assertFalse(router.translate("Slang", "vi")!!.isAi)
        assertEquals(1, web)
    }
    @Test fun quotaDoesNotSilentlyUseDefaultAndResetsWhenKeyChanges() = runTest {
        var attempts = 0; var web = 0; var revision = 0
        val router = CommentTranslationRouter(MutableStateFlow(true),
            { _, _ -> web++; Translation("web", "en") },
            { _, _ -> attempts++; if (revision == 0) throw SummaryException(SummaryFailure.Quota) else Translation("AI", "en", true) },
            { revision })
        for (text in listOf("one", "two")) {
            try { router.translate(text, "vi"); fail("quota must be visible") }
            catch (e: SummaryException) { assertEquals(SummaryFailure.Quota, e.failure) }
        }
        assertEquals(1, attempts)
        assertEquals(0, web)
        revision++
        assertTrue(router.translate("one", "vi")!!.isAi)
        assertEquals(2, attempts)
    }
    @Test fun transientNetworkFailureRetriesAiInsteadOfCachingWebTranslation() = runTest {
        var attempts = 0
        val router = CommentTranslationRouter(MutableStateFlow(true), { _, _ -> error("must not fall back") },
            { _, _ -> if (++attempts == 1) throw SummaryException(SummaryFailure.Network) else Translation("AI", "en", true) })
        assertTrue(router.translate("one", "vi")!!.isAi)
        assertEquals(2, attempts)
    }
    @Test fun missingKeyAndLongCommentsDoNotFallBack() = runTest {
        var attempts = 0
        val router = CommentTranslationRouter(MutableStateFlow(true), { _, _ -> error("must not fall back") },
            { _, _ -> attempts++; throw SummaryException(SummaryFailure.Key) })
        try { router.translate("one", "vi"); fail() } catch (e: SummaryException) { assertEquals(SummaryFailure.Key, e.failure) }
        try { router.translate("x".repeat(8001), "vi"); fail() } catch (e: SummaryException) { assertEquals(SummaryFailure.Video, e.failure) }
        assertEquals(1, attempts)
    }
    @Test fun leavingTheScreenCancelsWithoutStartingDefaultTranslation() = runTest {
        val router = CommentTranslationRouter(MutableStateFlow(true), { _, _ -> error("must not fall back") },
            { _, _ -> throw CancellationException("left") })
        try { router.translate("one", "vi"); fail() } catch (_: CancellationException) { }
    }
}
