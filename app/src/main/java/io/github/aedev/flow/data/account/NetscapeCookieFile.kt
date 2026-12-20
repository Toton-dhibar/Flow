package io.github.aedev.flow.data.account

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
                (includeSubdomains && host.endsWith(".$normalizedDomain"))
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
) {
    override fun toString(): String = "ParsedCookieFile(cookies=${cookies.size}, values=[REDACTED])"

    fun cookieHeader(
        host: String,
        requestPath: String,
    ): String =
        cookies
            .filter { it.appliesTo(host, requestPath) }
            .joinToString("; ") { "${it.name}=${it.value}" }

    fun withRotatedCookies(rotated: Map<String, String>): ParsedCookieFile {
        if (rotated.isEmpty()) return this
        val updated = cookies.map { cookie -> cookie.copy(value = rotated[cookie.name] ?: cookie.value) }
        return ParsedCookieFile(updated, rotated[sapisidName(updated)] ?: sapisid)
    }

    private fun sapisidName(cookies: List<NetscapeCookie>): String =
        if (cookies.any { it.name == "SAPISID" }) "SAPISID" else "__Secure-3PAPISID"
}

internal fun parseNetscapeCookieFile(contents: String): ParsedCookieFile {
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
            }.filter { it.domain.removePrefix(".") == "youtube.com" || it.domain.removePrefix(".") == "google.com" }
            .toList()

    val names = cookies.mapTo(mutableSetOf()) { it.name }
    val required = setOf("SID", "HSID", "SSID", "LOGIN_INFO")
    val missing = required - names
    require(missing.isEmpty()) { "Missing required YouTube cookies: ${missing.sorted().joinToString()}" }
    val sapisid =
        cookies.firstOrNull { it.name == "SAPISID" }?.value
            ?: cookies.firstOrNull { it.name == "__Secure-3PAPISID" }?.value
            ?: throw IllegalArgumentException("Missing required YouTube cookie: SAPISID or __Secure-3PAPISID")

    require(cookies.any { it.domain.removePrefix(".") == "youtube.com" }) {
        "The file does not contain YouTube cookies."
    }
    return ParsedCookieFile(cookies, sapisid)
}
