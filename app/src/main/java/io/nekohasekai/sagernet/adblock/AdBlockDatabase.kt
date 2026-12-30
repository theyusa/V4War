package io.nekohasekai.sagernet.adblock

import android.content.Context
import android.util.Log
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.TypeConverters
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch

@Database(
    entities = [
        FilterListEntity::class,
        CustomRuleEntity::class,
        WhitelistDomainEntity::class,
        DnsLogEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
@TypeConverters(AdBlockConverters::class)
abstract class AdBlockDatabase : RoomDatabase() {

    abstract fun filterListDao(): FilterListDao
    abstract fun customRuleDao(): CustomRuleDao
    abstract fun whitelistDao(): WhitelistDao
    abstract fun dnsLogDao(): DnsLogDao

    companion object {
        private const val TAG = "AdBlockDatabase"
        const val DB_NAME = "adblock.db"
        const val DNS_LOG_RING_CAPACITY = 10_000

        @Volatile
        private var cachedInstance: AdBlockDatabase? = null

        fun getInstance(context: Context): AdBlockDatabase {
            cachedInstance?.let { return it }
            return synchronized(this) {
                cachedInstance ?: buildDatabase(context.applicationContext).also { cachedInstance = it }
            }
        }

        @OptIn(DelicateCoroutinesApi::class)
        private fun buildDatabase(appContext: Context): AdBlockDatabase {
            appContext.getDatabasePath(DB_NAME).parentFile?.mkdirs()
            val db = createBuilder(appContext).build()
            return try {
                db.openHelper.writableDatabase
                db
            } catch (e: Exception) {
                Log.e(TAG, "Failed to open adblock.db", e)
                runCatching { db.close() }
                throw e
            }
        }

        @OptIn(DelicateCoroutinesApi::class)
        private fun createBuilder(appContext: Context): Builder<AdBlockDatabase> =
            Room.databaseBuilder(appContext, AdBlockDatabase::class.java, DB_NAME)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .allowMainThreadQueries()
                .enableMultiInstanceInvalidation()
                .addMigrations(object : Migration(1, 2) {
                    override fun migrate(db: SupportSQLiteDatabase) {
                        db.execSQL("ALTER TABLE filter_lists ADD COLUMN last_checked INTEGER NOT NULL DEFAULT 0")
                        db.execSQL("ALTER TABLE filter_lists ADD COLUMN quality_json TEXT NOT NULL DEFAULT ''")
                        db.execSQL("ALTER TABLE filter_lists ADD COLUMN last_error TEXT NOT NULL DEFAULT ''")
                    }
                })
                .addMigrations(object : Migration(2, 3) {
                    override fun migrate(db: SupportSQLiteDatabase) {
                        db.execSQL("ALTER TABLE dns_logs ADD COLUMN details_json TEXT NOT NULL DEFAULT ''")
                    }
                })
                .setQueryExecutor { GlobalScope.launch(Dispatchers.IO) { it.run() } }
    }
}
