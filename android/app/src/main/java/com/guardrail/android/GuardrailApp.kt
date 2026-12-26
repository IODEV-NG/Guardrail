package com.guardrail.android

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.guardrail.core.data.AuthSessionState
import com.guardrail.core.data.DeviceEnrollmentState
import com.guardrail.core.designsystem.GuardrailColors
import com.guardrail.core.designsystem.GuardrailTheme
import com.guardrail.core.model.AppSnapshot
import com.guardrail.feature.activity.ActivityScreen
import com.guardrail.feature.activity.AlertTypesScreen
import com.guardrail.feature.auth.AuthBlockedScreen
import com.guardrail.feature.auth.AuthLoadingScreen
import com.guardrail.feature.auth.AuthRestoreUnavailableScreen
import com.guardrail.feature.auth.CreateAccountScreen
import com.guardrail.feature.auth.ForgotPasswordScreen
import com.guardrail.feature.auth.SessionInterruptedKind
import com.guardrail.feature.auth.SessionInterruptedScreen
import com.guardrail.feature.auth.SignInScreen
import com.guardrail.feature.auth.WelcomeScreen
import com.guardrail.feature.contacts.AlertPreferencesScreen
import com.guardrail.feature.contacts.ContactDetailScreen
import com.guardrail.feature.contacts.ContactsScreen
import com.guardrail.feature.contacts.InviteContactScreen
import com.guardrail.feature.home.DeviceSelectorScreen
import com.guardrail.feature.home.HomeScreen
import com.guardrail.feature.home.ProtectionDetailsScreen
import com.guardrail.feature.home.StateGuideScreen
import com.guardrail.feature.onboarding.DeviceEnrollmentScreen
import com.guardrail.feature.onboarding.DeviceSetupStatus
import com.guardrail.feature.onboarding.EnableProtectionScreen
import com.guardrail.feature.onboarding.InviteSomeoneScreen
import com.guardrail.feature.onboarding.NameDeviceScreen
import com.guardrail.feature.onboarding.SetupResultScreen
import com.guardrail.feature.onboarding.WhatGuardrailDoesScreen
import com.guardrail.feature.settings.AccountScreen
import com.guardrail.feature.settings.AddDeviceScreen
import com.guardrail.feature.settings.DeviceDetailScreen
import com.guardrail.feature.settings.DevicesScreen
import com.guardrail.feature.settings.PrivacyScreen
import com.guardrail.feature.settings.SettingsScreen
import com.guardrail.service.vpn.LocalProtectionStatus
import java.time.Instant

object GuardrailRoutes {
    const val WELCOME = "welcome"
    const val CREATE_ACCOUNT = "create-account"
    const val SIGN_IN = "sign-in?notice={notice}&email={email}"
    const val FORGOT_PASSWORD = "forgot-password?email={email}"
    const val AUTH_LOADING = "auth-loading"
    const val AUTH_RESTORE_UNAVAILABLE = "auth-restore-unavailable"
    const val AUTH_BLOCKED = "auth-blocked"
    const val ONBOARDING = "onboarding"
    const val NAME_DEVICE = "name-device"
    const val ENABLE_PROTECTION = "enable-protection"
    const val SETTING_UP = "setting-up"
    const val SETUP_RESULT = "setup-result"
    const val SETUP_RESULT_DECLINED = "setup-result-declined"
    const val INVITE_ONBOARDING = "invite-onboarding"
    const val HOME = "home"
    const val PROTECTION_DETAILS = "protection-details"
    const val DEVICE_SELECTOR = "device-selector"
    const val STATE_GUIDE = "state-guide"
    const val ACTIVITY = "activity"
    const val ALERT_TYPES = "alert-types"
    const val CONTACTS = "contacts"
    const val INVITE_CONTACT = "invite-contact"
    const val INVITE_CONTACT_ONBOARDING = "invite-contact-onboarding"
    const val CONTACT_DETAIL = "contact-detail/{contactId}"
    const val ALERT_PREFERENCES = "alert-preferences"
    const val SETTINGS = "settings"
    const val PRIVACY = "privacy"
    const val ACCOUNT = "account"
    const val DEVICES = "devices"
    const val DEVICE_DETAIL = "device-detail/{deviceId}"
    const val ADD_DEVICE = "add-device"
    const val SESSION_INTERRUPTED = "session-interrupted"

