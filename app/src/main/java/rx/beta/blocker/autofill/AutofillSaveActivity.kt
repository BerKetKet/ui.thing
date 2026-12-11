package rx.beta.blocker.autofill

import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import rx.beta.blocker.DigitalisApp
import rx.beta.blocker.R
import rx.beta.blocker.engine.EntryMapper
import vault.ui.EntryDetail

/**
 * Phase 6D (D28): the save activity behind the framework's save intent, launched
 * when the vault was locked at save time. Carries NO secret in its intent extras (the
 * pending login sits in [PendingSaveStore], one at a time); it unlocks through the
 * SAME shared [AutofillUnlockFlow] as the fill auth activity (the fingerprint prompt
 * first, the small bottom panel as the fallback, nothing drawn while the prompt is
 * up — D26), then performs the save and finishes with a fixed-sentence toast.
 *
 * It never sets `autoLocker.foreground` (D23; only MainActivity does), never starts
 * or awaits a sync beyond what `repository.save` itself does, and wipes the pending
 * login on every way out: saved, cancelled, expired, or wiped-by-lock.
 */
class AutofillSaveActivity : FragmentActivity() {

    /** The shared unlock flow (the fill auth activity's own, extracted). */
    private val unlockFlow = AutofillUnlockFlow(this)

    /** True after the outcome has been delivered, so finish cannot double-save. */
    private var answered = false

    private val container get() = (application as DigitalisApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )

        // Back must cancel: the pending login is wiped, nothing is stored.
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finishCancelled()
            }
        })

        setContent {
            val busy by unlockFlow.unlocking.collectAsState()
            val panel by unlockFlow.panelVisible.collectAsState()
            val error by unlockFlow.lockError.collectAsState()
            // D26: nothing is drawn while the fingerprint prompt is up; the small
            // bottom panel appears only on cancel, failure, or no biometrics.
            if (panel) {
                AutofillUnlockPanel(
                    busy = busy,
                    biometricAvailable = unlockFlow.biometricAvailable(),
                    lockError = error,
                    onUnlock = { password -> unlockFlow.onUnlock(password) },
                    onUseBiometrics = { unlockFlow.maybePromptBiometrics(force = true) },
                    onCancel = { finishCancelled() },
                )
            }
        }

        unlockFlow.onUnlocked = { savePendingAndFinish() }
        unlockFlow.start()
    }

    /**
     * Take the pending login out of the store (gone or expired: the fixed "Nothing to
     * save" sentence and finish), decide against the now-open vault, perform the ONE
     * write through `repository.save`, toast the fixed result sentence, arm the idle
     * lock, and finish.
     */
    private fun savePendingAndFinish() {
        if (answered) return
        answered = true
        val captured = PendingSaveStore.take()
        if (captured == null) {
            Toast.makeText(
                applicationContext,
                getText(R.string.autofill_nothing_to_save),
                Toast.LENGTH_SHORT,
            ).show()
            finish()
            return
        }
        lifecycleScope.launch {
            val outcome = try {
                SaveExecutor(container).perform(captured)
            } finally {
                captured.wipe()
            }
            Toast.makeText(
                applicationContext,
                getText(
                    when (outcome) {
                        SaveExecutor.Outcome.Created -> R.string.autofill_saved
                        SaveExecutor.Outcome.Updated -> R.string.autofill_updated
                        SaveExecutor.Outcome.NotSaved -> R.string.autofill_nothing_to_save
                    },
                ),
                Toast.LENGTH_SHORT,
            ).show()
            if (outcome != SaveExecutor.Outcome.NotSaved) {
                // D23: a save counts as a use. The activity is finishing and never
                // set foreground, so this arms the real idle lock.
                container.autoLocker.arm(container.settingsStore.lockTimeout)
            }
            finish()
        }
    }

    /** Cancel, scrim tap, back: wipe the pending login and finish with nothing. */
    private fun finishCancelled() {
        answered = true
        PendingSaveStore.clear()
        setResult(RESULT_CANCELED)
        finish()
    }
}

/**
 * The decision-and-one-write shared by the service's open-vault path and the save
 * activity (extracted so both run EXACTLY the same code, per the card: Create goes
 * through `repository.save` with a blank id and the `Autofill` group; UpdatePassword
 * loads the detail, changes only the password, and saves through the same call so the
 * engine's history is kept).
 */
class SaveExecutor(private val container: rx.beta.blocker.AppContainer) {

    /** What a completed save did: which toast the save activity shows. */
    enum class Outcome { Created, Updated, NotSaved }

    /** Run the plan against the open vault. [Outcome.NotSaved] when nothing was stored. */
    suspend fun perform(captured: CapturedLogin): Outcome {
        if (entryUrlFor(captured.target) == null) return Outcome.NotSaved
        val candidateRows = container.engine.read { database ->
            EntryMapper.urlRows(database).filter { row ->
                EntryMatcher.matches(captured.target, row.url)
            }
        } ?: return Outcome.NotSaved
        val entries = container.engine.read { database ->
            candidateRows.mapNotNull { row ->
                val detail = EntryMapper.detail(database, row.id) ?: return@mapNotNull null
                ExistingLogin(
                    id = row.id,
                    url = row.url,
                    username = detail.username,
                    password = detail.password.toCharArray(),
                )
            }
        } ?: return Outcome.NotSaved
        val decision = plan(captured, entries)
        try {
            when (decision) {
                is SavePlan.Create -> container.repository.save(
                    EntryDetail(
                        id = "",
                        title = decision.title,
                        username = decision.username,
                        password = String(decision.password),
                        url = decision.url,
                        notes = "",
                        totpSecret = "",
                        group = decision.group,
                    ),
                )
                is SavePlan.UpdatePassword -> {
                    val detail = container.engine.read { database ->
                        EntryMapper.detail(database, decision.entryId)
                    } ?: return Outcome.NotSaved
                    container.repository.save(detail.copy(password = String(decision.password)))
                }
                SavePlan.SaveNothing -> return Outcome.NotSaved
            }
        } finally {
            entries.forEach { it.password.fill('\u0000') }
            when (decision) {
                is SavePlan.Create -> decision.password.fill('\u0000')
                is SavePlan.UpdatePassword -> decision.password.fill('\u0000')
                SavePlan.SaveNothing -> Unit
            }
        }
        return when (decision) {
            is SavePlan.Create -> Outcome.Created
            is SavePlan.UpdatePassword -> Outcome.Updated
            SavePlan.SaveNothing -> Outcome.NotSaved
        }
    }
}
