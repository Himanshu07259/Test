package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import com.example.ui.ScholarInkApp
import java.net.URLDecoder

data class ExternalPdfRequest(
    val uri: Uri,
    val token: Long = System.nanoTime()
)

class MainActivity : ComponentActivity() {
    private var launchDocId by mutableStateOf<String?>(null)
    private var isStandaloneDocWindow by mutableStateOf(false)
    private var externalPdfRequest by mutableStateOf<ExternalPdfRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        parseIntent(intent)
        val appContainer = (application as ScholarInkApplication).container
        setContent {
            ScholarInkApp(
                container = appContainer,
                initialDocId = launchDocId,
                isStandaloneWindow = isStandaloneDocWindow,
                onFinishStandaloneWindow = { finishAndRemoveTask() },
                externalPdfRequest = externalPdfRequest,
                onExternalPdfHandled = { externalPdfRequest = null }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        parseIntent(intent)
    }

    private fun parseIntent(intent: Intent?) {
        if (intent == null) return
        val fromHistory = (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0

        val extraDocId = intent.getStringExtra(EXTRA_DOC_ID)?.takeIf { it.isNotBlank() }
        val uriDocId = intent.data?.takeIf { it.scheme == "scholarink" && it.host == "document" }
            ?.lastPathSegment
            ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
            ?.takeIf { it.isNotBlank() }
        val resolved = extraDocId ?: uriDocId
        if (resolved != null) {
            launchDocId = resolved
            isStandaloneDocWindow = intent.getBooleanExtra(EXTRA_MULTI_WINDOW, false) || uriDocId != null
            return
        }

        if (fromHistory) return

        val incomingUri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> {
                intent.data
                    ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                    ?: IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            }
            Intent.ACTION_SEND -> {
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                    ?: intent.data
            }
            else -> null
        }
        if (incomingUri != null) {
            launchDocId = null
            isStandaloneDocWindow = false
            externalPdfRequest = ExternalPdfRequest(uri = incomingUri)
        }
    }

    companion object {
        const val EXTRA_DOC_ID = "extra_doc_id"
        const val EXTRA_MULTI_WINDOW = "extra_multi_window"
    }
}
