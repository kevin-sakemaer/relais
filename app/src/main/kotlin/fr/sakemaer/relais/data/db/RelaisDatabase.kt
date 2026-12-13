package fr.sakemaer.relais.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

class RelaisDatabase(
    context: Context,
    val vault: RelaisVault,
    dbName: String = DEFAULT_DB_NAME,
) : SQLiteOpenHelper(context.applicationContext, dbName, null, RelaisDatabaseSchema.DB_VERSION) {

    private val changeHub = DbAreaChangeHub()
    val changes: StateFlow<String> get() = changeHub.changes

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        RelaisDatabaseSchema.createSchema(db)
        RelaisDatabaseSchema.seedDefaults(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        RelaisDatabaseSchema.createSchema(db)
        RelaisDatabaseSchema.migrate(db, oldVersion, vault)
        RelaisDatabaseSchema.seedDefaults(db)
    }

    fun notifyChanged(area: String) {
        changeHub.notifyChanged(area)
    }

    fun observeAreas(vararg areas: String): Flow<Unit> = changeHub.observeAreas(*areas)

    companion object {
        const val DEFAULT_DB_NAME = "relais_reticulum.db"
    }
}
