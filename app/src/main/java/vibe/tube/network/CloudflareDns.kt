package vibe.tube.network

import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Resolves hostnames through the platform resolver (`Dns.SYSTEM`) first by default so ISP/GGC CDN routing
 * stays intact, falling back transparently to Cloudflare DNS-over-HTTPS (`1.1.1.1`) when offline or blocked.
 */
class CloudflareDns(
    private val doh: Dns,
    private val fallback: Dns = Dns.SYSTEM,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val cacheTtlMs: Long = DEFAULT_CACHE_TTL_MS,
    private val preferDoh: Boolean = false,
) : Dns {
    private data class CachedEntry(val addresses: List<InetAddress>, val expiresAtMs: Long)

    private val cache = ConcurrentHashMap<String, CachedEntry>()
    private val hostLocks = Array(LOCK_STRIPES) { Any() }
    private val dohCooldownUntilMs = AtomicLong(0L)
    private val systemCooldownUntilMs = AtomicLong(0L)

    override fun lookup(hostname: String): List<InetAddress> {
        val host = hostname.trim()
        if (host.isEmpty()) throw UnknownHostException(hostname)
        if (shouldBypassDoh(host)) return fallback.lookup(host)

        val fastNow = clockMs()
        cache[host]?.takeIf { fastNow < it.expiresAtMs }?.let { return it.addresses }

        synchronized(lockFor(host)) {
            val now = clockMs()
            cache[host]?.takeIf { now < it.expiresAtMs }?.let { return it.addresses }

            val resolved = if (preferDoh) resolveDohFirst(host, now) else resolveSystemFirst(host, now)
            if (resolved.isNotEmpty()) cacheResult(host, resolved, now)
            return resolved
        }
    }

    private fun resolveSystemFirst(host: String, now: Long): List<InetAddress> {
        if (now >= systemCooldownUntilMs.get()) {
            var sysError: Exception? = null
            val sysAddresses = try {
                fallback.lookup(host).takeIf { it.isNotEmpty() }
            } catch (e: Exception) {
                sysError = e
                null
            }
            if (sysAddresses != null) return sysAddresses

            if (now >= dohCooldownUntilMs.get()) {
                val dohAddresses = try {
                    doh.lookup(host).takeIf { it.isNotEmpty() }
                } catch (_: Exception) {
                    null
                }
                if (dohAddresses != null) {
                    systemCooldownUntilMs.set(now + cooldownMs)
                    return dohAddresses
                }
            }
            if (sysError != null) throw sysError
            throw UnknownHostException(host)
        }

        val dohAddresses = try {
            doh.lookup(host).takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
        if (dohAddresses != null) return dohAddresses

        val sysAddresses = fallback.lookup(host)
        if (sysAddresses.isNotEmpty()) {
            dohCooldownUntilMs.set(now + cooldownMs)
            systemCooldownUntilMs.set(0L)
        }
        return sysAddresses
    }

    private fun resolveDohFirst(host: String, now: Long): List<InetAddress> {
        if (now >= dohCooldownUntilMs.get()) {
            val dohAddresses = try {
                doh.lookup(host).takeIf { it.isNotEmpty() }
            } catch (_: Exception) {
                null
            }
            if (dohAddresses != null) return dohAddresses

            val fallbackAddresses = runFallback(host)
            if (fallbackAddresses != null) {
                dohCooldownUntilMs.set(now + cooldownMs)
                return fallbackAddresses
            }
        }
        return fallback.lookup(host)
    }

    private fun lockFor(host: String): Any = hostLocks[(host.hashCode() and 0x7fffffff) % LOCK_STRIPES]

    private fun runFallback(hostname: String): List<InetAddress>? = try {
        fallback.lookup(hostname).takeIf { it.isNotEmpty() }
    } catch (_: Exception) {
        null
    }

    private fun cacheResult(hostname: String, addresses: List<InetAddress>, now: Long) {
        if (cacheTtlMs <= 0L) return
        if (cache.size >= MAX_CACHE_ENTRIES) {
            cache.entries.removeIf { now >= it.value.expiresAtMs }
            if (cache.size >= MAX_CACHE_ENTRIES) cache.clear()
        }
        cache[hostname] = CachedEntry(addresses, now + cacheTtlMs)
    }

    companion object {
        const val CLOUDFLARE_DOH_URL = "https://cloudflare-dns.com/dns-query"
        const val DEFAULT_COOLDOWN_MS = 30_000L
        const val DEFAULT_CACHE_TTL_MS = 5 * 60_000L
        private const val DOH_TIMEOUT_MS = 2_500L
        private const val MAX_CACHE_ENTRIES = 128
        private const val LOCK_STRIPES = 64

        fun create(fallback: Dns = Dns.SYSTEM, preferDoh: Boolean = false): CloudflareDns {
            val bootstrapClient = OkHttpClient.Builder()
                .dns(fallback)
                .connectTimeout(DOH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .readTimeout(DOH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .callTimeout(DOH_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .build()
            val doh = DnsOverHttps.Builder()
                .client(bootstrapClient)
                .url(CLOUDFLARE_DOH_URL.toHttpUrl())
                .bootstrapDnsHosts(
                    InetAddress.getByName("1.1.1.1"),
                    InetAddress.getByName("1.0.0.1"),
                )
                .post(false)
                .includeIPv6(false)
                .build()
            return CloudflareDns(doh = doh, fallback = fallback, preferDoh = preferDoh)
        }

        internal fun shouldBypassDoh(hostname: String): Boolean {
            val lower = hostname.lowercase()
            if (lower == "localhost" || lower.endsWith(".localhost") || lower.endsWith(".local") || lower.endsWith(".internal")) {
                return true
            }
            if ('.' !in lower || ':' in lower) return true
            return lower.all { it.isDigit() || it == '.' }
        }
    }
}
