package com.guardrail.core.data

/**
 * Logging is opt-in and allowlisted. Bearer tokens, refresh tokens, passwords,
 * emails, device names, contact names, domains, URLs, and raw response bodies
 * are never allowed fields — there is no redaction-by-guessing here.
 */
interface RedactedLogger {
    fun event(name: String, fields: Map<String, String> = emptyMap())
}

object Redaction {
    val allowedFieldNames: Set<String> = setOf(
        "state",
        "policy_version",
        "status_code",
        "delivery_class",
        "attempts",
        "source",
        "device_suffix",
    )

    fun render(event: String, fields: Map<String, String>): String {
        val safeEvent = event.filter { it.isLetterOrDigit() || it in "._-" }.take(80)
        val safeFields = fields
            .filterKeys { it in allowedFieldNames }
            .toSortedMap()
            .entries
            .joinToString(" ") { (key, value) ->
                val safeValue = value.filter { it.isLetterOrDigit() || it in "._-" }.take(80)
                "$key=$safeValue"
            }
        return if (safeFields.isEmpty()) "event=$safeEvent" else "event=$safeEvent $safeFields"
    }
}

/** A sink-injected logger suitable for unit tests or an Android log adapter. */
class AllowlistRedactedLogger(
    private val sink: (String) -> Unit,
) : RedactedLogger {
    override fun event(name: String, fields: Map<String, String>) {
        sink(Redaction.render(name, fields))
    }
}

object NoOpRedactedLogger : RedactedLogger {
    override fun event(name: String, fields: Map<String, String>) = Unit
}
