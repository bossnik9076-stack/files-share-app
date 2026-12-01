package com.example

import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.authStateFlow
import com.example.auth.signOutUser
import com.example.data.UiState
import com.example.data.VaultRepository
import com.example.ui.AuthScreen
import com.example.ui.TwoStepSetupScreen
import com.example.ui.TwoStepVerifyScreen
import com.example.ui.VaultHomeScreen
import com.example.ui.theme.SyncVaultTheme
import com.example.viewmodel.VaultViewModel
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { enableEdgeToEdge() }
        setContent {
            SyncVaultTheme {
                AppContent()
            }
        }
    }
}

internal fun ensureFirebaseInitialized(context: Context): Boolean {
    if (runCatching { FirebaseApp.getApps(context).isNotEmpty() }.getOrDefault(false)) {
        return true
    }
    return runCatching { FirebaseApp.initializeApp(context) != null }.getOrDefault(false)
}

@Composable
fun AppContent(firebaseReadyOverride: Boolean? = null) {
    val context = LocalContext.current
    val firebaseReady = remember(context, firebaseReadyOverride) {
        firebaseReadyOverride ?: ensureFirebaseInitialized(context)
    }
    val auth = remember(firebaseReady) {
        if (firebaseReady) runCatching { Firebase.auth }.getOrNull() else null
    }

    if (auth == null) {
        FirebaseSetupRequiredScreen()
        return
    }

    val currentUser by auth.authStateFlow()
        .collectAsStateWithLifecycle(initialValue = auth.currentUser)

    val user = currentUser
    if (user == null) {
        AuthScreen(onAuthSuccess = {})
    } else {
        key(user.uid) {
            AuthenticatedVaultFlow(user = user)
        }
    }
}

@Composable
private fun FirebaseSetupRequiredScreen() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("firebase_setup_required_screen"),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.errorContainer
            ) {
                Icon(
                    imageVector = Icons.Filled.CloudOff,
                    contentDescription = "Firebase setup required",
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier
                        .padding(16.dp)
                        .size(36.dp)
                )
            }
            Text(
                text = "Firebase Config Missing in APK",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "SyncVault opened safely, but this APK was compiled without app/google-services.json, so Google Sign-In and Cloud Sync are paused.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "How to enable Google Sign-In:",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "1. Open your GitHub repository -> Settings -> Secrets and variables -> Actions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "2. Add a secret named GOOGLE_SERVICES_JSON containing your app/google-services.json file.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "3. Re-run 'Build SyncVault APK' and install the new APK (or export APK directly from AI Studio).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun AuthenticatedVaultFlow(user: FirebaseUser) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { runCatching { CredentialManager.create(context) }.getOrNull() }

    val deviceModelName = remember {
        val manufacturer = Build.MANUFACTURER.orEmpty().replaceFirstChar { it.uppercase() }
        val model = Build.MODEL.orEmpty()
        if (model.startsWith(manufacturer, ignoreCase = true)) model else "$manufacturer $model".trim()
            .ifBlank { "Android Phone" }
    }
    val stableDeviceId = remember(user.uid) {
        val raw = "phone_${Build.BOARD}_${Build.MODEL}".replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
        raw.take(64)
    }

    val viewModel: VaultViewModel = viewModel(
        key = user.uid,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                VaultViewModel(
                    repository = VaultRepository(db),
                    currentUserId = user.uid,
                    currentDeviceId = stableDeviceId,
                    currentDeviceName = deviceModelName
                )
            }
        }
    )

    // Auto-lock vault whenever returning from background if policy is enabled
    val lifecycleOwner = LocalLifecycleOwner.current
    var wasBackgrounded by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> wasBackgrounded = true
                Lifecycle.Event.ON_START -> {
                    if (wasBackgrounded) {
                        wasBackgrounded = false
                        viewModel.onAppReturnedFromBackground()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val securityConfigState by viewModel.securityConfigState.collectAsStateWithLifecycle()
    val sessionVerified by viewModel.sessionVerified.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val verificationError by viewModel.verificationError.collectAsStateWithLifecycle()
    val lockoutSeconds by viewModel.lockoutSecondsRemaining.collectAsStateWithLifecycle()

    val performSignOut: () -> Unit = {
        signOutUser(credentialManager = credentialManager, scope = scope)
    }

    when (val state = securityConfigState) {
        is UiState.Loading -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    Text(
                        text = "Verifying SyncVault Security…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        is UiState.Error -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Unable to connect to SyncVault",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.error
                    )
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(onClick = performSignOut) {
                        Text("Sign Out & Retry")
                    }
                }
            }
        }

        is UiState.Success -> {
            val config = state.data
            when {
                config == null -> {
                    TwoStepSetupScreen(
                        userEmail = user.email.orEmpty(),
                        isBusy = isBusy,
                        errorMessage = verificationError,
                        onCompleteSetup = viewModel::setupTwoStepVerification,
                        onSignOut = performSignOut
                    )
                }

                !sessionVerified -> {
                    TwoStepVerifyScreen(
                        userEmail = user.email.orEmpty(),
                        config = config,
                        isBusy = isBusy,
                        errorMessage = verificationError,
                        lockoutSeconds = lockoutSeconds,
                        onVerifyPin = { pin -> viewModel.verifySessionPin(pin, config) },
                        onVerifyTotp = { code -> viewModel.verifySessionTotp(code, config) },
                        onSignOut = performSignOut
                    )
                }

                else -> {
                    VaultHomeScreen(
                        viewModel = viewModel,
                        userEmail = user.email.orEmpty(),
                        userDisplayName = user.displayName.orEmpty(),
                        securityConfig = config,
                        onSignOut = performSignOut
                    )
                }
            }
        }
    }
}
