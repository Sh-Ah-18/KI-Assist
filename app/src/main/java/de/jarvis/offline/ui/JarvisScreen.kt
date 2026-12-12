@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package de.jarvis.offline.ui

import android.Manifest
import de.jarvis.offline.MainActivity
import de.jarvis.offline.BuildConfig
import android.app.AlarmManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.jarvis.offline.domain.*
import de.jarvis.offline.reminders.Reminders
import java.time.*
import java.time.format.DateTimeFormatter
import org.json.JSONObject
import kotlinx.coroutines.delay

private val ink=Color(0xFF080D15)
private val panel=Color(0xFF111C2B)
private val blue=Color(0xFF85BEFF)
private val muted=Color(0xFF9BAAC0)
private val colorScheme=darkColorScheme(primary=blue,onPrimary=ink,background=ink,surface=ink,surfaceVariant=panel,secondary=Color(0xFF8CE0C1),onSurface=Color(0xFFE7EDF7),onSurfaceVariant=muted)
private val shape=RoundedCornerShape(20.dp)

@Composable fun JarvisScreen(vm: JarvisViewModel) {
    MaterialTheme(colorScheme=colorScheme) {
        val s by vm.state.collectAsStateWithLifecycle()
        var tab by rememberSaveable { mutableIntStateOf(0) }
        var dialog by remember { mutableStateOf<String?>(null) }
        var memory by remember { mutableStateOf<Memory?>(null) }
        var memoryKind by remember { mutableStateOf("Fakt") }
        var source by remember { mutableStateOf<Long?>(null) }
        var editingTask by remember { mutableStateOf<Task?>(null) }
        var taskFromChat by remember { mutableStateOf<CapturedTask?>(null) }
        var action by remember { mutableStateOf("") }
        var exportConversation by remember { mutableStateOf<Long?>(null) }
        val savedTerms = remember(s.memories) {
            s.memories.asSequence().filter { it.kind.startsWith("Begriff",true) }
                .mapNotNull { savedTerm(it.text) }.distinctBy { entryKey(it.topic) }.toList()
        }
        var termQuiz by remember { mutableStateOf<List<StudyEntry>>(emptyList()) }
        fun testTerms() {
            termQuiz = savedTerms.shuffled().take(10)
            if(termQuiz.isNotEmpty()) dialog = "termQuiz"
        }
        val context=LocalContext.current
        val backupPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::restoreBackup) }
        val modelPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importModel) }
        val calendarPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importCalendar) }
        val documentPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importDocument) }
        var speechKind by remember { mutableStateOf("asr") }
        val speechPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { uri -> vm.importSpeech(uri,speechKind) } }
        val exportPicker=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let { uri -> vm.export(uri,exportConversation) } }
        val notifications=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if(it) vm.notice("Benachrichtigungen erlaubt") else vm.notice("Benachrichtigungen sind deaktiviert; Aufgaben bleiben in der App sichtbar") }
        var requestVoiceConversation by rememberSaveable { mutableStateOf(false) }
        val keyboard = LocalSoftwareKeyboardController.current
        val focus = LocalFocusManager.current
        fun openVoiceConversation() {
            focus.clearFocus()
            keyboard?.hide()
            vm.startVoiceConversation()
        }
        val microphone=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            when {
                !granted -> vm.notice("Mikrofonzugriff wurde nicht erlaubt")
                tab!=0 -> Unit
                requestVoiceConversation -> openVoiceConversation()
                else -> vm.record()
            }
        }
        val wakeMicrophone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) vm.setWakeEnabled(true) else vm.notice("Mikrofonzugriff für „Hey Jarvis“ wurde nicht erlaubt.")
        }
        fun toggleWake(enabled: Boolean) {
            if (!enabled || context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                vm.setWakeEnabled(enabled)
            } else {
                wakeMicrophone.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        val chatVisible = tab == 0 && dialog == null
        LifecycleResumeEffect(chatVisible) {
            vm.setWakeChatVisible(chatVisible)
            onPauseOrDispose { vm.setWakeChatVisible(false) }
        }
        fun startMic(conversation: Boolean = false) {
            if(s.recording && !conversation) {
                vm.finishVoiceInput()
            } else if(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED) {
                if(conversation) openVoiceConversation() else vm.record()
            } else {
                requestVoiceConversation = conversation
                microphone.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        LaunchedEffect(tab) {
            if(tab!=0) vm.endVoiceConversation()
        }
        fun requestExport(id: Long?) { exportConversation=id; dialog="export" }
        val clock by produceState(ZonedDateTime.now()) {
            while(true) { value=ZonedDateTime.now(); delay(15_000) }
        }
        Scaffold(
            topBar={ Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(horizontal=22.dp,vertical=12.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Surface(color=panel,shape=RoundedCornerShape(14.dp),modifier=Modifier.size(42.dp)) { Box(contentAlignment=Alignment.Center) { Text("J",fontSize=24.sp,color=blue,fontWeight=FontWeight.Bold) } }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) { Text("JARVIS",fontWeight=FontWeight.Bold,fontSize=21.sp,letterSpacing=3.sp); Text(deviceDate(clock),fontSize=10.sp,color=muted,maxLines=2) }
                    Surface(color=Color(0xFF12332D),shape=RoundedCornerShape(30.dp)) { Text("●  OFFLINE",Modifier.padding(horizontal=10.dp,vertical=7.dp),color=Color(0xFF8CE0C1),fontSize=10.sp,fontWeight=FontWeight.Bold) }
                }
            } },
            bottomBar={ NavigationBar(containerColor=panel,tonalElevation=0.dp) {
                val items=listOf("Chat" to Icons.Outlined.ChatBubbleOutline,"Gedächtnis" to Icons.Outlined.Psychology,"Aufgaben" to Icons.Outlined.CheckCircleOutline,"Bücher" to Icons.Outlined.MenuBook,"Lernen" to Icons.Outlined.School,"Optionen" to Icons.Outlined.Tune)
                items.forEachIndexed { i,p -> NavigationBarItem(selected=tab==i,onClick={tab=i},enabled=s.ready,icon={Icon(p.second,contentDescription=p.first,modifier=Modifier.size(22.dp))},label={Text(p.first,fontSize=9.sp,maxLines=1)},colors=NavigationBarItemDefaults.colors(indicatorColor=Color(0xFF213C5D))) }
            } }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                if(s.busy) LinearProgressIndicator(Modifier.fillMaxWidth(),color=blue,trackColor=panel)
                Row(Modifier.fillMaxWidth().background(panel.copy(alpha=0.5f)).padding(horizontal=18.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text(s.status,Modifier.weight(1f),fontSize=11.sp,color=muted,maxLines=3,overflow=TextOverflow.Ellipsis)
                    if(s.busy || s.speaking) TextButton(onClick=vm::cancel,contentPadding=PaddingValues(horizontal=8.dp)) { Text("Stopp",fontSize=12.sp) }
                }
                if(!s.ready) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                        if(s.initializing) {
                            CircularProgressIndicator()
                            Text("Verschlüsselten Speicher öffnen …")
                        } else {
                            Text("Speicher konnte nicht gestartet werden",fontSize=22.sp,fontWeight=FontWeight.SemiBold)
                            Text("Deine vorhandenen Daten bleiben erhalten. Ein erneuter Versuch löscht weder Chats noch Modelle.",color=muted)
                            Text("Fehlercode: ${s.startupFailure ?: "STARTUP"}",fontSize=12.sp,color=muted)
                            Button(onClick=vm::retryStartup) { Text("Erneut versuchen") }
                            OutlinedButton(onClick={dialog="help"}) { Text("Anleitung öffnen") }
                            Text("Nach erfolgreichem Start kannst du ein Modell direkt in der App unter Optionen → GGUF importieren auswählen.",fontSize=13.sp,color=muted)
                        }
                    }
                }
                else when(tab) {
                    0 -> Chat(
                        s, vm, onMic = { startMic() }, onVoice = { startMic(conversation = true) },
                        onHistory = { dialog = "history" },
                        onMemory = {
                            source = it.id
                            memory = null
                            memoryKind = if (s.mode == TERM_MODE && it.role == "assistant") "Begriff" else "Fakt"
                            action = it.text
                            dialog = "memory"
                        },
                        onAction = { text -> editingTask = null; action = text; dialog = "task" },
                        onModel = { tab = 5 },
                        onWake = ::toggleWake,
                        onTaskFromMessage = { message ->
                            val now = ZonedDateTime.now()
                            val sentAt = Instant.ofEpochMilli(message.time).atZone(now.zone)
                            taskFromChat = taskIntent(message.text, sentAt)?.tasks?.singleOrNull()?.let { task ->
                                task.copy(reminder = task.reminder?.takeIf { it.instant().isAfter(now.toInstant()) })
                            }
                            dialog = "taskFromChat"
                        }
                    )
                    1 -> MemoryScreen(s,vm,onOpenChat={id -> vm.selectChat(id);tab=0},
                        onAdd={kind -> memory=null;memoryKind=kind;source=null;action="";dialog="memory"},
                        onEdit={memory=it;memoryKind=it.kind;source=it.source;action=it.text;dialog="memory"},
                        onTestTerms=if(savedTerms.isNotEmpty()) ::testTerms else null)
                    2 -> TasksScreen(s,vm,onAdd={editingTask=null;action="";dialog="task"},onEdit={t -> editingTask=t; action="";dialog="task"},onCalendar={dialog="calendar"},onNotify={if(Build.VERSION.SDK_INT>=33) notifications.launch(Manifest.permission.POST_NOTIFICATIONS) else vm.notice("Benachrichtigungen sind in den Android-Einstellungen verwaltbar")},onExact={if(Build.VERSION.SDK_INT>=31) context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:${context.packageName}")))})
                    3 -> LibraryScreen(s,vm,onImport={documentPicker.launch(arrayOf("application/pdf","text/plain"))})
                    4 -> LearningScreen(s,vm,termCount=savedTerms.size,onTestTerms=::testTerms,
                        onAdd={dialog="card"},onChat={vm.mode("Lernen");tab=0})
                    5 -> SettingsScreen(s,vm,onModel={modelPicker.launch(arrayOf("*/*"))},onSpeech={kind -> speechKind=kind; speechPicker.launch(arrayOf("*/*"))},onExport={requestExport(null)},onRestore={backupPicker.launch(arrayOf("application/json","text/plain","application/octet-stream"))},onDelete={dialog="wipe"},onHelp={dialog="help"},onLicenses={dialog="licenses"})
                }
            }
        }
        when(dialog) {
            "history" -> AlertDialog(onDismissRequest={dialog=null},title={Text("Gesprächsarchiv")},text={LazyColumn {
                items(s.conversations,key={it.id}) { c -> Row(verticalAlignment=Alignment.CenterVertically) {
                    TextButton(onClick={vm.selectChat(c.id);dialog=null},modifier=Modifier.weight(1f)) { Text(c.title,maxLines=2) }
                    IconButton(onClick={requestExport(c.id)},enabled=!s.busy){Icon(Icons.Outlined.FileDownload,"Gespräch exportieren")}
                    IconButton(onClick={action=c.id.toString();dialog="deleteChat"},enabled=!s.busy){Icon(Icons.Outlined.DeleteOutline,"Gespräch löschen")}
                } }
            }},confirmButton={TextButton(onClick={vm.newChat();dialog=null},enabled=!s.busy){Text("Neues Gespräch")}},dismissButton={TextButton(onClick={dialog=null}){Text("Schließen")}})
            "deleteChat" -> Confirm("Gespräch löschen?","Der Chat wird aus dem lokalen Archiv entfernt. Bereits gespeicherte Gedächtniseinträge bleiben erhalten.",onDismiss={dialog=null}) { vm.deleteChat(action.toLong());dialog=null }
            "memory" -> MemoryDialog(action,memoryKind,source,editing=memory!=null,onDismiss={dialog=null}) { text,kind ->
                vm.saveMemory(text,kind,source,memory?.id)
                dialog=null
            }
            "task" -> TaskDialog(action,onDismiss={dialog=null},existing=editingTask) { title,reminder,category ->
                vm.addTask(title,reminder,category,editingTask?.id)
                dialog=null
            }
            "taskFromChat" -> TaskDialog("", onDismiss={dialog=null}, prefill=taskFromChat) { title,reminder,category ->
                vm.saveTaskFromMessage(title,reminder,category)
                dialog=null
            }
            "calendar" -> Confirm("Kalender importieren","Wähle eine ICS-Datei oder einen ZIP-Kalenderexport. Die Termine ersetzen den letzten erfolgreichen Import.",onDismiss={dialog=null},label="Datei auswählen") {
                dialog=null
                calendarPicker.launch(arrayOf("*/*"))
            }
            "card" -> CardDialog(onDismiss={dialog=null}) { q,a -> vm.addCard(q,a);dialog=null }
            "termQuiz" -> {
                val questions = remember(termQuiz) { termQuiz.map { term ->
                    val answer = listOfNotNull(term.explanation,term.translation?.let { "**Übersetzung**\n$it" })
                        .joinToString("\n\n")
                    "Was bedeutet ${term.topic}?" to answer
                } }
                LearningQuiz(questions,onClose={dialog=null;termQuiz=emptyList()})
            }
            "export" -> Confirm("Unverschlüsselter Export","Die JSON-Datei enthält private Inhalte im Klartext. Wähle einen sicheren lokalen Speicherort. Das vollständige Exportformat enthält Chats, Gedächtnis, Aufgaben, Karten und Dokumenttext; keine Modelle oder Datenbankschlüssel.",onDismiss={dialog=null},label="Speicherort wählen") { dialog=null; exportPicker.launch("JARVIS-${LocalDate.now()}.json") }
            "wipe" -> Confirm("Alle lokalen Inhalte löschen?","Chats, Gedächtnis, Aufgaben, Lernkarten, Dokumenttexte und importierte Modelle werden aus dieser App gelöscht. Bereits exportierte Dateien bleiben bestehen.",onDismiss={dialog=null}) { vm.wipe();dialog=null }
            "licenses" -> {
                val text=remember { context.assets.list("")!!.filter { it.startsWith("LICENSE") }.joinToString("\n\n") { name -> name+"\n"+context.assets.open(name).bufferedReader().use { it.readText() } } }
                AlertDialog(onDismissRequest={dialog=null},title={Text("Open-Source-Lizenzen")},text={Text(text,Modifier.verticalScroll(rememberScrollState()),fontSize=11.sp)},confirmButton={TextButton(onClick={dialog=null}){Text("Schließen")}})
            }
            "help" -> AlertDialog(onDismissRequest={dialog=null},title={Text("Offline starten")},text={Column(Modifier.verticalScroll(rememberScrollState())) { Text(HELP,fontSize=13.sp,lineHeight=21.sp) }},confirmButton={TextButton(onClick={dialog=null}){Text("Verstanden")}})
        }
    }
}
@Composable private fun Page(title: String,subtitle: String,content: @Composable ColumnScope.()->Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        Text(title,fontSize=27.sp,fontWeight=FontWeight.SemiBold)
        if(subtitle.isNotBlank()) Text(subtitle,color=muted,fontSize=13.sp,lineHeight=20.sp)
        content(); Spacer(Modifier.height(10.dp))
    }
}
@Composable private fun InfoCard(title: String,text: String,icon: ImageVector=Icons.Outlined.Shield) {
    Surface(color=panel,shape=shape,modifier=Modifier.fillMaxWidth()) { Row(Modifier.padding(18.dp),horizontalArrangement=Arrangement.spacedBy(14.dp)) {
        Icon(icon,null,tint=blue,modifier=Modifier.size(22.dp))
        Column { Text(title,fontWeight=FontWeight.SemiBold,fontSize=14.sp); Spacer(Modifier.height(6.dp));Text(text,color=muted,fontSize=12.sp,lineHeight=19.sp) }
    } }
}
@Composable private fun Chat(
    s: UiState,
    vm: JarvisViewModel,
    onMic: () -> Unit,
    onVoice: () -> Unit,
    onHistory: () -> Unit,
    onMemory: (Message) -> Unit,
    onAction: (String) -> Unit,
    onModel: () -> Unit,
    onWake: (Boolean) -> Unit,
    onTaskFromMessage: (Message) -> Unit
) {
    val list=rememberLazyListState()
    LaunchedEffect(s.messages.size,s.streamed.length) { if(list.layoutInfo.totalItemsCount>0) list.scrollToItem(list.layoutInfo.totalItemsCount-1) }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically) {
            var modes by remember { mutableStateOf(false) }
            Box(Modifier.weight(1f)) {
                TextButton(onClick={modes=true}) { Text(s.mode); Icon(Icons.Outlined.ExpandMore,null) }
                DropdownMenu(expanded=modes,onDismissRequest={modes=false}) { listOf(TERM_MODE,"Gespräch","Lernen","Coach","Gewohnheiten").forEach { DropdownMenuItem(text={Text(it)},onClick={vm.mode(it);modes=false}) } }
            }
            IconButton(onClick=onHistory){Icon(Icons.Outlined.History,"Gesprächsarchiv")}
            IconButton(onClick=vm::newChat,enabled=!s.busy){Icon(Icons.Outlined.Add,"Neues Gespräch")}
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FilterChip(
                selected = s.wakeEnabled,
                onClick = { onWake(!s.wakeEnabled) },
                leadingIcon = { Icon(Icons.Outlined.Mic, null, modifier = Modifier.size(16.dp)) },
                label = { Text(if (s.wakeEnabled) "Hey Jarvis" else "Hey Jarvis aktivieren", fontSize = 12.sp) }
            )
            if (s.wakeEnabled) {
                Text(if (s.wakeListening) "Hört im Chat zu" else "Zuhören pausiert", fontSize = 11.sp, color = muted)
            }
        }
        LazyColumn(state=list,modifier=Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            if(s.messages.isEmpty()) item {
                Column(verticalArrangement=Arrangement.spacedBy(18.dp)) {
                    Text("Was steht an?",fontSize=33.sp,lineHeight=41.sp,fontWeight=FontWeight.Light)
                    if(s.model.isBlank()) {
                        InfoCard("Dein Modell fehlt noch","Importiere ein GGUF-Instruct-Modell. Erst dann kann JARVIS echte Antworten erzeugen.",Icons.Outlined.Memory)
                        Button(onClick=onModel,shape=RoundedCornerShape(12.dp)){Text("Modell einrichten")}
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        SuggestionChip(onClick={vm.draft("Welche Aufgaben sind offen?");vm.send()},label={Text("Offene Aufgaben",fontSize=12.sp)})
                        SuggestionChip(onClick={vm.draft("Was weißt du über mich?");vm.send()},label={Text("Mein Gedächtnis",fontSize=12.sp)})
                    }
                    val tasks=prioritizedTasks(s.tasks).take(2)
                    if(tasks.isNotEmpty()) { Text("ALS NÄCHSTES",fontSize=10.sp,letterSpacing=2.sp,color=muted); tasks.forEach { Text(it.title,fontSize=13.sp) } }
                }
            }
            items(s.messages,key={it.id}) { m ->
                Column(Modifier.fillMaxWidth(),horizontalAlignment=if(m.role=="user") Alignment.End else Alignment.Start) {
                    Text(if(m.role=="user") "DU" else "JARVIS",fontSize=9.sp,color=blue,letterSpacing=2.sp,modifier=Modifier.padding(bottom=7.dp))
                    Surface(color=if(m.role=="user") Color(0xFF1C3048) else panel,shape=shape) {
                        Column(Modifier.padding(16.dp)) {
                            androidx.compose.foundation.text.selection.SelectionContainer {
                                if(m.role=="assistant") FormattedReply(visibleReply(m.text).ifBlank { "Diese Antwort enthielt nur Ablagedaten." })
                                else Text(m.text,fontSize=15.sp,lineHeight=24.sp)
                            }
                            Row {
                                if (s.mode==TERM_MODE && m.role=="assistant") {
                                    TextButton(onClick={onMemory(m)},enabled=!s.busy){Text("Begriff merken",fontSize=12.sp)}
                                } else {
                                    IconButton(onClick={onMemory(m)},enabled=!s.busy,modifier=Modifier.size(34.dp)){Icon(Icons.Outlined.BookmarkBorder,"Im Gedächtnis speichern",modifier=Modifier.size(16.dp),tint=muted)}
                                }
                                if(m.role=="assistant") {
                                    IconButton(onClick={vm.speak(visibleReply(m.text))},enabled=!s.busy,modifier=Modifier.size(34.dp)){Icon(Icons.Outlined.VolumeUp,"Offline vorlesen",modifier=Modifier.size(16.dp),tint=muted)}
                                    val candidate=m.text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                                    if(candidate.startsWith("{") && candidate.endsWith("}")) TextButton(onClick={onAction(candidate)},enabled=!s.busy){Text("Aktion prüfen",fontSize=11.sp)}
                                }
                                if (m.role == "user") {
                                    TextButton(onClick = { onTaskFromMessage(m) }, enabled = !s.busy) {
                                        Icon(Icons.Outlined.PlaylistAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Als Aufgabe", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if(s.canContinue && !s.busy) item { OutlinedButton(onClick=vm::continueReply) { Text("Antwort fortsetzen") } }
            if(s.streamed.isNotEmpty()) item { Surface(color=panel,shape=shape) { Box(Modifier.padding(16.dp)) { FormattedReply(s.streamed) } } }
            if(s.audioStatus.isNotEmpty()) item { Text(s.audioStatus,color=MaterialTheme.colorScheme.error,fontSize=12.sp) }
            if(s.sources.isNotEmpty()) item { Column(verticalArrangement=Arrangement.spacedBy(6.dp)) { Text("ABGERUFENE QUELLEN",fontSize=10.sp,color=blue,letterSpacing=1.sp);s.sources.forEach { Text(it.citation,color=muted,fontSize=11.sp) } } }
        }
        if(s.voiceConversation) {
            val level by vm.voiceLevel.collectAsStateWithLifecycle()
            val transcript by vm.voiceTranscript.collectAsStateWithLifecycle()
            VoiceConversationPanel(
                listening=s.recording,
                speaking=s.speaking,
                level=level,
                transcript=transcript,
                onFinishInput=vm::finishVoiceInput,
                onEnd=vm::endVoiceConversation
            )
        }
        Row(Modifier.padding(horizontal=14.dp,vertical=10.dp).fillMaxWidth(),verticalAlignment=Alignment.Bottom,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value=s.draft,onValueChange=vm::draft,modifier=Modifier.weight(1f),placeholder={Text(if(s.mode==TERM_MODE) "Begriff eingeben" else "Nachricht schreiben",fontSize=13.sp)},shape=RoundedCornerShape(22.dp),maxLines=5,enabled=!s.busy)
            if(!s.voiceConversation) {
                FilledTonalIconButton(onClick=onMic,enabled=!s.busy||s.recording,modifier=Modifier.size(48.dp)) {
                    Icon(if(s.recording) Icons.Outlined.Stop else Icons.Outlined.Mic,
                        if(s.recording) "Diktat abschließen" else "Nachricht diktieren")
                }
                VoiceConversationButton(enabled=!s.busy,onStart=onVoice)
            }
            FilledIconButton(onClick=vm::send,enabled=!s.busy&&s.draft.isNotBlank(),modifier=Modifier.size(45.dp)){Icon(Icons.Outlined.ArrowUpward,"Senden")}
        }
    }
}
@Composable private fun MemoryScreen(s: UiState,vm: JarvisViewModel,onOpenChat: (Long)->Unit,onAdd: (String)->Unit,onEdit: (Memory)->Unit,onTestTerms: (() -> Unit)?) {
    var section by rememberSaveable { mutableStateOf("Persönlich") }
    var query by rememberSaveable { mutableStateOf("") }
    val termsOnly=section=="Begriffe"
    val entries=remember(s.memories,termsOnly) {
        s.memories.filter { it.kind.startsWith("Begriff",true)==termsOnly }
            .map { it to if(termsOnly) savedTerm(it.text) else null }
    }
    Page("Gedächtnis","") {
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            for(label in listOf("Persönlich","Begriffe")) {
                FilterChip(section==label,onClick={section=label;query=""},label={Text(label)})
            }
        }
        OutlinedTextField(query,{query=it},label={Text(if(termsOnly) "Begriff suchen" else "Eintrag suchen")},
            modifier=Modifier.fillMaxWidth(),singleLine=true)
        Button(onClick={onAdd(if(termsOnly) "Begriff" else "Fakt")},enabled=!s.busy) {
            Icon(Icons.Outlined.Add,null)
            Text(if(termsOnly) "Begriff hinzufügen" else "Eintrag hinzufügen")
        }
        if(termsOnly && onTestTerms!=null) OutlinedButton(onClick=onTestTerms) { Text("Begriffe testen") }
        val results=entries.filter { (memory,term) ->
            if(term==null) compactFact(memory.text).contains(query,true)
            else listOfNotNull(term.topic,term.explanation,term.translation).any { it.contains(query,true) }
        }
        for((memory,term) in results) {
            val personal=if(termsOnly) memory.text else compactFact(memory.text)
            val split=personal.indexOf(':')
            val heading=term?.topic ?: if(!termsOnly && split in 1..35) personal.substring(0,split).trim() else memory.kind
            val detail=term?.explanation ?: when {
                termsOnly -> conciseTermDefinition("",memory.text) ?: "Ergänze eine kurze Erklärung."
                split in 1..35 -> personal.substring(split+1).trim()
                else -> personal
            }
            Surface(color=panel,shape=shape,modifier=Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(heading,fontWeight=FontWeight.SemiBold,fontSize=17.sp,color=blue)
                    Column(verticalArrangement=Arrangement.spacedBy(3.dp)) {
                        if(termsOnly) Text("Erklärung",fontSize=12.sp,color=muted)
                        FormattedReply(detail)
                    }
                    term?.translation?.let { translation ->
                        Column(verticalArrangement=Arrangement.spacedBy(3.dp)) {
                            Text("Übersetzung",fontSize=12.sp,color=muted)
                            Text(translation)
                        }
                    }
                    if(memory.source!=null) Text("Aus einem Chat",fontSize=11.sp,color=muted)
                    Row {
                        TextButton(onClick={onEdit(memory)},enabled=!s.busy){Text("Bearbeiten")}
                        TextButton(onClick={vm.deleteMemory(memory.id)},enabled=!s.busy){Text("Löschen")}
                    }
                }
            }
        }
        if(results.isEmpty()) Text(if(termsOnly) "Keine Begriffe gefunden." else "Keine persönlichen Einträge gefunden.",color=muted)
        if(query.isNotBlank()) TextButton(onClick={vm.search(query)},enabled=!s.busy){Text("Auch im Chatarchiv suchen")}
        if(query.isNotBlank()) s.searchResults.forEach { message ->
            TextButton(onClick={onOpenChat(message.conversation)}) { Text(visibleReply(message.text).take(180)) }
        }
    }
}
@Composable private fun TasksScreen(s: UiState,vm: JarvisViewModel,onAdd: ()->Unit,onEdit: (Task)->Unit,onCalendar: ()->Unit,onNotify: ()->Unit,onExact: ()->Unit) {
    val now by produceState(ZonedDateTime.now()) {
        while(true) { value=ZonedDateTime.now(); delay(15_000) }
    }
    Page("Aufgaben & Kalender",deviceDate(now)) {
        Button(onClick=onAdd,enabled=!s.busy){Icon(Icons.Outlined.Add,null);Text("Aufgabe hinzufügen")}
        Row { TextButton(onClick=onNotify){Text("Benachrichtigungen",fontSize=12.sp)};TextButton(onClick=onExact){Text("Exakte Alarme",fontSize=12.sp)} }
        if(!Reminders.exact(LocalContext.current)) InfoCard("Exakte Alarme nicht erlaubt","Erinnerungen können verspätet erscheinen. Erlaube exakte Alarme in Android. Bei erzwungenem App-Stopp bleiben Alarme bis zum nächsten Öffnen aus.",Icons.Outlined.Schedule)
        if(s.tasks.isEmpty()) Text("Noch keine Aufgaben.",color=muted)
        (prioritizedTasks(s.tasks)+s.tasks.filter(Task::done)).forEach { task -> Surface(color=panel,shape=shape,modifier=Modifier.fillMaxWidth()) { Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
            Checkbox(checked=task.done,onCheckedChange={if(!task.done) vm.taskDone(task.id)},enabled=!s.busy&&!task.done)
            Column(Modifier.weight(1f)) { Text(task.title,fontWeight=FontWeight.Medium);if(task.local.isNotEmpty()) Text(taskTime(task)?.let(::deviceDate) ?: task.local,fontSize=11.sp,color=muted);Text(task.category,fontSize=11.sp,color=muted) }
            IconButton(onClick={onEdit(task)},enabled=!s.busy){Icon(Icons.Outlined.Edit,"Aufgabe bearbeiten")}
            IconButton(onClick={vm.deleteTask(task.id)},enabled=!s.busy){Icon(Icons.Outlined.DeleteOutline,"Aufgabe löschen")}
        } } }
        HorizontalDivider(color=panel)
        Text("Importierter Kalender",fontSize=19.sp,fontWeight=FontWeight.Medium)
        OutlinedButton(onClick=onCalendar,enabled=!s.busy){Text("ICS oder Kalender-ZIP importieren")}
        if(s.calendar.isEmpty()) Text("Keine Termine für die nächsten 30 Tage.",color=muted,fontSize=13.sp)
        s.calendar.forEach { Text(it.label(now.zone),fontSize=14.sp) }
    }
}
@Composable private fun LibraryScreen(s: UiState,vm: JarvisViewModel,onImport: ()->Unit) {
    Page("Bibliothek","PDF und TXT lokal durchsuchen. Passende Textstellen werden vor einer KI-Antwort abgerufen; Seitenangaben kommen aus dem Dokument.") {
        Button(onClick=onImport,enabled=!s.busy){Icon(Icons.Outlined.UploadFile,null);Text("Dokument importieren")}
        var query by remember { mutableStateOf("") }
        OutlinedTextField(query,{query=it},label={Text("Textstellen suchen")},modifier=Modifier.fillMaxWidth(),trailingIcon={IconButton(onClick={vm.search(query)},enabled=!s.busy){Icon(Icons.Outlined.Search,"Suchen")}})
        s.documents.forEach { (id,title) -> Surface(color=panel,shape=shape) { Row(Modifier.fillMaxWidth().padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
            Icon(Icons.Outlined.Description,null,tint=blue);Text(title,Modifier.weight(1f).padding(12.dp),fontSize=14.sp); IconButton(onClick={vm.deleteDocument(id)},enabled=!s.busy){Icon(Icons.Outlined.DeleteOutline,"Dokument löschen")}
        } } }
        if(s.documents.isEmpty()) InfoCard("Dein Wissen, bei dir","Importierte Texte liegen ausschließlich in der verschlüsselten Datenbank. Bild-PDFs benötigen OCR; OCR ist noch nicht enthalten.",Icons.Outlined.MenuBook)
        s.sources.forEach { InfoCard(it.citation,it.text,Icons.Outlined.FormatQuote) }
    }
}
@Composable private fun LearningScreen(s: UiState,vm: JarvisViewModel,termCount: Int,onTestTerms: ()->Unit,onAdd: ()->Unit,onChat: ()->Unit) {
    Page("Lernen","") {
        Surface(color=panel,shape=shape,modifier=Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text("Begriffe",fontSize=19.sp,fontWeight=FontWeight.Medium)
                val summary=when(termCount) {
                    0 -> "Speichere zuerst einen Begriff im Gedächtnis."
                    1 -> "1 gespeicherter Begriff"
                    else -> "$termCount gespeicherte Begriffe"
                }
                Text(summary,fontSize=13.sp,color=muted)
                Button(onClick=onTestTerms,enabled=termCount>0) { Text("Begriffe testen") }
            }
        }
        Text("Lernkarten",fontSize=19.sp,fontWeight=FontWeight.Medium)
        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) { Button(onClick=onChat){Text("Lernassistent")};OutlinedButton(onClick=onAdd,enabled=!s.busy){Text("Neue Karte")} }
        val due=s.cards.count { it.due<=System.currentTimeMillis() }
        var quiz by remember { mutableStateOf<List<Card>?>(null) }
        OutlinedButton(onClick={
            val dueCards=s.cards.filter { it.due<=System.currentTimeMillis() }
            quiz=(dueCards.ifEmpty { s.cards }).shuffled().take(10)
        },enabled=s.cards.isNotEmpty()&&!s.busy) { Text("Lernkarten testen") }
        quiz?.let { cards ->
            val questions=remember(cards) { cards.map { it.question to it.answer } }
            LearningQuiz(questions,busy=s.busy,onReview={index,known -> vm.review(cards[index],known)},onClose={quiz=null})
        }
        InfoCard("$due Karten fällig · ${s.cards.size} insgesamt","Wiederholung nach 1, 3, 7, 14 und 30 Tagen. Bei einer Wissenslücke beginnt die Karte erneut.",Icons.Outlined.School)
        s.cards.forEach { card -> var reveal by remember(card.id,card.due) { mutableStateOf(false) }
            Surface(color=panel,shape=shape,modifier=Modifier.fillMaxWidth()) { Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text(card.question,fontWeight=FontWeight.Medium)
                Text(if(card.due<=System.currentTimeMillis()) "Jetzt fällig" else "Nächste Wiederholung: ${Instant.ofEpochMilli(card.due).atZone(ZoneId.systemDefault()).toLocalDate()}",color=blue,fontSize=11.sp)
                if(reveal) { FormattedReply(card.answer);Row { TextButton(onClick={vm.review(card,false)},enabled=!s.busy){Text("Noch unsicher")};TextButton(onClick={vm.review(card,true)},enabled=!s.busy){Text("Gewusst")} } }
                else TextButton(onClick={reveal=true}){Text("Antwort zeigen")}
                TextButton(onClick={vm.deleteCard(card.id)},enabled=!s.busy){Text("Karte löschen",fontSize=11.sp)}
            } }
        }
    }
}
@Composable private fun LearningQuiz(
    questions: List<Pair<String,String>>,
    busy: Boolean=false,
    onReview: (Int,Boolean)->Unit={ _,_ -> },
    onClose: ()->Unit
) {
    var index by remember(questions) { mutableIntStateOf(0) }
    var known by remember(questions) { mutableIntStateOf(0) }
    var answer by remember(questions,index) { mutableStateOf("") }
    var revealed by remember(questions,index) { mutableStateOf(false) }
    val question=questions.getOrNull(index)
    AlertDialog(
        onDismissRequest=onClose,
        title={Text(if(question==null) "Test abgeschlossen" else "Frage ${index+1} von ${questions.size}")},
        text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                if(question==null) Text("$known von ${questions.size} gewusst")
                else {
                    Text(question.first,fontWeight=FontWeight.SemiBold)
                    OutlinedTextField(answer,{answer=it},label={Text("Deine Antwort")},minLines=2,enabled=!revealed)
                    if(revealed) {
                        Text("Gespeicherte Antwort",fontWeight=FontWeight.SemiBold)
                        FormattedReply(question.second)
                        Text("Vergleiche deine Antwort und bewerte dich selbst.",fontSize=12.sp,color=muted)
                    }
                }
            }
        },
        confirmButton={
            when {
                question==null -> TextButton(onClick=onClose){Text("Fertig")}
                !revealed -> TextButton(onClick={revealed=true}){Text("Antwort vergleichen")}
                else -> TextButton(enabled=!busy,onClick={onReview(index,true);known++;index++}){Text("Gewusst")}
            }
        },
        dismissButton={
            if(question!=null && revealed) TextButton(enabled=!busy,onClick={onReview(index,false);index++}) { Text("Noch üben") }
            else if(question!=null) TextButton(onClick=onClose){Text("Beenden")}
        }
    )
}

