package org.canvasui.app.core.model

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class AuthType {
    NONE,
    BEARER,
    BASIC,
    CUSTOM_HEADERS
}

@Serializable
data class CustomHeader(
    val name: String,
    val value: String
)

@Serializable
data class ServerProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Local ComfyUI",
    val baseUrl: String = "http://192.168.1.100:8188",
    val authType: AuthType = AuthType.NONE,
    val bearerToken: String = "",
    val basicUsername: String = "",
    val basicPassword: String = "",
    val customHeaders: List<CustomHeader> = emptyList(),
    val trustSelfSignedTls: Boolean = false,
    val hfToken: String = "",
    val civitaiToken: String = ""
) {
    /** Returns the base HTTP(S) URL trimmed of trailing slashes. */
    fun normalizedBaseUrl(): String {
        var trimmed = baseUrl.trim().trimEnd('/')
        if (trimmed.isNotEmpty() && !trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            trimmed = "http://$trimmed"
        }
        return trimmed
    }

    /** Returns the corresponding WS(S) URL for ComfyUI's `/ws` endpoint. */
    fun webSocketUrl(clientId: String): String {
        val http = normalizedBaseUrl()
        val wsBase = when {
            http.startsWith("https://") -> "wss://" + http.removePrefix("https://")
            http.startsWith("http://") -> "ws://" + http.removePrefix("http://")
            else -> "ws://$http"
        }
        return "$wsBase/ws?clientId=$clientId"
    }
}
