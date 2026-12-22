package io.nekohasekai.sagernet.outbound.import

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import io.nekohasekai.sagernet.outbound.link.LinkParser
import io.nekohasekai.sagernet.outbound.link.LinkCodec
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.json.JsonArray
import io.nekohasekai.sagernet.outbound.json.JsonInput
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.validation.Issue
import io.nekohasekai.sagernet.validation.Severity
import io.nekohasekai.sagernet.validation.vplural
import io.nekohasekai.sagernet.validation.vtr

/**
 * ParseReport (SubscriptionParser.hpp): one per parsed item that was refused or carries issues. [source] is never the
 * raw link, which holds secrets. A [document] report is about the whole document (no proxies list, broken JSON), not
 * one profile: it counts neither as failed nor as warned.
 */
class ParseReport(
    @JvmField val source: String,
    @JvmField val imported: Boolean,
    @JvmField val issues: List<Issue>,
    @JvmField val document: Boolean = false,
    /** Subscriptions the item points at instead of carrying profiles (clash proxy-providers, wrapped links). */
    @JvmField val subscriptions: List<LinkedSubscription> = emptyList(),
)

/** LinkedSubscription (SubscriptionParser.hpp): a subscription an import found but did not download. */
class LinkedSubscription private constructor(@JvmField val name: String, @JvmField val url: String) {
    companion object {
        fun fromUrl(name: String, raw: String): LinkedSubscription? {
            val value = raw.trim()
            if (value.length > 4096 || value.any { it.isISOControl() }) return null
            if (!value.startsWith("https://", true) && !value.startsWith("http://", true)) return null
            val parsed = value.toHttpUrlOrNull() ?: return null
            if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
            val normalized = parsed.newBuilder().fragment(null).build().toString()
            if (normalized.length > 4096) return null
            val label = name.trim().filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }.take(80)
            return LinkedSubscription(label.ifEmpty { parsed.host }, normalized)
        }

        fun unwrap(line: String): LinkedSubscription? {
            val scheme = line.substringBefore("://").lowercase()
            if (scheme !in setOf("clash", "clashmeta", "sing-box", "happ", "hiddify", "streisand", "throne", "v4war")) return null
            val body = line.substringAfter("://", "")
            val command = body.takeWhile { it != '/' && it != '?' }.lowercase()
            val query = LinkParser.parseQuery(body.substringAfter('?', "").substringBefore('#'))
            val name = query.valueFully("name").ifBlank { LinkCodec.decodeFully(body.substringAfter('#', "")) }
            val raw = when (command) {
                "addsub", "install-config", "import-remote-profile", "subscription" -> query.valueFully("url")
                "add", "import" -> {
                    if (scheme == "throne" || scheme == "v4war") return null
                    val path = body.substringAfter('/', "").substringBefore('#')
                    if (body.substringAfter(command).startsWith('/')) {
                        if (path.startsWith("http", true) && path.contains("://")) path else LinkCodec.decodeFully(path)
                    } else query.valueFully("url")
                }
                else -> return null
            }
            return fromUrl(name, raw)
        }
    }
}

/**
 * ImportReport::Action: a button of the report box. The box may be shown by another process than the one that made
 * the report, so an action is a [kind] with its data rather than code.
 */
class ReportAction(
    @JvmField val label: String,
    @JvmField val kind: Int,
    @JvmField val gid: Long = 0L,
    @JvmField val subscriptions: List<LinkedSubscription> = emptyList(),
) {
    companion object {
        /** Open the HWID settings for group [gid] without changing consent. */
        const val HWID_SETTINGS = 1

        /** Choose which of [subscriptions] to add. */
        const val ADD_SUBSCRIPTIONS = 2

        @JvmStatic
        fun toJson(actions: List<ReportAction>): String {
            if (actions.isEmpty()) return ""
            val out = JsonArray()
            for (action in actions) {
                val subscriptions = JsonArray()
                for (sub in action.subscriptions) {
                    subscriptions.add(JsonObject().also {
                        it["name"] = sub.name
                        it["url"] = sub.url
                    })
                }
                out.add(JsonObject().also {
                    it["label"] = action.label
                    it["kind"] = action.kind.toLong()
                    it["gid"] = action.gid
                    it["subscriptions"] = subscriptions
                })
            }
            return out.toCompact()
        }

        @JvmStatic
        fun fromJson(text: String?): List<ReportAction> {
            if (text.isNullOrEmpty()) return emptyList()
            val array = JsonInput.parseValue(text) as? JsonArray ?: return emptyList()
            return array.mapNotNull { item ->
                val obj = item as? JsonObject ?: return@mapNotNull null
                val subscriptions = obj.array("subscriptions").mapNotNull { sub ->
                    (sub as? JsonObject)?.let { LinkedSubscription.fromUrl(it.string("name"), it.string("url")) }
                }
                ReportAction(obj.string("label"), obj.int("kind"), obj.integer("gid"), subscriptions)
            }
        }
    }
}

/**
 * ImportReport (include/configs/sub/ImportReport.hpp, src/configs/sub/ImportReport.cpp): aggregates per-item parse
 * reports; identical (severity, field, message) issues collapse into one line with a count and up to three examples.
 */
class ImportReport {

    private class Group(val severity: Severity, val field: String, val message: String) {
        var count = 0
        val examples = ArrayList<String>()
    }

