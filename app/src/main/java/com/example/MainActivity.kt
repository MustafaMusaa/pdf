package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.navigation.PdfStudioAppRoot
import com.example.ui.theme.PDFStudioTheme
import com.example.ui.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {
    private val mainViewModel: MainViewModel by viewModels()
    private var incomingPdfUri by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        incomingPdfUri = extractPdfUri(intent)

        setContent {
            val prefs by mainViewModel.preferences.collectAsStateWithLifecycle()
            PDFStudioTheme(
                themeMode = prefs.themeMode,
                language = prefs.language
            ) {
                PdfStudioAppRoot(
                    mainViewModel = mainViewModel,
                    incomingPdfUri = incomingPdfUri,
                    onIncomingPdfHandled = { incomingPdfUri = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        incomingPdfUri = extractPdfUri(intent)
    }

    private fun extractPdfUri(intent: Intent?): Uri? {
        if (intent?.action == Intent.ACTION_VIEW && intent.type == "application/pdf") {
            return intent.data
        }
        return null
    }
}
