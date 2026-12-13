package dev.openstudio.frontdesk

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class DeskConfig(
    val version: Int = 1,
    val personalName: String = "Ian Cossette",
    val businessName: String = "Friguls Gutter Cleaning",
    val waitSeconds: Int = 5,
    val ringSeconds: Int = 25,
    val ringFirst: Boolean = true,
    val screenAreaCodes: List<String> = (
        "215 223 267 272 412 445 484 570 582 610 717 724 814 835 878 " +
        "209 213 279 310 323 341 350 357 369 408 415 424 442 510 530 559 562 619 626 628 650 657 661 669 707 714 738 747 760 805 818 820 831 837 840 858 909 916 925 949 951"
    ).split(" "),
    val allowedNumbers: List<String> = emptyList(),
    val maxScreenTurns: Int = 3,
    val recordByDefault: Boolean = false,
) {
    fun validated(): DeskConfig {
        require(version == 1) { "Unsupported configuration version" }
        require(personalName.isNotBlank() && personalName.length <= 100 && businessName.isNotBlank() && businessName.length <= 100) { "Names must contain 1 to 100 characters" }
        require(waitSeconds in 3..15 && ringSeconds in 10..60 && maxScreenTurns in 1..5) { "Wait must be 3–15 seconds; ring 10–60 seconds; screening 1–5 turns" }
        require(screenAreaCodes.size <= 999 && screenAreaCodes.all { it.matches(Regex("[2-9][0-9]{2}")) }) { "Invalid area code" }
        require(allowedNumbers.size <= 500 && allowedNumbers.all { normalize(it) != null }) { "Invalid allowlisted number" }
        require(!recordByDefault) { "Recording requires explicit caller consent" }
        return this
    }
    companion object {
        private val json = Json { prettyPrint = true; encodeDefaults = true; ignoreUnknownKeys = false }
        fun parse(raw: String): DeskConfig {
            require(raw.length <= 65536) { "Configuration too large" }
            return json.decodeFromString(serializer(), raw).validated()
        }
        fun encode(config: DeskConfig): String = json.encodeToString(serializer(), config.validated())
        fun normalize(raw: String): String? {
            val n = raw.filter(Char::isDigit).let { if (it.length == 11 && it.startsWith("1")) it.drop(1) else it }
            return n.takeIf { it.length == 10 && it[0] in '2'..'9' }
        }
    }
}

enum class DeskRoute { PERSONAL, BUSINESS_PRIORITY, OTHER, SCREEN, RING }
enum class DeskStage { RINGING, PERSONAL, BUSINESS, OTHER, NOTICE, FINISHED }

class FrontDesk(private val config: DeskConfig) {
    init { config.validated() }
    var stage = DeskStage.PERSONAL
        private set
    var route: DeskRoute? = null
        private set

    fun begin(number: String, known: Boolean = false): String {
        val n = DeskConfig.normalize(number)
        stage = DeskStage.PERSONAL
        route = null
        if (known || (n != null && config.allowedNumbers.any { DeskConfig.normalize(it) == n })) {
            route = DeskRoute.RING; stage = DeskStage.RINGING
        } else if (n != null && n.take(3) in config.screenAreaCodes) {
            route = DeskRoute.SCREEN; stage = DeskStage.FINISHED
        } else if (config.ringFirst) {
            route = DeskRoute.RING; stage = DeskStage.RINGING
        }
        return prompt()
    }

    fun answer(): Boolean {
        if (stage != DeskStage.RINGING) return false
        stage = DeskStage.FINISHED
        return true
    }

    fun prompt(): String = when (stage) {
        DeskStage.RINGING -> "Ringing handset. If unanswered within ${config.ringSeconds} seconds, the virtual receptionist takes over."
        DeskStage.PERSONAL -> "Press one to leave a message for ${config.personalName}."
        DeskStage.BUSINESS -> "Press two to leave a message for ${config.businessName}."
        DeskStage.OTHER -> "For other inquiries, press three."
        DeskStage.NOTICE -> "If you do not press anything, you will be rerouted to our spam prevention system. You may still press one, two, or three."
        DeskStage.FINISHED -> when (route) {
            DeskRoute.PERSONAL -> "You reached the voicemail for ${config.personalName}. Recording requires your permission."
            DeskRoute.BUSINESS_PRIORITY -> "You reached ${config.businessName}. Your inquiry will be marked as a priority. Recording requires your permission."
            DeskRoute.OTHER -> "You reached general inquiries. Recording requires your permission."
            DeskRoute.SCREEN -> "This is an automated spam prevention system. If your call is legitimate, press one for ${config.personalName}, two for ${config.businessName}, or three for other inquiries."
            DeskRoute.RING -> "Answered by the handset."
            null -> ""
        }
    }

    fun digit(digit: Char): String {
        if (stage == DeskStage.RINGING || (stage == DeskStage.FINISHED && route != DeskRoute.SCREEN)) return prompt()
        val target = when (digit) {
            '1' -> DeskRoute.PERSONAL
            '2' -> DeskRoute.BUSINESS_PRIORITY
            '3' -> DeskRoute.OTHER
            else -> null
        }
        if (target != null) { route = target; stage = DeskStage.FINISHED }
        return prompt()
    }

    fun timeout(): String {
        stage = when (stage) {
            DeskStage.RINGING -> { route = null; DeskStage.PERSONAL }
            DeskStage.PERSONAL -> DeskStage.BUSINESS
            DeskStage.BUSINESS -> DeskStage.OTHER
            DeskStage.OTHER -> DeskStage.NOTICE
            DeskStage.NOTICE -> { route = DeskRoute.SCREEN; DeskStage.FINISHED }
            DeskStage.FINISHED -> DeskStage.FINISHED
        }
        return prompt()
    }
}

/** Bounded, transparent screening, no identity impersonation or sensitive data collection. */
object LocalScreenPrompts {
    private val questions = listOf(
        "What is the purpose of your call?", "Which service are you calling about?",
        "Is this a personal or business inquiry?", "What kind of assistance do you need?",
        "What is the general subject of your message?", "Are you requesting an appointment?",
        "Is this about an existing service request?", "Are you calling for a quote?",
        "Is this an unsolicited sales call?", "Can your inquiry be handled by voicemail?",
        "What department are you trying to reach?", "Is your request time sensitive?",
        "Is this about a scheduled visit?", "Are you returning a previous call?",
        "Is this about a property service?", "Do you have a general question?",
        "Are you contacting the owner directly?", "Do you need to leave a service message?",
        "Is there an issue with a completed job?", "Can you briefly describe your inquiry?"
    )
    private val openings = listOf("Thank you for calling.", "This is an automated receptionist.", "You have reached call screening.", "The owner is not on the line.", "This is a local automated menu.", "The receptionist is automated.", "Your call is being screened.", "You have reached the front desk.", "This line uses an automated menu.", "I can offer voicemail options.")
    private val endings = listOf("Press two for business.", "Press one for personal messages.", "Press three for other inquiries.", "You may leave a voicemail.", "Do not provide passwords or payment information.", "Please keep your message brief.", "No payment can be taken here.", "You may disconnect at any time.", "For gutter cleaning, press two.", "Use one, two, or three to continue.")
    val combinationCount = questions.size * openings.size * endings.size
    fun prompt(index: Int): String {
        val n = Math.floorMod(index, combinationCount)
        return "${openings[n / (questions.size * endings.size)]} ${questions[n % questions.size]} ${endings[(n / questions.size) % endings.size]}"
    }
}
