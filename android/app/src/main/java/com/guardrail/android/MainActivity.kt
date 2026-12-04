package com.guardrail.android

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private var notificationPermissionDenied by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        notificationPermissionDenied = isNotificationPermissionDenied()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
        )
        setContent {
            val viewModel: GuardrailViewModel = hiltViewModel()
            val authViewModel: AuthViewModel = hiltViewModel()
            val deviceViewModel: DeviceViewModel = hiltViewModel()
            val vpnViewModel: VpnViewModel = hiltViewModel()
            val snapshot by viewModel.state.collectAsStateWithLifecycle()
            val authState by authViewModel.ui.collectAsStateWithLifecycle()
            val deviceState by deviceViewModel.ui.collectAsStateWithLifecycle()
            val vpnStatus by vpnViewModel.status.collectAsStateWithLifecycle()

            val vpnLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult(),
            ) { result ->
                if (result.resultCode == Activity.RESULT_OK) {
                    vpnViewModel.startProtection()
                } else {
                    vpnViewModel.onPermissionDenied()
                }
            }

            fun requestVpnConsent() {
                val prepare = VpnService.prepare(this)
                if (prepare == null) {
                    vpnViewModel.startProtection()
                } else {
                    vpnLauncher.launch(prepare)
                }
            }

            val notificationLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) {
                notificationPermissionDenied = isNotificationPermissionDenied()
                requestVpnConsent()
            }
            val requestProtection = {
                if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    requestVpnConsent()
                }
            }

            GuardrailApp(
                snapshot = snapshot,
                actions = viewModel,
                authState = authState,
                authActions = authViewModel,
                deviceState = deviceState,
                deviceActions = deviceViewModel,
                vpnStatus = vpnStatus,
                vpnActions = vpnViewModel,
                onRequestVpnPermission = requestProtection,
                notificationPermissionDenied = notificationPermissionDenied,
                demoMode = BuildConfig.DEMO_MODE,
            )
        }
    }

    override fun onResume() {
        super.onResume()
        notificationPermissionDenied = isNotificationPermissionDenied()
    }

    private fun isNotificationPermissionDenied(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
}
