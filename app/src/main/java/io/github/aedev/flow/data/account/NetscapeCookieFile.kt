package io.github.aedev.flow.data.account

private val USER_AGENT_HINT_PATTERN =
    Regex("""^\s*#\s*(?:user[-_ ]?agent|ua)\s*[:=]\s*(.+?)\s*$""", RegexOption.IGNORE_CASE)
private val GOOGLE_COOKIE_DOMAIN_PATTERN = Regex("""(?:^|\.)google\.[a-z.]+$""")

internal data class NetscapeCookie(
    val domain: String,
    val includeSubdomains: Boolean,
    val path: String,
    val secure: Boolean,
    val expiresAtSeconds: Long,
    val name: String,
    val value: String,
) {
    override fun toString(): String = "NetscapeCookie(name=$name, value=[REDACTED])"

    fun appliesTo(
        host: String,
        requestPath: String,
    ): Boolean {
        val normalizedDomain = domain.removePrefix(".")
        val domainMatches =
            host == normalizedDomain ||
                ((domain.startsWith(".") || includeSubdomains) && host.endsWith(".$normalizedDomain"))
        val pathMatches =
            requestPath == path ||
                requestPath.startsWith(if (path.endsWith("/")) path else "$path/")
        val notExpired = expiresAtSeconds == 0L || expiresAtSeconds > System.currentTimeMillis() / 1000
        return domainMatches && pathMatches && notExpired
    }
}

internal class ParsedCookieFile(
    val cookies: List<NetscapeCookie>,
    val sapisid: String,
    val userAgentHint: String? = null,
) {
    override fun toString(): String = "ParsedCookieFile(cookies=${cookies.size}, values=[REDACTED])"

    fun cookiesForHost(host: String): List<NetscapeCookie> {
        val normalizedHost = host.lowercase()
        val nowSeconds = System.currentTimeMillis() / 1000
        return cookies
            .filter { cookie ->
                cookie.matchesHost(normalizedHost) &&
                    (cookie.expiresAtSeconds == 0L || cookie.expiresAtSeconds > nowSeconds)
            }.groupBy { it.name }
            .values
            .map { namedCookies ->
                namedCookies.firstOrNull { it.domain == ".youtube.com" } ?: namedCookies.first()
            }
    }

    fun cookieHeader(
        host: String,
        requestPath: String,
    ): String =
        cookiesForHost(host)
            .filter { it.appliesTo(host, requestPath) }
            .joinToString("; ") { "${it.name}=${it.value}" }

    fun withRotatedCookies(rotated: Map<String, String>): ParsedCookieFile {
        if (rotated.isEmpty()) return this
        val updated =
            cookies.map { cookie ->
                val domain = cookie.domain.removePrefix(".")
                val isYouTubeCookie = domain == "youtube.com" || domain.endsWith(".youtube.com")
                cookie.copy(value = if (isYouTubeCookie) rotated[cookie.name] ?: cookie.value else cookie.value)
            }
        return ParsedCookieFile(updated, signingCookieValue(updated) ?: sapisid, userAgentHint)
    }
}

internal fun parseNetscapeCookieFile(contents: String): ParsedCookieFile {
    val userAgentHint =
        contents
            .lineSequence()
            .mapNotNull { line ->
                USER_AGENT_HINT_PATTERN
                    .matchEntire(line)
                    ?.groupValues
                    ?.get(1)
                    ?.takeIf(String::isNotBlank)
            }.firstOrNull()
    val cookies =
        contents
            .lineSequence()
            .mapNotNull { line ->
                if (line.isBlank()) return@mapNotNull null
                val httpOnly = line.startsWith("#HttpOnly_")
                if (line.startsWith("#") && !httpOnly) return@mapNotNull null
                val fields = (if (httpOnly) line.removePrefix("#HttpOnly_") else line).split('\t')
                if (fields.size != 7) return@mapNotNull null
                val expiresAt = fields[4].toLongOrNull() ?: return@mapNotNull null
                val name = fields[5]
                val value = fields[6]
                if (name.isBlank() || value.isBlank() || name.any { it in ";\r\n=" } || value.any { it in "\r\n;" }) {
                    return@mapNotNull null
                }
                NetscapeCookie(
                    domain = fields[0].lowercase(),
                    includeSubdomains = fields[1].equals("TRUE", ignoreCase = true),
                    path = fields[2].ifBlank { "/" },
                    secure = fields[3].equals("TRUE", ignoreCase = true),
                    expiresAtSeconds = expiresAt,
                    name = name,
                    value = value,
                )
            }.filter { it.isAccountCookieDomain() }
            .toList()

    val youtubeCookies = ParsedCookieFile(cookies, "", userAgentHint).cookiesForHost("www.youtube.com")
    val names = youtubeCookies.mapTo(mutableSetOf()) { it.name }
    val required = setOf("SID", "HSID", "SSID", "LOGIN_INFO")
    val missing = required - names
    require(missing.isEmpty()) { "Missing required YouTube cookies: ${missing.sorted().joinToString()}" }
    val sapisid =
        signingCookieValue(youtubeCookies)
            ?: throw IllegalArgumentException("Missing required YouTube cookie: SAPISID or __Secure-3PAPISID")
    return ParsedCookieFile(cookies, sapisid, userAgentHint)
}

internal const val DEFAULT_DESKTOP_CHROME_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

internal fun ParsedCookieFile.resolvedUserAgent(): String = userAgentHint ?: DEFAULT_DESKTOP_CHROME_USER_AGENT

private fun NetscapeCookie.isYouTubeCookie(): Boolean {
    val normalizedDomain = domain.removePrefix(".")
    return normalizedDomain == "youtube.com" || normalizedDomain.endsWith(".youtube.com")
}

private fun NetscapeCookie.matchesHost(host: String): Boolean {
    if (!isYouTubeCookie()) return false
    val normalizedDomain = domain.removePrefix(".")
    return host == normalizedDomain ||
        ((domain.startsWith(".") || includeSubdomains) && host.endsWith(".$normalizedDomain"))
}

private fun NetscapeCookie.isAccountCookieDomain(): Boolean =
    isYouTubeCookie() || GOOGLE_COOKIE_DOMAIN_PATTERN.matches(domain.removePrefix("."))

internal fun signingCookieValue(cookies: List<NetscapeCookie>): String? {
    val youtubeCookies = cookies.filter(NetscapeCookie::isYouTubeCookie)

    fun value(name: String): String? =
        youtubeCookies.firstOrNull { it.name == name && it.domain == ".youtube.com" }?.value
            ?: youtubeCookies.firstOrNull { it.name == name }?.value

    return youtubeCookies.firstOrNull { it.name == "SAPISID" && it.domain == ".youtube.com" }?.value
        ?: youtubeCookies.firstOrNull { it.name == "__Secure-3PAPISID" && it.domain == ".youtube.com" }?.value
        ?: value("SAPISID")
        ?: value("__Secure-3PAPISID")
}
