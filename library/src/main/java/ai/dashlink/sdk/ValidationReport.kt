package ai.dashlink.sdk

/**
 * Outcome status of an individual check in [ValidationReport].
 */
enum class CheckStatus {
    PASS,
    WARN,
    FAIL,
    INFO,
}

/**
 * Single diagnostic check returned by [Dashlink.validateIntegration].
 *
 * @property id Stable cross-platform check identifier (e.g. `key.present`, `association.file`).
 * @property status Check outcome ([CheckStatus.PASS], [CheckStatus.WARN], [CheckStatus.FAIL], or [CheckStatus.INFO]).
 * @property message Human-readable summary of what was observed.
 * @property fix One-line remediation hint for non-PASS checks, or `null` when [status] is [CheckStatus.PASS].
 */
data class ValidationCheck(
    val id: String,
    val status: CheckStatus,
    val message: String,
    val fix: String?,
)

/**
 * Result of [Dashlink.validateIntegration].
 *
 * @property passed `true` if and only if no check in [checks] has status [CheckStatus.FAIL].
 * @property checks Ordered list of diagnostic checks performed.
 */
data class ValidationReport(
    val passed: Boolean,
    val checks: List<ValidationCheck>,
)
