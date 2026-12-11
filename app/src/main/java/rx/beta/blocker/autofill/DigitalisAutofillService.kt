package rx.beta.blocker.autofill

import android.app.assist.AssistStructure
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.IntentSender
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillEventHistory
import android.service.autofill.FillContext
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.os.Build
import android.os.Bundle
import android.service.autofill.SaveCallback
import android.service.autofill.SaveInfo
import android.service.autofill.SaveRequest
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rx.beta.blocker.DigitalisApp
import rx.beta.blocker.R

/**
 * Phase 6B (D25): Digitalis as the system autofill provider — the FILL path only
 * (saving is a later card).
 *
 * All the logic that can be pure lives in [EntryMatcher] and [FieldClassifier]; this
 * class only walks the AssistStructure, builds the framework objects, and hands the
 * callback an answer. Everything runs off the main thread inside a 3-second budget;
 * on timeout or any exception the answer is `onSuccess(null)` (never `onFailure` with
 * a message: the framework logs it, and no exception text may ever reach anywhere).
 */
class DigitalisAutofillService : AutofillService() {

    /** The card's bound: stop walking after this many nodes and answer null. */
    private val maxNodes = 5_000

    /** The work budget. A slow answer is worse than no answer. */
    private val fillTimeoutMs = 3_000L

    /** Phase 6D: the save budget (the card's 5 seconds). */
    private val saveTimeoutMs = 5_000L

    /** The save intent's request code (distinct from the fill intent's). */
    private val saveRequestCode = 1

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The autofill-side reads over the same engine the activity uses (D23). */
    private val autofillVault: AutofillVault by lazy {
        AutofillVault((application as DigitalisApp).container)
    }

    /** Phase 6D: the shared structure walker (the fill path's own walk, extracted). */
    private val walker = StructureWalker(maxNodes)

    private val container get() = (application as DigitalisApp).container

    /**
     * The card's requirement: keep the flow memory and the URL index alive across
     * service instances. AutofillIndex.observeLocks is idempotent, so calling it on
     * every connect only ever starts one collector per process.
     */
    /**
     * The card's requirement: the flow memory and the URL index live across service
     * instances. AutofillIndex.observeLocks is idempotent (one collector per process).
     *
     * The process may also START here (the owner taps a login field without opening
     * the app), so the D27 diagnostic's process-start half and the AutoLocker reason
     * hook are seeded here too — guarded so MainActivity's identical wiring (the
     * richer path) simply overwrites this fallback when the app runs.
     */
    override fun onConnected() {
        AutofillIndex.observeLocks(container)
        // Phase 6D (D28): a parked save is wiped the moment the vault locks.
        PendingSaveStore.observeLocks(container)
        // D27: when the process starts HERE, this is the process-start record; when
        // the app already ran, this is a no-op refresh of the same process's record.
        rx.beta.blocker.unlock.LockDiagnostics(applicationContext).recordProcessStart()
        if (container.autoLocker.onLockFired == null) {
            val diagnostics = rx.beta.blocker.unlock.LockDiagnostics(applicationContext)
            container.autoLocker.onLockFired = { reasonWord: String ->
                diagnostics.record(
                    if (reasonWord == "Immediate") {
                        rx.beta.blocker.unlock.LockDiagnosticFormat.Reason.Immediate
                    } else {
                        rx.beta.blocker.unlock.LockDiagnosticFormat.Reason.Timer
                    },
                )
            }
        }
    }

    override fun onDisconnected() = Unit

