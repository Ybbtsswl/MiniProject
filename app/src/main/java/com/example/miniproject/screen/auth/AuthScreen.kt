package com.example.miniproject.screen.auth


import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.miniproject.screen.componentUI.AuthField
import com.example.miniproject.screen.componentUI.ModeButton
import com.example.miniproject.screen.componentUI.PasswordField
import com.example.miniproject.data.AuthRequest
import com.example.miniproject.repository.AuthOutcome
import com.example.miniproject.offline.OfflineSync
import com.example.miniproject.ui.theme.MoneeCream
import com.example.miniproject.ui.theme.MoneeInk
import com.example.miniproject.ui.theme.MoneeMuted
import com.example.miniproject.ui.theme.MoneeSurface
import com.example.miniproject.ui.theme.MoneeYellowSoft
import kotlinx.coroutines.launch

private val Cream: Color get() = MoneeCream
private val Yellow = Color(0xFFFFD447)
private val Ink: Color get() = MoneeInk
private val Muted: Color get() = MoneeMuted
private val EmailPattern = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")

@Composable
fun AuthScreen(
    isRegister: Boolean,
    onModeChange: (Boolean) -> Unit,
    onSuccess: () -> Unit,
    onForgotPassword: () -> Unit,
    onRegistrationOtpRequired: (email: String, name: String) -> Unit,
    onAuthenticate: suspend (AuthRequest) -> Result<AuthOutcome>
) {
    var registerMode by rememberSaveable { mutableStateOf(isRegister) }
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var confirmPassword by rememberSaveable { mutableStateOf("") }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf("") }
    var isLoading by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    remember { OfflineSync.init(context); true }
    val loginProtection = remember {
        context.getSharedPreferences("monee_login_protection", 0)
    }
    var failedLoginAttempts by rememberSaveable {
        mutableStateOf(loginProtection.getInt("failed_attempts", 0))
    }
    var lockedUntilMillis by rememberSaveable {
        mutableStateOf(loginProtection.getLong("locked_until", 0L))
    }
    var remainingLockSeconds by rememberSaveable { mutableStateOf(0) }

    LaunchedEffect(lockedUntilMillis, registerMode) {
        if (!registerMode && lockedUntilMillis > System.currentTimeMillis()) {
            while (System.currentTimeMillis() < lockedUntilMillis) {
                remainingLockSeconds =
                    ((lockedUntilMillis - System.currentTimeMillis() + 999L) / 1000L)
                        .toInt()
                        .coerceAtLeast(0)
                kotlinx.coroutines.delay(1000)
            }
            failedLoginAttempts = 0
            lockedUntilMillis = 0L
            remainingLockSeconds = 0
            error = ""
            loginProtection.edit()
                .putInt("failed_attempts", 0)
                .putLong("locked_until", 0L)
                .apply()
        } else if (lockedUntilMillis <= System.currentTimeMillis()) {
            remainingLockSeconds = 0
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Cream)
    ) {
        Box(
            modifier = Modifier
                .size(180.dp)
                .align(Alignment.TopEnd)
                .padding(18.dp)
                .clip(CircleShape)
                .background(MoneeYellowSoft)
        )

        Box(
            modifier = Modifier
                .size(240.dp)
                .align(Alignment.BottomStart)
                .clip(CircleShape)
                .background(MoneeYellowSoft)
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 28.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(32.dp))

            Text(
                text = "monee",
                fontSize = 42.sp,
                fontWeight = FontWeight.Bold,
                color = Ink
            )

            Text(
                text = if (registerMode) {
                    "Create your smart finance account"
                } else {
                    "Welcome back to your smart finance companion"
                },
                color = Muted,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp, bottom = 28.dp)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MoneeSurface)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ModeButton(
                    label = "Log in",
                    selected = !registerMode,
                    onClick = { registerMode = false; onModeChange(false) },
                    modifier = Modifier.weight(1f)
                )

                ModeButton(
                    label = "Register",
                    selected = registerMode,
                    onClick = { registerMode = true; onModeChange(true) },
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            if (registerMode) {
                AuthField(
                    label = "Full name",
                    value = name,
                    onValueChange = {
                        name = it
                        error = ""
                    },
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Next
                )

                Spacer(modifier = Modifier.height(12.dp))
            }

            AuthField(
                label = "Email address",
                value = email,
                onValueChange = {
                    email = it
                    error = ""
                },
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Next
            )

            Spacer(modifier = Modifier.height(12.dp))

            PasswordField(
                label = "Password",
                value = password,
                onValueChange = {
                    password = if (registerMode) it.take(10) else it
                    error = ""
                },
                visible = passwordVisible,
                onToggle = { passwordVisible = !passwordVisible },
                imeAction = ImeAction.Next
            )

            if (registerMode) {
                Spacer(modifier = Modifier.height(12.dp))

                PasswordField(
                    label = "Confirm password",
                    value = confirmPassword,
                    onValueChange = {
                        confirmPassword = it.take(10)
                        error = ""
                    },
                    visible = passwordVisible,
                    onToggle = { passwordVisible = !passwordVisible },
                    imeAction = ImeAction.Done
                )
            }

            if (!registerMode) {
                TextButton(
                    onClick = {
                        onForgotPassword()
                    },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text(
                        text = "Forgot password?",
                        color = Ink,
                        fontSize = 13.sp
                    )
                }
            }

            if (registerMode) {
                Spacer(modifier = Modifier.height(12.dp))
            }

            if (error.isNotBlank()) {
                Text(
                    text = error,
                    color = Color(0xFFB3261E),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }

            if (!registerMode && remainingLockSeconds > 0) {
                Text(
                    text = "Too many failed login attempts. Try again in $remainingLockSeconds seconds.",
                    color = Color(0xFFB3261E),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }

            Button(
                onClick = {
                    if (!registerMode && remainingLockSeconds > 0) {
                        error = "Too many failed login attempts. Try again in $remainingLockSeconds seconds."
                        return@Button
                    }

                    val validationError = when {
                        !EmailPattern.matches(
                            email
                                .replace("\\u00A0", "")
                                .replace("\\u200B", "")
                                .trim()
                        ) -> {
                            "Please enter a valid email address."
                        }

                        password.length < 6 -> {
                            "Password must be at least 6 characters."
                        }

                        registerMode && password.length > 10 -> {
                            "Password must be 10 characters or fewer."
                        }

                        registerMode && confirmPassword.length > 10 -> {
                            "Password must be 10 characters or fewer."
                        }

                        registerMode && name.isBlank() -> {
                            "Please enter your name."
                        }

                        registerMode && name.trim().length > 30 -> {
                            "Name must be 30 characters or fewer."
                        }

                        registerMode && password != confirmPassword -> {
                            "Passwords do not match."
                        }

                        else -> ""
                    }

                    error = validationError

                    if (validationError.isBlank() && !isLoading) {
                        isLoading = true
                        scope.launch {
                            onAuthenticate(
                                AuthRequest(
                                    isRegister = registerMode,
                                    name = name.trim(),
                                    email = email.trim(),
                                    password = password
                                )
                            ).onSuccess { outcome ->
                                when (outcome) {
                                    AuthOutcome.SignedIn -> {
                                        if (!registerMode) {
                                            failedLoginAttempts = 0
                                            lockedUntilMillis = 0L
                                            remainingLockSeconds = 0
                                            loginProtection.edit()
                                                .putInt("failed_attempts", 0)
                                                .putLong("locked_until", 0L)
                                                .apply()
                                        }
                                        onSuccess()
                                    }
                                    AuthOutcome.RegistrationOtpRequired ->
                                        onRegistrationOtpRequired(email.trim(), name.trim())
                                }
                            }.onFailure { throwable ->
                                val message = throwable.message.orEmpty()
                                error = when {
                                    message.contains("Unable to resolve host", ignoreCase = true) ||
                                        message.contains("No address associated with hostname", ignoreCase = true) ||
                                        message.contains("UnknownHostException", ignoreCase = true) ||
                                        message.contains("failed to connect", ignoreCase = true) ||
                                        message.contains("timeout", ignoreCase = true) ||
                                        message.contains("network is unreachable", ignoreCase = true) -> {
                                        "No Internet Connection"
                                    }

                                    message.contains("email_address_invalid", ignoreCase = true) -> {
                                        "Supabase rejected this email. Use a real email address, not a test or example address."
                                    }

                                    message.contains("invalid_credentials", ignoreCase = true) -> {
                                        "Email or password is incorrect."
                                    }

                    message.contains("already registered", ignoreCase = true) ||
                        message.contains("user_already_exists", ignoreCase = true) ||
                        message.contains("email_exists", ignoreCase = true) -> {
                        "This email is already registered. Please log in instead."
                    }

                    else -> message.ifBlank {
                                        "Authentication failed. Please try again."
                                    }
                                }

                                if (!registerMode) {
                                    failedLoginAttempts += 1
                                    loginProtection.edit()
                                        .putInt("failed_attempts", failedLoginAttempts)
                                        .apply()

                                    if (failedLoginAttempts >= 5) {
                                        lockedUntilMillis = System.currentTimeMillis() + 120_000L
                                        remainingLockSeconds = 120
                                        loginProtection.edit()
                                            .putLong("locked_until", lockedUntilMillis)
                                            .apply()
                                        error = ""
                                    }
                                }
                            }
                            isLoading = false
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Yellow,
                    contentColor = Color(0xFF202020)
                ),
                enabled = !isLoading && (!registerMode || remainingLockSeconds == 0)
            ) {
                Text(
                    text = if (isLoading) "Please wait..." else if (registerMode) "Create account" else "Log in",
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            if (registerMode) {
                // Extra scroll room keeps the button reachable above the keyboard.
                Spacer(modifier = Modifier.height(120.dp))
            }

            Text(
                text = "Your money, made smarter.",
                color = Muted,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
fun WelcomeScreen(onSignOut: () -> Unit,
                  onEnterDashboard:()-> Unit) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Cream
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "monee",
                fontSize = 42.sp,
                fontWeight = FontWeight.Bold,
                color = Ink
            )

            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = "You’re all set!",
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = Ink
            )

            Text(
                text = "Your finance companion is ready.",
                color = Muted,
                modifier = Modifier.padding(top = 8.dp, bottom = 28.dp)
            )

            Button(
                onClick = onEnterDashboard,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Yellow,
                    contentColor = Color(0xFF202020)
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text(
                    text = "Go to Dashboard",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            }

            Button(
                onClick = onSignOut,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Yellow,
                    contentColor = Color(0xFF202020)
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text(
                    text = "Log out",
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
