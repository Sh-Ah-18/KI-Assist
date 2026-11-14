package de.jarvis.offline

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import de.jarvis.offline.data.DatabaseSettings
import de.jarvis.offline.data.Repository
import de.jarvis.offline.data.Vault
import net.zetetic.database.sqlcipher.SQLiteDatabase
import android.database.sqlite.SQLiteException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.io.RandomAccessFile

@RunWith(AndroidJUnit4::class)
class StartupStorageTest {
    private fun isolatedContext(): Pair<Context, File> {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(target.cacheDir, "startup-${UUID.randomUUID()}").apply { mkdirs() }
        return object : ContextWrapper(target) {
            override fun getNoBackupFilesDir() = File(root, "no-backup").apply { mkdirs() }
            override fun getDatabasePath(name: String) = File(File(root, "db").apply { mkdirs() }, name)
        } to root
    }

    @Test fun resultReturningPragmaReproducesOldFailureAndCursorFixWorks() {
        System.loadLibrary("sqlcipher")
        val (context, root) = isolatedContext()
        try {
            val key = Vault.databaseKey(context)
            SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath("jarvis.db"), key, null, null).use { db ->
                assertThrows(SQLiteException::class.java) { db.execSQL("PRAGMA secure_delete=ON") }
                DatabaseSettings.apply(db)
                for ((query, expected) in listOf("secure_delete" to 1, "temp_store" to 2, "foreign_keys" to 1)) {
                    db.rawQuery("PRAGMA $query", null).use { cursor ->
                        assertTrue(cursor.moveToFirst())
                        assertEquals(expected, cursor.getInt(0))
                    }
                }
            }
            key.fill(0)
        } finally { root.deleteRecursively() }
    }

    @Test fun freshInstallOpensEncryptedArchiveAndReopensWithoutDataLoss() {
        val (context, root) = isolatedContext()
        try {
            var conversation = 0L
            Repository(context).use { repository ->
                conversation = repository.newConversation("Starttest")
                repository.addMessage(conversation, "user", "Vertrauliches Starttestwissen")
                assertEquals(1, repository.searchArchive("Starttestwissen").size)
            }
            assertFalse(context.getDatabasePath("jarvis.db").readBytes().toString(Charsets.ISO_8859_1).contains("Vertrauliches Starttestwissen"))
            Repository(context).use { repository ->
                assertEquals("Vertrauliches Starttestwissen", repository.messages(conversation).single().text)
            }
        } finally { root.deleteRecursively() }
    }

    @Test fun emptyDatabaseLeftByVersion010IsInitializedWithItsOriginalKey() {
        System.loadLibrary("sqlcipher")
        val (context, root) = isolatedContext()
        try {
            val key = Vault.databaseKey(context)
            val wrapped = File(context.noBackupFilesDir, "database-key.v1").readBytes()
            SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath("jarvis.db"), key, null, null).use { db ->
                assertThrows(SQLiteException::class.java) { db.execSQL("PRAGMA secure_delete=ON") }
                assertEquals(0, db.version)
            }
            key.fill(0)
            Repository(context).use { repository ->
                val id = repository.newConversation()
                repository.addMessage(id, "user", "Start nach Update")
                assertEquals("Start nach Update", repository.messages(id).single().text)
            }
            assertArrayEquals(wrapped, File(context.noBackupFilesDir, "database-key.v1").readBytes())
        } finally { root.deleteRecursively() }
    }

    @Test fun damagedDatabaseIsReportedWithoutDeletingOrRecreatingTheFile() {
        val (context, root) = isolatedContext()
        try {
            Repository(context).use { it.newConversation("Vorhandener Inhalt") }
            val file = context.getDatabasePath("jarvis.db")
            // Page 2 is the conversations table. Keep the encrypted header
            // intact but damage this page, producing a real SQLCipher error.
            RandomAccessFile(file, "rw").use { it.seek(4096); it.write(ByteArray(4096)) }
            val damagedBytes = file.readBytes()
            assertThrows(Exception::class.java) { Repository(context).use { it.conversations() } }
            assertTrue("Corrupt database was deleted", file.exists())
            assertArrayEquals("Corrupt database was silently replaced", damagedBytes, file.readBytes())
        } finally { root.deleteRecursively() }
    }
}
