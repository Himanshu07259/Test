package com.example.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.AppContainer
import com.example.MainActivity
import com.example.auth.authStateFlow
import com.example.auth.signOut
import com.example.model.ReadingPreferences
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.ReaderScreen
import com.example.ui.theme.ScholarInkTheme
import com.example.viewmodel.LibraryViewModel
import com.example.viewmodel.ReaderViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URLDecoder
import java.net.URLEncoder

private const val ROUTE_LIBRARY = "library"
private const val ROUTE_READER = "reader/{docId}"

@Composable
fun ScholarInkApp(
    container: AppContainer,
    initialDocId: String? = null,
    isStandaloneWindow: Boolean = false,
    onFinishStandaloneWindow: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { lazy { CredentialManager.create(context) } }

    var authResolved by remember { mutableStateOf(false) }
    var authUser by remember { mutableStateOf<FirebaseUser?>(null) }

    LaunchedEffect(Unit) {
        val current = withContext(Dispatchers.IO) { Firebase.auth.currentUser }
        authUser = current
        authResolved = true
        Firebase.auth.authStateFlow().collect { user ->
            authUser = user
            authResolved = true
        }
    }

    val uid = authUser?.uid
    val systemDark = isSystemInDarkTheme()

    if (!authResolved) {
        ScholarInkTheme(darkTheme = systemDark) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            )
        }
    } else if (uid == null) {
        ScholarInkTheme(darkTheme = systemDark) {
            AuthScreen(
                authScope = scope,
                onAuthSuccess = {
                    // authStateFlow updates automatically via FirebaseAuth listener
                }
            )
        }
    } else {
        key(uid) {
            val prefs by remember(uid) {
                container.syncCoordinator.observePreferences(uid)
            }.collectAsStateWithLifecycle(initialValue = ReadingPreferences(userId = uid))

            LaunchedEffect(uid) {
                container.syncCoordinator.acquireSession(uid)
            }

            DisposableEffect(uid) {
                onDispose {
                    container.syncCoordinator.releaseSession(uid)
                }
            }

            ScholarInkTheme(darkTheme = prefs.darkStudyTheme || systemDark) {
                val navController = rememberNavController()
                val startRoute = remember(initialDocId) {
                    if (!initialDocId.isNullOrBlank()) {
                        "reader/${URLEncoder.encode(initialDocId, "UTF-8")}"
                    } else {
                        ROUTE_LIBRARY
                    }
                }
                LaunchedEffect(initialDocId) {
                    if (!initialDocId.isNullOrBlank()) {
                        val target = "reader/${URLEncoder.encode(initialDocId, "UTF-8")}"
                        if (navController.currentBackStackEntry?.destination?.route != ROUTE_READER) {
                            navController.navigate(target) {
                                launchSingleTop = true
                            }
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = startRoute
                ) {
                    composable(ROUTE_LIBRARY) {
                        val libraryViewModel: LibraryViewModel = viewModel(
                            key = "library_$uid",
                            factory = viewModelFactory {
                                initializer {
                                    LibraryViewModel(
                                        userId = uid,
                                        syncCoordinator = container.syncCoordinator,
                                        pdfManager = container.pdfManager
                                    )
                                }
                            }
                        )
                        LibraryScreen(
                            viewModel = libraryViewModel,
                            userEmail = authUser?.email,
                            currentDeviceId = container.syncCoordinator.currentDeviceId,
                            driveAuthHelper = container.driveAuthHelper,
                            onDriveAuthorized = {
                                container.syncCoordinator.refreshDriveAuthorizationAsync()
                            },
                            onOpenDocument = { docId ->
                                val encoded = URLEncoder.encode(docId, "UTF-8")
                                if (prefs.openMultipleWindows) {
                                    val intent = Intent(context, MainActivity::class.java).apply {
                                        action = Intent.ACTION_VIEW
                                        data = Uri.parse("scholarink://document/$encoded")
                                        putExtra(MainActivity.EXTRA_DOC_ID, docId)
                                        putExtra(MainActivity.EXTRA_MULTI_WINDOW, true)
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
                                    }
                                    context.startActivity(intent)
                                } else {
                                    navController.navigate("reader/$encoded")
                                }
                            },
                            onSignOut = {
                                signOut(
                                    credentialManager = credentialManager.value,
                                    scope = scope,
                                    beforeSignOut = {
                                        container.syncCoordinator.stopSession()
                                        container.driveAuthHelper.clearToken()
                                    }
                                )
                            }
                        )
                    }

                    composable(
                        route = ROUTE_READER,
                        arguments = listOf(navArgument("docId") { type = NavType.StringType })
                    ) { backStackEntry ->
                        val rawDocId = backStackEntry.arguments?.getString("docId").orEmpty()
                        val docId = URLDecoder.decode(rawDocId, "UTF-8")
                        val readerViewModel: ReaderViewModel = viewModel(
                            key = "reader_${uid}_$docId",
                            factory = viewModelFactory {
                                initializer {
                                    ReaderViewModel(
                                        userId = uid,
                                        docId = docId,
                                        syncCoordinator = container.syncCoordinator,
                                        pdfManager = container.pdfManager
                                    )
                                }
                            }
                        )
                        ReaderScreen(
                            viewModel = readerViewModel,
                            isStandaloneWindow = isStandaloneWindow,
                            onBack = {
                                if (navController.previousBackStackEntry != null) {
                                    navController.popBackStack()
                                } else {
                                    onFinishStandaloneWindow()
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}
