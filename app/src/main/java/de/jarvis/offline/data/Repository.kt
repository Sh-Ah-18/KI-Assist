package de.jarvis.offline.data

import android.content.Context
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.Logger
import net.zetetic.database.NoopTarget
import de.jarvis.offline.domain.*
import java.time.*
import org.json.*

class Repository(val context: Context) : java.io.Closeable {
    private val db: SQLiteDatabase
    init {
        System.loadLibrary("sqlcipher")
        Logger.setTarget(NoopTarget())
        val file = context.getDatabasePath("jarvis.db"); file.parentFile!!.mkdirs()
        val key = try { Vault.databaseKey(context) } catch(e: Exception) { throw StorageFailure("KEYSTORE", e) }
        try {
            db = try { SQLiteDatabase.openOrCreateDatabase(file, key.copyOf(), null, DatabaseSettings.preserveOnCorruption) }
            catch(e: Exception) { throw StorageFailure("DB_OPEN", e) }
        } finally { key.fill(0) }
        var stage = "DB_SETTINGS"
        try {
            DatabaseSettings.apply(db)
            stage = "DB_SCHEMA"
            check(db.version <= 1) { "Datenbank aus einer neueren App-Version" }
            if (db.version == 0) {
                db.beginTransaction()
                try {
                    db.execSQL("CREATE TABLE conversations(id INTEGER PRIMARY KEY AUTOINCREMENT,title TEXT NOT NULL)")
                    db.execSQL("CREATE TABLE messages(id INTEGER PRIMARY KEY AUTOINCREMENT,conversation INTEGER NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,role TEXT NOT NULL,text TEXT NOT NULL,time INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE memories(id INTEGER PRIMARY KEY AUTOINCREMENT,text TEXT NOT NULL,source INTEGER REFERENCES messages(id) ON DELETE SET NULL,kind TEXT NOT NULL)")
                    db.execSQL("CREATE TABLE tasks(id INTEGER PRIMARY KEY AUTOINCREMENT,title TEXT NOT NULL,local TEXT NOT NULL,zone TEXT NOT NULL,repeat TEXT NOT NULL,done INTEGER NOT NULL DEFAULT 0,category TEXT NOT NULL)")
                    db.execSQL("CREATE TABLE settings(name TEXT PRIMARY KEY,value TEXT NOT NULL)")
                    db.execSQL("CREATE TABLE documents(id INTEGER PRIMARY KEY AUTOINCREMENT,title TEXT NOT NULL)")
                    db.execSQL("CREATE VIRTUAL TABLE chunks USING fts5(text,title UNINDEXED,page UNINDEXED,document UNINDEXED,tokenize='unicode61 remove_diacritics 2')")
                    db.execSQL("CREATE VIRTUAL TABLE archive USING fts5(text,mid UNINDEXED,tokenize='unicode61 remove_diacritics 2')")
                    db.execSQL("CREATE TABLE cards(id INTEGER PRIMARY KEY AUTOINCREMENT,question TEXT NOT NULL,answer TEXT NOT NULL,due INTEGER NOT NULL,stage INTEGER NOT NULL)")
                    db.version = 1; db.setTransactionSuccessful()
                } finally { db.endTransaction() }
            }
        } catch(e: Exception) {
            db.close()
            throw StorageFailure(stage, e)
        }
    }
    @Synchronized override fun close() { db.close() }
    @Synchronized fun conversations(): List<Conversation> = db.rawQuery("SELECT id,title FROM conversations ORDER BY id DESC", null).use { c -> buildList { while(c.moveToNext()) add(Conversation(c.getLong(0),c.getString(1))) } }
    @Synchronized fun newConversation(title: String = "Neue Unterhaltung"): Long { db.execSQL("INSERT INTO conversations(title) VALUES(?)",arrayOf<Any?>(title)); return lastId() }
    private fun lastId() = db.rawQuery("SELECT last_insert_rowid()",null).use { it.moveToFirst(); it.getLong(0) }
    @Synchronized fun messages(id: Long): List<Message> = db.rawQuery("SELECT id,conversation,role,text,time FROM messages WHERE conversation=? ORDER BY id",arrayOf(id.toString())).use { c -> buildList { while(c.moveToNext()) add(Message(c.getLong(0),c.getLong(1),c.getString(2),c.getString(3),c.getLong(4))) } }
    @Synchronized fun addMessage(conv: Long, role: String, text: String): Long {
        db.beginTransaction(); try {
            db.execSQL("INSERT INTO messages(conversation,role,text,time) VALUES(?,?,?,?)",arrayOf<Any?>(conv,role,text,System.currentTimeMillis()))
            val id=lastId(); db.execSQL("INSERT INTO archive(text,mid) VALUES(?,?)",arrayOf<Any?>(text,id))
            if(role=="user" && messages(conv).size==1) db.execSQL("UPDATE conversations SET title=? WHERE id=?",arrayOf<Any?>(text.take(48),conv))
            db.setTransactionSuccessful(); return id
        } finally { db.endTransaction() }
    }
    @Synchronized fun deleteConversation(id: Long) {
        db.beginTransaction(); try {
            db.execSQL("DELETE FROM archive WHERE mid IN (SELECT id FROM messages WHERE conversation=?)",arrayOf<Any?>(id))
            db.execSQL("DELETE FROM conversations WHERE id=?",arrayOf<Any?>(id)); db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    @Synchronized fun searchArchive(query: String): List<Message> {
        val q=searchQuery(query); if(q.isBlank()) return emptyList()
        return db.rawQuery("SELECT m.id,m.conversation,m.role,m.text,m.time FROM archive a JOIN messages m ON m.id=a.mid WHERE archive MATCH ? ORDER BY rank LIMIT 30",arrayOf(q)).use { c -> buildList { while(c.moveToNext()) add(Message(c.getLong(0),c.getLong(1),c.getString(2),c.getString(3),c.getLong(4))) } }
    }
    @Synchronized fun memories(): List<Memory> = db.rawQuery("SELECT id,text,source,kind FROM memories ORDER BY id DESC",null).use { c -> buildList { while(c.moveToNext()) add(Memory(c.getLong(0),c.getString(1),if(c.isNull(2)) null else c.getLong(2),c.getString(3))) } }
    @Synchronized fun saveMemory(text: String, source: Long? = null, kind: String = "Fakt", id: Long? = null) {
        require(text.isNotBlank())
        if(id==null) db.execSQL("INSERT INTO memories(text,source,kind) VALUES(?,?,?)",arrayOf<Any?>(text,source,kind))
        else db.execSQL("UPDATE memories SET text=?,kind=? WHERE id=?",arrayOf<Any?>(text,kind,id))
    }
    @Synchronized fun deleteMemory(id: Long) { db.execSQL("DELETE FROM memories WHERE id=?",arrayOf<Any?>(id)) }
    @Synchronized fun tasks(): List<Task> = db.rawQuery("SELECT id,title,local,zone,repeat,done,category FROM tasks ORDER BY local",null).use { c -> buildList { while(c.moveToNext()) add(Task(c.getLong(0),c.getString(1),c.getString(2),c.getString(3),c.getString(4),c.getInt(5)==1,c.getString(6))) } }
    @Synchronized fun saveTask(action: ReminderAction, category: String): Long {
        db.execSQL("INSERT INTO tasks(title,local,zone,repeat,category) VALUES(?,?,?,?,?)",arrayOf<Any?>(action.title,action.local.toString(),action.zone.id,action.repeat,category.take(80)))
        return lastId()
    }
    @Synchronized fun editTask(id: Long, action: ReminderAction, category: String) {
        db.execSQL("UPDATE tasks SET title=?,local=?,zone=?,repeat=?,category=?,done=0 WHERE id=?",arrayOf<Any?>(action.title,action.local.toString(),action.zone.id,action.repeat,category.take(80),id))
        db.execSQL("DELETE FROM settings WHERE name=?",arrayOf<Any?>("fired.$id"))
    }
    @Synchronized fun taskDone(id: Long) { db.execSQL("UPDATE tasks SET done=1 WHERE id=?",arrayOf<Any?>(id)) }
    @Synchronized fun moveTask(id: Long, local: String) { db.execSQL("UPDATE tasks SET local=? WHERE id=?",arrayOf<Any?>(local,id)) }
    @Synchronized fun deleteTask(id: Long) { db.execSQL("DELETE FROM tasks WHERE id=?",arrayOf<Any?>(id)) }
    @Synchronized fun setting(name: String, default: String): String = db.rawQuery("SELECT value FROM settings WHERE name=?",arrayOf(name)).use { if(it.moveToFirst()) it.getString(0) else default }
    @Synchronized fun setting(name: String, value: String, save: Boolean) { if(save) db.execSQL("INSERT OR REPLACE INTO settings VALUES(?,?)",arrayOf<Any?>(name,value)) }
    @Synchronized fun addDocument(title: String, pages: List<Pair<Int?,String>>) {
        db.beginTransaction(); try {
            db.execSQL("INSERT INTO documents(title) VALUES(?)",arrayOf<Any?>(title)); val id=lastId()
            for((page,text) in pages) for(chunk in text.chunked(1600)) if(chunk.isNotBlank()) db.execSQL("INSERT INTO chunks(text,title,page,document) VALUES(?,?,?,?)",arrayOf<Any?>(chunk,title,page,id))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    @Synchronized fun documents(): List<Pair<Long,String>> = db.rawQuery("SELECT id,title FROM documents ORDER BY id DESC",null).use { c -> buildList { while(c.moveToNext()) add(c.getLong(0) to c.getString(1)) } }
    @Synchronized fun deleteDocument(id: Long) { db.execSQL("DELETE FROM chunks WHERE document=?",arrayOf<Any?>(id)); db.execSQL("DELETE FROM documents WHERE id=?",arrayOf<Any?>(id)) }
    @Synchronized fun sources(query: String): List<Source> {
        val q=searchQuery(query); if(q.isBlank()) return emptyList()
        return db.rawQuery("SELECT title,page,text FROM chunks WHERE chunks MATCH ? ORDER BY rank LIMIT 3",arrayOf(q)).use { c -> buildList { while(c.moveToNext()) add(Source(c.getString(0),if(c.isNull(1)) null else c.getInt(1),c.getString(2))) } }
    }
    @Synchronized fun cards(): List<Card> = db.rawQuery("SELECT id,question,answer,due,stage FROM cards ORDER BY due",null).use { c -> buildList { while(c.moveToNext()) add(Card(c.getLong(0),c.getString(1),c.getString(2),c.getLong(3),c.getInt(4))) } }
    @Synchronized fun addCard(q: String, a: String) { require(q.isNotBlank() && a.isNotBlank()); db.execSQL("INSERT INTO cards(question,answer,due,stage) VALUES(?,?,?,0)",arrayOf<Any?>(q,a,System.currentTimeMillis())) }
    @Synchronized fun review(card: Card, correct: Boolean) {
        val (stage,days)=reviewStage(card.stage,correct)
        db.execSQL("UPDATE cards SET stage=?,due=? WHERE id=?",arrayOf<Any?>(stage,System.currentTimeMillis()+days*86400000,card.id))
    }
    @Synchronized fun deleteCard(id: Long) { db.execSQL("DELETE FROM cards WHERE id=?",arrayOf<Any?>(id)) }
    @Synchronized fun export(conversation: Long? = null): String {
        val root=JSONObject().put("format","JARVIS-v1").put("exportedAt",Instant.now().toString())
        val chats=JSONArray()
        for(c in conversations().filter { conversation==null || it.id==conversation }) {
            val arr=JSONArray(); messages(c.id).forEach { arr.put(JSONObject().put("id",it.id).put("role",it.role).put("text",it.text).put("time",it.time)) }
            chats.put(JSONObject().put("id",c.id).put("title",c.title).put("messages",arr))
        }
        root.put("conversations",chats)
        if(conversation==null) {
            root.put("memories",JSONArray(memories().map { JSONObject().put("text",it.text).put("kind",it.kind).put("source",it.source) }))
            root.put("tasks",JSONArray(tasks().map { JSONObject().put("title",it.title).put("local",it.local).put("zone",it.zone).put("repeat",it.repeat).put("done",it.done).put("category",it.category) }))
            root.put("cards",JSONArray(cards().map { JSONObject().put("question",it.question).put("answer",it.answer).put("due",it.due).put("stage",it.stage) }))
            root.put("chunks", db.rawQuery("SELECT title,page,text FROM chunks",null).use { c -> JSONArray().apply { while(c.moveToNext()) put(JSONObject().put("title",c.getString(0)).put("page",if(c.isNull(1)) JSONObject.NULL else c.getInt(1)).put("text",c.getString(2))) } })
        }
        return root.toString(2)
    }
    @Synchronized fun wipe() {
        db.beginTransaction(); try { for(t in listOf("archive","conversations","memories","tasks","chunks","documents","cards","settings")) db.execSQL("DELETE FROM $t"); db.setTransactionSuccessful() } finally { db.endTransaction() }
        db.execSQL("VACUUM")
    }
}
