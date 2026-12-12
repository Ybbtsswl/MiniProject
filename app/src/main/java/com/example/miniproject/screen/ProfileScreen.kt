package com.example.miniproject.screen

import android.Manifest
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.miniproject.data.Profile
import com.example.miniproject.R
import com.example.miniproject.SupabaseClient
import com.example.miniproject.repository.ProfileRepository
import com.example.miniproject.repository.AuthRepository
import com.example.miniproject.offline.OfflineSync
import com.example.miniproject.ui.theme.MiniProjectTheme
import com.example.miniproject.ui.theme.LocalThemeController
import com.example.miniproject.ui.theme.ThemeMode
import com.example.miniproject.ui.theme.MoneeThemeState
import com.example.miniproject.ui.theme.moneeBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.jan.supabase.auth.auth
import java.io.ByteArrayOutputStream
import java.net.URL
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ProfileText: Color get() = if (MoneeThemeState.isDark) Color(0xFFF4F4F5) else Color(0xFF172033)
private val ProfileMuted: Color get() = if (MoneeThemeState.isDark) Color(0xFFB8B8C0) else Color(0xFF686D79)
private val ProfileBlue: Color get() = if (MoneeThemeState.isDark) Color(0xFF28344A) else Color(0xFFE6EEFF)
private val ProfilePeach: Color get() = if (MoneeThemeState.isDark) Color(0xFF4A3826) else Color(0xFFFFDEB3)
private val ProfileCard: Color get() = if (MoneeThemeState.isDark) Color(0xFF282828) else Color.White
private val ProfileSection: Color get() = if (MoneeThemeState.isDark) Color(0xFF222222) else Color(0xFFFFF7D6)

