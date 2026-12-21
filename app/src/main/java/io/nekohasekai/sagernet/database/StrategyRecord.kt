package io.nekohasekai.sagernet.database

import androidx.room.*

/** Each history row is an immutable completed session. The compound key also scopes subscription refreshes. */
@Entity(tableName = "strategy_records", primaryKeys = ["kind","label"])
data class StrategyRecord(val kind: String, val label: String, val payload: String, val updated: Long = System.currentTimeMillis())

@Dao
interface StrategyDao {
    @Query("SELECT * FROM profiles WHERE type='byedpi' ORDER BY id")
    fun profiles(): List<ProxyEntity>

    @Query("SELECT * FROM strategy_records WHERE kind=:kind ORDER BY updated DESC")
    fun list(kind: String): List<StrategyRecord>

    @Query("SELECT * FROM strategy_records WHERE kind=:kind AND label=:label")
    fun find(kind: String, label: String): StrategyRecord?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun put(row: StrategyRecord)

    @Delete
    fun remove(row: StrategyRecord)

    @Query("DELETE FROM strategy_records WHERE kind='history' AND label NOT IN (SELECT label FROM strategy_records WHERE kind='history' ORDER BY updated DESC LIMIT 30)")
    fun prune()
}