    /** The card's rule: the scope dies with the service. */
    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }

    override fun onFillRequest(
        request: FillRequest,
        cancellationSignal: CancellationSignal,
        callback: FillCallback,
    ) {
        val signal = CancellationSignal()
        cancellationSignal.setOnCancelListener { signal.cancel() }
        // Phase 6C: the flow memory. The events describe what the owner did with the
        // PREVIOUS response, and AutofillFlow.lastKey is the site that response was
        // for, so a DATASET_SELECTED there remembers the chosen entry for that site.
        // If the history is unavailable (the method needs the service to be the
        // selected one; on API 36 it is deprecated but still functional), nothing is
        // remembered and the ordering simply stays alphabetical — never an error.
        try {
            // getFillEventHistory is deprecated in API 36 (its replacement covers
            // passkey-era flows we do not use); on 28-35 it is the only form, and on
            // 36 it still works. The card's fallback (remember nothing) is what the
            // catch below does if it ever stops working.
            @Suppress("DEPRECATION")
            val history: FillEventHistory? = fillEventHistory
            val lastKey = AutofillFlow.lastKey
            if (history != null && lastKey != null) {
                history.events?.forEach { event ->
                    if (event.type == FillEventHistory.Event.TYPE_DATASET_SELECTED) {
                        val id = event.datasetId
                        if (id != null) AutofillFlow.memory.remember(lastKey, id)
                    }
                }
            }
        } catch (e: Exception) {
            // The history is best-effort by design; a failure changes nothing.
        }
        scope.launch {
            val response = try {
                withTimeout(fillTimeoutMs) {
                    if (signal.isCanceled) null else buildResponse(request)
                }
            } catch (e: Exception) {
                null
            }
            // The work ran off the main thread (the card's rule); the ANSWER is
            // delivered on the main thread, because the framework calls the service
            // on the main thread and its callback is not documented as thread-safe.
            // Null is always the safe answer: "Digitalis has nothing for this screen".
            withContext(Dispatchers.Main) {
                callback.onSuccess(response)
            }
        }
    }

    /**
     * Phase 6D (D28): the save path. Read ALL fill contexts (oldest first — the
     * multi-page login's username lives in an EARLIER context), find the typed
     * values, decide, and store — or park the login for the save activity when the
     * vault is locked.
     *
     * The 5-second budget and the never-fail rules match the fill path: on any
     * failure the answer is `onSuccess()` with nothing saved (never `onFailure`
     * with a message; never exception text anywhere).
     */
    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        scope.launch {
            try {
                withTimeout(saveTimeoutMs) { handleSave(request, callback) }
            } catch (e: Exception) {
                // Wipe nothing extra here: handleSave owns its arrays and wipes them
                // in its own finally. Answer the safe "handled, nothing saved".
                withContext(Dispatchers.Main) { callback.onSuccess() }
            }
        }
    }

    /** The save work itself, inside the budget. */
    private suspend fun handleSave(request: SaveRequest, callback: SaveCallback) {
        val captured = captureLogin(request)
        if (captured == null) {
            withContext(Dispatchers.Main) { callback.onSuccess() }
            return
        }
        // Ownership: false until the login is parked in PendingSaveStore, at which
        // point the STORE owns it (and wipes it on expiry, lock or replacement).
        // Every other way out of this function wipes it here.
        var parked = false
        try {
            if (entryUrlFor(captured.target) == null) {
                withContext(Dispatchers.Main) { callback.onSuccess() }
                return
            }
            if (container.engine.isOpen) {
                saveExecutor.perform(captured)
                // D23: a save counts as a use.
                container.autoLocker.arm(container.settingsStore.lockTimeout)
                withContext(Dispatchers.Main) { callback.onSuccess() }
                return
            }
            // Vault locked: park the login (its own 2-minute expiry, wiped on lock
            // events) and answer with the save-intent sender, which launches the
            // save activity over the page with NO secret in the extras.
            PendingSaveStore.park(captured)
            parked = true
            val intentSender = saveIntentSender()
            if (intentSender == null) {
                PendingSaveStore.clear()
                parked = false
                withContext(Dispatchers.Main) { callback.onSuccess() }
                return
            }
            withContext(Dispatchers.Main) { callback.onSuccess(intentSender) }
        } finally {
            if (!parked) captured.wipe()
        }
    }

    /**
     * Walk every fill context (oldest first) and capture the login: the LAST
     * password field with a non-blank text value, and the username nearest to it —
     * a username field in the SAME context when there is one, otherwise the last
     * non-blank username value in an EARLIER context (the email-on-page-one flow).
     * The target comes from the context holding the password, with the per-node web
     * origin exactly as the fill path: the username and the password must share it.
     */
    private fun captureLogin(request: SaveRequest): CapturedLogin? {
        // The username seen in an earlier context (the email-on-page-one flow), or
        // in a username-only context of this same save.
        var earlierUsername: String? = null
        for (context in request.fillContexts) {
            val screen = walker.walk(context.structure) ?: continue
            if (screen.packageName == packageName) return null
            val fields = FieldClassifier.classify(screen.nodes) ?: continue
            if (fields.passwordKey == null) {
                // No password in this context: remember a typed username value for
                // a later page (the multi-page flow).
                fields.usernameKey?.let { key ->
                    val value = screen.valueOf(key)
                    if (!value.isNullOrBlank()) earlierUsername = value
                }
                continue
            }
            val passwordKey = fields.passwordKey
            val passwordValue = screen.valueOf(passwordKey)
            if (passwordValue.isNullOrBlank()) continue
            val usernameKey = fields.usernameKey
            val sameContextUsername = usernameKey?.let { screen.valueOf(it) }
            val domain = screen.domainOf(passwordKey)
            val scheme = screen.schemeOf(passwordKey)
            if (usernameKey != null &&
                (screen.domainOf(usernameKey) != domain ||
                    screen.schemeOf(usernameKey) != scheme)
            ) {
                // Username and password from different web origins: save nothing.
                return null
            }
            val useUsername = when {
                !sameContextUsername.isNullOrBlank() -> sameContextUsername
                !earlierUsername.isNullOrBlank() -> earlierUsername
                else -> null
            } ?: return null
            return CapturedLogin(
                target = FillTarget(
                    packageName = screen.packageName,
                    webDomain = domain,
                    webScheme = scheme,
                ),
                username = useUsername,
                password = passwordValue.toCharArray(),
            )
        }
        return null
    }

    /** The whole decision tree, in the card's order. */
    private suspend fun buildResponse(request: FillRequest): FillResponse? {
        val structure = request.fillContexts.lastOrNull()?.structure ?: return null

        // 1. Walk the structure once (the shared walker, same as the save path).
        val screen = walker.walk(structure) ?: return null

        // 2. Never fill Digitalis's own screens (D25): our unlock field must never
        //    offer a dropdown of vault contents.
        if (screen.packageName == packageName) return null

        // 3. Classify. Four cases now (Phase 6E): a password screen (6B behavior),
        //    a username-only screen (6C), an OTP-only screen (6E: a two-factor page
        //    whose code box the owner tapped), or nothing.
        val fields = FieldClassifier.classify(screen.nodes) ?: return null

        val usernameId = screen.idOf(fields.usernameKey)
        val passwordId = screen.idOf(fields.passwordKey)
        val otpId = screen.idOf(fields.otpKey)
        val fillableIds = listOfNotNull(usernameId, passwordId, otpId).toTypedArray()
        if (fillableIds.isEmpty()) return null

        // The target's web origin is the origin of the nodes we would FILL, never "the first
        // domain anywhere on the page": a legitimate page can embed a hostile iframe, and
        // the framework reports each node's own origin. The origin of the PASSWORD node is
        // the reference when there is one (6B), of the USERNAME node when there is not
        // (6C username-only), of the OTP node on a two-factor page (6E). If the username
        // and password nodes do not share one origin, fill nothing.
        val originKey = fields.passwordKey ?: fields.usernameKey ?: fields.otpKey ?: return null
        val webDomain = screen.domainOf(originKey)
        val webScheme = screen.schemeOf(originKey)
        if (fields.passwordKey != null && fields.usernameKey != null &&
            (screen.domainOf(fields.usernameKey) != webDomain ||
                screen.schemeOf(fields.usernameKey) != webScheme)
        ) {
            return null
        }
        val target = FillTarget(
            packageName = screen.packageName,
            webDomain = webDomain,
            webScheme = webScheme,
        )
        // The flow-memory key for THIS site, remembered before any dataset selection
        // event can arrive (the events reference the previous response's site).
        val flowKey = flowKey(target)
        AutofillFlow.lastKey = flowKey

        // 4. Locked: ONE response-level authentication row. It leaks nothing about
        //    which entries exist; the auth activity re-runs the matching after unlock.
        //    The row carries the fillable ids: username and password, or the OTP id
        //    alone on a two-factor page (6E).
        if (!container.engine.isOpen) {
            val intentSender = authIntentSender(target, usernameId, passwordId, otpId) ?: return null
            val response = FillResponse.Builder()
                .setAuthentication(fillableIds, intentSender, lockedPresentation())
            // Phase 6E: NO SaveInfo on an OTP page (nothing to save there; the card's
            // rule). Password and username pages keep the 6D save behavior.
            if (fields.otpKey == null) {
                attachSave(response, saveInfoFor(fields, usernameId, passwordId), target)
            }
            return response.build()
        }

        // 5. Open: match, order with the previous page's choice first (Phase 6C), and
        //    only matching entries become datasets (max 20, D25). Phase 6E: on an
        //    OTP page only the matches that HAVE a TOTP secret become datasets, the
        //    row shows the fixed sentence "Authenticator code" instead of the
        //    username, and the filled value is the CURRENT code computed at response
        //    time (short-lived by nature; if the dataset is tapped more than a few
        //    seconds later the framework still fills what it has — accepted, see the
        //    report).
        val entries = autofillVault.urlEntries()
        val matches = entries?.let {
            EntryMatcher.orderWithPreferred(
                EntryMatcher.pickMatches(target, it),
                AutofillFlow.memory.recall(flowKey),
            )
        }.orEmpty()

        // Phase 6E: on a two-factor page the candidates are the matches with a TOTP
        // secret. The id set comes from the cheap password-free walk; when it cannot
        // be read (never expected here — the vault is open), no OTP datasets are
        // offered rather than guessing.
        val candidates = if (fields.otpKey != null) {
            val otpIds = try {
                autofillVault.otpIds()
            } catch (e: Exception) {
                null
            } ?: return null
            OtpPick.withOtp(matches, otpIds)
        } else {
            matches
        }

        // Phase 6D (D28): the save offer must be attached even when there is nothing
        // to fill (a brand-new site). A response with ONLY a SaveInfo is valid by the
        // framework, so the no-match case now returns it instead of null whenever the
        // screen can carry a save (a password field, or the username-only flow page).
        // Phase 6E: an OTP page NEVER carries a SaveInfo (nothing to save there).
        val saveInfo = if (fields.otpKey == null) saveInfoFor(fields, usernameId, passwordId) else null
        if (candidates.isEmpty()) {
            if (saveInfo == null) return null
            val only = FillResponse.Builder()
            attachSave(only, saveInfo, target)
            return only.build()
        }

        val builder = FillResponse.Builder()
        for (entry in candidates) {
            val dataset = if (fields.otpKey != null) {
                otpDataset(entry, otpId)
            } else {
                dataset(entry, usernameId, passwordId)
            } ?: continue
            builder.addDataset(dataset)
        }
        if (fields.otpKey == null) {
            attachSave(builder, saveInfo, target)
        } else {
            builder.setClientState(clientState(target))
        }

        // 6. Arm the idle lock (D23): a fill counts as a use. No-op while the app is in front.
        container.autoLocker.arm(container.settingsStore.lockTimeout)

        // matches is non-empty and every dataset that failed was skipped (continue),
        // so build() cannot hit the framework's "no dataset and no authentication"
        // IllegalStateException; a theoretically-empty builder answers null instead.
        return try {
            builder.build()
        } catch (e: Exception) {
            null
        }
    }

    /** The one shared decision-and-write (the save activity runs the same code). */
    private val saveExecutor: SaveExecutor by lazy { SaveExecutor(container) }

    /**
     * The save-intent sender into the save activity: NO secret in the extras (the
     * pending login is keyed by nothing at all — the store holds one login at a
     * time). The framework launches it over the page the owner is on.
     */
    private fun saveIntentSender(): IntentSender? {
        val intent = Intent(this, AutofillSaveActivity::class.java)
        val pending = PendingIntent.getActivity(
            this,
            saveRequestCode,
            intent,
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        return pending.intentSender
    }

    /**
     * Phase 6D (D28): the SaveInfo for a screen. A password screen: required id is
     * the PASSWORD, the username id is optional — so the dialog waits for a real
     * password. A username-only flow page: required id is the USERNAME, and
     * FLAG_DELAY_SAVE postpones the dialog to the page that has the password.
     *
     * FLAG_DELAY_SAVE is API 29 (minSdk 28): guarded, and on API 28 the multi-page
     * flow simply does not get the postponed-dialog treatment (the dialog appears
     * per page as the framework defaults; the devices are 13 and 16, both >= 29).
     *
     * FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE is NOT set: it is documented for forms that
     * disappear without the activity finishing; login pages in browsers finish
     * (navigate) and the default trigger covers them, and the docs warn it can cause
     * the dialog to appear EARLY (on soft keyboards dismissing views). The card
     * asked for the docs' verdict; the docs list it as an alternative trigger, not a
     * requirement for browsers.
     */
    private fun saveInfoFor(
        fields: Fields,
        usernameId: AutofillId?,
        passwordId: AutofillId?,
    ): SaveInfo? {
        val builder = if (passwordId != null) {
            SaveInfo.Builder(
                SaveInfo.SAVE_DATA_TYPE_PASSWORD or SaveInfo.SAVE_DATA_TYPE_USERNAME,
                arrayOf(passwordId),
            )
        } else if (fields.usernameKey != null && usernameId != null) {
            // The username-only flow page: required = the username, delayed until a
            // page with a password arrives.
            SaveInfo.Builder(SaveInfo.SAVE_DATA_TYPE_USERNAME, arrayOf(usernameId))
        } else {
            return null
        }
        usernameId?.let {
            if (passwordId != null) builder.setOptionalIds(arrayOf(it))
        }
        var flags = 0
        if (passwordId == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // API 29+: postpone to the password page (the multi-page login).
            flags = flags or SaveInfo.FLAG_DELAY_SAVE
        }
        // Review fix (6D): the PASSWORD page carries NO delay flag. A delayed save is
        // only shown when a LATER context is committed, so flagging an ordinary
        // email+password page would postpone its dialog indefinitely. The username-only
        // page above is the one that waits; the password page that follows commits and
        // the framework hands onSaveRequest both contexts.
        if (flags != 0) builder.setFlags(flags)
        return builder.build()
    }

    /** Attach [saveInfo] and the small target client state to a response builder. */
    private fun attachSave(
        builder: FillResponse.Builder,
        saveInfo: SaveInfo?,
        target: FillTarget,
    ) {
        saveInfo?.let { builder.setSaveInfo(it) }
        builder.setClientState(clientState(target))
    }

    /** The target identity in the client state: NO secrets, ever. */
    private fun clientState(target: FillTarget): Bundle = Bundle().apply {
        putString(ClientStateKeys.PACKAGE, target.packageName)
        putString(ClientStateKeys.WEB_DOMAIN, target.webDomain)
        putString(ClientStateKeys.WEB_SCHEME, target.webScheme)
    }

    // --- framework plumbing ---

    /**
     * The flow-memory key for a target (Phase 6C): the web domain (lowercase, `www.`
     * stripped, the card's rule) for a web target, the package name for an app
     * target. Keys only — never a username, title or URL.
     */
    private fun flowKey(target: FillTarget): String =
        if (!target.webDomain.isNullOrBlank()) {
            var key = target.webDomain.trim().lowercase()
            if (key.startsWith("www.")) key = key.drop(4)
            key
        } else {
            target.packageName.orEmpty()
        }

    /** The dropdown row for a dataset: title and username. NEVER the password. */
    private fun presentation(entry: UrlEntry): RemoteViews {
        val views = RemoteViews(packageName, R.layout.autofill_item)
        views.setTextViewText(R.id.autofill_item_title, entry.title)
        views.setTextViewText(R.id.autofill_item_username, entry.username)
        return views
    }

    /**
     * Phase 6E: the dropdown row for an OTP dataset: the entry title and the FIXED
     * second line "Authenticator code". NEVER the code itself (the row is rendered
     * before any tap, and a screenshot of the dropdown would then carry a live code).
     */
    private fun otpPresentation(entry: UrlEntry): RemoteViews {
        val views = RemoteViews(packageName, R.layout.autofill_item)
        views.setTextViewText(R.id.autofill_item_title, entry.title)
        views.setTextViewText(R.id.autofill_item_username, getText(R.string.autofill_otp_code))
        return views
    }

    /** The locked row: one fixed sentence, nothing about any entry. */
    private fun lockedPresentation(): RemoteViews {
        val views = RemoteViews(packageName, R.layout.autofill_item)
        views.setTextViewText(R.id.autofill_item_title, getText(R.string.autofill_locked))
        views.setTextViewText(R.id.autofill_item_username, "")
        return views
    }

    /**
     * A dataset for one entry: title and username visible, both fields filled. The
     * password is fetched HERE (dataset apply time), never at match time, and the
     * String for AutofillValue.forText exists only inside this function's scope.
     *
     * setValue is deprecated in favor of setField(AutofillId, Field) — but setField is
     * API 33 only and minSdk is 28 (D24), so on API 28-32 setValue is the ONLY form.
     * The devices are 13 and 16, where setValue still works (the framework kept it).
     * Suppressed with the reason rather than branched: one code path, tested on both
     * devices. See the report's signature table.
     */
    @Suppress("DEPRECATION")
    private suspend fun dataset(
        entry: UrlEntry,
        usernameId: AutofillId?,
        passwordId: AutofillId?,
    ): Dataset? {
        val credentials = try {
            autofillVault.credentials(entry.id)
        } catch (e: Exception) {
            null
        } ?: return null
        val builder = Dataset.Builder(presentation(entry))
        // Phase 6C: the dataset id is what a DATASET_SELECTED event reports back, so
        // the flow memory can promote this entry on the next page of the same site.
        // (Verified: setId(String) is API 26, present at minSdk 28.)
        builder.setId(entry.id)
        usernameId?.let {
            builder.setValue(it, AutofillValue.forText(credentials.username))
        }
        // Username-only (Phase 6C): no password id, fill only the username.
        if (passwordId == null) return builder.build()
        // The one unavoidable String: created here, used, and dropped immediately.
        val passwordText = String(credentials.password)
        credentials.password.fill('\u0000')
        builder.setValue(passwordId, AutofillValue.forText(passwordText))
        return builder.build()
    }

    /**
     * Phase 6E: a dataset for one entry's CURRENT authenticator code. The row shows
     * the entry title and the fixed sentence "Authenticator code" (never the code
     * itself); the VALUE is the code computed at response time through the existing
     * TOTP code path (`repository.totp(id)`'s computation, reused — see
     * [AutofillVault.totpCode]). Codes are short-lived: if the dataset is chosen
     * more than a few seconds after this response was built, the framework still
     * fills what it has (an expired code), which is accepted — the owner sees the
     * countdown on the entry panel and can re-tap. A null code (entry lost its TOTP
     * between the id walk and here, the vault locked under us, a blank code) means
     * the dataset is skipped, never an error message (no text may reach the user).
     *
     * setValue is the API 26+ form; the setField replacement is API 33 only and
     * minSdk is 28 (D24), same suppression reasoning as [dataset].
     */
    @Suppress("DEPRECATION")
    private suspend fun otpDataset(entry: UrlEntry, otpId: AutofillId?): Dataset? {
        if (otpId == null) return null
        val code = try {
            autofillVault.totpCode(entry.id)
        } catch (e: Exception) {
            null
        } ?: return null
        val builder = Dataset.Builder(otpPresentation(entry))
        // Phase 6C rule carried over: the dataset id is what a DATASET_SELECTED
        // event reports back, so the flow memory can promote this entry on the next
        // page of the same site.
        builder.setId(entry.id)
        // The one unavoidable String: the code itself. Created here, handed to the
        // framework, dropped immediately; never logged, never in any extra.
        builder.setValue(otpId, AutofillValue.forText(code))
        return builder.build()
    }

    /**
     * The explicit IntentSender into the auth activity, carrying the target and the
     * field ids. FLAG_CANCEL_CURRENT or FLAG_MUTABLE: the framework must be able to
     * fill its own extras into the intent it launches (confirmed against the
     * PendingIntent and AutofillManager references: a mutable, non-stack intent is
     * what the authentication flow requires). Phase 6E: the OTP id rides along as a
     * new extra; the existing extras keep their names and meanings, so every old
     * launch still works.
     */
    private fun authIntentSender(
        target: FillTarget,
        usernameId: AutofillId?,
        passwordId: AutofillId?,
        otpId: AutofillId? = null,
    ): IntentSender? {
        val intent = Intent(this, AutofillAuthActivity::class.java).apply {
            putExtra(AutofillAuthActivity.EXTRA_PACKAGE, target.packageName)
            putExtra(AutofillAuthActivity.EXTRA_WEB_DOMAIN, target.webDomain)
            putExtra(AutofillAuthActivity.EXTRA_WEB_SCHEME, target.webScheme)
            putExtra(AutofillAuthActivity.EXTRA_USERNAME_ID, usernameId)
            putExtra(AutofillAuthActivity.EXTRA_PASSWORD_ID, passwordId)
            putExtra(AutofillAuthActivity.EXTRA_OTP_ID, otpId)
        }
        val pending = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        return pending.intentSender
    }
}
