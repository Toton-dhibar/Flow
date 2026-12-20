package io.github.aedev.flow.data.account

import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test

class YouTubeAccountSigningTest {
    @Test
    fun `generates SAPISIDHASH for a fixed timestamp and origin`() {
        assertThat(sapisidHash(1_700_000_000, "test-sapisid", "https://www.youtube.com"))
            .isEqualTo("SAPISIDHASH 1700000000_14963cac63f39c9532ddd26bf69ca8d5e4d8aab6")
    }

    @Test
    fun `signing headers use the origin for the request host`() {
        listOf(
            "www.youtube.com" to "https://www.youtube.com",
            "music.youtube.com" to "https://music.youtube.com",
        ).forEach { (host, expectedOrigin) ->
            val request = intercept("https://$host/youtubei/v1/browse")
            assertThat(request.header("Origin")).isEqualTo(expectedOrigin)
            assertThat(request.header("X-Origin")).isEqualTo(expectedOrigin)
            assertThat(request.header("Referer")).isEqualTo("$expectedOrigin/")
            assertThat(request.header("Authorization"))
                .isEqualTo(sapisidHash(1_700_000_000, "sapisid-value", expectedOrigin))
            assertThat(request.header("Cookie")).contains("SID=sid-value")
            assertThat(request.header("Cookie")).doesNotContain("google-sid")
            assertThat(request.header("Cookie")!!.split("; ").count { it.startsWith("SID=") }).isEqualTo(1)
            assertThat(request.header("X-Goog-AuthUser")).isEqualTo("0")
            assertThat(request.header("X-Goog-Visitor-Id")).isEqualTo("visitor-value")
            assertThat(request.header("User-Agent")).isEqualTo("Mozilla/5.0 test")
            assertThat(request.header("Cookie")!!.split("; ").map { it.substringBefore("=") }).containsNoDuplicates()
        }
    }

    @Test
    fun `never attaches account headers to third party hosts`() {
        listOf("https://sponsor.ajay.app/api", "https://dearrow.example/v1", "https://example.org/").forEach { url ->
            val request = intercept(url)
            listOf("Cookie", "Authorization", "Origin", "X-Origin", "Referer", "X-Goog-AuthUser", "X-Goog-Visitor-Id", "User-Agent")
                .forEach { header -> assertThat(request.header(header)).isNull() }
        }
    }

    @Test
    fun `omits visitor header when visitor data is empty`() {
        val request =
            intercept(
                "https://www.youtube.com/youtubei/v1/browse",
                sessionCredentials = credentials(visitorData = ""),
            )

        assertThat(request.header("X-Goog-Visitor-Id")).isNull()
        assertThat(request.header("User-Agent")).isEqualTo("Mozilla/5.0 test")
    }

    @Test
    fun `updates rotated YouTube cookie values`() {
        val updated =
            credentials().cookies.withRotatedCookies(
                rotatedYouTubeCookies(listOf("SID=rotated-sid; Domain=.youtube.com; Path=/; Secure")),
            )

        assertThat(updated.cookieHeader("www.youtube.com", "/")).contains("SID=rotated-sid")
    }

    private fun intercept(
        url: String,
        sessionCredentials: YouTubeAccountCredentials = credentials(),
    ): Request {
        val source = TestCredentialSource(sessionCredentials)
        val interceptor = YouTubeAccountInterceptor(source) { 1_700_000_000 }
        val request = Request.Builder().url(url).build()
        val chain = mockk<Interceptor.Chain>()
        val captured = slot<Request>()
        every { chain.request() } returns request
        every { chain.proceed(capture(captured)) } returns
            Response
                .Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("{}".toResponseBody())
                .build()

        interceptor.intercept(chain)
        return captured.captured
    }

    private fun credentials(visitorData: String = "visitor-value") =
        YouTubeAccountCredentials(
            cookies =
                ParsedCookieFile(
                    listOf(
                        NetscapeCookie(".google.com", true, "/", true, 0, "SAPISID", "google-sapisid"),
                        NetscapeCookie(".google.com", true, "/", true, 0, "SID", "google-sid"),
                        NetscapeCookie(".youtube.com", true, "/", true, 0, "SID", "sid-value"),
                        NetscapeCookie(".youtube.com", true, "/", true, 0, "SID", "duplicate-sid"),
                        NetscapeCookie(".youtube.com", true, "/", true, 0, "SAPISID", "sapisid-value"),
                    ),
                    "sapisid-value",
                ),
            userAgent = "Mozilla/5.0 test",
            visitorData = visitorData,
            accountName = "Account",
            avatarUrl = null,
        )

    private class TestCredentialSource(
        private var value: YouTubeAccountCredentials?,
    ) : YouTubeAccountCredentialSource {
        override fun current(): YouTubeAccountCredentials? = value

        override fun rotate(values: Map<String, String>) {
            value = value?.withRotatedCookies(values)
        }

        override fun invalidate() {
            value = value?.invalidated()
        }
    }
}
