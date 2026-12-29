package com.keyguard.vault

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

fun strengthColor(strength: PasswordStrength): Color = when (strength) {
    PasswordStrength.VAULT_GRADE -> VaultColors.TealPrimary
    PasswordStrength.STRONG -> VaultColors.PurpleLight
    PasswordStrength.FAIR -> VaultColors.AmberWarn
    PasswordStrength.WEAK -> VaultColors.CrimsonAlert
}

@Composable
fun AnimatedVaultDialEmblem(
    sizeDp: Int = 124,
    isUnlocked: Boolean = false,
    pulseScale: Float = 1f
) {
    val infiniteTransition = rememberInfiniteTransition(label = "vault_dial")
    val outerAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(animation = tween(22000, easing = LinearEasing)),
        label = "outer_dial"
    )
    val innerAngle by infiniteTransition.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(animation = tween(13000, easing = LinearEasing)),
        label = "inner_dial"
    )

    val primaryAccent = if (isUnlocked) VaultColors.EmeraldSecure else VaultColors.TealPrimary
    val secondaryAccent = if (isUnlocked) VaultColors.TealPrimary else VaultColors.PurplePrimary

    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .semantics { contentDescription = "KeyGuard Master Vault Shield Emblem" },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxRadius = (size.minDimension / 2f) * 0.94f

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        secondaryAccent.copy(alpha = 0.28f),
                        primaryAccent.copy(alpha = 0.12f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = maxRadius * pulseScale
                ),
                radius = maxRadius * pulseScale,
                center = center
            )

            rotate(degrees = outerAngle, pivot = center) {
                drawCircle(
                    color = VaultColors.BorderNavy,
                    radius = maxRadius * 0.88f,
                    center = center,
                    style = Stroke(width = 2f)
                )
                for (i in 0 until 24) {
                    val rad = Math.toRadians(i * 15.0)
                    val isMajor = i % 6 == 0
                    val innerR = maxRadius * (if (isMajor) 0.76f else 0.82f)
                    val outerR = maxRadius * 0.90f
                    drawLine(
                        color = if (isMajor) primaryAccent else secondaryAccent.copy(alpha = 0.55f),
                        start = Offset(center.x + (innerR * cos(rad)).toFloat(), center.y + (innerR * sin(rad)).toFloat()),
                        end = Offset(center.x + (outerR * cos(rad)).toFloat(), center.y + (outerR * sin(rad)).toFloat()),
                        strokeWidth = if (isMajor) 3.5f else 1.8f,
                        cap = StrokeCap.Round
                    )
                }
            }

            rotate(degrees = innerAngle, pivot = center) {
                val arcSize = Size(maxRadius * 1.32f, maxRadius * 1.32f)
                val topLeft = Offset(center.x - maxRadius * 0.66f, center.y - maxRadius * 0.66f)
                drawArc(
                    color = primaryAccent.copy(alpha = 0.9f),
                    startAngle = 0f,
                    sweepAngle = 80f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = 3.5f, cap = StrokeCap.Round)
                )
                drawArc(
                    color = secondaryAccent.copy(alpha = 0.9f),
                    startAngle = 180f,
                    sweepAngle = 80f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = 3.5f, cap = StrokeCap.Round)
                )
            }

            drawCircle(
                brush = Brush.linearGradient(colors = listOf(VaultColors.NavyElevated, VaultColors.NavyDeep)),
                radius = maxRadius * 0.54f,
                center = center
            )
            drawCircle(
                color = primaryAccent.copy(alpha = 0.55f),
                radius = maxRadius * 0.54f,
                center = center,
                style = Stroke(width = 2.5f)
            )
        }

        Icon(
            imageVector = if (isUnlocked) Icons.Default.LockOpen else Icons.Default.Shield,
            contentDescription = null,
            tint = if (isUnlocked) VaultColors.EmeraldSecure else VaultColors.TealPrimary,
            modifier = Modifier.size((sizeDp * 0.30f).dp)
        )
    }
}

