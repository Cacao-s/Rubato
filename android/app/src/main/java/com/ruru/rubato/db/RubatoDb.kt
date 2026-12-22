package com.ruru.rubato.db

import android.content.Context
import android.os.Build
import androidx.sqlite.db.SupportSQLiteDatabase
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import java.io.File

/** App 的資料庫（D-10）：檔名 `rubato.db`，換機搬家只帶這個檔（D-68）。每次開啟下 `foreign_keys = ON`（data-model〈共通規則〉） */
object RubatoDb {
    const val FILE = "rubato.db"

    @Volatile
    private var instance: RubatoDatabase? = null
    private var driver: AndroidSqliteDriver? = null

    fun get(context: Context): RubatoDatabase =
        instance ?: synchronized(this) {
            instance ?: open(context.applicationContext).also { instance = it }
        }

    fun file(context: Context): File = context.applicationContext.getDatabasePath(FILE)

    /** 還原要換掉整個檔之前先關起來（S13）；之後下一次 get 會重新開（還原後重建 ViewModel 時） */
    @Synchronized
    fun close() {
        driver?.close()
        driver = null
        instance = null
    }

    /**
     * 備份快照（D-15）：Android 11 以上 `VACUUM INTO`（SQLite 3.27）；以下先把 WAL 寫回主檔再複製。
     * 快照寫到 [target]，呼叫端用完要刪。
     */
    @Synchronized
    fun snapshot(context: Context, target: File) {
        get(context)
        val current = driver ?: throw IllegalStateException("database is closed")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            current.execute(null, "VACUUM INTO ?", 1) { bindString(0, target.path) }
        } else {
            current.execute(null, "PRAGMA wal_checkpoint(TRUNCATE)", 0)
            file(context).copyTo(target, overwrite = true)
        }
    }

    private fun open(context: Context): RubatoDatabase {
        val opened = AndroidSqliteDriver(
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
        driver = opened
        return RubatoDatabase(opened)
    }
}
