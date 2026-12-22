package dev.at.robot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SmartCardsTest {
    @Test fun cardDefaultsRemainBackwardCompatible() {
        val c = Card("Title", "Body")
        assertEquals("Title", c.title)
        assertEquals("Body", c.body)
        assertNull(c.smart)
    }

    @Test fun checklistAndQuizStatesTrackSelections() {
        val q = SmartKind.Quiz("2 + 2?", listOf("3", "4", "5", "6"), answerIdx = 1)
        assertEquals(-1, q.pickedIdx)
        val answered = q.copy(pickedIdx = 1)
        assertEquals(answered.answerIdx, answered.pickedIdx)

        val cl = SmartKind.Checklist("shopping", listOf("Milk", "Bread"))
        assertEquals(2, cl.items.size)
    }
}
