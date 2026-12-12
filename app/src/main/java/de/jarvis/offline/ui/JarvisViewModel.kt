package de.jarvis.offline.ui

import android.app.*
import android.content.*
import android.net.Uri
import android.os.BatteryManager
import android.os.PowerManager
import androidx.lifecycle.*
import de.jarvis.offline.*
import de.jarvis.offline.data.*
import de.jarvis.offline.domain.*
import de.jarvis.offline.inference.Engine
import de.jarvis.offline.inference.GenerationEnd
import de.jarvis.offline.reminders.Reminders
import de.jarvis.offline.speech.DeviceSpeech
import de.jarvis.offline.speech.NativeSpeechClient
import de.jarvis.offline.speech.spokenText
import de.jarvis.offline.speech.StreamingSpeech
import de.jarvis.offline.speech.PlaybackInterrupted
import android.os.SystemClock
import kotlinx.coroutines.channels.Channel
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.File
import java.time.*

internal const val TERM_MODE = "Begriffe DE/EN"
private const val DEFAULT_MODE = "Gespräch"
data class UiState(
    val ready: Boolean=false, val initializing: Boolean=true, val startupFailure: String?=null,
    val busy: Boolean=false, val generating: Boolean=false, val canContinue: Boolean=false,
    val preserveDraft: Boolean=false, val status: String="Privaten Speicher öffnen …",
    val conversations: List<Conversation> = emptyList(), val current: Long=0,
    val messages: List<Message> = emptyList(), val memories: List<Memory> = emptyList(), val tasks: List<Task> = emptyList(),
    val documents: List<Pair<Long,String>> = emptyList(), val sources: List<Source> = emptyList(), val cards: List<Card> = emptyList(),
    val searchResults: List<Message> = emptyList(), val draft: String="", val streamed: String="", val mode: String=DEFAULT_MODE,
    val proposedAction: String="", val model: String="", val context: Int=4096, val threads: Int=6, val temperature: Float=0.7f, val maxTokens: Int=512,
    val system: String="", val recording: Boolean=false, val speaking: Boolean=false,
    val voiceConversation: Boolean=false,
    val modelName: String="", val speechLanguage: String="de-DE", val systemVoice: String="",
    val availableVoices: List<String> = emptyList(), val autoSpeak: Boolean=true,
    val useWhisper: Boolean=false, val usePiper: Boolean=false, val quickMode: Boolean=true,
    val calendar: List<CalendarEvent> = emptyList(), val autoSave: Boolean=true, val piperInstalled: Boolean=false,
    val lastFirstText: String="", val audioStatus: String="", val taskNudges: Boolean=true
)
class JarvisViewModel(app: Application): AndroidViewModel(app) {
    private val _state=MutableStateFlow(UiState()); val state=_state.asStateFlow()
    private lateinit var repo: Repository
    private val imports=Imports(app); private val engine=Engine(); private val nativeSpeech=NativeSpeechClient(app)
    private val deviceSpeech = DeviceSpeech(app)
    private var playbackJob: Job? = null
    private var voiceJob: Job? = null
    private val _voiceLevel = MutableStateFlow(0f)
    val voiceLevel = _voiceLevel.asStateFlow()
    private val ctx get()=getApplication<JarvisApp>()
    private val defaultSystem by lazy { ctx.assets.open("system-v1.txt").bufferedReader().use { it.readText() } }
    private var initializationJob: Job? = null
    init { retryStartup() }
    fun retryStartup() {
        if (initializationJob?.isActive == true || state.value.ready) return
        _state.update { it.copy(initializing=true, startupFailure=null, status="Privaten Speicher öffnen …") }
        initializationJob = viewModelScope.launch(Dispatchers.IO) {
        try {
            repo=ctx.repository
            val id=repo.conversations().firstOrNull()?.id ?: repo.newConversation()
            val system=repo.setting("system",defaultSystem)
            _state.update { it.copy(ready=true,initializing=false,current=id,model=repo.setting("model",""),context=repo.setting("context","4096").toIntOrNull()?.coerceIn(1024,8192) ?: 4096,threads=repo.setting("threads","6").toIntOrNull()?.coerceIn(1,8) ?: 6,temperature=repo.setting("temperature","0.7").toFloatOrNull()?.takeIf { value -> value.isFinite() && value in 0f..2f } ?: 0.7f,maxTokens=repo.setting("maxTokens","512").toIntOrNull()?.coerceIn(64,1024) ?: 512,system=system,status="Alles bleibt auf diesem Gerät") }
            _state.update { it.copy(
                modelName=repo.setting("modelName",""),
                quickMode=repo.setting("quickMode","true")=="true",
                autoSave=repo.setting("autoSave","true")=="true",
                taskNudges=repo.setting("taskNudges","true")=="true",
                piperInstalled=repo.setting("tts","").isNotBlank(),
                speechLanguage=repo.setting("speechLanguage","de-DE"),
                systemVoice=repo.setting("systemVoice",""),
                autoSpeak=repo.setting("autoSpeak","true")=="true",
                useWhisper=repo.setting("useWhisper",repo.setting("asr","").isNotBlank().toString())=="true",
                usePiper=repo.setting("usePiper",repo.setting("tts","").isNotBlank().toString())=="true"
            ) }
            if(repo.setting("backfillTerms015","")!="done") {
                backfillTermCards()
                repo.setting("backfillTerms015","done",true)
            }
            refresh()
        } catch(e:Exception) {
            _state.update { it.copy(ready=false, initializing=false, startupFailure=(e as? StorageFailure)?.code ?: "STARTUP", status="Lokaler Speicher ist noch nicht verfügbar") }
            return@launch
        }
        // Reminder scheduling is optional at startup. Its failure must not hide
        // the otherwise usable chat, settings and GGUF import.
        try { Reminders.restore(ctx,repo) }
        catch(_:Exception) { notice("App bereit. Erinnerungsberechtigungen bitte unter Aufgaben prüfen.") }
        }
    }
    private fun backfillTermCards(): Int = repo.memories()
        .filter { it.kind.startsWith("Begriff",true) }
        .mapNotNull { savedTerm(it.text) }
        .count { repo.addCardIfNew("Was bedeutet ${it.topic}?",it.explanation) }

