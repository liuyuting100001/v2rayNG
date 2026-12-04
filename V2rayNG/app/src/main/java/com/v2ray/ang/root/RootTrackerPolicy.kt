package com.v2ray.ang.root

import android.content.Context
import java.util.Locale

/**
 * HaGeZi native Samsung domains, fetched during the local build.
 * Data source: https://github.com/hagezi/dns-blocklists (GPL-3.0).
 * Keep the original list and its license in the packaged assets.
 * No runtime network request or telemetry is introduced by this feature.
 */
internal object RootTrackerPolicy {
    private const val ASSET = "privacy/native.samsung-onlydomains.txt"
    private val label = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")

    internal fun normalizeDomain(input: String): String? {
        val domain = input.trim().lowercase(Locale.ROOT).trimEnd('.')
        if (domain.length > 253 || !domain.contains('.') ||
            !domain.split('.').all { label.matches(it) } ||
            !domain.substringAfterLast('.').any { it in 'a'..'z' }) return null
        return domain
    }

    private fun isWithin(name: String, parent: String): Boolean =
        name == parent || name.endsWith(".$parent")

    internal fun parse(lines: Sequence<String>, allow: String): List<String> {
        val exceptions = allow.split(',', ';', '\n', ' ').mapNotNull(::normalizeDomain).distinct()
        return lines.mapNotNull(::normalizeDomain)
            // An exception below a blocked parent removes that whole parent, because
            // Xray's hosts mapping cannot express a more-specific negative exception.
            .filter { domain -> exceptions.none { isWithin(domain, it) || isWithin(it, domain) } }
            .distinct().sorted().take(20000).toList()
    }

    fun read(context: Context, allow: String): List<String> =
        context.assets.open(ASSET).bufferedReader(Charsets.UTF_8).use { reader ->
            parse(reader.lineSequence(), allow)
        }
}
