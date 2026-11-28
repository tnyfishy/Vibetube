package vibe.tube.network

import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class CloudflareDnsTest {

    @Test
    fun usesSystemDnsFirstAndCachesUntilTtlExpires() {
        var now = 1_000L
        var dohCalls = 0
        var systemCalls = 0
        val sysAddr = InetAddress.getByAddress("www.youtube.com", byteArrayOf(142.toByte(), 250.toByte(), 1, 1))
        val dohAddr = InetAddress.getByAddress("www.youtube.com", byteArrayOf(8, 8, 8, 8))
        val doh = Dns {
            dohCalls++
            listOf(dohAddr)
        }
        val system = Dns {
            systemCalls++
            listOf(sysAddr)
        }
        val dns = CloudflareDns(doh = doh, fallback = system, clockMs = { now }, cooldownMs = 30_000L, cacheTtlMs = 300_000L)

        assertEquals(listOf(sysAddr), dns.lookup("www.youtube.com"))
        assertEquals(listOf(sysAddr), dns.lookup("www.youtube.com"))
        assertEquals(1, systemCalls)
        assertEquals(0, dohCalls)

        now += 301_000L
        assertEquals(listOf(sysAddr), dns.lookup("www.youtube.com"))
        assertEquals(2, systemCalls)
    }

    @Test
    fun fallsBackToDohWithSystemCooldownWhenSystemDnsFailsAndRecoversAfterCooldown() {
        var now = 10_000L
        var sysShouldFail = true
        var dohCalls = 0
        var systemCalls = 0
        val sysAddr = InetAddress.getByAddress("r1.googlevideo.com", byteArrayOf(1, 2, 3, 4))
        val dohAddr = InetAddress.getByAddress("r1.googlevideo.com", byteArrayOf(5, 6, 7, 8))

        val doh = Dns {
            dohCalls++
            listOf(dohAddr)
        }
        val system = Dns {
            systemCalls++
            if (sysShouldFail) throw UnknownHostException("system dns failed")
            listOf(sysAddr)
        }

        val dns = CloudflareDns(doh = doh, fallback = system, clockMs = { now }, cooldownMs = 30_000L, cacheTtlMs = 1_000L)

        assertEquals(listOf(dohAddr), dns.lookup("r1.googlevideo.com"))
        assertEquals(1, systemCalls)
        assertEquals(1, dohCalls)

        // Advance past short cache TTL, still inside cooldown -> System DNS skipped, DoH used directly.
        now += 2_000L
        assertEquals(listOf(dohAddr), dns.lookup("r2.googlevideo.com"))
        assertEquals(1, systemCalls)
        assertEquals(2, dohCalls)

        // Advance past cooldown and restore System DNS -> System DNS serves fresh result again.
        sysShouldFail = false
        now += 35_000L
        assertEquals(listOf(sysAddr), dns.lookup("r3.googlevideo.com"))
        assertEquals(2, systemCalls)
        assertEquals(2, dohCalls)
    }

    @Test
    fun coalescesConcurrentLookupsForSameHost() {
        val sysCalls = AtomicInteger(0)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val addr = InetAddress.getByAddress("i.ytimg.com", byteArrayOf(142.toByte(), 250.toByte(), 2, 2))
        val dns = CloudflareDns(
            doh = { emptyList() },
            fallback = {
                sysCalls.incrementAndGet()
                entered.countDown()
                release.await(2, TimeUnit.SECONDS)
                listOf(addr)
            },
        )
        val pool = Executors.newFixedThreadPool(4)
        try {
            val futures = (0 until 4).map {
                pool.submit<List<InetAddress>> {
                    if (it > 0) entered.await(2, TimeUnit.SECONDS)
                    dns.lookup("i.ytimg.com")
                }
            }
            entered.await(2, TimeUnit.SECONDS)
            Thread.sleep(30)
            release.countDown()
            futures.forEach { assertEquals(listOf(addr), it.get(5, TimeUnit.SECONDS)) }
            assertEquals(1, sysCalls.get())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun supportsDohFirstModeWhenExplicitlyRequested() {
        var now = 10_000L
        var dohShouldFail = true
        var dohCalls = 0
        var fallbackCalls = 0
        val sysAddr = InetAddress.getByAddress("r1.googlevideo.com", byteArrayOf(1, 2, 3, 4))
        val dohAddr = InetAddress.getByAddress("r1.googlevideo.com", byteArrayOf(5, 6, 7, 8))

        val dns = CloudflareDns(
            doh = {
                dohCalls++
                if (dohShouldFail) throw UnknownHostException("doh blocked")
                listOf(dohAddr)
            },
            fallback = {
                fallbackCalls++
                listOf(sysAddr)
            },
            clockMs = { now },
            cooldownMs = 30_000L,
            cacheTtlMs = 1_000L,
            preferDoh = true,
        )

        assertEquals(listOf(sysAddr), dns.lookup("r1.googlevideo.com"))
        assertEquals(1, dohCalls)
        assertEquals(1, fallbackCalls)

        dohShouldFail = false
        now += 35_000L
        assertEquals(listOf(dohAddr), dns.lookup("r3.googlevideo.com"))
        assertEquals(2, dohCalls)
        assertEquals(1, fallbackCalls)
    }

    @Test
    fun bypassesDohForLocalhostAndSingleLabelHosts() {
        var dohCalls = 0
        val local = InetAddress.getByAddress("localhost", byteArrayOf(127, 0, 0, 1))
        val dns = CloudflareDns(
            doh = { dohCalls++; error("DoH should not be called for local hosts") },
            fallback = { listOf(local) },
        )

        assertEquals(listOf(local), dns.lookup("localhost"))
        assertEquals(listOf(local), dns.lookup("mybox.local"))
        assertEquals(listOf(local), dns.lookup("intranet"))
        assertEquals(0, dohCalls)
    }

    @Test
    fun rethrowsUnknownHostWhenBothSystemAndDohFail() {
        val dns = CloudflareDns(
            doh = { throw UnknownHostException("doh nxdomain") },
            fallback = { throw UnknownHostException("sys nxdomain") },
        )
        assertThrows(UnknownHostException::class.java) {
            dns.lookup("missing.invalid.test")
        }
    }
}