    private fun refresh() {
        val current = state.value.current
        val now = ZonedDateTime.now()
        val conversations = repo.conversations()
        val messages = repo.messages(current)
        val memories = repo.memories()
        val tasks = repo.tasks()
        val documents = repo.documents()
        val cards = repo.cards()
        val calendar = repo.calendar(AgendaRange(now.toLocalDate(),now.toLocalDate().plusDays(30)),now.zone,20)
        _state.update { it.copy(conversations=conversations,messages=messages,memories=memories,tasks=tasks,
            documents=documents,cards=cards,calendar=calendar) }
    }
    private fun work(block: suspend ()->Unit) {
        if(!_state.value.ready || _state.value.busy) return
        _state.update { it.copy(busy=true) }
        viewModelScope.launch(Dispatchers.IO) {
            try { block() } catch(c: CancellationException) { throw c }
            catch(e: Exception) { _state.update { it.copy(status=e.message ?: "Vorgang fehlgeschlagen") } }
            catch(_: OutOfMemoryError) { _state.update { it.copy(status="Zu wenig Arbeitsspeicher. Kleineres Modell oder weniger Kontext verwenden.") } }
            finally {
                try { refresh() }
                finally { _state.update { it.copy(busy=false,recording=false) } }
            }
        }
    }
    fun draft(text: String) { _state.update { it.copy(draft=text) } }
    fun mode(mode: String) { _state.update { it.copy(mode=mode) } }
    fun notice(text: String) { _state.update { it.copy(status=text) } }
    fun newChat() = work { val id=repo.newConversation(); _state.update { it.copy(current=id,streamed="",sources=emptyList(),canContinue=false) } }
    fun selectChat(id: Long) = work { _state.update { it.copy(current=id,streamed="",sources=emptyList(),canContinue=false) } }
    fun deleteChat(id: Long) = work {
        repo.deleteConversation(id)
        if(state.value.current==id) _state.update { it.copy(current=repo.conversations().firstOrNull()?.id ?: repo.newConversation(),streamed="",sources=emptyList(),canContinue=false) }
    }
    private fun saveUserMessage(s: UiState): Long {
        val text = s.draft.trim()
        val last = repo.messages(s.current).lastOrNull()
        return if(last?.role=="user" && last.text==text) last.id else repo.addMessage(s.current,"user",text)
    }

    private fun taskAside(s: UiState, now: ZonedDateTime, excluding: Set<Long> = emptySet()): String? {
        if(!s.taskNudges || repo.setting("taskNudgeDay","")==now.toLocalDate().toString()) return null
        val task=asideTask(repo.tasks(),now,excluding) ?: return null
        repo.setting("taskNudgeDay",now.toLocalDate().toString(),true)
        return "Nebenbei, auf deiner Liste steht noch „${task.title}“."
    }

    private fun withAside(reply: String, aside: String?): String =
        if(aside==null) reply else "$reply\n\n$aside"

    private suspend fun finishLocalReply(s: UiState, reply: String, allowAside: Boolean = true) {
        val full=withAside(reply,if(allowAside) taskAside(s,ZonedDateTime.now()) else null)
        repo.addMessage(s.current,"assistant",full)
        _state.update { it.copy(draft=if(s.preserveDraft) it.draft else "",sources=emptyList(),status="Auf dem Gerät verarbeitet") }
        if(s.autoSpeak) withContext(Dispatchers.Main.immediate) { startPlayback(full,s) }
    }

