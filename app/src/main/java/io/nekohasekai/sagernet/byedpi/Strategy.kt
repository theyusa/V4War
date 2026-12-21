package io.nekohasekai.sagernet.byedpi

/** Source spans let the form edit one option without reformatting opaque CLI text. */
internal object Strategy {
    val flags = linkedMapOf(
        "split" to 's', "tlsrec" to 'r', "round" to 'R', "proto" to 'K',
        "mod-http" to 'M', "pf" to 'V', "hosts" to 'H', "ipset" to 'j',
        "tlsminor" to 'm', "def-ttl" to 'g', "tfo" to 'F',
        "disorder" to 'd', "oob" to 'o', "disoob" to 'q', "fake" to 'f',
        "fake-sni" to 'n', "ttl" to 't', "fake-data" to 'l', "fake-offset" to 'O',
        "udp-fake" to 'a', "auto" to 'A', "auto-mode" to 'L', "cache-ttl" to 'u',
        "cache-dump" to 'y', "copy" to 'B', "fake-tls-mod" to 'Q', "oob-data" to 'e',
        "wait-send" to 'Z', "await-int" to 'W', "drop-sack" to 'Y',
    )
    val partial = setOf("disorder","disoob","oob-data","auto","auto-mode","cache-ttl",
        "cache-dump","copy","fake-tls-mod","wait-send","await-int","drop-sack")
    private val switches = setOf("wait-send","drop-sack","tfo")
    val visual = flags.keys.filterNot { it in partial }
    val presets = listOf("-o1 -s4 -s6 -a1", "-o1 -s1+s", "-o2 -s3+s -a1", "-s1 -s3+s",
        "-r1 -s2 -a1", "-r1+s -s2", "-m1 -r2", "-f1 -t3 -s2", "--tlsrec 1", "--split 1", "--split 2", "--tlsrec 1+s", "--split 1+s",
        "--tlsrec 2", "--split 2+s", "--split 1 --tlsrec 1+s", "--split 3")
    data class Part(val key: String, val value: String, val span: IntRange)

    private fun tokens(raw: String): List<Pair<String,IntRange>> {
        val out = mutableListOf<Pair<String,IntRange>>()
        var i = 0
        while (i < raw.length) {
            if (raw[i].isWhitespace()) { i++; continue }
            val start = i
            var quote: Char? = null
            val text = StringBuilder()
            while (i < raw.length) {
                val c = raw[i++]
                when {
                    c == '\\' && quote != '\'' && i < raw.length -> text.append(raw[i++])
                    quote == c -> quote = null
                    quote != null -> text.append(c)
                    c == '"' || c == '\'' -> quote = c
                    c.isWhitespace() -> { i--; break }
                    else -> text.append(c)
                }
            }
            out += text.toString() to (start until i)
        }
        return out
    }

    fun parts(raw: String): List<Part> {
        val tokens = tokens(raw)
        var i = 0
        return buildList {
            while (i < tokens.size) {
                val (word, range) = tokens[i++]
                val long = word.startsWith("--")
                val key = if (long) word.drop(2).substringBefore('=')
                    else if (word.startsWith("-")) flags.entries.find { it.value == word.getOrNull(1) }?.key ?: word
                    else { add(Part(word,"",range)); continue }
                var value = if (long) word.substringAfter('=', "") else word.drop(2)
                var end = range.last
                if (key in switches && value.isNotEmpty()) {
                    add(Part(word, "", range))
                    continue
                }
                if ((long || key in flags) && key !in switches && value.isEmpty() && '=' !in word && i < tokens.size &&
                    !tokens[i].first.matches(Regex("-[a-zA-Z-].*"))) {
                    value = tokens[i].first
                    end = tokens[i++].second.last
                }
                add(Part(key, value, range.first..end))
            }
        }
    }

    fun replace(raw: String, key: String, value: String?, part: Part? = null): String {
        require(key in visual)
        val v = value?.trim().orEmpty()
        val encoded = if (v.any { it.isWhitespace() || it in "\"'\\" })
            "\"" + v.replace("\\","\\\\").replace("\"","\\\"") + "\"" else v
        val option = when {
            value == null -> ""
            key in switches -> "--$key"
            else -> "--$key $encoded"
        }
        return if (part != null) raw.replaceRange(part.span, option)
        else if (raw.isBlank()) option else "$raw $option"
    }

