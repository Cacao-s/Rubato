package com.ruru.rubato.db

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.driver.android.AndroidSqliteDriver

/** App 的資料庫（D-10）：檔名 `rubato.db`，換機搬家只帶這個檔（D-68）。每次開啟下 `foreign_keys = ON`（data-model〈共通規則〉） */
object RubatoDb {
    const val FILE = "rubato.db"

    @Volatile
    private var instance: RubatoDatabase? = null

    fun get(context: Context): RubatoDatabase =
        instance ?: synchronized(this) {
            instance ?: open(context.applicationContext).also { instance = it }
        }

    private fun open(context: Context): RubatoDatabase {
        val driver = AndroidSqliteDriver(
            schema = RubatoDatabase.Schema,
            context = context,
            name = FILE,
            callback = object : AndroidSqliteDriver.Callback(RubatoDatabase.Schema) {
                override fun onOpen(db: SupportSQLiteDatabase) {
                    super.onOpen(db)
                    db.setForeignKeyConstraintsEnabled(true)
                }
            },
        )
        return RubatoDatabase(driver)
    }
}
