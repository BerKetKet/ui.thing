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
import android.service.autofill.SaveCallback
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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The autofill-side reads over the same engine the activity uses (D23). */
    private val autofillVault: AutofillVault by lazy {
        AutofillVault((application as DigitalisApp).container)
    }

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

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        // Saving is a later card; the safe answer is "handled with nothing saved".
        callback.onSuccess()
    }

    /** The whole decision tree, in the card's order. */
    private suspend fun buildResponse(request: FillRequest): FillResponse? {
        val structure = request.fillContexts.lastOrNull()?.structure ?: return null

        // 1. Walk the structure once: FieldNodes for autofillable nodes, target data.
        val screen = walk(structure) ?: return null

        // 2. Never fill Digitalis's own screens (D25): our unlock field must never
        //    offer a dropdown of vault contents.
        if (screen.packageName == packageName) return null

        // 3. Classify. Three cases now (Phase 6C): a password screen (6B behavior),
        //    a username-only screen (a FOCUSED, signalled username field and no
        //    password field anywhere — the email-first login page), or nothing.
        val fields = FieldClassifier.classify(screen.nodes) ?: return null

        val usernameId = screen.idOf(fields.usernameKey) ?: return null
        val passwordId = screen.idOf(fields.passwordKey)
        val fillableIds = listOfNotNull(usernameId, passwordId).toTypedArray()
        if (fillableIds.isEmpty()) return null

        // The target's web origin is the origin of the nodes we would FILL, never "the first
        // domain anywhere on the page": a legitimate page can embed a hostile iframe, and
        // the framework reports each node's own origin. The origin of the PASSWORD node is
        // the reference when there is one (6B), of the USERNAME node when there is not
        // (6C username-only). If the username and password nodes do not share one origin,
        // fill nothing.
        val originKey = fields.passwordKey ?: fields.usernameKey ?: return null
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
        //    The row carries the username id, plus the password id when there is one.
        if (!container.engine.isOpen) {
            val intentSender = authIntentSender(target, usernameId, passwordId) ?: return null
            return FillResponse.Builder()
                .setAuthentication(fillableIds, intentSender, lockedPresentation())
                .build()
        }

        // 5. Open: match, order with the previous page's choice first (Phase 6C), and
        //    only matching entries become datasets (max 20, D25).
        val entries = autofillVault.urlEntries() ?: return null
        val matches = EntryMatcher.orderWithPreferred(
            EntryMatcher.pickMatches(target, entries),
            AutofillFlow.memory.recall(flowKey),
        )
        if (matches.isEmpty()) return null

        val builder = FillResponse.Builder()
        for (entry in matches) {
            val dataset = dataset(entry, usernameId, passwordId) ?: continue
            builder.addDataset(dataset)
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

    // --- the AssistStructure walk ---

    /** One walked screen: flat FieldNodes in document order plus each node's own web origin. */
    private class Screen(
        val packageName: String?,
        val nodes: List<FieldNode>,
        val ids: List<AutofillId?>,
        val domains: List<String?>,
        val schemes: List<String?>,
    ) {
        fun idOf(key: Int?): AutofillId? = key?.let { ids.getOrNull(it) }
        fun domainOf(key: Int): String? = domains.getOrNull(key)
        fun schemeOf(key: Int): String? = schemes.getOrNull(key)
    }

    /**
     * Walk every window and view node depth-first, bounded by [maxNodes]. Builds a
     * FieldNode for every node with a non-null autofillId. Each node gets its OWN web
     * origin: the node's webDomain and webScheme when it reports one, otherwise the
     * nearest ancestor's (a frame's fields belong to the frame's origin, not the page's).
     */
    private fun walk(structure: AssistStructure): Screen? {
        val packageName = structure.activityComponent?.packageName
        val nodes = mutableListOf<FieldNode>()
        val ids = mutableListOf<AutofillId?>()
        val domains = mutableListOf<String?>()
        val schemes = mutableListOf<String?>()
        var visited = 0
        for (w in 0 until structure.windowNodeCount) {
            val root = structure.getWindowNodeAt(w).rootViewNode
            visited = walkNode(root, visited, nodes, ids, domains, schemes, null, null)
            if (visited > maxNodes) return null
        }
        return Screen(packageName, nodes, ids, domains, schemes)
    }

    /** Depth-first node walk, returning the new visit count. */
    private fun walkNode(
        node: AssistStructure.ViewNode,
        visited: Int,
        nodes: MutableList<FieldNode>,
        ids: MutableList<AutofillId?>,
        domains: MutableList<String?>,
        schemes: MutableList<String?>,
        inheritedDomain: String?,
        inheritedScheme: String?,
    ): Int {
        if (visited > maxNodes) return visited
        val ownDomain = node.webDomain?.takeIf { it.isNotBlank() }
        val domain = ownDomain ?: inheritedDomain
        val scheme = if (ownDomain != null) node.webScheme else inheritedScheme
        val id = node.autofillId
        if (id != null) {
            ids.add(id)
            domains.add(domain)
            schemes.add(scheme)
            nodes.add(
                FieldNode(
                    key = ids.size - 1,
                    focused = node.isFocused,
                    autofillHints = node.autofillHints?.toList().orEmpty(),
                    inputType = node.inputType,
                    idEntry = node.idEntry,
                    hint = node.hint,
                    htmlType = node.htmlInfo?.attributes
                        ?.firstOrNull { it.first == "type" }?.second,
                    htmlAutocomplete = node.htmlInfo?.attributes
                        ?.firstOrNull { it.first == "autocomplete" }?.second,
                    visible = node.visibility == android.view.View.VISIBLE,
                ),
            )
        }
        var count = visited + 1
        for (i in 0 until node.childCount) {
            count = walkNode(node.getChildAt(i), count, nodes, ids, domains, schemes, domain, scheme)
            if (count > maxNodes) return count
        }
        return count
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
     * The explicit IntentSender into the auth activity, carrying the target and both
     * field ids. FLAG_CANCEL_CURRENT or FLAG_MUTABLE: the framework must be able to
     * fill its own extras into the intent it launches (confirmed against the
     * PendingIntent and AutofillManager references: a mutable, non-stack intent is
     * what the authentication flow requires).
     */
    private fun authIntentSender(
        target: FillTarget,
        usernameId: AutofillId?,
        passwordId: AutofillId?,
    ): IntentSender? {
        val intent = Intent(this, AutofillAuthActivity::class.java).apply {
            putExtra(AutofillAuthActivity.EXTRA_PACKAGE, target.packageName)
            putExtra(AutofillAuthActivity.EXTRA_WEB_DOMAIN, target.webDomain)
            putExtra(AutofillAuthActivity.EXTRA_WEB_SCHEME, target.webScheme)
            putExtra(AutofillAuthActivity.EXTRA_USERNAME_ID, usernameId)
            putExtra(AutofillAuthActivity.EXTRA_PASSWORD_ID, passwordId)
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
