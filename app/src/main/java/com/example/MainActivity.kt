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
import com.example.ui.navigation.FolioApp
import com.example.ui.theme.FolioTheme

class MainActivity : ComponentActivity() {

    private lateinit var container: FolioContainer
    private var incomingUri by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        container = FolioContainer(applicationContext)
        extractViewUri(intent)?.let { incomingUri = it }

        setContent {
            val themeSettings by container.themePreferencesRepository.settings.collectAsStateWithLifecycle()
            FolioTheme(themeSettings = themeSettings) {
                FolioApp(
                    container = container,
                    incomingUri = incomingUri,
                    onIncomingUriConsumed = { incomingUri = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractViewUri(intent)?.let { incomingUri = it }
    }

    private fun extractViewUri(intent: Intent?): Uri? {
        if (intent?.action == Intent.ACTION_VIEW) {
            return intent.data
        }
        return null
    }
}
