package io.nekohasekai.sagernet.adblock

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.TypeConverter

enum class FilterCategory {
    ADS,
    TRACKERS,
    SECURITY,
    REGIONAL,
    CUSTOM,
}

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
    @ColumnInfo(name = "timestamp_ms")
    val timestampMs: Long = System.currentTimeMillis(),
)

class AdBlockConverters {
    @TypeConverter
    fun fromFilterCategory(category: FilterCategory): String = category.name

    @TypeConverter
    fun toFilterCategory(value: String): FilterCategory =
        runCatching { FilterCategory.valueOf(value) }.getOrDefault(FilterCategory.CUSTOM)

    @TypeConverter
    fun fromCustomRuleType(type: CustomRuleType): String = type.name

    @TypeConverter
    fun toCustomRuleType(value: String): CustomRuleType =
        runCatching { CustomRuleType.valueOf(value) }.getOrDefault(CustomRuleType.BLOCK)
}
