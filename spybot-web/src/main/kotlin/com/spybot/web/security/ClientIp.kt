package com.spybot.web.security

import jakarta.servlet.http.HttpServletRequest
import java.net.InetAddress

/**
 * The visitor's IP address. Production has exactly one reverse proxy (Traefik) in front of the
 * application, which adds the address it saw as the last entry of X-Forwarded-For; earlier entries
 * are whatever the client sent. The header counts only if the connection comes from a private
 * address, as the proxy's does. It is for display only and never decides access.
 */
fun clientIp(request: HttpServletRequest): String? {
    val peer = parseIp(request.remoteAddr) ?: return null
    val forwarded =
        request
            .getHeaders("X-Forwarded-For")
            .toList()
            .joinToString(",")
            .substringAfterLast(',')
            .trim()
    val client = if (isPrivate(peer)) parseIp(forwarded) ?: peer else peer
    return client.hostAddress
}

/** Parses an address written as numbers; never looks up a host name. */
internal fun parseIp(text: String): InetAddress? = runCatching { InetAddress.ofLiteral(text) }.getOrNull()

internal fun isPrivate(address: InetAddress): Boolean =
    address.isLoopbackAddress ||
        address.isSiteLocalAddress ||
        address.isLinkLocalAddress ||
        // IPv6 unique local addresses, fc00::/7
        (address.address.size == 16 && address.address[0].toInt() and 0xfe == 0xfc)
