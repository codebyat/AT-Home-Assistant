package dev.at.robot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryEngineTest {
    @Test fun extractsValidJsonWithMarkdownFences() {
        val raw = """
            ```json
            {"episode": "Discussed study routine and setting morning alarm.", "facts": ["Prefers coffee before 8 AM", "Studying for gate exam", "Prefers coffee before 8 AM", "x"]}
            ```
        """.trimIndent()
        val res = MemoryEngine.parseExtraction(raw)
        assertNotNull(res)
        assertEquals("Discussed study routine and setting morning alarm.", res!!.episode)
        assertEquals(2, res.facts.size)
        assertEquals("Prefers coffee before 8 AM", res.facts[0])
    }

    @Test fun rejectsEmptyOrMalformedExtractions() {
        assertNull(MemoryEngine.parseExtraction("not json"))
        assertNull(MemoryEngine.parseExtraction("""{"episode": "", "facts": []}"""))
    }

    @Test fun checksTurnMinimumThreshold() {
        assertFalse(MemoryEngine.shouldExtract(listOf("hi" to "hello")))
        assertTrue(MemoryEngine.shouldExtract(listOf("hi" to "hello", "set timer" to "done")))
    }
}
