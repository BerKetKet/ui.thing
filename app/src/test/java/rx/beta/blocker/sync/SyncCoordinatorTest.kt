package rx.beta.blocker.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vault.ui.SyncState

class SyncCoordinatorTest {

    private val synced = SyncState.Synced("Synced 12:41")

    // DownloadFresh

    @Test fun downloadFresh_restoresVault_andRemembersHash() = runBlocking {
        val r = Rig(localText = null, remoteText = "remote-v1")
        assertEquals(synced, r.coordinator.sync())
        assertEquals("remote-v1", r.local.text())
        assertEquals(md5("remote-v1"), r.store.baseHash)
        assertNull(r.local.temp)
        assertFalse("must not upload", r.provider.calls.contains("upload"))
        assertFalse("must not create", r.provider.calls.contains("create"))
    }

    @Test fun downloadFresh_noVaultOnKoofr_isAnErrorAndWritesNothing() = runBlocking {
        val r = Rig(localText = null, remoteText = null)
        assertEquals(SyncState.Error("No vault on Koofr at /keepass/master.keepass.kdbx"), r.coordinator.sync())
        assertNull(r.local.bytes)
        assertTrue(r.local.ops.isEmpty())
        assertNull(r.store.baseHash)
    }

    @Test fun downloadFresh_damagedBytes_areRejected_andNothingIsWritten() = runBlocking {
        val r = Rig(localText = null, remoteText = "remote-v1")
        r.provider.downloadOverride = "garbage".toByteArray()
        assertEquals(SyncState.Error("Download was damaged, try again"), r.coordinator.sync())
        assertNull(r.local.bytes)
        assertTrue("nothing may even reach the temp file", r.local.ops.isEmpty())
        assertNull(r.store.baseHash)
    }

    @Test fun downloadFresh_localFileAppearsMeanwhile_isNeverOverwritten() = runBlocking {
        val r = Rig(localText = null, remoteText = "remote-v1")
        r.provider.onDownload = { r.local.bytes = "appeared".toByteArray() }
        r.coordinator.sync()
        assertEquals("appeared", r.local.text())
        assertNull(r.local.temp)
    }

    @Test fun replaceLocal_commitFails_cleansUpTemp_andKeepsOldFileAndBase() = runBlocking {
        val r = Rig(localText = "v1", base = md5("v1"), remoteText = "v2")
        r.local.failCommit = java.io.IOException("disk full")
        assertEquals(SyncState.Error("Sync failed"), r.coordinator.sync())
        assertNull(r.local.temp)
        assertEquals("v1", r.local.text())
        assertEquals(md5("v1"), r.store.baseHash)
    }

    @Test fun replaceLocal_raceDiscardsTheTempFile() = runBlocking {
        val r = Rig(localText = "v1", base = md5("v1"), remoteText = "v2")
        r.provider.onDownload = { r.local.bytes = "v1-edited".toByteArray() }
        r.coordinator.sync()
        assertTrue(r.local.ops.contains("discard"))
        assertFalse(r.local.ops.contains("commit"))
    }

    // ReplaceLocalFromRemote

    @Test fun replaceLocal_onlyRemoteChanged_replacesFile() = runBlocking {
        val r = Rig(localText = "v1", base = md5("v1"), remoteText = "v2")
        assertEquals(synced, r.coordinator.sync())
        assertEquals("v2", r.local.text())
        assertEquals(md5("v2"), r.store.baseHash)
        assertEquals(listOf("writeTemp", "commit"), r.local.ops)
    }

    @Test fun replaceLocal_damagedBytes_leaveLocalUntouched() = runBlocking {
        val r = Rig(localText = "v1", base = md5("v1"), remoteText = "v2")
        r.provider.downloadOverride = "garbage".toByteArray()
        assertEquals(SyncState.Error("Download was damaged, try again"), r.coordinator.sync())
        assertEquals("v1", r.local.text())
        assertEquals(md5("v1"), r.store.baseHash)
    }

