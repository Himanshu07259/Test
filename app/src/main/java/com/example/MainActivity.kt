package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.ui.ScholarInkApp
import java.net.URLDecoder

class MainActivity : ComponentActivity() {
    private var launchDocId by mutableStateOf<String?>(null)
    private var isStandaloneDocWindow by mutableStateOf(false)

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
                onFinishStandaloneWindow = { finishAndRemoveTask() }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        parseIntent(intent)
    }

    private fun parseIntent(intent: Intent?) {
        val extraDocId = intent?.getStringExtra(EXTRA_DOC_ID)?.takeIf { it.isNotBlank() }
        val uriDocId = intent?.data?.takeIf { it.scheme == "scholarink" && it.host == "document" }
            ?.lastPathSegment
            ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
            ?.takeIf { it.isNotBlank() }
        val resolved = extraDocId ?: uriDocId
        launchDocId = resolved
        isStandaloneDocWindow = resolved != null && (intent?.getBooleanExtra(EXTRA_MULTI_WINDOW, false) == true || uriDocId != null)
    }

    companion object {
        const val EXTRA_DOC_ID = "extra_doc_id"
        const val EXTRA_MULTI_WINDOW = "extra_multi_window"
    }
}
