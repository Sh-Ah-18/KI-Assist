package de.jarvis.offline.data

import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.DatabaseErrorHandler

/** Safe diagnostic codes contain neither SQL nor private database contents. */
class StorageFailure(val code: String, cause: Exception) : Exception(code, cause)

internal object DatabaseSettings {
    // The library's default corruption handler deletes and recreates the DB.
    // A startup retry must preserve the encrypted file, including on errors.
    val preserveOnCorruption = DatabaseErrorHandler { _, exception -> throw exception }

    fun apply(db: SQLiteDatabase) {
        // secure_delete=ON returns a row. execSQL rejects SQLITE_ROW on Android,
        // even though the same assignment appears to work in desktop SQLite.
        // Consume the cursor for both result-producing and resultless pragmas.
        for (pragma in listOf(
            "PRAGMA cipher_memory_security=ON",
            "PRAGMA secure_delete=ON",
            "PRAGMA temp_store=MEMORY",
        )) {
            db.rawQuery(pragma, null).use { cursor -> while (cursor.moveToNext()) { /* exhaust */ } }
        }
        db.setForeignKeyConstraintsEnabled(true)
    }
}
