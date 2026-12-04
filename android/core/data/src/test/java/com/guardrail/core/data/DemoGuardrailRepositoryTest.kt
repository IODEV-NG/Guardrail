package com.guardrail.core.data

import com.guardrail.core.model.AlertClass
import com.guardrail.core.model.ContactStatus
import com.guardrail.core.model.DeliveryClass
import com.guardrail.core.model.DeviceStatus
import com.guardrail.core.model.ProtectionState
import com.guardrail.core.model.SessionState
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoGuardrailRepositoryTest {

    private val clock = Clock.fixed(Instant.parse("2026-11-16T12:00:00Z"), ZoneOffset.UTC)

    private fun repository() = DemoGuardrailRepository(clock)

    @Test
    fun `sign in establishes a session without onboarding`() = runBlocking {
        val repository = repository()
        repository.signIn("person@example.test", "password")

        val session = repository.state.value.session as SessionState.SignedIn
        assertEquals("person@example.test", session.email)
        assertFalse(session.onboardingComplete)
    }

    @Test
    fun `setup uses the chosen name and produces only live verified protected sample data`() = runBlocking {
        val repository = repository()
        repository.signIn("person@example.test", "password")
        repository.setDeviceName("Test phone")
        repository.completeSetup()

        val state = repository.state.value
        assertEquals("Test phone", state.selectedDevice?.name)
        assertEquals(ProtectionState.PROTECTED, state.protection?.displayState)
        assertTrue(state.protection?.isLive == true)
        assertEquals(true, state.protection?.evidence?.allPassed)
        assertTrue(state.session is SessionState.SignedIn)
        assertTrue((state.session as SessionState.SignedIn).onboardingComplete)
    }

    @Test
    fun `selecting another device downgrades the status to cached evidence`() = runBlocking {
        val repository = repository()
        repository.signIn("person@example.test", "password")
        repository.completeSetup()

        repository.selectDevice("device-pixel-7")
        val protection = repository.state.value.protection

        assertEquals(ProtectionState.DEGRADED, protection?.displayState)
        assertTrue(protection?.isCached == true)
        assertEquals(null, protection?.evidence)
    }

    @Test
    fun `invitation deliveries never enter activity`() = runBlocking {
        val repository = repository()
        repository.signIn("person@example.test", "password")
        repository.completeSetup()

        val alerts = repository.state.value.alertDeliveries
        assertTrue(alerts.isNotEmpty())
        assertTrue(alerts.none { it.deliveryClass == DeliveryClass.INVITATION })
    }

    @Test
    fun `permission and pause changes are reflected in snapshot state`() = runBlocking {
        val repository = repository()
        repository.signIn("person@example.test", "password")
        repository.completeSetup()

        repository.setPermission("contact-maya", AlertClass.FILTERING, true)
        repository.setPaused(false)
        val state = repository.state.value

        assertEquals(true, state.contacts.first { it.id == "contact-maya" }.ownerPermissions[AlertClass.FILTERING])
        assertFalse(state.preferences.paused)
    }

    @Test
    fun `suspending and removing contacts change their status or presence`() = runBlocking {
        val repository = repository()
        repository.signIn("person@example.test", "password")
        repository.completeSetup()

        repository.suspendContact("contact-maya")
        assertEquals(
            ContactStatus.REVOKED,
            repository.state.value.contacts.first { it.id == "contact-maya" }.status,
        )
        repository.removeContact("contact-alex")
        assertTrue(repository.state.value.contacts.none { it.id == "contact-alex" })
    }

    @Test
    fun `removing a device revokes it and keeps its history`() = runBlocking {
        val repository = repository()
        repository.signIn("person@example.test", "password")
        repository.completeSetup()

        repository.removeDevice("device-pixel-7")
        val device = repository.state.value.devices.first { it.id == "device-pixel-7" }
        assertEquals(DeviceStatus.REVOKED, device.status)
        assertTrue(device.revokedAt != null)
    }
}
