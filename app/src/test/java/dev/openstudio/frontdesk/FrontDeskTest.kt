package dev.openstudio.frontdesk

import org.junit.Assert.*
import org.junit.Test

class FrontDeskTest {
    @Test fun menuOrderAndTimeout() {
        val desk = FrontDesk(DeskConfig())
        assertTrue(desk.begin("6175550100").contains("Ringing handset"))
        assertTrue(desk.timeout().contains("Ian Cossette"))
        assertTrue(desk.timeout().contains("Friguls Gutter Cleaning"))
        assertTrue(desk.timeout().contains("other inquiries"))
        assertTrue(desk.timeout().contains("spam prevention system"))
        desk.timeout()
        assertEquals(DeskRoute.SCREEN, desk.route)
    }
    @Test fun businessPriorityAndEarlySelection() {
        val desk = FrontDesk(DeskConfig())
        desk.begin("6175550100"); desk.timeout(); desk.digit('2')
        assertEquals(DeskRoute.BUSINESS_PRIORITY, desk.route)
    }
    @Test fun answeringPreventsVoicemail() {
        val desk = FrontDesk(DeskConfig())
        desk.begin("6175550100")
        assertEquals(DeskStage.RINGING, desk.stage)
        assertTrue(desk.answer())
        desk.timeout()
        assertEquals(DeskStage.FINISHED, desk.stage)
        assertEquals(DeskRoute.RING, desk.route)
    }
    @Test fun geographicScreenWithRecovery() {
        val desk = FrontDesk(DeskConfig())
        for (number in listOf("2675550100", "12135550100")) {
            desk.begin(number); assertEquals(DeskRoute.SCREEN, desk.route)
            desk.digit('2'); assertEquals(DeskRoute.BUSINESS_PRIORITY, desk.route)
        }
    }
    @Test fun knownCallerOverride() {
        val desk = FrontDesk(DeskConfig(allowedNumbers = listOf("+1 267 555 0100")))
        desk.begin("2675550100"); assertEquals(DeskRoute.RING, desk.route)
        desk.begin("2135550100", known = true); assertEquals(DeskRoute.RING, desk.route)
    }
    @Test fun configRoundTripAndValidation() {
        val config = DeskConfig()
        assertEquals(config, DeskConfig.parse(DeskConfig.encode(config)))
        assertTrue(runCatching { config.copy(waitSeconds = 0).validated() }.isFailure)
        assertTrue(runCatching { config.copy(recordByDefault = true).validated() }.isFailure)
        assertTrue(runCatching { DeskConfig.parse("{\"version\":9}") }.isFailure)
    }
    @Test fun promptCombinations() {
        assertEquals(2000, LocalScreenPrompts.combinationCount)
        assertEquals(2000, (0 until 2000).map(LocalScreenPrompts::prompt).toSet().size)
    }
}
