package io.nekohasekai.sagernet.plugin

import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.outbound.BuildContext
import io.nekohasekai.sagernet.outbound.json.JsonObject
import io.nekohasekai.sagernet.outbound.json.jsonObjectOf
import io.nekohasekai.sagernet.update.UpdateVerifier
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission

class Phase2PluginSecurityTest {

    @After
    fun tearDown() {
        PluginProcessGuard.stopAll()
        PluginManager.setPluginsForTest(null)
        PluginPreferences.clearMemoryForTest()
    }

    @Test
    fun pluginDownloadIntegrityRequiresNonEmptySha256AndSize() {
        val dir = Files.createTempDirectory("v4war-dl-test").toFile()
        try {
            val apk = File(dir, "sample.apk").apply { writeBytes("fake-apk-payload".toByteArray()) }
            val realSha = UpdateVerifier.sha256(apk)
            val realSize = apk.length()

            val missingMeta = PluginDownloadManager.InstallRequest(
                protocolType = "juicity",
                displayName = "Juicity",
                version = "1.0.0",
                downloadUrl = "https://example.com/juicity.apk",
                expectedSize = 0L,
                expectedSha256 = "",
            )
            assertFalse(PluginDownloadManager.hasRequiredIntegrityMetadata(missingMeta))
            assertEquals(R.string.update_error_size, PluginDownloadManager.verifyFileIntegrity(apk, missingMeta))

            val missingSha = missingMeta.copy(expectedSize = realSize, expectedSha256 = "")
            assertFalse(PluginDownloadManager.hasRequiredIntegrityMetadata(missingSha))
            assertEquals(R.string.update_error_sha256, PluginDownloadManager.verifyFileIntegrity(apk, missingSha))

            val malformedSha = missingMeta.copy(expectedSize = realSize, expectedSha256 = "not-a-sha256")
            assertFalse(PluginDownloadManager.hasRequiredIntegrityMetadata(malformedSha))
            assertEquals(R.string.update_error_sha256, PluginDownloadManager.verifyFileIntegrity(apk, malformedSha))

            val wrongSha = missingMeta.copy(expectedSize = realSize, expectedSha256 = "0".repeat(64))
            assertEquals(R.string.update_error_sha256, PluginDownloadManager.verifyFileIntegrity(apk, wrongSha))

            val valid = missingMeta.copy(expectedSize = realSize, expectedSha256 = realSha.uppercase())
            assertTrue(PluginDownloadManager.hasRequiredIntegrityMetadata(valid))
            assertNull(PluginDownloadManager.verifyFileIntegrity(apk, valid))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun pluginDownloadSignerVerificationFailsClosedAndEnforcesPinOrHostSigner() {
        val pin = "a".repeat(64)
        val other = "b".repeat(64)

        // Missing archive signers rejected
        assertEquals(
            R.string.update_error_parse,
            PluginDownloadManager.verifySignerDigests(null, pin, null, setOf(pin)),
        )
        // Pinned release signer mismatch rejected
        assertEquals(
            R.string.update_error_pin,
            PluginDownloadManager.verifySignerDigests(setOf(other), pin, null, setOf(pin)),
        )
        // Matching pinned signer accepted
        assertNull(
            PluginDownloadManager.verifySignerDigests(setOf(pin.uppercase()), pin, null, null),
        )
        // Installed plugin signer mismatch rejected even when pin is empty
        assertEquals(
            R.string.update_error_signature,
            PluginDownloadManager.verifySignerDigests(setOf(other), "", setOf(pin), setOf(other)),
        )
        // Fail closed when neither pin nor installed/host signer is available
        assertEquals(
            R.string.update_error_signature,
            PluginDownloadManager.verifySignerDigests(setOf(pin), "", null, null),
        )
        // Fallback to host app signer when pin is empty and plugin is not installed yet
        assertNull(
            PluginDownloadManager.verifySignerDigests(setOf(pin), "", null, setOf(pin)),
        )
    }

    @Test
    fun officialPluginUpdatesRequireTheDedicatedSignerAndInstalledKeyContinuity() {
        val plugin = "f84f9597aeb22db18d7d030df08b3a2f764b03aea3cfc55260a719fccdb3791d"
        val app = "983a3f116609d0d5a793a99d41f510eedcf5b31a3ff865feae49605fecc988d3"
        for (protocol in listOf("dnstt", "juicity", "masterdns", "mieru", "naive", "slipnet", "tor")) {
            val pkg = "tr.theyusa.v4war.plugin.$protocol"
            fun checkSigner(signers: Set<String>?, installed: Set<String>? = null, name: String = pkg) =
                PluginDownloadManager.verifyPluginSigners(protocol, name, signers, installed, setOf(app), app)
            assertNull(checkSigner(setOf(plugin)))
            assertNull(checkSigner(setOf(plugin), setOf(plugin)))
            assertEquals(R.string.plugin_signer_invalid, checkSigner(setOf(app)))
            assertEquals(R.string.plugin_signer_invalid, checkSigner(setOf(plugin, app)))
            assertEquals(R.string.plugin_signer_changed, checkSigner(setOf(plugin), setOf(app)))
            assertEquals(R.string.update_error_package, checkSigner(setOf(plugin), name = "$pkg.fake"))
            assertEquals(R.string.update_error_parse, checkSigner(null))
        }
        assertEquals(R.string.plugin_signer_invalid, PluginDownloadManager.verifyPluginSigners(
            "custom", "example.custom", setOf(plugin), null, setOf(app), app,
        ))
    }

    @Test
    fun debugAndReleaseShareOfficialPluginsButNeverTrustAnImpostor() {
        val official = setOf(PluginManager.PLUGIN_RELEASE_SHA256)
        val release = "983a3f116609d0d5a793a99d41f510eedcf5b31a3ff865feae49605fecc988d3"
        for ((hostKey, pin) in listOf("d".repeat(64) to "", release to release)) {
            val host = setOf(hostKey)
            for (entry in PluginManager.SUPPORTED_CATALOG) {
                val protocol = entry.protocolType
                val pkg = "tr.theyusa.v4war.plugin.$protocol"
                assertTrue(PluginManager.isTrustedSigner(protocol, pkg, official, host))
                assertFalse(PluginManager.isTrustedSigner(protocol, pkg, host, host))
                assertFalse(PluginManager.isTrustedSigner(protocol, pkg + ".other", official, host))
                assertFalse(PluginManager.isTrustedSigner(protocol, pkg, emptySet(), host))
                assertFalse(PluginManager.isTrustedSigner(protocol, pkg, official + host, host))
                for (installed in listOf(null, official)) {
                    assertNull(PluginDownloadManager.verifyPluginSigners(protocol, pkg, official, installed, host, pin))
                }
                assertEquals(R.string.plugin_signer_changed,
                    PluginDownloadManager.verifyPluginSigners(protocol, pkg, official, emptySet(), host, pin))
            }
        }
    }

    @Test
    fun replaceFileSafelyPreservesExistingTargetOnFailureAndReplacesCleanlyOnSuccess() {
        val dir = Files.createTempDirectory("v4war-replace-test").toFile()
        try {
            val target = File(dir, "plugin.apk").apply { writeText("old-valid-apk") }
            val missingPart = File(dir, "plugin.apk.part")

            var threw = false
            try {
                PluginDownloadManager.replaceFileSafely(missingPart, target)
            } catch (_: IOException) {
                threw = true
            }
            assertTrue(threw)
            assertEquals("old-valid-apk", target.readText())

            val newPart = File(dir, "plugin.apk.part").apply { writeText("new-valid-apk") }
            PluginDownloadManager.replaceFileSafely(newPart, target)
            assertEquals("new-valid-apk", target.readText())
            assertFalse(newPart.exists())
            assertFalse(File(dir, "plugin.apk.bak").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun binaryNameRejectsPathTraversalInMetadataAndBinaryLookup() {
        assertFalse(PluginManager.isSafeBinaryName("../libevil.so"))
        assertFalse(PluginManager.isSafeBinaryName("/system/bin/sh"))
        assertFalse(PluginManager.isSafeBinaryName("sub/libfoo.so"))
        assertFalse(PluginManager.isSafeBinaryName("sub\\libfoo.so"))
        assertFalse(PluginManager.isSafeBinaryName(".."))
        assertFalse(PluginManager.isSafeBinaryName("."))
        assertTrue(PluginManager.isSafeBinaryName("libjuicity.so"))

        val rejected = PluginManager.parsePluginMetadata(
            packageName = "com.evil.plugin",
            label = "Evil",
            values = mapOf(
                PluginManager.META_V4WAR_PROTOCOL_TYPE to "juicity",
                PluginManager.META_V4WAR_BINARY_NAME to "../../system/bin/sh",
            ),
        )
        assertNull(rejected)

        val dir = Files.createTempDirectory("v4war-bin-test").toFile()
        try {
            val sub = File(dir, "native").apply { mkdirs() }
            val escaped = File(dir, "outside.so").apply { writeText("x"); setExecutable(true) }
            val validBin = File(sub, "libjuicity.so").apply { writeText("ok"); setExecutable(true) }

            val traversalPlugin = ProtocolPlugin(
                packageName = "com.evil.plugin",
                label = "Evil",
                protocolType = "juicity",
                schemes = listOf("juicity"),
                binaryName = "../${escaped.name}",
                versionName = "1.0.0",
                nativeLibraryDir = sub.absolutePath,
            )
            assertNull(PluginProcessGuard.binaryFileOrNull(traversalPlugin))

            val okPlugin = traversalPlugin.copy(binaryName = validBin.name)
            assertEquals(validBin.canonicalFile, PluginProcessGuard.binaryFileOrNull(okPlugin)?.canonicalFile)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun pluginConfigFileIsOwnerOnlySweepsStaleFilesAndOmitsSecretsFromCmdEnvForV4WarPlugins() {
        val dir = Files.createTempDirectory("v4war-cfg-test").toFile()
        try {
            val stale = File(dir, "plugin-stale-123.json").apply { writeText("""{"link_uri":"secret"}""") }
            val unrelated = File(dir, "keep-me.txt").apply { writeText("ok") }

            PluginProcessGuard.sweepStaleConfigFiles(dir)
            assertFalse(stale.exists())
            assertTrue(unrelated.exists())

            val outbound = PluginOutbound().apply {
                protocolType = "juicity"
                server = "j.example.com"
                serverPort = 443
                linkUri = "juicity://uuid:supersecret@j.example.com:443#Node"
            }
            val extra = jsonObjectOf("token" to "topsecret")
            val cfgFile = PluginProcessGuard.writePluginConfigFile(dir, outbound, 41234, extra)
            assertTrue(cfgFile.isFile)
            runCatching {
                val perms = Files.getPosixFilePermissions(cfgFile.toPath())
                assertEquals(
                    setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                    perms,
                )
            }

            val v4warPlugin = ProtocolPlugin(
                packageName = "tr.theyusa.v4war.plugin.juicity",
                label = "Juicity",
                protocolType = "juicity",
                schemes = listOf("juicity"),
                binaryName = "libjuicity.so",
                versionName = "1.0.0",
                trustedSigner = true,
            )
            val (v4Cmd, v4Env) = PluginProcessGuard.buildProcessInvocation(
                plugin = v4warPlugin,
                binary = File(dir, "libjuicity.so"),
                outbound = outbound,
                port = 41234,
                configFile = cfgFile,
                persistentDataDir = dir,
                mergedExtra = extra,
            )
            assertFalse(v4Cmd.contains("--uri"))
            assertFalse(v4Cmd.any { it.contains("supersecret") })
            assertFalse(v4Env.containsKey("V4WAR_PLUGIN_URI"))
            assertFalse(v4Env.containsKey("V4WAR_PLUGIN_EXTRA_CONFIG"))
            assertEquals(cfgFile.absolutePath, v4Env["V4WAR_PLUGIN_CONFIG"])

            val legacyPlugin = v4warPlugin.copy(packageName = "io.nekohasekai.sagernet.plugin.juicity")
            val (legacyCmd, legacyEnv) = PluginProcessGuard.buildProcessInvocation(
                plugin = legacyPlugin,
                binary = File(dir, "libjuicity.so"),
                outbound = outbound,
                port = 41234,
                configFile = cfgFile,
                persistentDataDir = dir,
                mergedExtra = extra,
            )
            assertTrue(legacyCmd.contains("--uri"))
            assertEquals(outbound.linkUri, legacyEnv["V4WAR_PLUGIN_URI"])
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun portForSkipsOccupiedLoopbackPreferredPort() {
        ServerSocket().use { occupied ->
            occupied.bind(InetSocketAddress("127.0.0.1", 0))
            val busyPort = occupied.localPort
            assertFalse(PluginProcessGuard.isLoopbackPortAvailable(busyPort))

            val outbound = PluginOutbound().apply {
                protocolType = "juicity"
                server = "j.example.com"
                serverPort = 443
                localPort = busyPort
            }
            val assigned = PluginProcessGuard.portFor(outbound)
            assertNotEquals("Occupied preferred port must not be assigned", busyPort, assigned)
            assertTrue(assigned in 1..65535)
        }
    }

    @Test
    fun pluginSchemaExposesUotAndSocksAuthAndSupportsUdpMergesGlobalDefaults() {
        val naiveSpec = PluginProtocolSchema.specFor("naive")
        assertNotNull(naiveSpec)
        assertTrue(naiveSpec!!.fields.any { it.key == "uot" && it is PluginFieldSpec.SwitchField })

        for (proto in listOf("dnstt", "slipnet")) {
            val spec = PluginProtocolSchema.specFor(proto)
            assertNotNull(spec)
            assertTrue(spec!!.fields.any { it.key == "socks_username" })
            assertTrue(spec.fields.any { it.key == "socks_password" })
        }

        PluginPreferences.setDefaultExtraConfig("naive", """{"uot":true}""")
        val naiveDefault = PluginOutbound().apply {
            protocolType = "naive"
            server = "n.example.com"
            serverPort = 443
        }
        assertTrue("Global default uot=true must enable supportsUdp()", naiveDefault.supportsUdp())

        val naiveProfileOverride = PluginOutbound().apply {
            protocolType = "naive"
            server = "n.example.com"
            serverPort = 443
            extraConfig = jsonObjectOf("uot" to false)
        }
        assertFalse("Per-profile uot=false must override global default", naiveProfileOverride.supportsUdp())

        PluginManager.setPluginsForTest(
            listOf(
                ProtocolPlugin("tr.theyusa.v4war.plugin.dnstt", "DNSTT", "dnstt", listOf("dnstt"), "libdnstt.so", "1.0.0"),
            ),
        )
        PluginPreferences.setDefaultExtraConfig("dnstt", """{"socks_username":"u1","socks_password":"p1"}""")
        val dnstt = PluginOutbound().apply {
            protocolType = "dnstt"
            localPort = 45222
        }
        val built = dnstt.build(BuildContext.DEFAULT)
        assertTrue(built.ok)
        assertEquals("u1", built.json.string("username"))
        assertEquals("p1", built.json.string("password"))
    }

    @Test
    fun recordIfNewerUpgradesSameVersionTagOnlyEntryWithManifestMetadata() {
        val releases = HashMap<String, PluginRemoteRelease>()
        val tagOnly = PluginRemoteRelease(
            protocolType = "juicity",
            latestVersion = "1.2.0",
            downloadUrl = "https://example.com/juicity-1.2.0.apk",
            packageName = "",
            size = 0L,
            sha256 = "",
        )
        val manifest = PluginRemoteRelease(
            protocolType = "juicity",
            latestVersion = "1.2.0",
            downloadUrl = "https://example.com/v4war-plugin-juicity-1.2.0.apk",
            packageName = "tr.theyusa.v4war.plugin.juicity",
            size = 123456L,
            sha256 = "a".repeat(64),
        )
        PluginUpdateChecker.recordIfNewer(releases, tagOnly)
        PluginUpdateChecker.recordIfNewer(releases, manifest)
        assertEquals(manifest, releases["juicity"])

        // A tag-only entry of the same version must not overwrite an existing manifest entry.
        PluginUpdateChecker.recordIfNewer(releases, tagOnly)
        assertEquals(manifest, releases["juicity"])
    }
}
