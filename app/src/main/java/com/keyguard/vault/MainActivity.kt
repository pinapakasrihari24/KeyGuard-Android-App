package com.keyguard.vault

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class MainActivity : FragmentActivity() {
    private lateinit var repository: VaultRepository
    private var backgroundTimestamp: Long = 0L
    private val autoLockSignal = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = VaultRepository(this)
        applyScreenshotProtection(repository.isScreenshotProtectionEnabled())

        setContent {
            KeyGuardVaultTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = VaultColors.NavyDeep) {
                    KeyGuardApp(
                        repository = repository,
                        activity = this,
                        autoLockTrigger = autoLockSignal.intValue,
                        onScreenshotProtectionChanged = { enabled ->
                            repository.setScreenshotProtectionEnabled(enabled)
                            applyScreenshotProtection(enabled)
                        }
                    )
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (repository.isUnlocked()) {
            backgroundTimestamp = System.currentTimeMillis()
            if (repository.getAutoLockOption() == AutoLockOption.IMMEDIATE) {
                repository.lockVault()
                autoLockSignal.intValue++
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (repository.isUnlocked() && backgroundTimestamp > 0L) {
            val elapsed = System.currentTimeMillis() - backgroundTimestamp
            val limit = repository.getAutoLockOption().millis
            if (elapsed >= limit) {
                repository.lockVault()
                autoLockSignal.intValue++
            }
        }
        backgroundTimestamp = 0L
    }

    private fun applyScreenshotProtection(enabled: Boolean) {
        if (enabled) {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}

private enum class AppStage { SPLASH, AUTH, UNLOCKED }

@Composable
fun KeyGuardApp(
    repository: VaultRepository,
    activity: FragmentActivity,
    autoLockTrigger: Int,
    onScreenshotProtectionChanged: (Boolean) -> Unit
) {
    var stage by remember { mutableStateOf(AppStage.SPLASH) }

    LaunchedEffect(Unit) {
        delay(1100L)
        stage = AppStage.AUTH
    }

    LaunchedEffect(autoLockTrigger) {
        if (autoLockTrigger > 0 && stage == AppStage.UNLOCKED) {
            stage = AppStage.AUTH
        }
    }

    AnimatedContent(
        targetState = stage,
        transitionSpec = {
            (fadeIn(tween(380)) + scaleIn(initialScale = 0.97f, animationSpec = tween(380)))
                .togetherWith(fadeOut(tween(220)))
        },
        label = "app_stage"
    ) { current ->
        when (current) {
            AppStage.SPLASH -> VaultSplashScreen()
            AppStage.AUTH -> MasterPasswordAuthScreen(
                repository = repository,
                activity = activity,
                onUnlocked = { stage = AppStage.UNLOCKED }
            )
            AppStage.UNLOCKED -> MainVaultHost(
                repository = repository,
                activity = activity,
                onLock = {
                    repository.lockVault()
                    stage = AppStage.AUTH
                },
                onScreenshotProtectionChanged = onScreenshotProtectionChanged
            )
        }
    }
}

// ==============================================================================
// AUTH SCREEN (CRYPTOOBJECT BIOMETRICS + EXPONENTIAL BACKOFF + DURESS VAULT)
// ==============================================================================
@Composable
fun MasterPasswordAuthScreen(
    repository: VaultRepository,
    activity: FragmentActivity,
    onUnlocked: () -> Unit
) {
    var isSetupMode by remember { mutableStateOf(!repository.isVaultInitialized()) }
    var masterPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isProcessing by remember { mutableStateOf(false) }
    var unlockSuccess by remember { mutableStateOf(false) }
    var lockoutRemainingSec by remember { mutableLongStateOf(repository.getLockoutRemainingMillis() / 1000L) }

    val scope = rememberCoroutineScope()
    val hasBiometrics = remember(isSetupMode) { !isSetupMode && repository.isAnyBiometricEnabled() }
    val strength = PasswordTools.evaluateStrength(masterPassword)

    LaunchedEffect(lockoutRemainingSec) {
        if (lockoutRemainingSec > 0L) {
            delay(1000L)
            lockoutRemainingSec = (repository.getLockoutRemainingMillis() + 999L) / 1000L
        }
    }

    fun triggerBiometricUnlock() {
        if (lockoutRemainingSec > 0L) return
        val executor = ContextCompat.getMainExecutor(activity)

        // 1. Prefer Hardware-Bound BiometricPrompt.CryptoObject (BIOMETRIC_STRONG)
        if (repository.isBiometricCryptoConfigured()) {
            val iv = repository.getBiometricIv()
            val cipher = iv?.let { BiometricCryptoManager.getDecryptCipher(it) }
            if (cipher != null) {
                val prompt = BiometricPrompt(
                    activity,
                    executor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            val authCipher = result.cryptoObject?.cipher ?: return
                            isProcessing = true
                            scope.launch(Dispatchers.Default) {
                                val res = repository.unlockWithBiometricCrypto(authCipher)
                                launch(Dispatchers.Main) {
                                    isProcessing = false
                                    if (res == UnlockResult.SUCCESS_PRIMARY) unlockSuccess = true
                                    else errorMessage = "Hardware biometric decrypt failed. Use Master Password."
                                }
                            }
                        }
                    }
                )
                val info = BiometricPrompt.PromptInfo.Builder()
                    .setTitle("Hardware Biometric Unlock")
                    .setSubtitle("Verify fingerprint / Class-3 biometric to release TEE key")
                    .setNegativeButtonText("Use Master Password")
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                    .build()
                prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
                return
            } else {
                errorMessage = "Biometric key invalidated (new biometric enrolled). Enter Master Password."
                return
            }
        }

        // 2. Optional Class-2 Face Unlock fallback if user explicitly enabled it
        if (repository.isLegacyWeakBiometricConfigured()) {
            val prompt = BiometricPrompt(
                activity,
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        isProcessing = true
                        scope.launch(Dispatchers.Default) {
                            val res = repository.unlockWithWeakBiometricFallback()
                            launch(Dispatchers.Main) {
                                isProcessing = false
                                if (res == UnlockResult.SUCCESS_PRIMARY) unlockSuccess = true
                                else errorMessage = "Biometric unlock failed."
                            }
                        }
                    }
                }
            )
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock KeyGuard Vault")
                .setSubtitle("Verify with Face or Fingerprint")
                .setNegativeButtonText("Use Master Password")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .build()
            prompt.authenticate(info)
        }
    }

    LaunchedEffect(unlockSuccess) {
        if (unlockSuccess) {
            delay(260L)
            onUnlocked()
        }
    }

    LaunchedEffect(hasBiometrics) {
        if (hasBiometrics && lockoutRemainingSec == 0L) {
            triggerBiometricUnlock()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF151238), VaultColors.NavyDeep, Color(0xFF050812))
                )
            )
            .systemBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(VaultColors.NavyCard.copy(alpha = 0.85f))
                    .border(1.dp, VaultColors.BorderNavy, RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                unlockSuccess -> VaultColors.EmeraldSecure
                                lockoutRemainingSec > 0L -> VaultColors.CrimsonAlert
                                else -> VaultColors.TealPrimary
                            }
                        )
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when {
                        unlockSuccess -> "VAULT DECRYPTED"
                        lockoutRemainingSec > 0L -> "LOCKED OUT • ${lockoutRemainingSec}s"
                        else -> "PBKDF2 • AES-256-GCM • v4"
                    },
                    color = VaultColors.TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.5.sp
                )
            }

            Spacer(Modifier.height(22.dp))
            AnimatedVaultDialEmblem(sizeDp = 126, isUnlocked = unlockSuccess)
            Spacer(Modifier.height(18.dp))

            Text(
                text = when {
                    unlockSuccess -> "Access Granted"
                    isSetupMode -> "Create Master Password"
                    else -> "Unlock Master Vault"
                },
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = VaultColors.TextPrimary
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (isSetupMode) {
                    "Derives your 256-bit AES-GCM vault key offline. Enable hardware biometrics in Settings."
                } else {
                    "Enter your master password or verify with hardware biometrics"
                },
                style = MaterialTheme.typography.bodySmall,
                color = VaultColors.TextSecondary
            )

            Spacer(Modifier.height(22.dp))

            OutlinedTextField(
                value = masterPassword,
                onValueChange = { masterPassword = it; errorMessage = null },
                enabled = lockoutRemainingSec == 0L && !isProcessing,
                label = { Text("Master Password") },
                singleLine = true,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility, contentDescription = "Toggle visibility")
                    }
                },
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = VaultColors.TealPrimary,
                    unfocusedBorderColor = VaultColors.BorderNavy,
                    focusedContainerColor = VaultColors.NavyCard,
                    unfocusedContainerColor = VaultColors.NavyCard
                ),
                modifier = Modifier.fillMaxWidth()
            )

            if (isSetupMode && masterPassword.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    LinearProgressIndicator(
                        progress = { strength.score },
                        color = strengthColor(strength),
                        trackColor = VaultColors.NavyCard,
                        modifier = Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(50))
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(strength.label, color = strengthColor(strength), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }

            if (isSetupMode) {
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = confirmPassword,
                    onValueChange = { confirmPassword = it; errorMessage = null },
                    label = { Text("Confirm Master Password") },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = VaultColors.PurplePrimary,
                        unfocusedBorderColor = VaultColors.BorderNavy,
                        focusedContainerColor = VaultColors.NavyCard,
                        unfocusedContainerColor = VaultColors.NavyCard
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (errorMessage != null) {
                Spacer(Modifier.height(10.dp))
                Text(errorMessage!!, color = VaultColors.CrimsonAlert, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            }

            Spacer(Modifier.height(20.dp))

            Button(
                enabled = !isProcessing && !unlockSuccess && lockoutRemainingSec == 0L,
                onClick = {
                    errorMessage = null
                    if (isSetupMode) {
                        when {
                            masterPassword.length < 8 -> errorMessage = "Use at least 8 characters for strong PBKDF2 security."
                            masterPassword != confirmPassword -> errorMessage = "Passwords do not match."
                            else -> {
                                isProcessing = true
                                scope.launch(Dispatchers.Default) {
                                    repository.createMasterVault(masterPassword)
                                    launch(Dispatchers.Main) {
                                        isProcessing = false
                                        unlockSuccess = true
                                    }
                                }
                            }
                        }
                    } else {
                        if (masterPassword.isEmpty()) {
                            errorMessage = "Enter your master password."
                        } else {
                            isProcessing = true
                            scope.launch(Dispatchers.Default) {
                                val res = repository.unlockWithMasterPassword(masterPassword)
                                launch(Dispatchers.Main) {
                                    isProcessing = false
                                    when (res) {
                                        UnlockResult.SUCCESS_PRIMARY, UnlockResult.SUCCESS_DECOY -> unlockSuccess = true
                                        UnlockResult.INVALID_PASSWORD -> {
                                            errorMessage = "Incorrect Master Password (Attempt ${repository.getFailedAttempts()})."
                                        }
                                        UnlockResult.LOCKED_OUT -> {
                                            lockoutRemainingSec = (repository.getLockoutRemainingMillis() + 999L) / 1000L
                                            errorMessage = "Too many failed attempts. Try again in ${lockoutRemainingSec}s."
                                        }
                                        UnlockResult.WIPED -> {
                                            isSetupMode = true
                                            masterPassword = ""
                                            errorMessage = "Auto-wipe triggered after repeated failed attempts."
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) {
                if (isProcessing) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color(0xFF04201E))
                    Spacer(Modifier.width(10.dp))
                    Text("Deriving AES-256 Key...", fontWeight = FontWeight.Bold)
                } else {
                    Icon(if (isSetupMode) Icons.Default.VerifiedUser else Icons.Default.LockOpen, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = when {
                            lockoutRemainingSec > 0L -> "Locked (${lockoutRemainingSec}s)"
                            isSetupMode -> "Initialize Encrypted Vault"
                            else -> "Decrypt Vault"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (hasBiometrics && lockoutRemainingSec == 0L) {
                Spacer(Modifier.height(14.dp))
                OutlinedButton(
                    onClick = { triggerBiometricUnlock() },
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, VaultColors.PurplePrimary),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Icon(Icons.Default.Fingerprint, contentDescription = null, tint = VaultColors.PurpleLight)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (repository.isBiometricCryptoConfigured()) "Hardware Biometric Unlock" else "Unlock with Biometrics",
                        color = VaultColors.PurpleLight,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

// ==============================================================================
// MAIN VAULT HOST
// ==============================================================================
private enum class VaultItemType(val label: String) {
    LOGINS("Logins"),
    CARDS("Cards"),
    NOTES("Notes"),
    IDENTITIES("Identities")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainVaultHost(
    repository: VaultRepository,
    activity: FragmentActivity,
    onLock: () -> Unit,
    onScreenshotProtectionChanged: (Boolean) -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var activeItemType by remember { mutableStateOf(VaultItemType.LOGINS) }
    var db by remember { mutableStateOf(repository.getDatabase()) }

    var editingLogin by remember { mutableStateOf<LoginCredential?>(null) }
    var showLoginDialog by remember { mutableStateOf(false) }
    var prefilledPassword by remember { mutableStateOf("") }

    var editingCard by remember { mutableStateOf<PaymentCard?>(null) }
    var showCardDialog by remember { mutableStateOf(false) }

    var editingNote by remember { mutableStateOf<SecureNote?>(null) }
    var showNoteDialog by remember { mutableStateOf(false) }

    var editingIdentity by remember { mutableStateOf<IdentityItem?>(null) }
    var showIdentityDialog by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = VaultColors.NavyDeep,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = VaultColors.NavyDeep,
                    titleContentColor = VaultColors.TextPrimary
                ),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Shield, contentDescription = null, tint = VaultColors.TealPrimary, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                text = when (selectedTab) {
                                    0 -> "KEYGUARD VAULT"
                                    1 -> "CIPHER GENERATOR"
                                    2 -> "SECURITY AUDIT"
                                    else -> "VAULT SETTINGS"
                                },
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.5.sp
                            )
                            Text("AES-256-GCM • Offline Storage", fontSize = 11.sp, color = VaultColors.PurpleLight)
                        }
                    }
                },
                actions = {
                    FilledTonalIconButton(
                        onClick = onLock,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = VaultColors.NavyCard,
                            contentColor = VaultColors.TealPrimary
                        )
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = "Lock Vault")
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(containerColor = VaultColors.NavySurface, tonalElevation = 0.dp) {
                NavigationBarItem(selected = selectedTab == 0, onClick = { selectedTab = 0 }, icon = { Icon(Icons.Default.Key, contentDescription = null) }, label = { Text("Vault") })
                NavigationBarItem(selected = selectedTab == 1, onClick = { selectedTab = 1 }, icon = { Icon(Icons.Default.AutoAwesome, contentDescription = null) }, label = { Text("Generator") })
                NavigationBarItem(selected = selectedTab == 2, onClick = { selectedTab = 2 }, icon = { Icon(Icons.Default.HealthAndSafety, contentDescription = null) }, label = { Text("Audit") })
                NavigationBarItem(selected = selectedTab == 3, onClick = { selectedTab = 3 }, icon = { Icon(Icons.Default.Settings, contentDescription = null) }, label = { Text("Settings") })
            }
        },
        floatingActionButton = {
            if (selectedTab == 0) {
                FloatingActionButton(
                    onClick = {
                        when (activeItemType) {
                            VaultItemType.LOGINS -> { editingLogin = null; prefilledPassword = ""; showLoginDialog = true }
                            VaultItemType.CARDS -> { editingCard = null; showCardDialog = true }
                            VaultItemType.NOTES -> { editingNote = null; showNoteDialog = true }
                            VaultItemType.IDENTITIES -> { editingIdentity = null; showIdentityDialog = true }
                        }
                    },
                    containerColor = VaultColors.PurplePrimary,
                    contentColor = Color.White,
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Add Vault Item")
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            when (selectedTab) {
                0 -> VaultDashboardScreen(
                    db = db,
                    repository = repository,
                    activeItemType = activeItemType,
                    onItemTypeChange = { activeItemType = it },
                    onEditLogin = { editingLogin = it; prefilledPassword = ""; showLoginDialog = true },
                    onDeleteLogin = { id -> db = repository.updateDatabase { it.copy(logins = it.logins.filterNot { e -> e.id == id }) } },
                    onToggleFavorite = { id ->
                        db = repository.updateDatabase { current ->
                            current.copy(logins = current.logins.map { if (it.id == id) it.copy(isFavorite = !it.isFavorite) else it })
                        }
                    },
                    onEditCard = { editingCard = it; showCardDialog = true },
                    onDeleteCard = { id -> db = repository.updateDatabase { it.copy(cards = it.cards.filterNot { c -> c.id == id }) } },
                    onEditNote = { editingNote = it; showNoteDialog = true },
                    onDeleteNote = { id -> db = repository.updateDatabase { it.copy(notes = it.notes.filterNot { n -> n.id == id }) } },
                    onEditIdentity = { editingIdentity = it; showIdentityDialog = true },
                    onDeleteIdentity = { id -> db = repository.updateDatabase { it.copy(identities = it.identities.filterNot { x -> x.id == id }) } }
                )
                1 -> GeneratorScreen(
                    clipboardClearSeconds = repository.getClipboardClearSeconds(),
                    onSaveToVault = { pwd ->
                        activeItemType = VaultItemType.LOGINS
                        editingLogin = null
                        prefilledPassword = pwd
                        showLoginDialog = true
                    }
                )
                2 -> SecurityAuditScreen(
                    db = db,
                    repository = repository,
                    onEditLogin = { editingLogin = it; prefilledPassword = ""; showLoginDialog = true }
                )
                else -> SettingsScreen(
                    repository = repository,
                    activity = activity,
                    onDatabaseUpdated = { db = repository.getDatabase() },
                    onScreenshotProtectionChanged = onScreenshotProtectionChanged,
                    onLockNow = onLock
                )
            }
        }
    }

    if (showLoginDialog) {
        LoginEditorDialog(
            initial = editingLogin,
            initialPassword = prefilledPassword,
            folders = db.folders,
            onDismiss = { showLoginDialog = false },
            onSave = { cred ->
                db = repository.updateDatabase { current ->
                    val list = if (editingLogin == null) current.logins + cred
                    else current.logins.map { if (it.id == cred.id) cred else it }
                    current.copy(logins = list, folders = (current.folders + cred.folder).distinct())
                }
                showLoginDialog = false
            }
        )
    }
    if (showCardDialog) {
        CardEditorDialog(initial = editingCard, onDismiss = { showCardDialog = false }) { card ->
            db = repository.updateDatabase { c ->
                val list = if (editingCard == null) c.cards + card else c.cards.map { if (it.id == card.id) card else it }
                c.copy(cards = list)
            }
            showCardDialog = false
        }
    }
    if (showNoteDialog) {
        NoteEditorDialog(initial = editingNote, onDismiss = { showNoteDialog = false }) { note ->
            db = repository.updateDatabase { c ->
                val list = if (editingNote == null) c.notes + note else c.notes.map { if (it.id == note.id) note else it }
                c.copy(notes = list)
            }
            showNoteDialog = false
        }
    }
    if (showIdentityDialog) {
        IdentityEditorDialog(initial = editingIdentity, onDismiss = { showIdentityDialog = false }) { item ->
            db = repository.updateDatabase { c ->
                val list = if (editingIdentity == null) c.identities + item else c.identities.map { if (it.id == item.id) item else it }
                c.copy(identities = list)
            }
            showIdentityDialog = false
        }
    }
}

// ==============================================================================
// VAULT DASHBOARD (WITH LIVE TOTP 2FA COUNTDOWN + CUSTOM FIELDS)
// ==============================================================================
@Composable
fun VaultDashboardScreen(
    db: VaultDatabase,
    repository: VaultRepository,
    activeItemType: VaultItemType,
    onItemTypeChange: (VaultItemType) -> Unit,
    onEditLogin: (LoginCredential) -> Unit,
    onDeleteLogin: (String) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onEditCard: (PaymentCard) -> Unit,
    onDeleteCard: (String) -> Unit,
    onEditNote: (SecureNote) -> Unit,
    onDeleteNote: (String) -> Unit,
    onEditIdentity: (IdentityItem) -> Unit,
    onDeleteIdentity: (String) -> Unit
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("All") }
    val clearSecs = repository.getClipboardClearSeconds()
    val duplicateIds = remember(db.logins) { PasswordTools.findDuplicatePasswordIds(db.logins) }

    // Shared 1-second ticker for live 2FA TOTP countdowns
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val hasAnyTotp = remember(db.logins) { db.logins.any { it.totpSecret.isNotBlank() } }
    LaunchedEffect(hasAnyTotp) {
        while (hasAnyTotp) {
            nowMillis = System.currentTimeMillis()
            delay(1000L)
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(VaultItemType.entries) { type ->
                val count = when (type) {
                    VaultItemType.LOGINS -> db.logins.size
                    VaultItemType.CARDS -> db.cards.size
                    VaultItemType.NOTES -> db.notes.size
                    VaultItemType.IDENTITIES -> db.identities.size
                }
                FilterChip(
                    selected = activeItemType == type,
                    onClick = { onItemTypeChange(type) },
                    label = { Text("${type.label} ($count)", fontWeight = FontWeight.SemiBold) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = VaultColors.PurplePrimary.copy(alpha = 0.25f),
                        selectedLabelColor = VaultColors.PurpleLight,
                        containerColor = VaultColors.NavyCard,
                        labelColor = VaultColors.TextSecondary
                    )
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Search ${activeItemType.label.lowercase()}...", color = VaultColors.TextMuted) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = VaultColors.TealPrimary) },
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = VaultColors.TealPrimary,
                unfocusedBorderColor = VaultColors.BorderNavy,
                focusedContainerColor = VaultColors.NavyCard,
                unfocusedContainerColor = VaultColors.NavyCard
            ),
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )

        if (activeItemType == VaultItemType.LOGINS) {
            Spacer(Modifier.height(8.dp))
            val filters = listOf("All", "Favorites", "2FA") + PasswordTools.CATEGORIES
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filters) { f ->
                    FilterChip(
                        selected = selectedFilter == f,
                        onClick = { selectedFilter = f },
                        label = { Text(f) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = VaultColors.TealPrimary.copy(alpha = 0.18f),
                            selectedLabelColor = VaultColors.TealPrimary,
                            containerColor = VaultColors.NavySurface,
                            labelColor = VaultColors.TextSecondary
                        )
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        when (activeItemType) {
            VaultItemType.LOGINS -> {
                val filtered = db.logins
                    .filter { entry ->
                        val matchFilter = when (selectedFilter) {
                            "All" -> true
                            "Favorites" -> entry.isFavorite || entry.isPinned
                            "2FA" -> entry.totpSecret.isNotBlank()
                            else -> entry.category.equals(selectedFilter, ignoreCase = true)
                        }
                        val matchQuery = searchQuery.isBlank() ||
                            entry.title.contains(searchQuery, true) ||
                            entry.username.contains(searchQuery, true) ||
                            entry.websiteOrApp.contains(searchQuery, true) ||
                            entry.folder.contains(searchQuery, true)
                        matchFilter && matchQuery
                    }
                    .sortedWith(compareByDescending<LoginCredential> { it.isPinned }.thenByDescending { it.isFavorite }.thenBy { it.title.lowercase() })

                if (filtered.isEmpty()) {
                    EmptyVaultPlaceholder("No saved accounts", "Tap + to seal your first encrypted login.")
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 88.dp)) {
                        items(filtered, key = { it.id }) { entry ->
                            LoginEntryCard(
                                entry = entry,
                                nowMillis = nowMillis,
                                isDuplicate = entry.id in duplicateIds,
                                onCopy = { label, value, sensitive -> copyWithAutoClear(context, label, value, sensitive, clearSecs) },
                                onToggleFavorite = { onToggleFavorite(entry.id) },
                                onEdit = { onEditLogin(entry) },
                                onDelete = { onDeleteLogin(entry.id) }
                            )
                        }
                    }
                }
            }

            VaultItemType.CARDS -> {
                val filtered = db.cards.filter { searchQuery.isBlank() || it.label.contains(searchQuery, true) || it.cardholderName.contains(searchQuery, true) }
                if (filtered.isEmpty()) EmptyVaultPlaceholder("No payment cards", "Tap + to store encrypted credit or debit cards.")
                else LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 88.dp)) {
                    items(filtered, key = { it.id }) { card ->
                        PaymentCardRow(card, { l, v -> copyWithAutoClear(context, l, v, true, clearSecs) }, { onEditCard(card) }, { onDeleteCard(card.id) })
                    }
                }
            }

            VaultItemType.NOTES -> {
                val filtered = db.notes.filter { searchQuery.isBlank() || it.title.contains(searchQuery, true) || it.content.contains(searchQuery, true) }
                if (filtered.isEmpty()) EmptyVaultPlaceholder("No secure notes", "Tap + to store encrypted recovery codes or private notes.")
                else LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 88.dp)) {
                    items(filtered, key = { it.id }) { note ->
                        Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = VaultColors.NavyCard), border = BorderStroke(1.dp, VaultColors.BorderNavy)) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(note.title, color = VaultColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                        Text(note.folder, color = VaultColors.PurpleLight, fontSize = 11.sp)
                                    }
                                    IconButton(onClick = { onEditNote(note) }) { Icon(Icons.Default.Edit, contentDescription = "Edit") }
                                    IconButton(onClick = { onDeleteNote(note.id) }) { Icon(Icons.Default.Delete, contentDescription = "Delete", tint = VaultColors.CrimsonAlert) }
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(note.content, color = VaultColors.TextSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }

            VaultItemType.IDENTITIES -> {
                val filtered = db.identities.filter { searchQuery.isBlank() || it.label.contains(searchQuery, true) || it.fullName.contains(searchQuery, true) }
                if (filtered.isEmpty()) EmptyVaultPlaceholder("No identity profiles", "Tap + to store encrypted passport, ID, or contact profiles.")
                else LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 88.dp)) {
                    items(filtered, key = { it.id }) { item ->
                        Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = VaultColors.NavyCard), border = BorderStroke(1.dp, VaultColors.BorderNavy)) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(item.label, color = VaultColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                                        Text(item.fullName, color = VaultColors.TealPrimary, fontSize = 12.sp)
                                    }
                                    if (item.idNumber.isNotBlank()) {
                                        IconButton(onClick = { copyWithAutoClear(context, "ID Number", item.idNumber, true, clearSecs) }) {
                                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy ID", tint = VaultColors.TealPrimary)
                                        }
                                    }
                                    IconButton(onClick = { onEditIdentity(item) }) { Icon(Icons.Default.Edit, contentDescription = "Edit") }
                                    IconButton(onClick = { onDeleteIdentity(item.id) }) { Icon(Icons.Default.Delete, contentDescription = "Delete", tint = VaultColors.CrimsonAlert) }
                                }
                                if (item.email.isNotBlank() || item.phone.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text("${item.email}  ${item.phone}".trim(), color = VaultColors.TextSecondary, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyVaultPlaceholder(title: String, subtitle: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Default.EnhancedEncryption, contentDescription = null, tint = VaultColors.BorderNavy, modifier = Modifier.size(54.dp))
            Spacer(Modifier.height(10.dp))
            Text(title, color = VaultColors.TextPrimary, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(subtitle, color = VaultColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun LoginEntryCard(
    entry: LoginCredential,
    nowMillis: Long,
    isDuplicate: Boolean,
    onCopy: (String, String, Boolean) -> Unit,
    onToggleFavorite: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    var showPassword by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val strength = remember(entry.password) { PasswordTools.evaluateStrength(entry.password) }
    val sColor = strengthColor(strength)
    val expired = remember(entry) { PasswordTools.isExpired(entry) }

    val totpCode = remember(entry.totpSecret, nowMillis / 30_000L) {
        if (entry.totpSecret.isNotBlank()) TotpEngine.generateCode(entry.totpSecret, nowMillis) else null
    }
    val totpRemaining = if (totpCode != null) TotpEngine.remainingSeconds(nowMillis) else 0

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = VaultColors.NavyCard),
        border = BorderStroke(1.dp, if (entry.isPinned) VaultColors.PurplePrimary else VaultColors.BorderNavy),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(VaultColors.NavyElevated)
                        .border(1.dp, sColor.copy(alpha = 0.5f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(entry.title.take(1).uppercase().ifEmpty { "K" }, color = sColor, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(entry.title, color = VaultColors.TextPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (entry.isPinned) {
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.Default.PushPin, contentDescription = "Pinned", tint = VaultColors.PurpleLight, modifier = Modifier.size(14.dp))
                        }
                    }
                    Text("${entry.username.ifBlank { "No username" }} • ${entry.category}/${entry.folder}", color = VaultColors.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onToggleFavorite, modifier = Modifier.size(34.dp)) {
                    Icon(if (entry.isFavorite) Icons.Default.Star else Icons.Default.StarBorder, contentDescription = "Favorite", tint = if (entry.isFavorite) VaultColors.AmberWarn else VaultColors.TextMuted)
                }
                IconButton(onClick = onEdit, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit", tint = VaultColors.TextSecondary)
                }
                IconButton(onClick = { confirmDelete = true }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = VaultColors.CrimsonAlert.copy(alpha = 0.85f))
                }
            }

            if (isDuplicate || expired) {
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isDuplicate) Text("REUSED PASSWORD", color = VaultColors.AmberWarn, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    if (expired) Text("EXPIRED", color = VaultColors.CrimsonAlert, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(VaultColors.NavyDeep).padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(sColor))
                Spacer(Modifier.width(10.dp))
                Text(
                    text = if (showPassword) entry.password else "•".repeat(12),
                    modifier = Modifier.weight(1f),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp,
                    color = VaultColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                IconButton(onClick = { showPassword = !showPassword }, modifier = Modifier.size(34.dp)) {
                    Icon(if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility, contentDescription = "Toggle password", tint = VaultColors.TextSecondary, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = { onCopy("Username", entry.username, false) }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Person, contentDescription = "Copy username", tint = VaultColors.TextSecondary, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = { onCopy("Password", entry.password, true) }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy password", tint = VaultColors.TealPrimary, modifier = Modifier.size(18.dp))
                }
            }

            // Built-in Offline 2FA (TOTP) Live Strip
            if (totpCode != null) {
                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(VaultColors.PurpleDeep.copy(alpha = 0.35f))
                        .border(1.dp, VaultColors.PurplePrimary.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Timer, contentDescription = null, tint = VaultColors.PurpleLight, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = TotpEngine.formatCode(totpCode),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = VaultColors.TealPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${totpRemaining}s",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (totpRemaining <= 5) VaultColors.CrimsonAlert else VaultColors.PurpleLight
                    )
                    Spacer(Modifier.width(6.dp))
                    IconButton(onClick = { onCopy("2FA Code", totpCode, true) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy 2FA Code", tint = VaultColors.TealPrimary, modifier = Modifier.size(16.dp))
                    }
                }
            }

            // Custom Fields Display
            if (entry.customFields.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                entry.customFields.forEach { cf ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                    ) {
                        Text("${cf.label}: ", color = VaultColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        Text(cf.value, color = VaultColors.TextSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconButton(onClick = { onCopy(cf.label, cf.value, true) }, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy ${cf.label}", tint = VaultColors.TextSecondary, modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            containerColor = VaultColors.NavyCard,
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete Account?") },
            text = { Text("Permanently remove '${entry.title}' from your encrypted vault?") },
            confirmButton = {
                Button(colors = ButtonDefaults.buttonColors(containerColor = VaultColors.CrimsonAlert), onClick = { confirmDelete = false; onDelete() }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun PaymentCardRow(card: PaymentCard, onCopy: (String, String) -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    var reveal by remember { mutableStateOf(false) }
    val masked = "•••• •••• •••• " + card.cardNumber.takeLast(4)
    Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = VaultColors.NavyCard), border = BorderStroke(1.dp, VaultColors.PurplePrimary.copy(alpha = 0.5f))) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(card.label, color = VaultColors.TextPrimary, fontWeight = FontWeight.Bold)
                    Text("${card.cardholderName} • ${card.network}", color = VaultColors.PurpleLight, fontSize = 12.sp)
                }
                IconButton(onClick = { reveal = !reveal }) { Icon(if (reveal) Icons.Default.VisibilityOff else Icons.Default.Visibility, contentDescription = "Reveal card") }
                IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "Edit") }
                IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "Delete", tint = VaultColors.CrimsonAlert) }
            }
            Spacer(Modifier.height(8.dp))
            Text(if (reveal) card.cardNumber else masked, fontFamily = FontFamily.Monospace, fontSize = 16.sp, color = VaultColors.TealPrimary)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("EXP: ${card.expiryMonthYear}", color = VaultColors.TextSecondary, fontSize = 12.sp)
                Text("CVV: ${if (reveal) card.cvv else "•••"}", color = VaultColors.TextSecondary, fontSize = 12.sp)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { onCopy("Card Number", card.cardNumber) }) { Text("Copy Number") }
            }
        }
    }
}

// ==============================================================================
// GENERATOR SCREEN (PASSWORD + DICEWARE PASSPHRASE MODES)
// ==============================================================================
@Composable
fun GeneratorScreen(clipboardClearSeconds: Int, onSaveToVault: (String) -> Unit) {
    val context = LocalContext.current
    var isPassphraseMode by remember { mutableStateOf(false) }

    // Random password options
    var length by remember { mutableFloatStateOf(20f) }
    var useUpper by remember { mutableStateOf(true) }
    var useLower by remember { mutableStateOf(true) }
    var useDigits by remember { mutableStateOf(true) }
    var useSymbols by remember { mutableStateOf(true) }
    var excludeAmbiguous by remember { mutableStateOf(false) }

    // Diceware passphrase options
    var wordCount by remember { mutableFloatStateOf(4f) }
    var capitalizeWords by remember { mutableStateOf(true) }
    var includeNumber by remember { mutableStateOf(true) }
    var separator by remember { mutableStateOf("-") }

    var generated by remember { mutableStateOf(PasswordTools.generatePassword(20)) }

    fun regenerate() {
        generated = if (isPassphraseMode) {
            PasswordTools.generatePassphrase(wordCount.roundToInt(), separator, capitalizeWords, includeNumber)
        } else {
            PasswordTools.generatePassword(length.roundToInt(), useUpper, useLower, useDigits, useSymbols, excludeAmbiguous)
        }
    }

    val strength = PasswordTools.evaluateStrength(generated)
    val sColor = strengthColor(strength)

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Mode Switcher
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            FilterChip(
                selected = !isPassphraseMode,
                onClick = { isPassphraseMode = false; regenerate() },
                label = { Text("Random Cipher") },
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = isPassphraseMode,
                onClick = { isPassphraseMode = true; regenerate() },
                label = { Text("Diceware Passphrase") },
                modifier = Modifier.weight(1f)
            )
        }

        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = VaultColors.NavyCard), border = BorderStroke(1.dp, VaultColors.BorderNavy)) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(if (isPassphraseMode) "GENERATED PASSPHRASE" else "GENERATED CIPHER", color = VaultColors.TextSecondary, fontSize = 10.sp, letterSpacing = 1.5.sp)
                    Text(strength.label.uppercase(), color = sColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(10.dp))
                Text(generated, fontFamily = FontFamily.Monospace, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = VaultColors.TextPrimary)
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(progress = { strength.score }, color = sColor, trackColor = VaultColors.NavyDeep, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)))
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { copyWithAutoClear(context, "Password", generated, true, clipboardClearSeconds) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy")
                    }
                    OutlinedButton(onClick = { regenerate() }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("New")
                    }
                }
                Spacer(Modifier.height(8.dp))
                FilledTonalButton(
                    onClick = { onSaveToVault(generated) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = VaultColors.PurplePrimary.copy(alpha = 0.22f), contentColor = VaultColors.PurpleLight)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Seal in Vault", fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = VaultColors.NavyCard), border = BorderStroke(1.dp, VaultColors.BorderNavy)) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!isPassphraseMode) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Length", color = VaultColors.TextPrimary, fontWeight = FontWeight.Medium)
                        Text("${length.roundToInt()} chars", color = VaultColors.TealPrimary, fontWeight = FontWeight.Bold)
                    }
                    Slider(value = length, onValueChange = { length = it; regenerate() }, valueRange = 8f..48f)
                    ToggleRow("Uppercase (A–Z)", useUpper) { useUpper = it; regenerate() }
                    ToggleRow("Lowercase (a–z)", useLower) { useLower = it; regenerate() }
                    ToggleRow("Numbers (0–9)", useDigits) { useDigits = it; regenerate() }
                    ToggleRow("Symbols (!@#\$%)", useSymbols) { useSymbols = it; regenerate() }
                    ToggleRow("Exclude Ambiguous (O, 0, I, l, 1)", excludeAmbiguous) { excludeAmbiguous = it; regenerate() }
                } else {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Word Count", color = VaultColors.TextPrimary, fontWeight = FontWeight.Medium)
                        Text("${wordCount.roundToInt()} words", color = VaultColors.TealPrimary, fontWeight = FontWeight.Bold)
                    }
                    Slider(value = wordCount, onValueChange = { wordCount = it; regenerate() }, valueRange = 3f..8f, steps = 4)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("-", "_", ".", " ").forEach { sep ->
                            FilterChip(
                                selected = separator == sep,
                                onClick = { separator = sep; regenerate() },
                                label = { Text(if (sep == " ") "Space" else sep) }
                            )
                        }
                    }
                    ToggleRow("Capitalize Words", capitalizeWords) { capitalizeWords = it; regenerate() }
                    ToggleRow("Include Number", includeNumber) { includeNumber = it; regenerate() }
                }
            }
        }
    }
}

