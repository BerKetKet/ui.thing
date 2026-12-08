package rx.beta.blocker.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Phase 3 card: tests for the pure save helpers in EntryEdit.kt. Host JUnit only; no
 * Android or engine classes are touched (the engine-typed pieces of save/delete live in
 * KdbxVaultRepository and are not testable here).
 */
class EntryEditTest {

    private val rootTitle = "Digitalis"

    // Visible group paths below the root, as EntryMapper would build them
    // (Recycle Bin and Templates already excluded by the caller).
    private val existing = listOf(
        listOf("Personal"),
        listOf("Work"),
        listOf("Work", "Servers"),
        listOf("A / B"), // a group literally titled "A / B" (entry-rules.md ambiguity 1)
    )

    // --- groupPlacementForSave ---

    @Test fun blankLabelMeansRoot() {
        val placement = groupPlacementForSave("", rootTitle, existing)
        assertEquals(listOf<String>(), placement.startPath)
        assertEquals(listOf<String>(), placement.create)
        assertEquals(true, placement.isRoot)
    }

    @Test fun rootTitleMeansRoot() {
        val placement = groupPlacementForSave(rootTitle, rootTitle, existing)
        assertEquals(true, placement.isRoot)
    }

    @Test fun existingGroupNeedsNoCreation() {
        val placement = groupPlacementForSave("Work", rootTitle, existing)
        assertEquals(listOf("Work"), placement.startPath)
        assertEquals(listOf<String>(), placement.create)
    }

    @Test fun existingNestedGroupNeedsNoCreation() {
        val placement = groupPlacementForSave("Work / Servers", rootTitle, existing)
        assertEquals(listOf("Work", "Servers"), placement.startPath)
        assertEquals(listOf<String>(), placement.create)
    }

    @Test fun unknownGroupCreatesItBelowTheRoot() {
        val placement = groupPlacementForSave("New", rootTitle, existing)
        assertEquals(listOf<String>(), placement.startPath)
        assertEquals(listOf("New"), placement.create)
    }

    @Test fun unknownNestedGroupCreatesOnlyTheMissingTail() {
        val placement = groupPlacementForSave("Work / Fresh", rootTitle, existing)
        assertEquals(listOf("Work"), placement.startPath)
        assertEquals(listOf("Fresh"), placement.create)
    }

    @Test fun deeplyUnknownPathCreatesEverythingOutermostFirst() {
        val placement = groupPlacementForSave("Alpha / Beta / Gamma", rootTitle, existing)
        assertEquals(listOf<String>(), placement.startPath)
        assertEquals(listOf("Alpha", "Beta", "Gamma"), placement.create)
    }

    @Test fun literalSeparatorGroupIsNotSplit() {
        // "A / B" exists as ONE group title: it wins over splitting into A then B.
        val placement = groupPlacementForSave("A / B", rootTitle, existing)
        assertEquals(listOf("A / B"), placement.startPath)
        assertEquals(listOf<String>(), placement.create)
    }

    @Test fun groupNamedLikeTheRootIsTheRoot() {
        // resolveGroupPath matches the root title exactly (trimmed), like EntryMapper builds it.
        val placement = groupPlacementForSave(" $rootTitle ", rootTitle, existing)
        assertEquals(true, placement.isRoot)
    }

    // --- moveTarget ---

    @Test fun unchangedLabelMeansNoMove() {
        assertNull(
            moveTarget("Work", "Work", rootTitle, listOf("Work"), existing),
        )
    }

    @Test fun unchangedLabelMeansNoMoveEvenWhenAmbiguous() {
        // Entry sits in the literal "A / B" group; the same string back must never move it
        // (entry-rules.md: resolving an unchanged string can move it to the nested one).
        assertNull(
            moveTarget("A / B", "A / B", rootTitle, listOf("A / B"), existing),
        )
    }

    @Test fun changedLabelResolvingToCurrentPathMeansNoMove() {
        // The entry's shown label is stale ("Old") but it really lives in Work / Servers;
        // picking "Work / Servers" resolves to where it already is, so no move happens.
        assertNull(
            moveTarget("Old", "Work / Servers", rootTitle, listOf("Work", "Servers"), existing),
        )
    }

    @Test fun changedLabelNamesANewTargetSoItMoves() {
        assertEquals(
            listOf("Personal"),
            moveTarget("Work", "Personal", rootTitle, listOf("Work"), existing),
        )
    }

    @Test fun changedLabelMeaningTheRootMovesToRoot() {
        assertEquals(
            listOf<String>(),
            moveTarget("Work", rootTitle, rootTitle, listOf("Work"), existing),
        )
    }

    @Test fun unknownTargetStillMovesAndCreates() {
        assertEquals(
            listOf("New"),
            moveTarget("Work", "New", rootTitle, listOf("Work"), existing),
        )
    }
}
