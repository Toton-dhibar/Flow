package io.github.aedev.flow.data.account

import io.github.aedev.flow.innertube.utils.sha1
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

internal class YouTubeAccountCredentials(
    val cookies: ParsedCookieFile,
    val userAgent: String,
    val visitorData: String,
    val accountName: String,
    val avatarUrl: String?,
    val valid: Boolean = true,
) {
    override fun toString(): String = "YouTubeAccountCredentials(valid=$valid, values=[REDACTED])"

    fun withRotatedCookies(rotated: Map<String, String>): YouTubeAccountCredentials = copy(cookies = cookies.withRotatedCookies(rotated))

    fun invalidated(): YouTubeAccountCredentials = copy(valid = false)

    private fun copy(
        cookies: ParsedCookieFile = this.cookies,
        valid: Boolean = this.valid,
    ) = YouTubeAccountCredentials(cookies, userAgent, visitorData, accountName, avatarUrl, valid)
}

internal fun sapisidHash(
    timestampSeconds: Long,
    sapisid: String,
    origin: String,
): String = "SAPISIDHASH ${timestampSeconds}_${sha1("$timestampSeconds $sapisid $origin")}"

internal fun rotatedYouTubeCookies(setCookieHeaders: List<String>): Map<String, String> =
    setCookieHeaders
        .mapNotNull { value ->
            val pair = value.substringBefore(';').split('=', limit = 2)
            if (pair.size != 2 || pair[0] !in COOKIE_NAMES) null else pair[0] to pair[1]
        }.toMap()

internal fun accountOrigin(host: String): String? =
    when {
        host == "youtube.com" || host.endsWith(".youtube.com") -> {
            if (host == "music.youtube.com" || host.endsWith(".music.youtube.com")) {
                "https://music.youtube.com"
            } else {
                "https://www.youtube.com"
            }
        }

        else -> {
            null
        }
    }

internal fun accountHeaders(
    credentials: YouTubeAccountCredentials,
    host: String,
    path: String,
    timestampSeconds: Long,
): Map<String, String>? {
    val origin = accountOrigin(host) ?: return null
    if (!credentials.valid) return null
    val cookie = credentials.cookies.cookieHeader(host, path)
    if (cookie.isBlank() || credentials.userAgent.isBlank()) return null
    return buildMap {
        put(
            "Cookie",
            cookie,
        )
        put("Authorization", sapisidHash(timestampSeconds, credentials.cookies.sapisid, origin))
        put("Origin", origin)
        put("X-Origin", origin)
        put("Referer", "$origin/")
        put("X-Goog-AuthUser", "0")
        if (credentials.visitorData.isNotBlank()) put("X-Goog-Visitor-Id", credentials.visitorData)
        put("User-Agent", credentials.userAgent)
    }
}

internal interface YouTubeAccountCredentialSource {
    fun current(): YouTubeAccountCredentials?

    fun rotate(values: Map<String, String>)

    fun invalidate()
}

internal class YouTubeAccountInterceptor(
    private val source: YouTubeAccountCredentialSource,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        if (!original.url.isHttps || accountOrigin(original.url.host) == null) {
            return chain.proceed(original.withoutAccountHeaders())
        }
        val credentials = source.current()?.takeIf { it.valid } ?: return chain.proceed(original.withoutAccountHeaders())
        val headers =
            accountHeaders(
                credentials = credentials,
                host = original.url.host,
                path = original.url.encodedPath,
                timestampSeconds = nowSeconds(),
            ) ?: return chain.proceed(original.withoutAccountHeaders())
        val request =
            original
                .newBuilder()
                .apply {
                    headers.forEach { (name, value) -> header(name, value) }
                }.build()
        val response = chain.proceed(request)
        val signInRedirect =
            response.code in 300..399 &&
                response.header("Location")?.contains("ServiceLogin", ignoreCase = true) == true
        if (response.code == 401 || response.code == 403 || signInRedirect) {
            source.invalidate()
        } else {
            source.rotate(rotatedYouTubeCookies(response.headers.values("Set-Cookie")))
            val body = response.peekBody(INVALID_SESSION_SCAN_LIMIT).string()
            if (INVALID_SESSION_MARKERS.any { marker -> body.contains(marker) }) source.invalidate()
        }
        return response
    }

    private fun Request.withoutAccountHeaders(): Request =
        newBuilder()
            .removeHeader("Cookie")
            .removeHeader("Authorization")
            .removeHeader("Origin")
            .removeHeader("X-Origin")
            .removeHeader("Referer")
            .removeHeader("X-Goog-AuthUser")
            .removeHeader("X-Goog-Visitor-Id")
            .removeHeader("User-Agent")
            .build()

    private companion object {
        const val INVALID_SESSION_SCAN_LIMIT = 128L * 1024L
        val INVALID_SESSION_MARKERS = listOf("\"LOGGED_OUT\"", "\"LOGIN_REQUIRED\"", "\"UNAUTHENTICATED\"")
    }
}

private val COOKIE_NAMES =
    setOf(
        "SID",
        "HSID",
        "SSID",
        "SAPISID",
        "__Secure-3PAPISID",
        "__Secure-1PAPISID",
        "__Secure-1PSID",
        "__Secure-3PSID",
        "LOGIN_INFO",
        "__Secure-1PSIDTS",
        "__Secure-3PSIDTS",
        "SIDCC",
        "__Secure-1PSIDCC",
        "__Secure-3PSIDCC",
        "VISITOR_INFO1_LIVE",
        "PREF",
        "YSC",
    )
