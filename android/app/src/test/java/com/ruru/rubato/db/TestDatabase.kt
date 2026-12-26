package com.ruru.rubato.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver

internal fun emptyDriver(): JdbcSqliteDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { it.execute(null, "PRAGMA foreign_keys = ON", 0) }

internal fun newDatabase(): RubatoDatabase = RubatoDatabase(emptyDriver().also(RubatoSchema::create))

internal fun SqlDriver.rows(sql: String, columns: Int): List<List<String?>> = executeQuery(null, sql, { cursor ->
    val rows = ArrayList<List<String?>>()
    while (cursor.next().value) rows += List(columns) { cursor.getString(it) }
    QueryResult.Value(rows)
}, 0).value
