package io.nekohasekai.sagernet.byedpi

import org.junit.Assert.*
import org.junit.Test

class ByeDpiStrategyTest {
    @Test fun majorityIsPerSiteAndNotPerSession() {
        fun measure(vararg attempts: String) = Measurement("test", listOf("site"), listOf(attempts.toList()))
        assertEquals(0, measure("10", "TLS", "TLS").passed)
        assertEquals(0, measure("10", "TLS").passed)
        assertEquals(1, measure("10", "TLS", "11").passed)
        assertEquals(1, measure("10").passed)
        val row = Measurement("test", listOf("A", "B"), listOf(listOf("10", "TLS", "DNS"), listOf("20", "21", "DNS")))
        assertEquals(1, row.passed)
    }

    @Test fun historyKeepsBothStagesAndReadsLegacyReports() {
        val report = Session("Wi-Fi", emptyList(), "partial", 10, screened = 331)
        assertEquals(report, Session.read(report.json()))
        val old = org.json.JSONObject(report.json()).apply { remove("screened") }
        assertEquals(0, Session.read(old.toString()).screened)
    }

    @Test fun sheetRejectsDoubleTapsAndReentrantSubmissions() {
        val sheet = SheetSubmission()
        var saves = 0
        assertTrue(sheet.accept {
            assertTrue(sheet.forwarding)
            assertFalse(sheet.accept { saves++; true })
            saves++
            true
        })
        assertFalse(sheet.forwarding)
        assertFalse(sheet.accept { saves++; true })
        assertEquals(1, saves)
    }

    @Test fun invalidInputCanBeCorrected() {
        val sheet = SheetSubmission()
        assertFalse(sheet.accept { false })
        assertTrue(sheet.accept { true })
    }

    @Test fun distinguishTlsFromDnsErrors() {
        val row = Measurement("a", listOf("site"), listOf(listOf("TLS", "TLS timeout")))
        val session = Session("Wi-Fi", listOf(row), "ok", 1)
        assertTrue(session.tlsFailure)
        assertFalse(session.dnsFailure)
        assertFalse(session.copy(rows = listOf(row.copy(samples = listOf(listOf("TLS", "113"))))).tlsFailure)
    }

    @Test fun httpsDnsUsesItsOwnPathAndTransportDefaultPort() {
        val dns = io.nekohasekai.sagernet.outbound.config.DnsServers
        val defaults = requireNotNull(dns.parseDnsAddress("https://1.1.1.1/dns-query").address).probeOptions()
        assertEquals("https", defaults["type"])
        assertEquals("/dns-query", defaults["path"])
        assertNotEquals(53, defaults["server_port"])
        val custom = requireNotNull(dns.parseDnsAddress("https://1.1.1.1:8443/custom").address).probeOptions()
        assertEquals(8443, custom["server_port"])
        assertEquals("/custom", custom["path"])
    }

    @Test fun dnsPreflightOnlyStopsWhenAllSitesFailResolution() {
        val base = Measurement("", listOf("a", "b"), listOf(listOf("DNS"), listOf("DNS")))
        assertTrue(Session("Wi-Fi", emptyList(), "dns", 331, base).dnsFailure)
        assertFalse(base.copy(samples = listOf(listOf("DNS"), listOf("TLS"))).onlyDnsErrors())
        assertFalse(base.copy(samples = listOf(listOf("DNS"), listOf("DNS", "37"))).onlyDnsErrors())
        assertFalse(base.copy(samples = listOf(listOf("DNS"))).onlyDnsErrors())
    }

    @Test fun resultLabelsHideBinaryPayloads() {
        val label = Strategy.resultName("-l'\\xC2\\x00' -s1", 3, "Strategy")
        assertFalse(label.contains("\\x"))
        assertTrue(label.contains("#3"))
        assertEquals("-s1", Strategy.resultName("-s1", 1, "Strategy"))
    }

    @Test fun reportDistinguishesDnsFailureFromPartialAccessAndEmptyRuns() {
        val failed = Measurement("a", listOf("site"), listOf(listOf("DNS")))
        val reached = Measurement("b", listOf("site"), listOf(listOf("DNS", "42", "43")))
        val report = Session("Wi-Fi", listOf(failed), "screen", 1)
        assertTrue(report.dnsFailure)
        assertEquals(0, report.passedCount)
        val mixed = report.copy(rows = listOf(reached, failed), total = 2)
        assertFalse(mixed.dnsFailure)
        assertEquals(1, mixed.passedCount)
        assertFalse(report.copy(rows = emptyList()).dnsFailure)
        assertFalse(report.copy(rows = listOf(failed.copy(samples = listOf(emptyList())))).dnsFailure)
    }

