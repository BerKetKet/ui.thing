package vault.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle

class VaultClipboard(context: Context) {

    private val appContext = context.applicationContext
    private val clipboardManager =
        appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingClear: Runnable? = null

    fun copySensitive(label: String, value: String) {
        val clip = ClipData.newPlainText(label, value)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(EXTRA_IS_SENSITIVE_COMPAT, true)
            }
        }
        clipboardManager.setPrimaryClip(clip)
        scheduleClear()
    }

    private fun scheduleClear() {
        // UI-only clipboard auto-clear; the vault engine will own clipboard clearing later.
        pendingClear?.let { mainHandler.removeCallbacks(it) }
        val clearTask = Runnable {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                clipboardManager.clearPrimaryClip()
            } else {
                clipboardManager.setPrimaryClip(ClipData.newPlainText("", ""))
            }
            pendingClear = null
        }
        pendingClear = clearTask
        mainHandler.postDelayed(clearTask, CLEAR_DELAY_MS)
    }

    companion object {
        private const val CLEAR_DELAY_MS = 30_000L
        private const val EXTRA_IS_SENSITIVE_COMPAT = "android.content.extra.IS_SENSITIVE"
    }
}
