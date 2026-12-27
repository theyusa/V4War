package io.nekohasekai.sagernet.diagnostics

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.StringReader

/** Strict, bounded input. No executable code or arbitrary settings keys. */
object DiagnosticScenarioParser {
    const val MAX_LENGTH = 65536
    const val MAX_STEPS = 128
    const val MAX_NATIVE_STEPS = 8
    const val MAX_CASES = 8

    fun parse(text: String): DiagnosticScenario {
        require(text.length <= MAX_LENGTH) { "Scenario too large" }
        return JsonReader(StringReader(text)).use { reader ->
            reader.isLenient = false
            val fields = readObject(reader, 0)
            require(reader.peek() == JsonToken.END_DOCUMENT) { "Trailing input" }
            val required = setOf("schema_version", "id", "name", "category", "steps")
            require(fields.keys.containsAll(required) && fields.keys.all { it in required || it == "matrix" || it == "repeat" }) { "Invalid scenario fields" }
            require(fields["schema_version"] == 1L) { "Unsupported schema version" }
            val id = fields["id"] as? String ?: error("Missing ID")
            require(id.matches(Regex("[A-Za-z0-9_-]{1,80}"))) { "Invalid ID" }
            val name = fields["name"] as? String ?: error("Missing name")
            require(name.isNotBlank() && name.length <= 160) { "Invalid name" }
            val category = DiagnosticCategory.valueOf(fields["category"] as? String ?: error("Missing category"))
            val steps = fields["steps"] as? List<*> ?: error("Missing steps")
            require(steps.size in 1..MAX_STEPS) { "Invalid step count" }
            val parsed = expand(fields, steps.map { parseStep(it) })
            require(parsed.size in 1..MAX_STEPS) { "Expanded scenario exceeds step limit" }
            require(parsed.count { it.evidence == DiagnosticEvidence.LOCAL_RUNTIME } <= MAX_NATIVE_STEPS) { "Too many native checks" }
            DiagnosticScenario(id, name, category, parsed)
        }
    }

    /** Matrix rows supply allowlisted setting overlays; each row/repetition starts from the same baseline. */
    private fun expand(fields: Map<String, Any>, steps: List<DiagnosticStep>): List<DiagnosticStep> {
        if ("matrix" !in fields && "repeat" !in fields) return steps
        val repetitions = if ("repeat" in fields) fields["repeat"] as? Long ?: error("Expected repeat integer") else 1L
        require(repetitions in 1L..MAX_CASES.toLong()) { "Invalid repeat count" }
        val rows = if ("matrix" in fields) fields["matrix"] as? List<*> ?: error("Expected matrix array") else listOf(emptyMap<String, Any>())
        require(rows.isNotEmpty() && rows.size.toLong() * repetitions <= MAX_CASES) { "Too many matrix cases" }
        val overlays = rows.map { raw ->
            val row = raw as? Map<*, *> ?: error("Expected matrix settings object")
            require(row.size <= 16) { "Too many matrix settings" }
            row.map { (key, value) ->
                require(key is String)
                parseStep(mapOf("action" to "set_setting", "key" to key, "value" to value))
            }
        }
        val expandedCount = overlays.sumOf { it.size + steps.size + 1 } * repetitions
        require(expandedCount <= MAX_STEPS) { "Expanded scenario exceeds step limit" }
        return buildList {
            var caseNumber = 0
            for (row in overlays) repeat(repetitions.toInt()) {
                add(DiagnosticStep.ResetOverlay(++caseNumber))
                addAll(row)
                addAll(steps)
            }
        }
    }

