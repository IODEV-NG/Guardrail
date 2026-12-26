package com.guardrail.feature.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.guardrail.core.designsystem.BannerTone
import com.guardrail.core.designsystem.GuardrailBanner
import com.guardrail.core.designsystem.GuardrailColors
import com.guardrail.core.designsystem.GuardrailPasswordField
import com.guardrail.core.designsystem.GuardrailPrimaryButton
import com.guardrail.core.designsystem.GuardrailScreen
import com.guardrail.core.designsystem.GuardrailSecondaryButton
import com.guardrail.core.designsystem.GuardrailTextButton
import com.guardrail.core.designsystem.GuardrailTextField
import com.guardrail.core.designsystem.StateIcon
import com.guardrail.core.designsystem.protectionLabel
import com.guardrail.core.model.ProtectionState

@Composable
fun WelcomeScreen(
    onCreateAccount: () -> Unit,
    onSignIn: () -> Unit,
    onPrivacy: () -> Unit,
    notice: String? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (notice != null) {
            GuardrailBanner(
                title = "Signed out",
                body = notice,
                tone = if (notice.contains("may remain valid")) BannerTone.Warning else BannerTone.Info,
            )
        }
        Spacer(Modifier.height(12.dp))
        StateIcon(
            state = ProtectionState.PROTECTED,
            color = GuardrailColors.Blue600,
            size = 52.dp,
        )
        Text(
            text = "GUARDRAIL",
            style = MaterialTheme.typography.labelSmall,
            color = GuardrailColors.Blue700,
        )
        Text(
            text = "Protection without judgment.",
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.displayLarge,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = "Guardrail helps block known adult websites and supported DNS-based destinations on this phone. It can’t filter every app, network, downloaded file, or image inside an app. It can also let someone you trust know when protection needs attention.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ValueRow(Icons.Filled.Check, "Works on this device", "Local filtering, not a remote content feed.")
            ValueRow(Icons.Filled.Lock, "No browsing history", "Guardrail never collects domains, URLs, or page content.")
            ValueRow(Icons.Filled.Person, "You stay in control", "Turn protection off, remove contacts, or sign out.")
        }
        Spacer(Modifier.height(8.dp))
        GuardrailPrimaryButton(text = "Create account", onClick = onCreateAccount)
        GuardrailSecondaryButton(text = "Sign in", onClick = onSignIn)
        GuardrailTextButton(
            text = "Privacy at Guardrail",
            onClick = onPrivacy,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Text(
            text = "Protected means supported local filtering was verified at the last check — not that every app or page is safe.",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ValueRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    body: String,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = GuardrailColors.Blue600,
            modifier = Modifier.size(24.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun CreateAccountScreen(
    onBack: () -> Unit,
    onRegister: (String, String) -> Unit,
    onSignIn: () -> Unit,
    submitting: Boolean = false,
    formError: String? = null,
    modifier: Modifier = Modifier,
) {
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    GuardrailScreen(
        title = "Create account",
        onBack = onBack,
        modifier = modifier,
    ) {
        if (formError != null) {
            GuardrailBanner(title = formError, tone = BannerTone.Error)
            Spacer(Modifier.height(16.dp))
        }
        Text(
            "One account keeps your devices and trusted contacts together.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        GuardrailTextField(
            value = email,
            onValueChange = { email = it; error = null },
            label = "Email",
            helper = "We use this for sign-in and account notices.",
            error = error,
        )
        Spacer(Modifier.height(12.dp))
        GuardrailPasswordField(
            value = password,
            onValueChange = { password = it; error = null },
            helper = "Use a password you don’t reuse.",
        )
        Spacer(Modifier.height(20.dp))
        GuardrailPrimaryButton(
            text = if (submitting) "Creating account…" else "Create account",
            enabled = email.isNotBlank() && password.isNotBlank(),
            loading = submitting,
            onClick = {
                if (!email.contains("@")) {
                    error = "Enter a valid email."
                } else {
                    onRegister(email.trim(), password)
                }
            },
        )
        GuardrailTextButton(
            text = "I already have an account",
            onClick = onSignIn,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Text(
            "We use your email for sign-in and account notices. It is not shown to your trusted contacts unless you invite them.",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun SignInScreen(
    onBack: () -> Unit,
    onSignIn: (String, String) -> Unit,
    onCreateAccount: () -> Unit,
    onForgotPassword: (String) -> Unit = {},
    initialEmail: String = "",
    notice: String? = null,
    submitting: Boolean = false,
    formError: String? = null,
    modifier: Modifier = Modifier,
) {
    var email by rememberSaveable { mutableStateOf(initialEmail) }
    var password by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    GuardrailScreen(
        title = "Welcome back",
        onBack = onBack,
        modifier = modifier,
    ) {
        if (notice != null) {
            GuardrailBanner(title = notice)
            Spacer(Modifier.height(16.dp))
        }
        if (formError != null) {
            GuardrailBanner(title = formError, tone = BannerTone.Error)
            Spacer(Modifier.height(16.dp))
        }
        Text(
            "Sign in to continue to this phone’s protection.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        GuardrailTextField(
            value = email,
            onValueChange = { email = it; error = null },
            label = "Email",
            error = error,
        )
        Spacer(Modifier.height(12.dp))
        GuardrailPasswordField(
            value = password,
            onValueChange = { password = it; error = null },
        )
        Spacer(Modifier.height(20.dp))
        GuardrailPrimaryButton(
            text = if (submitting) "Signing in…" else "Sign in",
            enabled = email.isNotBlank() && password.isNotBlank(),
            loading = submitting,
            onClick = {
                if (!email.contains("@")) {
                    error = "Enter a valid email."
                } else {
                    onSignIn(email.trim(), password)
                }
            },
        )
        GuardrailTextButton(
            text = "Forgot password?",
            onClick = { onForgotPassword(email.trim()) },
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        GuardrailTextButton(
            text = "Create an account",
            onClick = onCreateAccount,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Text(
            "Guardrail will ask you to sign in again if a session is reused.",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Password reset in two steps on one screen. [codeSentTo] is null until a code
 * was requested; then the screen asks for the code and the new password. The
 * backend never says whether the address has an account, so neither does this.
 */
@Composable
fun ForgotPasswordScreen(
    onBack: () -> Unit,
    onRequestCode: (String) -> Unit,
    onSetPassword: (code: String, newPassword: String) -> Unit,
    onUseDifferentEmail: () -> Unit,
    initialEmail: String = "",
    codeSentTo: String? = null,
    submitting: Boolean = false,
    formError: String? = null,
    modifier: Modifier = Modifier,
) {
    var email by rememberSaveable { mutableStateOf(initialEmail) }
    var code by rememberSaveable { mutableStateOf("") }
    var newPassword by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    GuardrailScreen(
        title = "Reset password",
        onBack = onBack,
        modifier = modifier,
    ) {
        if (formError != null) {
            GuardrailBanner(title = formError, tone = BannerTone.Error)
            Spacer(Modifier.height(16.dp))
        }
        if (codeSentTo == null) {
            Text(
                "Enter the email you sign in with. If it has a Guardrail account, we’ll email it an 8-digit code.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))
            GuardrailTextField(
                value = email,
                onValueChange = { email = it; error = null },
                label = "Email",
                error = error,
            )
            Spacer(Modifier.height(20.dp))
            GuardrailPrimaryButton(
                text = if (submitting) "Sending code…" else "Send code",
                enabled = email.isNotBlank(),
                loading = submitting,
                onClick = {
                    if (!email.contains("@")) {
                        error = "Enter a valid email."
                    } else {
                        onRequestCode(email.trim())
                    }
                },
            )
        } else {
            Text(
                "If $codeSentTo has a Guardrail account, a code is on its way. It works once and expires in 30 minutes.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))
            GuardrailTextField(
                value = code,
                onValueChange = { value ->
                    code = value.filter { it.isDigit() || it == ' ' || it == '-' }.take(12)
                    error = null
                },
                label = "8-digit code",
                error = error,
            )
            Spacer(Modifier.height(12.dp))
            GuardrailPasswordField(
                value = newPassword,
                onValueChange = { newPassword = it; error = null },
                label = "New password",
                helper = "At least 12 characters. Changing it signs you out everywhere.",
            )
            Spacer(Modifier.height(20.dp))
            GuardrailPrimaryButton(
                text = if (submitting) "Saving…" else "Set new password",
                enabled = code.isNotBlank() && newPassword.isNotBlank(),
                loading = submitting,
                onClick = {
                    val digits = code.filter { it.isDigit() }
                    if (digits.length != 8) {
                        error = "Enter the 8 digits from the email."
                    } else {
                        onSetPassword(digits, newPassword)
                    }
                },
            )
            GuardrailTextButton(
                text = "Send a new code",
                onClick = { onRequestCode(codeSentTo) },
                enabled = !submitting,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            GuardrailTextButton(
                text = "Use a different email",
                onClick = {
                    code = ""
                    newPassword = ""
                    onUseDifferentEmail()
                },
                enabled = !submitting,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            Text(
                "No email? Check spam, then send a new code. Only the newest code works.",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

enum class SessionInterruptedKind {
    EXPIRED_OR_REVOKED,
    REUSE_DETECTED,
    ACCOUNT_DISABLED,
    STORAGE_INVALIDATED,
}

@Composable
fun AuthLoadingScreen(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        StateIcon(
            state = ProtectionState.PROTECTED,
            color = GuardrailColors.Blue600,
            size = 52.dp,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = "GUARDRAIL",
            style = MaterialTheme.typography.labelSmall,
            color = GuardrailColors.Blue700,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Checking this phone’s session…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun AuthBlockedScreen(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        StateIcon(
            state = ProtectionState.UNVERIFIED,
            color = GuardrailColors.Warning700,
            size = 56.dp,
        )
        Spacer(Modifier.height(20.dp))
        Text(
            text = "Restart Guardrail to continue.",
            style = MaterialTheme.typography.headlineLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "Guardrail could not clear the saved session safely. Continuing with a session that may still exist on this phone would be unsafe.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun AuthRestoreUnavailableScreen(
    onRetry: () -> Unit,
    onSignOut: () -> Unit,
    retrying: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(MaterialTheme.colorScheme.background, GuardrailColors.Blue50),
                ),
            )
            .padding(24.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        StateIcon(
            state = ProtectionState.UNVERIFIED,
            color = GuardrailColors.Blue600,
            size = 56.dp,
        )
        Spacer(Modifier.height(20.dp))
        Text(
            text = "Couldn’t reach Guardrail.",
            style = MaterialTheme.typography.headlineLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "This phone still has a saved session, but it could not be checked right now. Check your connection and try again.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        GuardrailPrimaryButton(
            text = "Try again",
            onClick = onRetry,
            loading = retrying,
        )
        GuardrailTextButton(text = "Sign out on this device", onClick = onSignOut)
    }
}

@Composable
fun SessionInterruptedScreen(
    kind: SessionInterruptedKind,
    onSignInAgain: () -> Unit,
    onWelcome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val disabledAccount = kind == SessionInterruptedKind.ACCOUNT_DISABLED
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(MaterialTheme.colorScheme.background, GuardrailColors.Blue50),
                ),
            )
            .padding(24.dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        StateIcon(
            state = ProtectionState.UNVERIFIED,
            color = GuardrailColors.Blue600,
            size = 56.dp,
        )
        Spacer(Modifier.height(20.dp))
        Text(
            text = if (disabledAccount) "This account is unavailable." else "Please sign in again.",
            style = MaterialTheme.typography.headlineLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = when (kind) {
                SessionInterruptedKind.ACCOUNT_DISABLED ->
                    "This account can’t be used right now. For your privacy, Guardrail can’t share more detail here."
                SessionInterruptedKind.REUSE_DETECTED ->
                    "This session ended because its credentials were used somewhere else. Sign in again to continue."
                SessionInterruptedKind.STORAGE_INVALIDATED ->
                    "Guardrail can’t read the saved session securely on this phone. Sign in again to create a new session."
                SessionInterruptedKind.EXPIRED_OR_REVOKED ->
                    "Your session expired or was revoked. Sign in again to continue."
            },
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        if (disabledAccount) {
            GuardrailPrimaryButton(text = "Back to welcome", onClick = onWelcome)
        } else {
            GuardrailPrimaryButton(text = "Sign in again", onClick = onSignInAgain)
            GuardrailTextButton(text = "Back to welcome", onClick = onWelcome)
        }
    }
}
