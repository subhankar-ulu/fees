package com.example

import android.animation.ObjectAnimator
import android.os.Bundle
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.animation.doOnEnd
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.auth.signOut
import com.example.data.FeeTrackerRepository
import com.example.data.FilePendingPaymentStore
import com.example.data.FirestoreDatabaseConfig
import com.example.i18n.LocalAppStrings
import com.example.i18n.LocalizationCatalog
import com.example.model.AdminConfig
import com.example.model.AppLanguage
import com.example.model.UiState
import com.example.ui.FeeTrackerViewModel
import com.example.ui.components.ErrorStateCard
import com.example.ui.components.LoadingStateBox
import com.example.ui.screens.AdminPanelScreen
import com.example.ui.screens.ApprovalGateScreen
import com.example.ui.screens.AuthFlowScreen
import com.example.ui.screens.CompleteProfileScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.EmailVerificationGateScreen
import com.example.ui.screens.FeesScreen
import com.example.ui.screens.PendingRegistrationInput
import com.example.ui.screens.ReportsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.StudentsScreen
import com.example.ui.theme.FeeTrackerTheme
import com.example.ui.theme.MotionTokens
import com.example.ui.theme.rememberAnimatorDurationScale
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth

object AppDestinations {
    const val ROUTE_DASHBOARD = "dashboard"
    const val ROUTE_STUDENTS = "students"
    const val ROUTE_FEES = "fees"
    const val ROUTE_REPORTS = "reports"
    const val ROUTE_SETTINGS = "settings"
    const val ROUTE_ADMIN_PANEL = "admin_panel"
}

data class TopLevelDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val testTag: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        splashScreen.setOnExitAnimationListener { splashScreenView ->
            val scale = MotionTokens.readAnimatorDurationScale(this)
            if (scale <= 0f) {
                splashScreenView.remove()
                return@setOnExitAnimationListener
            }
            val durationMs = MotionTokens.scaledDuration(MotionTokens.DURATION_TAB_FADE_MS, scale).toLong()
            ObjectAnimator.ofFloat(splashScreenView.view, View.ALPHA, 1f, 0f).apply {
                interpolator = DecelerateInterpolator()
                duration = durationMs
                doOnEnd { splashScreenView.remove() }
                start()
            }
        }
        enableEdgeToEdge()
        setContent {
            FeeTrackerTheme {
                FeeTrackerRootApp()
            }
        }
    }
}

@Composable
fun FeeTrackerRootApp() {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    var authVerificationTick by remember { mutableStateOf(0) }
    var unauthLanguage by rememberSaveable { mutableStateOf(AppLanguage.ENGLISH) }
    var pendingRegDraft by remember { mutableStateOf<PendingRegistrationInput?>(null) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose {
            Firebase.auth.removeAuthStateListener(listener)
        }
    }

    val user = currentUser
    if (user == null) {
        val strings = LocalizationCatalog.forLanguage(unauthLanguage)
        CompositionLocalProvider(LocalAppStrings provides strings) {
            AuthFlowScreen(
                currentLanguage = unauthLanguage,
                onLanguageSelected = { unauthLanguage = it },
                onAuthenticatedWithNewProfile = { draft ->
                    pendingRegDraft = draft
                    currentUser = Firebase.auth.currentUser
                }
            )
        }
    } else {
        val uid = user.uid
        val email = AdminConfig.normalizeEmail(user.email)
        val isVerified = user.isEmailVerified
        // Key by uid + verification state so account switches immediately clear previous teacher's data
        // and recreate a clean ViewModel without leaking listeners across sessions.
        key(uid, isVerified, authVerificationTick) {
            AuthenticatedTeacherSession(
                uid = uid,
                email = email,
                isEmailVerified = isVerified,
                initialLanguage = unauthLanguage,
                pendingRegistrationDraft = pendingRegDraft,
                onClearPendingDraft = { pendingRegDraft = null },
                onEmailVerifiedReloaded = {
                    currentUser = Firebase.auth.currentUser
                    authVerificationTick++
                },
                onSignedOut = {
                    pendingRegDraft = null
                    currentUser = null
                }
            )
        }
    }
}

