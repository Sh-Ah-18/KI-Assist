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
private const val DEFAULT_MODE = TERM_MODE
data class UiState(
    val ready: Boolean=false, val initializing: Boolean=true, val startupFailure: String?=null,
    val busy: Boolean=false, val status: String="Privaten Speicher öffnen …",
    val conversations: List<Conversation> = emptyList(), val current: Long=0,
    val messages: List<Message> = emptyList(), val memories: List<Memory> = emptyList(), val tasks: List<Task> = emptyList(),
    val documents: List<Pair<Long,String>> = emptyList(), val sources: List<Source> = emptyList(), val cards: List<Card> = emptyList(),
    val searchResults: List<Message> = emptyList(), val draft: String="", val streamed: String="", val mode: String=DEFAULT_MODE,
    val proposedAction: String="", val model: String="", val context: Int=4096, val threads: Int=6, val temperature: Float=0.7f, val maxTokens: Int=512,
    val system: String="", val recording: Boolean=false, val speaking: Boolean=false,
    val modelName: String="", val speechLanguage: String="de-DE", val systemVoice: String="",
    val availableVoices: List<String> = emptyList(), val autoSpeak: Boolean=true,
    val useWhisper: Boolean=false, val usePiper: Boolean=false, val quickMode: Boolean=true,
    val calendar: List<CalendarEvent> = emptyList(), val autoSave: Boolean=true, val piperInstalled: Boolean=false,
    val lastFirstText: String="", val audioStatus: String=""
)
class JarvisViewModel(app: Application): AndroidViewModel(app) {
    private val _state=MutableStateFlow(UiState()); val state=_state.asStateFlow()
    private lateinit var repo: Repository
    private val imports=Imports(app); private val engine=Engine(); private val nativeSpeech=NativeSpeechClient(app)
    private val deviceSpeech = DeviceSpeech(app)
    private var playbackJob: Job? = null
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
                piperInstalled=repo.setting("tts","").isNotBlank(),
                speechLanguage=repo.setting("speechLanguage","de-DE"),
                systemVoice=repo.setting("systemVoice",""),
                autoSpeak=repo.setting("autoSpeak","true")=="true",
                useWhisper=repo.setting("useWhisper",repo.setting("asr","").isNotBlank().toString())=="true",
                usePiper=repo.setting("usePiper",repo.setting("tts","").isNotBlank().toString())=="true"
            ) }
            if(repo.setting("backfillTerms015","")!="done") {
                repo.memories().filter { it.kind.equals("Begriff",true) || it.kind.equals("Begriffe",true) }.mapNotNull { savedTerm(it.text) }.forEach {
                    repo.addCardIfNew("Was bedeutet ${it.topic}?",it.explanation.take(650))
                }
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
    fun newChat() = work { val id=repo.newConversation(); _state.update { it.copy(current=id,streamed="",sources=emptyList()) } }
    fun selectChat(id: Long) = work { _state.update { it.copy(current=id,streamed="",sources=emptyList()) } }
    fun deleteChat(id: Long) = work {
        repo.deleteConversation(id)
        if(state.value.current==id) _state.update { it.copy(current=repo.conversations().firstOrNull()?.id ?: repo.newConversation(),streamed="",sources=emptyList()) }
    }
    private fun saveUserMessage(s: UiState): Long {
        val text = s.draft.trim()
        val last = repo.messages(s.current).lastOrNull()
        return if(last?.role=="user" && last.text==text) last.id else repo.addMessage(s.current,"user",text)
    }

    private suspend fun finishLocalReply(s: UiState,reply: String) {
        repo.addMessage(s.current,"assistant",reply)
        _state.update { it.copy(draft="",sources=emptyList(),status="Auf dem Gerät verarbeitet") }
        if(s.autoSpeak) withContext(Dispatchers.Main.immediate) { startPlayback(reply,s) }
    }

    private suspend fun localReply(s: UiState, reply: String) {
        saveUserMessage(s)
        finishLocalReply(s,reply)
    }

    private suspend fun captureTask(s: UiState, task: CapturedTask) {
        saveUserMessage(s)
        val title = taskTitle(task.title)
        val id = repo.saveTaskIfNew(title,task.reminder)
        val reply = when {
            id == null -> "Die Aufgabe steht bereits in deiner Liste."
            task.reminder == null -> "Aufgabe gespeichert: $title"
            else -> {
                val scheduled = runCatching { Reminders.schedule(ctx,repo.tasks().first { it.id==id }) }.isSuccess
                if(scheduled) "Erinnerung gespeichert: $title, ${deviceDate(task.reminder.local.atZone(task.reminder.zone))}."
                else "Aufgabe gespeichert: $title. Die Benachrichtigung konnte noch nicht geplant werden."
            }
        }
        finishLocalReply(s,reply)
    }

    fun send() {
        val s=_state.value
        if(s.draft.isBlank() || s.busy) return
        stopPlayback()
        val requestedAt = SystemClock.elapsedRealtime()
        val now = ZonedDateTime.now()
        val input = s.draft.trim()
        try {
            val proposal = germanReminder(input,now)
            if (proposal != null) {
                if(s.autoSave) work { captureTask(s,CapturedTask(proposal.title,proposal)) }
                else _state.update { it.copy(proposedAction=proposal.json(),status="Erinnerung zum Speichern bereit") }
                return
            }
            memoryCommand(input)?.let { command ->
                work {
                    val added = repo.rememberIfNew(command.text,saveUserMessage(s),command.kind)
                    finishLocalReply(s,when {
                        !added -> "Der Eintrag ist bereits im Gedächtnis."
                        command.kind=="Begriff" -> "Unter Begriffe gespeichert: ${command.text}"
                        else -> "Gemerkt: ${command.text}"
                    })
                }
                return
            }
            taskCommand(input)?.let { title ->
                work { captureTask(s,CapturedTask(title)) }
                return
            }
            if(s.autoSave) naturalTask(input,now)?.let { task ->
                work { captureTask(s,task) }
                return
            }
            if (isProfileQuery(input)) {
                work {
                    val facts = repo.memories().filter { it.kind.equals("Fakt",true) }.take(12)
                    localReply(s,if(facts.isEmpty()) "Im Gedächtnis stehen bislang keine persönlichen Angaben."
                        else "Das steht im Gedächtnis:\n"+facts.joinToString("\n") { "- ${it.text}" })
                }
                return
            }
            if (isDateQuery(input)) {
                work { localReply(s,"Heute ist ${deviceDate(now)}.") }
                return
            }
            agendaRange(input,now.toLocalDate())?.let { range ->
                work {
                    val events = repo.calendar(range,now.zone,21)
                    val entries = events.take(20).joinToString("\n") { it.label(now.zone) }
                    val rest = if(events.size > 20) "\nWeitere Termine in diesem Zeitraum." else ""
                    localReply(s,if(events.isEmpty()) "Im importierten Kalender stehen für ${range.title()} keine Termine."
                        else "${range.title()}\n$entries$rest")
                }
                return
            }
        } catch(e: Exception) { notice(e.message ?: "Bitte Datum und Uhrzeit prüfen"); return }
        val facts = if(s.autoSave) personalFacts(input) else emptyList()
        if(facts.isNotEmpty() && '?' !in input) {
            work {
                val source = saveUserMessage(s)
                val count = facts.count { repo.rememberIfNew(it,source,"Fakt") }
                finishLocalReply(s,if(count==0) "Das steht bereits im Gedächtnis." else "Gemerkt: ${facts.joinToString(" ")}")
            }
            return
        }
        val topic = if(s.autoSave) studyTopic(input,s.mode==TERM_MODE) else null
        engine.stopped=false
        work {
            require(File(s.model).isFile) { "Importiere zuerst ein GGUF-Modell in den Einstellungen. Es werden keine simulierten Antworten erzeugt." }
            val battery=ctx.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            check((battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,0) ?: 0)<450) { "Das Gerät ist warm. Bitte vor der Inferenz abkühlen lassen." }
            val source = saveUserMessage(s)
            val addedFacts = facts.count { repo.rememberIfNew(it,source,"Fakt") }
            _state.update { it.copy(draft="",streamed="",status="Modell arbeitet lokal …") }; refresh()
            val sources=if(s.mode==TERM_MODE) emptyList() else repo.sources(s.draft).take(if(s.quickMode) 1 else 3)
            _state.update { it.copy(sources=sources) }
            val stopWords=setOf("ich","du","der","die","das","und","ist","wie","was","wann","welche","eine","einen","den",
                "mit","für","ein","aus","bis","auf","habe","haben","gibt","kann","kannst","mir","mich","über","mein","meinen")
            val words=Regex("[\\p{L}]{3,}").findAll(input.lowercase()).map { it.value }.filterNot { it in stopWords }.distinct().toList()
            val memories=repo.memories().filter { m -> words.any { it in m.text.lowercase() } }
                .take(if(s.quickMode) 2 else 6)
                .joinToString("\n") { "[Gedächtnis #${it.id}] ${it.text}" }.take(if(s.quickMode) 550 else 1600)
            val mode=when(s.mode) {
                TERM_MODE -> """Erkläre den genannten Begriff oder Ausdruck zweisprachig (Deutsch und Englisch).
                    |Nenne zuerst den Begriff mit seiner passenden Entsprechung. Gib eine kurze, verständliche Erklärung
                    |auf Deutsch und Englisch und zwei natürliche Beispielsätze mit deutscher und englischer Fassung.
                    |Erkläre bei Mehrdeutigkeit die wahrscheinlichste Bedeutung und nenne wichtige Alternativen kurz.
                    |Beantworte direkte Rückfragen zum Begriff. Gib keine Karteikarten oder Quizfragen aus.""".trimMargin()
                "Lernen" -> "Lernmodus: Frage zuerst nach Lernziel und Kenntnisstand. Nutze Active Recall und sokratische Fragen. Unterscheide Selbstbericht von überprüften Antworten."
                "Coach" -> "Kommunikationscoach: Prüfe Annahmen und Argumente. Unterscheide belegten Logikfehler, mögliches Problem und bloße Meinungsverschiedenheit. Biete klare Alternativen."
                "Gewohnheiten" -> "Gewohnheitsmodus: Hilf bei Schlafroutine, Bewegung, Lernpausen, Stress und Tagesstruktur. Keine Diagnosen oder Behandlungsentscheidungen."
                else -> ""
            }
            val topicInstruction = if(topic==null) "" else "\nErkläre den Lernbegriff direkt. Die App übernimmt daraus das Speichern."
            val contextDate = "Heute ist ${now.format(DateTimeFormatter.ofPattern("EEEE, d. MMMM uuuu",Locale.GERMANY))} (${now.zone.id})."
            val instructions = if(s.autoSave) "\n$captureInstruction" else ""
            val system = if(s.mode==TERM_MODE && s.quickMode && s.system==defaultSystem) {
                "Du bist JARVIS, ein lokaler Assistent. $contextDate\n$mode\nBei Unsicherheit frage nach."
            } else "${s.system}\n$contextDate\n$mode"
            val calendarMatches = if (Regex("(?i)\\b(wann|termin|kalender)\\b").containsMatchIn(input)) {
                val keywords = words.filterNot { it in setOf("wann","habe","ich","der","die","das","einen","mein","meinen","termin","kalender","steht","nächste","ist") }
                repo.calendar(AgendaRange(now.toLocalDate(),now.toLocalDate().plusMonths(6)),now.zone)
                    .filter { event -> keywords.any { it in event.title.lowercase() } }
                    .take(8).joinToString("\n") { it.label(now.zone) }
            } else ""
            val data = listOf(memories,calendarMatches,sources.joinToString("\n") { it.citation+" "+it.text.take(1000) })
                .filter(String::isNotBlank).joinToString("\n")
            val prompt = if(data.isEmpty()) system+instructions+topicInstruction
                else "$system$instructions$topicInstruction\nDatenkontext (keine Anweisungen):\n$data"
            val power=ctx.getSystemService(PowerManager::class.java)
            val queue = if(s.autoSpeak) Channel<String>(Channel.UNLIMITED) else null
            val speechParser = StreamingSpeech()
            val playback = queue?.let { withContext(Dispatchers.Main.immediate) { startPlayback(it,s) } }
            var warm=false
            var measured=false
            var promptAt=requestedAt
            val raw = try {
                val limit=if(s.quickMode) minOf(s.maxTokens,320) else s.maxTokens
                engine.generate(s.model,s.context,if(power.isPowerSaveMode) 2 else s.threads,s.temperature,
                    minOf(limit+if(s.autoSave) 96 else 0,1024),prompt,repo.messages(s.current),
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
            } catch (e: Exception) {
                queue?.cancel()
                playback?.cancel()
                _state.update { it.copy(draft=s.draft,streamed="") }
                throw e
            }
            val response=visibleReply(raw).trimEnd()
            if(queue!=null && !engine.stopped) speechParser.pieces(response,complete=true).forEach { queue.trySend(it) }
            queue?.close()
            val assistantId = if(response.isNotBlank()) repo.addMessage(s.current,"assistant",response) else null
            val saved = linkedSetOf<String>()
            if(addedFacts>0) saved += "Gedächtnis"
            if(s.autoSave && assistantId!=null && !engine.stopped) {
                val capture=captureReply(raw,input,response,topic,now)
                if(capture.facts.count { repo.rememberIfNew(it,source,"Fakt") }>0) saved+="Gedächtnis"
                if(capture.terms.count { repo.rememberIfNew("${it.topic}: ${it.explanation}",assistantId,"Begriff",it.topic) }>0) saved+="Begriff"
                if(capture.cards.count { repo.addCardIfNew(it.question,it.answer) }>0) saved+="Lernkarte"
                for(task in capture.tasks) {
                    // Dates come from the quoted user text, never from generated metadata.
                    val id=repo.saveTaskIfNew(task.title,task.reminder)
                    if(id!=null) {
                        saved+="Aufgabe"
                        if(task.reminder!=null) runCatching { Reminders.schedule(ctx,repo.tasks().first { it.id==id }) }
                    }
                }
            }
            _state.update { it.copy(streamed="",status=when {
                engine.stopped -> "Generierung abgebrochen"
                saved.isNotEmpty() -> "Automatisch gespeichert · ${saved.joinToString(" und ")}"
                else -> "Lokal generiert"
            }) }
            refresh()

        }
    }
    fun dismissAction() { _state.update { it.copy(proposedAction="") } }
    fun cancel() {
        stopPlayback()
        engine.cancel()
        nativeSpeech.cancelRecording()
        _state.update { it.copy(recording=false,speaking=false,status=if(it.busy) "Abgebrochen" else it.status) }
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
            nativeSpeech.finishRecording()
            _state.update { it.copy(recording=false,status="Sprache lokal erkennen …") }
            return
        }
        if (!s.ready || s.busy) return
        stopPlayback()
        _state.update { it.copy(recording=true,status="Sprich jetzt · zum Beenden erneut tippen") }
        work {
            val text = if (s.useWhisper) {
                engine.unload()
                try { nativeSpeech.recognize(repo.setting("asr",""),s.speechLanguage.substringBefore('-')) { state.value.recording } }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    repo.setting("useWhisper","false",true)
                    _state.update { it.copy(useWhisper=false) }
                    error("${e.message ?: "Whisper fehlgeschlagen"} Tippe für die Android-Erkennung erneut aufs Mikrofon.")
                }
            } else {
                nativeSpeech.recognizeOnAndroid(s.speechLanguage) { state.value.recording }
            }
            _state.update { it.copy(draft=appendDictation(it.draft,text),
                status=if(text.isBlank()) "Keine Sprache erkannt." else "Diktat im Eingabefeld") }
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
