package io.nekohasekai.sagernet.ui

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.hotspotshare.HotspotShareLogger
import io.nekohasekai.sagernet.ui.settings.ExpressiveSettingsHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class LogThemeColors(
    val primaryColor: Int,
    val secondaryColor: Int,
    val accentColor: Int,
    val amberColor: Int,
    val redColor: Int,
)

internal data class PreparedLogRender(
    val loggingEnabled: Boolean,
    val badgeText: String,
    val bodyText: CharSequence,
    val hasEntries: Boolean,
)

internal suspend fun Context.prepareLogRenderOffMain(
    rawLogs: String,
    sourceFilter: HotspotShareLogger.LogSource,
    levelFilter: HotspotShareLogger.LogLevelFilter,
    searchQuery: String,
    newestFirst: Boolean,
    hasActiveFilters: Boolean,
    colors: LogThemeColors,
    knownLoggingEnabled: Boolean? = null,
): PreparedLogRender = withContext(Dispatchers.Default) {
    val loggingEnabled = knownLoggingEnabled ?: withContext(Dispatchers.IO) {
        HotspotShareLogger.isLoggingEnabled()
    }
    val totalEntries = HotspotShareLogger.countEntries(rawLogs)
    if (rawLogs.isBlank()) {
        return@withContext PreparedLogRender(
            loggingEnabled = loggingEnabled,
            badgeText = getString(R.string.hotspot_share_logs_count_total, 0),
            bodyText = emptyLogPlaceholderText(loggingEnabled),
            hasEntries = false,
        )
    }
    val filtered = HotspotShareLogger.filterAndSortLogs(
        rawLogs,
        source = sourceFilter,
        levelFilter = levelFilter,
        searchQuery = searchQuery,
        newestFirst = newestFirst,
    )
    val visibleEntries = if (filtered.isBlank()) 0 else HotspotShareLogger.countEntries(filtered)
    val badgeText = if (hasActiveFilters && visibleEntries != totalEntries) {
        getString(R.string.hotspot_share_logs_count_filtered, visibleEntries, totalEntries)
    } else {
        getString(R.string.hotspot_share_logs_count_total, totalEntries)
    }
    if (filtered.isBlank()) {
        return@withContext PreparedLogRender(
            loggingEnabled = loggingEnabled,
            badgeText = badgeText,
            bodyText = getString(R.string.hotspot_share_logs_filter_empty, totalEntries),
            hasEntries = false,
        )
    }
    PreparedLogRender(
        loggingEnabled = loggingEnabled,
        badgeText = badgeText,
        bodyText = formatStyledLogSpannable(filtered, colors),
        hasEntries = true,
    )
}

private fun Context.emptyLogPlaceholderText(loggingEnabled: Boolean): String {
    return if (loggingEnabled) {
        getString(R.string.hotspot_share_logs_empty)
    } else {
        getString(R.string.share_ui_logs_off)
    }
}

private fun Context.formatStyledLogSpannable(
    rawLogs: String,
    colors: LogThemeColors,
): CharSequence {
    if (rawLogs.isBlank()) return ""
    val primaryColor = colors.primaryColor
    val secondaryColor = colors.secondaryColor
    val accentColor = colors.accentColor
    val amberColor = colors.amberColor
    val redColor = colors.redColor

    val sb = SpannableStringBuilder()
    var first = true
    for (rawLine in rawLogs.lineSequence()) {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty()) continue
        if (!first) sb.append("\n\n")
        first = false

        val parsed = HotspotShareLogger.parseLogLine(trimmed)
        if (parsed == null) {
            val start = sb.length
            sb.append(trimmed)
            sb.setSpan(ForegroundColorSpan(primaryColor), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            continue
        }

        // Line 1: HH:mm:ss.SSS  LEVEL  [Tag]
        val timeStart = sb.length
        sb.append(parsed.timeOnly)
        sb.setSpan(TypefaceSpan("monospace"), timeStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(RelativeSizeSpan(0.88f), timeStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(ForegroundColorSpan(secondaryColor), timeStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        sb.append("  ")
        val levelStart = sb.length
        sb.append(parsed.level)
        val levelColor = when (parsed.level) {
            "ERROR" -> ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.ERROR)
            "WARN" -> ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.WARNING)
            else -> ExpressiveSettingsHelper.resolveSemanticColor(this, ExpressiveSettingsHelper.SemanticRole.INFO)
        }
        sb.setSpan(ForegroundColorSpan(levelColor), levelStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(StyleSpan(Typeface.BOLD), levelStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(RelativeSizeSpan(0.88f), levelStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        sb.append("  ")
        val tagStart = sb.length
        sb.append("[").append(parsed.tag).append("]")
        sb.setSpan(ForegroundColorSpan(primaryColor), tagStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(StyleSpan(Typeface.BOLD), tagStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(RelativeSizeSpan(0.92f), tagStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        // Line 2: indented readable message
        sb.append("\n  ")
        val msgStart = sb.length
        sb.append(parsed.message)
        sb.setSpan(ForegroundColorSpan(primaryColor), msgStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    return sb
}
