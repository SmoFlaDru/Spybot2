package com.spybot.web.security

import com.maxmind.geoip2.DatabaseReader
import com.spybot.core.config.SpybotProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.io.File
import kotlin.jvm.optionals.getOrNull

/**
 * Approximate location of an IP address from a local database (DB-IP City Lite, fetched when the
 * image is built), so that no address is sent to a third party. Without the file there is simply
 * no location.
 */
@Component
class GeoLocator(
    properties: SpybotProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private val database: DatabaseReader? =
        properties.geoipDatabase
            ?.takeIf { it.isNotBlank() }
            ?.let { path ->
                runCatching { DatabaseReader.Builder(File(path)).build() }
                    .onFailure { log.warn("No IP locations: cannot read {}: {}", path, it.message) }
                    .getOrNull()
            }

    /** "Berlin, Germany", or null if unknown. */
    fun locate(ipAddress: String): String? {
        val address = parseIp(ipAddress)?.takeUnless(::isPrivate) ?: return null
        val response = runCatching { database?.tryCity(address)?.getOrNull() }.getOrNull() ?: return null
        return listOfNotNull(response.city().name(), response.country().name()).joinToString(", ").ifEmpty { null }
    }
}
