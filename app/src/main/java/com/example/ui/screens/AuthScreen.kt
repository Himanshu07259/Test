package com.example.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.credentials.CredentialManager
import com.example.R
import com.example.auth.attemptAutoSignIn
import com.example.auth.onGoogleSignInClicked
import com.example.ui.theme.NewsreaderFontFamily
import com.example.ui.theme.PlusJakartaSansFontFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val AuthBgTop = Color(0xFF0E1118)
private val AuthBgMid = Color(0xFF0B0E14)
private val AuthBgBottom = Color(0xFF0D1016)
private val AuthWaveFillPrimary = Color(0xFF232735).copy(alpha = 0.42f)
private val AuthWaveFillSecondary = Color(0xFF1A1E2A).copy(alpha = 0.36f)
private val AuthWaveStroke = Color(0xFF3E4458).copy(alpha = 0.24f)
private val AuthInkPrimary = Color(0xFFECEEF1)
private val AuthInkSecondary = Color(0xFFC2C6CF)
private val AuthGoogleButtonBg = Color(0xFF222529)
private val AuthGoogleButtonDisabledBg = Color(0xFF1B1E22)
private val AuthGoogleButtonBorder = Color(0xFF343840)
private val AuthErrorBg = Color(0xFF3A171B)
private val AuthErrorText = Color(0xFFF6BAC0)

private val ScholarSerif = NewsreaderFontFamily
private val ScholarSans = PlusJakartaSansFontFamily