    @Test fun oobPresetAndEverySourceAreSelectable() {
        val args = "-o1 -s4 -s6 -a1"
        assertTrue(args in Strategy.presets)
        assertEquals(listOf("oob","split","split","udp-fake"), Strategy.parts(args).map { it.key })
        assertTrue(Strategy.warnings(args).isEmpty())
        val groups = Strategy.families()
        assertTrue(args in groups.flatten())
        assertTrue((Strategy.presets + groups.flatten()).all { Strategy.warnings(it).isEmpty() })
        val round = Strategy.mix(groups, groups.size)
        assertTrue(groups.all { group -> round.any { it in group } })
    }

    @Test fun mixedCommunityListPreservesUnsupportedEntriesForReview() {
        val lines = Library.communityEntries("# source\r\n-s1\n --future option \n-s1\n\n" + "-".repeat(4097))
        assertEquals(listOf("-s1","--future option"), lines)
        assertEquals(listOf("-s1"), lines.filter { Strategy.warnings(it).isEmpty() })
        assertEquals(2000, Library.communityEntries((1..2100).joinToString("\n") { "-s$it" }).size)
    }

    @Test fun preservesUneditedSpansAndDuplicates() {
        val raw = """--hosts ':a.example b.example'  -s1 --future="x y" --split 3"""
        val parts = Strategy.parts(raw)
        assertEquals(":a.example b.example",parts.first().value)
        assertEquals(listOf("future"),Strategy.warnings(raw))
        assertEquals(raw.replace("-s1","--split 2"),Strategy.replace(raw,"split","2",parts[1]))
        assertEquals("3",parts.last().value)
    }

    @Test fun visualValuesRoundTrip() {
        for (v in listOf(":one two",":a\\b",":a\"b",":a'b")) {
            val cmd = Strategy.replace("","hosts",v)
            assertEquals(v,Strategy.parts(cmd).single().value)
        }
        assertTrue(Strategy.warnings("--split 2+s --round 2-4 --pf 443 -F").isEmpty())
        for (bad in listOf("--round 4-2","--pf 0","--auto s","--tlsminor 300","--unknown","--split")) {
            assertTrue(bad,Strategy.warnings(bad).isNotEmpty())
        }
    }

    @Test fun rankByReachThenStabilityThenMedian() {
        fun row(a: String,b: String,c: String,d: String) =
            Measurement(a,listOf("A","B"),listOf(listOf(a,b),listOf(c,d)))
        val rows = listOf(row("200","200","200","200"), row("400","400","400","400"),
            row("10","11","HTTP 451","12"),row("1","1","TCP","DNS"))
        assertEquals(rows,rows.reversed().sortedWith(Measurement.order))
        assertEquals(11L,rows[2].median)
        assertEquals(1,rows[3].reached)
    }

    @Test fun generatedCandidatesAreBoundedAndValid() {
        assertEquals(17,Strategy.generate(17).size)
        val rows = Strategy.generate(160)
        assertEquals(160,rows.distinct().size)
        assertTrue(rows.all { Strategy.warnings(it).isEmpty() })
    }

    @Test fun partialSupportIsVisibleAndFormChangesAreReversible() {
        val command = """--unknown "a b" --split 2 --split 3 --auto torst"""
        val splits = Strategy.parts(command).filter { it.key == "split" }
        val changed = Strategy.replace(command,"split","4",splits.last())
        assertEquals(command.replace("--split 3","--split 4"),changed)
        assertEquals(listOf("unknown","auto"),Strategy.warnings(changed))
        assertEquals("--split 1",Strategy.replace("","split","1"))
        assertTrue(Strategy.warnings("--tfo --hosts ':example.com example.org'").isEmpty())
    }

    @Test fun rejectInvalidSiteLists() {
        assertTrue(runCatching { Library.targets("") }.isFailure)
        assertTrue(runCatching { Library.targets((1..51).joinToString("\n") { "example.org/$it" }) }.isFailure)
        assertTrue(runCatching { Library.parse("not a strategy") }.isFailure)
    }

    @Test fun optionalTargetsNeedExplicitSelectionInEveryMode() {
        val general = TargetSet.general
        assertTrue(general.optional.isNotEmpty())
        for (quick in listOf(true,false)) {
            val initial = general.initial(quick)
            assertTrue(initial.none { it in general.optional })
            val choices = initial.toMutableSet()
            choices.addAll(general.optional)
            assertEquals(initial + general.optional, general.selected(choices))
            assertEquals(initial,general.initial(quick))
        }
        assertTrue(general.selected(emptySet()).isEmpty())
        assertEquals(general.optional, general.selected(general.optional.toSet()))
        val custom = TargetSet(listOf("https://one.example/", "https://two.example/", "https://three.example/"))
        assertEquals(custom.urls, custom.selected(custom.urls.toSet()))
    }

    @Test fun validateInputs() {
        assertEquals(listOf("https://example.org"),Library.targets("example.org\nhttps://example.org"))
        for (invalid in listOf("http://example.org","https://a:b@example.org","file:///tmp/x")) {
            assertTrue(runCatching { Library.https(invalid) }.isFailure)
        }
        assertEquals(listOf("--split 1"),Library.parse("# Test\n--split 1\n--split 1"))
    }
}