    @Test fun replaceLocal_localEditedDuringDownload_keepsTheEdit_andDefers() = runBlocking {
        val r = Rig(localText = "v1", base = md5("v1"), remoteText = "v2")
        r.provider.onDownload = { r.local.bytes = "v1-edited".toByteArray() }
        val result = r.coordinator.sync()
        assertEquals("v1-edited", r.local.text())
        assertNull(r.local.temp)
        assertEquals(md5("v1"), r.store.baseHash)
        assertTrue(r.coordinator.mergePending)
        assertEquals(SyncState.Synced("Koofr has changes, they will merge after unlock"), result)
    }

    @Test fun replaceLocal_vaultUnlockedDuringDownload_doesNotSwapFile() = runBlocking {
        val r = Rig(localText = "v1", base = md5("v1"), remoteText = "v2")
        r.provider.onDownload = { r.merger.unlocked = true }
        r.coordinator.sync()
        // second attempt sees an unlocked vault and merges instead of swapping the file
        assertEquals(1, r.merger.merges)
        assertEquals("v1+v2", r.local.text())
    }

    // Upload

    @Test fun upload_isGuardedByTheBaseHash() = runBlocking {
        val r = Rig(localText = "v2", base = md5("v1"), remoteText = "v1")
        assertEquals(synced, r.coordinator.sync())
        assertEquals(listOf(Triple(r.path, md5("v2"), md5("v1"))), r.provider.uploads)
        assertEquals("v2", r.provider.text(r.path))
        assertEquals(md5("v2"), r.store.baseHash)
    }

    @Test fun upload_remoteMovedAfterPlanning_isRefusedAndNotOverwritten() = runBlocking {
        val r = Rig(localText = "v2", base = md5("v1"), remoteText = "v1")
        r.provider.onUpload = { r.provider.put(r.path, "desktop-edit") }
        r.coordinator.sync()
        assertEquals("desktop-edit", r.provider.text(r.path))
        assertEquals(md5("v1"), r.store.baseHash)
    }

    @Test fun upload_remoteKeepsMoving_givesUpAfterOneRetry() = runBlocking {
        val r = Rig(localText = "v2", base = md5("v1"), remoteText = "v1")
        r.merger.unlocked = true
        r.merger.local = r.local
        var n = 0
        r.provider.onUpload = { r.provider.put(r.path, "desktop-${n++}") }
        val result = r.coordinator.sync()
        assertEquals(SyncState.Error("Koofr changed while syncing, will retry"), result)
        assertEquals(2, r.provider.uploads.size)
        assertEquals(md5("v1"), r.store.baseHash)
    }

    @Test fun upload_returnedHashMismatch_isNotTrusted() = runBlocking {
        val r = Rig(localText = "v2", base = md5("v1"), remoteText = "v1")
        r.provider.uploadReturnsHash = md5("something else")
        assertEquals(SyncState.Error("Upload could not be verified"), r.coordinator.sync())
        assertEquals(md5("v1"), r.store.baseHash)
    }

    // Nothing, Remember, Missing, Create

    @Test fun nothingToDo_touchesNothing() = runBlocking {
        val r = Rig(localText = "v1", base = md5("v1"), remoteText = "v1")
        assertEquals(synced, r.coordinator.sync())
        assertEquals(listOf("remoteVersion"), r.provider.calls)
        assertTrue(r.local.ops.isEmpty())
    }

    @Test fun rememberHash_storesBase_withoutTransfers() = runBlocking {
        val r = Rig(localText = "v1", base = null, remoteText = "v1")
        assertEquals(synced, r.coordinator.sync())
        assertEquals(md5("v1"), r.store.baseHash)
        assertEquals(listOf("remoteVersion"), r.provider.calls)
    }

    @Test fun remoteHashInUpperCase_isNormalised_notTreatedAsAChange() = runBlocking {
        val r = Rig(localText = "v1", base = md5("v1"), remoteText = "v1")
        r.provider.versionOverride = md5("v1").uppercase()
        r.coordinator.sync()
        assertEquals(listOf("remoteVersion"), r.provider.calls)
    }