    private suspend fun localReply(s: UiState, reply: String, allowAside: Boolean = true) {
        saveUserMessage(s)
        finishLocalReply(s,reply,allowAside)
    }

    private fun scheduleSavedTask(id: Long): Boolean =
        runCatching { Reminders.schedule(ctx,repo.tasks().first { it.id==id }) }.isSuccess

    private suspend fun captureTask(s: UiState, task: CapturedTask) {
        saveUserMessage(s)
        val title = taskTitle(task.title)
        val id = repo.saveTaskIfNew(title,task.reminder)
        val reply = when {
            id == null -> "Die Aufgabe steht bereits in deiner Liste."
            task.reminder == null -> "Ich habe „$title“ auf deine Aufgabenliste gesetzt."
            scheduleSavedTask(id) -> {
                val at=deviceDate(task.reminder.local.atZone(task.reminder.zone))
                if(ctx.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled()==false)
                    "Erinnerung gespeichert für $at. Erlaube unter Aufgaben die Android-Benachrichtigungen."
                else "Ich erinnere dich am $at an „$title“."
            }
            else -> "„$title“ steht auf deiner Aufgabenliste. Die Benachrichtigung konnte noch nicht geplant werden."
        }
        finishLocalReply(s,reply,allowAside=false)
    }

    fun send() = submit(state.value.draft)

    fun sendVoice(text: String) = submit(text,preserveDraft=true,voice=true)

    fun continueReply() {
        if(state.value.canContinue) submit(
            "Fahre bei deiner letzten Antwort direkt an der Abbruchstelle fort.",preserveDraft=true
        )
    }