// ==============================================================================
// SECURITY AUDIT SCREEN
// ==============================================================================
@Composable
fun SecurityAuditScreen(
    db: VaultDatabase,
    repository: VaultRepository,
    onEditLogin: (LoginCredential) -> Unit
) {
    val weakLogins = db.logins.filter { PasswordTools.evaluateStrength(it.password) == PasswordStrength.WEAK }
    val duplicateIds = PasswordTools.findDuplicatePasswordIds(db.logins)
    val duplicateLogins = db.logins.filter { it.id in duplicateIds }
    val expiredLogins = db.logins.filter { PasswordTools.isExpired(it) }
    val totpCount = db.logins.count { it.totpSecret.isNotBlank() }

    val total = db.logins.size
    val issues = weakLogins.size + duplicateLogins.size + expiredLogins.size
    val healthScore = if (total == 0) 100 else ((1f - (issues.toFloat() / (total * 2f)).coerceIn(0f, 1f)) * 100).roundToInt()

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = VaultColors.NavyCard), border = BorderStroke(1.dp, VaultColors.PurplePrimary.copy(alpha = 0.6f))) {
            Row(modifier = Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("VAULT HEALTH SCORE", color = VaultColors.TextSecondary, fontSize = 11.sp, letterSpacing = 1.5.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("$healthScore / 100", color = if (healthScore >= 80) VaultColors.TealPrimary else VaultColors.AmberWarn, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Text("${db.logins.size} Logins ($totpCount 2FA) • ${db.cards.size} Cards • ${db.notes.size} Notes", color = VaultColors.TextSecondary, fontSize = 11.sp)
                }
                Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = VaultColors.TealPrimary, modifier = Modifier.size(44.dp))
            }
        }

        AuditSectionCard("Weak Passwords (${weakLogins.size})", Icons.Default.Warning, VaultColors.CrimsonAlert, weakLogins, onEditLogin)
        AuditSectionCard("Duplicate / Reused Passwords (${duplicateLogins.size})", Icons.Default.ContentCopy, VaultColors.AmberWarn, duplicateLogins, onEditLogin)
        AuditSectionCard("Expired Passwords (${expiredLogins.size})", Icons.Default.Schedule, VaultColors.PurpleLight, expiredLogins, onEditLogin)

        Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = VaultColors.NavyCard), border = BorderStroke(1.dp, VaultColors.BorderNavy)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Active Hardening Controls (v4)", color = VaultColors.TextPrimary, fontWeight = FontWeight.Bold)
                Text("• AES-256-GCM + PBKDF2-HMAC-SHA256 (210k iterations)", color = VaultColors.TealPrimary, fontSize = 12.sp)
                Text("• Hardware TEE CryptoObject Biometrics: ${if (repository.isBiometricCryptoConfigured()) "BOUND" else "NOT SET"}", color = VaultColors.TealPrimary, fontSize = 12.sp)
                Text("• Brute-Force Lockout: ACTIVE (Auto-Wipe: ${if (repository.getAutoWipeThreshold() > 0) "${repository.getAutoWipeThreshold()} tries" else "Off"})", color = VaultColors.TealPrimary, fontSize = 12.sp)
                Text("• Duress / Decoy Vault: ${if (repository.isDuressVaultConfigured()) "ARMED" else "Not configured"}", color = VaultColors.PurpleLight, fontSize = 12.sp)
                Text("• Cloud Backup & Device Transfer: DISABLED • 100% OFFLINE", color = VaultColors.TextSecondary, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun AuditSectionCard(title: String, icon: ImageVector, tint: Color, items: List<LoginCredential>, onEdit: (LoginCredential) -> Unit) {
    Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = VaultColors.NavyCard), border = BorderStroke(1.dp, VaultColors.BorderNavy)) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(title, color = VaultColors.TextPrimary, fontWeight = FontWeight.SemiBold)
            }
            if (items.isEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text("All clear — no issues detected.", color = VaultColors.EmeraldSecure, fontSize = 12.sp)
            } else {
                Spacer(Modifier.height(8.dp))
                items.forEach { entry ->
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(entry.title, color = VaultColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text(entry.username, color = VaultColors.TextSecondary, fontSize = 11.sp)
                        }
                        TextButton(onClick = { onEdit(entry) }) { Text("Fix") }
                    }
                }
            }
        }
    }
}

