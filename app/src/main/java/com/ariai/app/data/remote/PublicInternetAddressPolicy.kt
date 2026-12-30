package com.ariai.app.data.remote

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/** Identifies addresses that must not be contacted through the user-supplied URL fetcher. */
internal object PublicInternetAddressPolicy {
    fun allows(address: InetAddress): Boolean {
        if (hasBlockedAddressShape(address)) return false
        val bytes = address.address.map { it.toInt() and 0xff }
        return when (address) {
            is Inet4Address -> allowsIpv4(bytes)
            is Inet6Address -> allowsIpv6(bytes)
            else -> false
        }
    }

    private fun hasBlockedAddressShape(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress) return true
        if (address.isLoopbackAddress) return true
        if (address.isLinkLocalAddress) return true
        if (address.isSiteLocalAddress) return true
        return address.isMulticastAddress
    }

    private fun allowsIpv4(bytes: List<Int>): Boolean {
        return !Ipv4Address(bytes).isBlocked()
    }

    private fun allowsIpv6(bytes: List<Int>): Boolean {
        return Ipv6Address(bytes).isAllowed()
    }
}

/** IPv4 octets and the special-purpose ranges rejected by the original fetcher. */
private class Ipv4Address(bytes: List<Int>) {
    private val first = bytes[0]
    private val second = bytes[1]
    private val third = bytes[2]

    fun isBlocked(): Boolean {
        if (isBasicBlocked()) return true
        if (isCarrierGradeNat()) return true
        if (isLinkLocal()) return true
        if (isPrivate172()) return true
        if (is192Blocked()) return true
        if (is198Blocked()) return true
        return is203Documentation()
    }

    private fun isBasicBlocked(): Boolean {
        if (first == 0) return true
        if (first == 10) return true
        if (first == 127) return true
        return first >= 224
    }

    private fun isCarrierGradeNat(): Boolean {
        if (first != 100) return false
        return second in 64..127
    }

    private fun isLinkLocal(): Boolean {
        if (first != 169) return false
        return second == 254
    }

    private fun isPrivate172(): Boolean {
        if (first != 172) return false
        return second in 16..31
    }

    private fun is192Blocked(): Boolean {
        if (is192Private()) return true
        if (is192Benchmark()) return true
        return is192Benchmark2()
    }

    private fun is192Private(): Boolean {
        if (first != 192) return false
        if (second == 0) return true
        return second == 168
    }

    private fun is192Benchmark(): Boolean {
        if (first != 192) return false
        if (second != 0) return false
        return third == 2
    }

    private fun is192Benchmark2(): Boolean {
        if (first != 192) return false
        if (second != 88) return false
        return third == 99
    }

    private fun is198Blocked(): Boolean {
        if (is198Private()) return true
        return is198Benchmark()
    }

    private fun is198Private(): Boolean {
        if (first != 198) return false
        if (second == 18) return true
        return second == 19
    }

    private fun is198Benchmark(): Boolean {
        if (first != 198) return false
        if (second != 51) return false
        return third == 100
    }

    private fun is203Documentation(): Boolean {
        if (first != 203) return false
        if (second != 0) return false
        return third == 113
    }
}

/** IPv6 global-unicast, documentation, and transition-range checks. */
private class Ipv6Address(private val bytes: List<Int>) {
    private val first = bytes[0]
    private val second = bytes[1]

    fun isAllowed(): Boolean {
        val globalUnicast = isGlobalUnicast()
        val documentation = isDocumentation()
        val transitionRange = isTransitionRange()
        if (!globalUnicast) return false
        if (documentation) return false
        return !transitionRange
    }

    private fun isGlobalUnicast(): Boolean {
        return (first and 0xe0) == 0x20
    }

    private fun isDocumentation(): Boolean {
        if (first != 0x20) return false
        if (second != 0x01) return false
        if (third() != 0x0d) return false
        return fourth() == 0xb8
    }

    private fun isTransitionRange(): Boolean {
        if (isTeredo()) return true
        return isBenchmarking()
    }

    private fun isTeredo(): Boolean {
        if (first != 0x20) return false
        if (second != 0x01) return false
        if (third() != 0x00) return false
        return fourth() == 0x00
    }

    private fun isBenchmarking(): Boolean {
        if (first != 0x20) return false
        return second == 0x02
    }

    private fun third(): Int {
        return bytes[2]
    }

    private fun fourth(): Int {
        return bytes[3]
    }
}
