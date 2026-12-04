package com.guardrail.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.guardrail.core.data.AuthSessionState
import com.guardrail.core.data.DeviceEnrollmentState
import com.guardrail.core.data.EnrolledDevice
import com.guardrail.core.model.AppSnapshot
import com.guardrail.core.model.Device
import com.guardrail.core.model.DeviceStatus
import com.guardrail.core.model.HealthEvidenceFreshness
import com.guardrail.core.model.LocalProtectionEvidence
import com.guardrail.core.model.NotificationPreferences
import com.guardrail.core.model.ProtectionPolicy
import com.guardrail.core.model.ProtectionSnapshot
import com.guardrail.core.model.ProtectionState
import com.guardrail.core.model.SessionState
import java.time.Instant
import org.junit.Rule
import org.junit.Test

class GuardrailAppTest {

    @get:Rule
    val rule = createComposeRule()

    private val now = Instant.parse("2026-11-16T12:00:00Z")
    private val evidence = LocalProtectionEvidence(true, true, true, true)

    private object NoopActions : GuardrailActions

    private object NoOpDeviceActions : DeviceActions {
        override fun enroll(deviceName: String) = Unit
        override fun retryEnrollment() = Unit
        override fun refreshDevices() = Unit
        override fun loadDevice(deviceId: String) = Unit
        override fun revokeDevice(deviceId: String) = Unit
        override fun reenroll() = Unit
        override fun clearNotice() = Unit
    }

    private val deviceState = DeviceUiState(
        enrollment = DeviceEnrollmentState.NotEnrolled,
    )

    private fun signedInAuth() = AuthUiState(
        session = AuthSessionState.SignedIn("person@example.test"),
    )

    private fun snapshot(
        state: ProtectionState = ProtectionState.PROTECTED,
        live: Boolean = true,
        demo: Boolean = false,
        localEvidence: LocalProtectionEvidence? = evidence,
        freshness: HealthEvidenceFreshness =
            if (live) HealthEvidenceFreshness.FRESH else HealthEvidenceFreshness.MISSING,
        healthEvidenceAt: Instant? = if (freshness == HealthEvidenceFreshness.FRESH) {
            now.minusSeconds(30)
        } else {
            null
        },
        cachedAt: Instant? = if (live) null else now.minusSeconds(300),
    ): AppSnapshot {
        val device = Device(
            id = "device-test",
            name = "Test phone",
            osVersion = "Android 15",
            appVersion = "0.1.0",
            status = DeviceStatus.ACTIVE,
            lastReportedState = state,
            lastHeartbeatAt = now,
            policyVersion = 7,
            enrolledAt = now.minusSeconds(86_400),
            isCurrent = true,
        )
        return AppSnapshot(
            session = SessionState.SignedIn("person@example.test", onboardingComplete = true),
            devices = listOf(device),
            selectedDeviceId = device.id,
            protection = ProtectionSnapshot(
                state = state,
                evidence = localEvidence,
                lastHeartbeatAt = now,
                evaluatedAt = now,
                policyVersion = 7,
                policyVersionLatest = 7,
                isLive = live,
                cachedAt = cachedAt,
                healthEvidenceAt = healthEvidenceAt,
                healthFreshness = freshness,
                isDemo = demo,
            ),
            policy = ProtectionPolicy(
                adultContent = true,
                adultAds = true,
                safeSearch = true,
                youtubeRestrictedMode = true,
                knownProxies = true,
                policyVersion = 7,
                updatedAt = now,
            ),
            preferences = NotificationPreferences(false, emptyMap()),
            dataCapturedAt = now,
        )
    }

    @Test
    fun welcomeSignInNavigatesToSignInForm() {
        rule.setContent {
            GuardrailApp(
                snapshot = snapshot(),
                actions = NoopActions,
                authState = AuthUiState(session = AuthSessionState.SignedOut),
                authActions = NoOpAuthActions,
                deviceState = deviceState,
                deviceActions = NoOpDeviceActions,
                demoMode = true,
                startDestination = GuardrailRoutes.WELCOME,
            )
        }
        rule.onNodeWithText("Protection without judgment.").assertIsDisplayed()
        rule.onNodeWithText("Sign in").performScrollTo().performClick()
        rule.onNodeWithText("Welcome back").assertIsDisplayed()
    }

