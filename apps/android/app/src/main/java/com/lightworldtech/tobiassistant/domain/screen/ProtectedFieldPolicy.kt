package com.lightworldtech.tobiassistant.domain.screen

/**
 * How the protection of a control was established (TA-MASTER-004 P0-4, twin of
 * ProtectedFieldPolicy.cs). [UNKNOWN] — the password status could not be read — is
 * treated exactly like a known password field: nothing is read or echoed.
 */
enum class FocusProtection { SAFE, PROTECTED, UNKNOWN }

object ProtectedFieldPolicy {
    /** [statusKnown] = the platform could read the control's password flag; [isPassword] = its value. */
    fun decide(statusKnown: Boolean, isPassword: Boolean): FocusProtection = when {
        !statusKnown -> FocusProtection.UNKNOWN
        isPassword -> FocusProtection.PROTECTED
        else -> FocusProtection.SAFE
    }

    fun mayReadValue(protection: FocusProtection) = protection == FocusProtection.SAFE
    fun mayEcho(protection: FocusProtection) = protection == FocusProtection.SAFE
}

/**
 * Remembers the focused control and how its protection was established. Fail closed:
 * until an observation proves the focused control is unprotected, nothing may be echoed
 * into it or read from it, and knowledge about an earlier control is never reused.
 */
class FocusGuard {
    private var focusedId: String? = null
    private var protection = FocusProtection.UNKNOWN

    val currentProtection: FocusProtection get() = synchronized(this) { protection }
    val currentFocusedId: String? get() = synchronized(this) { focusedId }

    /** Records what a focus observation established. A null element id means the focused control could not be established. */
    fun observe(elementId: String?, protection: FocusProtection) = synchronized(this) {
        focusedId = elementId
        this.protection = if (elementId == null) FocusProtection.UNKNOWN else protection
    }

    /** Echo is allowed only when the control that is focused right now is the observed, unprotected one. */
    fun canEcho(currentFocusedId: String?): Boolean = synchronized(this) {
        protection == FocusProtection.SAFE && currentFocusedId != null && currentFocusedId == focusedId
    }

    fun canReadText(elementId: String?): Boolean = canEcho(elementId)

    fun reset() = observe(null, FocusProtection.UNKNOWN)
}
