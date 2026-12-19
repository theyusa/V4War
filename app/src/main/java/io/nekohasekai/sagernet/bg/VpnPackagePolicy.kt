package io.nekohasekai.sagernet.bg

/**
 * Pure JVM policy for the Android VPN per-app lists.
 *
 * Android's [android.net.VpnService.Builder] only permits one of its allowlist or denylist modes. Keeping the
 * normalization and mode decision outside [VpnService] makes that contract testable without loading Android classes.
 */
internal object VpnPackagePolicy {

    enum class RejectReason {
        CONFLICTING_LISTS,
        NO_USABLE_INCLUDED_PACKAGE,
    }

    sealed interface Decision {
        data object AllApplications : Decision
        data class Include(val packages: List<String>) : Decision
        data class Exclude(val packages: List<String>) : Decision
        data class Rejected(val reason: RejectReason) : Decision
    }

    /** Trims package names, removes blank entries, and preserves the first occurrence of each package. */
    fun normalize(packages: List<String>): List<String> =
        packages.asSequence()
            .map(String::trim)
            .filter(String::isNotEmpty)
            .distinct()
            .toList()

    /** Classifies the lists before any Android Builder list method is called. */
    fun decide(include: List<String>, exclude: List<String>): Decision {
        val normalizedInclude = normalize(include)
        val normalizedExclude = normalize(exclude)
        return when {
            normalizedInclude.isNotEmpty() && normalizedExclude.isNotEmpty() ->
                Decision.Rejected(RejectReason.CONFLICTING_LISTS)
            normalizedInclude.isNotEmpty() -> Decision.Include(normalizedInclude)
            include.isNotEmpty() -> Decision.Rejected(RejectReason.NO_USABLE_INCLUDED_PACKAGE)
            normalizedExclude.isNotEmpty() -> Decision.Exclude(normalizedExclude)
            else -> Decision.AllApplications
        }
    }

    /** V4War itself must not be allowlisted while an external plugin process is active. */
    fun packagesForBuilder(decision: Decision, ownPackageName: String, hasActivePlugins: Boolean): List<String> {
        val packages = (decision as? Decision.Include)?.packages ?: return emptyList()
        return if (hasActivePlugins) packages.filterNot { it == ownPackageName } else packages
    }

    /** A non-empty include mode must result in at least one installed package accepted by Android. */
    fun includeRejectReason(usablePackageCount: Int): RejectReason? =
        if (usablePackageCount <= 0) RejectReason.NO_USABLE_INCLUDED_PACKAGE else null

    /** Preserve the old mixed-inbound-disabled behavior without reintroducing the empty-allowlist fallback. */
    fun shouldIncludeOwnPackage(
        decision: Decision,
        ownPackageName: String,
        hasActivePlugins: Boolean,
        keepSelf: Boolean,
    ): Boolean = decision is Decision.Include && keepSelf && !hasActivePlugins && ownPackageName !in decision.packages

    /** In broad or exclude mode, active plugins keep V4War outside the TUN. */
    fun shouldExcludeOwnPackage(decision: Decision, hasActivePlugins: Boolean): Boolean =
        hasActivePlugins && decision !is Decision.Include
}