    private fun submit(text: String, preserveDraft: Boolean = false, voice: Boolean = false) {
        val current=state.value
        if(text.isBlank() || !current.ready || current.busy) return
        val s=current.copy(draft=text,preserveDraft=preserveDraft,autoSpeak=current.autoSpeak || voice)
        stopPlayback()
        _state.update { it.copy(canContinue=false) }
        val requestedAt=SystemClock.elapsedRealtime()
        val now=ZonedDateTime.now()
        val input=text.trim()
        try {
            val proposal=germanReminder(input,now)
            if(proposal!=null && !s.autoSave && !voice) {
                _state.update { it.copy(proposedAction=proposal.json(),status="Erinnerung zum Speichern bereit") }
                return
            }
            memoryCommand(input)?.let { command ->
                work {
                    val fact=if(command.kind=="Begriff") command.text else compactFact(command.text)
                    val added=repo.rememberIfNew(fact,saveUserMessage(s),command.kind)
                    finishLocalReply(s,if(added) "Gemerkt: $fact" else "Der Eintrag ist bereits im Gedächtnis.")
                }
                return
            }
            val task=if(proposal!=null) CapturedTask(proposal.title,proposal)
                else if(s.autoSave) assistantTask(input,now) ?: naturalTask(input,now)
                else taskCommand(input)?.let { CapturedTask(it) }
            if(task!=null) {
                work { captureTask(s,task) }
                return
            }
            if(isProfileQuery(input)) {
                work {
                    val facts=repo.memories().filterNot { it.kind.startsWith("Begriff",true) }.take(12)
                    localReply(s,if(facts.isEmpty()) "Im Gedächtnis stehen bislang keine persönlichen Angaben."
                        else "Das habe ich mir gemerkt:\n"+facts.joinToString("\n") { "- ${compactFact(it.text)}" })
                }
                return
            }
            val recall=memoryReply(input,s.memories)
            if(recall!=null) {
                work { localReply(s,recall) }
                return
            }
            if(asksDeviceTime(input)) {
                work { localReply(s,"Heute ist ${deviceDate(now)}.") }
                return
            }
            if(isOpenTasksQuery(input)) {
                work {
                    val tasks=prioritizedTasks(repo.tasks()).take(10)
                    val body=tasks.joinToString("\n") {
                        val time=taskTime(it)?.withZoneSameInstant(now.zone)?.let(::deviceDate)
                        "- ${it.title}${if(time==null) "" else " · $time"}"
                    }
                    localReply(s,if(body.isEmpty()) "Deine Aufgabenliste ist leer." else "Das steht noch an:\n$body",allowAside=false)
                }
                return
            }
            agendaRange(input,now.toLocalDate())?.let { range ->
                work {
                    val events=repo.calendar(range,now.zone,21)
                    val entries=events.take(20).joinToString("\n") { it.label(now.zone) }
                    val rest=if(events.size>20) "\nWeitere Termine in diesem Zeitraum." else ""
                    val today=now.toLocalDate()
                    val includesToday=today>=range.start && today<range.end
                    val due=prioritizedTasks(repo.tasks()).filter { task ->
                        val day=taskTime(task)?.withZoneSameInstant(now.zone)?.toLocalDate()
                        if(day==null) includesToday && task.local.isBlank()
                        else day>=range.start && day<range.end
                    }.take(5)
                    val calendarText=if(events.isEmpty()) "Im importierten Kalender stehen keine Termine."
                        else entries+rest
                    val taskText=if(due.isEmpty()) "" else "\n\nOffene Aufgaben:\n"+due.joinToString("\n") { "- ${it.title}" }
                    localReply(s,"${range.title()}\n$calendarText$taskText",allowAside=false)
                }
                return
            }
        } catch(e: Exception) { notice(e.message ?: "Bitte Datum und Uhrzeit prüfen"); return }

        val facts=if(s.autoSave) personalFacts(input).map(::compactFact).distinct() else emptyList()
        if(facts.isNotEmpty() && '?' !in input) {
            work {
                val source=saveUserMessage(s)
                val count=facts.count { repo.rememberIfNew(it,source,"Fakt") }
                finishLocalReply(s,if(count==0) "Das steht bereits im Gedächtnis." else "Gemerkt: ${facts.joinToString(", ")}.")
            }
            return
        }
        val topic=if(s.autoSave) studyTopic(input,s.mode==TERM_MODE) else null
        engine.stopped=false
        work {
            require(File(s.model).isFile) { "Importiere zuerst ein GGUF-Modell in den Einstellungen." }
            val battery=ctx.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            check((battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,0) ?: 0)<450) { "Das Gerät ist warm. Bitte vor der Inferenz abkühlen lassen." }
            val source=saveUserMessage(s)
            val addedFacts=facts.count { repo.rememberIfNew(it,source,"Fakt") }
            _state.update { it.copy(draft=if(s.preserveDraft) it.draft else "",streamed="",status="Modell arbeitet lokal …") }
            refresh()
            val sources=if(s.mode==TERM_MODE) emptyList() else repo.sources(input).take(if(s.quickMode) 1 else 3)
            _state.update { it.copy(sources=sources) }
            val memories=relevantMemories(input,repo.memories(),if(s.quickMode) 3 else 8)
                .joinToString("\n") { compactFact(it.text) }.take(if(s.quickMode) 700 else 1800)
            val mode=when(s.mode) {
                TERM_MODE -> "Erkläre Lernbegriffe kurz auf Deutsch und Englisch und gib ein Beispiel."
                "Lernen" -> "Hilf beim Lernen mit Beispielen und sinnvollen Rückfragen."
                "Coach" -> "Prüfe Annahmen und Argumente. Biete konkrete Alternativen."
                "Gewohnheiten" -> "Hilf bei Tagesstruktur, Schlafroutine und Lernpausen."
                else -> ""
            }
            val instructions=if(s.autoSave) "\n$captureInstruction" else ""
            val askTerm=if(topic==null) "" else "\nErkläre den Begriff direkt und nenne seine wichtigste Bedeutung zuerst."
            val time=ZonedDateTime.now()
            val tasks=prioritizedTasks(repo.tasks()).take(if(s.quickMode) 2 else 4).joinToString("\n") {
                val whenText=taskTime(it)?.withZoneSameInstant(time.zone)?.let(::deviceDate)
                it.title + if(whenText==null) "" else " · $whenText"
            }
            val calendarMatches=if(Regex("""(?i)\b(wann|termin|kalender)\b""").containsMatchIn(input)) {
                val words=Regex("""[\p{L}]{4,}""").findAll(input.lowercase()).map { it.value }.toList()
                repo.calendar(AgendaRange(time.toLocalDate(),time.toLocalDate().plusMonths(6)),time.zone)
                    .filter { event -> words.any { it in event.title.lowercase() } }
                    .take(5).joinToString("\n") { it.label(time.zone) }
            } else ""
            val data=buildList {
                add("Gerätezeit: ${deviceDate(time)} (${time.zone.id}, ${time.toLocalDate()})")
                if(memories.isNotBlank()) add("Gespeichertes Gedächtnis:\n$memories")
                if(tasks.isNotBlank()) add("Offene Aufgaben:\n$tasks")
                if(calendarMatches.isNotBlank()) add("Passende Kalendertermine:\n$calendarMatches")
                if(sources.isNotEmpty()) add("Dokumentauszüge:\n"+sources.joinToString("\n") { it.citation+" "+it.text.take(650) })
            }.joinToString("\n")
            val basePrompt="${s.system}\n$mode$askTerm\nLokale App-Daten für die Antwort:\n$data"
            val prompt=basePrompt+instructions
            val power=ctx.getSystemService(PowerManager::class.java)
            val queue=if(s.autoSpeak) Channel<String>(Channel.UNLIMITED) else null
            val speechParser=StreamingSpeech()
            val playback=queue?.let { withContext(Dispatchers.Main.immediate) { startPlayback(it,s) } }
            var warm=false
            var measured=false
            var promptAt=requestedAt
            _state.update { it.copy(generating=true) }
            suspend fun generateReply(system: String, extraTokens: Int) =
                engine.generate(s.model,s.context,if(power.isPowerSaveMode) 2 else s.threads,s.temperature,
                    minOf(s.maxTokens+extraTokens,1024),system,repo.messages(s.current),
                    historyLimit=if(s.quickMode) 6 else 24,onPreparing={ cold ->
                        warm=!cold
                        notice(if(cold) "Modell und Kontext werden geladen …" else "Eingabe wird verarbeitet …")
                    },onPrompt={
                        promptAt=SystemClock.elapsedRealtime()
                        notice("Eingabe wird verarbeitet …")
                    }) { text ->
                    val visible=visibleReply(text)
                    if(!measured && visible.isNotBlank()) {
                        measured=true
                        val seconds=(SystemClock.elapsedRealtime()-requestedAt)/1000.0
                        val label=if(warm) String.format(Locale.GERMANY,"%.1f s bis zum ersten Text · Modell geladen",seconds)
                        else String.format(Locale.GERMANY,"%.1f s bis zum ersten Text · %.1f s bis Modell bereit",
                            seconds,(promptAt-requestedAt)/1000.0)
                        _state.update { it.copy(lastFirstText=label) }
                    }
                    _state.update { it.copy(streamed=visible,status="Lokal generiert …") }
                    if(queue!=null) speechParser.pieces(visible).forEach { queue.trySend(it) }
                }
            val outcome=try {
                val first=generateReply(prompt,if(s.autoSave) 96 else 0)
                if(s.autoSave && first.end!=GenerationEnd.CANCELLED && first.text.isNotBlank() &&
                    visibleReply(first.text).isBlank()) {
                    notice("Antwort wird ohne Ablagehinweise neu formuliert …")
                    generateReply(basePrompt,0)
                } else first
            } catch(e: Exception) {
                queue?.cancel()
                playback?.cancel()
                _state.update { it.copy(draft=if(s.preserveDraft) it.draft else s.draft,streamed="") }
                throw e
            } finally { _state.update { it.copy(generating=false) } }
            val completion=outcome.end
            val response=visibleReply(outcome.text).trimEnd()
            val saved=linkedSetOf<String>()
            val newTasks=mutableSetOf<Long>()
            if(addedFacts>0) saved+="Gedächtnis"
            try {
                val usable=completion==GenerationEnd.COMPLETED || completion==GenerationEnd.LIMIT_REACHED
                val capture=if(s.autoSave && usable && response.isNotBlank()) captureReply(outcome.text,input,response,topic,now) else null
                if(capture!=null) {
                    for(task in capture.tasks) {
                        val id=repo.saveTaskIfNew(task.title,task.reminder) ?: continue
                        newTasks+=id
                        saved+="Aufgabe"
                        if(task.reminder!=null) scheduleSavedTask(id)
                    }
                }
                val aside=if(completion==GenerationEnd.COMPLETED && response.isNotBlank())
                    taskAside(s,now,newTasks) else null
                val full=withAside(response,aside)
                val assistantId=if(full.isNotBlank()) repo.addMessage(s.current,"assistant",full) else null
                if(capture!=null && assistantId!=null) {
                    if(capture.facts.count { repo.rememberIfNew(compactFact(it),source,"Fakt") }>0) saved+="Gedächtnis"
                    if(capture.terms.count { repo.rememberIfNew("${it.topic}: ${it.explanation}",assistantId,"Begriff",it.topic) }>0) saved+="Begriff"
                    if(capture.cards.count { repo.addCardIfNew(it.question,it.answer) }>0) saved+="Lernkarte"
                }
                if(queue!=null && completion!=GenerationEnd.CANCELLED) {
                    speechParser.pieces(response,complete=true).forEach { queue.trySend(it) }
                    aside?.let { queue.trySend(it) }
                }
                val status=when(completion) {
                    GenerationEnd.CANCELLED -> "Generierung gestoppt"
                    GenerationEnd.LIMIT_REACHED -> if(response.isBlank()) "Antwortlimit ohne Antworttext erreicht" else "Antwortlimit erreicht · Fortsetzen möglich"
                    GenerationEnd.REPETITION -> if(response.isBlank()) "Wiederholung ohne brauchbaren Antworttext erkannt" else "Wiederholung erkannt · bisherige Antwort bleibt im Chat"
                    GenerationEnd.COMPLETED -> if(response.isBlank()) "Das Modell hat keinen Antworttext geliefert."
                        else if(saved.isNotEmpty()) "Gespeichert · ${saved.joinToString(" und ")}" else "Lokal generiert"
                }
                _state.update { it.copy(streamed="",status=status,canContinue=completion==GenerationEnd.LIMIT_REACHED && response.isNotBlank()) }
            } finally { queue?.close() }
        }
    }
    fun dismissAction() { _state.update { it.copy(proposedAction="") } }
    fun cancel() {
        voiceJob?.cancel()
        stopPlayback()
        engine.cancel()
        nativeSpeech.cancelRecording()
        _voiceLevel.value = 0f
        _state.update { it.copy(voiceConversation=false,recording=false,speaking=false,status=if(it.busy) "Abgebrochen" else it.status) }
    }
    fun releaseModel() = work { engine.unload(); notice("Modell aus dem Arbeitsspeicher entladen") }
    fun background() { cancel(); if(state.value.ready) viewModelScope.launch(Dispatchers.IO) { engine.unload() } }
    fun importModel(uri: Uri) = work {
        engine.unload()
        val previous=state.value.model
        val path=imports.model(uri) { progress -> notice(progress) }
        val name = imports.name(uri)
        repo.setting("model",path,true); repo.setting("modelName",name,true)
        _state.update { it.copy(model=path,modelName=name,status="GGUF importiert. Beim ersten Senden wird das Modell geladen.") }
        if(previous!=path && previous.isNotBlank()) File(previous).takeIf { it.parentFile==File(ctx.noBackupFilesDir,"models") }?.delete()
    }
    fun importDocument(uri: Uri) = work { notice(imports.document(uri,repo)) }
    fun importCalendar(uri: Uri) = work {
        withContext(Dispatchers.Main.immediate) { stopPlayback()?.join() }
        engine.unload()
        val calendar = imports.calendar(uri,ZonedDateTime.now())
        require(calendar.events.isNotEmpty()) { "Die Datei enthält keine Termine im unterstützten Format oder Zeitraum." }
        repo.replaceCalendar(calendar.events)
        notice("${calendar.events.size} Kalendertermine importiert" +
            if(calendar.skipped > 0) " · ${calendar.skipped} nicht unterstützt" else "")
    }
    fun importSpeech(uri: Uri, kind: String) = work {
        withContext(Dispatchers.Main.immediate) { stopPlayback()?.join() }
        val old=repo.setting(kind,"")
        val path=imports.speechPackage(uri,kind)
        repo.setting(kind,path,true)
        if(old.isNotBlank()) File(old).takeIf { it.parentFile==File(ctx.noBackupFilesDir,"speech") }?.deleteRecursively()
        repo.setting(if(kind=="tts") "usePiper" else "useWhisper","true",true)
        _state.update { it.copy(
            useWhisper=it.useWhisper || kind=="asr",
            usePiper=it.usePiper || kind=="tts",
            piperInstalled=it.piperInstalled || kind=="tts",
            status="Lokales Sprachpaket importiert"
        ) }
    }
    fun record() {
        val s = state.value
        if (s.recording) {
            finishVoiceInput()
            return
        }
        if (!s.ready || s.busy || s.voiceConversation) return
        val playback = stopPlayback()
        _state.update { it.copy(recording=true,status="Sprich jetzt · zum Beenden erneut tippen") }
        work {
            playback?.join()
            val text = recognizeUtterance(s, handsFree = false)
            _state.update { it.copy(draft=appendDictation(it.draft,text),
                status=if(text.isBlank()) "Keine Sprache erkannt." else "Diktat im Eingabefeld") }
        }
    }

    fun finishVoiceInput() {
        if (!state.value.recording) return
        nativeSpeech.finishRecording()
        _voiceLevel.value = 0f
        _state.update { it.copy(recording=false,status="Sprache lokal erkennen …") }
    }

    fun endVoiceConversation() {
        if (state.value.voiceConversation) cancel()
    }

    fun startVoiceConversation() {
        val s = state.value
        if (!s.ready || s.busy || s.voiceConversation || voiceJob?.isActive == true) return
        val previousPlayback = stopPlayback()
        _state.update { it.copy(voiceConversation=true) }
        voiceJob = viewModelScope.launch {
            try {
                previousPlayback?.join()
                var silentTurns = 0
                while (isActive) {
                    val current = state.first { !it.busy && !it.speaking && it.proposedAction.isBlank() }
                    _state.update { it.copy(busy=true,recording=true,status="Ich höre zu …") }
                    val input = try {
                        withContext(Dispatchers.IO) { recognizeUtterance(current, handsFree = true) }.trim()
                    } finally {
                        _voiceLevel.value = 0f
                        _state.update { it.copy(busy=false,recording=false) }
                    }
                    if (input.isBlank()) {
                        if (++silentTurns == 2) {
                            _state.update { it.copy(status="Ich habe nichts verstanden. Tippe auf die Wellen, um neu zu starten.") }
                            break
                        }
                        delay(300L)
                        continue
                    }
                    silentTurns = 0
                    val lastReply = state.value.messages.lastOrNull { it.role=="assistant" }?.id
                    sendVoice(input)
                    val replied = state.first { !it.busy && it.proposedAction.isBlank() }.messages
                        .lastOrNull { it.role=="assistant" }?.id != lastReply
                    playbackJob?.join()
                    if (!replied) break
                    delay(200L)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(status=e.message ?: "Sprachgespräch fehlgeschlagen.") }
            } catch (_: OutOfMemoryError) {
                _state.update { it.copy(status="Zu wenig Arbeitsspeicher für die Spracherkennung.") }
            } finally {
                _voiceLevel.value = 0f
                _state.update { it.copy(voiceConversation=false) }
            }
        }
    }

    private suspend fun recognizeUtterance(s: UiState, handsFree: Boolean): String {
        val level: (Float) -> Unit = { value -> if (state.value.recording) _voiceLevel.value = value }
        if (!s.useWhisper) return nativeSpeech.recognizeOnAndroid(s.speechLanguage, level) { state.value.recording }

        val memory = ActivityManager.MemoryInfo()
        ctx.getSystemService(ActivityManager::class.java)?.getMemoryInfo(memory)
        if (memory.lowMemory) engine.unload()
        return try {
            nativeSpeech.recognize(repo.setting("asr",""),s.speechLanguage.substringBefore('-'),handsFree,level) {
                state.value.recording
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            repo.setting("useWhisper","false",true)
            _state.update { it.copy(useWhisper=false) }
            error("${e.message ?: "Whisper fehlgeschlagen"} Die nächste Aufnahme nutzt Android-Erkennung.")
        }
    }

    fun speak(text: String) {
        if (state.value.ready && !state.value.recording) startPlayback(text,state.value)
    }

    private fun stopPlayback(): Job? {
        val previous = playbackJob
        previous?.cancel()
        _state.update { it.copy(speaking=false) }
        return previous
    }

    private fun startPlayback(text: String, s: UiState) {
        val queue=Channel<String>(Channel.UNLIMITED)
        val parts=StreamingSpeech().pieces(text,complete=true)
        if(parts.isEmpty()) {
            val prose=spokenText(text)
            if(prose.isBlank()) return
            queue.trySend(prose.take(8000))
        } else parts.forEach { queue.trySend(it) }
        queue.close()
        startPlayback(queue,s)
    }

    private fun startPlayback(parts: Channel<String>, s: UiState): Job {
        val previous=stopPlayback()
        val job=viewModelScope.launch {
            previous?.join()
            _state.update { it.copy(speaking=true,audioStatus="") }
            try {
                val root=if(s.usePiper) withContext(Dispatchers.IO) { repo.setting("tts","") } else null
                try { nativeSpeech.play(parts,root,s.speechLanguage,s.systemVoice) }
                catch(e: PlaybackInterrupted) {
                    if(root==null) throw e
                    _state.update { it.copy(audioStatus="Piper: ${e.message} Android-Stimme übernimmt diese Antwort.") }
                    nativeSpeech.play(parts,null,s.speechLanguage,s.systemVoice,e.unplayed)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: OutOfMemoryError) {
                _state.update { it.copy(audioStatus="Zu wenig Arbeitsspeicher für die Sprachausgabe.") }
            } catch(e: Exception) {
                _state.update { it.copy(audioStatus=e.message ?: "Vorlesen fehlgeschlagen.") }
            } finally {
                parts.cancel()
                _state.update { it.copy(speaking=false) }
            }
        }
        playbackJob=job
        return job
    }

    fun useAndroidRecognition() = work {
        repo.setting("useWhisper","false",true)
        _state.update { it.copy(useWhisper=false) }
    }

    fun speechLanguage(language: String) = work {
        repo.setting("speechLanguage",language,true)
        repo.setting("systemVoice","",true)
        _state.update { it.copy(speechLanguage=language,systemVoice="",availableVoices=emptyList()) }
    }

    fun findVoices() = work {
        val voices = deviceSpeech.voices(state.value.speechLanguage)
        _state.update { it.copy(availableVoices=voices,status=if(voices.isEmpty())
            "Keine Offline-Stimme für diese Sprache installiert." else "Offline-Stimmen geladen") }
    }

    fun systemVoice(voice: String) = work {
        repo.setting("systemVoice",voice,true)
        repo.setting("usePiper","false",true)
        _state.update { it.copy(systemVoice=voice,usePiper=false) }
    }

    fun useImportedPiper() = work {
        require(File(repo.setting("tts","")).isDirectory) { "Importiere zuerst ein Piper-Sprachpaket." }
        repo.setting("usePiper","true",true)
        _state.update { it.copy(usePiper=true) }
    }

    fun autoSave(enabled: Boolean) = work {
        repo.setting("autoSave",enabled.toString(),true)
        _state.update { it.copy(autoSave=enabled) }
    }

    fun autoSpeak(enabled: Boolean) = work {
        repo.setting("autoSpeak",enabled.toString(),true)
        _state.update { it.copy(autoSpeak=enabled) }
    }
    fun saveMemory(text: String, kind: String, source: Long?=null, id: Long?=null) = work { repo.saveMemory(text,source,kind,id); notice("Gedächtniseintrag gespeichert · Änderungen ersetzen den bisherigen Eintrag") }
    fun deleteMemory(id: Long) = work { repo.deleteMemory(id) }
    fun addTask(title: String, action: ReminderAction?, category: String, existing: Long? = null) = work {
        val validatedTitle = taskTitle(title)
        require(action == null || action.instant().isAfter(Instant.now())) { "Die Uhrzeit liegt in der Vergangenheit." }
        val id = if(existing==null) repo.saveTask(validatedTitle,action,category) else {
            repo.editTask(existing,validatedTitle,action,category)
            Reminders.cancel(ctx,existing)
            existing
        }
        try {
            if(action != null) Reminders.schedule(ctx,repo.tasks().first { it.id==id })
            notice(if(action==null) "Aufgabe gespeichert" else if(Reminders.exact(ctx)) "Erinnerung gespeichert"
                else "Erinnerung gespeichert · ohne exakte Alarme kann sie verspätet erscheinen")
        } catch (_: Exception) {
            notice("Aufgabe gespeichert · Benachrichtigung konnte noch nicht geplant werden")
        }
    }
    private fun taskTitle(title: String): String = title.trim().also {
        require(it.isNotBlank() && it.length <= 200) { "Die Aufgabe braucht einen Titel mit maximal 200 Zeichen." }
    }
    fun taskDone(id: Long) = work { repo.taskDone(id); Reminders.cancel(ctx,id) }
    fun deleteTask(id: Long) = work { Reminders.cancel(ctx,id); repo.deleteTask(id) }
    fun deleteDocument(id: Long) = work { repo.deleteDocument(id) }
    fun search(text: String) = work { _state.update { it.copy(sources=repo.sources(text),searchResults=repo.searchArchive(text)) } }
    fun quickMode(enabled: Boolean) = work {
        repo.setting("quickMode",enabled.toString(),true)
        _state.update { it.copy(quickMode=enabled) }
    }
    fun saveSettings(context: Int, threads: Int, temp: Float, tokens: Int, system: String) = work {
        require(context in 1024..8192 && threads in 1..8 && temp in 0f..2f && tokens in 64..1024 && system.length in 1..8000) { "Ungültige Einstellungen" }
        engine.unload()
        for((k,v) in mapOf("context" to context.toString(),"threads" to threads.toString(),"temperature" to temp.toString(),"maxTokens" to tokens.toString(),"system" to system)) repo.setting(k,v,true)
        _state.update { it.copy(context=context,threads=threads,temperature=temp,maxTokens=tokens,system=system,status="Einstellungen gespeichert") }
    }
    fun taskNudges(enabled: Boolean) = work {
        repo.setting("taskNudges",enabled.toString(),true)
        _state.update { it.copy(taskNudges=enabled) }
    }

    fun restoreBackup(uri: Uri) = work {
        withContext(Dispatchers.Main.immediate) { stopPlayback()?.join() }
        engine.unload()
        val restored=ctx.contentResolver.openInputStream(uri)?.use { repo.restoreBackup(it) }
            ?: error("Die Sicherungsdatei konnte nicht geöffnet werden.")
        if(restored.alreadyImported) {
            notice("Diese Sicherung wurde bereits übernommen.")
        } else {
            restored.reminderIds.forEach(::scheduleSavedTask)
            val newCards=if(state.value.autoSave) backfillTermCards() else 0
            val chat=repo.conversations().firstOrNull()
            if(chat!=null) _state.update { it.copy(current=chat.id) }
            notice("Übernommen · ${restored.memories} Gedächtniseinträge · ${restored.tasks} Aufgaben · ${restored.cards+newCards} Karten")
        }
    }

    fun export(uri: Uri, conversation: Long?) = work { ctx.contentResolver.openOutputStream(uri,"wt")!!.bufferedWriter().use { it.write(repo.export(conversation)) }; notice("Unverschlüsselter Export am gewählten Ort gespeichert") }
    fun addCard(q: String,a: String) = work { repo.addCard(q,a) }
    fun review(card: Card,correct: Boolean) = work { repo.review(card,correct) }
    fun deleteCard(id: Long) = work { repo.deleteCard(id) }
    fun wipe() = work {
        withContext(Dispatchers.Main.immediate) { stopPlayback()?.join() }
        engine.unload(); repo.tasks().forEach { Reminders.cancel(ctx,it.id) }; repo.wipe()
        File(ctx.noBackupFilesDir,"models").deleteRecursively(); File(ctx.noBackupFilesDir,"speech").deleteRecursively()
        val id=repo.newConversation(); _state.update { UiState(ready=true,busy=true,current=id,system=defaultSystem,status="Lokale App-Inhalte und Modelle gelöscht") }
    }
    override fun onCleared() { cancel(); CoroutineScope(Dispatchers.IO).launch { engine.unload() } }
}
