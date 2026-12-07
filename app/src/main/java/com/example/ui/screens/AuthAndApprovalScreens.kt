package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.PendingActions
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.auth.EmailAuthBridge
import com.example.auth.GoogleSignInButton
import com.example.i18n.LocalAppStrings
import com.example.model.AdminConfig
import com.example.model.AppLanguage
import com.example.model.ApprovalStatus
import com.example.ui.components.ApprovalStatusBadge
import com.example.ui.theme.MotionTokens
import com.example.ui.theme.StatusDueBg
import com.example.ui.theme.StatusDueText
import com.example.ui.theme.StatusPaidBg
import com.example.ui.theme.StatusPaidText
import com.example.ui.theme.rememberAnimatorDurationScale
import kotlinx.coroutines.launch

enum class UnauthStep {
    WELCOME,
    SIGN_IN,
    SIGN_UP,
    FORGOT_PASSWORD
}

data class PendingRegistrationInput(
    val name: String,
    val mobile: String,
    val centreName: String,
    val address: String
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LanguageSelectorBar(
    currentLanguage: AppLanguage,
    onLanguageSelected: (AppLanguage) -> Unit,
    modifier: Modifier = Modifier
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
    ) {
        AppLanguage.entries.forEach { lang ->
            FilterChip(
                selected = currentLanguage == lang,
                onClick = { onLanguageSelected(lang) },
                label = { Text(lang.nativeLabel) },
                modifier = Modifier.testTag("lang_chip_${lang.code}")
            )
        }
    }
}

