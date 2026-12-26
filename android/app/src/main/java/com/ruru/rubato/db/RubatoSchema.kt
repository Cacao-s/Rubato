package com.ruru.rubato.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlSchema

object RubatoSchema : SqlSchema<QueryResult.Value<Unit>> by RubatoDatabase.Schema {
    override fun create(driver: SqlDriver): QueryResult.Value<Unit> = migrate(driver, 0, version)
}
