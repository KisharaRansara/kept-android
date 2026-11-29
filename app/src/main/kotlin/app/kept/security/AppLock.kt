package app.kept.security

import android.os.SystemClock
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import app.kept.data.settings.AppPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Optional lock: fingerprint, face or the phone's own screen lock (PIN, pattern, password).
 * Kept locks when it starts and after [RELOCK_AFTER_MS] away. While on, the window is marked secure, so
 * its contents don't show in the recent-apps view or in screenshots.
 */
class AppLock(private val prefs: AppPrefs) {
    val enabled: StateFlow<Boolean> = prefs.appLock

    private val _locked = MutableStateFlow(prefs.appLock.value)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    private var leftAt = 0L

    fun onBackground() {
        leftAt = SystemClock.elapsedRealtime()
    }

    fun onForeground() {
        if (enabled.value && leftAt > 0 && SystemClock.elapsedRealtime() - leftAt > RELOCK_AFTER_MS) _locked.value = true
    }

    fun unlocked() {
        _locked.value = false
    }

    /** Turning it on asks for the lock once, so nobody locks themselves out by accident. */
    fun setEnabled(activity: FragmentActivity, on: Boolean, onResult: (Boolean) -> Unit) {
        if (!on) {
            prefs.setAppLock(false)
            onResult(true)
            return
        }
        authenticate(activity, "Turn on App Lock") { ok ->
            if (ok) prefs.setAppLock(true)
            onResult(ok)
        }
    }

    fun authenticate(activity: FragmentActivity, title: String = "Unlock Kept", onResult: (Boolean) -> Unit) {
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    unlocked()
                    onResult(true)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onResult(false)
            },
        )
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle("Use your fingerprint, face or screen lock")
                .setAllowedAuthenticators(AUTHENTICATORS)
                .build(),
        )
    }

    companion object {
        const val RELOCK_AFTER_MS = 60_000L
        const val AUTHENTICATORS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

        /** Whether the phone has any screen lock or biometric set up that App Lock can use. */
        fun available(activity: FragmentActivity): Boolean =
            BiometricManager.from(activity).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS
    }
}