    @Test
    fun mainTabsNavigateBetweenRootScreens() {
        rule.setContent {
            GuardrailApp(
                snapshot = snapshot(),
                actions = NoopActions,
                authState = signedInAuth(),
                authActions = NoOpAuthActions,
                deviceState = deviceState,
                deviceActions = NoOpDeviceActions,
                demoMode = true,
                startDestination = GuardrailRoutes.HOME,
            )
        }
        rule.onNodeWithText("Protected", substring = true).assertIsDisplayed()

        rule.onNode(hasText("Activity") and isSelectable()).performClick()
        rule.onNodeWithText(
            "This shows alert emails Guardrail tried to send. It does not show browsing history or every protection check.",
        ).assertIsDisplayed()

        rule.onNode(hasText("Contacts") and isSelectable()).performClick()
        rule.onNodeWithText("Trusted contacts").assertIsDisplayed()

        rule.onNode(hasText("Settings") and isSelectable()).performClick()
        rule.onNodeWithText("Signed in").assertIsDisplayed()
    }

    @Test
    fun allFiveStatesRenderWithApprovedVocabulary() {
        var state by mutableStateOf(ProtectionState.PROTECTED)
        var live by mutableStateOf(true)
        rule.setContent {
            GuardrailApp(
                snapshot = snapshot(state = state, live = live),
                actions = NoopActions,
                authState = signedInAuth(),
                authActions = NoOpAuthActions,
                deviceState = deviceState,
                deviceActions = NoOpDeviceActions,
                demoMode = true,
                startDestination = GuardrailRoutes.HOME,
            )
        }
        rule.onNode(hasContentDescription("Protection status: Protected", substring = true))
            .assertIsDisplayed()

        rule.runOnIdle { state = ProtectionState.DEGRADED }
        rule.onNode(hasContentDescription("Protection status: Partly protected", substring = true))
            .assertIsDisplayed()

        rule.runOnIdle { state = ProtectionState.UNVERIFIED }
        rule.onNode(hasContentDescription("Protection status: Checking protection", substring = true))
            .assertIsDisplayed()

        rule.runOnIdle { state = ProtectionState.DISABLED }
        rule.onNode(hasContentDescription("Protection status: Protection off", substring = true))
            .assertIsDisplayed()

        rule.runOnIdle { state = ProtectionState.OFFLINE_OR_UNREACHABLE }
        rule.onNode(hasContentDescription("Protection status: Not reporting", substring = true))
            .assertIsDisplayed()

        rule.runOnIdle { live = false; state = ProtectionState.PROTECTED }
        rule.onNode(hasContentDescription("Protection status: Checking protection", substring = true))
            .assertIsDisplayed()
        rule.onNodeWithText("This is the last received status, not a live check.").assertIsDisplayed()
    }

    @Test
    fun offlineStateCardAndBadgeDoNotClaimLive() {
        rule.setContent {
            GuardrailApp(
                snapshot = snapshot(
                    state = ProtectionState.OFFLINE_OR_UNREACHABLE,
                    live = false,
                    freshness = HealthEvidenceFreshness.MISSING,
                    healthEvidenceAt = null,
                ),
                actions = NoopActions,
                authState = signedInAuth(),
                authActions = NoOpAuthActions,
                deviceState = deviceState,
                deviceActions = NoOpDeviceActions,
                demoMode = true,
                startDestination = GuardrailRoutes.HOME,
            )
        }
        rule.onNode(hasContentDescription("Protection status: Not reporting", substring = true))
            .assertIsDisplayed()
        rule.onNodeWithText("Offline").assertIsDisplayed()
        rule.onNodeWithText("Live").assertDoesNotExist()
        rule.onNodeWithText("Check again").assertIsDisplayed()
    }