    @Test fun missingRemote_afterSync_isAnError_andNeverUploads() = runBlocking {
        val r = Rig(localText = "v1", base = md5("v1"), remoteText = null)
        val result = r.coordinator.sync()
        assertTrue(result is SyncState.Error)
        assertEquals(listOf("remoteVersion"), r.provider.calls)
        assertEquals(md5("v1"), r.store.baseHash)
    }

    @Test fun createRemote_uploadsOurFile_andRemembersHash() = runBlocking {
        val r = Rig(localText = "v1", base = null, remoteText = null)
        assertEquals(synced, r.coordinator.sync())
        assertEquals("v1", r.provider.text(r.path))
        assertEquals(md5("v1"), r.store.baseHash)
    }

    @Test fun createRemote_returnedHashMismatch_isNotTrusted() = runBlocking {
        val r = Rig(localText = "v1", base = null, remoteText = null)
        r.provider.createReturnsHash = md5("something else")
        assertEquals(SyncState.Error("Upload could not be verified"), r.coordinator.sync())
        assertNull(r.store.baseHash)
    }

    @Test fun createRemote_fileAppearsMeanwhile_neverOverwrites() = runBlocking {
        val r = Rig(localText = "v1", base = null, remoteText = null)
        r.provider.onCreate = { r.provider.put(r.path, "someone-else") }
        // first attempt: remoteVersion saw nothing, create finds a file, second attempt plans again
        r.coordinator.sync()
        assertEquals("someone-else", r.provider.text(r.path))
        assertEquals(2, r.provider.calls.count { it == "remoteVersion" })
        assertTrue(r.provider.creates.isEmpty())
    }

    // MergeThenUpload

    @Test fun merge_success_uploadsMergedFile_guardedByRemoteHash() = runBlocking {
        val r = Rig(localText = "mine", base = md5("old"), unlocked = true, remoteText = "theirs")
        assertEquals(synced, r.coordinator.sync())
        assertEquals(listOf("theirs"), r.merger.incomingSeen)
        assertEquals("mine+theirs", r.provider.text(r.path))
        assertEquals(listOf(Triple(r.path, md5("mine+theirs"), md5("theirs"))), r.provider.uploads)
        assertEquals(md5("mine+theirs"), r.store.baseHash)
        assertFalse(r.coordinator.mergePending)
    }

    @Test fun merge_damagedDownload_isNotMerged() = runBlocking {
        val r = Rig(localText = "mine", base = md5("old"), unlocked = true, remoteText = "theirs")
        r.provider.downloadOverride = "garbage".toByteArray()
        assertEquals(SyncState.Error("Download was damaged, try again"), r.coordinator.sync())
        assertEquals(0, r.merger.merges)
    }

    @Test fun merge_remoteMovesAgain_retriesOnce_andMergesTheNewRemote() = runBlocking {
        val r = Rig(localText = "mine", base = md5("old"), unlocked = true, remoteText = "theirs")
        var first = true
        r.provider.onUpload = {
            if (first) {
                first = false
                r.provider.put(r.path, "theirs-2")
            }
        }
        assertEquals(synced, r.coordinator.sync())
        assertEquals(2, r.merger.merges)
        assertEquals("theirs-2", r.merger.incomingSeen.last())
        assertEquals(md5("theirs-2"), r.provider.uploads.last().third)
        assertTrue(r.provider.text(r.path)!!.endsWith("+theirs-2"))
    }

    @Test fun merge_remoteKeepsMoving_stopsAfterOneRetry() = runBlocking {
        val r = Rig(localText = "mine", base = md5("old"), unlocked = true, remoteText = "theirs")
        var n = 0
        r.provider.onUpload = { r.provider.put(r.path, "theirs-${n++}") }
        assertEquals(SyncState.Error("Koofr changed while syncing, will retry"), r.coordinator.sync())
        assertEquals(2, r.provider.uploads.size)
        assertEquals(md5("old"), r.store.baseHash)
    }

