package de.jarvis.offline
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.jarvis.offline.data.*
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.junit.*
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class VaultInstrumentedTest {
    @Test fun keystoreWrapRoundTripIsStable() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val a=Vault.databaseKey(c);val b=Vault.databaseKey(c)
        Assert.assertArrayEquals(a,b);Assert.assertEquals(32,a.size);a.fill(0);b.fill(0)
    }
    @Test fun encryptedStoragePersistsSearchAndWrongKeyFails() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        System.loadLibrary("sqlcipher")
        val f=File(c.cacheDir,"encryption-test.db");f.delete()
        val key=Vault.databaseKey(c)
        val db=SQLiteDatabase.openOrCreateDatabase(f,key,null,null)
        db.execSQL("CREATE VIRTUAL TABLE docs USING fts5(text)")
        db.execSQL("INSERT INTO docs VALUES(?)",arrayOf("privates Testwissen"));db.close()
        Assert.assertFalse(f.readBytes().toString(Charsets.ISO_8859_1).contains("privates Testwissen"))
        val reopen=SQLiteDatabase.openOrCreateDatabase(f,key,null,null)
        reopen.rawQuery("SELECT text FROM docs WHERE docs MATCH 'Testwissen'",null).use { Assert.assertTrue(it.moveToFirst());Assert.assertEquals("privates Testwissen",it.getString(0)) };reopen.close()
        var rejected=false
        try { val wrong=SQLiteDatabase.openOrCreateDatabase(f,ByteArray(32){7},null,null);try { wrong.rawQuery("SELECT * FROM docs",null).close() } finally { wrong.close() } } catch(_:Exception) { rejected=true }
        Assert.assertTrue("Wrong key must fail",rejected);key.fill(0);f.delete()
    }
    @Test fun memorySourceRemainsTraceableAndDeletionRemovesArchive() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val r=(c.applicationContext as JarvisApp).repository
        val conversation=r.newConversation("Instrumentation")
        val message=r.addMessage(conversation,"user","Instrumentationswissen Projekt")
        r.saveMemory("Instrumentationswissen",message)
        val memory=r.memories().first { it.source==message }
        Assert.assertTrue(r.searchArchive("Instrumentationswissen").any { it.id==message })
        r.deleteConversation(conversation)
        Assert.assertTrue(r.searchArchive("Instrumentationswissen").none { it.id==message })
        Assert.assertNull(r.memories().first { it.id==memory.id }.source)
        r.deleteMemory(memory.id)
    }
}