@Composable private fun SettingsScreen(s: UiState,vm: JarvisViewModel,onModel: ()->Unit,onSpeech: (String)->Unit,onExport: ()->Unit,onRestore: ()->Unit,onDelete: ()->Unit,onHelp: ()->Unit,onLicenses: ()->Unit) {
    var context by remember(s.context) { mutableStateOf(s.context.toString()) }
    var threads by remember(s.threads) { mutableStateOf(s.threads.toString()) }
    var temp by remember(s.temperature) { mutableStateOf(s.temperature.toString()) }
    var tokens by remember(s.maxTokens) { mutableStateOf(s.maxTokens.toString()) }
    var prompt by remember(s.system) { mutableStateOf(s.system) }
    Page("Einstellungen","Keine Internetberechtigung. Keine Konten. Keine Cloud. Private Inhalte werden mit SQLCipher und einem Keystore-geschützten Schlüssel gespeichert.") {
        InfoCard(if(s.model.isBlank()) "Noch kein GGUF importiert" else s.modelName.ifBlank { "GGUF im privaten Speicher" },if(s.model.isBlank()) "Für kurze Wartezeiten: Qwen3-1.7B Q4_K_M, 2048 Kontexttokens und 4 Threads." else "Das Modell wird beim Senden geladen. Bei Speicherproblemen mit 2048 Kontexttokens und 4 Threads beginnen.",Icons.Outlined.Memory)
        Row { Button(onClick=onModel,enabled=!s.busy){Text("GGUF importieren")};TextButton(onClick=vm::releaseModel,enabled=!s.busy){Text("RAM freigeben")} }
        TextButton(onClick=onHelp){Text("Modell- und Sprachanleitung")}
        if(s.lastFirstText.isNotEmpty()) Text("Letzte Modellantwort · ${s.lastFirstText}",fontSize=12.sp,color=muted)
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Schnelle Antworten",fontSize=14.sp)
                Text("Weniger Eingabetokens und kürzere Datenauszüge",fontSize=12.sp,color=muted)
            }
            Switch(checked=s.quickMode,onCheckedChange=vm::quickMode,enabled=!s.busy)
        }
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Chatverlauf als Kontext verwenden",fontSize=14.sp)
                Text("Gespeichertes Gedächtnis kann JARVIS immer abrufen.",fontSize=12.sp,color=muted)
            }
            Switch(checked=s.chatContext,onCheckedChange=vm::chatContext,enabled=!s.busy)
        }
        TextButton(enabled=!s.busy,onClick={vm.saveSettings(2048,4,0.65f,256,s.system)}) { Text("Startwerte für kurze Wartezeit setzen") }
        Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(context,{context=it},label={Text("Kontext (1024–8192)",fontSize=11.sp)},modifier=Modifier.weight(1f),singleLine=true)
            OutlinedTextField(threads,{threads=it},label={Text("Threads (1–8)",fontSize=11.sp)},modifier=Modifier.weight(1f),singleLine=true)
        }
        Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(temp,{temp=it},label={Text("Temperatur (0–2)",fontSize=11.sp)},modifier=Modifier.weight(1f),singleLine=true)
            OutlinedTextField(tokens,{tokens=it},label={Text("Antworttokens",fontSize=11.sp)},modifier=Modifier.weight(1f),singleLine=true)
        }
        OutlinedTextField(prompt,{prompt=it},label={Text("Systemprompt · Basis v1")},modifier=Modifier.fillMaxWidth(),minLines=5,maxLines=10)
        Button(onClick={val c=context.toIntOrNull();val t=threads.toIntOrNull();val f=temp.replace(',','.').toFloatOrNull();val n=tokens.toIntOrNull();if(c!=null&&t!=null&&f!=null&&n!=null) vm.saveSettings(c,t,f,n,prompt) else vm.notice("Bitte gültige Zahlen eintragen")},enabled=!s.busy){Text("Einstellungen speichern")}
        HorizontalDivider(color=panel)
        Text("Offline-Sprache",fontSize=19.sp,fontWeight=FontWeight.Medium)
        if(s.audioStatus.isNotEmpty()) Text(s.audioStatus,fontSize=12.sp,color=MaterialTheme.colorScheme.error)
        Text("Diktate landen direkt im Eingabefeld. Tippe erneut auf das Mikrofon, um weiterzudiktieren.",fontSize=12.sp,color=muted)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            FilterChip(selected=s.speechLanguage=="de-DE",onClick={vm.speechLanguage("de-DE")},label={Text("Deutsch")},enabled=!s.busy)
            FilterChip(selected=s.speechLanguage=="en-US",onClick={vm.speechLanguage("en-US")},label={Text("Englisch")},enabled=!s.busy)
        }
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text("KI-Antworten automatisch vorlesen",Modifier.weight(1f),fontSize=13.sp)
            Switch(checked=s.autoSpeak,onCheckedChange=vm::autoSpeak,enabled=!s.busy)
        }
        val voiceLabel = if (s.usePiper) "Importierte Piper-Stimme" else s.systemVoice.ifBlank { "Android-Stimme · tief" }
        Text("Aktive Stimme · $voiceLabel",fontSize=13.sp)
        OutlinedButton(onClick=vm::findVoices,enabled=!s.busy){Text("Installierte Offline-Stimmen anzeigen")}
        if (s.usePiper || s.systemVoice.isNotBlank()) {
            TextButton(onClick={vm.systemVoice("")},enabled=!s.busy){Text("Tiefe Android-Stimme verwenden")}
        }
        s.availableVoices.forEach { voice ->
            TextButton(onClick={vm.systemVoice(voice)},enabled=!s.busy){Text(voice)}
        }
        TextButton(onClick={vm.speak(if(s.speechLanguage=="en-US") "Hello, I am Jarvis. How can I help?" else "Hallo, ich bin Jarvis. Wie kann ich helfen?")},enabled=!s.busy){Text("Stimme testen")}
        if (s.useWhisper) {
            TextButton(onClick=vm::useAndroidRecognition,enabled=!s.busy){Text("Android-Erkennung statt Whisper verwenden")}
        }
        OutlinedButton(onClick={onSpeech("asr")},enabled=!s.busy){Text("Optionales Whisper-ZIP importieren")}
        if (s.piperInstalled && !s.usePiper) {
            TextButton(onClick=vm::useImportedPiper,enabled=!s.busy){Text("Importierte Piper-Stimme verwenden")}
        }
        OutlinedButton(onClick={onSpeech("tts")},enabled=!s.busy){Text("Piper-Stimme importieren (.tar.bz2 / ZIP)")}
        HorizontalDivider(color=panel)
        val activity=LocalActivity.current as? MainActivity
        var appLock by remember { mutableStateOf(activity?.lockEnabled()==true) }
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text("App mit Biometrie / Gerätesperre schützen",Modifier.weight(1f),fontSize=13.sp)
            Switch(checked=appLock,onCheckedChange={ enabled -> activity?.changeLock(enabled) { appLock=it } })
        }
        Text("Deine Daten",fontSize=19.sp,fontWeight=FontWeight.Medium)
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Automatisch aus dem Chat speichern",fontSize=14.sp)
                Text("Erkannte persönliche Angaben, konkrete Aufgaben und erklärte Begriffe",fontSize=12.sp,color=muted)
            }
            Switch(checked=s.autoSave,onCheckedChange=vm::autoSave,enabled=!s.busy)
        }
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text("Im Chat an offene Aufgaben erinnern",Modifier.weight(1f),fontSize=13.sp)
            Switch(checked=s.taskNudges,onCheckedChange=vm::taskNudges,enabled=!s.busy)
        }
        OutlinedButton(onClick=onRestore,enabled=!s.busy){Text("JARVIS-Sicherung importieren")}
        OutlinedButton(onClick=onExport,enabled=!s.busy){Text("Alle Inhalte als JSON exportieren")}
        TextButton(onClick=onDelete,enabled=!s.busy){Text("Alle lokalen Inhalte löschen",color=MaterialTheme.colorScheme.error)}
        TextButton(onClick=onLicenses){Text("Open-Source-Lizenzen")}
        Text("JARVIS ${BuildConfig.VERSION_NAME} · arm64-v8a\nGeräteprüfung auf dem Galaxy S24 Ultra steht noch aus. Keine Modelle enthalten.",fontSize=10.sp,color=muted)
    }
}
@Composable private fun Confirm(title: String,text: String,onDismiss: ()->Unit,label: String="Löschen",confirm: ()->Unit) {
    AlertDialog(onDismissRequest=onDismiss,title={Text(title)},text={Text(text)},confirmButton={TextButton(onClick=confirm){Text(label)}},dismissButton={TextButton(onClick=onDismiss){Text("Abbrechen")}})
}
@Composable private fun MemoryDialog(initial: String,initialKind: String,source: Long?,editing: Boolean,onDismiss: ()->Unit,onSave: (String,String)->Unit) {
    val initiallyTerm=initialKind.startsWith("Begriff",true)
    val existingTerm=remember(initial) { savedTerm(initial) }
    var personal by remember(initial,initiallyTerm) {
        mutableStateOf(if(initiallyTerm) existingTerm?.explanation ?: compactFact(initial) else compactFact(initial))
    }
    var topic by remember(initial) { mutableStateOf(existingTerm?.topic.orEmpty()) }
    var definition by remember(initial) { mutableStateOf(existingTerm?.explanation ?: if(editing && initiallyTerm) initial else "") }
    var translation by remember(initial) { mutableStateOf(existingTerm?.translation.orEmpty()) }
    var term by remember(initialKind) { mutableStateOf(initiallyTerm) }
    val title=when {
        term && editing -> "Begriff bearbeiten"
        term -> "Begriff hinzufügen"
        editing -> "Eintrag bearbeiten"
        else -> "Eintrag hinzufügen"
    }
    AlertDialog(
        onDismissRequest=onDismiss,title={Text(title)},
        text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    FilterChip(!term,onClick={term=false},label={Text("Persönlich")})
                    FilterChip(term,onClick={term=true},label={Text("Begriff")})
                }
                if(term) {
                    OutlinedTextField(topic,{topic=it},label={Text("Begriff")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    OutlinedTextField(definition,{definition=it},label={Text("Kurze Erklärung")},minLines=2,maxLines=6,modifier=Modifier.fillMaxWidth())
                    OutlinedTextField(translation,{translation=it},label={Text("Übersetzung (optional)")},maxLines=3,modifier=Modifier.fillMaxWidth())
                    if(definition.isBlank() && topic.isNotBlank() && initial.isNotBlank()) {
                        val suggestion=remember(initial,topic) { conciseTermDefinition(topic,initial) }
                        if(suggestion!=null) TextButton(onClick={definition=suggestion}) { Text("Definition aus der Antwort übernehmen") }
                    }
                } else OutlinedTextField(personal,{personal=it},label={Text("Persönliche Angabe")},minLines=2,maxLines=7)
                if(source!=null) Text("Aus einem Chat",fontSize=11.sp,color=muted)
            }
        },
        confirmButton={
            TextButton(enabled=if(term) topic.isNotBlank()&&definition.isNotBlank() else personal.isNotBlank(),onClick={
                if(term) onSave(StudyEntry(topic,definition,translation).storageText(),"Begriff")
                else onSave(compactFact(personal),if(initiallyTerm) "Fakt" else initialKind)
            }) { Text("Speichern") }
        },
        dismissButton={TextButton(onClick=onDismiss){Text("Abbrechen")}}
    )
}
@Composable private fun TaskDialog(json: String,onDismiss: ()->Unit,existing: Task?=null,prefill: CapturedTask?=null,onSave: (String,ReminderAction?,String)->Unit) {
    val proposal=remember(json,prefill) {
        prefill?.reminder ?: json.takeIf(String::isNotBlank)?.let {
            runCatching { ReminderAction.parse(it,Instant.MIN) }.getOrNull()
        }
    }
    val local=remember(existing,proposal) {
        existing?.local?.takeIf(String::isNotBlank)?.let(LocalDateTime::parse) ?: proposal?.local
    }
    var setReminder by remember { mutableStateOf(local!=null || json.isNotBlank()) }
    var title by remember { mutableStateOf(existing?.title ?: prefill?.title ?: proposal?.title.orEmpty()) }
    var date by remember { mutableStateOf((local?.toLocalDate() ?: LocalDate.now().plusDays(1)).toString()) }
    var time by remember { mutableStateOf(local?.toLocalTime()?.format(DateTimeFormatter.ofPattern("HH:mm")) ?: "17:00") }
    var zone by remember { mutableStateOf(existing?.zone ?: proposal?.zone?.id ?: ZoneId.systemDefault().id) }
    var repeat by remember { mutableStateOf(existing?.repeat ?: proposal?.repeat ?: "none") }
    var category by remember { mutableStateOf(existing?.category ?: "Allgemein") }
    var error by remember { mutableStateOf(if(json.isNotBlank()&&proposal==null) "Bitte trage Titel und Uhrzeit ein." else "") }
    AlertDialog(onDismissRequest=onDismiss,title={Text(if(existing==null) "Aufgabe hinzufügen" else "Aufgabe bearbeiten")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(title,{title=it},label={Text("Aufgabe")},maxLines=3)
            OutlinedTextField(category,{category=it},label={Text("Kategorie")},singleLine=true)
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("Erinnerung mit Datum und Uhrzeit",Modifier.weight(1f))
                Switch(checked=setReminder,onCheckedChange={setReminder=it;error=""})
            }
            if(setReminder) {
                OutlinedTextField(date,{date=it},label={Text("Datum · JJJJ-MM-TT")},singleLine=true)
                OutlinedTextField(time,{time=it},label={Text("Uhrzeit · HH:mm")},singleLine=true)
                OutlinedTextField(zone,{zone=it},label={Text("Zeitzone")},singleLine=true)
                Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                    listOf("none" to "Einmal","daily" to "Täglich","weekly" to "Wöchentlich").forEach { (key,label) ->
                        FilterChip(selected=repeat==key,onClick={repeat=key},label={Text(label,fontSize=10.sp)})
                    }
                }
            }
            if(error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error,fontSize=11.sp)
        }
    },confirmButton={TextButton(enabled=title.isNotBlank(),onClick={
        try {
            require(title.trim().length <= 200) { "Die Aufgabe darf maximal 200 Zeichen lang sein." }
            val reminder = if(setReminder) ReminderAction.parse(JSONObject().put("action","reminder")
                .put("title",title).put("localDateTime","${date}T${time}").put("zone",zone).put("repeat",repeat).toString()) else null
            onSave(title,reminder,category)
        } catch(e: Exception) { error=e.message ?: "Bitte Datum und Uhrzeit prüfen." }
    }) { Text("Speichern") }},dismissButton={TextButton(onClick=onDismiss){Text("Abbrechen")}})
}
@Composable private fun CardDialog(onDismiss: ()->Unit,onSave: (String,String)->Unit) {
    var q by remember { mutableStateOf("") };var a by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest=onDismiss,title={Text("Neue Lernkarte")},text={Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(q,{q=it},label={Text("Frage / Active Recall")},minLines=2,maxLines=5)
        OutlinedTextField(a,{a=it},label={Text("Überprüfte Antwort")},minLines=3,maxLines=6)
    }},confirmButton={TextButton(onClick={onSave(q,a)},enabled=q.isNotBlank()&&a.isNotBlank()){Text("Speichern")}},dismissButton={TextButton(onClick=onDismiss){Text("Abbrechen")}})
}
private const val HELP="""1 · GGUF-Modell
Lade ein Qwen3.5-4B-GGUF in Q4_K_M herunter. Für 8B teste Qwen3-8B Q4_K_M mit 2048 Kontexttokens und 4 Threads. Prüfe den SHA-256-Wert des Anbieters. Es muss ein vollständiges Textmodell mit Chattemplate sein, kein mmproj und keine einzelne Datei eines Split-Modells.
Übertrage die Datei per USB auf dein Smartphone. Wähle „GGUF importieren“. Für das Modell und die Kopie im privaten App-Speicher wird ausreichend freier Speicher benötigt. Die App lädt nichts herunter.
Starte mit 4096 Kontexttokens, 6 Threads und 512 Antworttokens. Bei Speichermangel Kontext oder Modellgröße reduzieren. Längere Chats können den Kontext füllen; starte dann ein neues Gespräch. Das Archiv bleibt erhalten. Nur die letzten 24 Nachrichten werden übergeben. Die Berechnung endet beim Verlassen der App.

2 · Spracheingabe
Tippe im Chat auf das Mikrofon und erlaube den Zugriff. Android benötigt eine lokale Spracherkennung mit heruntergeladener Sprache. Alternativ unterstützt Sherpa-ONNX 1.12.20 lokale Whisper-Modelle. Bereite ein multilingual-whisper-tiny/base-Paket nach der Sherpa-Dokumentation vor. ZIP-Inhalt in einem Ordner: encoder.int8.onnx, decoder.int8.onnx, tokens.txt. Falls die Originalnamen Modellpräfixe enthalten, benenne die beiden ONNX-Dateien entsprechend um. Englische .en-Modelle sind nicht für Deutsch geeignet. ZIP importieren, Mikrofon erlauben, Aufnahme starten und erneut tippen zum Beenden (maximal 45 Sekunden). Das Diktat erscheint direkt im Eingabefeld.

3 · Sprachausgabe
Die App liest Antworten mit einer lokalen Android-Stimme automatisch vor. Unter Optionen kannst du die Stimme auswählen, testen und automatisches Vorlesen ausschalten. Für eine männliche Stimme lade das Sherpa-Piper-Paket Thorsten Medium und importiere die tar.bz2-Datei direkt unter Optionen. ZIP-Dateien mit ONNX-Modell, tokens.txt und espeak-ng-data/ werden ebenfalls unterstützt. Ein beliebiges Piper-ONNX allein reicht nicht. Beachte die eigene Lizenz des Stimm-Modells. Vorlesen startet über das Lautsprechersymbol, Stopp beendet es.

4 · Aufgaben und Quellen
Erlaube Benachrichtigungen und gegebenenfalls exakte Alarme. Samsung kann bei Energiesparregeln Ausführungen verzögern. Nach erzwungenem Stopp die App erneut öffnen. Aufgaben ohne exakte Berechtigung nutzen einen ungenauen Alarm und WorkManager als Fallback.
PDF- und TXT-Text wird verschlüsselt gespeichert. Gescannten PDFs fehlt oft eine Textebene; OCR ist noch nicht enthalten. Angezeigte Fundstellen belegen nur den importierten Text, nicht automatisch die Richtigkeit einer KI-Antwort.

5 · Schutz und Grenzen
Android-Backups und Geräteübertragung sind ausgeschlossen. Screenshots sind gesperrt. Der JSON-Export ist absichtlich unverschlüsselt; wähle einen sicheren lokalen Ort. Die Dateiauswahl kann auch Anbieter anderer installierter Apps anzeigen: Wähle für vollständig lokale Abläufe den Gerätespeicher. Es gibt keinen Cloud-Fallback, keine Websuche und keine automatische Ausführung von Modellaktionen.
Diese erste Version muss mit deinem Modell und deinen Sprachpaketen auf dem S24 Ultra getestet werden. Automatische Faktenextraktion, automatische Lernbewertung, morgendliche Übersichten, Abendreflexionsalarme, semantische Suche, OCR und Wake Word sind noch nicht implementiert.
"""
