package `in`.binkgo.atria.vault

import android.app.KeyguardManager
import android.content.Context
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * The fingerprint (or PIN) in front of the vault.
 *
 * `BIOMETRIC_WEAK or DEVICE_CREDENTIAL` means any enrolled face or finger,
 * falling back to the screen lock. There is no cancel button of our own:
 * with DEVICE_CREDENTIAL allowed the system supplies it, and setting a
 * negative button as well throws.
 */
object VaultGate {
    const val AUTHENTICATORS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

    enum class Access { Prompt, OpenWithoutLock }

    /**
     * A phone with no screen lock at all has nothing to prompt with. Refusing
     * would lock the owner out of their own documents with no way back, so the
     * vault opens and the list says it is unprotected.
     */
    fun access(deviceSecure: Boolean): Access =
        if (deviceSecure) Access.Prompt else Access.OpenWithoutLock

    fun deviceSecure(context: Context): Boolean =
        context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    /**
     * [onRefused] covers cancel, too many tries and the app going to the
     * background mid-prompt. A single wrong finger is not a refusal: the prompt
     * stays up and says so itself.
     */
    fun prompt(activity: FragmentActivity, onUnlocked: () -> Unit, onRefused: () -> Unit) {
        val prompt =
            BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) =
                        onUnlocked()

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) =
                        onRefused()
                },
            )
        val info =
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock your vault")
                .setSubtitle("Your documents are behind your screen lock")
                .setAllowedAuthenticators(AUTHENTICATORS)
                .build()
        prompt.authenticate(info)
    }
}
