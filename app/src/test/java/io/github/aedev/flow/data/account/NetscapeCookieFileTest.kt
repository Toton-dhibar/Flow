package io.github.aedev.flow.data.account

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class NetscapeCookieFileTest {
    @Test
    fun `parses valid cookie rows and ignores blank and comment lines`() {
        val parsed =
            parseNetscapeCookieFile(
                """
                # Netscape HTTP Cookie File

                .youtube.com	TRUE	/	TRUE	0	SID	sid-value
                .youtube.com	TRUE	/	TRUE	0	HSID	hsid-value
                .youtube.com	TRUE	/	TRUE	0	SSID	ssid-value
                .youtube.com	TRUE	/	TRUE	0	SAPISID	sapisid-value
                .youtube.com	TRUE	/	TRUE	0	LOGIN_INFO	login-value
                """.trimIndent(),
            )

        assertThat(parsed.cookies).hasSize(5)
        assertThat(parsed.sapisid).isEqualTo("sapisid-value")
        assertThat(parsed.cookieHeader("www.youtube.com", "/")).contains("SID=sid-value")
    }

    @Test
    fun `parses HttpOnly rows and accepts the secure SAPISID fallback`() {
        val parsed =
            parseNetscapeCookieFile(
                """
                .youtube.com	TRUE	/	TRUE	0	SID	sid-value
                .youtube.com	TRUE	/	TRUE	0	HSID	hsid-value
                #HttpOnly_.youtube.com	TRUE	/	TRUE	0	SSID	ssid-value
                .youtube.com	TRUE	/	TRUE	0	__Secure-3PAPISID	secure-sapisid
                .youtube.com	TRUE	/	TRUE	0	LOGIN_INFO	login-value
                """.trimIndent(),
            )

        assertThat(parsed.sapisid).isEqualTo("secure-sapisid")
        assertThat(parsed.cookies.single { it.name == "SSID" }.value).isEqualTo("ssid-value")
    }

    @Test
    fun `rejects missing required names without including cookie values in the error`() {
        val failure =
            assertThrows(IllegalArgumentException::class.java) {
                parseNetscapeCookieFile(".youtube.com\tTRUE\t/\tTRUE\t0\tSID\tsecret")
            }

        assertThat(failure).hasMessageThat().contains("HSID")
        assertThat(failure).hasMessageThat().doesNotContain("secret")
    }

    @Test
    fun `ignores other comment lines and blank lines`() {
        val content =
            """
            #HttpOnly_.youtube.com	TRUE	/	TRUE	0	SID	sid-value
            # ordinary comment

            .youtube.com	TRUE	/	TRUE	0	HSID	hsid-value
            .youtube.com	TRUE	/	TRUE	0	SSID	ssid-value
            .youtube.com	TRUE	/	TRUE	0	SAPISID	sapisid-value
            .youtube.com	TRUE	/	TRUE	0	LOGIN_INFO	login-value
            """.trimIndent()

        assertThat(parseNetscapeCookieFile(content).cookies).hasSize(5)
    }

    @Test
    fun `uses YouTube signing cookies and omits Google cookies from the request header`() {
        val parsed =
            parseNetscapeCookieFile(
                """
                .google.com	TRUE	/	TRUE	0	SAPISID	google-sapisid
                .google.com	TRUE	/	TRUE	0	SID	google-sid
                .google.co.in	TRUE	/	TRUE	0	HSID	google-in-hsid
                .youtube.com	TRUE	/	TRUE	0	SAPISID	youtube-sapisid
                .youtube.com	TRUE	/	TRUE	0	SID	youtube-sid
                .youtube.com	TRUE	/	TRUE	0	SID	duplicate-sid
                .youtube.com	TRUE	/	TRUE	0	HSID	hsid-value
                .youtube.com	TRUE	/	TRUE	0	SSID	ssid-value
                .youtube.com	TRUE	/	TRUE	0	LOGIN_INFO	login-value
                """.trimIndent(),
            )

        val header = parsed.cookieHeader("www.youtube.com", "/")

        assertThat(parsed.sapisid).isEqualTo("youtube-sapisid")
        assertThat(header).contains("SID=youtube-sid")
        assertThat(header).doesNotContain("google-sid")
        assertThat(header).doesNotContain("google-in-hsid")
        assertThat(header).doesNotContain("duplicate-sid")
        assertThat(header.split("; ").count { it.startsWith("SID=") }).isEqualTo(1)
    }

    @Test
    fun `cookies for host exclude Google rows and prefer youtube parent-domain duplicates`() {
        val parsed =
            parseNetscapeCookieFile(
                """
                .google.com	TRUE	/	TRUE	0	SID	google-sid
                .google.co.in	TRUE	/	TRUE	0	HSID	google-hsid
                .youtube.com	TRUE	/	TRUE	0	SID	youtube-parent-sid
                www.youtube.com	FALSE	/	TRUE	0	SID	youtube-host-sid
                #HttpOnly_.youtube.com	TRUE	/	TRUE	0	SSID	youtube-ssid
                .youtube.com	TRUE	/	TRUE	0	HSID	youtube-hsid
                .youtube.com	TRUE	/	TRUE	0	SAPISID	youtube-sapisid
                .youtube.com	TRUE	/	TRUE	0	LOGIN_INFO	youtube-login
                """.trimIndent(),
            )

        val hostCookies = parsed.cookiesForHost("www.youtube.com")

        assertThat(hostCookies.map { it.name }).containsNoDuplicates()
        assertThat(hostCookies.map { it.domain }).doesNotContain(".google.com")
        assertThat(hostCookies.map { it.domain }).doesNotContain(".google.co.in")
        assertThat(hostCookies.single { it.name == "SID" }.value).isEqualTo("youtube-parent-sid")
        assertThat(hostCookies.single { it.name == "SSID" }.value).isEqualTo("youtube-ssid")
    }

    @Test
    fun `required-cookie validation ignores Google cookie names`() {
        val failure =
            assertThrows(IllegalArgumentException::class.java) {
                parseNetscapeCookieFile(
                    """
                    .google.com	TRUE	/	TRUE	0	SID	google-sid
                    .google.com	TRUE	/	TRUE	0	HSID	google-hsid
                    .google.com	TRUE	/	TRUE	0	SSID	google-ssid
                    .google.com	TRUE	/	TRUE	0	SAPISID	google-sapisid
                    .google.com	TRUE	/	TRUE	0	LOGIN_INFO	google-login
                    .youtube.com	TRUE	/	TRUE	0	SID	youtube-sid
                    """.trimIndent(),
                )
            }

        assertThat(failure).hasMessageThat().contains("HSID")
        assertThat(failure).hasMessageThat().doesNotContain("google-sid")
    }

    @Test
    fun `reads optional user agent hints and defaults to desktop Chrome`() {
        val file =
            """
            # Netscape HTTP Cookie File
            # User-Agent: Mozilla/5.0 (desktop export)
            .youtube.com	TRUE	/	TRUE	0	SID	sid-value
            .youtube.com	TRUE	/	TRUE	0	HSID	hsid-value
            .youtube.com	TRUE	/	TRUE	0	SSID	ssid-value
            .youtube.com	TRUE	/	TRUE	0	SAPISID	sapisid-value
            .youtube.com	TRUE	/	TRUE	0	LOGIN_INFO	login-value
            """.trimIndent()

        assertThat(parseNetscapeCookieFile(file).resolvedUserAgent()).isEqualTo("Mozilla/5.0 (desktop export)")
        assertThat(parseNetscapeCookieFile(file.replace("# User-Agent: Mozilla/5.0 (desktop export)\n", "")).resolvedUserAgent())
            .isEqualTo(DEFAULT_DESKTOP_CHROME_USER_AGENT)
    }

    @Test
    fun `rejects a signing cookie that exists only on another domain`() {
        val failure =
            assertThrows(IllegalArgumentException::class.java) {
                parseNetscapeCookieFile(
                    """
                    .google.com	TRUE	/	TRUE	0	__Secure-3PAPISID	google-sapisid
                    .youtube.com	TRUE	/	TRUE	0	SID	sid-value
                    .youtube.com	TRUE	/	TRUE	0	HSID	hsid-value
                    .youtube.com	TRUE	/	TRUE	0	SSID	ssid-value
                    .youtube.com	TRUE	/	TRUE	0	LOGIN_INFO	login-value
                    """.trimIndent(),
                )
            }

        assertThat(failure).hasMessageThat().contains("SAPISID or __Secure-3PAPISID")
        assertThat(failure).hasMessageThat().doesNotContain("google-sapisid")
    }
}