@Composable
fun AuthScreen(
    authScope: CoroutineScope = rememberCoroutineScope(),
    onAuthSuccess: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val credentialManager = remember(context) { lazy { CredentialManager.create(context) } }

    var isLoading by remember { mutableStateOf(false) }
    var isAttemptingAuto by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    // Post system-bar icon appearance update after layout commit to avoid stalling active SurfaceSyncGroup frame syncs
    DisposableEffect(view) {
        var disposed = false
        var prevLightStatus: Boolean? = null
        var prevLightNav: Boolean? = null
        view.post {
            if (disposed || !view.isAttachedToWindow) return@post
            val window = view.context.findAuthActivity()?.window ?: return@post
            val controller = WindowCompat.getInsetsController(window, view)
            prevLightStatus = controller.isAppearanceLightStatusBars
            prevLightNav = controller.isAppearanceLightNavigationBars
            if (controller.isAppearanceLightStatusBars) {
                controller.isAppearanceLightStatusBars = false
            }
            if (controller.isAppearanceLightNavigationBars) {
                controller.isAppearanceLightNavigationBars = false
            }
        }
        onDispose {
            disposed = true
            val restoreStatus = prevLightStatus
            val restoreNav = prevLightNav
            if (restoreStatus == true || restoreNav == true) {
                view.post {
                    val window = view.context.findAuthActivity()?.window ?: return@post
                    val controller = WindowCompat.getInsetsController(window, view)
                    if (restoreStatus != null && controller.isAppearanceLightStatusBars != restoreStatus) {
                        controller.isAppearanceLightStatusBars = restoreStatus
                    }
                    if (restoreNav != null && controller.isAppearanceLightNavigationBars != restoreNav) {
                        controller.isAppearanceLightNavigationBars = restoreNav
                    }
                }
            }
        }
    }

    val logoBitmap by produceState<Bitmap?>(initialValue = null, context) {
        value = withContext(Dispatchers.IO) {
            BitmapFactory.decodeResource(context.resources, R.drawable.ic_scholarink_quill_logo)
        }
    }

    LaunchedEffect(Unit) {
        val cm = withContext(Dispatchers.IO) { credentialManager.value }
        attemptAutoSignIn(
            context = context,
            credentialManager = cm,
            onAuthSuccess = {
                isAttemptingAuto = false
                onAuthSuccess()
            },
            onUnauthenticated = {
                isAttemptingAuto = false
            },
            scope = authScope
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(AuthBgTop, AuthBgMid, AuthBgBottom)
                )
            )
    ) {
        // Subtle translucent dark sweeping wave accents cached per viewport size
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val w = size.width
                    val h = size.height

                    val topRibbon = Path().apply {
                        moveTo(0f, h * 0.145f)
                        cubicTo(w * 0.28f, h * 0.165f, w * 0.56f, h * 0.095f, w * 0.67f, 0f)
                        lineTo(w * 0.43f, 0f)
                        cubicTo(w * 0.34f, h * 0.09f, w * 0.16f, h * 0.165f, 0f, h * 0.235f)
                        close()
                    }
                    val topVeil = Path().apply {
                        moveTo(0f, 0f)
                        lineTo(w * 0.45f, 0f)
                        cubicTo(w * 0.36f, h * 0.085f, w * 0.18f, h * 0.165f, 0f, h * 0.235f)
                        close()
                    }
                    val topArcEdge = Path().apply {
                        moveTo(0f, h * 0.235f)
                        cubicTo(w * 0.18f, h * 0.165f, w * 0.36f, h * 0.085f, w * 0.45f, 0f)
                    }
                    val bottomLeft = Path().apply {
                        moveTo(0f, h * 0.945f)
                        quadraticTo(w * 0.19f, h * 0.962f, w * 0.36f, h)
                        lineTo(0f, h)
                        close()
                    }
                    val bottomLeftEdge = Path().apply {
                        moveTo(0f, h * 0.945f)
                        quadraticTo(w * 0.19f, h * 0.962f, w * 0.36f, h)
                    }
                    val bottomRight = Path().apply {
                        moveTo(w * 0.78f, h)
                        quadraticTo(w * 0.90f, h * 0.965f, w, h * 0.955f)
                        lineTo(w, h)
                        close()
                    }
                    val topStroke = Stroke(width = 1.2f)
                    val bottomStroke = Stroke(width = 1.1f)

                    onDrawBehind {
                        drawPath(topRibbon, color = AuthWaveFillPrimary)
                        drawPath(topVeil, color = AuthWaveFillSecondary)
                        drawPath(topArcEdge, color = AuthWaveStroke, style = topStroke)
                        drawPath(bottomLeft, color = AuthWaveFillPrimary)
                        drawPath(bottomLeftEdge, color = AuthWaveStroke, style = bottomStroke)
                        drawPath(bottomRight, color = AuthWaveFillSecondary)
                    }
                }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 30.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 400.dp)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (logoBitmap != null) {
                    Image(
                        bitmap = logoBitmap!!.asImageBitmap(),
                        contentDescription = "ScholarInk quill logo",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(144.dp)
                    )
                } else {
                    Spacer(modifier = Modifier.size(144.dp))
                }

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = "ScholarInk",
                    fontFamily = ScholarSerif,
                    fontWeight = FontWeight.Normal,
                    fontSize = 48.sp,
                    lineHeight = 54.sp,
                    letterSpacing = 0.5.sp,
                    color = AuthInkPrimary,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "Read  \u2022  Annotate  \u2022  Learn",
                    fontFamily = ScholarSans,
                    fontWeight = FontWeight.Normal,
                    fontSize = 15.sp,
                    letterSpacing = 0.4.sp,
                    color = AuthInkSecondary,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(68.dp))

                if (!errorMessage.isNullOrBlank()) {
                    Surface(
                        color = AuthErrorBg,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 16.dp)
                    ) {
                        Text(
                            text = errorMessage.orEmpty(),
                            color = AuthErrorText,
                            fontFamily = ScholarSans,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)
                        )
                    }
                }

                val pillShape = RoundedCornerShape(50)
                Button(
                    onClick = {
                        errorMessage = null
                        isLoading = true
                        onGoogleSignInClicked(
                            context = context,
                            credentialManager = credentialManager.value,
                            onAuthSuccess = {
                                isLoading = false
                                onAuthSuccess()
                            },
                            onAuthError = { msg ->
                                isLoading = false
                                errorMessage = msg
                            },
                            scope = authScope,
                            onAuthCancelled = {
                                isLoading = false
                            }
                        )
                    },
                    enabled = !isLoading && !isAttemptingAuto,
                    shape = pillShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AuthGoogleButtonBg,
                        contentColor = AuthInkPrimary,
                        disabledContainerColor = AuthGoogleButtonDisabledBg,
                        disabledContentColor = AuthInkSecondary
                    ),
                    contentPadding = PaddingValues(horizontal = 24.dp),
                    elevation = ButtonDefaults.buttonElevation(
                        defaultElevation = 0.dp,
                        pressedElevation = 0.dp
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .border(1.dp, AuthGoogleButtonBorder, pillShape)
                        .testTag("google_sign_in_button")
                ) {
                    if (isLoading || isAttemptingAuto) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = AuthInkPrimary,
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = if (isAttemptingAuto) "Checking account\u2026" else "Signing in\u2026",
                                fontFamily = ScholarSans,
                                fontWeight = FontWeight.Medium,
                                fontSize = 16.sp,
                                color = AuthInkPrimary
                            )
                        }
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            GoogleGMark(modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(14.dp))
                            Text(
                                text = "Continue with Google",
                                fontFamily = ScholarSans,
                                fontWeight = FontWeight.Medium,
                                fontSize = 16.sp,
                                color = AuthInkPrimary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GoogleGMark(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val strokeWidth = size.minDimension * 0.21f
        val inset = strokeWidth / 2f
        val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
        val topLeft = Offset(inset, inset)

        // Red (top)
        drawArc(
            color = Color(0xFFEA4335),
            startAngle = -148f,
            sweepAngle = 108f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Butt)
        )
        // Yellow (left)
        drawArc(
            color = Color(0xFFFBBC05),
            startAngle = 148f,
            sweepAngle = 64f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Butt)
        )
        // Green (bottom)
        drawArc(
            color = Color(0xFF34A853),
            startAngle = 38f,
            sweepAngle = 112f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Butt)
        )
        // Blue (right lower arc)
        drawArc(
            color = Color(0xFF4285F4),
            startAngle = -4f,
            sweepAngle = 48f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Butt)
        )
        // Blue horizontal crossbar
        drawLine(
            color = Color(0xFF4285F4),
            start = Offset(size.width * 0.51f, size.height * 0.50f),
            end = Offset(size.width - inset * 0.35f, size.height * 0.50f),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Butt
        )
    }
}

private tailrec fun Context.findAuthActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findAuthActivity()
    else -> null
}
