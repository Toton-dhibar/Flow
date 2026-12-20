package io.github.aedev.flow.data.account

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

class YouTubeAccountProfileClientTest {
    @Test
    fun `account menu response validates session and returns account name and avatar`() {
        val captured = AtomicReference<Request>()
        val client = accountMenuClient(200, accountProfileResponse(), captured)
        val (account, _) = client.fetchAccountInfo(cookies(), "desktop Chrome UA", "")

        assertThat(account.name).isEqualTo("Test account")
        assertThat(account.thumbnailUrl).isEqualTo("https://example.com/avatar.jpg")
        assertThat(captured.get().header("User-Agent")).isEqualTo("desktop Chrome UA")
        assertThat(captured.get().url.encodedPath).isEqualTo("/youtubei/v1/account/account_menu")
        assertThat(captured.get().header("Content-Type")).isEqualTo("application/json")
        assertThat(captured.get().header("X-YouTube-Client-Name")).isEqualTo("1")
        assertThat(captured.get().header("X-YouTube-Client-Version")).isNotEmpty()
        assertThat(captured.get().header("Cookie")).contains("SID=sid-value")
        val authorization = captured.get().header("Authorization").orEmpty()
        val timestamp = authorization.removePrefix("SAPISIDHASH ").substringBefore("_").toLong()
        assertThat(authorization).isEqualTo(sapisidHash(timestamp, "sapisid-value", "https://www.youtube.com"))
        assertThat(captured.get().header("Origin")).isEqualTo("https://www.youtube.com")
        assertThat(captured.get().header("X-Origin")).isEqualTo("https://www.youtube.com")
        assertThat(captured.get().header("Referer")).isEqualTo("https://www.youtube.com/")
        assertThat(captured.get().header("X-Goog-AuthUser")).isEqualTo("0")
        assertThat(captured.get().header("X-Goog-Visitor-Id")).isNull()
        val bodyBuffer = Buffer()
        captured.get().body?.writeTo(bodyBuffer)
        assertThat(bodyBuffer.readUtf8()).contains("\"clientName\":\"WEB\"")
    }

    @Test
    fun `account name validates session when optional profile fields are absent`() {
        val response =
            """
            {
              "actions": [{
                "openPopupAction": {
                  "popup": {
                    "multiPageMenuRenderer": {
                      "header": {
                        "activeAccountHeaderRenderer": {
                          "accountName": {"runs": [{"text": "Test account", "navigationEndpoint": null}]}
                        }
                      }
                    }
                  }
                }
              }]
            }
            """.trimIndent()

        val (account, _) = accountMenuClient(200, response).fetchAccountInfo(cookies(), "desktop Chrome UA", "")

        assertThat(account.name).isEqualTo("Test account")
        assertThat(account.thumbnailUrl).isNull()
    }

    @Test
    fun `account menu forbidden error preserves the response code`() {
        val client = accountMenuClient(403, """{"error":{"message":"private-token"}}""")

        val failure =
            assertThrows(IllegalArgumentException::class.java) {
                client.fetchAccountInfo(cookies(), "desktop Chrome UA", "")
            }

        assertThat(failure).hasMessageThat().contains("HTTP 403")
        assertThat(failure).hasMessageThat().contains("session rejected")
        assertThat(failure).hasMessageThat().doesNotContain("private-token")
    }

    @Test
    fun `account menu without active account profile has a specific error`() {
        val client = accountMenuClient(200, """{"actions":[]}""")

        val failure =
            assertThrows(IllegalArgumentException::class.java) {
                client.fetchAccountInfo(cookies(), "desktop Chrome UA", "")
            }

        assertThat(failure).hasMessageThat().isEqualTo(
            "YouTube did not return an account profile (HTTP 200, signed-out response).",
        )
    }

    private fun accountMenuClient(
        statusCode: Int,
        body: String,
        captured: AtomicReference<Request> = AtomicReference(),
    ) = YouTubeAccountProfileClient(
        client =
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    captured.set(request)
                    Response
                        .Builder()
                        .request(request)
                        .protocol(Protocol.HTTP_1_1)
                        .code(statusCode)
                        .message(if (statusCode == 200) "OK" else "Forbidden")
                        .body(body.toResponseBody())
                        .build()
                }.build(),
        json = Json { ignoreUnknownKeys = true },
    )

    private fun cookies() =
        ParsedCookieFile(
            cookies =
                listOf(
                    NetscapeCookie(".youtube.com", true, "/", true, 0, "SID", "sid-value"),
                    NetscapeCookie(".youtube.com", true, "/", true, 0, "HSID", "hsid-value"),
                    NetscapeCookie(".youtube.com", true, "/", true, 0, "SSID", "ssid-value"),
                    NetscapeCookie(".youtube.com", true, "/", true, 0, "SAPISID", "sapisid-value"),
                    NetscapeCookie(".youtube.com", true, "/", true, 0, "LOGIN_INFO", "login-value"),
                ),
            sapisid = "sapisid-value",
        )

    private fun accountProfileResponse() =
        """
        {
          "actions": [{
            "openPopupAction": {
              "popup": {
                "multiPageMenuRenderer": {
                  "header": {
                    "activeAccountHeaderRenderer": {
                      "accountName": {"runs": [{"text": "Test account", "navigationEndpoint": null}]},
                      "email": null,
                      "channelHandle": null,
                      "accountPhoto": {
                        "thumbnails": [{
                          "url": "https://example.com/avatar.jpg",
                          "width": null,
                          "height": null
                        }]
                      }
                    }
                  }
                }
              }
            }
          }]
        }
        """.trimIndent()
}