    // Defer, onUnlocked

    @Test fun defer_whileLocked_doesNothingButRemember() = runBlocking {
        val r = Rig(localText = "mine", base = md5("old"), unlocked = false, remoteText = "theirs")
        val result = r.coordinator.sync()
        assertEquals(SyncState.Synced("Koofr has changes, they will merge after unlock"), result)
        assertTrue(r.coordinator.mergePending)
        assertEquals(listOf("remoteVersion"), r.provider.calls)
        assertEquals("mine", r.local.text())
        assertEquals("theirs", r.provider.text(r.path))
    }

    @Test fun onUnlocked_runsTheDeferredMerge() = runBlocking {
        val r = Rig(localText = "mine", base = md5("old"), unlocked = false, remoteText = "theirs")
        r.coordinator.sync()
        assertTrue(r.coordinator.mergePending)
        r.merger.unlocked = true
        assertEquals(synced, r.coordinator.onUnlocked())
        assertFalse(r.coordinator.mergePending)
        assertEquals("mine+theirs", r.provider.text(r.path))
        assertEquals(1, r.merger.merges)
    }

    // Conflict copy (D10)

    @Test fun failedMerge_uploadsOneConflictCopy_perLocalHash() = runBlocking {
        val r = Rig(localText = "mine", base = md5("old"), unlocked = true, remoteText = "theirs")
        r.merger.failure = IllegalStateException("secret-entry-title")
        r.clock.now = 123L
        val result = r.coordinator.sync()
        assertEquals(SyncState.Error(SyncCoordinator.CONFLICT_MESSAGE), result)
        assertEquals(1, r.provider.creates.size)
        assertEquals("/keepass/master.keepass.conflict-123.kdbx", r.provider.creates[0].first)
        assertEquals("mine", String(r.provider.creates[0].second))
        assertEquals(md5("mine"), r.store.conflictHash)
        assertEquals("theirs", r.provider.text(r.path))
        assertEquals(md5("old"), r.store.baseHash)

        // same local hash again: still reported, not uploaded again
        r.clock.now = 456L
        assertEquals(SyncState.Error(SyncCoordinator.CONFLICT_MESSAGE), r.coordinator.sync())
        assertEquals(1, r.provider.creates.size)

        // local file changed: a new hash earns a new copy
        r.local.bytes = "mine-2".toByteArray()
        r.clock.now = 789L
        r.coordinator.sync()
        assertEquals(2, r.provider.creates.size)
        assertEquals("/keepass/master.keepass.conflict-789.kdbx", r.provider.creates[1].first)
    }

    @Test fun conflictCopy_uploadFailsOffline_isRetriedNextTime() = runBlocking {
        val r = Rig(localText = "mine", base = md5("old"), unlocked = true, remoteText = "theirs")
        r.merger.failure = IllegalStateException("x")
        r.provider.failCreate = SyncException.Offline()
        assertEquals(SyncState.Offline("Offline"), r.coordinator.sync())
        assertNull(r.store.conflictHash)
        r.provider.failCreate = null
        r.coordinator.sync()
        assertEquals(1, r.provider.creates.size)
    }

    @Test fun lockedVault_neverMakesAConflictCopy() = runBlocking {
        val r = Rig(localText = "mine", base = md5("old"), unlocked = false, remoteText = "theirs")
        r.merger.failure = IllegalStateException("x")
        r.coordinator.sync()
        assertTrue(r.provider.creates.isEmpty())
    }

    // Error mapping

    @Test fun offline_mapsToOffline() = runBlocking {
        val r = Rig(localText = "v1", base = md5("v1"), remoteText = "v1")
        r.provider.failRemoteVersion = SyncException.Offline()
        assertEquals(SyncState.Offline("Offline"), r.coordinator.sync())
    }

