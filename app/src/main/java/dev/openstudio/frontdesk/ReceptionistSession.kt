package dev.openstudio.frontdesk

/** Pure session protocol. Media, storage and Telecom are adapters; no Android dependency. */
class ReceptionistSession(private val config: DeskConfig, private val io: Port) {
    interface Port {
        suspend fun speak(text: String)
        suspend fun digit(timeoutMs: Long): Char?
        suspend fun recordMessage(maxMs: Long): Boolean
        fun event(name: String)
    }

    suspend fun run(screenImmediately: Boolean): String {
        val desk = FrontDesk(config.copy(ringFirst = false))
        desk.begin("")
        var selection: DeskRoute? = null
        if (!screenImmediately) {
            while (desk.stage != DeskStage.FINISHED) {
                io.event("menu:${desk.stage}")
                io.speak(desk.prompt())
                val digit = io.digit(config.waitSeconds * 1000L)
                if (digit in listOf('1', '2', '3')) desk.digit(digit!!) else desk.timeout()
            }
            selection = desk.route
        }
        if (screenImmediately || selection == DeskRoute.SCREEN) {
            io.event("screening")
            repeat(config.maxScreenTurns) { turn ->
                if (selection == null || selection == DeskRoute.SCREEN) {
                    io.speak("This is an automated call screening system. Press one for ${config.personalName}, two for ${config.businessName}, or three for other inquiries.")
                    selection = when (io.digit(config.waitSeconds * 1000L)) {
                        '1' -> DeskRoute.PERSONAL
                        '2' -> DeskRoute.BUSINESS_PRIORITY
                        '3' -> DeskRoute.OTHER
                        else -> { io.event("screen_no_selection:${turn + 1}"); DeskRoute.SCREEN }
                    }
                }
            }
        }
        if (selection == DeskRoute.SCREEN || selection == null) {
            io.event("review_required:no_selection")
            io.speak("No selection received. Goodbye.")
            return "review_no_selection"
        }
        io.event("route:$selection")
        val destination = when (selection) {
            DeskRoute.PERSONAL -> config.personalName
            DeskRoute.BUSINESS_PRIORITY -> config.businessName
            else -> "general inquiries"
        }
        io.speak("You reached the message box for $destination. To consent to recording a message on this phone, press nine. Otherwise, hang up. Business messages are marked priority.")
        if (io.digit(10000) != '9') {
            io.event("recording_declined")
            io.speak("No message recorded. Goodbye.")
            return "${selection.name.lowercase()}_no_consent"
        }
        io.event("recording_consent:9")
        io.speak("Please leave your name, callback number and message after this prompt. Press pound when finished. You have sixty seconds.")
        val saved = io.recordMessage(60000)
        io.event(if (saved) "message_saved" else "message_empty")
        io.speak(if (saved) "Your message was saved on this phone. Goodbye." else "No message received. Goodbye.")
        return "${selection.name.lowercase()}_${if (saved) "voicemail" else "empty"}"
    }
}
