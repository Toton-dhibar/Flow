package io.github.aedev.flow.data.account

import android.content.Context
import android.net.Uri
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.aedev.flow.di.MetadataClient
import io.github.aedev.flow.innertube.models.AccountInfo
import io.github.aedev.flow.innertube.models.YouTubeClient
import io.github.aedev.flow.innertube.models.YouTubeLocale
import io.github.aedev.flow.network.FlowRequestLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import io.github.aedev.flow.innertube.models.Context as InnerTubeContext

internal data class YouTubeAccountState(
    val signedIn: Boolean = false,
    val invalid: Boolean = false,
    val account: AccountInfo? = null,
)

@Singleton
@Suppress("DEPRECATION")
internal class YouTubeAccountSession
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        @MetadataClient private val baseClient: OkHttpClient,
    ) : YouTubeAccountCredentialSource {
        private val preferences =
            EncryptedSharedPreferences.create(
                context,
                PREFERENCES_FILE,
                MasterKey
                    .Builder(context)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build(),
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        private val lock = Mutex()
        private val client =
            baseClient
                .newBuilder()
                .withoutFlowRequestLog()
                .followRedirects(false)
                .followSslRedirects(false)
                .addNetworkInterceptor(YouTubeAccountInterceptor(this))
                .build()
        private val validationClient =
            baseClient
                .newBuilder()
                .withoutFlowRequestLog()
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        private val json =
            Json {
                ignoreUnknownKeys = true
                explicitNulls = false
            }
        private val profileClient = YouTubeAccountProfileClient(validationClient, json)
        private val initialCredentials = readCredentials()

        @Volatile
        private var credentials: YouTubeAccountCredentials? = initialCredentials.credentials

        private val _state =
            MutableStateFlow(
                credentials
                    ?.let { YouTubeAccountState(signedIn = it.valid, invalid = !it.valid, account = accountInfo(it)) }
                    ?: YouTubeAccountState(invalid = initialCredentials.failed),
            )
        val state: StateFlow<YouTubeAccountState> = _state.asStateFlow()

        override fun current(): YouTubeAccountCredentials? = credentials

        fun hasSeenDisclaimer(): Boolean = preferences.getBoolean(KEY_DISCLAIMER_SEEN, false)

        fun markDisclaimerSeen() {
            preferences.edit().putBoolean(KEY_DISCLAIMER_SEEN, true).apply()
        }

        suspend fun importCookieFile(uri: Uri): AccountInfo =
            lock.withLock {
                withContext(Dispatchers.IO) {
                    val stage = File(context.noBackupFilesDir, STAGING_FILE)
                    try {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            stage.outputStream().use { output ->
                                copyCookieFile(input, output)
                            }
                        } ?: throw IllegalArgumentException("The selected cookie file could not be opened.")

                        var parsed = parseNetscapeCookieFile(stage.readText(Charsets.UTF_8))
                        check(stage.delete()) { "Could not remove the temporary cookie file." }
                        val userAgent = parsed.resolvedUserAgent()
                        val validation = validateCredentials(parsed, userAgent)
                        parsed = validation.cookies
                        val accountInfo = validation.accountInfo
                        val candidate =
                            YouTubeAccountCredentials(
                                cookies = parsed,
                                userAgent = userAgent,
                                visitorData = "",
                                accountName = accountInfo.name,
                                avatarUrl = accountInfo.thumbnailUrl,
                            )
                        persist(candidate)
                        credentials = candidate
                        _state.value = YouTubeAccountState(signedIn = true, account = accountInfo)
                        accountInfo
                    } finally {
                        if (stage.exists() && !stage.delete()) {
                            throw IllegalStateException("Could not remove the temporary cookie file.")
                        }
                    }
                }
            }

        suspend fun signOut() {
            withContext(Dispatchers.IO) {
                lock.withLock {
                    check(preferences.edit().remove(KEY_CREDENTIALS).commit()) {
                        "Could not clear the encrypted YouTube session."
                    }
                    credentials = null
                    _state.value = YouTubeAccountState()
                }
            }
        }

        suspend fun browse(
            browseId: String,
            music: Boolean,
            continuation: String? = null,
        ): String =
            withContext(Dispatchers.IO) {
                require(credentials?.valid == true) { "Sign in with a cookie file to view account data." }
                val youtubeClient = if (music) YouTubeClient.WEB_REMIX else YouTubeClient.WEB
                val context =
                    youtubeClient.toContext(
                        locale =
                            YouTubeLocale(
                                gl = Locale.getDefault().country,
                                hl = Locale.getDefault().toLanguageTag(),
                            ),
                        visitorData = credentials?.visitorData?.takeIf(String::isNotBlank),
                        dataSyncId = null,
                    )
                val body =
                    json.encodeToString(
                        AccountBrowseRequest(
                            context = context,
                            browseId = browseId.takeUnless { continuation != null },
                            continuation = continuation,
                        ),
                    )
                val host = if (music) "music.youtube.com" else "www.youtube.com"
                val request =
                    Request
                        .Builder()
                        .url("https://$host/youtubei/v1/browse?prettyPrint=false")
                        .header("Content-Type", "application/json")
                        .header("X-YouTube-Client-Name", youtubeClient.clientId)
                        .header("X-YouTube-Client-Version", youtubeClient.clientVersion)
                        .post(body.toRequestBody(JSON_MEDIA_TYPE))
                        .build()
                this@YouTubeAccountSession.client.newCall(request).execute().use { response ->
                    check(response.isSuccessful) { "YouTube account request failed (${response.code})." }
                    response.body?.string().orEmpty()
                }
            }

        override fun rotate(values: Map<String, String>) {
            if (values.isEmpty()) return
            val current = credentials ?: return
            val updated = current.withRotatedCookies(values)
            credentials = updated
            persist(updated)
        }

        override fun invalidate() {
            val current = credentials ?: return
            val invalid = current.invalidated()
            credentials = invalid
            _state.value = YouTubeAccountState(invalid = true, account = accountInfo(invalid))
            persist(invalid)
        }

        private fun validateCredentials(
            cookies: ParsedCookieFile,
            userAgent: String,
        ): ValidationResult {
            val (accountInfo, rotatedCookies) = profileClient.fetchAccountInfo(cookies, userAgent, "")
            return ValidationResult(accountInfo, rotatedCookies)
        }

        private fun copyCookieFile(
            input: java.io.InputStream,
            output: java.io.OutputStream,
        ) {
            val buffer = ByteArray(COPY_BUFFER_SIZE)
            var copied = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) return
                copied += count
                require(copied <= MAX_COOKIE_FILE_BYTES) { "Cookie file is too large." }
                output.write(buffer, 0, count)
            }
        }

        private fun readCredentials(): CredentialReadResult =
            try {
                val stored = preferences.getString(KEY_CREDENTIALS, null)
                CredentialReadResult(credentials = stored?.let { json.decodeFromString<StoredAccountCredentials>(it).toCredentials() })
            } catch (failure: Exception) {
                CredentialReadResult(credentials = null, failed = true)
            }

        private fun persist(value: YouTubeAccountCredentials) {
            check(preferences.edit().putString(KEY_CREDENTIALS, json.encodeToString(value.toStored())).commit()) {
                "Could not securely save the YouTube session with Android Keystore."
            }
        }

        private fun accountInfo(value: YouTubeAccountCredentials) =
            AccountInfo(
                name = value.accountName,
                email = null,
                channelHandle = null,
                thumbnailUrl = value.avatarUrl,
            )

        private fun YouTubeAccountCredentials.toStored() =
            StoredAccountCredentials(
                cookies =
                    cookies.cookies.map {
                        StoredCookie(it.domain, it.includeSubdomains, it.path, it.secure, it.expiresAtSeconds, it.name, it.value)
                    },
                userAgent = userAgent,
                visitorData = visitorData,
                accountName = accountName,
                avatarUrl = avatarUrl,
                valid = valid,
            )

        private fun StoredAccountCredentials.toCredentials(): YouTubeAccountCredentials {
            val parsedCookies =
                cookies.map {
                    NetscapeCookie(it.domain, it.includeSubdomains, it.path, it.secure, it.expiresAtSeconds, it.name, it.value)
                }
            val sapisid = signingCookieValue(parsedCookies) ?: error("No signing cookie.")
            return YouTubeAccountCredentials(
                cookies = ParsedCookieFile(parsedCookies, sapisid),
                userAgent = userAgent,
                visitorData = visitorData,
                accountName = accountName,
                avatarUrl = avatarUrl,
                valid = valid,
            )
        }

        @Serializable
        private data class AccountBrowseRequest(
            val context: InnerTubeContext,
            val browseId: String?,
            val continuation: String?,
        ) {
            override fun toString(): String = "AccountBrowseRequest(values=[REDACTED])"
        }

        private data class ValidationResult(
            val accountInfo: AccountInfo,
            val cookies: ParsedCookieFile,
        )

        private data class CredentialReadResult(
            val credentials: YouTubeAccountCredentials?,
            val failed: Boolean = false,
        )

        @Serializable
        private data class StoredAccountCredentials(
            val cookies: List<StoredCookie>,
            val userAgent: String,
            val visitorData: String,
            val accountName: String,
            val avatarUrl: String?,
            val valid: Boolean,
        ) {
            override fun toString(): String = "StoredAccountCredentials(valid=$valid, values=[REDACTED])"
        }

        private fun OkHttpClient.Builder.withoutFlowRequestLog(): OkHttpClient.Builder =
            apply { interceptors().removeAll { it === FlowRequestLog } }

        @Serializable
        private data class StoredCookie(
            val domain: String,
            val includeSubdomains: Boolean,
            val path: String,
            val secure: Boolean,
            val expiresAtSeconds: Long,
            val name: String,
            val value: String,
        ) {
            override fun toString(): String = "StoredCookie(name=$name, value=[REDACTED])"
        }

        private companion object {
            const val PREFERENCES_FILE = "youtube_account_secure"
            const val KEY_CREDENTIALS = "credentials"
            const val KEY_DISCLAIMER_SEEN = "disclaimer_seen"
            const val STAGING_FILE = "youtube-cookies-import.tmp"
            const val MAX_COOKIE_FILE_BYTES = 1_048_576L
            const val COPY_BUFFER_SIZE = 8 * 1024
            val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        }
    }