    private fun parseStep(value: Any?): DiagnosticStep {
        val fields = value as? Map<*, *> ?: error("Invalid step")
        require(fields.keys == setOf("action", "key", "value")) { "Invalid step fields" }
        when (fields["action"]) {
            "assert_core_config" -> {
                require(fields["key"] == "generated" && fields["value"] == true) { "Expected generated config acceptance" }
                return DiagnosticStep.AssertCoreConfig
            }
            "add_route_rule" -> return DiagnosticStep.AddRouteRule(
                DiagnosticRouteInput.rule(fields["key"] as? String ?: error("Missing rule")), DiagnosticRouteTarget.parse(fields["value"]))
            "assert_route_query" -> return DiagnosticStep.AssertRouteQuery(DiagnosticRouteQuery.parse(fields["key"]), DiagnosticRouteTarget.parse(fields["value"]))
            "assert_route" -> return DiagnosticStep.AssertRoute(
                DiagnosticRouteInput.domain(fields["key"] as? String ?: error("Missing domain")), DiagnosticRouteTarget.parse(fields["value"]))
        }
        if (fields["action"] == "assert_config") {
            val path = fields["key"] as? String ?: error("Missing path")
            DiagnosticScalarSetting.fromConfigPath(path)?.let { return DiagnosticStep.AssertConfigScalar(it, it.parse(fields["value"])) }
            require(path in DiagnosticConfigCheck.allowedPaths) { "Unsupported configuration path" }
            val value = fields["value"]
            if (value is List<*> && path in DiagnosticConfigCheck.packagePaths) {
                return DiagnosticStep.AssertConfigPackages(path, DiagnosticPackages.parse(value))
            }
            return DiagnosticStep.AssertConfig(path, value as? Boolean ?: error("Expected boolean"))
        }
        if (fields["action"] == "set_setting" && fields["key"] == "profile_fixture") return DiagnosticStep.SetFixture(DiagnosticConfigFixture.parse(fields["value"]))
        if (fields["action"] == "set_setting" && fields["key"] == "app_proxy_packages") {
            return DiagnosticStep.SetPackages(DiagnosticPackages.parse(fields["value"]))
        }
        DiagnosticScalarSetting.fromWireName(fields["key"] as? String ?: "")?.let { key ->
            val scalar = key.parse(fields["value"])
            return when (fields["action"]) {
                "set_setting" -> DiagnosticStep.SetScalar(key, scalar)
                "assert_setting" -> DiagnosticStep.AssertScalar(key, scalar)
                else -> error("Unsupported scalar action")
            }
        }
        val key = DiagnosticBooleanSetting.fromWireName(fields["key"] as? String ?: "") ?: error("Unsupported setting")
        val boolean = fields["value"] as? Boolean ?: error("Expected boolean")
        return when (fields["action"]) {
            "set_setting" -> DiagnosticStep.SetBoolean(key, boolean)
            "assert_setting" -> DiagnosticStep.AssertBoolean(key, boolean)
            else -> error("Unsupported action")
        }
    }

    private fun readObject(reader: JsonReader, depth: Int): Map<String, Any> {
        require(depth <= 4) { "Excessive nesting" }
        val fields = linkedMapOf<String, Any>()
        reader.beginObject()
        while (reader.hasNext()) {
            val key = reader.nextName()
            require(key !in fields && fields.size < 16) { "Duplicate or excessive fields" }
            fields[key] = readValue(reader, depth + 1)
        }
        reader.endObject()
        return fields
    }

    private fun readValue(reader: JsonReader, depth: Int): Any {
        require(depth <= 4) { "Excessive nesting" }
        return when (reader.peek()) {
            JsonToken.BEGIN_OBJECT -> readObject(reader, depth)
            JsonToken.BEGIN_ARRAY -> {
                val values = mutableListOf<Any>()
                reader.beginArray()
                while (reader.hasNext()) {
                    require(values.size < MAX_STEPS) { "Too many entries" }
                    values.add(readValue(reader, depth + 1))
                }
                reader.endArray()
                values
            }
            JsonToken.STRING -> reader.nextString()
            JsonToken.BOOLEAN -> reader.nextBoolean()
            JsonToken.NUMBER -> reader.nextString().toLong()
            else -> error("Unsupported JSON value")
        }
    }
}
