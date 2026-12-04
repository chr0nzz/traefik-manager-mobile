package dev.chr0nzz.traefikmanager.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retrofit2.HttpException

object ConfirmAction {
    const val APIKEY_CREATE = "apikey_create"
    const val AGENT_CREATE = "agent_create"
    const val AGENT_DELETE = "agent_delete"
    const val AGENT_ROTATE_KEY = "agent_rotate_key"
}

@Serializable
data class ConfirmCapability(
    val version: Int = 0,
    val required: Boolean = false,
    val password: Boolean = false,
    val otp: Boolean = false,
    val actions: List<String> = emptyList(),
) {
    fun asks(action: String): Boolean = version >= 1 && password && action in actions
}

@Serializable
data class Confirmation(
    @SerialName("confirm_password") val password: String,
    @SerialName("confirm_otp") val otp: String? = null,
)

class ConfirmRefusal(
    val code: String,
    text: UiText,
    val capability: ConfirmCapability?,
) : LocalizedException(text) {
    val asksAgain: Boolean get() = code == REQUIRED || code == OTP_REQUIRED || code == INVALID

    companion object {
        const val REQUIRED = "confirm_required"
        const val OTP_REQUIRED = "confirm_otp_required"
        const val INVALID = "confirm_invalid"
        const val UNAVAILABLE = "confirm_unavailable"
        const val RATE_LIMITED = "confirm_rate_limited"

        private val codes = setOf(REQUIRED, OTP_REQUIRED, INVALID, UNAVAILABLE, RATE_LIMITED)
        private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

        fun <T> rethrow(exception: HttpException, fallback: Int): T {
            val body = runCatching { exception.response()?.errorBody()?.string() }.getOrNull()
            val parsed = body?.takeIf { it.isNotBlank() }
                ?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            val message = listOf("error", "message")
                .firstNotNullOfOrNull { (parsed?.get(it) as? JsonPrimitive)?.content?.takeIf { m -> m.isNotBlank() } }
            val code = (parsed?.get("code") as? JsonPrimitive)?.content
            if (code != null && code in codes) {
                val capability = parsed["confirm"]
                    ?.let { runCatching { json.decodeFromJsonElement(ConfirmCapability.serializer(), it) }.getOrNull() }
                throw ConfirmRefusal(code, UiText.messageOr(message?.take(300), fallback), capability)
            }
            failHttp(message?.take(300), fallback, exception.code())
        }
    }
}

suspend fun <T> confirmed(fallback: Int, call: suspend () -> T): T = try {
    call()
} catch (exception: HttpException) {
    ConfirmRefusal.rethrow(exception, fallback)
}
