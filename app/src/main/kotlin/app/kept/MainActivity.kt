package app.kept

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import android.view.WindowManager
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import app.kept.ui.LockScreen
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.kept.ui.theme.isDark
import app.kept.ui.theme.KeptEffects
import app.kept.ui.theme.LocalKeptEffects
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.lifecycleScope
import app.kept.data.db.CaptureSource
import app.kept.ui.KeptNavHost
import app.kept.ui.theme.KeptTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    /** A receipt created from the share sheet, waiting for the UI to open its review card. */
    private val sharedReceiptId = MutableStateFlow<String?>(null)
    /** A saved receipt to open (from a reminder notification). */
    private val openReceiptId = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as KeptApplication).container
        if (savedInstanceState == null) handleIntent(intent)
        lifecycleScope.launch { container.updater.checkOnLaunch() }
        setContent {
            val mode by container.themeSettings.mode.collectAsStateWithLifecycle()
            val dark = isDark(mode)
            // Status and navigation bar icons follow Kept's own light/dark choice, not just the phone's.
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                    navigationBarStyle = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                )
                onDispose {}
            }
            val reduce by container.prefs.reduceEffects.collectAsStateWithLifecycle()
            val effects = if (reduce ?: container.lowEndDevice) KeptEffects.Lite else KeptEffects.Full
            // App Lock: while on, the window is secure (hidden in recent apps and screenshots).
            val lockOn by container.appLock.enabled.collectAsStateWithLifecycle()
            val locked by container.appLock.locked.collectAsStateWithLifecycle()
            DisposableEffect(lockOn) {
                if (lockOn) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                onDispose {}
            }
            LaunchedEffect(locked && lockOn) {
                if (locked && lockOn) container.appLock.authenticate(this@MainActivity) {}
            }
            KeptTheme(dark = dark) {
                CompositionLocalProvider(LocalKeptEffects provides effects) {
                    Box {
                        KeptNavHost(container = container, sharedReceiptId = sharedReceiptId, openReceiptId = openReceiptId)
                        if (locked && lockOn) LockScreen(onUnlock = { container.appLock.authenticate(this@MainActivity) {} })
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        isInForeground = true
        (application as KeptApplication).container.appLock.onForeground()
    }

    override fun onResume() {
        super.onResume()
        (application as KeptApplication).container.updater.onAppInForeground()
    }

    override fun onStop() {
        super.onStop()
        isInForeground = false
        (application as KeptApplication).container.appLock.onBackground()
        // Leaving the app is the least disruptive moment to install a waiting update.
        (application as KeptApplication).container.updater.installIfQuietlyPossible()
    }

    private fun handleIntent(intent: Intent?) {
        intent?.getStringExtra(EXTRA_OPEN_RECEIPT)?.let { openReceiptId.value = it; return }
        if (intent?.getBooleanExtra(EXTRA_INSTALL_UPDATE, false) == true) {
            (application as KeptApplication).container.updater.install()
            return
        }
        handleShare(intent)
    }

    private fun handleShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val uri: Uri = (
            if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            }
            ) ?: return
        val isPdf = intent.type == "application/pdf"
        val container = (application as KeptApplication).container
        lifecycleScope.launch {
            runCatching { container.repository.createDraft(listOf(uri), CaptureSource.SHARE_SHEET, isPdf) }
                .onSuccess { id ->
                    container.appScope.launch { container.extraction.run(id) }
                    sharedReceiptId.value = id
                }
                .onFailure {
                    Toast.makeText(this@MainActivity, "Couldn't open that file", Toast.LENGTH_LONG).show()
                }
        }
    }

    companion object {
        /** Open this receipt (from a reminder notification). */
        const val EXTRA_OPEN_RECEIPT = "openReceipt"
        /** Install the downloaded update (from the "update ready" notification). */
        const val EXTRA_INSTALL_UPDATE = "installUpdate"

        @Volatile var isInForeground: Boolean = false
            private set
    }
}
