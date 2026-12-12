package de.jarvis.offline.ui

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.PowerManager
import androidx.lifecycle.*
import de.jarvis.offline.*
import de.jarvis.offline.data.*
import de.jarvis.offline.domain.*
import de.jarvis.offline.inference.Engine
import de.jarvis.offline.inference.GenerationEnd
import de.jarvis.offline.inference.GenerationResult
import de.jarvis.offline.inference.ModelLoadStats
import de.jarvis.offline.inference.PromptStats
import de.jarvis.offline.reminders.Reminders
import de.jarvis.offline.speech.DeviceSpeech
import de.jarvis.offline.speech.NativeSpeechClient
import de.jarvis.offline.speech.spokenText
import de.jarvis.offline.speech.StreamingSpeech
import de.jarvis.offline.speech.PlaybackInterrupted
import de.jarvis.offline.speech.wakeRequest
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
private const val DEFAULT_CONTEXT = 2048
private const val DEFAULT_THREADS = 4
private const val DEFAULT_MAX_TOKENS = 256
data class UiState(
    val ready: Boolean=false, val initializing: Boolean=true, val startupFailure: String?=null,
    val busy: Boolean=false, val generating: Boolean=false, val canContinue: Boolean=false,
    val preserveDraft: Boolean=false, val status: String="Privaten Speicher öffnen …",
    val conversations: List<Conversation> = emptyList(), val current: Long=0,
    val messages: List<Message> = emptyList(), val memories: List<Memory> = emptyList(), val tasks: List<Task> = emptyList(),
    val documents: List<Pair<Long,String>> = emptyList(), val sources: List<Source> = emptyList(), val cards: List<Card> = emptyList(),
    val searchResults: List<Message> = emptyList(), val draft: String="", val streamed: String="", val mode: String=DEFAULT_MODE,
    val awaitingTaskTitle: Boolean=false, val model: String="", val context: Int=DEFAULT_CONTEXT, val threads: Int=DEFAULT_THREADS, val temperature: Float=0.7f, val maxTokens: Int=DEFAULT_MAX_TOKENS,
    val system: String="", val recording: Boolean=false, val speaking: Boolean=false,
    val voiceConversation: Boolean=false,
    val wakeEnabled: Boolean=false, val wakeListening: Boolean=false,
    val modelName: String="", val speechLanguage: String="de-DE", val systemVoice: String="",
    val availableVoices: List<String> = emptyList(), val autoSpeak: Boolean=true,
    val useWhisper: Boolean=false, val usePiper: Boolean=false, val quickMode: Boolean=true, val chatContext: Boolean=false,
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
    private var backgroundModelRelease: Job? = null
    private var voiceSendRequested = false
    private val _voiceLevel = MutableStateFlow(0f)
    val voiceLevel = _voiceLevel.asStateFlow()
    private val _voiceTranscript = MutableStateFlow("")
    val voiceTranscript = _voiceTranscript.asStateFlow()
    private val wakeChatVisible = MutableStateFlow(false)
    private val wakePreference get() = ctx.getSharedPreferences("speech", Context.MODE_PRIVATE)
    private val ctx get()=getApplication<JarvisApp>()
    private val defaultSystem by lazy { ctx.assets.open("system-v1.txt").bufferedReader().use { it.readText() } }
    private var initializationJob: Job? = null
    init {
        retryStartup()
        viewModelScope.launch {
            combine(state, wakeChatVisible) { current, visible ->
                current.speechLanguage.takeIf { visible && canListenForWake(current) }
            }.distinctUntilChanged().collectLatest { language ->
                if (language != null) listenForWakeWord(language)
            }
        }
    }
    fun retryStartup() {
        if (initializationJob?.isActive == true || state.value.ready) return
        _state.update { it.copy(initializing=true, startupFailure=null, status="Privaten Speicher öffnen …") }
        initializationJob = viewModelScope.launch(Dispatchers.IO) {
        try {
            repo=ctx.repository
            val id=repo.conversations().firstOrNull()?.id ?: repo.newConversation()
            val system=repo.setting("system",defaultSystem)
            _state.update { it.copy(ready=true,initializing=false,current=id,model=repo.setting("model",""),
                context=repo.setting("context",DEFAULT_CONTEXT.toString()).toIntOrNull()?.coerceIn(1024,8192) ?: DEFAULT_CONTEXT,
                threads=repo.setting("threads",DEFAULT_THREADS.toString()).toIntOrNull()?.coerceIn(1,8) ?: DEFAULT_THREADS,
                temperature=repo.setting("temperature","0.7").toFloatOrNull()?.takeIf { value -> value.isFinite() && value in 0f..2f } ?: 0.7f,
                maxTokens=repo.setting("maxTokens",DEFAULT_MAX_TOKENS.toString()).toIntOrNull()?.coerceIn(64,1024) ?: DEFAULT_MAX_TOKENS,
                system=system,status="Alles bleibt auf diesem Gerät") }
            _state.update { it.copy(
                modelName=repo.setting("modelName",""),
                quickMode=repo.setting("quickMode","true")=="true",
                chatContext=repo.setting("chatContext","false")=="true",
                autoSave=repo.setting("autoSave","true")=="true",
                taskNudges=repo.setting("taskNudges","true")=="true",
                piperInstalled=repo.setting("tts","").isNotBlank(),
                speechLanguage=repo.setting("speechLanguage","de-DE"),
                wakeEnabled=wakePreference.getBoolean("wakeEnabled",false),
                systemVoice=repo.setting("systemVoice",""),
                autoSpeak=repo.setting("autoSpeak","true")=="true",
                useWhisper=repo.setting("useWhisper",repo.setting("asr","").isNotBlank().toString())=="true",
                usePiper=repo.setting("usePiper",repo.setting("tts","").isNotBlank().toString())=="true"
            ) }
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
        val awaitingTaskTitle = repo.pendingTaskTitle(current)
        _state.update { it.copy(conversations=conversations,messages=messages,memories=memories,tasks=tasks,awaitingTaskTitle=awaitingTaskTitle,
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
        val last = repo.recentMessages(s.current,1).lastOrNull()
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

    private suspend fun finishLocalReply(s: UiState, reply: String, allowAside: Boolean = true, awaitingTaskTitle: Boolean = false) {
        val full=withAside(reply,if(allowAside) taskAside(s,ZonedDateTime.now()) else null)
        repo.addMessage(s.current,"assistant",full)
        if(s.awaitingTaskTitle!=awaitingTaskTitle) repo.setPendingTaskTitle(s.current,awaitingTaskTitle)
        _state.update { it.copy(draft=if(s.preserveDraft) it.draft else "",sources=emptyList(),status="Auf dem Gerät verarbeitet",awaitingTaskTitle=awaitingTaskTitle) }
        if(s.autoSpeak) withContext(Dispatchers.Main.immediate) { startPlayback(full,s) }
    }

    private suspend fun localReply(s: UiState, reply: String, allowAside: Boolean = true) {
        saveUserMessage(s)
        finishLocalReply(s,reply,allowAside)
    }

    private fun scheduleSavedTask(id: Long): Boolean =
        runCatching { Reminders.schedule(ctx,repo.tasks().first { it.id==id }) }.isSuccess

    private fun saveCapturedTask(task: CapturedTask, category: String = "Allgemein"): String {
        val title = taskTitle(task.title)
        val saved = repo.saveCapturedTask(task,category)
        return when {
            saved.status == TaskSaveStatus.ALREADY_PRESENT -> "„$title“ steht schon auf deiner Aufgabenliste."
            task.reminder == null -> "Ich habe „$title“ unter Aufgaben gespeichert."
            scheduleSavedTask(saved.id) -> {
                val at=deviceDate(task.reminder.local.atZone(task.reminder.zone))
                if(ctx.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled()==false)
                    "„$title“ ist unter Aufgaben gespeichert, mit Erinnerung am $at. Erlaube unter Aufgaben die Android-Benachrichtigungen."
                else "Ich habe „$title“ unter Aufgaben gespeichert und erinnere dich am $at daran."
            }
            else -> "„$title“ steht auf deiner Aufgabenliste. Die Benachrichtigung konnte noch nicht geplant werden."
        }
    }

    private suspend fun captureTasks(s: UiState, intent: TaskIntent, now: ZonedDateTime) {
        saveUserMessage(s)
        val saved = intent.tasks.joinToString("\n") { saveCapturedTask(it) }
        val needsTitle = intent.tasks.isEmpty()
        val timing = if(intent.timingProblem) "Für eine Erinnerung ergänze unter Aufgaben bitte den eindeutigen Tag und die Uhrzeit." else null
        val previous = previousUserInputs(s)
        val agenda = intent.remainingQuestion?.let { agendaAnswer(it,now,previous) }
        val pending = if(agenda==null) intent.remainingQuestion else null
        val note = pending?.let { "Deine weitere Frage steht im Eingabefeld." }
        val reply = listOfNotNull(saved.ifBlank { "Wie soll die Aufgabe heißen? Sag einfach den Titel, zum Beispiel „Übungsblatt hochladen“." },timing,agenda,note)
            .joinToString("\n\n")
        finishLocalReply(s,reply,allowAside=false,awaitingTaskTitle=needsTitle)
        if(pending!=null) _state.update { it.copy(draft=appendDictation(it.draft,pending)) }
    }

    private fun agendaAnswer(request: AgendaRequest, now: ZonedDateTime): String {
        val events=repo.calendar(request.range,now.zone,limit=-1)
        return agendaReply(request,events,repo.tasks(),now)
    }

    private fun agendaAnswer(input: String, now: ZonedDateTime, previousUserInputs: List<String> = emptyList()): String? =
        agendaRequest(input,now.toLocalDate(),previousUserInputs)?.let { agendaAnswer(it,now) }

    private fun previousUserInputs(s: UiState): List<String> = if(!s.chatContext) emptyList() else
        s.messages.asReversed().asSequence().filter { it.role=="user" }.take(3).map { it.text }.toList()

    private suspend fun finishToolReply(
        s: UiState, input: String, study: StudyRequest?, now: ZonedDateTime, source: Long, outcome: GenerationResult,
        taskNeedsInterpretation: Boolean
    ) {
        val usable = outcome.end==GenerationEnd.COMPLETED || outcome.end==GenerationEnd.LIMIT_REACHED
        if(!usable || engine.stopped) {
            notice(if(engine.stopped || outcome.end==GenerationEnd.CANCELLED) "Vorgang gestoppt" else "Modellausgabe war unvollständig")
            return
        }
        val decision = parseAssistantToolDecision(outcome.text,input,now,autoSave=s.autoSave,termMode=s.mode==TERM_MODE)
        if(decision==null) {
            if(taskNeedsInterpretation) finishLocalReply(s,"Wie soll die Aufgabe heißen?",allowAside=false,awaitingTaskTitle=true)
            else finishLocalReply(s,"Ich konnte die Anfrage nicht eindeutig zuordnen. Sag mir kurz, was du wissen oder speichern möchtest.",allowAside=false)
            return
        }
        if(engine.stopped) return
        val execution = repo.executeAssistantTool(decision,source,ZonedDateTime.now(),
            saveStudyEntry=s.autoSave || study?.saveTerm==true || study==null)
        val reminder = execution.scheduledTaskId?.let { id ->
            when {
                !scheduleSavedTask(id) -> "Die Benachrichtigung konnte noch nicht geplant werden."
                ctx.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled()==false ->
                    "Erlaube unter Aufgaben die Android-Benachrichtigungen."
                else -> "Ich habe die Benachrichtigung eingeplant."
            }
        }
        finishLocalReply(s,listOfNotNull(execution.reply,reminder).joinToString("\n\n"),allowAside=false,
            awaitingTaskTitle=taskNeedsInterpretation && decision is AssistantToolDecision.Clarify)
        if(execution.stored) notice("Lokal gespeichert")
    }

    fun send() = submit(state.value.draft)

    fun sendVoice(text: String) = submit(text,preserveDraft=true,voice=true)

    fun continueReply() {
        if(state.value.canContinue) submit(
            "Fahre bei deiner letzten Antwort direkt an der Abbruchstelle fort.",preserveDraft=true,continuation=true
        )
    }

    private fun submit(text: String, preserveDraft: Boolean = false, voice: Boolean = false, continuation: Boolean = false) {
        val current=state.value
        if(text.isBlank() || !current.ready || current.busy) return
        val s=current.copy(draft=text,preserveDraft=preserveDraft,autoSpeak=current.autoSpeak || voice)
        stopPlayback()
        _state.update { it.copy(canContinue=false) }
        val requestedAt=SystemClock.elapsedRealtime()
        val now=ZonedDateTime.now()
        val input=text.trim()
        var taskNeedsInterpretation=false
        if(s.awaitingTaskTitle && cancelsTaskClarification(input)) {
            work { localReply(s,"Aufgabeneingabe abgebrochen.",allowAside=false) }
            return
        }
        try {
            val proposal=runCatching { germanReminder(input,now) }.getOrNull()
            val previousUser = previousUserInputs(s).firstOrNull()
            val intent = if(proposal!=null) TaskIntent(listOf(CapturedTask(proposal.title,proposal)),explicit=true)
                else taskIntent(input,now,previousUser)
                    ?: if(s.autoSave && (input.startsWith("I need to ",true) || input.startsWith("I have to ",true))) {
                        naturalTask(input,now)?.let { TaskIntent(listOf(it)) }
                    } else null
            if(intent!=null && (s.autoSave || intent.explicit || s.awaitingTaskTitle)) {
                taskNeedsInterpretation=intent.unparsedExplicitDetails && File(s.model).isFile
                if(!taskNeedsInterpretation) {
                    work { captureTasks(s,intent,now) }
                    return
                }
            }
            memoryCommand(input)?.takeUnless {
                (it.kind=="Begriff" && savedTerm(it.text)==null) || entryKey(it.text) in setOf("das","es","das bitte","dies","das hier")
            }?.let { command ->
                work {
                    val source=saveUserMessage(s)
                    val term=if(command.kind=="Begriff") savedTerm(command.text) else null
                    if(term!=null) {
                        val added=repo.saveStudyTerm(term,source)
                        finishLocalReply(s,if(added) "Ich habe „${term.topic}“ unter Begriffe gespeichert."
                            else "„${term.topic}“ steht bereits unter Begriffe.",allowAside=false)
                    } else {
                        val fact=compactFact(command.text)
                        val added=repo.rememberIfNew(fact,source,command.kind)
                        finishLocalReply(s,if(added) "Ich habe „$fact“ im Gedächtnis gespeichert."
                            else "Der Eintrag ist bereits im Gedächtnis.",allowAside=false)
                    }
                }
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
            agendaRequest(input,now.toLocalDate(),previousUserInputs(s))?.let { request ->
                work { localReply(s,agendaAnswer(request,now),allowAside=false) }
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
        val study = studyRequest(input,s.mode==TERM_MODE)
        if(s.awaitingTaskTitle && studyRequest(input,termMode=false)==null) {
            taskFromClarification(input,now)?.let { task ->
                work { captureTasks(s,TaskIntent(listOf(task),explicit=true),now) }
                return
            }
        }
        if(study!=null && (s.mode!=TERM_MODE || study.createCard || study.saveTerm) && study.translationLanguage==null) {
            val known = s.memories.asSequence().filter { it.kind.startsWith("Begriff",true) }
                .mapNotNull { savedTerm(it.text) }.firstOrNull { entryKey(it.topic)==entryKey(study.topic) }
                ?.takeIf { studyEntry(study,it.explanation)!=null }
            if(known!=null) {
                work {
                    val explanation = known.displayDefinition()
                    val message = if(study.createCard) {
                        val answer=listOfNotNull(known.explanation,known.translation).joinToString("\n")
                        if(repo.addCardIfNew("Was bedeutet ${known.topic}?",answer)) "Lernkarte angelegt.\n\n$explanation"
                        else "Die Lernkarte gibt es bereits.\n\n$explanation"
                    } else if(study.saveTerm) "$explanation\n\nDer Begriff steht schon unter Begriffe." else explanation
                    localReply(s,message,allowAside=false)
                }
                return
            }
        }
        val toolMode=taskNeedsInterpretation || study!=null || assistantToolEligible(input,s.autoSave)
        engine.stopped=false
        work {
            if(s.awaitingTaskTitle) repo.setPendingTaskTitle(s.current,false)
            val source=saveUserMessage(s)
            val addedFacts=facts.count { repo.rememberIfNew(it,source,"Fakt") }
            val latest=repo.recentMessages(s.current,1).single()
            _state.update { state ->
                state.copy(draft=if(s.preserveDraft) state.draft else "",streamed="",status="Modell arbeitet lokal …",
                    messages=if(state.messages.lastOrNull()?.id==latest.id) state.messages else state.messages+latest)
            }
            require(File(s.model).isFile) { "Importiere für Modellantworten ein GGUF-Modell in den Einstellungen." }
            val battery=ctx.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            check((battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,0) ?: 0)<450) { "Das Gerät ist warm. Bitte vor der Inferenz abkühlen lassen." }
            val sources=if(toolMode || s.documents.isEmpty()) emptyList() else repo.sources(input).take(if(s.quickMode) 1 else 3)
            _state.update { it.copy(sources=sources) }
            val memories=if(study!=null || s.memories.isEmpty()) "" else relevantMemories(input,s.memories,if(s.quickMode) 3 else 8)
                .joinToString("\n") {
                    if(it.kind.startsWith("Begriff",true)) savedTerm(it.text)?.displayDefinition().orEmpty()
                    else compactFact(it.text)
                }.take(if(s.quickMode) 480 else 1500)
            val mode=when(s.mode) {
                TERM_MODE -> "Erkläre Lernbegriffe mit einer Definition, der passenden Übersetzung und einem Beispiel."
                "Lernen" -> "Hilf beim Lernen mit Beispielen und sinnvollen Rückfragen."
                "Coach" -> "Prüfe Annahmen und Argumente. Biete konkrete Alternativen."
                "Gewohnheiten" -> "Hilf bei Tagesstruktur, Schlafroutine und Lernpausen."
                else -> ""
            }
            val time=ZonedDateTime.now()
            val tasks=if(study==null && Regex("""(?i)\b(aufgabe[n]?|liste|fällig|frist|planen|prioris\p{L}*|erledigen)\b""").containsMatchIn(input)) {
                prioritizedTasks(s.tasks).take(if(s.quickMode) 3 else 6).joinToString("\n") {
                    val whenText=taskTime(it)?.withZoneSameInstant(time.zone)?.let(::deviceDate)
                    it.title + if(whenText==null) "" else " · $whenText"
                }
            } else ""
            val calendarMatches=if(study==null && Regex("""(?i)\b(wann|termin[e]?|kalender)\b""").containsMatchIn(input)) {
                val words=Regex("""[\p{L}]{4,}""").findAll(input.lowercase()).map { it.value }.toList()
                repo.calendar(AgendaRange(time.toLocalDate(),time.toLocalDate().plusMonths(6)),time.zone)
                    .filter { event -> words.any { it in event.title.lowercase() } }
                    .take(5).joinToString("\n") { it.label(time.zone) }
            } else ""
            val data=buildList {
                add("Gerätezeit: ${deviceDate(time)} (${time.zone.id})")
                if(memories.isNotBlank()) add("Gespeichertes Gedächtnis:\n$memories")
                if(tasks.isNotBlank()) add("Offene Aufgaben:\n$tasks")
                if(calendarMatches.isNotBlank()) add("Passende Kalendertermine:\n$calendarMatches")
                if(sources.isNotEmpty()) add("Dokumentauszüge:\n"+sources.joinToString("\n") { it.citation+" "+it.text.take(550) })
            }.joinToString("\n")
            val system=if(toolMode) "Du bist JARVIS, ein lokaler Assistent. Wähle die passende Aktion nach dem Eingabeschema."
                else listOf(s.system,mode).filter(String::isNotBlank).joinToString("\n")
            val question=if(toolMode) assistantToolPrompt(input,time,context=data,autoSave=s.autoSave,termMode=s.mode==TERM_MODE) else null
            val historyLimit=when {
                continuation -> 3
                toolMode || !s.chatContext -> 1
                s.quickMode -> 5
                else -> 17
            }
            val history=repo.recentMessages(s.current,historyLimit).mapNotNull { message ->
                if(message.role!="assistant") message else visibleReply(message.text).trim().takeIf(String::isNotBlank)
                    ?.let { message.copy(text=if(s.quickMode) it.take(650) else it) }
            }
            val power=ctx.getSystemService(PowerManager::class.java)
            val queue=if(s.autoSpeak && !toolMode) Channel<String>(Channel.UNLIMITED) else null
            val speechParser=StreamingSpeech()
            val playback=queue?.let { withContext(Dispatchers.Main.immediate) { startPlayback(it,s) } }
            var warm=false
            var measured=false
            var promptAt=requestedAt
            var promptStats: PromptStats?=null
            var loadStats: ModelLoadStats?=null
            _state.update { it.copy(generating=true) }
            val outcome=try {
                engine.generate(s.model,s.context,if(power.isPowerSaveMode) 2 else s.threads,if(toolMode) 0.2f else s.temperature,
                    if(toolMode) s.maxTokens.coerceIn(128,256) else s.maxTokens,system,history,
                    historyLimit=historyLimit,fastPrompt=s.quickMode,turnContext=if(toolMode) "" else data,inputOverride=question,
                    grammar=if(toolMode) assistantToolGrammar(input,s.autoSave,s.mode==TERM_MODE) else null,
                    onPreparing={ cold ->
                        warm=!cold
                        notice(if(cold) "Modell und Kontext werden geladen …" else "Eingabe wird verarbeitet …")
                    },onPrompt={
                        promptAt=SystemClock.elapsedRealtime()
                        notice("Eingabe wird verarbeitet …")
                    },onPromptStats={ promptStats=it },onLoadStats={ loadStats=it }) { text ->
                    val visible=if(toolMode) "" else visibleReply(text)
                    if(!measured && (if(toolMode) text else visible).isNotBlank()) {
                        measured=true
                        val seconds=(SystemClock.elapsedRealtime()-requestedAt)/1000.0
                        val timing=String.format(Locale.GERMANY,if(toolMode) "%.1f s bis zum ersten Modelltoken" else "%.1f s bis zum ersten Text",seconds)
                        val load=when {
                            warm -> "Modell geladen"
                            loadStats!=null -> loadStats?.let { String.format(Locale.GERMANY,"%.1f s Modell · %.1f s Kontextaufbau",
                                it.modelMillis/1000.0,it.setupMillis/1000.0) }
                            else -> String.format(Locale.GERMANY,"%.1f s Modellstart",(promptAt-requestedAt)/1000.0)
                        }
                        val prompt=promptStats?.let { String.format(Locale.GERMANY,"%.1f s Eingabe (%d neu, %d wiederverwendet)",
                            it.elapsedMillis/1000.0,it.evaluatedTokens,it.reusedTokens) }
                        val label=listOfNotNull(timing,load,prompt).joinToString(" · ")
                        _state.update { it.copy(lastFirstText=label) }
                    }
                    if(!toolMode) {
                        _state.update { it.copy(streamed=visible,status="Lokal generiert …") }
                        if(queue!=null) speechParser.pieces(visible).forEach { queue.trySend(it) }
                    }
                }
            } catch(e: Exception) {
                queue?.cancel()
                playback?.cancel()
                _state.update { it.copy(draft=if(s.preserveDraft) it.draft else s.draft,streamed="") }
                throw e
            } finally { _state.update { it.copy(generating=false) } }
            if(toolMode) {
                finishToolReply(s,input,study,time,source,outcome,taskNeedsInterpretation)
                return@work
            }
            val completion=outcome.end
            val response=visibleReply(outcome.text).trimEnd()
            try {
                val aside=if(completion==GenerationEnd.COMPLETED && response.isNotBlank()) taskAside(s,now) else null
                val full=withAside(response,aside)
                if(full.isNotBlank()) repo.addMessage(s.current,"assistant",full)
                if(queue!=null && completion!=GenerationEnd.CANCELLED) {
                    speechParser.pieces(response,complete=true).forEach { queue.trySend(it) }
                    aside?.let { queue.trySend(it) }
                }
                val status=when(completion) {
                    GenerationEnd.CANCELLED -> "Generierung gestoppt"
                    GenerationEnd.LIMIT_REACHED -> if(response.isBlank()) "Antwortlimit ohne Antworttext erreicht" else "Antwortlimit erreicht · Fortsetzen möglich"
                    GenerationEnd.REPETITION -> if(response.isBlank()) "Wiederholung ohne brauchbaren Antworttext erkannt" else "Wiederholung erkannt · bisherige Antwort bleibt im Chat"
                    GenerationEnd.COMPLETED -> when {
                        response.isBlank() -> "Das Modell hat keinen Antworttext geliefert."
                        addedFacts>0 -> "Gespeichert · Gedächtnis"
                        else -> "Lokal generiert"
                    }
                }
                _state.update { it.copy(streamed="",status=status,canContinue=completion==GenerationEnd.LIMIT_REACHED && response.isNotBlank()) }
            } finally { queue?.close() }
        }
    }
    fun cancel() {
        voiceJob?.cancel()
        stopPlayback()
        engine.cancel()
        nativeSpeech.cancelRecording()
        _voiceLevel.value = 0f
        _state.update { it.copy(voiceConversation=false,recording=false,speaking=false,status=if(it.busy) "Abgebrochen" else it.status) }
    }
    fun releaseModel() = work { engine.unload(); notice("Modell aus dem Arbeitsspeicher entladen") }
    fun foreground() {
        backgroundModelRelease?.cancel()
        backgroundModelRelease = null
    }
    fun background(releaseImmediately: Boolean) {
        cancel()
        foreground()
        if (releaseImmediately) {
            releaseModelForMemoryPressure()
        } else {
            backgroundModelRelease = viewModelScope.launch(Dispatchers.IO) {
                delay(45_000)
                engine.unload()
            }
        }
    }
    fun releaseModelForMemoryPressure() {
        backgroundModelRelease?.cancel()
        backgroundModelRelease = null
        viewModelScope.launch(Dispatchers.IO) { engine.unload() }
    }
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

    fun setWakeEnabled(enabled: Boolean) {
        if (!state.value.ready) return
        if (enabled && ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            notice("Erlaube den Mikrofonzugriff für „Hey Jarvis“.")
            return
        }
        if (!enabled) deviceSpeech.cancel()
        wakePreference.edit().putBoolean("wakeEnabled", enabled).apply()
        _state.update { it.copy(wakeEnabled = enabled) }
    }

    fun setWakeChatVisible(visible: Boolean) {
        wakeChatVisible.value = visible
        if (!visible) deviceSpeech.cancel()
    }

    private fun canListenForWake(s: UiState): Boolean =
        s.ready && s.wakeEnabled && !s.busy && !s.recording && !s.speaking && !s.voiceConversation

    private suspend fun listenForWakeWord(language: String) {
        var failures = 0
        _state.update { it.copy(wakeListening = true) }
        try {
            while (wakeChatVisible.value && canListenForWake(state.value)) {
                val heard = try {
                    deviceSpeech.recognize(language, level = {}) {
                        wakeChatVisible.value && canListenForWake(state.value)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (++failures >= 3) {
                        setWakeEnabled(false)
                        notice("„Hey Jarvis“ pausiert. ${e.message ?: "Lokale Android-Spracherkennung nicht verfügbar."}")
                        return
                    }
                    delay(800L)
                    continue
                }
                failures = 0
                if (!wakeChatVisible.value || !canListenForWake(state.value)) return
                val request = wakeRequest(heard)
                if (request != null) {
                    if (request.isNotBlank()) sendVoice(request)
                    else openVoiceConversation(if (language.startsWith("en")) "I'm listening." else "Ich höre zu.")
                    return
                }
                delay(250L)
            }
        } finally {
            _state.update { it.copy(wakeListening = false) }
        }
    }

    fun record() {
        val s = state.value
        if (s.recording) {
            finishVoiceInput()
            return
        }
        if (!s.ready || s.busy || s.voiceConversation) return
        deviceSpeech.cancel()
        val playback = stopPlayback()
        _state.update { it.copy(recording=true,status="Sprich jetzt · zum Beenden erneut tippen") }
        work {
            playback?.join()
            val text = recognizeUtterance(s, continuous = false)
            _state.update { it.copy(draft=appendDictation(it.draft,text),
                status=if(text.isBlank()) "Keine Sprache erkannt." else "Diktat im Eingabefeld") }
        }
    }

    fun finishVoiceInput() {
        val s = state.value
        if (!s.recording) return
        if (s.voiceConversation) voiceSendRequested = true
        nativeSpeech.finishRecording()
        _voiceLevel.value = 0f
        _state.update { it.copy(recording=false,status="Sprache lokal erkennen …") }
    }

    fun endVoiceConversation() {
        if (state.value.voiceConversation) cancel()
    }

    fun startVoiceConversation() = openVoiceConversation()

    private fun openVoiceConversation(readyPrompt: String? = null) {
        val s = state.value
        if (!s.ready || s.busy || s.voiceConversation || voiceJob?.isActive == true) return
        deviceSpeech.cancel()
        val previousPlayback = stopPlayback()
        _state.update { it.copy(voiceConversation=true) }
        voiceJob = viewModelScope.launch {
            try {
                previousPlayback?.join()
                if (readyPrompt != null) {
                    startPlayback(readyPrompt, s)
                    playbackJob?.join()
                }
                while (isActive) {
                    val current = state.first { !it.busy && !it.speaking }
                    voiceSendRequested = false
                    _voiceTranscript.value = ""
                    _state.update { it.copy(busy=true,recording=true,status="Ich höre zu · zum Senden tippen") }
                    val input = try {
                        withContext(Dispatchers.IO) { recognizeUtterance(current, continuous = true) }.trim()
                    } finally {
                        _voiceLevel.value = 0f
                        _state.update { it.copy(busy=false,recording=false) }
                    }
                    if (!voiceSendRequested) break
                    if (input.isBlank()) {
                        _state.update { it.copy(status="Keine Sprache erkannt. Sprich erneut und tippe dann auf Senden.") }
                        delay(300L)
                        continue
                    }
                    _voiceTranscript.value = ""
                    val lastReply = state.value.messages.lastOrNull { it.role=="assistant" }?.id
                    sendVoice(input)
                    val replied = state.first { !it.busy }.messages
                        .lastOrNull { it.role=="assistant" }?.id != lastReply
                    playbackJob?.join()
                    if (!replied) break
                    delay(200L)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val partial = _voiceTranscript.value
                _state.update {
                    it.copy(
                        draft = appendDictation(it.draft, partial),
                        status = if (partial.isBlank()) e.message ?: "Sprachgespräch fehlgeschlagen."
                            else "Erkennung unterbrochen. Der erkannte Text steht im Eingabefeld."
                    )
                }
            } catch (_: OutOfMemoryError) {
                _state.update { it.copy(status="Zu wenig Arbeitsspeicher für die Spracherkennung.") }
            } finally {
                voiceSendRequested = false
                _voiceLevel.value = 0f
                _voiceTranscript.value = ""
                _state.update { it.copy(voiceConversation=false) }
            }
        }
    }

    private suspend fun recognizeUtterance(s: UiState, continuous: Boolean): String {
        val level: (Float) -> Unit = { value -> if (state.value.recording) _voiceLevel.value = value }
        val chunk: (String) -> Unit = { text -> _voiceTranscript.update { appendDictation(it, text) } }
        if (!s.useWhisper) {
            return nativeSpeech.recognizeOnAndroid(s.speechLanguage, continuous, level, chunk) { state.value.recording }
        }

        val memory = ActivityManager.MemoryInfo()
        ctx.getSystemService(ActivityManager::class.java)?.getMemoryInfo(memory)
        if (memory.lowMemory) engine.unload()
        return try {
            nativeSpeech.recognize(repo.setting("asr",""),s.speechLanguage.substringBefore('-'),continuous,level,chunk) {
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
        deviceSpeech.cancel()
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
    fun saveTaskFromMessage(title: String, action: ReminderAction?, category: String) = work {
        require(action==null || action.instant().isAfter(Instant.now())) { "Die Uhrzeit liegt in der Vergangenheit." }
        val reply=saveCapturedTask(CapturedTask(title,action),category)
        val s=state.value
        if(s.awaitingTaskTitle) repo.setPendingTaskTitle(s.current,false)
        notice(reply)
    }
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
    fun chatContext(enabled: Boolean) = work {
        repo.setting("chatContext",enabled.toString(),true)
        _state.update { it.copy(chatContext=enabled) }
    }
    fun saveSettings(context: Int, threads: Int, temp: Float, tokens: Int, system: String) = work {
        require(context in 1024..8192 && threads in 1..8 && temp in 0f..2f && tokens in 64..1024 && system.length in 1..8000) { "Ungültige Einstellungen" }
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
            val chat=repo.conversations().firstOrNull()
            if(chat!=null) _state.update { it.copy(current=chat.id) }
            notice("Übernommen · ${restored.memories} Gedächtniseinträge · ${restored.tasks} Aufgaben · ${restored.cards} Karten")
        }
    }

    fun export(uri: Uri, conversation: Long?) = work { ctx.contentResolver.openOutputStream(uri,"wt")!!.bufferedWriter().use { it.write(repo.export(conversation)) }; notice("Unverschlüsselter Export am gewählten Ort gespeichert") }
    fun addCard(q: String,a: String) = work { repo.addCard(q,a) }
    fun review(card: Card,correct: Boolean) = work { repo.review(card,correct) }
    fun deleteCard(id: Long) = work { repo.deleteCard(id) }
    fun wipe() = work {
        withContext(Dispatchers.Main.immediate) { stopPlayback()?.join() }
        engine.unload(); repo.tasks().forEach { Reminders.cancel(ctx,it.id) }; repo.wipe()
        wakePreference.edit().remove("wakeEnabled").apply()
        File(ctx.noBackupFilesDir,"models").deleteRecursively(); File(ctx.noBackupFilesDir,"speech").deleteRecursively()
        val id=repo.newConversation(); _state.update { UiState(ready=true,busy=true,current=id,system=defaultSystem,status="Lokale App-Inhalte und Modelle gelöscht") }
    }
    override fun onCleared() { cancel(); CoroutineScope(Dispatchers.IO).launch { engine.unload() } }
}