@Composable
fun ProfileScreen(
    userId: String?,
    onSignOut: () -> Unit
) {
    var profile by remember { mutableStateOf<Profile?>(null) }
    var avatarUrl by remember { mutableStateOf<String?>(null) }
    var darkMode by remember { mutableStateOf(false) }
    var safeToSpendAmount by remember { mutableStateOf(0.0) }
    var safeToSpendPercent by remember { mutableStateOf<Int?>(null) }
    var safeToSpendMonth by remember { mutableStateOf(LocalDate.now().format(DateTimeFormatter.ofPattern("MMMM"))) }
    var page by remember { mutableStateOf("main") }
    var showImagePicker by remember { mutableStateOf(false) }
    var isUploadingAvatar by remember { mutableStateOf(false) }
    val context = LocalContext.current
    remember { OfflineSync.init(context); true }
    val scope = rememberCoroutineScope()
    val repository = remember { ProfileRepository() }

    if (userId != null) {
        LaunchedEffect(userId) {
            repository.getByIdOfflineAware(userId).getOrNull()?.let { loadedProfile ->
                profile = loadedProfile
                avatarUrl = loadedProfile.avatarUrl
                darkMode = loadedProfile.darkMode
            }
            // If the profile row has not been cached yet, use the persisted
            // Supabase session metadata instead of showing demo account data.
            if (profile == null) {
                val authUser = SupabaseClient.instance.auth.currentUserOrNull()
                val metadataName = authUser?.userMetadata?.get("full_name")
                    ?.toString()?.trim('"')
                    ?.takeIf { it.isNotBlank() }
                val email = authUser?.email.orEmpty()
                if (metadataName != null || email.isNotBlank()) {
                    profile = Profile(
                        id = userId,
                        fullName = metadataName ?: email.substringBefore('@'),
                        email = email
                    )
                    OfflineSync.cacheProfile(profile!!)
                }
            }
            OfflineSync.readAvatarPath(userId)?.let { avatarUrl = it }
            val month = LocalDate.now().toString().substring(0, 7)
            val incomes = com.example.miniproject.repository.IncomeRepository().getIncomeOfflineAware(userId).getOrNull().orEmpty()
            val expenses = com.example.miniproject.repository.ExpenseRepository().getExpenses(userId).getOrNull().orEmpty()
            val monthlyIncome = incomes.filter { it.incomeDate.startsWith(month) }.sumOf { it.amount }
            val monthlyExpenses = expenses.filter { it.date.startsWith(month) }.sumOf { it.amount }
            safeToSpendAmount = (monthlyIncome - monthlyExpenses).coerceAtLeast(0.0)
            safeToSpendPercent = if (monthlyIncome > 0.0) {
                ((safeToSpendAmount / monthlyIncome) * 100).toInt().coerceIn(0, 100)
            } else null
            safeToSpendMonth = LocalDate.now().format(DateTimeFormatter.ofPattern("MMMM"))
        }
    }

    fun uploadAvatar(bytes: ByteArray, extension: String, previewUrl: String? = null) {
        val currentUserId = userId ?: return
        if (previewUrl != null) avatarUrl = previewUrl
        scope.launch {
            isUploadingAvatar = true
            val localAvatarPath = OfflineSync.cacheAvatar(currentUserId, bytes, extension)
            avatarUrl = localAvatarPath
            repository.uploadAvatar(currentUserId, bytes, extension)
                .onSuccess { url ->
                    // Keep the local preview even if the profile query returned
                    // no row, then refresh the image URL to avoid displaying a stale bitmap.
                    profile = profile?.copy(avatarUrl = url)
                    avatarUrl = localAvatarPath
                    Toast.makeText(context, "Profile picture updated", Toast.LENGTH_SHORT).show()
                }
                .onFailure { error ->
                    Toast.makeText(
                        context,
                        error.message ?: "Unable to upload profile picture",
                        Toast.LENGTH_LONG
                    ).show()
                }
            isUploadingAvatar = false
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        if (bytes != null) {
            val extension = context.contentResolver.getType(uri)
                ?.substringAfter("/", "jpg") ?: "jpg"
            uploadAvatar(bytes, extension, uri.toString())
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicturePreview()
    ) { bitmap ->
        bitmap ?: return@rememberLauncherForActivityResult
        val output = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output)
        uploadAvatar(output.toByteArray(), "jpg")
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            cameraLauncher.launch(null)
        } else {
            Toast.makeText(context, "Camera permission is required", Toast.LENGTH_SHORT).show()
        }
    }

    when (page) {
        "settings" -> ProfileSettingsScreen(
            profile = profile,
            darkMode = darkMode,
            onBack = { page = "main" },
            onAccountDeleted = onSignOut,
            onSaved = { updated ->
                profile = updated
                darkMode = updated.darkMode
            }
        )
        "help" -> HelpSupportScreen(userId = userId, onBack = { page = "main" })
        "about" -> AboutMoneeScreen(onBack = { page = "main" })
        else -> ProfileContent(
            name = profile?.fullName?.ifBlank { null } ?: "User",
            email = profile?.email?.ifBlank { null } ?: "",
            userId = userId,
            avatarUrl = avatarUrl,
            safeToSpendAmount = safeToSpendAmount,
            safeToSpendPercent = safeToSpendPercent,
            safeToSpendMonth = safeToSpendMonth,
            isUploadingAvatar = isUploadingAvatar,
            onChangeAvatar = { showImagePicker = true },
            onMyProfile = { page = "settings" },
            onHelpSupport = { page = "help" },
            onAbout = { page = "about" },
            onSignOut = onSignOut
        )
    }

    if (showImagePicker) {
        AlertDialog(
            onDismissRequest = { showImagePicker = false },
            title = { Text("Change profile picture") },
            text = { Text("Choose an image source") },
            confirmButton = {
                TextButton(onClick = {
                    showImagePicker = false
                    galleryLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                }) { Text("Gallery") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showImagePicker = false
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                }) { Text("Take photo") }
            }
        )
    }
}

