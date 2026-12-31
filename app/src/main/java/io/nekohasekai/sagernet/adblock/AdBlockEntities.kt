package io.nekohasekai.sagernet.adblock

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.TypeConverter

enum class FilterCategory {
    ADS,
    PRIVACY,
    SECURITY,
    ANNOYANCES,
    SOCIAL,
    REGIONAL,
    OTHER,
    CUSTOM,
}

data class TimeBucketStat(
    val bucket: Long,
    val total: Int,
    val blocked: Int,
)

data class TopBlockedDomain(
    val domain: String,
    val count: Int,
)

data class BlockReasonStat(
    val reason: String,
    val count: Int,
)

enum class CustomRuleType {
    BLOCK,
    ALLOW,
}

@Entity(
    tableName = "filter_lists",
    indices = [Index(value = ["url"], unique = true)],
)
data class FilterListEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val name: String,
    val url: String,
    val category: FilterCategory,
    val enabled: Boolean = true,
    @ColumnInfo(name = "is_built_in")
    val isBuiltIn: Boolean = false,
    @ColumnInfo(name = "rule_count")
    val ruleCount: Int = 0,
    @ColumnInfo(name = "last_updated")
    val lastUpdated: Long = 0L,
    val description: String = "",
    @ColumnInfo(name = "last_checked", defaultValue = "0")
    val lastChecked: Long = 0L,
    @ColumnInfo(name = "quality_json", defaultValue = "''")
    val qualityJson: String = "",
    @ColumnInfo(name = "last_error", defaultValue = "''")
    val lastError: String = "",
)

@Entity(
    tableName = "custom_rules",
    indices = [Index(value = ["pattern"], unique = true)],
)
data class CustomRuleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val pattern: String,
    val type: CustomRuleType,
    val enabled: Boolean = true,
    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "whitelist_domains")
data class WhitelistDomainEntity(
    @PrimaryKey
    val domain: String,
    @ColumnInfo(name = "is_curated_passthrough")
    val isCuratedPassthrough: Boolean = false,
    val enabled: Boolean = true,
    val note: String = "",
)

@Entity(
    tableName = "dns_logs",
    indices = [
        Index(value = ["timestamp_ms"]),
        Index(value = ["domain"]),
    ],
)
data class DnsLogEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val domain: String,
    val blocked: Boolean,
    @ColumnInfo(name = "block_reason")
    val blockReason: String = "",
    @ColumnInfo(name = "details_json", defaultValue = "''")
    val detailsJson: String = "",
    @ColumnInfo(name = "timestamp_ms")
    val timestampMs: Long = System.currentTimeMillis(),
)

class AdBlockConverters {
    @TypeConverter
    fun fromFilterCategory(category: FilterCategory): String = category.name

    @TypeConverter
    fun toFilterCategory(value: String): FilterCategory = when (value.uppercase()) {
        "TRACKERS" -> FilterCategory.PRIVACY
        else -> runCatching { FilterCategory.valueOf(value.uppercase()) }.getOrDefault(FilterCategory.CUSTOM)
    }

    @TypeConverter
    fun fromCustomRuleType(type: CustomRuleType): String = type.name

    @TypeConverter
    fun toCustomRuleType(value: String): CustomRuleType =
        runCatching { CustomRuleType.valueOf(value) }.getOrDefault(CustomRuleType.BLOCK)
}
