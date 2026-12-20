package io.nekohasekai.sagernet.ui

import io.nekohasekai.sagernet.bg.test.TestSpec
import io.nekohasekai.sagernet.outbound.config.AutoSelectorPlanner
import io.nekohasekai.sagernet.outbound.types.AutoSelector

/** A manual sweep retries failures, but keeps the selector's filters and ranking cap.
 * Never change the saved exclusion policy or depend on a previous VPN session. */
internal fun selectorCheckSpec(id: Long, selector: AutoSelector, planner: AutoSelectorPlanner): TestSpec {
    val preview = AutoSelector().apply {
        parseFromJson(selector.exportToJson())
        excludeUnavailable = false
    }
    val ids = planner.plan(id, preview).pool
    return TestSpec(
        TestSpec.KIND_URL,
        ids.toLongArray(),
        scopeLabel = selector.displayName(),
        url = selector.testURL,
        allowAutoClear = false,
    )
}
