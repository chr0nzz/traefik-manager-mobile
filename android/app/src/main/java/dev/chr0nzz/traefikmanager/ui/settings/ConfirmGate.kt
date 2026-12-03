package dev.chr0nzz.traefikmanager.ui.settings

import dev.chr0nzz.traefikmanager.data.model.ConfirmCapability
import dev.chr0nzz.traefikmanager.data.model.ConfirmRefusal
import dev.chr0nzz.traefikmanager.data.model.Confirmation
import dev.chr0nzz.traefikmanager.data.model.UiText

data class ConfirmPrompt(val otp: Boolean, val error: UiText? = null)

class ConfirmGate<T> {
    var capability: ConfirmCapability? = null
    private var pending: (suspend (Confirmation?) -> T)? = null
    private var otp = false

    fun start(action: String, block: suspend (Confirmation?) -> T): ConfirmPrompt? {
        pending = block
        val known = capability ?: return null
        if (!known.asks(action)) return null
        otp = known.otp
        return ConfirmPrompt(otp)
    }

    fun take(password: String, code: String): Pair<suspend (Confirmation?) -> T, Confirmation>? {
        val block = pending ?: return null
        if (password.isEmpty()) return null
        return block to Confirmation(password, code.trim().takeIf { otp && it.isNotEmpty() })
    }

    fun refused(error: ConfirmRefusal): ConfirmPrompt? {
        error.capability?.let { capability = it }
        val known = capability
        if (!error.asksAgain || pending == null || known == null || !known.password) {
            pending = null
            return null
        }
        otp = known.otp || error.code == ConfirmRefusal.OTP_REQUIRED
        return ConfirmPrompt(otp, error.text)
    }

    fun clear() {
        pending = null
    }
}
