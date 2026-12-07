package com.mortefer.faultline.data

/**
 * VW wiring-diagram component letters: the letter in front of a component number ("G42", "N75", "J533")
 * says what kind of part it is. Fault texts name parts this way in parentheses, e.g.
 * "Intake Air Temperature Sensor (G42)". General VW convention, list in our own words.
 */
object ComponentIds {
    /** What the letter means, and words that already say so in a description (then the hint adds nothing). */
    private class Kind(
        val name: String,
        vararg val words: String,
    )

    private val KINDS =
        mapOf(
            'A' to Kind("battery", "battery"),
            'B' to Kind("starter", "starter"),
            'C' to Kind("alternator", "alternator", "generator"),
            'D' to Kind("ignition switch", "ignition switch"),
            'E' to Kind("control element (hand-operated switch)", "switch", "button"),
            'F' to Kind("switch", "switch"),
            'G' to Kind("sensor", "sensor", "sender"),
            'H' to Kind("horn / buzzer", "horn", "buzzer", "siren"),
            'J' to Kind("control module / relay", "module", "control unit", "relay"),
            'K' to Kind("warning lamp", "lamp", "light"),
            'L' to Kind("lamp", "lamp", "light", "bulb"),
            'M' to Kind("lamp", "lamp", "light", "bulb"),
            'N' to Kind("solenoid / valve / coil", "valve", "solenoid", "coil", "injector", "igniter", "resistor"),
            'O' to Kind("ignition distributor", "distributor"),
            'P' to Kind("spark plug connector", "connector"),
            'Q' to Kind("spark plug / glow plug", "plug"),
            'R' to Kind("radio / antenna / speaker", "radio", "antenna", "aerial", "speaker"),
            'S' to Kind("fuse", "fuse"),
            'T' to Kind("connector", "connector"),
            'U' to Kind("socket", "socket"),
            'V' to Kind("motor", "motor", "fan", "pump", "actuator"),
            'W' to Kind("interior light", "light", "lamp"),
            'X' to Kind("licence plate light", "light", "lamp"),
            'Y' to Kind("clock", "clock"),
            'Z' to Kind("heating element", "heat"),
        )

    /**
     * Words that name a kind of part. A description containing any of them already says what the part is
     * (VW's letters are loose: "Brake Pressure Release Solenoid (F84)" is an F), so the hint would only repeat
     * or contradict it.
     */
    private val PART_WORDS =
        KINDS.values.flatMap { it.words.toList() }.toSet() + setOf("thermostat", "lock", "unit", "controller")

    private val IN_PARENS = Regex("""\(([^)]*)\)""")
    private val ID = Regex("""[A-Z]\d{1,4}""")

    /** What kind of part [id] is ("G42" → "sensor"), or null if it is not a component ID. */
    fun kind(id: String): String? = if (ID.matches(id)) KINDS[id[0]]?.name else null

    /** Component IDs named in parentheses in [text] ("(G42)", "(R50/R52)"), in order, without duplicates. */
    fun findIn(text: String): List<String> =
        IN_PARENS
            .findAll(text)
            .flatMap { it.groupValues[1].split('/', ',', ' ') }
            .map { it.trim() }
            .filter { kind(it) != null }
            .distinct()
            .toList()

    /**
     * "G70 sensor" for "Mass Air Flow (MAF) (G70)": only when the text does not already name a kind of part
     * ("Knock Sensor 2 (G66)" gets nothing). Null if there is nothing to add.
     */
    fun explain(text: String): String? {
        val lower = text.lowercase()
        if (PART_WORDS.any { it in lower }) return null
        return findIn(text).takeIf { it.isNotEmpty() }?.joinToString(" · ") { "$it ${kind(it)}" }
    }
}