    @Test
    fun staleHealthCannotDisplayAsProtectedOrLive() {
        rule.setContent {
            GuardrailApp(
                snapshot = snapshot(
                    state = ProtectionState.PROTECTED,
                    live = false,
                    freshness = HealthEvidenceFreshness.STALE,
                    healthEvidenceAt = now.minusSeconds(600),
                ),
                actions = NoopActions,
                authState = signedInAuth(),
                authActions = NoOpAuthActions,
                deviceState = deviceState,
                deviceActions = NoOpDeviceActions,
                demoMode = true,
                startDestination = GuardrailRoutes.HOME,
            )
        }
        rule.onNode(hasContentDescription("Protection status: Checking protection", substring = true))
            .assertIsDisplayed()
        rule.onNodeWithText("Stale").assertIsDisplayed()
        rule.onNodeWithText("Live").assertDoesNotExist()
        rule.onNodeWithText("The last successful DNS health check is older than 3 minutes.", substring = true)
            .assertIsDisplayed()
    }

    @Test
    fun recoveredFreshHealthShowsDegradedAsLive() {
        rule.setContent {
            GuardrailApp(
                snapshot = snapshot(
                    state = ProtectionState.DEGRADED,
                    live = true,
                    freshness = HealthEvidenceFreshness.FRESH,
                    healthEvidenceAt = now.minusSeconds(30),
                ),
                actions = NoopActions,
                authState = signedInAuth(),
                authActions = NoOpAuthActions,
                deviceState = deviceState,
                deviceActions = NoOpDeviceActions,
                demoMode = true,
                startDestination = GuardrailRoutes.HOME,
            )
        }
        rule.onNode(hasContentDescription("Protection status: Partly protected", substring = true))
            .assertIsDisplayed()
        rule.onNodeWithText("Live").assertIsDisplayed()
        rule.onNodeWithText("Review protection").assertIsDisplayed()
    }

    @Test
    fun revokedStateShowsOffAndOnlyEnableAction() {
        rule.setContent {
            GuardrailApp(
                snapshot = snapshot(
                    state = ProtectionState.DISABLED,
                    live = false,
                    freshness = HealthEvidenceFreshness.MISSING,
                    healthEvidenceAt = null,
                ),
                actions = NoopActions,
                authState = signedInAuth(),
                authActions = NoOpAuthActions,
                deviceState = deviceState,
                deviceActions = NoOpDeviceActions,
                demoMode = true,
                startDestination = GuardrailRoutes.HOME,
            )
        }
        rule.onNode(hasContentDescription("Protection status: Protection off", substring = true))
            .assertIsDisplayed()
        rule.onNodeWithText("Off").assertIsDisplayed()
        rule.onNodeWithText("Turn on protection").assertIsDisplayed()
        rule.onNodeWithText("Live").assertDoesNotExist()
    }

    @Test
    fun onboardingNotNowShowsProtectionOffWithoutDemoProtected() {
        rule.setContent {
            GuardrailApp(
                snapshot = snapshot(),
                actions = NoopActions,
                authState = signedInAuth(),
                authActions = NoOpAuthActions,
                deviceState = deviceState,
                deviceActions = NoOpDeviceActions,
                demoMode = true,
                startDestination = GuardrailRoutes.ENABLE_PROTECTION,
            )
        }
        rule.onNodeWithText("Not now").performScrollTo().performClick()
        rule.onNode(hasContentDescription("Protection status: Protection off", substring = true))
            .assertIsDisplayed()
        rule.onNodeWithText("Continue without protection").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("How states work").performScrollTo().performClick()
        rule.onNodeWithText("What the states mean").assertIsDisplayed()
    }

    @Test
    fun disabledHomeActionOpensProtectionEnableFlow() {
        rule.setContent {
            GuardrailApp(
                snapshot = snapshot(state = ProtectionState.DISABLED),
                actions = NoopActions,
                authState = signedInAuth(),
                authActions = NoOpAuthActions,
                deviceState = deviceState,
                deviceActions = NoOpDeviceActions,
                demoMode = true,
                startDestination = GuardrailRoutes.HOME,
            )
        }
        rule.onNodeWithText("Turn on protection").performScrollTo().performClick()
        rule.onNodeWithText("Android will ask to allow a VPN connection.").assertIsDisplayed()
    }

