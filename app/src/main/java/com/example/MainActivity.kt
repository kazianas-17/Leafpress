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
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.data.LeafpressContainer
import com.example.domain.model.DocumentType
import com.example.ui.navigation.IncomingDocumentLaunch
import com.example.ui.navigation.LeafpressApp
import com.example.ui.theme.LeafpressTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MainActivity : ComponentActivity() {

    private lateinit var container: LeafpressContainer
    private var incomingUri by mutableStateOf<Uri?>(null)
    private var incomingLaunch by mutableStateOf<IncomingDocumentLaunch?>(null)

    @Volatile
    private var isInitialThemeAndDataLoaded: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        container = LeafpressContainer(applicationContext)
        handleIncomingIntent(intent)

        // Hold splash briefly until saved theme and initial library data are ready so the first
        // Compose frame draws immediately in the user's chosen theme with zero white flash.
        splashScreen.setKeepOnScreenCondition { !isInitialThemeAndDataLoaded }

        lifecycleScope.launch {
            withTimeoutOrNull(400L) {
                container.themePreferencesRepository.settings.first()
                container.documentRepository.initializeDemoDocumentsIfNeeded()
                container.documentRepository.recentDocuments.first()
            }
            isInitialThemeAndDataLoaded = true
        }

        setContent {
            val themeSettings by container.themePreferencesRepository.settings.collectAsStateWithLifecycle()
            LeafpressTheme(themeSettings = themeSettings) {
                LeafpressApp(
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
        const val EXTRA_OPEN_DOC_URI = "com.leafpress.app.EXTRA_OPEN_DOC_URI"
        const val EXTRA_OPEN_DOC_NAME = "com.leafpress.app.EXTRA_OPEN_DOC_NAME"
        const val EXTRA_OPEN_DOC_TYPE = "com.leafpress.app.EXTRA_OPEN_DOC_TYPE"
        const val EXTRA_OPEN_DOC_PAGE = "com.leafpress.app.EXTRA_OPEN_DOC_PAGE"
    }
}