    fun signIn(notice: String? = null, email: String? = null): String {
        val query = buildList {
            if (notice != null) add("notice=${Uri.encode(notice)}")
            if (email != null) add("email=${Uri.encode(email)}")
        }
        return if (query.isEmpty()) "sign-in" else "sign-in?${query.joinToString("&")}"
    }

    fun forgotPassword(email: String?): String =
        if (email.isNullOrBlank()) "forgot-password" else "forgot-password?email=${Uri.encode(email)}"

    fun contactDetail(id: String) = "contact-detail/${Uri.encode(id)}"
    fun deviceDetail(id: String) = "device-detail/${Uri.encode(id)}"
}

private data class MainTab(
    val route: String,
    val label: String,
    val icon: ImageVector,
)

private val mainTabs = listOf(
    MainTab(GuardrailRoutes.HOME, "Home", Icons.Filled.Home),
    MainTab(GuardrailRoutes.ACTIVITY, "Activity", Icons.Filled.Notifications),
    MainTab(GuardrailRoutes.CONTACTS, "Contacts", Icons.Filled.Person),
    MainTab(GuardrailRoutes.SETTINGS, "Settings", Icons.Filled.Settings),
)

@Composable
fun GuardrailApp(
    snapshot: AppSnapshot,
    actions: GuardrailActions,
    authState: AuthUiState,
    authActions: AuthActions,
    deviceState: DeviceUiState,
    deviceActions: DeviceActions,
    vpnStatus: LocalProtectionStatus = LocalProtectionStatus.processStart(Instant.EPOCH),
    vpnActions: VpnActions = NoOpVpnActions,
    onRequestVpnPermission: () -> Unit = {},
    notificationPermissionDenied: Boolean = false,
    demoMode: Boolean = true,
    startDestination: String? = null,
) {
    GuardrailTheme {
        if (!demoMode) {
            ProductionBuildGate()
            return@GuardrailTheme
        }
        val navController = rememberNavController()
        val snackbarHostState = remember { SnackbarHostState() }
        val initialRoute = remember {
            startDestination ?: startRouteFor(authState.session)
        }
        val backStackEntry by navController.currentBackStackEntryAsState()
        val currentRoute = backStackEntry?.destination?.route
        val showTabs = mainTabs.any { it.route == currentRoute }

        LaunchedEffect(deviceState.notice) {
            val notice = deviceState.notice ?: return@LaunchedEffect
            snackbarHostState.showSnackbar(notice)
            deviceActions.clearNotice()
        }

        fun resetTo(route: String) {
            navController.navigate(route) {
                // 0 clears the whole back stack without touching the graph, which
                // may not be attached yet when an auth-state effect first runs.
                popUpTo(0) { inclusive = true }
                launchSingleTop = true
            }
        }

        fun openRoot(route: String) {
            navController.navigate(route) {
                popUpTo(GuardrailRoutes.HOME) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }

        fun finishSetupAndOpenHome() {
            actions.finishOnboarding()
            resetTo(GuardrailRoutes.HOME)
        }

        var authRouteInitialised by remember { mutableStateOf(false) }
        LaunchedEffect(authState.session, authState.startAtSignIn) {
            // The initial route already reflects auth. Navigating here would race
            // NavHost's setGraph during the first composition.
            if (!authRouteInitialised) {
                authRouteInitialised = true
                return@LaunchedEffect
            }
            val destination = when (authState.session) {
                AuthSessionState.Restoring -> GuardrailRoutes.AUTH_LOADING
                AuthSessionState.SignedOut ->
                    if (authState.startAtSignIn) GuardrailRoutes.signIn() else GuardrailRoutes.WELCOME
                is AuthSessionState.SignedIn -> GuardrailRoutes.ONBOARDING
                is AuthSessionState.Interrupted -> GuardrailRoutes.SESSION_INTERRUPTED
                is AuthSessionState.RestoreUnavailable -> GuardrailRoutes.AUTH_RESTORE_UNAVAILABLE
                AuthSessionState.Blocked -> GuardrailRoutes.AUTH_BLOCKED
            }
            resetTo(destination)
        }

        LaunchedEffect(authState.registration) {
            val registered = authState.registration as? AuthFormState.Registered ?: return@LaunchedEffect
            navController.navigate(
                GuardrailRoutes.signIn(
                    notice = "Check your details and sign in.",
                    email = registered.email,
                ),
            ) {
                popUpTo(GuardrailRoutes.CREATE_ACCOUNT) { inclusive = true }
                launchSingleTop = true
            }
            authActions.consumeRegistration()
        }

        LaunchedEffect(authState.passwordReset.completedEmail) {
            val email = authState.passwordReset.completedEmail ?: return@LaunchedEffect
            navController.navigate(
                GuardrailRoutes.signIn(
                    notice = "Password changed. Sign in with your new password.",
                    email = email,
                ),
            ) {
                popUpTo(GuardrailRoutes.FORGOT_PASSWORD) { inclusive = true }
                launchSingleTop = true
            }
            authActions.consumePasswordResetCompleted()
        }

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                if (demoMode) {
                    DemoBanner()
                }
            },
            bottomBar = {
                if (showTabs) {
                    NavigationBar {
                        mainTabs.forEach { tab ->
                            NavigationBarItem(
                                selected = currentRoute == tab.route,
                                onClick = {
                                    if (currentRoute != tab.route) openRoot(tab.route)
                                },
                                icon = {
                                    Icon(
                                        imageVector = tab.icon,
                                        contentDescription = null,
                                        modifier = Modifier.size(24.dp),
                                    )
                                },
                                label = { Text(tab.label) },
                            )
                        }
                    }
                }
            },
        ) { padding ->
            NavHost(
                navController = navController,
                startDestination = initialRoute,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                composable(GuardrailRoutes.AUTH_LOADING) {
                    AuthLoadingScreen()
                }
                composable(GuardrailRoutes.AUTH_RESTORE_UNAVAILABLE) {
                    AuthRestoreUnavailableScreen(
                        onRetry = authActions::restore,
                        onSignOut = authActions::logout,
                    )
                }
                composable(GuardrailRoutes.AUTH_BLOCKED) {
                    AuthBlockedScreen()
                }
                composable(GuardrailRoutes.WELCOME) {
                    WelcomeScreen(
                        onCreateAccount = { navController.navigate(GuardrailRoutes.CREATE_ACCOUNT) },
                        onSignIn = {
                            authActions.clearSignedOutNotice()
                            navController.navigate(GuardrailRoutes.signIn())
                        },
                        onPrivacy = { navController.navigate(GuardrailRoutes.PRIVACY) },
                        notice = authState.signedOutNotice,
                    )
                }
                composable(GuardrailRoutes.CREATE_ACCOUNT) {
                    CreateAccountScreen(
                        onBack = { navController.popBackStack() },
                        onRegister = authActions::register,
                        onSignIn = { navController.navigate(GuardrailRoutes.signIn()) },
                        submitting = authState.registration == AuthFormState.Submitting,
                        formError = (authState.registration as? AuthFormState.Failed)?.message,
                    )
                }
                composable(
                    route = GuardrailRoutes.SIGN_IN,
                    arguments = listOf(
                        navArgument("notice") {
                            type = NavType.StringType
                            defaultValue = null
                            nullable = true
                        },
                        navArgument("email") {
                            type = NavType.StringType
                            defaultValue = null
                            nullable = true
                        },
                    ),
                ) { entry ->
                    SignInScreen(
                        onBack = { navController.popBackStack() },
                        onSignIn = authActions::signIn,
                        onCreateAccount = { navController.navigate(GuardrailRoutes.CREATE_ACCOUNT) },
                        onForgotPassword = { typed ->
                            authActions.clearLoginError()
                            authActions.restartPasswordReset()
                            navController.navigate(GuardrailRoutes.forgotPassword(typed))
                        },
                        initialEmail = entry.arguments?.getString("email").orEmpty(),
                        notice = entry.arguments?.getString("notice"),
                        submitting = authState.login == AuthFormState.Submitting,
                        formError = (authState.login as? AuthFormState.Failed)?.message,
                    )
                }
                composable(
                    route = GuardrailRoutes.FORGOT_PASSWORD,
                    arguments = listOf(
                        navArgument("email") {
                            type = NavType.StringType
                            defaultValue = null
                            nullable = true
                        },
                    ),
                ) { entry ->
                    ForgotPasswordScreen(
                        onBack = {
                            authActions.restartPasswordReset()
                            navController.popBackStack()
                        },
                        onRequestCode = authActions::requestPasswordReset,
                        onSetPassword = authActions::confirmPasswordReset,
                        onUseDifferentEmail = authActions::restartPasswordReset,
                        initialEmail = entry.arguments?.getString("email").orEmpty(),
                        codeSentTo = authState.passwordReset.codeSentTo,
                        submitting = authState.passwordReset.submitting,
                        formError = authState.passwordReset.error,
                    )
                }
                composable(GuardrailRoutes.SESSION_INTERRUPTED) {
                    SessionInterruptedScreen(
                        kind = when (val session = authState.session) {
                            is AuthSessionState.Interrupted -> when (session.reason) {
                                com.guardrail.core.data.SessionEndReason.EXPIRED_OR_REVOKED ->
                                    SessionInterruptedKind.EXPIRED_OR_REVOKED
                                com.guardrail.core.data.SessionEndReason.REUSE_DETECTED ->
                                    SessionInterruptedKind.REUSE_DETECTED
                                com.guardrail.core.data.SessionEndReason.ACCOUNT_DISABLED ->
                                    SessionInterruptedKind.ACCOUNT_DISABLED
                                com.guardrail.core.data.SessionEndReason.STORAGE_INVALIDATED ->
                                    SessionInterruptedKind.STORAGE_INVALIDATED
                            }
                            else -> SessionInterruptedKind.EXPIRED_OR_REVOKED
                        },
                        onSignInAgain = authActions::continueToSignIn,
                        onWelcome = authActions::returnToWelcome,
                    )
                }
                composable(GuardrailRoutes.ONBOARDING) {
                    WhatGuardrailDoesScreen(
                        onContinue = {
                            val next = if (deviceState.enrollment is DeviceEnrollmentState.Enrolled) {
                                GuardrailRoutes.SETTING_UP
                            } else {
                                GuardrailRoutes.NAME_DEVICE
                            }
                            navController.navigate(next)
                        },
                        onSignOut = authActions::logout,
                    )
                }
                composable(GuardrailRoutes.NAME_DEVICE) {
                    NameDeviceScreen(
                        onBack = { navController.popBackStack() },
                        onContinue = { name ->
                            actions.setDeviceName(name)
                            deviceActions.enroll(name)
                            navController.navigate(GuardrailRoutes.SETTING_UP)
                        },
                    )
                }
                composable(GuardrailRoutes.ENABLE_PROTECTION) {
                    EnableProtectionScreen(
                        status = vpnStatus,
                        notificationPermissionDenied = notificationPermissionDenied,
                        onBack = { navController.popBackStack() },
                        onContinue = {
                            onRequestVpnPermission()
                            navController.navigate(GuardrailRoutes.SETUP_RESULT) {
                                popUpTo(GuardrailRoutes.ENABLE_PROTECTION) { inclusive = true }
                            }
                        },
                        onNotNow = {
                            vpnActions.stopProtection()
                            navController.navigate(GuardrailRoutes.SETUP_RESULT_DECLINED) {
                                popUpTo(GuardrailRoutes.ENABLE_PROTECTION) { inclusive = true }
                            }
                        },
                    )
                }
                composable(GuardrailRoutes.SETTING_UP) {
                    var resetRequested by rememberSaveable { mutableStateOf(false) }
                    LaunchedEffect(deviceState.enrollment) {
                        if (resetRequested && deviceState.enrollment is DeviceEnrollmentState.NotEnrolled) {
                            resetRequested = false
                            navController.navigate(GuardrailRoutes.NAME_DEVICE) {
                                popUpTo(GuardrailRoutes.SETTING_UP) { inclusive = true }
                            }
                        }
                    }
                    val enrollment = deviceState.enrollment
                    DeviceEnrollmentScreen(
                        status = enrollment.toSetupStatus(),
                        deviceName = (enrollment as? DeviceEnrollmentState.Enrolled)?.device?.deviceName,
                        message = deviceState.notice
                            ?: (enrollment as? DeviceEnrollmentState.Failed)?.failure?.let(::deviceFailureText),
                        busy = deviceState.actionInProgress,
                        onContinue = {
                            actions.completeSetup()
                            navController.navigate(GuardrailRoutes.ENABLE_PROTECTION)
                        },
                        onRetry = deviceActions::retryEnrollment,
                        onBack = { navController.popBackStack() },
                        onReset = {
                            if (deviceState.enrollment is DeviceEnrollmentState.NotEnrolled) {
                                navController.navigate(GuardrailRoutes.NAME_DEVICE) {
                                    popUpTo(GuardrailRoutes.SETTING_UP) { inclusive = true }
                                }
                            } else {
                                resetRequested = true
                                deviceActions.reenroll()
                            }
                        },
                    )
                }
                composable(GuardrailRoutes.SETUP_RESULT) {
                    SetupResultScreen(
                        snapshot = snapshot.protection,
                        notificationPermissionDenied = notificationPermissionDenied,
                        onContinue = {
                            actions.finishOnboarding()
                            navController.navigate(GuardrailRoutes.INVITE_ONBOARDING) {
                                popUpTo(navController.graph.id) { inclusive = true }
                            }
                        },
                        onReview = { navController.navigate(GuardrailRoutes.PROTECTION_DETAILS) },
                        onStateGuide = { navController.navigate(GuardrailRoutes.STATE_GUIDE) },
                        onRetry = {
                            navController.navigate(GuardrailRoutes.ENABLE_PROTECTION) {
                                popUpTo(GuardrailRoutes.SETUP_RESULT) { inclusive = true }
                            }
                        },
                        onCheckAgain = vpnActions::checkProtection,
                    )
                }
                composable(GuardrailRoutes.SETUP_RESULT_DECLINED) {
                    SetupResultScreen(
                        snapshot = null,
                        stateOverride = com.guardrail.core.model.ProtectionState.DISABLED,
                        notificationPermissionDenied = notificationPermissionDenied,
                        onContinue = {
                            actions.finishOnboarding()
                            navController.navigate(GuardrailRoutes.INVITE_ONBOARDING) {
                                popUpTo(navController.graph.id) { inclusive = true }
                            }
                        },
                        onReview = { navController.navigate(GuardrailRoutes.PROTECTION_DETAILS) },
                        onStateGuide = { navController.navigate(GuardrailRoutes.STATE_GUIDE) },
                        onRetry = {
                            navController.navigate(GuardrailRoutes.ENABLE_PROTECTION) {
                                popUpTo(GuardrailRoutes.SETUP_RESULT_DECLINED) { inclusive = true }
                            }
                        },
                        onCheckAgain = vpnActions::checkProtection,
                    )
                }
                composable(GuardrailRoutes.INVITE_ONBOARDING) {
                    InviteSomeoneScreen(
                        onInvite = { navController.navigate(GuardrailRoutes.INVITE_CONTACT_ONBOARDING) },
                        onSkip = { finishSetupAndOpenHome() },
                    )
                }
                composable(GuardrailRoutes.INVITE_CONTACT_ONBOARDING) {
                    InviteContactScreen(
                        onBack = { navController.popBackStack() },
                        onSubmit = actions::inviteContact,
                        onDone = { finishSetupAndOpenHome() },
                    )
                }
                composable(GuardrailRoutes.HOME) {
                    HomeScreen(
                        snapshot = snapshot,
                        onSelectDevice = { navController.navigate(GuardrailRoutes.DEVICE_SELECTOR) },
                        onViewDetails = { navController.navigate(GuardrailRoutes.PROTECTION_DETAILS) },
                        onEnableProtection = { navController.navigate(GuardrailRoutes.ENABLE_PROTECTION) },
                        onCheckAgain = vpnActions::checkProtection,
                        onManageContacts = { openRoot(GuardrailRoutes.CONTACTS) },
                        onInviteContact = { navController.navigate(GuardrailRoutes.INVITE_CONTACT) },
                        onOpenActivity = { openRoot(GuardrailRoutes.ACTIVITY) },
                        onOpenPreferences = { navController.navigate(GuardrailRoutes.ALERT_PREFERENCES) },
                    )
                }
                composable(GuardrailRoutes.PROTECTION_DETAILS) {
                    ProtectionDetailsScreen(
                        snapshot = snapshot,
                        onBack = { navController.popBackStack() },
                        onCheckAgain = vpnActions::checkProtection,
                        onStopProtection = vpnActions::stopProtection,
                        onEnableProtection = { navController.navigate(GuardrailRoutes.ENABLE_PROTECTION) },
                        onStateGuide = { navController.navigate(GuardrailRoutes.STATE_GUIDE) },
                    )
                }
                composable(GuardrailRoutes.DEVICE_SELECTOR) {
                    DeviceSelectorScreen(
                        devices = snapshot.devices,
                        selectedDeviceId = snapshot.selectedDeviceId,
                        onBack = { navController.popBackStack() },
                        onSelect = { id ->
                            actions.selectDevice(id)
                            navController.popBackStack()
                        },
                        onManageDevices = { navController.navigate(GuardrailRoutes.DEVICES) },
                    )
                }
                composable(GuardrailRoutes.STATE_GUIDE) {
                    StateGuideScreen(onBack = { navController.popBackStack() })
                }
                composable(GuardrailRoutes.ACTIVITY) {
                    ActivityScreen(
                        deliveries = snapshot.alertDeliveries,
                        contacts = snapshot.contacts,
                        onOpenInfo = { navController.navigate(GuardrailRoutes.ALERT_TYPES) },
                    )
                }
                composable(GuardrailRoutes.ALERT_TYPES) {
                    AlertTypesScreen(onBack = { navController.popBackStack() })
                }
                composable(GuardrailRoutes.CONTACTS) {
                    ContactsScreen(
                        contacts = snapshot.contacts,
                        onInvite = { navController.navigate(GuardrailRoutes.INVITE_CONTACT) },
                        onContact = { id -> navController.navigate(GuardrailRoutes.contactDetail(id)) },
                    )
                }
                composable(GuardrailRoutes.INVITE_CONTACT) {
                    InviteContactScreen(
                        onBack = { navController.popBackStack() },
                        onSubmit = actions::inviteContact,
                        onDone = { navController.popBackStack() },
                    )
                }
                composable(
                    route = GuardrailRoutes.CONTACT_DETAIL,
                    arguments = listOf(navArgument("contactId") { type = NavType.StringType }),
                ) { entry ->
                    val id = entry.arguments?.getString("contactId")
                    ContactDetailScreen(
                        contact = snapshot.contacts.firstOrNull { it.id == id },
                        deliveries = snapshot.alertDeliveries,
                        onBack = { navController.popBackStack() },
                        onEditPermissions = { navController.navigate(GuardrailRoutes.ALERT_PREFERENCES) },
                        onSuspend = {
                            id?.let(actions::suspendContact)
                            navController.popBackStack()
                        },
                        onRemove = {
                            id?.let(actions::removeContact)
                            navController.popBackStack()
                        },
                    )
                }
                composable(GuardrailRoutes.ALERT_PREFERENCES) {
                    AlertPreferencesScreen(
                        contacts = snapshot.contacts,
                        preferences = snapshot.preferences,
                        onBack = { navController.popBackStack() },
                        onPause = actions::setPaused,
                        onPermission = actions::setPermission,
                    )
                }
                composable(GuardrailRoutes.SETTINGS) {
                    SettingsScreen(
                        snapshot = snapshot,
                        deviceCount = if (deviceState.devicesLoaded) {
                            deviceState.devices.count { it.status == com.guardrail.core.model.DeviceStatus.ACTIVE }
                        } else {
                            null
                        },
                        onDevices = {
                            deviceActions.refreshDevices()
                            navController.navigate(GuardrailRoutes.DEVICES)
                        },
                        onContacts = { openRoot(GuardrailRoutes.CONTACTS) },
                        onPreferences = { navController.navigate(GuardrailRoutes.ALERT_PREFERENCES) },
                        onPrivacy = { navController.navigate(GuardrailRoutes.PRIVACY) },
                        onAccount = { navController.navigate(GuardrailRoutes.ACCOUNT) },
                        onSignOut = authActions::logout,
                    )
                }
                composable(GuardrailRoutes.PRIVACY) {
                    PrivacyScreen(onBack = { navController.popBackStack() })
                }
                composable(GuardrailRoutes.ACCOUNT) {
                    AccountScreen(
                        email = (authState.session as? AuthSessionState.SignedIn)?.email,
                        onBack = { navController.popBackStack() },
                        onSignOut = authActions::logout,
                        onDeleteAccount = authActions::deleteAccount,
                        deleting = authState.accountDeletion.submitting,
                        deleteError = authState.accountDeletion.error,
                        onDismissDeleteError = authActions::clearAccountDeletionError,
                    )
                }
                composable(GuardrailRoutes.DEVICES) {
                    LaunchedEffect(Unit) { deviceActions.refreshDevices() }
                    var resetRequested by rememberSaveable { mutableStateOf(false) }
                    LaunchedEffect(deviceState.enrollment) {
                        if (resetRequested && deviceState.enrollment is DeviceEnrollmentState.NotEnrolled) {
                            resetRequested = false
                            navController.navigate(GuardrailRoutes.NAME_DEVICE) {
                                popUpTo(GuardrailRoutes.DEVICES) { inclusive = true }
                            }
                        }
                    }
                    DevicesScreen(
                        devices = deviceState.devices,
                        onBack = { navController.popBackStack() },
                        onDevice = { id ->
                            deviceActions.loadDevice(id)
                            navController.navigate(GuardrailRoutes.deviceDetail(id))
                        },
                        onAddDevice = { navController.navigate(GuardrailRoutes.ADD_DEVICE) },
                        loading = deviceState.devicesLoading,
                        error = deviceState.devicesError,
                        onRetry = deviceActions::refreshDevices,
                        canResetIdentity = deviceState.enrollment is DeviceEnrollmentState.Enrolled ||
                            deviceState.enrollment is DeviceEnrollmentState.KeyInvalidated ||
                            deviceState.enrollment is DeviceEnrollmentState.Revoked,
                        onResetIdentity = {
                            resetRequested = true
                            deviceActions.reenroll()
                        },
                    )
                }
                composable(
                    route = GuardrailRoutes.DEVICE_DETAIL,
                    arguments = listOf(navArgument("deviceId") { type = NavType.StringType }),
                ) { entry ->
                    val id = entry.arguments?.getString("deviceId")
                    LaunchedEffect(id) { id?.let(deviceActions::loadDevice) }
                    DeviceDetailScreen(
                        device = deviceState.detail?.takeIf { it.id == id }
                            ?: deviceState.devices.firstOrNull { it.id == id },
                        onBack = { navController.popBackStack() },
                        onRemove = { deviceId ->
                            deviceActions.revokeDevice(deviceId)
                            navController.popBackStack()
                        },
                        loading = deviceState.detailLoading,
                        error = deviceState.detailError,
                        onRetry = { id?.let(deviceActions::loadDevice) },
                    )
                }
                composable(GuardrailRoutes.ADD_DEVICE) {
                    AddDeviceScreen(onBack = { navController.popBackStack() })
                }
            }
        }
    }
}

