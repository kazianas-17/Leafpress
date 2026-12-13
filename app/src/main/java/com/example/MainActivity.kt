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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.FolioContainer
import com.example.domain.model.DocumentType
import com.example.ui.navigation.FolioApp
import com.example.ui.navigation.IncomingDocumentLaunch
import com.example.ui.theme.FolioTheme

class MainActivity : ComponentActivity() {

    private lateinit var container: FolioContainer
    private var incomingUri by mutableStateOf<Uri?>(null)
    private var incomingLaunch by mutableStateOf<IncomingDocumentLaunch?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        container = FolioContainer(applicationContext)
        handleIncomingIntent(intent)

        setContent {
            val themeSettings by container.themePreferencesRepository.settings.collectAsStateWithLifecycle()
            FolioTheme(themeSettings = themeSettings) {
                FolioApp(
                    container = container,
                    incomingUri = incomingUri,
                    onIncomingUriConsumed = { incomingUri = null },
                    incomingLaunch = incomingLaunch,
                    onIncomingLaunchConsumed = { incomingLaunch = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val docUri = intent.getStringExtra(EXTRA_OPEN_DOC_URI)
        if (!docUri.isNullOrBlank()) {
            val docName = intent.getStringExtra(EXTRA_OPEN_DOC_NAME).orEmpty().ifBlank { "Document" }
            val typeName = intent.getStringExtra(EXTRA_OPEN_DOC_TYPE)
            val docType = runCatching { DocumentType.valueOf(typeName ?: "") }
                .getOrDefault(DocumentType.PDF)
            val pageIndex = intent.getIntExtra(EXTRA_OPEN_DOC_PAGE, 0).coerceAtLeast(0)
            incomingLaunch = IncomingDocumentLaunch(
                uriString = docUri,
                displayName = docName,
                type = docType,
                pageIndex = pageIndex
            )
            return
        }
        if (intent.action == Intent.ACTION_VIEW) {
            intent.data?.let { incomingUri = it }
        }
    }

    companion object {
        const val EXTRA_OPEN_DOC_URI = "com.example.folio.EXTRA_OPEN_DOC_URI"
        const val EXTRA_OPEN_DOC_NAME = "com.example.folio.EXTRA_OPEN_DOC_NAME"
        const val EXTRA_OPEN_DOC_TYPE = "com.example.folio.EXTRA_OPEN_DOC_TYPE"
        const val EXTRA_OPEN_DOC_PAGE = "com.example.folio.EXTRA_OPEN_DOC_PAGE"
    }
}
