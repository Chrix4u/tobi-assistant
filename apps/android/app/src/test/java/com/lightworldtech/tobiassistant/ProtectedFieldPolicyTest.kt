package com.lightworldtech.tobiassistant

import com.lightworldtech.tobiassistant.domain.screen.FocusGuard
import com.lightworldtech.tobiassistant.domain.screen.FocusProtection
import com.lightworldtech.tobiassistant.domain.screen.ProtectedFieldPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** TA-MASTER-004 P0-4 — Kotlin twin of ProtectedFieldPolicyTests.cs: fail-closed protected-field handling. */
class ProtectedFieldPolicyTest {

    @Test
    fun unknown_password_status_is_as_protected_as_a_known_password() {
        val cases = listOf(
            Triple(true, false, FocusProtection.SAFE),
            Triple(true, true, FocusProtection.PROTECTED),
            Triple(false, false, FocusProtection.UNKNOWN),
            Triple(false, true, FocusProtection.UNKNOWN)
        )
        for ((known, isPassword, expected) in cases) {
            val p = ProtectedFieldPolicy.decide(known, isPassword)
            assertEquals(expected, p)
            assertEquals(expected == FocusProtection.SAFE, ProtectedFieldPolicy.mayReadValue(p))
            assertEquals(expected == FocusProtection.SAFE, ProtectedFieldPolicy.mayEcho(p))
        }
    }

    @Test
    fun nothing_is_echoed_or_read_until_a_focus_observation_proves_it_safe() {
        val guard = FocusGuard()
        assertEquals(FocusProtection.UNKNOWN, guard.currentProtection)
        assertFalse(guard.canEcho("edit1"))
        assertFalse(guard.canReadText("edit1"))
    }

    @Test
    fun echo_is_allowed_only_for_the_control_that_has_focus() {
        val guard = FocusGuard()
        guard.observe("edit1", FocusProtection.SAFE)
        assertTrue(guard.canEcho("edit1"))
        assertTrue(guard.canReadText("edit1"))
        assertFalse(guard.canEcho("edit2"))
        assertFalse(guard.canEcho(null))
    }

    @Test
    fun a_focus_change_that_could_not_be_mapped_fails_closed() {
        // The user was typing in a normal edit; focus moves to a password box and the focus
        // event cannot be mapped (element vanished / access denied).
        val guard = FocusGuard()
        guard.observe("edit1", FocusProtection.SAFE)
        assertTrue(guard.canEcho("edit1"))
        guard.observe(null, FocusProtection.UNKNOWN)
        assertEquals(FocusProtection.UNKNOWN, guard.currentProtection)
        assertFalse(guard.canEcho("edit1"))                       // stale knowledge is never reused
        assertFalse(guard.canReadText("edit1"))
    }

    @Test
    fun a_control_whose_status_cannot_be_read_is_unknown_even_with_an_id() {
        val guard = FocusGuard()
        guard.observe("edit1", FocusProtection.SAFE)
        guard.observe("edit1", FocusProtection.UNKNOWN)           // same id, but this time the status was unreadable
        assertFalse(guard.canEcho("edit1"))
    }

    @Test
    fun a_known_password_field_never_echoes_or_reads() {
        val guard = FocusGuard()
        guard.observe("pw", FocusProtection.PROTECTED)
        assertFalse(guard.canEcho("pw"))
        assertFalse(guard.canReadText("pw"))
        assertFalse(guard.canEcho("edit1"))
    }

    @Test
    fun a_stale_text_event_from_the_previous_control_is_refused() {
        val guard = FocusGuard()
        guard.observe("edit1", FocusProtection.SAFE)
        guard.observe("edit2", FocusProtection.SAFE)
        assertFalse(guard.canReadText("edit1"))
        assertTrue(guard.canReadText("edit2"))
    }

    @Test
    fun reset_fails_closed_again() {
        val guard = FocusGuard()
        guard.observe("edit1", FocusProtection.SAFE)
        guard.reset()
        assertFalse(guard.canEcho("edit1"))
        assertEquals(FocusProtection.UNKNOWN, guard.currentProtection)
    }
}