    @Test
    fun demoFixturesAreLabelledAsSampleData() {
        rule.setContent {
            GuardrailApp(
                snapshot = snapshot(demo = true),
                actions = NoopActions,
                authState = signedInAuth(),
                authActions = NoOpAuthActions,
                deviceState = deviceState,
                deviceActions = NoOpDeviceActions,
                demoMode = true,
                startDestination = GuardrailRoutes.HOME,
            )
        }
        rule.onNode(hasContentDescription("not a real device state", substring = true))
            .assertIsDisplayed()
        rule.onNodeWithText("Sample").assertIsDisplayed()
        rule.onNodeWithText("Development build", substring = true).assertIsDisplayed()
    }

    @Test
    fun detailScreenMovesKeyboardFocusToItsHeading() {
        rule.setContent {
            GuardrailApp(
                snapshot = snapshot(),
                actions = NoopActions,
                authState = signedInAuth(),
                authActions = NoOpAuthActions,
                deviceState = deviceState,
                deviceActions = NoOpDeviceActions,
                demoMode = true,
                startDestination = GuardrailRoutes.HOME,
            )
        }
        rule.onNodeWithText("View details").performScrollTo().performClick()
        rule.onNodeWithText("Protection status").assertIsFocused()
    }

    @Test
    fun uncertainEnrollmentOffersRetryWithoutClaimingSuccess() {
        val uncertain = DeviceUiState(enrollment = DeviceEnrollmentState.Uncertain)
        rule.setContent {
            GuardrailApp(
                snapshot = snapshot(),
                actions = NoopActions,
                authState = signedInAuth(),
                authActions = NoOpAuthActions,
                deviceState = uncertain,
                deviceActions = NoOpDeviceActions,
                demoMode = true,
                startDestination = GuardrailRoutes.SETTING_UP,
            )
        }
        rule.onNodeWithText("We couldn’t confirm registration.").assertIsDisplayed()
        rule.onNodeWithText("Check registration").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("This phone is registered.").assertDoesNotExist()
    }

    @Test
    fun registeredDeviceListsRealDeviceAndExplicitSetupAgain() {
        val enrolled = DeviceUiState(
            enrollment = DeviceEnrollmentState.Enrolled(
                EnrolledDevice("device-test", "Test phone", now.minusSeconds(86_400)),
            ),
            devices = snapshot().devices,
            devicesLoaded = true,
        )
        rule.setContent {
            GuardrailApp(
                snapshot = snapshot(),
                actions = NoopActions,
                authState = signedInAuth(),
                authActions = NoOpAuthActions,
                deviceState = enrolled,
                deviceActions = NoOpDeviceActions,
                demoMode = true,
                startDestination = GuardrailRoutes.DEVICES,
            )
        }
        rule.onNodeWithText("Test phone").assertIsDisplayed()
        rule.onNodeWithText("This phone", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Set up this phone again").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun productionFlavorDoesNotRenderDevelopmentFixtures() {
        rule.setContent {
            GuardrailApp(
                snapshot = snapshot(),
                actions = NoopActions,
                authState = signedInAuth(),
                authActions = NoOpAuthActions,
                deviceState = deviceState,
                deviceActions = NoOpDeviceActions,
                demoMode = false,
                startDestination = GuardrailRoutes.HOME,
            )
        }
        rule.onNodeWithText("Production build · backend not configured").assertIsDisplayed()
        rule.onNodeWithText("Protected", substring = true).assertDoesNotExist()
        rule.onNodeWithText("DNS-only pass-through", substring = true).assertDoesNotExist()
    }

    @Test
    fun homeRemainsUsableAt320DpAnd200PercentText() {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = density.density, fontScale = 2f),
            ) {
                Box(modifier = Modifier.width(320.dp)) {
                    GuardrailApp(
                        snapshot = snapshot(),
                        actions = NoopActions,
                        authState = signedInAuth(),
                        authActions = NoOpAuthActions,
                        deviceState = deviceState,
                        deviceActions = NoOpDeviceActions,
                        demoMode = true,
                        startDestination = GuardrailRoutes.HOME,
                    )
                }
            }
        }
        rule.onNode(hasContentDescription("Protection status: Protected", substring = true))
            .assertIsDisplayed()
        rule.onNodeWithText("View details")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertIsDisplayed()
    }
}