@Composable
fun AuthFlowScreen(
    currentLanguage: AppLanguage,
    onLanguageSelected: (AppLanguage) -> Unit,
    onAuthenticatedWithNewProfile: (PendingRegistrationInput?) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val scope = rememberCoroutineScope()

    var step by rememberSaveable { mutableStateOf(UnauthStep.WELCOME) }
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }

    var teacherName by rememberSaveable { mutableStateOf("") }
    var mobileNumber by rememberSaveable { mutableStateOf("") }
    var centreName by rememberSaveable { mutableStateOf("") }
    var address by rememberSaveable { mutableStateOf("") }

    var isLoading by rememberSaveable { mutableStateOf(false) }
    var errorMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var infoMessage by rememberSaveable { mutableStateOf<String?>(null) }

    BackHandler(enabled = step != UnauthStep.WELCOME) {
        errorMessage = null
        infoMessage = null
        step = when (step) {
            UnauthStep.FORGOT_PASSWORD -> UnauthStep.SIGN_IN
            else -> UnauthStep.WELCOME
        }
    }

    BoxWithConstraints(
        contentAlignment = Alignment.TopCenter,
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        val isCompactWidth = maxWidth < 360.dp
        val isWelcome = step == UnauthStep.WELCOME
        val logoSize = when {
            isWelcome && isCompactWidth -> 58.dp
            isWelcome -> 68.dp
            isCompactWidth -> 48.dp
            else -> 56.dp
        }
        val outerHorizontalPadding = if (isCompactWidth) 14.dp else 20.dp
        val headerVerticalPadding = if (isWelcome) 20.dp else 14.dp

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = outerHorizontalPadding, vertical = 16.dp)
        ) {
            LanguageSelectorBar(
                currentLanguage = currentLanguage,
                onLanguageSelected = onLanguageSelected
            )

            Spacer(modifier = Modifier.height(if (isWelcome) 14.dp else 10.dp))

            // Brand Header Card with official Fee Tracker logo above title
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primary
                ),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize()
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = headerVerticalPadding)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.fee_tracker_logo),
                        contentDescription = strings.appName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(logoSize)
                            .clip(RoundedCornerShape(16.dp))
                            .border(
                                width = 1.5.dp,
                                color = Color(0xFFFCF1DB).copy(alpha = 0.45f),
                                shape = RoundedCornerShape(16.dp)
                            )
                            .testTag("auth_brand_logo")
                    )
                    Spacer(modifier = Modifier.height(if (isWelcome) 12.dp else 8.dp))
                    Text(
                        text = strings.appName,
                        style = if (isWelcome) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("auth_brand_title")
                    )
                    if (isWelcome) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = strings.welcomeSubtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.9f),
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(if (isWelcome) 18.dp else 14.dp))

            val animatorScale = rememberAnimatorDurationScale()

            AnimatedVisibility(
                visible = !errorMessage.isNullOrBlank(),
                enter = MotionTokens.inlineExpandEnter(animatorScale),
                exit = MotionTokens.inlineShrinkExit(animatorScale)
            ) {
                Surface(
                    color = StatusDueBg,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                        .testTag("auth_error_banner")
                ) {
                    Text(
                        text = errorMessage.orEmpty(),
                        color = StatusDueText,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            AnimatedVisibility(
                visible = !infoMessage.isNullOrBlank(),
                enter = MotionTokens.inlineExpandEnter(animatorScale),
                exit = MotionTokens.inlineShrinkExit(animatorScale)
            ) {
                Surface(
                    color = StatusPaidBg,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                        .testTag("auth_info_banner")
                ) {
                    Text(
                        text = infoMessage.orEmpty(),
                        color = StatusPaidText,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(MotionTokens.tweenOrSnap(MotionTokens.DURATION_STANDARD_MS, animatorScale))
            ) {
                AnimatedContent(
                    targetState = step,
                    transitionSpec = {
                        val rank = { s: UnauthStep ->
                            when (s) {
                                UnauthStep.WELCOME -> 0
                                UnauthStep.SIGN_IN, UnauthStep.SIGN_UP -> 1
                                UnauthStep.FORGOT_PASSWORD -> 2
                            }
                        }
                        val forward = rank(targetState) >= rank(initialState)
                        MotionTokens.directionalContentTransform(forward = forward, scale = animatorScale)
                    },
                    label = "auth_step_transition"
                ) { animatedStep ->
                    Column(
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp)
                    ) {
                        when (animatedStep) {
                        UnauthStep.WELCOME -> {
                            Button(
                                onClick = {
                                    errorMessage = null
                                    infoMessage = null
                                    step = UnauthStep.SIGN_IN
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("welcome_sign_in_button")
                            ) {
                                Text(strings.signInTitle, fontWeight = FontWeight.Bold)
                            }

                            OutlinedButton(
                                onClick = {
                                    errorMessage = null
                                    infoMessage = null
                                    step = UnauthStep.SIGN_UP
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("welcome_sign_up_button")
                            ) {
                                Text(strings.signUpTitle, fontWeight = FontWeight.Bold)
                            }

                            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                            GoogleSignInButton(
                                label = strings.signInWithGoogleButton,
                                onAuthSuccess = { onAuthenticatedWithNewProfile(null) },
                                onAuthError = { msg -> errorMessage = msg },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                            )
                        }

                        UnauthStep.SIGN_IN -> {
                            Text(
                                text = strings.signInTitle,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )

                            OutlinedTextField(
                                value = email,
                                onValueChange = { email = it },
                                label = { Text(strings.emailLabel) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("sign_in_email_input")
                            )

                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                label = { Text(strings.passwordLabel) },
                                singleLine = true,
                                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                        Icon(
                                            imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = "Toggle password visibility"
                                        )
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("sign_in_password_input")
                            )

                            Row(
                                horizontalArrangement = Arrangement.End,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                TextButton(
                                    onClick = {
                                        errorMessage = null
                                        infoMessage = null
                                        step = UnauthStep.FORGOT_PASSWORD
                                    },
                                    modifier = Modifier.testTag("forgot_password_button")
                                ) {
                                    Text(strings.forgotPasswordButton)
                                }
                            }

                            Button(
                                onClick = {
                                    val cleanEmail = AdminConfig.normalizeEmail(email)
                                    if (cleanEmail.isBlank() || password.isBlank()) {
                                        errorMessage = "Please enter both email and password."
                                        return@Button
                                    }
                                    isLoading = true
                                    errorMessage = null
                                    scope.launch {
                                        val res = EmailAuthBridge.signInWithEmail(cleanEmail, password)
                                        isLoading = false
                                        res.fold(
                                            onSuccess = { onAuthenticatedWithNewProfile(null) },
                                            onFailure = { err ->
                                                errorMessage = err.localizedMessage ?: "Sign in failed."
                                            }
                                        )
                                    }
                                },
                                enabled = !isLoading,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("sign_in_submit_button")
                            ) {
                                if (isLoading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Text(strings.signInButton, fontWeight = FontWeight.Bold)
                                }
                            }

                            GoogleSignInButton(
                                label = strings.signInWithGoogleButton,
                                onAuthSuccess = { onAuthenticatedWithNewProfile(null) },
                                onAuthError = { msg -> errorMessage = msg },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                            )

                            TextButton(
                                onClick = {
                                    errorMessage = null
                                    infoMessage = null
                                    step = UnauthStep.SIGN_UP
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("switch_to_sign_up_button")
                            ) {
                                Text(strings.switchToSignUp)
                            }
                        }

                        UnauthStep.SIGN_UP -> {
                            Text(
                                text = strings.signUpTitle,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )

                            OutlinedTextField(
                                value = teacherName,
                                onValueChange = { teacherName = it },
                                label = { Text(strings.teacherNameLabel) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("sign_up_name_input")
                            )

                            OutlinedTextField(
                                value = email,
                                onValueChange = { email = it },
                                label = { Text(strings.emailLabel) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("sign_up_email_input")
                            )

                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                label = { Text(strings.passwordLabel) },
                                singleLine = true,
                                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                        Icon(
                                            imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = "Toggle password visibility"
                                        )
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("sign_up_password_input")
                            )

                            OutlinedTextField(
                                value = mobileNumber,
                                onValueChange = { mobileNumber = it },
                                label = { Text(strings.mobileNumberLabel) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("sign_up_mobile_input")
                            )

                            OutlinedTextField(
                                value = centreName,
                                onValueChange = { centreName = it },
                                label = { Text(strings.centreNameLabel) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("sign_up_centre_input")
                            )

                            OutlinedTextField(
                                value = address,
                                onValueChange = { address = it },
                                label = { Text(strings.addressOptionalLabel) },
                                maxLines = 2,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("sign_up_address_input")
                            )

                            Button(
                                onClick = {
                                    val cleanEmail = AdminConfig.normalizeEmail(email)
                                    when {
                                        teacherName.trim().isEmpty() -> errorMessage = "Teacher name is required."
                                        cleanEmail.isEmpty() || !cleanEmail.contains("@") -> errorMessage = "Enter a valid email address."
                                        password.length < 6 -> errorMessage = "Password must be at least 6 characters."
                                        mobileNumber.trim().isEmpty() -> errorMessage = "Mobile number is required."
                                        centreName.trim().isEmpty() -> errorMessage = "Centre name is required."
                                        else -> {
                                            isLoading = true
                                            errorMessage = null
                                            val pendingInput = PendingRegistrationInput(
                                                name = teacherName.trim(),
                                                mobile = mobileNumber.trim(),
                                                centreName = centreName.trim(),
                                                address = address.trim()
                                            )
                                            scope.launch {
                                                val res = EmailAuthBridge.registerWithEmail(cleanEmail, password)
                                                isLoading = false
                                                res.fold(
                                                    onSuccess = {
                                                        onAuthenticatedWithNewProfile(pendingInput)
                                                    },
                                                    onFailure = { err ->
                                                        errorMessage = err.localizedMessage ?: "Registration failed."
                                                    }
                                                )
                                            }
                                        }
                                    }
                                },
                                enabled = !isLoading,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("sign_up_submit_button")
                            ) {
                                if (isLoading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Text(strings.signUpButton, fontWeight = FontWeight.Bold)
                                }
                            }

                            TextButton(
                                onClick = {
                                    errorMessage = null
                                    infoMessage = null
                                    step = UnauthStep.SIGN_IN
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("switch_to_sign_in_button")
                            ) {
                                Text(strings.switchToSignIn)
                            }
                        }

                        UnauthStep.FORGOT_PASSWORD -> {
                            Text(
                                text = strings.forgotPasswordButton,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )

                            OutlinedTextField(
                                value = email,
                                onValueChange = { email = it },
                                label = { Text(strings.emailLabel) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("reset_password_email_input")
                            )

                            Button(
                                onClick = {
                                    val cleanEmail = AdminConfig.normalizeEmail(email)
                                    if (cleanEmail.isBlank()) {
                                        errorMessage = "Please enter your email address."
                                        return@Button
                                    }
                                    isLoading = true
                                    errorMessage = null
                                    scope.launch {
                                        val res = EmailAuthBridge.sendPasswordReset(cleanEmail)
                                        isLoading = false
                                        res.fold(
                                            onSuccess = { infoMessage = strings.resetPasswordSent },
                                            onFailure = { err -> errorMessage = err.localizedMessage ?: "Failed to send reset link." }
                                        )
                                    }
                                },
                                enabled = !isLoading,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("reset_password_submit_button")
                            ) {
                                Text(strings.forgotPasswordButton, fontWeight = FontWeight.Bold)
                            }

                            TextButton(
                                onClick = { step = UnauthStep.SIGN_IN },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(strings.switchToSignIn)
                            }
                        }
                    }
                    }
                }
            }
        }
    }
}

/**
 * Shown when Firebase Authentication succeeded (or Google Sign-In completed) but `teachers/{uid}` profile
 * is not yet saved in Firestore. Allows the signed-in teacher to finish registration without creating a second account.
 */
@Composable
fun CompleteProfileScreen(
    email: String,
    initialDraft: PendingRegistrationInput?,
    onSaveProfile: (name: String, mobile: String, centreName: String, address: String, onDone: (Result<Unit>) -> Unit) -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    var name by rememberSaveable { mutableStateOf(initialDraft?.name ?: "") }
    var mobile by rememberSaveable { mutableStateOf(initialDraft?.mobile ?: "") }
    var centreName by rememberSaveable { mutableStateOf(initialDraft?.centreName ?: "") }
    var address by rememberSaveable { mutableStateOf(initialDraft?.address ?: "") }
    var isSaving by rememberSaveable { mutableStateOf(false) }
    var errorMsg by rememberSaveable { mutableStateOf<String?>(null) }

    Box(
        contentAlignment = Alignment.TopCenter,
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(20.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.School,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(36.dp)
                    )
                    Text(
                        text = strings.completeProfileTitle,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${strings.completeProfileSubtitle}\n($email)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    val animatorScale = rememberAnimatorDurationScale()
                    AnimatedVisibility(
                        visible = !errorMsg.isNullOrBlank(),
                        enter = MotionTokens.inlineExpandEnter(animatorScale),
                        exit = MotionTokens.inlineShrinkExit(animatorScale)
                    ) {
                        Surface(
                            color = StatusDueBg,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = errorMsg.orEmpty(),
                                color = StatusDueText,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text(strings.teacherNameLabel) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("complete_profile_name_input")
                    )

                    OutlinedTextField(
                        value = mobile,
                        onValueChange = { mobile = it },
                        label = { Text(strings.mobileNumberLabel) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("complete_profile_mobile_input")
                    )

                    OutlinedTextField(
                        value = centreName,
                        onValueChange = { centreName = it },
                        label = { Text(strings.centreNameLabel) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("complete_profile_centre_input")
                    )

                    OutlinedTextField(
                        value = address,
                        onValueChange = { address = it },
                        label = { Text(strings.addressOptionalLabel) },
                        maxLines = 2,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("complete_profile_address_input")
                    )

                    Button(
                        onClick = {
                            if (name.trim().isEmpty() || mobile.trim().isEmpty() || centreName.trim().isEmpty()) {
                                errorMsg = "Teacher name, mobile number, and centre name are required."
                                return@Button
                            }
                            isSaving = true
                            errorMsg = null
                            onSaveProfile(name.trim(), mobile.trim(), centreName.trim(), address.trim()) { res ->
                                isSaving = false
                                res.onFailure { err ->
                                    errorMsg = err.localizedMessage ?: "Failed to save teacher profile."
                                }
                            }
                        },
                        enabled = !isSaving,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("complete_profile_save_button")
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Text(strings.saveProfileButton, fontWeight = FontWeight.Bold)
                        }
                    }

                    OutlinedButton(
                        onClick = onSignOut,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("complete_profile_sign_out_button")
                    ) {
                        Text(strings.signOutButton)
                    }
                }
            }
        }
    }
}

@Composable
fun EmailVerificationGateScreen(
    email: String,
    onVerifiedSuccess: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val scope = rememberCoroutineScope()
    var isBusy by rememberSaveable { mutableStateOf(false) }
    var feedbackMessage by rememberSaveable { mutableStateOf<String?>(null) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(20.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth()
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.padding(24.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.MarkEmailRead,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(48.dp)
                )
                Text(
                    text = strings.verifyEmailTitle,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = email,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = strings.verifyEmailSubtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                val animatorScale = rememberAnimatorDurationScale()
                AnimatedVisibility(
                    visible = !feedbackMessage.isNullOrBlank(),
                    enter = MotionTokens.inlineExpandEnter(animatorScale),
                    exit = MotionTokens.inlineShrinkExit(animatorScale)
                ) {
                    Text(
                        text = feedbackMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center
                    )
                }

                Button(
                    onClick = {
                        isBusy = true
                        feedbackMessage = null
                        scope.launch {
                            val res = EmailAuthBridge.reloadCurrentUser()
                            isBusy = false
                            res.fold(
                                onSuccess = { verified ->
                                    if (verified) {
                                        onVerifiedSuccess()
                                    } else {
                                        feedbackMessage = "Email not verified yet. Please click the link in your inbox."
                                    }
                                },
                                onFailure = { err ->
                                    feedbackMessage = err.localizedMessage ?: "Failed to refresh verification state."
                                }
                            )
                        }
                    },
                    enabled = !isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("verify_email_refresh_button")
                ) {
                    Text(strings.checkVerificationButton, fontWeight = FontWeight.Bold)
                }

                OutlinedButton(
                    onClick = {
                        isBusy = true
                        scope.launch {
                            val res = EmailAuthBridge.resendEmailVerification()
                            isBusy = false
                            feedbackMessage = res.fold(
                                onSuccess = { "Verification email sent to $email." },
                                onFailure = { it.localizedMessage ?: "Could not resend verification email." }
                            )
                        }
                    },
                    enabled = !isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("verify_email_resend_button")
                ) {
                    Text(strings.resendVerificationButton)
                }

                TextButton(
                    onClick = onSignOut,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("verify_email_sign_out_button")
                ) {
                    Text(strings.signOutButton)
                }
            }
        }
    }
}

@Composable
fun ApprovalGateScreen(
    email: String,
    teacherName: String,
    centreName: String,
    approvalStatus: ApprovalStatus,
    onRefreshStatus: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current

    val (icon, title, subtitle) = when (approvalStatus) {
        ApprovalStatus.REJECTED -> Triple(
            Icons.Default.Lock,
            strings.rejectedApprovalTitle,
            strings.rejectedApprovalSubtitle
        )
        ApprovalStatus.REVOKED -> Triple(
            Icons.Default.Lock,
            strings.revokedApprovalTitle,
            strings.revokedApprovalSubtitle
        )
        else -> Triple(
            Icons.Default.PendingActions,
            strings.pendingApprovalTitle,
            strings.pendingApprovalSubtitle
        )
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(20.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .testTag("approval_gate_card")
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.padding(24.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(48.dp)
                )

                ApprovalStatusBadge(status = approvalStatus)

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )

                if (teacherName.isNotBlank() || centreName.isNotBlank()) {
                    Text(
                        text = "$teacherName • $centreName\n($email)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center
                    )
                }

                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Button(
                    onClick = onRefreshStatus,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("pending_approval_refresh_button")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(strings.refreshStatusButton, fontWeight = FontWeight.Bold)
                }

                OutlinedButton(
                    onClick = onSignOut,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("pending_approval_sign_out_button")
                ) {
                    Text(strings.signOutButton)
                }
            }
        }
    }
}
