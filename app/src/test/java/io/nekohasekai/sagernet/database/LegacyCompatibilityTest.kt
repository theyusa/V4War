package io.nekohasekai.sagernet.database

import androidx.sqlite.db.SupportSQLiteDatabase
import io.nekohasekai.sagernet.outbound.common.XrayMultiplex
import io.nekohasekai.sagernet.outbound.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class LegacyCompatibilityTest {

    private fun recordSql(migrate: (SupportSQLiteDatabase) -> Unit): List<String> {
        val statements = ArrayList<String>()
        val db = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty() && args[0] is String) {
                statements.add(args[0] as String)
            }
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                else -> null
            }
        } as SupportSQLiteDatabase
        migrate(db)
        return statements
    }

    @Test
    fun xrayMultiplex_dropsLegacyXudpDefaultOnlyWhenAlone() {
        val legacyOnly = XrayMultiplex().apply {
            parseFromJson(JsonObject().apply {
                this["enabled"] = true
                this["xudpConcurrency"] = 16
            })
        }
        assertTrue(legacyOnly.enabled)
        assertNull(legacyOnly.xudpConcurrency)

        val withConcurrency = XrayMultiplex().apply {
            parseFromJson(JsonObject().apply {
                this["enabled"] = true
                this["concurrency"] = 4
                this["xudpConcurrency"] = 16
            })
        }
        assertEquals(4, withConcurrency.concurrency)
        assertEquals(16, withConcurrency.xudpConcurrency)
    }

    @Test
    fun migrations17To21_preserveRouteAndProfileTables() {
        val allSql = buildList {
            addAll(recordSql { SagerDatabase.MIGRATION_17_18.migrate(it) })
            addAll(recordSql { SagerDatabase.MIGRATION_18_19.migrate(it) })
            addAll(recordSql { SagerDatabase.MIGRATION_19_20.migrate(it) })
            addAll(recordSql { SagerDatabase.MIGRATION_20_21.migrate(it) })
        }

        assertTrue(allSql.none { it.contains("DROP TABLE", ignoreCase = true) })
        assertTrue(allSql.any { it.contains("ALTER TABLE `route_profiles` ADD COLUMN `source_gid`", ignoreCase = true) })
        assertTrue(allSql.any { it.contains("CREATE TABLE IF NOT EXISTS strategy_records", ignoreCase = true) })
        assertFalse(allSql.any { it.contains("DELETE FROM `route_rules`", ignoreCase = true) })
        assertFalse(allSql.any { it.contains("DELETE FROM `profiles`", ignoreCase = true) })
    }
}
