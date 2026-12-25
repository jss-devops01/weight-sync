package com.jssdevops.weightsync.homey

/**
 * Who may be chosen on this phone, and the weight range the scale's firmware assigns to them.
 *
 * Homey does not know the ranges or who is a child, so they come from `weightsync.people` in local.properties.
 * Example: `anna:50-65,ben:75-`. Without it, everyone on the scale can be chosen and no range is shown.
 */
class PeopleRules private constructor(private val rules: List<Rule>) {

    data class Rule(val capabilityId: String, val minKg: Int?, val maxKg: Int?)

    /** Keeps the allowed people, in the configured order. */
    fun filter(people: List<PersonWeight>): List<PersonWeight> =
        if (rules.isEmpty()) people
        else rules.mapNotNull { rule -> people.find { it.capabilityId == rule.capabilityId } }

    fun describe(capabilityId: String): String? {
        val rule = rules.find { it.capabilityId == capabilityId } ?: return null
        return when {
            rule.minKg != null && rule.maxKg != null -> "Readings from ${rule.minKg} to ${rule.maxKg} kg"
            rule.minKg != null -> "Readings over ${rule.minKg} kg"
            rule.maxKg != null -> "Readings under ${rule.maxKg} kg"
            else -> null
        }
    }

    companion object {
        private val ENTRY = Regex("""([a-z0-9_]+)(?::(\d*)-(\d*))?""")

        fun parse(config: String): PeopleRules = PeopleRules(
            config.split(',').map(String::trim).filter(String::isNotEmpty).map { entry ->
                val match = requireNotNull(ENTRY.matchEntire(entry)) {
                    "Invalid weightsync.people entry '$entry'. Expected name, name:min-max, name:min- or name:-max"
                }
                val (name, min, max) = match.destructured
                Rule(HomeyClient.PERSON_PREFIX + name, min.toIntOrNull(), max.toIntOrNull())
            },
        )
    }
}
