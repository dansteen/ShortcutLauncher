package blue.steen.categoryshortcutlauncher.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SyncLogicTest {

    @Test
    fun nothingUploadedYetPushes() {
        assertEquals(SyncDecision.PUSH, decideSync("a", null, null, 0, null))
        assertEquals(SyncDecision.PUSH, decideSync("a", "a", null, 3, null))
    }

    @Test
    fun unchangedOnBothSidesDoesNothing() {
        assertEquals(SyncDecision.NONE, decideSync("a", "a", 4, 4, "x"))
    }

    @Test
    fun onlyLocalChangePushes() {
        assertEquals(SyncDecision.PUSH, decideSync("b", "a", 4, 4, "x"))
    }

    @Test
    fun onlyRemoteChangePulls() {
        assertEquals(SyncDecision.PULL, decideSync("a", "a", 5, 4, "x"))
    }

    @Test
    fun bothChangedIsAConflict() {
        assertEquals(SyncDecision.CONFLICT, decideSync("b", "a", 5, 4, "x"))
    }

    @Test
    fun firstSyncAgainstExistingRemoteAsksInsteadOfOverwriting() {
        assertEquals(SyncDecision.CONFLICT, decideSync("b", null, 1, 0, "x"))
    }

    @Test
    fun identicalContentOnBothSidesIsNotAConflict() {
        assertEquals(SyncDecision.NONE, decideSync("x", null, 1, 0, "x"))
        assertEquals(SyncDecision.NONE, decideSync("x", "a", 5, 4, "x"))
    }

    @Test
    fun referenceKeepsItsIdWhenTheNameStillMatches() {
        val current = mapOf(1L to "Swipe", 2L to "Swipe", 3L to "Loop")
        assertEquals(2L, resolveReference(2, "Swipe", current))
    }

    @Test
    fun referenceFollowsTheNameAcrossIdSpaces() {
        val current = mapOf(7L to "Loop", 9L to "Swipe")
        assertEquals(9L, resolveReference(2, "Swipe", current))
    }

    @Test
    fun referencePicksTheLowestIdAmongDuplicateNames() {
        val current = mapOf(9L to "Swipe", 4L to "Swipe")
        assertEquals(4L, resolveReference(2, "Swipe", current))
    }

    @Test
    fun referenceIsNullWhenTheTargetIsGone() {
        assertNull(resolveReference(2, "Swipe", mapOf(1L to "Loop")))
        assertNull(resolveReference(2, null, mapOf(2L to "Loop")))
    }
}