    private var importedCount = 0
    private var failedCount = 0
    private var warnedCount = 0
    val imported: Int get() = importedCount
    val failed: Int get() = failedCount
    val warned: Int get() = warnedCount
    private val fatal = ArrayList<String>()
    private val groups = ArrayList<Group>()
    private val groupIndex = HashMap<String, Int>()
    private val linked = ArrayList<LinkedSubscription>()
    private val actionList = ArrayList<ReportAction>()

    /** Subscriptions the parsed items point at, once per URL. */
    val linkedSubscriptions: List<LinkedSubscription> get() = linked
    val actions: List<ReportAction> get() = actionList

    fun add(report: ParseReport) {
        if (!report.document) {
            if (!report.imported) failedCount++
            if (report.imported && report.issues.isNotEmpty()) warnedCount++
        }
        for (issue in report.issues) {
            // A document-level error is why the import fell short, so it joins the summary's reasons.
            if (report.document && issue.severity == Severity.Error) {
                val text = if (issue.field.isEmpty()) issue.message else issue.field + ": " + issue.message
                addFatal(if (report.source.isEmpty()) text else report.source + ": " + text)
                continue
            }
            val key = "${issue.severity.ordinal}\u001f${issue.field}\u001f${issue.message}"
            val index = groupIndex.getOrPut(key) {
                groups.add(Group(issue.severity, issue.field, issue.message))
                groups.size - 1
            }
            val group = groups[index]
            group.count++
            if (group.examples.size >= EXAMPLES) continue
            var example = report.source
            if (issue.value.isNotEmpty()) {
                val value = "\"" + elide(issue.value) + "\""
                example = if (example.isEmpty()) value else "$example ($value)"
            }
            if (example.isNotEmpty() && example !in group.examples) group.examples.add(example)
        }
        for (subscription in report.subscriptions) {
            if (linked.any { it.url == subscription.url }) continue
            // Keep the report and its UTF-16 URLs under the Binder transaction budget.
            if (linked.size >= 64) {
                addFatal(vtr(R.string.sub_linked_limit))
                break
            }
            linked.add(subscription)
        }
    }

    fun addAll(reports: List<ParseReport>) {
        for (report in reports) add(report)
    }

    fun addFatal(reason: String) {
        val text = reason.trim()
        if (text.isNotEmpty() && text !in fatal) fatal.add(text)
    }

    fun setImported(count: Int) {
        importedCount = count
    }

    fun addAction(action: ReportAction) {
        actionList.add(action)
    }

    /** offerLinkedSubscriptions (GroupUpdater.cpp): open a picker for linked subscriptions. */
    fun offerLinkedSubscriptions() {
        if (linked.isEmpty() || actionList.any { it.kind == ReportAction.ADD_SUBSCRIPTIONS }) return
        addAction(ReportAction(vplural(R.plurals.validation_import_add_linked, linked.size), ReportAction.ADD_SUBSCRIPTIONS, subscriptions = linked.toList()))
    }

    fun hasProblems(): Boolean = failedCount > 0 || warnedCount > 0 || fatal.isNotEmpty() || groups.isNotEmpty()

    /** A refused item, a fatal reason or an Error issue. */
    fun hasErrors(): Boolean = failedCount > 0 || fatal.isNotEmpty() || groups.any { it.severity == Severity.Error }

    /** "Imported 12 profiles. 3 could not be imported. 5 imported with warnings." then one fatal reason per line. */
    fun summary(): String {
        val text = StringBuilder(vplural(R.plurals.validation_import_imported, importedCount))
        if (failedCount > 0) text.append(' ').append(vplural(R.plurals.validation_import_failed, failedCount))
        if (warnedCount > 0) text.append(' ').append(vplural(R.plurals.validation_import_warned, warnedCount))
        for (reason in fatal) text.append('\n').append(reason)
        return text.toString()
    }

    /** Grouped lines, errors first: "[error] port: Must be a port number from 1 to 65535. (3×, e.g. a, b, c)". */
    @JvmOverloads
    fun details(maxLines: Int = 50): String {
        val lines = ArrayList<String>()
        fun line(g: Group): String {
            var text = if (g.field.isEmpty()) g.message else g.field + ": " + g.message
            val examples = g.examples.joinToString(", ")
            text = when {
                g.count > 1 && g.examples.isNotEmpty() -> vtr(R.string.validation_import_count_examples, text, g.count.toString(), examples)
                g.count > 1 -> vtr(R.string.validation_import_count, text, g.count.toString())
                g.examples.isNotEmpty() -> vtr(R.string.validation_import_examples, text, examples)
                else -> text
            }
            val tag = vtr(if (g.severity == Severity.Error) R.string.validation_import_tag_error else R.string.validation_import_tag_warning)
            return "$tag $text"
        }
        for (severity in listOf(Severity.Error, Severity.Warning)) {
            for (group in groups) {
                if (group.severity != severity) continue
                if (lines.size >= maxLines) break
                lines.add(line(group))
            }
        }
        val more = groups.size - lines.size
        if (more > 0) lines.add(vplural(R.plurals.validation_import_more, more))
        return lines.joinToString("\n")
    }

    /** ShowImportReport's box text: the summary, then the details after a blank line. */
    fun text(): String {
        val details = details()
        return if (details.isEmpty()) summary() else summary() + "\n\n" + details
    }

    private companion object {
        const val EXAMPLES = 3
        const val VALUE_CHARS = 64

        fun elide(text: String): String = if (text.length > VALUE_CHARS) text.take(VALUE_CHARS) + "…" else text
    }
}