@Composable
fun AuthenticatedTeacherSession(
    uid: String,
    email: String,
    isEmailVerified: Boolean,
    initialLanguage: AppLanguage,
    pendingRegistrationDraft: PendingRegistrationInput?,
    onClearPendingDraft: () -> Unit,
    onEmailVerifiedReloaded: () -> Unit,
    onSignedOut: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: FeeTrackerViewModel = viewModel(
        key = "$uid:$isEmailVerified",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(
                    this[androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
                )
                val db = FirestoreDatabaseConfig.getDatabase(app)
                FeeTrackerViewModel(
                    repository = FeeTrackerRepository(db),
                    uid = uid,
                    email = email,
                    isEmailVerified = isEmailVerified,
                    pendingPaymentStore = FilePendingPaymentStore(app.filesDir)
                )
            }
        }
    )

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshLocalDateAndMonth()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val profileState by viewModel.profileState.collectAsStateWithLifecycle()
    val approvalState by viewModel.approvalState.collectAsStateWithLifecycle()
    val selectedLanguage by viewModel.selectedLanguage.collectAsStateWithLifecycle()

    val effectiveLang = if (profileState is UiState.Success && (profileState as UiState.Success).data != null) {
        selectedLanguage
    } else {
        initialLanguage
    }
    val strings = LocalizationCatalog.forLanguage(effectiveLang)

    val performSafeSignOut: () -> Unit = {
        signOut(
            credentialManager = credentialManager,
            scope = scope,
            onBeforeAuthSignOut = {
                viewModel.signOutAndClearLocalData()
            },
            onSignOutComplete = onSignedOut
        )
    }

    // If pendingRegistrationDraft was supplied right after Email/Password sign-up, auto-attempt profile creation once
    val currentProfileSuccess = profileState as? UiState.Success
    DisposableEffect(currentProfileSuccess?.data, pendingRegistrationDraft) {
        if (currentProfileSuccess != null && currentProfileSuccess.data == null && pendingRegistrationDraft != null) {
            viewModel.completeTeacherProfile(
                name = pendingRegistrationDraft.name,
                mobile = pendingRegistrationDraft.mobile,
                centreName = pendingRegistrationDraft.centreName,
                address = pendingRegistrationDraft.address
            ) { res ->
                if (res.isSuccess) {
                    onClearPendingDraft()
                }
            }
        }
        onDispose {}
    }

    val animatorScale = rememberAnimatorDurationScale()
    val gateStage = when (val pState = profileState) {
        is UiState.Loading -> "loading"
        is UiState.Error -> "error"
        is UiState.Success -> {
            val profile = pState.data
            if (profile == null) {
                "complete_profile"
            } else if (!isEmailVerified) {
                "verify_email"
            } else {
                val approvalRec = (approvalState as? UiState.Success)?.data
                val isUnlocked = viewModel.isWorkspaceUnlocked(profile, approvalRec, isEmailVerified)
                if (!isUnlocked) "approval_gate" else "workspace"
            }
        }
    }

    CompositionLocalProvider(LocalAppStrings provides strings) {
        AnimatedContent(
            targetState = gateStage,
            transitionSpec = {
                MotionTokens.tabFadeEnter(animatorScale) togetherWith
                    MotionTokens.tabFadeExit(animatorScale)
            },
            label = "session_gate_transition"
        ) { stage ->
            when (stage) {
                "loading" -> {
                    LoadingStateBox(label = "Loading teacher account...")
                }
                "error" -> {
                    val pError = profileState as? UiState.Error
                    ErrorStateCard(
                        message = pError?.message ?: "Failed to load teacher account",
                        onRetry = { viewModel.startCoreIdentityListeners() }
                    )
                }
                "complete_profile" -> {
                    CompleteProfileScreen(
                        email = email,
                        initialDraft = pendingRegistrationDraft,
                        onSaveProfile = { name, mobile, centre, addr, cb ->
                            viewModel.completeTeacherProfile(name, mobile, centre, addr) { res ->
                                if (res.isSuccess) onClearPendingDraft()
                                cb(res)
                            }
                        },
                        onSignOut = performSafeSignOut
                    )
                }
                "verify_email" -> {
                    EmailVerificationGateScreen(
                        email = email,
                        onVerifiedSuccess = onEmailVerifiedReloaded,
                        onSignOut = performSafeSignOut
                    )
                }
                "approval_gate" -> {
                    val profile = (profileState as? UiState.Success)?.data
                    val approvalRec = (approvalState as? UiState.Success)?.data
                    val effectiveStatus = viewModel.effectiveApprovalStatus(profile, approvalRec, isEmailVerified)
                    ApprovalGateScreen(
                        email = email,
                        teacherName = profile?.name.orEmpty(),
                        centreName = profile?.centreName.orEmpty(),
                        approvalStatus = effectiveStatus,
                        onRefreshStatus = { viewModel.startCoreIdentityListeners() },
                        onSignOut = performSafeSignOut
                    )
                }
                else -> {
                    ApprovedTeacherWorkspaceScaffold(
                        viewModel = viewModel,
                        onSignOut = performSafeSignOut
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApprovedTeacherWorkspaceScaffold(
    viewModel: FeeTrackerViewModel,
    onSignOut: () -> Unit
) {
    val strings = LocalAppStrings.current
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: AppDestinations.ROUTE_DASHBOARD

    val profileState by viewModel.profileState.collectAsStateWithLifecycle()
    val studentsState by viewModel.studentsState.collectAsStateWithLifecycle()
    val paymentsState by viewModel.paymentsState.collectAsStateWithLifecycle()
    val adminTeachersState by viewModel.adminTeachersState.collectAsStateWithLifecycle()
    val adminApprovalsState by viewModel.adminApprovalsState.collectAsStateWithLifecycle()
    val currentLocalDate by viewModel.currentLocalDate.collectAsStateWithLifecycle()
    val currentLocalMonth by viewModel.currentLocalMonth.collectAsStateWithLifecycle()
    val selectedBillingMonth by viewModel.selectedBillingMonth.collectAsStateWithLifecycle()
    val selectedLanguage by viewModel.selectedLanguage.collectAsStateWithLifecycle()
    val paymentDraft by viewModel.paymentDraft.collectAsStateWithLifecycle()
    val unresolvedIntents by viewModel.unresolvedPaymentIntents.collectAsStateWithLifecycle()

    val teacherProfile = (profileState as? UiState.Success)?.data

    // Five main destinations: Dashboard, Students, Fees, Reports, Settings
    // Plus Admin Panel entry shown ONLY to the two authorized verified administrators
    val destinations = remember(strings, viewModel.isVerifiedAdmin) {
        buildList {
            add(
                TopLevelDestination(
                    route = AppDestinations.ROUTE_DASHBOARD,
                    label = strings.navDashboard,
                    icon = Icons.Default.Dashboard,
                    testTag = "nav_dashboard"
                )
            )
            add(
                TopLevelDestination(
                    route = AppDestinations.ROUTE_STUDENTS,
                    label = strings.navStudents,
                    icon = Icons.Default.Groups,
                    testTag = "nav_students"
                )
            )
            add(
                TopLevelDestination(
                    route = AppDestinations.ROUTE_FEES,
                    label = strings.navFees,
                    icon = Icons.Default.Payments,
                    testTag = "nav_fees"
                )
            )
            add(
                TopLevelDestination(
                    route = AppDestinations.ROUTE_REPORTS,
                    label = strings.navReports,
                    icon = Icons.Default.Assessment,
                    testTag = "nav_reports"
                )
            )
            add(
                TopLevelDestination(
                    route = AppDestinations.ROUTE_SETTINGS,
                    label = strings.navSettings,
                    icon = Icons.Default.Settings,
                    testTag = "nav_settings"
                )
            )
            if (viewModel.isVerifiedAdmin) {
                add(
                    TopLevelDestination(
                        route = AppDestinations.ROUTE_ADMIN_PANEL,
                        label = strings.navAdminPanel,
                        icon = Icons.Default.AdminPanelSettings,
                        testTag = "nav_admin_panel"
                    )
                )
            }
        }
    }

    val navigateToTopLevel: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BackHandler(enabled = currentRoute != AppDestinations.ROUTE_DASHBOARD) {
        navigateToTopLevel(AppDestinations.ROUTE_DASHBOARD)
    }

    val configuration = LocalConfiguration.current
    val isWideScreen = configuration.screenWidthDp >= 600

    val activeTitle = destinations.firstOrNull { it.route == currentRoute }?.label ?: strings.appName

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = activeTitle,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                actions = {
                    if (viewModel.isVerifiedAdmin && currentRoute != AppDestinations.ROUTE_ADMIN_PANEL) {
                        IconButton(
                            onClick = { navigateToTopLevel(AppDestinations.ROUTE_ADMIN_PANEL) },
                            modifier = Modifier.testTag("top_bar_admin_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.AdminPanelSettings,
                                contentDescription = strings.navAdminPanel
                            )
                        }
                    }
                    IconButton(
                        onClick = onSignOut,
                        modifier = Modifier.testTag("top_bar_sign_out_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Logout,
                            contentDescription = strings.signOutButton
                        )
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            if (!isWideScreen) {
                NavigationBar(
                    modifier = Modifier.testTag("bottom_navigation_bar")
                ) {
                    destinations.forEach { dest ->
                        NavigationBarItem(
                            selected = currentRoute == dest.route,
                            onClick = { navigateToTopLevel(dest.route) },
                            icon = { Icon(dest.icon, contentDescription = dest.label) },
                            label = {
                                Text(
                                    text = dest.label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            modifier = Modifier.testTag(dest.testTag)
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (isWideScreen) {
                NavigationRail(
                    modifier = Modifier.testTag("side_navigation_rail")
                ) {
                    destinations.forEach { dest ->
                        NavigationRailItem(
                            selected = currentRoute == dest.route,
                            onClick = { navigateToTopLevel(dest.route) },
                            icon = { Icon(dest.icon, contentDescription = dest.label) },
                            label = { Text(dest.label) },
                            modifier = Modifier.testTag(dest.testTag)
                        )
                    }
                }
            }

            val animatorScale = rememberAnimatorDurationScale()
            Box(modifier = Modifier.fillMaxSize()) {
                NavHost(
                    navController = navController,
                    startDestination = AppDestinations.ROUTE_DASHBOARD,
                    enterTransition = { MotionTokens.tabFadeEnter(animatorScale) },
                    exitTransition = { MotionTokens.tabFadeExit(animatorScale) },
                    popEnterTransition = { MotionTokens.tabFadeEnter(animatorScale) },
                    popExitTransition = { MotionTokens.tabFadeExit(animatorScale) },
                    modifier = Modifier.fillMaxSize()
                ) {
                    composable(AppDestinations.ROUTE_DASHBOARD) {
                        DashboardScreen(
                            teacherProfile = teacherProfile,
                            studentsState = studentsState,
                            paymentsState = paymentsState,
                            currentMonth = currentLocalMonth,
                            todayDate = currentLocalDate,
                            onRetryLoad = { viewModel.startCoreIdentityListeners() },
                            onNavigateToStudents = { navigateToTopLevel(AppDestinations.ROUTE_STUDENTS) },
                            onNavigateToFees = { navigateToTopLevel(AppDestinations.ROUTE_FEES) },
                            onNavigateToReports = { navigateToTopLevel(AppDestinations.ROUTE_REPORTS) }
                        )
                    }

                    composable(AppDestinations.ROUTE_STUDENTS) {
                        StudentsScreen(
                            teacherProfile = teacherProfile,
                            studentsState = studentsState,
                            currentLocalMonth = currentLocalMonth,
                            currentLocalDate = currentLocalDate,
                            onRetryLoad = { viewModel.startCoreIdentityListeners() },
                            onAddStudent = { name, roll, cls, batch, phone, fee, admDate, active, photo, cb ->
                                viewModel.addStudent(name, roll, cls, batch, phone, fee, admDate, active, photo, cb)
                            },
                            onUpdateStudent = { stu, name, roll, cls, batch, phone, fee, feeEff, admDate, active, statusEff, photo, cb ->
                                viewModel.updateStudent(
                                    stu, name, roll, cls, batch, phone,
                                    fee, feeEff, admDate, active, statusEff, photo, cb
                                )
                            },
                            onToggleStudentActive = { stu, newActive, effMonth, cb ->
                                viewModel.toggleStudentStatus(stu, newActive, effMonth, cb)
                            },
                            onDeleteStudentPermanently = { stuId, cb ->
                                viewModel.deleteStudentPermanently(stuId, cb)
                            }
                        )
                    }

                    composable(AppDestinations.ROUTE_FEES) {
                        FeesScreen(
                            teacherProfile = teacherProfile,
                            studentsState = studentsState,
                            paymentsState = paymentsState,
                            selectedBillingMonth = selectedBillingMonth,
                            todayDate = currentLocalDate,
                            paymentDraft = paymentDraft,
                            unresolvedIntents = unresolvedIntents,
                            onShiftMonth = { delta -> viewModel.shiftSelectedBillingMonth(delta) },
                            onRetryLoad = { viewModel.startCoreIdentityListeners() },
                            onOpenNewPaymentIntent = { student, month, suggestedAmt ->
                                viewModel.openNewPaymentIntent(student, month, suggestedAmt)
                            },
                            onOpenExistingPendingIntent = { intent ->
                                viewModel.openExistingPendingIntent(intent)
                            },
                            onUpdatePaymentDraftField = { amt, date, mode, note ->
                                viewModel.updatePaymentDraftField(amt, date, mode, note)
                            },
                            onSubmitPaymentDraft = { student, onConfirmed ->
                                viewModel.submitPaymentDraft(student, onConfirmed)
                            },
                            onResolveOrRetryPendingIntent = { reqId, onConfirmed ->
                                viewModel.resolveOrRetryPendingIntent(reqId, onConfirmed)
                            },
                            onDiscardPendingIntent = { reqId ->
                                viewModel.discardPendingIntent(reqId)
                            },
                            onRemoveSingleInstallment = { paymentId, cb ->
                                viewModel.removeSingleInstallment(paymentId, cb)
                            },
                            onRemoveAllInstallmentsForStudentMonth = { studentId, month, list, cb ->
                                viewModel.removeAllInstallmentsForStudentMonth(studentId, month, list, cb)
                            },
                            onNavigateToStudents = { navigateToTopLevel(AppDestinations.ROUTE_STUDENTS) }
                        )
                    }

                    composable(AppDestinations.ROUTE_REPORTS) {
                        ReportsScreen(
                            teacherProfile = teacherProfile,
                            studentsState = studentsState,
                            paymentsState = paymentsState,
                            selectedBillingMonth = selectedBillingMonth,
                            currentLocalMonth = currentLocalMonth,
                            todayDate = currentLocalDate,
                            onShiftMonth = { delta -> viewModel.shiftSelectedBillingMonth(delta) },
                            onRetryLoad = { viewModel.startCoreIdentityListeners() }
                        )
                    }

                    composable(AppDestinations.ROUTE_SETTINGS) {
                        SettingsScreen(
                            teacherProfile = teacherProfile,
                            currentLanguage = selectedLanguage,
                            onLanguageChanged = { lang -> viewModel.setLanguage(lang) },
                            onSaveSettings = { name, mobile, centre, addr, tag, photo, banner, curr, defFee, dueDay, lang, cb ->
                                viewModel.saveSettings(
                                    name, mobile, centre, addr, tag, photo, banner,
                                    curr, defFee, dueDay, lang, cb
                                )
                            },
                            onSignOut = onSignOut
                        )
                    }

                    composable(AppDestinations.ROUTE_ADMIN_PANEL) {
                        AdminPanelScreen(
                            isVerifiedAdmin = viewModel.isVerifiedAdmin,
                            teachersState = adminTeachersState,
                            approvalsState = adminApprovalsState,
                            onRetryLoad = { viewModel.startCoreIdentityListeners() },
                            onAdminSetApproval = { targetEmail, targetUid, newStatus, note, cb ->
                                viewModel.adminUpdateApproval(targetEmail, targetUid, newStatus, note, cb)
                            }
                        )
                    }
                }
            }
        }
    }
}
