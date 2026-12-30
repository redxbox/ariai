package com.ariai.app.data.remote

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress

class PublicUrlFetcherTest {
    @Test
    fun `rejects local and credential-bearing urls before making a request`() {
        val fetcher = PublicUrlFetcher()
        assertThrows(IOException::class.java) { runBlocking { fetcher.fetch("http://127.0.0.1/") } }
        assertThrows(IOException::class.java) { runBlocking { fetcher.fetch("http://127.1/") } }
        assertThrows(IOException::class.java) { runBlocking { fetcher.fetch("http://169.254.169.254/") } }
        assertThrows(IOException::class.java) { runBlocking { fetcher.fetch("http://[::1]/") } }
        assertThrows(IOException::class.java) { runBlocking { fetcher.fetch("http://localhost/") } }
        assertThrows(IOException::class.java) { runBlocking { fetcher.fetch("https://user:password@example.com/") } }
        assertThrows(IOException::class.java) { runBlocking { fetcher.fetch("http://example.com/") } }
        assertThrows(IOException::class.java) { runBlocking { fetcher.fetchImageBytes("http://example.com/image.png") } }
    }

    @Test
    fun `ipv4 policy retains special range boundaries`() {
        val blocked = listOf(
            "0.0.0.0", "10.0.0.1", "100.64.0.1", "100.127.255.254",
            "127.0.0.1", "169.254.1.1", "172.16.0.1", "172.31.255.255",
            "192.0.0.1", "192.0.2.1", "192.88.99.1", "192.168.1.1",
            "198.18.0.1", "198.19.255.255", "198.51.100.1", "203.0.113.1",
            "224.0.0.1", "255.255.255.255"
        )
        blocked.forEach { address ->
            assertFalse(address, PublicInternetAddressPolicy.allows(InetAddress.getByName(address)))
        }

        val allowed = listOf(
            "1.1.1.1", "8.8.8.8", "100.128.0.1", "172.32.0.1",
            "192.1.0.1", "192.88.98.1", "198.20.0.1", "198.51.99.1",
            "203.0.114.1", "223.255.255.255"
        )
        allowed.forEach { address ->
            assertTrue(address, PublicInternetAddressPolicy.allows(InetAddress.getByName(address)))
        }
    }

    @Test
    fun `ipv6 policy retains global unicast and transition boundaries`() {
        val blocked = listOf("::", "::1", "fe80::1", "fc00::1", "ff02::1", "2001:db8::1", "2001::1", "2002::1")
        blocked.forEach { address ->
            assertFalse(address, PublicInternetAddressPolicy.allows(InetAddress.getByName(address)))
        }

        val allowed = listOf("2001:4860:4860::8888", "2606:4700:4700::1111", "2001:db9::1")
        allowed.forEach { address ->
            assertTrue(address, PublicInternetAddressPolicy.allows(InetAddress.getByName(address)))
        }
    }
}
