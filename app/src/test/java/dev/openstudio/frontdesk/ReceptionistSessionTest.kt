package dev.openstudio.frontdesk

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ReceptionistSessionTest {
    private class Fake(vararg input: Char?) : ReceptionistSession.Port {
        val keys = input.toMutableList()
        val prompts = mutableListOf<String>()
        val events = mutableListOf<String>()
        var recordings = 0
        override suspend fun speak(text: String) { prompts += text }
        override suspend fun digit(timeoutMs: Long): Char? = if (keys.isEmpty()) null else keys.removeAt(0)
        override suspend fun recordMessage(maxMs: Long): Boolean { recordings++; assertEquals(60000L, maxMs); return true }
        override fun event(name: String) { events += name }
    }
    @Test fun routesAndConsent() = runBlocking {
        for ((digit, route) in listOf('1' to "personal", '2' to "business_priority", '3' to "other")) {
            val io = Fake(digit, '9')
            assertEquals("${route}_voicemail", ReceptionistSession(DeskConfig(), io).run(false))
            assertEquals(1, io.recordings)
            assertTrue(io.events.indexOf("recording_consent:9") < io.events.indexOf("message_saved"))
        }
    }
    @Test fun noInputIsBoundedAndReviewable() = runBlocking {
        val io = Fake()
        assertEquals("review_no_selection", ReceptionistSession(DeskConfig(maxScreenTurns = 2), io).run(false))
        assertEquals(2, io.events.count { it.startsWith("screen_no_selection:") })
        assertEquals(0, io.recordings)
        assertTrue(io.events.contains("review_required:no_selection"))
    }
    @Test fun screenCanRecoverToBusiness() = runBlocking {
        val io = Fake(null, '2', '9')
        assertEquals("business_priority_voicemail", ReceptionistSession(DeskConfig(), io).run(true))
        assertEquals(1, io.recordings)
    }
    @Test fun noConsentNeverRecords() = runBlocking {
        for (digit in listOf(null, '1', '#')) {
            val io = Fake('3', digit)
            assertEquals("other_no_consent", ReceptionistSession(DeskConfig(), io).run(false))
            assertEquals(0, io.recordings)
        }
    }
    @Test fun invalidMenuInputAdvancesInsteadOfLooping() = runBlocking {
        val io = Fake('9', '0', '#', '*')
        assertEquals("review_no_selection", ReceptionistSession(DeskConfig(maxScreenTurns = 1), io).run(false))
        assertEquals(0, io.recordings)
    }
    @Test fun mediaFailurePropagates() = runBlocking {
        val io = object : ReceptionistSession.Port {
            override suspend fun speak(text: String) { error("transport lost") }
            override suspend fun digit(timeoutMs: Long): Char? = error("unreachable")
            override suspend fun recordMessage(maxMs: Long): Boolean = error("unreachable")
            override fun event(name: String) = Unit
        }
        assertTrue(runCatching { ReceptionistSession(DeskConfig(), io).run(false) }.isFailure)
    }
}