@Composable
private fun ProfileContent(
    name: String,
    email: String,
    userId: String?,
    avatarUrl: String?,
    safeToSpendAmount: Double,
    safeToSpendPercent: Int?,
    safeToSpendMonth: String,
    isUploadingAvatar: Boolean,
    onChangeAvatar: () -> Unit,
    onMyProfile: () -> Unit,
    onHelpSupport: () -> Unit,
    onAbout: () -> Unit,
    onSignOut: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .moneeBackground()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("monee", color = ProfileText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("•", color = ProfileText, modifier = Modifier.padding(horizontal = 10.dp))
            Text("Profile", color = ProfileText, fontSize = 15.sp)
        }

        Spacer(Modifier.height(24.dp))
        Box(
            modifier = Modifier
                .size(104.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(88.dp)
                    .clip(CircleShape)
                    .background(ProfileCard)
                    .padding(7.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFFFE5B0))
                    .clickable(onClick = onChangeAvatar),
                contentAlignment = Alignment.Center
            ) {
                if (isUploadingAvatar) {
                    androidx.compose.material3.CircularProgressIndicator(
                        modifier = Modifier.size(30.dp),
                        color = ProfileText,
                        strokeWidth = 3.dp
                    )
                } else if (!avatarUrl.isNullOrBlank()) {
                    ProfileAvatarImage(
                        imageUrl = avatarUrl,
                        modifier = Modifier.fillMaxSize().clip(CircleShape),
                    )
                } else {
                    Text("👩🏻", fontSize = 40.sp)
                }
            }

            IconButton(
                onClick = onChangeAvatar,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(30.dp)
                    .background(ProfileCard, CircleShape)
            ) {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = "Change profile picture",
                    tint = ProfileText,
                    modifier = Modifier.size(17.dp)
                )
            }
        }

        Text(name, color = ProfileText, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 2.dp))
        Text(email, color = ProfileMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp))

        userId?.takeIf { it.isNotBlank() }?.let { id ->
            val context = LocalContext.current
            Row(
                modifier = Modifier
                    .padding(top = 8.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(ProfileCard)
                    .clickable {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("User ID", id))
                        Toast.makeText(context, "User ID copied", Toast.LENGTH_SHORT).show()
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "User ID: ${id.take(12)}…",
                    color = ProfileMuted,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f),
                    maxLines = 1
                )
                Text("⧉", color = ProfileText, fontSize = 18.sp)
            }
        }

        Spacer(Modifier.height(48.dp))
        SafeToSpendCard(safeToSpendAmount, safeToSpendPercent, safeToSpendMonth)
        Spacer(Modifier.height(18.dp))
        ProfileItem("▣", "Setting", onClick = onMyProfile)
        ProfileItem("♧", "Help & Support", onClick = onHelpSupport)
        ProfileItem("ⓘ", "About Monee", "v2.4.1", onClick = onAbout)

        Spacer(Modifier.height(18.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(ProfilePeach)
                .clickable(onClick = onSignOut)
                .padding(vertical = 13.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) { Text("↪  Log Out", color = ProfileText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
internal fun ProfileAvatarImage(imageUrl: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var bitmap by remember(imageUrl) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(imageUrl) {
        bitmap =
            withContext(Dispatchers.IO) {
                runCatching {
                        if (imageUrl.startsWith("content://")) {
                            context.contentResolver.openInputStream(Uri.parse(imageUrl)).use {
                                BitmapFactory.decodeStream(it)
                            }
                        } else if (imageUrl.startsWith("/")) {
                            BitmapFactory.decodeFile(imageUrl)
                        } else {
                            URL(imageUrl).openStream().use { BitmapFactory.decodeStream(it) }
                        }
                    }
                    .getOrNull()
            }
    }

    bitmap?.let {
        Image(
            bitmap = it.asImageBitmap(),
            contentDescription = "Profile picture",
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
    }
}

@Composable
private fun ProfileSettingsScreen(
    profile: Profile?,
    darkMode: Boolean,
    onBack: () -> Unit,
    onAccountDeleted: () -> Unit,
    onSaved: (Profile) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profileRepository = remember { ProfileRepository() }
    val authRepository = remember { AuthRepository() }
    val themeController = LocalThemeController.current
    var name by remember(profile?.fullName) { mutableStateOf(profile?.fullName.orEmpty()) }
    var draftName by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showNewPassword by remember { mutableStateOf(false) }
    var showConfirmPassword by remember { mutableStateOf(false) }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var passwordSaving by remember { mutableStateOf(false) }
    var passwordMessage by remember { mutableStateOf("") }
    var showNameDialog by remember { mutableStateOf(false) }
    var nameSaving by remember { mutableStateOf(false) }
    var nameMessage by remember { mutableStateOf("") }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var deletingAccount by remember { mutableStateOf(false) }
    var deleteMessage by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxSize().moneeBackground()
            .verticalScroll(rememberScrollState()).padding(20.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                androidx.compose.material3.Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = ProfileText
                )
            }
            Text("Setting", color = ProfileText, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(16.dp))

        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                .background(ProfileSection).padding(14.dp)
        ) {
            Text("MY ACCOUNT", color = ProfileText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(ProfileCard).clickable {
                        nameMessage = ""
                        draftName = name
                        showNameDialog = true
                    }.padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("👤", fontSize = 19.sp, modifier = Modifier.padding(end = 10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Name", color = ProfileMuted, fontSize = 11.sp)
                    Text(name.ifBlank { "Add your name" }, color = ProfileText, fontSize = 15.sp)
                }
                Text("›", color = ProfileMuted, fontSize = 20.sp)
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(ProfileCard).padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("✉️", fontSize = 18.sp, modifier = Modifier.padding(end = 10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Email", color = ProfileMuted, fontSize = 11.sp)
                    Text(profile?.email.orEmpty(), color = ProfileText, fontSize = 14.sp)
                }
                Text("🔒", fontSize = 15.sp)
            }
        }

        Spacer(Modifier.height(16.dp))
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                .background(ProfileSection).padding(14.dp)
        ) {
            Text("PREFERENCES & SECURITY", color = ProfileText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            Column(
                modifier =
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .background(ProfileCard).padding(12.dp)
            ) {
                Text("🎨  App theme", color = ProfileText, fontSize = 15.sp)
                Text(
                    "Choose an appearance or follow your phone setting",
                    color = ProfileMuted,
                    fontSize = 12.sp,
                )
                Spacer(Modifier.height(8.dp))
                ThemeMode.entries.forEach { mode ->
                    Row(
                        modifier =
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .clickable { themeController.setMode(mode) }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = themeController.mode == mode,
                            onClick = { themeController.setMode(mode) },
                        )
                        Column {
                            Text(
                                when (mode) {
                                    ThemeMode.LIGHT -> "Light mode"
                                    ThemeMode.DARK -> "Dark mode"
                                    ThemeMode.SYSTEM -> "Use phone setting"
                                },
                                color = ProfileText,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                when (mode) {
                                    ThemeMode.LIGHT -> "Always use the light appearance"
                                    ThemeMode.DARK -> "Always use the dark appearance"
                                    ThemeMode.SYSTEM -> "Change with your phone's theme"
                                },
                                color = ProfileMuted,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(ProfileCard).clickable {
                        passwordMessage = ""
                        showPasswordDialog = true
                    }.padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("🔑", fontSize = 18.sp, modifier = Modifier.padding(end = 10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Change password", color = ProfileText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text("Update your account password", color = ProfileMuted, fontSize = 12.sp)
                }
                Text("›", color = ProfileMuted, fontSize = 20.sp)
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(if (MoneeThemeState.isDark) Color(0xFF452525) else Color(0xFFFFE8E8)).clickable {
                        deleteMessage = ""
                        showDeleteDialog = true
                    }.padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("🗑️", fontSize = 18.sp, modifier = Modifier.padding(end = 10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Delete account", color = Color(0xFFB3261E), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text("Permanently remove your account and data", color = Color(0xFFB3261E), fontSize = 12.sp)
                }
                Text("›", color = Color(0xFFB3261E), fontSize = 20.sp)
            }
        }
    }

    if (showPasswordDialog) {
        AlertDialog(
            onDismissRequest = { if (!passwordSaving) showPasswordDialog = false },
            icon = {
                Box(
                    modifier = Modifier.size(64.dp).clip(CircleShape)
                        .background(Color(0xFFFFE9A6)),
                    contentAlignment = Alignment.Center
                ) { Text("🔒", fontSize = 30.sp) }
            },
            title = { Text("Change password", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newPassword,
                        onValueChange = { newPassword = it.take(10); passwordMessage = "" },
                        label = { Text("New password") },
                        singleLine = true,
                        visualTransformation = if (showNewPassword) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            TextButton(onClick = { showNewPassword = !showNewPassword }) {
                                Text(if (showNewPassword) "Hide" else "Show", color = Color.Black, fontSize = 12.sp)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = confirmPassword,
                        onValueChange = { confirmPassword = it.take(10); passwordMessage = "" },
                        label = { Text("Confirm new password") },
                        singleLine = true,
                        visualTransformation = if (showConfirmPassword) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            TextButton(onClick = { showConfirmPassword = !showConfirmPassword }) {
                                Text(if (showConfirmPassword) "Hide" else "Show", color = Color.Black, fontSize = 12.sp)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (passwordMessage.isNotBlank()) {
                        Text(passwordMessage, color = Color(0xFFB3261E), fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !passwordSaving,
                    onClick = {
                        passwordMessage = when {
                            newPassword.isBlank() -> "Enter a new password."
                            newPassword.length < 6 -> "Password must be at least 6 characters."
                            newPassword.length > 10 -> "Password must be 10 characters or fewer."
                            confirmPassword.isBlank() -> "Confirm your new password."
                            confirmPassword.length > 10 -> "Password must be 10 characters or fewer."
                            newPassword != confirmPassword -> "Passwords do not match."
                            else -> ""
                        }
                        if (passwordMessage.isNotBlank()) return@TextButton

                        passwordSaving = true
                        scope.launch {
                            authRepository.updatePassword(newPassword)
                                .onSuccess {
                                    newPassword = ""
                                    confirmPassword = ""
                                    showPasswordDialog = false
                                    Toast.makeText(context, "Password updated", Toast.LENGTH_SHORT).show()
                                }
                                .onFailure { error ->
                                    val errorText = error.message.orEmpty()
                                    passwordMessage = if (
                                        errorText.contains("same_password", ignoreCase = true) ||
                                        errorText.contains("different from the old password", ignoreCase = true)
                                    ) {
                                        "New password must be different from your current password."
                                    } else {
                                        "Unable to update password. Please try again."
                                    }
                                }
                            passwordSaving = false
                        }
                    }
                ) { Text(if (passwordSaving) "Saving..." else "Save", color = Color.Black) }
            },
            dismissButton = {
                TextButton(enabled = !passwordSaving, onClick = { showPasswordDialog = false }) { Text("Cancel", color = Color.Black) }
            },
            shape = RoundedCornerShape(28.dp),
            containerColor = Color.White
        )
    }

    if (showNameDialog) {
        AlertDialog(
            onDismissRequest = { if (!nameSaving) showNameDialog = false },
            icon = {
                Box(
                    modifier = Modifier.size(64.dp).clip(CircleShape)
                        .background(Color(0xFFFFE9A6)),
                    contentAlignment = Alignment.Center
                ) { Text("👤", fontSize = 30.sp) }
            },
            title = { Text("Change name", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = draftName,
                        onValueChange = { draftName = it; nameMessage = "" },
                        label = { Text("Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (nameMessage.isNotBlank()) {
                        Text(nameMessage, color = Color(0xFFB3261E), fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !nameSaving,
                    onClick = {
                        val updatedName = draftName.trim()
                        if (updatedName.isBlank()) {
                            nameMessage = "Name cannot be empty."
                            return@TextButton
                        }
                        if (updatedName.length > 30) {
                            nameMessage = "Name must be 30 characters or fewer."
                            return@TextButton
                        }
                        val currentProfile = profile
                        if (currentProfile == null) {
                            nameMessage = "Profile could not be loaded. Please try again."
                            return@TextButton
                        }
                        if (updatedName.equals(currentProfile.fullName.trim(), ignoreCase = true)) {
                            nameMessage = "New name must be different from your current name."
                            return@TextButton
                        }
                        nameSaving = true
                        scope.launch {
                            profileRepository.updateProfileDetails(
                                currentProfile.id,
                                updatedName,
                                darkMode
                            ).onSuccess {
                                name = updatedName
                                onSaved(it)
                                showNameDialog = false
                                Toast.makeText(context, "Name updated", Toast.LENGTH_SHORT).show()
                            }.onFailure {
                                nameMessage = it.message ?: "Name update failed"
                            }
                            nameSaving = false
                        }
                    }
                ) { Text(if (nameSaving) "Saving..." else "Save", color = Color.Black) }
            },
            dismissButton = {
                TextButton(enabled = !nameSaving, onClick = { showNameDialog = false }) { Text("Cancel", color = Color.Black) }
            },
            shape = RoundedCornerShape(28.dp),
            containerColor = Color.White
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { if (!deletingAccount) showDeleteDialog = false },
            title = { Text("Delete account?", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("This permanently deletes your profile, income, expenses, and other account data. This cannot be undone.")
                    if (deleteMessage.isNotBlank()) {
                        Text(deleteMessage, color = Color(0xFFB3261E), fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !deletingAccount,
                    onClick = {
                        deletingAccount = true
                        scope.launch {
                            authRepository.deleteAccount()
                                .onSuccess {
                                    showDeleteDialog = false
                                    Toast.makeText(context, "Account deleted", Toast.LENGTH_SHORT).show()
                                    onAccountDeleted()
                                }
                                .onFailure { deleteMessage = it.message ?: "Unable to delete account" }
                            deletingAccount = false
                        }
                    }
                ) { Text(if (deletingAccount) "Deleting..." else "Delete", color = Color(0xFFB3261E)) }
            },
            dismissButton = {
                TextButton(enabled = !deletingAccount, onClick = { showDeleteDialog = false }) { Text("Cancel", color = Color.Black) }
            }
        )
    }
}

@Composable
private fun HelpSupportScreen(userId: String?, onBack: () -> Unit) {
    val context = LocalContext.current
    var expandedQuestion by remember { mutableStateOf<Int?>(null) }
    Column(
        modifier = Modifier.fillMaxSize().moneeBackground()
            .verticalScroll(rememberScrollState()).padding(20.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                androidx.compose.material3.Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = ProfileText
                )
            }
            Text("Help & Support", color = ProfileText, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(20.dp))
        Text("Frequently asked questions", color = ProfileText, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(12.dp))
        val questions = listOf(
            "How can I quickly record an expense using a receipt?" to "Tap the + button on the dashboard, select Expense, and use the camera to snap your receipt. Monee's AI scanner automatically extracts the items, total amount, and tax so you can review and confirm the details before saving.",
            "How do I split a bill with friends who don't have the app?" to "Go to Split Bill, create a shared bill or group, and add participants—including unregistered contacts. You can split the total equally or assign individual items by percentage, and track who has paid or still owes a balance.",
            "How do I automate recurring income like my monthly salary?" to "Open Income, add a new record, and enable the Recurring option with your amount and payment schedule. Monee will log it automatically, and if you edit or delete the recurring rule, your past income history stays intact.",
            "How do budgets and group savings challenges work?" to "Set monthly spending limits by category in Budget to receive alerts when you near or exceed your limit. In Savings, create personal target goals with deadlines or invite friends to a shared group challenge to track everyone's combined progress.",
            "How can I view my financial trends or export a report?" to "Visit Analytics to compare your income, expenses, and savings across weekly, monthly, or custom date ranges. You can also export any report as a PDF file to download, print, or share."
        )
        questions.forEachIndexed { index, (question, answer) ->
            SupportInfo(question, answer, expandedQuestion == index) {
                expandedQuestion = if (expandedQuestion == index) null else index
            }
        }
        Spacer(Modifier.height(22.dp))
        Button(
            onClick = {
                val subject = "[Monee Support] Issue from User ${userId ?: "unknown"}"
                val body = "Please describe your issue here.\n\nDevice: Android\nApp version: v2.4.1"
                val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:support@monee.app"))
                    .putExtra(Intent.EXTRA_SUBJECT, subject)
                    .putExtra(Intent.EXTRA_TEXT, body)
                context.startActivity(intent)
            },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFD447), contentColor = Color(0xFF172033)),
            shape = RoundedCornerShape(16.dp)
        ) { Text("Contact support", fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun AboutMoneeScreen(onBack: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().moneeBackground()
            .verticalScroll(rememberScrollState()).padding(20.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                androidx.compose.material3.Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = ProfileText
                )
            }
            Text("About Monee", color = ProfileText, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(20.dp))
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                .background(if (MoneeThemeState.isDark) Color(0xFF3A321B) else Color(0xFFFFF7D6))
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Image(
                painter = painterResource(R.drawable.monee_logo),
                contentDescription = "Monee logo",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(16.dp))
            )
            Spacer(Modifier.height(10.dp))
            Text("Monee", color = ProfileText, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text("Your money, made smarter.", color = ProfileMuted, fontSize = 13.sp)
            Spacer(Modifier.height(14.dp))
            Text(
                "Monee helps you record income and expenses, manage recurring income, plan budgets, split bills, and understand your financial trends.",
                color = ProfileText,
                fontSize = 14.sp
            )
            Spacer(Modifier.height(14.dp))
            Text("Version 2.4.1", color = ProfileMuted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun SupportInfo(question: String, answer: String, expanded: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp).clip(RoundedCornerShape(14.dp))
            .background(ProfileCard).clickable(onClick = onClick).padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(question, color = ProfileText, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(if (expanded) "⌃" else "⌄", color = ProfileMuted, fontSize = 20.sp)
        }
        if (expanded) {
            Spacer(Modifier.height(8.dp))
            Text(answer, color = ProfileMuted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun SafeToSpendCard(amount: Double, percent: Int?, month: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (MoneeThemeState.isDark) Color(0xFF3A321B) else Color(0xFFFFF7D6))
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(Color(0xFFFFF0C2)),
            contentAlignment = Alignment.Center
        ) { Text("▣", color = Color(0xFF806500), fontSize = 18.sp) }

        Column(Modifier.padding(start = 12.dp)) {
            Text("$month Safe-to-Spend", color = ProfileMuted, fontSize = 10.sp)
            Text(String.format(Locale.US, "RM %,.2f", amount), color = ProfileText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.weight(1f))
        Text(
            if (percent == null) "No data" else "$percent% On Track",
            color = Color(0xFF8A5B20),
            fontSize = 10.sp,
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFFFFEBD2))
                .padding(horizontal = 9.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun ProfileItem(icon: String, title: String, trailing: String = "›", onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(ProfileCard)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(ProfileBlue),
            contentAlignment = Alignment.Center
        ) { Text(icon, color = ProfileText, fontSize = 16.sp) }
        Text(title, color = ProfileText, fontSize = 14.sp, modifier = Modifier.padding(start = 12.dp))
        Spacer(Modifier.weight(1f))
        Text(trailing, color = ProfileMuted, fontSize = 14.sp)
    }
}

@Preview(showBackground = true, showSystemUi = true, name = "Monee Profile Screen")
@Composable
private fun ProfileScreenPreview() {
    MiniProjectTheme {
        ProfileContent(
            name = "Alex Morgan",
            email = "alex.morgan@gmail.com",
            userId = null,
            avatarUrl = null,
            safeToSpendAmount = 0.0,
            safeToSpendPercent = null,
            safeToSpendMonth = "November",
            isUploadingAvatar = false,
            onChangeAvatar = { },
            onMyProfile = { },
            onHelpSupport = { },
            onAbout = { },
            onSignOut = { }
        )
    }
}