// ==============================================================================
// SETTINGS SCREEN (CRYPTOOBJECT ENROLL, ROTATION, DURESS, AUTO-WIPE, CSV IMPORT, KEYFILE BACKUP)
// ==============================================================================
@Composable
fun SettingsScreen(
    repository: VaultRepository,
    activity: FragmentActivity,
    onDatabaseUpdated: () -> Unit,
    onScreenshotProtectionChanged: (Boolean) -> Unit,
    onLockNow: () -> Unit
) {
    val context = LocalContext.current
    var bioCryptoBound by remember { mutableStateOf(repository.isBiometricCryptoConfigured()) }
    var weakFaceEnabled by remember { mutableStateOf(repository.isLegacyWeakBiometricConfigured()) }
    var screenshotProtect by remember { mutableStateOf(repository.isScreenshotProtectionEnabled()) }
    var autoLock by remember { mutableStateOf(repository.getAutoLockOption()) }
    var clipboardClearSec by remember { mutableIntStateOf(repository.getClipboardClearSeconds()) }
    var autoWipeThreshold by remember { mutableIntStateOf(repository.getAutoWipeThreshold()) }
    var duressArmed by remember { mutableStateOf(repository.isDuressVaultConfigured()) }

    // Dialog states
    var showRotateDialog by remember { mutableStateOf(false) }
    var showDuressDialog by remember { mutableStateOf(false) }
    var pendingImportPayload by remember { mutableStateOf<String?>(null) }
    var importPassphrase by remember { mutableStateOf("") }
    var attachedKeyfileBytes by remember { mutableStateOf<ByteArray?>(null) }

    // SAF: Export Encrypted Backup (.kgvault)
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val payload = repository.exportEncryptedBackup(attachedKeyfileBytes)
                context.contentResolver.openOutputStream(uri)?.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                val note = if (attachedKeyfileBytes != null) " (Keyfile 2FA protected)" else ""
                Toast.makeText(context, "Encrypted backup saved$note", Toast.LENGTH_LONG).show()
            }.onFailure { Toast.makeText(context, "Backup export failed", Toast.LENGTH_SHORT).show() }
        }
    }

    // SAF: Import Encrypted Backup (.kgvault)
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                if (!text.isNullOrBlank()) {
                    pendingImportPayload = text
                    importPassphrase = ""
                }
            }.onFailure { Toast.makeText(context, "Failed to read backup file", Toast.LENGTH_SHORT).show() }
        }
    }

    // SAF: Offline CSV Importer (Chrome / Bitwarden / KeePass)
    val csvImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val csvText = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                val imported = CsvImporter.parseLoginsFromCsv(csvText)
                if (imported.isNotEmpty()) {
                    repository.updateDatabase { cur ->
                        cur.copy(
                            logins = cur.logins + imported,
                            folders = (cur.folders + "Imported").distinct()
                        )
                    }
                    onDatabaseUpdated()
                    Toast.makeText(context, "Imported ${imported.size} accounts! Delete the plaintext CSV now.", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(context, "No valid accounts found in CSV", Toast.LENGTH_LONG).show()
                }
            }.onFailure { Toast.makeText(context, "CSV import failed", Toast.LENGTH_SHORT).show() }
        }
    }

    // SAF: Generate or Attach Offline Keyfile
    val createKeyfileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val bytes = CryptoEngine.generateRandomKeyfileBytes()
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                attachedKeyfileBytes = bytes
                Toast.makeText(context, "64-byte Keyfile created & attached for backups", Toast.LENGTH_LONG).show()
            }.onFailure { Toast.makeText(context, "Failed to create keyfile", Toast.LENGTH_SHORT).show() }
        }
    }

    val pickKeyfileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                attachedKeyfileBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                Toast.makeText(context, "Keyfile attached (${attachedKeyfileBytes?.size ?: 0} bytes)", Toast.LENGTH_SHORT).show()
            }.onFailure { Toast.makeText(context, "Failed to read keyfile", Toast.LENGTH_SHORT).show() }
        }
    }

    fun enrollHardwareBiometricCrypto() {
        val manager = BiometricManager.from(activity)
        if (manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) != BiometricManager.BIOMETRIC_SUCCESS) {
            Toast.makeText(context, "No Class-3 Strong Biometric enrolled on this device", Toast.LENGTH_LONG).show()
            return
        }
        val cipher = BiometricCryptoManager.getEncryptCipher() ?: run {
            Toast.makeText(context, "Unable to initialize hardware Keystore cipher", Toast.LENGTH_SHORT).show()
            return
        }
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val authCipher = result.cryptoObject?.cipher ?: return
                    if (repository.saveBiometricCryptoEnrollment(authCipher)) {
                        bioCryptoBound = true
                        weakFaceEnabled = false
                        Toast.makeText(context, "Hardware TEE Biometric Unlock enabled!", Toast.LENGTH_LONG).show()
                    }
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Bind Hardware Biometric Key")
            .setSubtitle("Authenticate to encrypt your vault key inside Android TEE")
            .setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()
        prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }

    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 1. Hardware Biometrics & Screen Protection
        Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = VaultColors.NavyCard), border = BorderStroke(1.dp, VaultColors.BorderNavy)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Hardware Biometrics & Privacy", color = VaultColors.TealPrimary, fontWeight = FontWeight.Bold)
                Button(
                    onClick = {
                        if (bioCryptoBound) {
                            repository.disableAllBiometrics()
                            bioCryptoBound = false
                            Toast.makeText(context, "Hardware Biometric key deleted", Toast.LENGTH_SHORT).show()
                        } else {
                            enrollHardwareBiometricCrypto()
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Fingerprint, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (bioCryptoBound) "Disable TEE Biometric Binding" else "Bind Hardware Biometric (CryptoObject)")
                }
                ToggleRow("Allow Class-2 Face Unlock Fallback", weakFaceEnabled) {
                    weakFaceEnabled = it
                    repository.enableWeakFaceBiometricFallback(it)
                }
                ToggleRow("Screenshot Protection (FLAG_SECURE)", screenshotProtect) {
                    screenshotProtect = it
                    onScreenshotProtectionChanged(it)
                }
            }
        }

        // 2. Master Password Rotation, Duress Vault & Auto-Wipe
        if (!repository.isDecoyMode()) {
            Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = VaultColors.NavyCard), border = BorderStroke(1.dp, VaultColors.BorderNavy)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Advanced Defense", color = VaultColors.TealPrimary, fontWeight = FontWeight.Bold)
                    OutlinedButton(onClick = { showRotateDialog = true }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Password, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Rotate Master Password")
                    }
                    OutlinedButton(onClick = { showDuressDialog = true }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.VisibilityOff, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (duressArmed) "Update / Remove Duress Vault" else "Configure Duress (Decoy) Vault")
                    }
                    HorizontalDivider(color = VaultColors.BorderNavy)
                    Text("Auto-Wipe Vault After Failed Attempts", color = VaultColors.TextSecondary, fontSize = 12.sp)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(listOf(0, 5, 10, 15)) { limit ->
                            FilterChip(
                                selected = autoWipeThreshold == limit,
                                onClick = { autoWipeThreshold = limit; repository.setAutoWipeThreshold(limit) },
                                label = { Text(if (limit == 0) "Off" else "$limit tries") }
                            )
                        }
                    }
                }
            }
        }

        // 3. Auto-Lock & Clipboard Auto-Clear
        Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = VaultColors.NavyCard), border = BorderStroke(1.dp, VaultColors.BorderNavy)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Auto-Lock Duration", color = VaultColors.TealPrimary, fontWeight = FontWeight.Bold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(AutoLockOption.entries) { opt ->
                        FilterChip(selected = autoLock == opt, onClick = { autoLock = opt; repository.setAutoLockOption(opt) }, label = { Text(opt.label) })
                    }
                }
                HorizontalDivider(color = VaultColors.BorderNavy)
                Text("Clipboard Auto-Clear", color = VaultColors.TealPrimary, fontWeight = FontWeight.Bold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf(15, 30, 60, 0)) { secs ->
                        FilterChip(selected = clipboardClearSec == secs, onClick = { clipboardClearSec = secs; repository.setClipboardClearSeconds(secs) }, label = { Text(if (secs == 0) "Off" else "${secs}s") })
                    }
                }
            }
        }

        // 4. Autofill, Offline CSV Importer & Keyfile-Protected Backups
        Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = VaultColors.NavyCard), border = BorderStroke(1.dp, VaultColors.BorderNavy)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Autofill, Migration & Encrypted Backups", color = VaultColors.TealPrimary, fontWeight = FontWeight.Bold)
                OutlinedButton(
                    onClick = {
                        runCatching {
                            activity.startActivity(Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE).apply { data = Uri.parse("package:${activity.packageName}") })
                        }.onFailure { Toast.makeText(context, "Open Android Settings → Autofill service", Toast.LENGTH_LONG).show() }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.AutoFixHigh, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Configure Interactive Android Autofill")
                }

                OutlinedButton(onClick = { csvImportLauncher.launch(arrayOf("text/*", "*/*")) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.TableChart, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Import Offline CSV (Chrome / Bitwarden)")
                }

                HorizontalDivider(color = VaultColors.BorderNavy)
                Text(
                    text = if (attachedKeyfileBytes != null) "Backup Keyfile 2FA: ATTACHED (${attachedKeyfileBytes!!.size}B)" else "Backup Keyfile 2FA: Optional",
                    color = if (attachedKeyfileBytes != null) VaultColors.EmeraldSecure else VaultColors.TextSecondary,
                    fontSize = 12.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { createKeyfileLauncher.launch("keyguard.keyfile") }, modifier = Modifier.weight(1f)) { Text("New Keyfile") }
                    TextButton(onClick = { pickKeyfileLauncher.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) { Text("Attach Keyfile") }
                    if (attachedKeyfileBytes != null) {
                        TextButton(onClick = { attachedKeyfileBytes = null }) { Text("Clear", color = VaultColors.CrimsonAlert) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { exportLauncher.launch("keyguard_backup.kgvault") }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export")
                    }
                    OutlinedButton(onClick = { importLauncher.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Restore")
                    }
                }
            }
        }

        Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = VaultColors.NavyCard), border = BorderStroke(1.dp, VaultColors.BorderNavy)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("KeyGuard Vault v${BuildConfig.VERSION_NAME}", color = VaultColors.TextPrimary, fontWeight = FontWeight.Bold)
                Text("100% Offline • Zero Network Permissions • Cloud Backup Disabled", color = VaultColors.TextSecondary, fontSize = 12.sp)
            }
        }

        Button(
            onClick = onLockNow,
            colors = ButtonDefaults.buttonColors(containerColor = VaultColors.PurplePrimary, contentColor = Color.White),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().height(50.dp)
        ) {
            Icon(Icons.Default.Lock, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Lock Master Vault Now", fontWeight = FontWeight.Bold)
        }
    }

    // Rotate Master Password Dialog
    if (showRotateDialog) {
        var currentPwd by remember { mutableStateOf("") }
        var newPwd by remember { mutableStateOf("") }
        var confirmNew by remember { mutableStateOf("") }
        AlertDialog(
            containerColor = VaultColors.NavyCard,
            onDismissRequest = { showRotateDialog = false },
            title = { Text("Rotate Master Password") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = currentPwd, onValueChange = { currentPwd = it }, label = { Text("Current Master Password") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                    OutlinedTextField(value = newPwd, onValueChange = { newPwd = it }, label = { Text("New Master Password (8+ chars)") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                    OutlinedTextField(value = confirmNew, onValueChange = { confirmNew = it }, label = { Text("Confirm New Password") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    when {
                        newPwd.length < 8 -> Toast.makeText(context, "New password must be 8+ characters", Toast.LENGTH_SHORT).show()
                        newPwd != confirmNew -> Toast.makeText(context, "New passwords do not match", Toast.LENGTH_SHORT).show()
                        repository.rotateMasterPassword(currentPwd, newPwd) -> {
                            bioCryptoBound = false
                            weakFaceEnabled = false
                            showRotateDialog = false
                            Toast.makeText(context, "Master password rotated! Re-bind biometrics if desired.", Toast.LENGTH_LONG).show()
                        }
                        else -> Toast.makeText(context, "Current password is incorrect", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Rotate Key") }
            },
            dismissButton = { TextButton(onClick = { showRotateDialog = false }) { Text("Cancel") } }
        )
    }

    // Duress / Decoy Vault Dialog
    if (showDuressDialog) {
        var duressPwd by remember { mutableStateOf("") }
        AlertDialog(
            containerColor = VaultColors.NavyCard,
            onDismissRequest = { showDuressDialog = false },
            title = { Text("Duress (Decoy) Vault") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Entering this password at the lock screen opens a harmless decoy vault instead of your real vault.", color = VaultColors.TextSecondary, fontSize = 12.sp)
                    OutlinedTextField(value = duressPwd, onValueChange = { duressPwd = it }, label = { Text("Duress Password (6+ chars)") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (duressPwd.length >= 6 && repository.setupDuressVault(duressPwd)) {
                        duressArmed = true
                        showDuressDialog = false
                        Toast.makeText(context, "Duress decoy vault armed", Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(context, "Use 6+ chars different from Master Password", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Arm Decoy") }
            },
            dismissButton = {
                Row {
                    if (duressArmed) {
                        TextButton(onClick = {
                            repository.removeDuressVault()
                            duressArmed = false
                            showDuressDialog = false
                            Toast.makeText(context, "Duress vault removed", Toast.LENGTH_SHORT).show()
                        }) { Text("Remove", color = VaultColors.CrimsonAlert) }
                    }
                    TextButton(onClick = { showDuressDialog = false }) { Text("Cancel") }
                }
            }
        )
    }

    // Restore Encrypted Backup Dialog
    if (pendingImportPayload != null) {
        AlertDialog(
            containerColor = VaultColors.NavyCard,
            onDismissRequest = { pendingImportPayload = null },
            title = { Text("Decrypt Encrypted Backup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Enter the Master Password used when this backup was exported" + if (attachedKeyfileBytes != null) " (using attached Keyfile):" else ":", color = VaultColors.TextSecondary, fontSize = 13.sp)
                    OutlinedTextField(value = importPassphrase, onValueChange = { importPassphrase = it }, label = { Text("Backup Master Password") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    val payload = pendingImportPayload ?: return@Button
                    val ok = repository.importEncryptedBackup(payload, importPassphrase, attachedKeyfileBytes)
                    if (ok) {
                        onDatabaseUpdated()
                        Toast.makeText(context, "Encrypted backup restored!", Toast.LENGTH_LONG).show()
                        pendingImportPayload = null
                    } else {
                        Toast.makeText(context, "Decryption failed — verify password & keyfile", Toast.LENGTH_LONG).show()
                    }
                }) { Text("Decrypt & Merge") }
            },
            dismissButton = { TextButton(onClick = { pendingImportPayload = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = VaultColors.TextPrimary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private var clipboardClearJob: Job? = null

private fun copyWithAutoClear(
    context: Context,
    label: String,
    value: String,
    isSensitive: Boolean,
    clearAfterSeconds: Int
) {
    val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText(label, value)
    if (isSensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    cb.setPrimaryClip(clip)

    val suffix = if (isSensitive && clearAfterSeconds > 0) " (clears in ${clearAfterSeconds}s)" else ""
    Toast.makeText(context, "$label copied$suffix", Toast.LENGTH_SHORT).show()

    if (isSensitive && clearAfterSeconds > 0) {
        clipboardClearJob?.cancel()
        clipboardClearJob = CoroutineScope(Dispatchers.Main).launch {
            delay(clearAfterSeconds * 1000L)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) cb.clearPrimaryClip()
                else cb.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        }
    }
}
