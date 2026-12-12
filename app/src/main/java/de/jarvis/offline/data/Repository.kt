package de.jarvis.offline.data

import android.content.Context
import android.content.ContentValues
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.Logger
import net.zetetic.database.NoopTarget
import de.jarvis.offline.domain.*
import java.io.InputStream
import java.time.*
import org.json.*

internal enum class TaskSaveStatus { CREATED, ALREADY_PRESENT, REMINDER_ADDED }
internal data class TaskSaveResult(val id: Long, val status: TaskSaveStatus)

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
            check(db.version <= 2) { "Datenbank aus einer neueren App-Version" }
            if (db.version < 2) {
                db.beginTransaction()
                try {
                    if (db.version == 0) {
                        db.execSQL("CREATE TABLE conversations(id INTEGER PRIMARY KEY AUTOINCREMENT,title TEXT NOT NULL)")
                        db.execSQL("CREATE TABLE messages(id INTEGER PRIMARY KEY AUTOINCREMENT,conversation INTEGER NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,role TEXT NOT NULL,text TEXT NOT NULL,time INTEGER NOT NULL)")
                        db.execSQL("CREATE TABLE memories(id INTEGER PRIMARY KEY AUTOINCREMENT,text TEXT NOT NULL,source INTEGER REFERENCES messages(id) ON DELETE SET NULL,kind TEXT NOT NULL)")
                        db.execSQL("CREATE TABLE tasks(id INTEGER PRIMARY KEY AUTOINCREMENT,title TEXT NOT NULL,local TEXT NOT NULL,zone TEXT NOT NULL,repeat TEXT NOT NULL,done INTEGER NOT NULL DEFAULT 0,category TEXT NOT NULL)")
                        db.execSQL("CREATE TABLE settings(name TEXT PRIMARY KEY,value TEXT NOT NULL)")
                        db.execSQL("CREATE TABLE documents(id INTEGER PRIMARY KEY AUTOINCREMENT,title TEXT NOT NULL)")
                        db.execSQL("CREATE VIRTUAL TABLE chunks USING fts5(text,title UNINDEXED,page UNINDEXED,document UNINDEXED,tokenize='unicode61 remove_diacritics 2')")
                        db.execSQL("CREATE VIRTUAL TABLE archive USING fts5(text,mid UNINDEXED,tokenize='unicode61 remove_diacritics 2')")
                        db.execSQL("CREATE TABLE cards(id INTEGER PRIMARY KEY AUTOINCREMENT,question TEXT NOT NULL,answer TEXT NOT NULL,due INTEGER NOT NULL,stage INTEGER NOT NULL)")
                    }
                    db.execSQL("CREATE TABLE calendar_events(title TEXT NOT NULL,start INTEGER NOT NULL,end INTEGER NOT NULL,all_day INTEGER NOT NULL)")
                    db.execSQL("CREATE INDEX calendar_start ON calendar_events(start)")
                    db.version = 2
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
            }
        } catch(e: Exception) {
            db.close()
            throw StorageFailure(stage, e)
        }
    }
    @Synchronized override fun close() { db.close() }
    @Synchronized fun conversations(): List<Conversation> = db.rawQuery("SELECT id,title FROM conversations ORDER BY id DESC", null).use { c -> buildList { while(c.moveToNext()) add(Conversation(c.getLong(0),c.getString(1))) } }
    @Synchronized fun newConversation(title: String = "Neue Unterhaltung"): Long =
        db.insertOrThrow("conversations", null, ContentValues().apply { put("title",title) })
    @Synchronized fun messages(id: Long): List<Message> = db.rawQuery("SELECT id,conversation,role,text,time FROM messages WHERE conversation=? ORDER BY id",arrayOf(id.toString())).use { c -> buildList { while(c.moveToNext()) add(Message(c.getLong(0),c.getLong(1),c.getString(2),c.getString(3),c.getLong(4))) } }
    @Synchronized internal fun recentMessages(id: Long, limit: Int): List<Message> = db.rawQuery(
        "SELECT id,conversation,role,text,time FROM messages WHERE conversation=? ORDER BY id DESC LIMIT ?",
        arrayOf(id.toString(),limit.toString())
    ).use { cursor ->
        buildList {
            while(cursor.moveToNext()) add(Message(cursor.getLong(0),cursor.getLong(1),cursor.getString(2),cursor.getString(3),cursor.getLong(4)))
        }.asReversed()
    }
    @Synchronized fun addMessage(conv: Long, role: String, text: String): Long {
        db.beginTransaction(); try {
            val values = ContentValues().apply {
                put("conversation",conv); put("role",role); put("text",text); put("time",System.currentTimeMillis())
            }
            val id = db.insertOrThrow("messages", null, values)
            db.execSQL("INSERT INTO archive(text,mid) VALUES(?,?)",arrayOf<Any?>(text,id))
            if(role=="user" && db.rawQuery("SELECT 1 FROM messages WHERE conversation=? AND id<>? LIMIT 1", arrayOf(conv.toString(),id.toString())).use { !it.moveToFirst() }) db.execSQL("UPDATE conversations SET title=? WHERE id=?",arrayOf<Any?>(text.take(48),conv))
            db.setTransactionSuccessful(); return id
        } finally { db.endTransaction() }
    }
    @Synchronized fun deleteConversation(id: Long) {
        db.beginTransaction(); try {
            db.execSQL("DELETE FROM archive WHERE mid IN (SELECT id FROM messages WHERE conversation=?)",arrayOf<Any?>(id))
            setPendingTaskTitle(id,false)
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
    @Synchronized internal fun rememberIfNew(text: String, source: Long?, kind: String, topic: String? = null): Boolean {
        val fact = kind.equals("Fakt",true)
        val key = entryKey(if(fact) compactFact(text) else text)
        val topicKey = topic?.let(::entryKey)
        if(memories().any {
            val sameKind = it.kind.equals(kind,true) || (kind.equals("Begriff",true) && it.kind.equals("Begriffe",true))
            sameKind && (entryKey(if(fact) compactFact(it.text) else it.text)==key ||
                (topicKey!=null && entryKey(savedTerm(it.text)?.topic ?: it.text.substringBefore(':'))==topicKey))
        }) return false
        saveMemory(text,source,kind)
        return true
    }

    @Synchronized internal fun saveStudyTerm(entry: StudyEntry, source: Long?): Boolean {
        val existing = memories().firstOrNull {
            it.kind.startsWith("Begriff",true) &&
                entryKey(savedTerm(it.text)?.topic ?: it.text.substringBefore(':'))==entryKey(entry.topic)
        }
        if(existing==null) {
            saveMemory(entry.storageText(),source,"Begriff")
            return true
        }
        val oldEntry = savedTerm(existing.text)
        val updated = when {
            oldEntry==null -> entry
            oldEntry.translation.isNullOrBlank() && !entry.translation.isNullOrBlank() -> oldEntry.copy(translation=entry.translation)
            else -> return false
        }
        saveMemory(updated.storageText(),source,"Begriff",existing.id)
        return true
    }
    @Synchronized internal fun saveCapturedTask(task: CapturedTask, category: String = "Allgemein"): TaskSaveResult {
        val title = task.title.trim()
        require(title.isNotEmpty() && title.length<=200) { "Die Aufgabe braucht einen Titel mit maximal 200 Zeichen." }
        val action = task.reminder
        val key = entryKey(title)
        val matching = tasks().filter { !it.done && entryKey(it.title)==key }
        val same = if(action==null) matching.firstOrNull() else matching.firstOrNull {
            it.local==action.local.toString() && it.zone==action.zone.id && it.repeat==action.repeat
        }
        if(same!=null) return TaskSaveResult(same.id,TaskSaveStatus.ALREADY_PRESENT)
        val undated = matching.singleOrNull { it.local.isBlank() }
        if(action!=null && undated!=null) {
            editTask(undated.id,undated.title,action,undated.category)
            return TaskSaveResult(undated.id,TaskSaveStatus.REMINDER_ADDED)
        }
        return TaskSaveResult(saveTask(title,action,category),TaskSaveStatus.CREATED)
    }

    @Synchronized internal fun pendingTaskTitle(conversationId: Long): Boolean =
        setting("pending.task.title.$conversationId","")=="true"

    @Synchronized internal fun setPendingTaskTitle(conversationId: Long, pending: Boolean) {
        val key = "pending.task.title.$conversationId"
        if(pending) setting(key,"true",true)
        else db.execSQL("DELETE FROM settings WHERE name=?",arrayOf<Any?>(key))
    }
    @Synchronized internal fun addCardIfNew(question: String, answer: String): Boolean {
        if(cards().any { entryKey(it.question)==entryKey(question) }) return false
        addCard(question,answer)
        return true
    }
    @Synchronized fun deleteMemory(id: Long) { db.execSQL("DELETE FROM memories WHERE id=?",arrayOf<Any?>(id)) }
    @Synchronized fun tasks(): List<Task> = db.rawQuery("SELECT id,title,local,zone,repeat,done,category FROM tasks ORDER BY local",null).use { c -> buildList { while(c.moveToNext()) add(Task(c.getLong(0),c.getString(1),c.getString(2),c.getString(3),c.getString(4),c.getInt(5)==1,c.getString(6))) } }
    @Synchronized fun saveTask(title: String, action: ReminderAction?, category: String): Long =
        db.insertOrThrow("tasks", null, ContentValues().apply {
            put("title",title)
            put("local",action?.local?.toString().orEmpty())
            put("zone",action?.zone?.id ?: ZoneId.systemDefault().id)
            put("repeat",action?.repeat ?: "none")
            put("category",category.take(80))
        })
    @Synchronized fun editTask(id: Long, title: String, action: ReminderAction?, category: String) {
        db.beginTransaction()
        try {
            db.execSQL("UPDATE tasks SET title=?,local=?,zone=?,repeat=?,category=?,done=0 WHERE id=?",arrayOf<Any?>(
                title,action?.local?.toString().orEmpty(),action?.zone?.id ?: ZoneId.systemDefault().id,
                action?.repeat ?: "none",category.take(80),id
            ))
            db.execSQL("DELETE FROM settings WHERE name=?",arrayOf<Any?>("fired.$id"))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    @Synchronized fun replaceCalendar(events: List<CalendarEvent>) {
        db.beginTransaction()
        try {
            db.execSQL("DELETE FROM calendar_events")
            db.compileStatement("INSERT INTO calendar_events(title,start,end,all_day) VALUES (?,?,?,?)").use { insert ->
                for (event in events) {
                    insert.bindString(1,event.title)
                    insert.bindLong(2,event.start.toEpochMilli())
                    insert.bindLong(3,event.end.toEpochMilli())
                    insert.bindLong(4,if(event.allDay) 1 else 0)
                    insert.executeInsert()
                }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    @Synchronized fun calendar(range: AgendaRange? = null, zone: ZoneId = ZoneId.systemDefault(), limit: Int = 20_000): List<CalendarEvent> {
        val filter = if(range == null) "" else "WHERE (all_day=0 AND start<? AND end>?) OR (all_day=1 AND start<? AND end>?)"
        val args = range?.let {
            fun millis(date: LocalDate, z: ZoneId) = date.atStartOfDay(z).toInstant().toEpochMilli().toString()
            arrayOf(millis(it.end,zone),millis(it.start,zone),millis(it.end,ZoneOffset.UTC),millis(it.start,ZoneOffset.UTC))
        }
        return db.rawQuery("SELECT title,start,end,all_day FROM calendar_events $filter ORDER BY start LIMIT $limit",args).use { c ->
            buildList {
                while(c.moveToNext()) add(CalendarEvent(c.getString(0),Instant.ofEpochMilli(c.getLong(1)),Instant.ofEpochMilli(c.getLong(2)),c.getInt(3)==1))
            }
        }
    }
    @Synchronized fun taskDone(id: Long) { db.execSQL("UPDATE tasks SET done=1 WHERE id=?",arrayOf<Any?>(id)) }
    @Synchronized fun moveTask(id: Long, local: String) { db.execSQL("UPDATE tasks SET local=? WHERE id=?",arrayOf<Any?>(local,id)) }
    @Synchronized fun deleteTask(id: Long) { db.execSQL("DELETE FROM tasks WHERE id=?",arrayOf<Any?>(id)) }
    @Synchronized fun setting(name: String, default: String): String = db.rawQuery("SELECT value FROM settings WHERE name=?",arrayOf(name)).use { if(it.moveToFirst()) it.getString(0) else default }
    @Synchronized fun setting(name: String, value: String, save: Boolean) { if(save) db.execSQL("INSERT OR REPLACE INTO settings VALUES(?,?)",arrayOf<Any?>(name,value)) }
    @Synchronized fun addDocument(title: String, pages: List<Pair<Int?,String>>) {
        db.beginTransaction(); try {
            val id=db.insertOrThrow("documents",null,ContentValues().apply { put("title",title) })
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
            root.put("calendar",JSONArray(calendar().map { JSONObject().put("title",it.title).put("start",it.start.toString()).put("end",it.end.toString()).put("allDay",it.allDay) }))
            root.put("cards",JSONArray(cards().map { JSONObject().put("question",it.question).put("answer",it.answer).put("due",it.due).put("stage",it.stage) }))
            root.put("chunks", db.rawQuery("SELECT title,page,text,document FROM chunks ORDER BY rowid",null).use { c -> JSONArray().apply { while(c.moveToNext()) put(JSONObject().put("title",c.getString(0)).put("page",if(c.isNull(1)) JSONObject.NULL else c.getInt(1)).put("text",c.getString(2)).put("document",c.getLong(3))) } })
        }
        return root.toString(2)
    }
    @Synchronized fun restoreBackup(input: InputStream, now: Instant = Instant.now()): BackupRestoreResult {
        val backup = readBackup(input)
        val marker = "backup.imported.${backup.fingerprint}"
        if(setting(marker,"").isNotEmpty()) return BackupRestoreResult(alreadyImported=true)

        db.beginTransaction()
        try {
            val messagesByOriginalId = mutableMapOf<Long,Long>()
            for(chat in backup.conversations.asReversed()) {
                val conversation = newConversation(chat.title)
                for(message in chat.messages) {
                    val id = db.insertOrThrow("messages",null,ContentValues().apply {
                        put("conversation",conversation); put("role",message.role); put("text",message.text); put("time",message.time)
                    })
                    messagesByOriginalId[message.id]=id
                    db.execSQL("INSERT INTO archive(text,mid) VALUES(?,?)",arrayOf<Any?>(message.text,id))
                }
            }

            val memoryKeys = memories().map { it.kind to it.text }.toHashSet()
            val memoryCount = backup.memories.asReversed().count { memory ->
                if(!memoryKeys.add(memory.kind to memory.text)) return@count false
                saveMemory(memory.text,memory.source?.let(messagesByOriginalId::get),memory.kind)
                true
            }

            val reminderIds = linkedSetOf<Long>()
            val knownTasks = tasks().map { it.copy(id=0) }.toHashSet()
            val taskCount = backup.tasks.count { task ->
                if(!knownTasks.add(task)) return@count false
                val id = db.insertOrThrow("tasks",null,ContentValues().apply {
                    put("title",task.title); put("local",task.local); put("zone",task.zone); put("repeat",task.repeat)
                    put("done",if(task.done) 1 else 0); put("category",task.category)
                })
                if(!task.done && task.local.isNotBlank()) {
                    val at = LocalDateTime.parse(task.local).atZone(ZoneId.of(task.zone)).toInstant()
                    if(task.repeat=="none" && !at.isAfter(now)) setting("fired.$id",task.local,true)
                    else reminderIds.add(id)
                }
                true
            }

            val knownCards = cards().map { it.question to it.answer }.toHashSet()
            val cardCount = backup.cards.count { card ->
                if(!knownCards.add(card.question to card.answer)) return@count false
                db.execSQL("INSERT INTO cards(question,answer,due,stage) VALUES(?,?,?,?)",arrayOf<Any?>(card.question,card.answer,card.due,card.stage))
                true
            }

            val knownEvents = calendar().toHashSet()
            val eventCount = backup.calendar.count { event ->
                if(!knownEvents.add(event)) return@count false
                db.execSQL("INSERT INTO calendar_events(title,start,end,all_day) VALUES(?,?,?,?)",
                    arrayOf<Any?>(event.title,event.start.toEpochMilli(),event.end.toEpochMilli(),if(event.allDay) 1 else 0))
                true
            }

            // Legacy exports carry only the title. Newer exports include the source document ID.
            val documents = backup.chunks.groupBy { it.document to it.title }
            for((key,chunks) in documents) {
                val title = key.second
                val id = db.insertOrThrow("documents",null,ContentValues().apply { put("title",title) })
                for(chunk in chunks) {
                    db.execSQL("INSERT INTO chunks(text,title,page,document) VALUES(?,?,?,?)",arrayOf<Any?>(chunk.text,title,chunk.page,id))
                }
            }

            setting(marker,"true",true)
            db.setTransactionSuccessful()
            return BackupRestoreResult(backup.conversations.size,memoryCount,taskCount,cardCount,eventCount,documents.size,
                reminderIds=reminderIds)
        } finally { db.endTransaction() }
    }
    @Synchronized fun wipe() {
        db.beginTransaction(); try { for(t in listOf("archive","conversations","memories","tasks","chunks","documents","cards","settings","calendar_events")) db.execSQL("DELETE FROM $t"); db.setTransactionSuccessful() } finally { db.endTransaction() }
        db.execSQL("VACUUM")
    }
}
