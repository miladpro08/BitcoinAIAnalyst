package com.bitcoinai.analyst.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        CandleEntity::class,
        SentimentEntity::class,
        MetaEntity::class,
        AlertSettingEntity::class,
        AlertEventEntity::class,
        PaperPortfolioEntity::class,
        PaperTradeEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun candleDao(): CandleDao
    abstract fun sentimentDao(): SentimentDao
    abstract fun metaDao(): MetaDao
    abstract fun alertDao(): AlertDao
    abstract fun paperDao(): PaperDao

    companion object {
        private const val DB_NAME = "bitcoin_analyst.db"

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, DB_NAME)
                .fallbackToDestructiveMigration()
                .build()
    }
}