    fun invalid(p: Part): Boolean {
        val v = p.value
        return when (p.key) {
            "ttl","def-ttl" -> v.toIntOrNull() !in 1..255
            "tlsminor" -> v.toIntOrNull() !in 0..255
            "udp-fake" -> v.toIntOrNull() !in 1..32
            "pf","round" -> {
                val low = v.substringBefore('-').toIntOrNull() ?: return true
                low !in 1..65535 || v.substringAfter('-').toIntOrNull() !in low..65535
            }
            "hosts","ipset" -> !v.startsWith(':') || v.drop(1).isBlank()
            "split","tlsrec","oob","fake","fake-offset" -> !v.matches(Regex("(-?\\d+)?\\+[shen]|-?\\d+|[shn]"))
            "proto" -> v !in setOf("t","h","tls","http","any","t,h","h,t")
            "mod-http" -> v.split(",").any { it !in setOf("h","d","u","host","domain","unixeol") }
            else -> p.key !in flags || p.key in partial || (p.key !in switches && v.isBlank())
        }
    }

    fun resultName(raw: String, rank: Int, label: String): String {
        if (raw.length <= 42 && !raw.contains("\\x") && !raw.contains('\n')) return raw
        val options = parts(raw).map { it.key }.filter { it in flags }.distinct().take(3)
        return "$label #$rank" + if (options.isEmpty()) "" else " · " + options.joinToString(" + ")
    }

    fun warnings(raw: String) = parts(raw).filter(::invalid).map { it.key }.distinct()

    // Keep families separate so a short run samples every selected source.
    fun families(): List<List<String>> {
        val offsets = (1..16).flatMap { listOf("$it", "$it+s") }
        return listOf(
            (1..4).flatMap { n -> (1..8).map { "-o$n -s" + (n + it) + " -s" + (n + it + 2) + " -a1" } },
            offsets.map { "--split $it" },
            offsets.map { "--tlsrec $it" },
            offsets.flatMap { n -> (1..3).map { "--split $n --tlsrec $it" } },
            (1..8).flatMap { n -> (1..4).map { "--split $n --split $it+s" } },
            (1..8).flatMap { n -> (0..2).map { "--tlsminor $it --tlsrec $n" } },
            (1..8).flatMap { n -> (0..2).map { "--tlsminor $it --split $n+s" } },
            (1..8).flatMap { n -> (2..4).map { "--fake $n+s --ttl $it --split $n" } },
        )
    }

    fun mix(groups: List<List<String>>, limit: Int): List<String> {
        val queues = groups.map { it.shuffled().iterator() }
        val selected = linkedSetOf<String>()
        while (selected.size < limit && queues.any { it.hasNext() }) {
            for (queue in queues) {
                if (queue.hasNext()) selected.add(queue.next())
                if (selected.size == limit) break
            }
        }
        return selected.toList()
    }

    fun generate(limit: Int) = mix(families(), limit)

}

internal data class Measurement(val args: String, val targets: List<String>, val samples: List<List<String>>) {
    val reached get() = samples.count { row -> row.any { it.toLongOrNull() != null } }
    // A single lucky response must not qualify a repeatedly failing site.
    val passed = samples.count { attempts ->
        attempts.count { it.toLongOrNull() != null } > attempts.size / 2
    }
    val successes get() = samples.sumOf { row -> row.count { it.toLongOrNull() != null } }
    val median: Long get() {
        val times = samples.flatten().mapNotNull { it.toLongOrNull() }.sorted()
        if (times.isEmpty()) return Long.MAX_VALUE
        return (times[times.size / 2] + times[(times.size - 1) / 2]) / 2
    }
    companion object {
        // Only compare completed runs with the same targets and repeat count.
        val order = compareByDescending<Measurement> { it.passed }.thenByDescending { it.successes }.thenBy { it.median }
    }
}