private fun DeviceEnrollmentState.toSetupStatus(): DeviceSetupStatus = when (this) {
    DeviceEnrollmentState.Restoring,
    DeviceEnrollmentState.Enrolling,
    -> DeviceSetupStatus.Working
    DeviceEnrollmentState.NotEnrolled -> DeviceSetupStatus.NotStarted
    is DeviceEnrollmentState.Enrolled -> DeviceSetupStatus.Enrolled
    DeviceEnrollmentState.Uncertain -> DeviceSetupStatus.Uncertain
    is DeviceEnrollmentState.Failed -> DeviceSetupStatus.Failed
    DeviceEnrollmentState.KeyInvalidated -> DeviceSetupStatus.KeyInvalidated
    is DeviceEnrollmentState.Revoked -> DeviceSetupStatus.Revoked
}

@Composable
private fun ProductionBuildGate() {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                Icons.Filled.Warning,
                contentDescription = null,
                tint = GuardrailColors.Warning700,
                modifier = Modifier.size(32.dp),
            )
            Text(
                "Production build · backend not configured",
                modifier = Modifier.padding(top = 16.dp),
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                "Development fixtures are disabled in the production flavor. This build has no production API transport or enforcement configuration, so it does not show a device or protection state.",
                modifier = Modifier.padding(top = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Use the development flavor for the labelled M4 DNS-only preview.",
                modifier = Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DemoBanner() {
    Surface(
        color = GuardrailColors.Warning50,
        contentColor = GuardrailColors.Warning700,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.Warning,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Column(modifier = Modifier.padding(start = 8.dp)) {
                Text(
                    "Development build · sample account data",
                    style = MaterialTheme.typography.labelMedium,
                )
                Text(
                    "DNS-only pass-through · no content filtering policy",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

private fun startRouteFor(session: AuthSessionState): String = when (session) {
    AuthSessionState.Restoring -> GuardrailRoutes.AUTH_LOADING
    AuthSessionState.SignedOut -> GuardrailRoutes.WELCOME
    is AuthSessionState.SignedIn -> GuardrailRoutes.ONBOARDING
    is AuthSessionState.Interrupted -> GuardrailRoutes.SESSION_INTERRUPTED
    is AuthSessionState.RestoreUnavailable -> GuardrailRoutes.AUTH_RESTORE_UNAVAILABLE
    AuthSessionState.Blocked -> GuardrailRoutes.AUTH_BLOCKED
}
