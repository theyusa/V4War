package io.nekohasekai.sagernet.adblock

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface FilterListDao {
    @Query("SELECT * FROM filter_lists ORDER BY is_built_in DESC, category ASC, name ASC")
    fun observeAll(): Flow<List<FilterListEntity>>

    @Query("SELECT * FROM filter_lists ORDER BY is_built_in DESC, category ASC, name ASC")
    fun getAll(): List<FilterListEntity>

    @Query("SELECT * FROM filter_lists WHERE enabled = 1 ORDER BY id ASC")
    fun getEnabled(): List<FilterListEntity>

    @Query("SELECT * FROM filter_lists WHERE id = :id LIMIT 1")
    fun getById(id: Long): FilterListEntity?

    @Query("SELECT * FROM filter_lists WHERE url = :url LIMIT 1")
    fun getByUrl(url: String): FilterListEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(item: FilterListEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertAll(items: List<FilterListEntity>)

    @Update
    fun update(item: FilterListEntity)

    @Query("UPDATE filter_lists SET enabled = :enabled WHERE id = :id")
    fun setEnabled(id: Long, enabled: Boolean)

    @Query("UPDATE filter_lists SET rule_count = :ruleCount, last_updated = :lastUpdated WHERE id = :id")
    fun updateSyncStats(id: Long, ruleCount: Int, lastUpdated: Long)

    @Query("UPDATE filter_lists SET rule_count = :ruleCount, last_updated = :lastUpdated, last_checked = :lastChecked, quality_json = :qualityJson, last_error = '' WHERE id = :id AND url = :url")
    fun updateDownload(id: Long, url: String, ruleCount: Int, lastUpdated: Long, lastChecked: Long, qualityJson: String)

    @Query("UPDATE filter_lists SET last_checked = :checked, last_error = :error WHERE id = :id AND url = :url")
    fun updateCheck(id: Long, url: String, checked: Long, error: String)

    @Query("UPDATE filter_lists SET quality_json = :quality WHERE id = :id AND url = :url AND last_updated = :lastUpdated AND quality_json != :quality")
    fun updateQuality(id: Long, url: String, lastUpdated: Long, quality: String)

    @Query("DELETE FROM filter_lists WHERE id = :id")
    fun deleteById(id: Long)

    @Query("DELETE FROM filter_lists WHERE is_built_in = 0")
    fun deleteCustomLists()
}

@Dao
interface CustomRuleDao {
    @Query("SELECT * FROM custom_rules ORDER BY created_at DESC, id DESC")
    fun observeAll(): Flow<List<CustomRuleEntity>>

    @Query("SELECT * FROM custom_rules ORDER BY created_at DESC, id DESC")
    fun getAll(): List<CustomRuleEntity>

    @Query("SELECT * FROM custom_rules WHERE enabled = 1 ORDER BY id ASC")
    fun getEnabled(): List<CustomRuleEntity>

    @Query("SELECT * FROM custom_rules WHERE pattern = :pattern LIMIT 1")
    fun findByPattern(pattern: String): CustomRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(rule: CustomRuleEntity): Long

    @Update
    fun update(rule: CustomRuleEntity)

    @Query("UPDATE custom_rules SET enabled = :enabled WHERE id = :id")
    fun setEnabled(id: Long, enabled: Boolean)

    @Query("DELETE FROM custom_rules WHERE id = :id")
    fun deleteById(id: Long)

    @Query("DELETE FROM custom_rules WHERE pattern = :pattern")
    fun deleteByPattern(pattern: String)

    @Query("DELETE FROM custom_rules")
    fun clearAll()
}

@Dao
interface WhitelistDao {
    @Query("SELECT * FROM whitelist_domains ORDER BY is_curated_passthrough ASC, domain ASC")
    fun observeAll(): Flow<List<WhitelistDomainEntity>>

    @Query("SELECT * FROM whitelist_domains ORDER BY is_curated_passthrough ASC, domain ASC")
    fun getAll(): List<WhitelistDomainEntity>

    @Query("SELECT domain FROM whitelist_domains WHERE enabled = 1 ORDER BY domain ASC")
    fun getActiveDomains(): List<String>

    @Query("SELECT COUNT(*) FROM whitelist_domains WHERE is_curated_passthrough = 1")
    fun getCuratedCount(): Int

    @Query("SELECT COUNT(*) FROM whitelist_domains WHERE is_curated_passthrough = 1 AND enabled = 1")
    fun getEnabledCuratedCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(item: WhitelistDomainEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insertIgnoreAll(items: List<WhitelistDomainEntity>)

    @Query("UPDATE whitelist_domains SET enabled = :enabled WHERE is_curated_passthrough = 1")
    fun setCuratedEnabled(enabled: Boolean)

    @Query("UPDATE whitelist_domains SET enabled = :enabled WHERE domain = :domain")
    fun setEnabled(domain: String, enabled: Boolean)

    @Query("DELETE FROM whitelist_domains WHERE domain = :domain")
    fun deleteByDomain(domain: String)

    @Query("DELETE FROM whitelist_domains WHERE is_curated_passthrough = 1 AND domain IN (:domains)")
    fun deleteCuratedByDomains(domains: List<String>)

    @Query("DELETE FROM whitelist_domains WHERE is_curated_passthrough = 0")
    fun deleteUserWhitelist()
}

@Dao
interface DnsLogDao {
    @Query("SELECT * FROM dns_logs ORDER BY timestamp_ms DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int = 500): Flow<List<DnsLogEntity>>

    @Query("SELECT * FROM dns_logs ORDER BY timestamp_ms DESC, id DESC LIMIT :limit")
    fun getRecent(limit: Int = 500): List<DnsLogEntity>

    @Query("SELECT COUNT(*) FROM dns_logs")
    fun countAll(): Int

    @Query("SELECT COUNT(*) FROM dns_logs WHERE blocked = 1")
    fun countBlocked(): Int

    @Query("SELECT COUNT(*) FROM dns_logs WHERE timestamp_ms >= :sinceMs")
    fun countSince(sinceMs: Long): Int

    @Query("SELECT COUNT(*) FROM dns_logs WHERE blocked = 1 AND timestamp_ms >= :sinceMs")
    fun countBlockedSince(sinceMs: Long): Int

    @Query(
        "SELECT ((timestamp_ms / 3600000) * 3600000) AS bucket, " +
            "COUNT(*) AS total, " +
            "SUM(CASE WHEN blocked = 1 THEN 1 ELSE 0 END) AS blocked " +
            "FROM dns_logs WHERE timestamp_ms >= :sinceMs " +
            "GROUP BY bucket ORDER BY bucket ASC",
    )
    fun getHourlyStats(sinceMs: Long): List<TimeBucketStat>

    @Query(
        "SELECT ((timestamp_ms / 86400000) * 86400000) AS bucket, " +
            "COUNT(*) AS total, " +
            "SUM(CASE WHEN blocked = 1 THEN 1 ELSE 0 END) AS blocked " +
            "FROM dns_logs WHERE timestamp_ms >= :sinceMs " +
            "GROUP BY bucket ORDER BY bucket ASC",
    )
    fun getDailyStats(sinceMs: Long): List<TimeBucketStat>

    @Query(
        "SELECT domain, COUNT(*) AS count " +
            "FROM dns_logs WHERE blocked = 1 AND timestamp_ms >= :sinceMs " +
            "GROUP BY domain ORDER BY count DESC LIMIT :limit",
    )
    fun getTopBlockedDomains(sinceMs: Long, limit: Int = 10): List<TopBlockedDomain>

    @Query(
        "SELECT CASE WHEN block_reason = '' THEN 'ad' ELSE block_reason END AS reason, " +
            "COUNT(*) AS count " +
            "FROM dns_logs WHERE blocked = 1 AND timestamp_ms >= :sinceMs " +
            "GROUP BY reason ORDER BY count DESC",
    )
    fun getBlockReasonStats(sinceMs: Long): List<BlockReasonStat>

    @Insert
    fun insert(entry: DnsLogEntity): Long

    @Insert
    fun insertAll(entries: List<DnsLogEntity>)

    @Query(
        "DELETE FROM dns_logs WHERE id NOT IN (" +
            "SELECT id FROM dns_logs ORDER BY timestamp_ms DESC, id DESC LIMIT :maxRows" +
            ")"
    )
    fun trimToCap(maxRows: Int = AdBlockDatabase.DNS_LOG_RING_CAPACITY)

    @Query("DELETE FROM dns_logs WHERE timestamp_ms < :cutoffMs")
    fun deleteOlderThan(cutoffMs: Long)

    @Query("DELETE FROM dns_logs")
    fun clearAll()
}