@Composable
fun VaultSplashScreen() {
    val infiniteTransition = rememberInfiniteTransition(label = "splash")
    val pulse by infiniteTransition.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF1D184A), VaultColors.NavyDeep),
                    radius = 950f
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            AnimatedVaultDialEmblem(sizeDp = 152, isUnlocked = false, pulseScale = pulse)
            Spacer(Modifier.height(28.dp))
            Text("KEYGUARD", color = VaultColors.TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = 6.sp)
            Spacer(Modifier.height(6.dp))
            Text("MASTER SECURE VAULT", color = VaultColors.PurpleLight, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 3.5.sp)
            Spacer(Modifier.height(32.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(VaultColors.NavyCard.copy(alpha = 0.85f))
                    .border(1.dp, VaultColors.BorderNavy, RoundedCornerShape(50))
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = VaultColors.TealPrimary, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text("AES-256-GCM • TEE CRYPTO • 2FA • OFFLINE", color = VaultColors.TextSecondary, fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
fun LoginEditorDialog(
    initial: LoginCredential?,
    initialPassword: String,
    folders: List<String>,
    onDismiss: () -> Unit,
    onSave: (LoginCredential) -> Unit
) {
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var website by remember { mutableStateOf(initial?.websiteOrApp ?: "") }
    var username by remember { mutableStateOf(initial?.username ?: "") }
    var password by remember { mutableStateOf(initial?.password ?: initialPassword) }
    var totpSecret by remember { mutableStateOf(initial?.totpSecret ?: "") }
    var category by remember { mutableStateOf(initial?.category ?: "Personal") }
    var folder by remember { mutableStateOf(initial?.folder ?: folders.firstOrNull().orEmpty().ifEmpty { "Default" }) }
    var notes by remember { mutableStateOf(initial?.notes ?: "") }
    var expiryDaysText by remember { mutableStateOf(if ((initial?.expiryDays ?: 0) > 0) initial!!.expiryDays.toString() else "") }
    var isFavorite by remember { mutableStateOf(initial?.isFavorite ?: false) }
    var isPinned by remember { mutableStateOf(initial?.isPinned ?: false) }
    var visible by remember { mutableStateOf(false) }

    // Custom fields state
    var customFields by remember { mutableStateOf(initial?.customFields ?: emptyList()) }
    var newFieldLabel by remember { mutableStateOf("") }
    var newFieldValue by remember { mutableStateOf("") }

    val strength = PasswordTools.evaluateStrength(password)
    val dateFmt = remember { SimpleDateFormat("MMM dd, yyyy", Locale.getDefault()) }

    AlertDialog(
        containerColor = VaultColors.NavyCard,
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (initial == null) "Seal New Account" else "Edit Account",
                color = VaultColors.TextPrimary,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Account / Site Name*") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = website, onValueChange = { website = it }, label = { Text("Website URL or App Package") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text("Username / Email*") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password*") },
                    singleLine = true,
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        Row {
                            IconButton(onClick = { visible = !visible }) {
                                Icon(if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility, contentDescription = "Toggle visibility")
                            }
                            IconButton(onClick = { password = PasswordTools.generatePassword() }) {
                                Icon(Icons.Default.Refresh, contentDescription = "Generate password", tint = VaultColors.TealPrimary)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                if (password.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LinearProgressIndicator(
                            progress = { strength.score },
                            color = strengthColor(strength),
                            trackColor = VaultColors.NavyDeep,
                            modifier = Modifier.weight(1f).height(5.dp).clip(RoundedCornerShape(50))
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(strength.label, color = strengthColor(strength), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }

                // Built-in Offline 2FA (TOTP) Secret
                OutlinedTextField(
                    value = totpSecret,
                    onValueChange = { totpSecret = it },
                    label = { Text("2FA TOTP Secret or otpauth:// URI") },
                    placeholder = { Text("Optional Base32 secret") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = category, onValueChange = { category = it }, label = { Text("Category") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = folder, onValueChange = { folder = it }, label = { Text("Folder") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(
                    value = expiryDaysText,
                    onValueChange = { if (it.all(Char::isDigit) && it.length <= 4) expiryDaysText = it },
                    label = { Text("Expiry Reminder (days, optional)") },
                    placeholder = { Text("e.g. 90") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    FilterChip(
                        selected = isFavorite,
                        onClick = { isFavorite = !isFavorite },
                        leadingIcon = { Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Favorite") }
                    )
                    FilterChip(
                        selected = isPinned,
                        onClick = { isPinned = !isPinned },
                        leadingIcon = { Icon(Icons.Default.PushPin, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Pin Top") }
                    )
                }

                // Custom Fields Section
                HorizontalDivider(color = VaultColors.BorderNavy)
                Text("Custom Fields (${customFields.size})", color = VaultColors.TealPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                customFields.forEach { cf ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(cf.label, color = VaultColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            Text(cf.value, color = VaultColors.TextSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        }
                        IconButton(onClick = { customFields = customFields.filterNot { it.id == cf.id } }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Remove field", tint = VaultColors.CrimsonAlert, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = newFieldLabel, onValueChange = { newFieldLabel = it }, label = { Text("Field") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = newFieldValue, onValueChange = { newFieldValue = it }, label = { Text("Value") }, singleLine = true, modifier = Modifier.weight(1f))
                    IconButton(onClick = {
                        if (newFieldLabel.isNotBlank() && newFieldValue.isNotBlank()) {
                            customFields = customFields + CustomField(label = newFieldLabel.trim(), value = newFieldValue.trim())
                            newFieldLabel = ""
                            newFieldValue = ""
                        }
                    }) {
                        Icon(Icons.Default.AddCircle, contentDescription = "Add custom field", tint = VaultColors.TealPrimary)
                    }
                }

                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Encrypted Notes") }, maxLines = 3, modifier = Modifier.fillMaxWidth())

                if (initial != null && initial.history.isNotEmpty()) {
                    HorizontalDivider(color = VaultColors.BorderNavy)
                    Text("Password History (${initial.history.size})", color = VaultColors.PurpleLight, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    initial.history.takeLast(3).reversed().forEach { rec ->
                        Text("${dateFmt.format(Date(rec.changedAt))}: ${rec.password}", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = VaultColors.TextSecondary)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (title.isNotBlank() && password.isNotBlank()) {
                    val now = System.currentTimeMillis()
                    val passwordChanged = initial != null && initial.password != password
                    val updatedHistory = if (passwordChanged) {
                        initial!!.history + PasswordHistoryRecord(initial.password, now)
                    } else {
                        initial?.history ?: emptyList()
                    }
                    onSave(
                        LoginCredential(
                            id = initial?.id ?: java.util.UUID.randomUUID().toString(),
                            title = title.trim(),
                            websiteOrApp = website.trim(),
                            username = username.trim(),
                            password = password,
                            totpSecret = TotpEngine.extractSecret(totpSecret),
                            category = category.trim().ifEmpty { "Personal" },
                            folder = folder.trim().ifEmpty { "Default" },
                            notes = notes.trim(),
                            customFields = customFields,
                            isFavorite = isFavorite,
                            isPinned = isPinned,
                            createdAt = initial?.createdAt ?: now,
                            passwordUpdatedAt = if (passwordChanged || initial == null) now else initial.passwordUpdatedAt,
                            expiryDays = expiryDaysText.toIntOrNull() ?: 0,
                            history = updatedHistory
                        )
                    )
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun CardEditorDialog(initial: PaymentCard?, onDismiss: () -> Unit, onSave: (PaymentCard) -> Unit) {
    var label by remember { mutableStateOf(initial?.label ?: "") }
    var holder by remember { mutableStateOf(initial?.cardholderName ?: "") }
    var number by remember { mutableStateOf(initial?.cardNumber ?: "") }
    var expiry by remember { mutableStateOf(initial?.expiryMonthYear ?: "") }
    var cvv by remember { mutableStateOf(initial?.cvv ?: "") }
    var pin by remember { mutableStateOf(initial?.pin ?: "") }
    var network by remember { mutableStateOf(initial?.network ?: "Visa") }

    AlertDialog(
        containerColor = VaultColors.NavyCard,
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add Payment Card" else "Edit Card", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("Card Label*") }, singleLine = true)
                OutlinedTextField(value = holder, onValueChange = { holder = it }, label = { Text("Cardholder Name*") }, singleLine = true)
                OutlinedTextField(value = number, onValueChange = { number = it }, label = { Text("Card Number*") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = expiry, onValueChange = { expiry = it }, label = { Text("MM/YY") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = cvv, onValueChange = { cvv = it }, label = { Text("CVV") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = pin, onValueChange = { pin = it }, label = { Text("ATM PIN") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.weight(1f))
                    OutlinedTextField(value = network, onValueChange = { network = it }, label = { Text("Network") }, singleLine = true, modifier = Modifier.weight(1f))
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (label.isNotBlank() && number.isNotBlank()) {
                    onSave(PaymentCard(id = initial?.id ?: java.util.UUID.randomUUID().toString(), label = label.trim(), cardholderName = holder.trim(), cardNumber = number.trim(), expiryMonthYear = expiry.trim(), cvv = cvv.trim(), pin = pin.trim(), network = network.trim().ifEmpty { "Card" }))
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun NoteEditorDialog(initial: SecureNote?, onDismiss: () -> Unit, onSave: (SecureNote) -> Unit) {
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var content by remember { mutableStateOf(initial?.content ?: "") }
    var folder by remember { mutableStateOf(initial?.folder ?: "Default") }

    AlertDialog(
        containerColor = VaultColors.NavyCard,
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New Secure Note" else "Edit Secure Note", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title*") }, singleLine = true)
                OutlinedTextField(value = folder, onValueChange = { folder = it }, label = { Text("Folder") }, singleLine = true)
                OutlinedTextField(value = content, onValueChange = { content = it }, label = { Text("Encrypted Content*") }, minLines = 4, maxLines = 8)
            }
        },
        confirmButton = {
            Button(onClick = {
                if (title.isNotBlank() && content.isNotBlank()) {
                    onSave(SecureNote(id = initial?.id ?: java.util.UUID.randomUUID().toString(), title = title.trim(), content = content.trim(), folder = folder.trim().ifEmpty { "Default" }))
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun IdentityEditorDialog(initial: IdentityItem?, onDismiss: () -> Unit, onSave: (IdentityItem) -> Unit) {
    var label by remember { mutableStateOf(initial?.label ?: "") }
    var fullName by remember { mutableStateOf(initial?.fullName ?: "") }
    var email by remember { mutableStateOf(initial?.email ?: "") }
    var phone by remember { mutableStateOf(initial?.phone ?: "") }
    var idNumber by remember { mutableStateOf(initial?.idNumber ?: "") }
    var address by remember { mutableStateOf(initial?.address ?: "") }

    AlertDialog(
        containerColor = VaultColors.NavyCard,
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add Secure Identity" else "Edit Identity", fontWeight = FontWeight.Bold) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("Profile Label*") }, singleLine = true)
                OutlinedTextField(value = fullName, onValueChange = { fullName = it }, label = { Text("Full Legal Name*") }, singleLine = true)
                OutlinedTextField(value = idNumber, onValueChange = { idNumber = it }, label = { Text("ID / Passport Number") }, singleLine = true)
                OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Email") }, singleLine = true)
                OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text("Phone") }, singleLine = true)
                OutlinedTextField(value = address, onValueChange = { address = it }, label = { Text("Address") }, maxLines = 2)
            }
        },
        confirmButton = {
            Button(onClick = {
                if (label.isNotBlank() && fullName.isNotBlank()) {
                    onSave(IdentityItem(id = initial?.id ?: java.util.UUID.randomUUID().toString(), label = label.trim(), fullName = fullName.trim(), email = email.trim(), phone = phone.trim(), idNumber = idNumber.trim(), address = address.trim()))
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
