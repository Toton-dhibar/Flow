package io.github.aedev.flow.innertube.models.response

import io.github.aedev.flow.innertube.models.AccountInfo
import io.github.aedev.flow.innertube.models.Runs
import io.github.aedev.flow.innertube.models.Thumbnails
import kotlinx.serialization.Serializable

@Serializable
data class AccountMenuResponse(
    val actions: List<Action> = emptyList(),
) {
    @Serializable
    data class Action(
        val openPopupAction: OpenPopupAction,
    ) {
        @Serializable
        data class OpenPopupAction(
            val popup: Popup,
        ) {
            @Serializable
            data class Popup(
                val multiPageMenuRenderer: MultiPageMenuRenderer,
            ) {
                @Serializable
                data class MultiPageMenuRenderer(
                    val header: Header? = null,
                ) {
                    @Serializable
                    data class Header(
                        val activeAccountHeaderRenderer: ActiveAccountHeaderRenderer? = null,
                    ) {
                        @Serializable
                        data class ActiveAccountHeaderRenderer(
                            val accountName: Runs? = null,
                            val email: Runs? = null,
                            val channelHandle: Runs? = null,
                            val accountPhoto: Thumbnails? = null,
                        ) {
                            fun toAccountInfo(): AccountInfo? {
                                val name =
                                    accountName
                                        ?.runs
                                        ?.firstOrNull()
                                        ?.text
                                        ?.takeIf(String::isNotBlank) ?: return null
                                return AccountInfo(
                                    name = name,
                                    email = email?.runs?.first()?.text,
                                    channelHandle = channelHandle?.runs?.first()?.text,
                                    thumbnailUrl = accountPhoto?.thumbnails?.lastOrNull()?.url,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
