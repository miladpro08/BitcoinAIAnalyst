package com.bitcoinai.analyst.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CandleDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(candles: List<CandleEntity>)

    @Query("SELECT * FROM candles WHERE timeframe = :timeframe ORDER BY openTime DESC LIMIT :limit")
    suspend fun recentDesc(timeframe: String, limit: Int): List<CandleEntity>

    @Query("SELECT * FROM candles WHERE timeframe = :timeframe AND openTime >= :from AND openTime <= :to ORDER BY openTime ASC")
    suspend fun inRange(timeframe: String, from: Long, to: Long): List<CandleEntity>

    @Query("SELECT COUNT(*) FROM candles WHERE timeframe = :timeframe")
    suspend fun count(timeframe: String): Int

    @Query("SELECT timeframe, COUNT(*) AS cnt FROM candles GROUP BY timeframe")
    suspend fun countsByTimeframe(): List<TimeframeCount>

    @Query("SELECT MAX(openTime) FROM candles WHERE timeframe = :timeframe")
    suspend fun latestOpenTime(timeframe: String): Long?

    @Query("DELETE FROM candles WHERE timeframe = :timeframe AND openTime NOT IN (SELECT openTime FROM candles WHERE timeframe = :timeframe ORDER BY openTime DESC LIMIT :keep)")
    suspend fun prune(timeframe: String, keep: Int)

    @Query("DELETE FROM candles WHERE timeframe = :timeframe")
    suspend fun clear(timeframe: String)

    @Query("DELETE FROM candles")
    suspend fun clearAll()
}

@Dao
interface SentimentDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SentimentEntity)

    @Query("SELECT * FROM sentiment ORDER BY timestamp DESC LIMIT 1")
    suspend fun latest(): SentimentEntity?

    @Query("DELETE FROM sentiment")
    suspend fun clear()
}

@Dao
interface MetaDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: MetaEntity)

    @Query("SELECT * FROM fetch_meta WHERE key = :key")
    suspend fun get(key: String): MetaEntity?

    @Query("SELECT * FROM fetch_meta")
    suspend fun all(): List<MetaEntity>

    @Query("DELETE FROM fetch_meta")
    suspend fun clear()
}

@Dao
interface AlertDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSetting(entity: AlertSettingEntity)

    @Query("SELECT * FROM alert_settings")
    suspend fun allSettings(): List<AlertSettingEntity>

    @Query("SELECT * FROM alert_settings WHERE key = :key")
    suspend fun setting(key: String): AlertSettingEntity?

    @Query("SELECT * FROM alert_settings")
    fun observeSettings(): Flow<List<AlertSettingEntity>>

    @Insert
    suspend fun insertEvent(entity: AlertEventEntity): Long

    @Query("SELECT * FROM alert_events ORDER BY triggeredAt DESC, id DESC LIMIT :limit")
    suspend fun recentEvents(limit: Int): List<AlertEventEntity>

    @Query("SELECT * FROM alert_events ORDER BY triggeredAt DESC, id DESC LIMIT :limit")
    fun observeRecentEvents(limit: Int): Flow<List<AlertEventEntity>>

    @Query("DELETE FROM alert_events")
    suspend fun clearEvents()

    @Query("DELETE FROM alert_settings")
    suspend fun clearSettings()
}

@Dao
interface PaperDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPortfolio(entity: PaperPortfolioEntity)

    @Query("SELECT * FROM paper_portfolio WHERE id = 1")
    suspend fun portfolio(): PaperPortfolioEntity?

    @Query("SELECT * FROM paper_portfolio WHERE id = 1")
    fun observePortfolio(): Flow<PaperPortfolioEntity?>

    @Insert
    suspend fun insertTrade(entity: PaperTradeEntity): Long

    @Query("SELECT * FROM paper_trades ORDER BY timestamp DESC, id DESC")
    suspend fun trades(): List<PaperTradeEntity>

    @Query("SELECT * FROM paper_trades ORDER BY timestamp DESC, id DESC")
    fun observeTrades(): Flow<List<PaperTradeEntity>>

    @Query("DELETE FROM paper_trades")
    suspend fun clearTrades()
}
