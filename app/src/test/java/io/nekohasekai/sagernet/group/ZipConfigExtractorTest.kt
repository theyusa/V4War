package io.nekohasekai.sagernet.group

import io.nekohasekai.sagernet.outbound.import.ProfileImport
import io.nekohasekai.sagernet.outbound.types.OpenVpn
import io.nekohasekai.sagernet.outbound.types.WireGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ZipConfigExtractorTest {

    private fun buildZip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((path, content) in entries) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(content)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun extractsHiddifyWireGuardAndOpenVpnConfigsWithNames() {
        val wgConf = """
            [Interface]
            PrivateKey = cF9qN2R4d2h5V2d5b2x4a2J5c2d5d2h5V2d5b2x4a0U=
            Address = 10.0.0.2/32
            DNS = 1.1.1.1

            [Peer]
            PublicKey = cF9qN2R4d2h5V2d5b2x4a2J5c2d5d2h5V2d5b2x4a0U=
            Endpoint = 185.157.217.124:51820
            AllowedIPs = 0.0.0.0/0
        """.trimIndent().toByteArray()

        val ovpnConf = """
            client
            dev tun
            proto udp
            remote 185.157.217.124 1194
            nobind
            <ca>
            -----BEGIN CERTIFICATE-----
            MIIB
            -----END CERTIFICATE-----
            </ca>
        """.trimIndent().toByteArray()

        val zip = buildZip(
            "wireguard/theyusa-de.conf" to wgConf,
            "openvpn/theyusa-udp.ovpn" to ovpnConf,
            "__MACOSX/._theyusa-de.conf" to wgConf,
        )

        val result = ZipConfigExtractor.extract(zip)
        assertNull(result.error)
        assertEquals(2, result.entries.size)
        assertEquals("theyusa-de", result.entries[0].name)
        assertEquals("theyusa-udp", result.entries[1].name)

        val wgParsed = ProfileImport.parse(result.entries[0].text, overrideName = result.entries[0].name)
        assertEquals(1, wgParsed.outbounds.size)
        assertTrue(wgParsed.outbounds[0] is WireGuard)
        assertEquals("theyusa-de", wgParsed.outbounds[0].name)

        val ovpnParsed = ProfileImport.parse(result.entries[1].text, overrideName = result.entries[1].name)
        assertEquals(1, ovpnParsed.outbounds.size)
        assertTrue(ovpnParsed.outbounds[0] is OpenVpn)
        assertEquals("theyusa-udp", ovpnParsed.outbounds[0].name)
    }

    @Test
    fun rejectsDeflateZipBombByCompressionRatio() {
        // 200 KiB of repeated ASCII spaces compresses to ~250 bytes (>800x ratio)
        val bombPayload = ByteArray(200 * 1024) { 'A'.code.toByte() }
        val zip = buildZip("bomb.conf" to bombPayload)

        val result = ZipConfigExtractor.extract(zip)
        assertNotNull(result.error)
        assertTrue(result.entries.isEmpty())
    }

    @Test
    fun rejectsArchiveExceedingMaxTotalUncompressedBytes() {
        val chunk = ByteArray(4096) { i -> ('a'.code + (i * 31 % 26)).toByte() }
        val zip = buildZip("a.conf" to chunk, "b.conf" to chunk)

        val result = ZipConfigExtractor.extract(zip, maxTotalBytes = 6000)
        assertNotNull(result.error)
        assertTrue(result.entries.isEmpty())
    }

    @Test
    fun discardedEntriesStillConsumeInflationBudget() {
        val payload = ByteArray(4096)
        for (path in listOf(".hidden", "ignored.png", "../ignored.conf")) {
            val zip = buildZip(path to payload, "ok.conf" to "ok".toByteArray())
            assertNotNull(ZipConfigExtractor.extract(zip, maxEntryBytes = 1024).error)
            assertNotNull(ZipConfigExtractor.extract(zip, maxTotalBytes = 4097).error)
        }
    }

    @Test
    fun rejectsEntryCountFlood() {
        val items = (1..12).map { "c$it.conf" to "vless://uuid@1.2.3.4:443".toByteArray() }.toTypedArray()
        val zip = buildZip(*items)

        val result = ZipConfigExtractor.extract(zip, maxEntries = 10)
        assertNotNull(result.error)
        assertTrue(result.entries.isEmpty())
    }

    @Test
    fun blocksPathTraversalExecutablesNestedZipsAndBinaryPayloads() {
        val nestedZip = buildZip("inner.conf" to "test".toByteArray())
        val fakeElfConf = byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 0x00, 0x01)
        val zip = buildZip(
            "../../evil.conf" to "ok".toByteArray(),
            ".hidden.conf" to "ok".toByteArray(),
            "malware.apk" to "not-an-apk".toByteArray(),
            "dropper.sh" to "#!/bin/sh\nrm -rf /".toByteArray(),
            "nested.conf" to nestedZip,
            "binary.conf" to fakeElfConf,
            "legit.txt" to "vless://uuid@1.2.3.4:443#safe".toByteArray(),
        )

        val result = ZipConfigExtractor.extract(zip)
        assertNull(result.error)
        assertEquals(1, result.entries.size)
        assertEquals("legit", result.entries[0].name)
        assertEquals(4, result.skippedPaths.size)
    }
}
