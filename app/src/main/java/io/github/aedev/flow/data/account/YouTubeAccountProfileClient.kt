package io.github.aedev.flow.data.account

import io.github.aedev.flow.innertube.models.AccountInfo
import io.github.aedev.flow.innertube.models.YouTubeClient
import io.github.aedev.flow.innertube.models.YouTubeLocale
import io.github.aedev.flow.innertube.models.body.AccountMenuBody
import io.github.aedev.flow.innertube.models.response.AccountMenuResponse
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Locale

internal class YouTubeAccountProfileClient(
    private val client: OkHttpClient,
    private val json: Json,
) {
    fun fetchAccountInfo(
        cookies: ParsedCookieFile,
        userAgent: String,
        visitorData: String,
    ): Pair<AccountInfo, ParsedCookieFile> {
        val requestBody =
            json.encodeToString(
                AccountMenuBody(
                    context =
                        YouTubeClient.WEB.toContext(
                            locale =
                                YouTubeLocale(
                                    gl = Locale.getDefault().country,
                                    hl = Locale.getDefault().toLanguageTag(),
                                ),
                            visitorData = visitorData.takeIf(String::isNotBlank),
                            dataSyncId = null,
                        ),
                ),
            )
        val headers =
            accountHeaders(
                credentials =
                    YouTubeAccountCredentials(
                        cookies = cookies,
                        userAgent = userAgent,
                        visitorData = visitorData,
                        accountName = "",
                        avatarUrl = null,
                    ),
                host = "www.youtube.com",
                path = "/youtubei/v1/account/account_menu",
                timestampSeconds = System.currentTimeMillis() / 1000,
            ) ?: throw IllegalArgumentException("The file does not contain usable YouTube cookies.")
        val request =
            Request
                .Builder()
                .url("https://www.youtube.com/youtubei/v1/account/account_menu?prettyPrint=false")
                .apply { headers.forEach { (name, value) -> header(name, value) } }
                .header("Content-Type", "application/json")
                .header("X-YouTube-Client-Name", YouTubeClient.WEB.clientId)
                .header("X-YouTube-Client-Version", YouTubeClient.WEB.clientVersion)
                .post(requestBody.toRequestBody(JSON_MEDIA_TYPE))
                .build()
        return client.newCall(request).execute().use { response ->
            require(response.isSuccessful) { "YouTube rejected the account profile request (${response.code})." }
            val menu =
                try {
                    json.decodeFromString<AccountMenuResponse>(response.body?.string().orEmpty())
                } catch (_: SerializationException) {
                    throw IllegalArgumentException("YouTube did not return an account profile.")
                }
            val renderer =
                menu.actions
                    .firstNotNullOfOrNull { action ->
                        action.openPopupAction
                            .popup
                            .multiPageMenuRenderer
                            .header
                            ?.activeAccountHeaderRenderer
                    }
                    ?: throw IllegalArgumentException("YouTube did not return an account profile.")
            val name =
                renderer.accountName.runs?.firstOrNull()?.text?.takeIf(String::isNotBlank)
                    ?: throw IllegalArgumentException("YouTube did not return an account profile.")
            val account =
                AccountInfo(
                    name = name,
                    email = renderer.email?.runs?.firstOrNull()?.text,
                    channelHandle = renderer.channelHandle?.runs?.firstOrNull()?.text,
                    thumbnailUrl = renderer.accountPhoto.thumbnails.lastOrNull()?.url,
                )
            account to cookies.withRotatedCookies(rotatedYouTubeCookies(response.headers.values("Set-Cookie")))
        }
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
