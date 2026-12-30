package com.spybot.web.security

/**
 * "Safari on iPhone" from a User-Agent header. Only a hint for telling one's own sessions apart,
 * so it knows the common browsers and systems and nothing else. The order matters: most browsers
 * also claim to be the ones they descend from.
 */
fun deviceName(userAgent: String): String {
    fun match(names: List<Pair<String, String>>) = names.firstOrNull { (token, _) -> token in userAgent }?.second
    val browser =
        match(
            listOf(
                "Edg" to "Edge",
                "OPR/" to "Opera",
                "Firefox/" to "Firefox",
                "FxiOS/" to "Firefox",
                "CriOS/" to "Chrome",
                "Chrome/" to "Chrome",
                "Safari/" to "Safari",
            ),
        )
    val system =
        match(
            listOf(
                "iPhone" to "iPhone",
                "iPad" to "iPad",
                "Android" to "Android",
                "Windows" to "Windows",
                "Mac OS X" to "macOS",
                "CrOS" to "ChromeOS",
                "Linux" to "Linux",
            ),
        )
    return when {
        browser != null && system != null -> "$browser on $system"
        else -> browser ?: system ?: "Unknown device"
    }
}