    @Test fun unauthorized_mapsToWrongPassword() = runBlocking {
        val r = Rig(localText = "v1", base = md5("v1"), remoteText = "v1")
        r.provider.failRemoteVersion = SyncException.Unauthorized()
        assertEquals(SyncState.Error("Wrong Koofr password"), r.coordinator.sync())
        assertEquals(1, r.provider.calls.size)
    }

    @Test fun rateLimited_mapsToTryLater_withoutRetrying() = runBlocking {
        val r = Rig(localText = "v1", base = md5("v1"), remoteText = "v1")
        r.provider.failRemoteVersion = SyncException.RateLimited()
        assertEquals(SyncState.Error("Koofr is rate limiting, try later"), r.coordinator.sync())
        assertEquals(1, r.provider.calls.size)
    }

    @Test fun unexpectedException_text_neverReachesTheState() = runBlocking {
        val r = Rig(localText = "v1", base = md5("v1"), remoteText = "v1")
        r.provider.failRemoteVersion = RuntimeException("https://koofr/x?password=hunter2")
        val result = r.coordinator.sync()
        assertEquals(SyncState.Error("Sync failed"), result)
        assertFalse(result.text.contains("hunter2"))
    }

    @Test fun afterAnError_nextRunCanSucceed() = runBlocking {
        val r = Rig(localText = "v1", base = md5("v1"), remoteText = "v1")
        r.provider.failRemoteVersion = SyncException.Offline()
        r.coordinator.sync()
        r.provider.failRemoteVersion = null
        assertEquals(synced, r.coordinator.sync())
        assertEquals(synced, r.coordinator.state.value)
    }

    // State, mutex, credentials

    @Test fun state_isSyncingDuringARun() = runBlocking {
        val r = Rig(localText = "v1", base = md5("v1"), remoteText = "v1")
        var seen: SyncState? = null
        r.provider.onRemoteVersion = { seen = r.coordinator.state.value }
        r.coordinator.sync()
        assertEquals(SyncState.Syncing(), seen)
    }

    @Test fun cancelledRun_restoresThePreviousState() = runBlocking {
        val r = Rig(localText = "v1", base = md5("v1"), remoteText = "v1")
        r.coordinator.sync()
        val entered = CompletableDeferred<Unit>()
        r.provider.onRemoteVersion = {
            entered.complete(Unit)
            delay(60_000)
        }
        val job = launch { r.coordinator.sync() }
        entered.await()
        job.cancelAndJoin()
        assertEquals(synced, r.coordinator.state.value)
    }

    @Test fun concurrentRuns_neverOverlap() = runBlocking {
        val r = Rig(localText = "v1", base = md5("v1"), remoteText = "v1")
        var active = 0
        var maxActive = 0
        r.provider.onRemoteVersion = {
            active++
            maxActive = maxOf(maxActive, active)
            delay(20)
            active--
        }
        List(4) { async { r.coordinator.sync() } }.awaitAll()
        assertEquals(1, maxActive)
        assertEquals(4, r.provider.calls.count { it == "remoteVersion" })
    }

    @Test fun noCredentials_doesNothingAtAll() = runBlocking {
        val r = Rig(localText = "v1", base = md5("v1"), remoteText = "v2")
        r.canSync = false
        val before = r.coordinator.state.value
        assertEquals(before, r.coordinator.sync())
        assertTrue(r.provider.calls.isEmpty())
        assertEquals("v1", r.local.text())
    }

    // Helpers

    @Test fun md5Hex_knownVector_isLowercase() {
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", SyncCoordinator.md5Hex(ByteArray(0)))
        assertEquals("5d41402abc4b2a76b9719d911017c592", SyncCoordinator.md5Hex("hello".toByteArray()))
    }

    @Test fun conflictPath_sitsNextToTheVault() {
        assertEquals(
            "/keepass/master.keepass.conflict-42.kdbx",
            SyncCoordinator.conflictPath("/keepass/master.keepass.kdbx", 42),
        )
    }
}
