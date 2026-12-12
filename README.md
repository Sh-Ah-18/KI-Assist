# KI-Assist · JARVIS für Android

Native, private Android-App in Kotlin/Jetpack Compose mit einer echten llama.cpp-JNI-Anbindung. Keine Internetberechtigung, kein Backend, keine Cloud-APIs, kein Konto und keine simulierten Antworten. Zielgerät: Samsung Galaxy S24 Ultra, Snapdragon 8 Gen 3, arm64-v8a.

Die Geräteleistung, Sprachqualität und Erinnerungszustellung müssen auf dem S24 Ultra geprüft werden. Der Prüfstand der bisherigen Release-APK steht in [docs/VALIDATION-0.1.1.md](docs/VALIDATION-0.1.1.md).

## JARVIS Assistent 0.1.9

[ARM64-APK herunterladen](downloads/JARVIS-0.1.9-assistent-arm64.apk) · [SHA-256-Prüfsumme](downloads/SHA256SUMS-0.1.9-assistent.txt)

Die APK aktualisiert **JARVIS Assistent 0.1.8** mit derselben Paket-ID und derselben Signatur.

- Das lokale Modell kann für frei formulierte Anfragen eine App-Aktion samt Feldern auswählen. Die App prüft die Anfrage und bestätigt beim Speichern den tatsächlichen Eintrag. Direkte Aktionen wie einfache Aufgaben und bekannte Profilfragen bleiben auch ohne geladenes Modell verfügbar.
- Frühere Chatnachrichten werden standardmäßig bei Modellantworten ausgelassen. Passende Einträge aus dem Gedächtnis bleiben für die aktuelle Anfrage verfügbar. Unter **Optionen** lässt sich Chatkontext bei Bedarf aktivieren.
- Gespeicherte Begriffe zeigen die Erklärung und, falls vorhanden, die Übersetzung. Unter **Lernen** lassen sie sich wie Lernkarten durchgehen. Eigene Lernkarten bleiben separat verfügbar.
- **Hey Jarvis** lässt sich mit Mikrofonfreigabe für den geöffneten Chat aktivieren. Wenn die lokale Android-Spracherkennung verfügbar ist, startet der Ruf eine Sprachrunde oder sendet den direkt folgenden Auftrag.
- **Optionen** zeigt die Zeiten für Modellstart, Kontextaufbau und Eingabeverarbeitung. Bei einem kurzen App-Wechsel kann das geladene Modell bis zu 45 Sekunden im Arbeitsspeicher bleiben. Eine Sperre oder Speicherdruck gibt den Speicher frei.

## JARVIS Assistent 0.1.8

[ARM64-APK herunterladen](downloads/JARVIS-0.1.8-assistent-arm64.apk) · [SHA-256-Prüfsumme](downloads/SHA256SUMS-0.1.8-assistent.txt)

Die APK aktualisiert **JARVIS Assistent 0.1.7** mit derselben Paket-ID und derselben Signatur.

- „Was muss ich bis Montag vorbereiten?“ liefert eine kurze Zusammenfassung zum Lesen und Vorlesen. Für eine ausführliche Übersicht funktioniert „Welche Termine habe ich am Montag?“.
- JARVIS speichert konkrete Aufgaben lokal auch bei deaktivierter automatischer Ablage, wenn du ausdrücklich darum bittest. Bei einem offenen Wunsch wie „Kannst du eine Aufgabe anlegen?“ fragt JARVIS nach dem Titel. Antworte mit dem Titel oder sage „Abbrechen“.
- **Als Aufgabe** unter einer eigenen Nachricht öffnet ein bearbeitbares Formular. Eine spätere Erinnerung zu einer gleichnamigen offenen Aufgabe ohne Datum ergänzt den vorhandenen Eintrag.

## JARVIS Assistent 0.1.7

[ARM64-APK herunterladen](downloads/JARVIS-0.1.7-assistent-arm64.apk) · [SHA-256-Prüfsumme](downloads/SHA256SUMS-0.1.7-assistent.txt)

Die APK lässt sich direkt über **JARVIS Assistent 0.1.6** installieren. Android übernimmt dabei Chats, lokale Daten, Einstellungen und importierte Modelle.

- Kalenderfragen wie „Was muss ich bis Montag alles vorbereiten?“ zeigen die passenden Termine bis einschließlich Montag und offene Aufgaben mit Frist im Zeitraum. JARVIS erstellt diese Antwort direkt aus den lokalen Daten. Konkrete Aufgaben aus gesprochenen Sätzen landen in der Aufgabenliste. Erinnerungen brauchen einen eindeutigen Zeitpunkt.
- JARVIS ordnet erkannte Begriffsfragen dem passenden Begriff zu und speichert eine kurze Definition. Lernkarten entstehen im Chat auf ausdrücklichen Wunsch. Die bisherige Sammlung lässt sich weiter unter **Lernen** bearbeiten.
- Im Sprachmodus sammelt die App erkannte Abschnitte über Sprechpausen hinweg. Die Nachricht wird durch Tippen auf **Aufnahme senden** abgeschickt. Piper bereitet weitere Abschnitte bereits während der Wiedergabe vor.
- Das Modell erhält einen begrenzten Gesprächsausschnitt und verarbeitet kürzere Eingaben im Schnellmodus. **Optionen** zeigt die Zeit für Modellstart, Eingabeverarbeitung und den ersten sichtbaren Text an.

## JARVIS Assistent 0.1.6

[ARM64-APK herunterladen](downloads/JARVIS-0.1.6-assistent-arm64.apk) · [SHA-256-Prüfsumme](downloads/SHA256SUMS-0.1.6-assistent.txt)

**JARVIS Assistent** lässt sich neben **JARVIS Test 0.1.5** installieren. Der bisherige Signierschlüssel stand für diesen Build nicht zur Verfügung. In der alten App unter **Optionen → Alle Inhalte als JSON exportieren** sichern und die Datei in der neuen App unter **Optionen → JARVIS-Sicherung importieren** öffnen. Das Backup übernimmt Chats, Gedächtnis, Aufgaben, Kalender, Lernkarten und Dokumenttext. GGUF- und Piper-Dateien werden separat importiert.

- Direkte Fragen wie „Was studiere ich?“ werden aus dem lokalen Gedächtnis beantwortet. Erkannte persönliche Angaben lassen sich als kurze Einträge wie **Studium · Informatik** anzeigen. Begriffe haben einen eigenen Titel und eine kurze Definition, auch wenn sie in einer längeren Antwort oder Tabelle erklärt wurden. Erkennbare Ablagezeilen wie `F|` und `T|` bleiben außerhalb des sichtbaren Chats und der Sprachausgabe.
- Uhrzeit und Datum kommen vom Gerät. „Vergiss nicht, TI hochzuladen“ legt eine offene Aufgabe an. Für eine Android-Erinnerung benötigt JARVIS eine eindeutige Uhrzeit. Offene Aufgaben können einmal am Tag als kurzer Hinweis im Chat erscheinen. Unter **Optionen** lässt sich der Hinweis ausschalten.
- Das Wellen-Symbol öffnet den Sprachmodus mit einem beleuchteten Kreis. Der Chat bleibt zu sehen. JARVIS sendet erkannte Äußerungen direkt, antwortet und hört anschließend erneut zu. Das Diktat für den Textentwurf ist separat verfügbar.
- Piper richtet den Audiopuffer an vollständigen PCM-Frames aus. Das behebt die Ursache von `Invalid audio buffer size` bei Stimmen mit ungerader berechneter Puffergröße.
- Bei langen Chats kürzt die App ältere Gesprächsrunden im Modellkontext. Ein erreichtes Antwortlimit bleibt sichtbar und die Antwort kann fortgesetzt werden. Solange die App sichtbar ist, bleibt der Bildschirm während der Generierung an.
- **Aufgaben** importiert ICS-Dateien und Kalender-ZIP-Exporte. Einzelne fehlerhafte oder nicht unterstützte Termine werden übersprungen und gezählt. Der bisherige Kalender wird erst nach einem erfolgreichen Import ersetzt.

## JARVIS Test 0.1.5

[ARM64-Test-APK herunterladen](downloads/JARVIS-0.1.5-test-arm64.apk) · [SHA-256-Prüfsumme](downloads/SHA256SUMS-0.1.5-test.txt)

Über **JARVIS Test 0.1.4** installieren. Die Test-App verwendet dieselbe Paket-ID und Signatur.

- Piper verwendet die native Erzeugung ohne Kotlin-Callback und spielt PCM16 ab. Bereits importierte Stimmen lassen sich unter **Optionen → Importierte Piper-Stimme verwenden** wieder auswählen. Bei einem Fehler zeigt der Chat den Grund an, soweit der Audioprozess ihn melden kann, und versucht die Android-Stimme für diese Antwort.
- Automatisches Vorlesen gibt abgeschlossene Sätze oder Abschnitte aus, während die Antwort noch entsteht. Tabellen und Codeblöcke verbleiben im Chat. Das LLM bleibt beim Vorlesen geladen.
- **Optionen** zeigt nach einer Antwort die Zeit bis zum ersten Text. Bei einem Modellstart wird auch die Zeit bis zum Ende des Ladepfads angezeigt. Die Engine verwendet bereits berechnete gemeinsame Prompt-Abschnitte wieder, wenn der Modellkontext dies zulässt. Der Schnellmodus hält den beigefügten Datenkontext kürzer.
- Bei aktivem **Automatisch aus dem Chat speichern** kann das Modell relevante Inhalte aus dem Gespräch markieren. Persönliche Angaben und Aufgaben brauchen dafür eine passende Aussage aus der Nutzernachricht. Erläuterte Begriffe und Lernkarten können auch aus der Antwort entstehen. Eine Uhrzeit für eine Erinnerung wird aus dem zitierten Text übernommen.
- Unter **Lernen → Begriffe testen** werden bis zu zehn vorhandene Karten abgefragt. Gib deine Antwort ein, vergleiche sie mit der gespeicherten Lösung und bewerte die Wiederholung. Aus vorhandenen, eindeutig beschrifteten Begriffseinträgen ergänzt das Update einmalig fehlende Karten.
- Der Chat stellt Überschriften, Hervorhebungen, Listen, Codeblöcke und Markdown-Tabellen formatiert dar. Breite Tabellen lassen sich horizontal scrollen.

Geprüft sind der ARM64-Build, die Update-Signatur, 44 JVM-Tests und Android Lint. Der callbackfreie Sherpa-Aufruf hat mit Thorsten Medium im Linux-JNI-Test für zwei Sätze Audiodaten mit 22.050 Hz erzeugt. Tempo, Wiedergabe und UI auf dem S24 Ultra stehen noch zur Geräteprüfung aus.

## JARVIS Test 0.1.4

[ARM64-Test-APK herunterladen](downloads/JARVIS-0.1.4-test-arm64.apk) · [SHA-256-Prüfsumme](downloads/SHA256SUMS-0.1.4-test.txt)

Über **JARVIS Test 0.1.3** installieren. Die Test-App verwendet dieselbe Paket-ID und Signatur.

- Aufnahme und Vorlesen laufen in einem eigenen privaten App-Prozess. Stirbt der Audioprozess, meldet der Chat den Fehler. Bei Piper versucht JARVIS die Wiedergabe mit der lokalen Android-Stimme. Nach einem Whisper-Fehler nutzt der nächste Mikrofontipp die Android-Erkennung. Importierte Stimmen bleiben für einen erneuten Versuch verfügbar.
- Vor Piper und Whisper gibt JARVIS den Arbeitsspeicher des LLM frei. Für die Android-Stimme kann das LLM geladen bleiben.
- **Automatisch aus dem Chat speichern** ist in den Optionen ein- und ausschaltbar. JARVIS speichert erkannte persönliche Aussagen wie „Ich wohne in Köln“ und konkrete Aufgaben wie „Ich muss morgen um 17 Uhr die Rechnung bezahlen“. Eine Aufgabe mit eindeutiger Uhrzeit wird als Erinnerung geplant. Ohne Uhrzeit bleibt sie als normale Aufgabe in der Liste.
- Wenn JARVIS im Begriffsmodus einen Begriff erklärt oder eine passende Begriffsfrage beantwortet, speichert es eine Erklärung unter **Gedächtnis → Begriffe** und eine zugehörige **Lernkarte**. „Was weißt du über mich?“ zeigt die gespeicherten persönlichen Angaben. Die Einträge sind lokal bearbeitbar. Automatisch erzeugte Karten können wie manuelle Karten gelöscht werden.

## JARVIS Test 0.1.3

[ARM64-Test-APK herunterladen](downloads/JARVIS-0.1.3-test-arm64.apk) · [SHA-256-Prüfsumme](downloads/SHA256SUMS-0.1.3-test.txt)

Über die bisherige **JARVIS Test 0.1.2** installieren. Die Test-App verwendet dieselbe Paket-ID und Signatur. Die Datenbank speichert Kalendertermine ab dieser Version in einer zusätzlichen Tabelle.

- **Schnelle Antworten** begrenzt den Gesprächskontext und die Antwortlänge. Die Modelle bleiben beim Vorlesen geladen. Zum Einstieg für niedrige Latenz eignet sich [Qwen3-1.7B Q4_K_M](https://huggingface.co/unsloth/Qwen3-1.7B-GGUF) mit 2048 Kontexttokens, 4 Threads und 256 Antworttokens. Unter **Optionen** lassen sich diese Startwerte setzen.
- Diktate werden direkt an den Entwurf angehängt. Wenn Android die Aufnahme bei einer Pause beendet, tippe zum Weiterdiktieren erneut auf das Mikrofon. Antworten werden ohne Markdown-Formatierung vorgelesen.
- Für eine männliche deutsche Stimme das [Sherpa-Piper-Archiv Thorsten Medium](https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-de_DE-thorsten-medium.tar.bz2) herunterladen und unter **Optionen → Piper-Stimme importieren** direkt auswählen.
- **Gedächtnis → Begriffe** zeigt gespeicherte Begriffe. Im Chat funktionieren **Begriff merken**, „Merke dir …“ und „Merke dir den Begriff …“.
- **Aufgaben** unterstützt Einträge ohne Datum und Erinnerungen mit Datum. Im Chat funktioniert zum Beispiel „Aufgabe hinzufügen: einkaufen“ oder „Erinnere mich morgen um 17 Uhr an den Einkauf“.
- Unter **Aufgaben & Kalender → ICS-Kalender importieren** eine lokale ICS-Datei auswählen. Der Import aktualisiert den vorherigen Kalenderstand in JARVIS. „Was steht heute im Kalender?“ und „Welcher Tag ist heute?“ funktionieren mit der Gerätezeit auch ohne Modell. Ganztägige und zeitgebundene Termine sowie tägliche, wöchentliche, monatliche und jährliche Serien werden unterstützt. Serien werden für den Zeitraum von einem Jahr vor bis zwei Jahre nach dem Import ausgewertet.

## JARVIS Test 0.1.2

[ARM64-Test-APK herunterladen](downloads/JARVIS-0.1.2-test-arm64.apk) · [SHA-256-Prüfsumme](downloads/SHA256SUMS-0.1.2-test.txt)

Die Test-APK erscheint als **JARVIS Test** neben der bisherigen App. Der ursprüngliche Release-Schlüssel steht für diesen Testbuild nicht zur Verfügung. Chats und Modelle der bisherigen App liegen weiterhin in ihrem eigenen Speicher. Importiere deine GGUF-Datei auch in der Test-App und probiere im Chat beispielsweise **Accountability** oder **Verhältnismäßigkeit**.

- **Begriffe DE/EN** ist der Startmodus. Ein Begriff genügt für eine Erklärung und zweisprachige Beispiele. Den Modus kannst du oben im Chat wechseln.
- Das Mikrofon verwendet ab Android 12 die lokale Android-Spracherkennung. Erkennungsdienst und Sprachpakete müssen auf dem Gerät vorhanden sein. Erkannten Text übernimmst du nach der Vorschau ins Eingabefeld. Whisper ist weiterhin als optionaler Import verfügbar.
- Antworten werden standardmäßig mit einer installierten Android-Offline-Stimme vorgelesen. In **Optionen → Offline-Sprache** kannst du eine Stimme testen oder wechseln, Deutsch bzw. Englisch einstellen und automatisches Vorlesen ausschalten. Die Standardstimme wird etwas tiefer wiedergegeben. Die verfügbaren Stimmen hängen vom Gerät ab.
- Die ARM64-Engine verwendet Standard-CPU-Puffer für quantisierte Gewichte und eine Wiederholungsstrafe beim Sampling. Wenn die Ausgabe in eine Schleife gerät, bricht der Chat mit einer Meldung ab. Der private Chatverlauf speichert die verworfene Antwort nicht. Die konkrete Ursache des ursprünglichen Fehlers auf dem S24 Ultra ist noch offen.

Der ARM64-Build, die APK-Signatur, 16-KiB-Alignment und alle 28 JVM-Tests wurden geprüft. Android Lint meldet keine Fehler. Ein Linux-JNI-Test mit Qwen3.5-0.8B lieferte unterschiedliche Antworten auf unterschiedliche Fragen. Inferenz, Spracheingabe und Ausgabe auf dem Galaxy S24 Ultra stehen noch zur Geräteprüfung aus.

## Downloads der bisherigen Release-Version

Die Dateien sind ohne Zugriff auf die Cloud-Arbeitsumgebung direkt auf GitHub erhältlich:

- [Signierte APK für Android / ARM64 herunterladen](https://github.com/Sh-Ah-18/KI-Assist/raw/refs/tags/v0.1.1/downloads/JARVIS-0.1.1-arm64.apk)
- [Vollständiges Quellcodearchiv mit llama.cpp und Sherpa-AAR](https://github.com/Sh-Ah-18/KI-Assist/raw/refs/tags/v0.1.1/downloads/JARVIS-Quellcode-0.1.1.zip)
- [SHA-256-Prüfsummen](https://github.com/Sh-Ah-18/KI-Assist/raw/refs/tags/v0.1.1/downloads/SHA256SUMS-0.1.1.txt)
- [Release-Seite mit Prüfstand und Grenzen](https://github.com/Sh-Ah-18/KI-Assist/releases/tag/v0.1.1)

Die APK enthält keine Modellgewichte. Nach der Installation eine lokale GGUF-Datei unter **Optionen → GGUF importieren** auswählen. Diese Vorabversion umfasst noch nicht alle Funktionen der Produktbeschreibung; ein erfolgreicher S24-Ultra-Gerätetest wurde nicht behauptet.

## Update von 0.1.0

**Version 0.1.1 behebt den Startabbruch „Privater Speicher konnte nicht geöffnet werden“ und den Kopfbereich unter der Android-Statusleiste.** Die neue APK über die vorhandene App installieren. Sie hat dieselbe Signatur und eine höhere Versionsnummer. Weder Deinstallation noch Löschen der App-Daten sind für die Aktualisierung vorgesehen; der vorhandene Datenbankschlüssel wird weiterverwendet.

## APK installieren

1. `JARVIS-0.1.1-arm64.apk` auf das Telefon kopieren und öffnen.
2. Androids Installation aus dieser Quelle erlauben. Samsung Auto Blocker kann die Installation blockieren; eine Änderung dieser Geräteeinstellung liegt beim Nutzer.
3. Die APK ist für diese Lieferung selbst signiert, kein Play-Store-Release. Für zukünftige Updates ist derselbe Signaturschlüssel nötig. Der private Schlüssel ist **nicht** im Quellcodearchiv oder in der APK enthalten.
4. In **Optionen → GGUF importieren** eine lokale Modelldatei auswählen. Die APK enthält kein LLM und keine Sprachmodelle.
5. Für den ersten Funktionstest den Flugmodus aktivieren. Ein Modell wird nicht automatisch heruntergeladen.

## Implementierte Funktionen

- Dunkle Material-3-Oberfläche mit Chat, Gedächtnis, Aufgaben, Bibliothek, Lernen und Einstellungen.
- GGUF-Import über SAF mit Größen-/Speicherprüfung, temporärer Kopie, SHA-256-Dateinamen und atomarer Übernahme; kein Überschreiben des bisherigen Modells während des Kopierens.
- Echte CPU-Inferenz mit llama.cpp, GGUF-Metadaten, modellseitigem Jinja-Chattemplate, UTF-8-Tokenstreaming, Abbruch, serialisierter Engine, Kontext-/Thread-/Temperatur-/Antwortlängen-Einstellung und Entladen.
- Qwen3.5-Architektur im festgeschriebenen llama.cpp-Stand enthalten. Textmodus; keine Bild-/mmproj-Verarbeitung.
- Persistente Chats und Archivsuche. Gesprächsauswahl, Löschen und JSON-Export.
- SQLCipher verschlüsselt Chat, Gedächtnis, Aufgaben, Dokumenttext, FTS-Indizes, Lernkarten und Prompt. Zufälliger 256-Bit-Datenbankschlüssel, mit AES-GCM durch Android Keystore umhüllt. Keine Klartext-Fallbackdatenbank.
- Manuell überprüfbare, bearbeitbare Gedächtniseinträge mit Verweis auf die Ursprungsnachricht; passende Einträge werden über begrenzten Wortabgleich in den Kontext aufgenommen.
- Aufgaben erstellen, bearbeiten, erledigen, löschen und täglich/wöchentlich wiederholen. Validierte JSON-Vorschläge führen erst nach expliziter Bestätigung zur App-Aktion.
- Enge deterministische deutsche Datumsgrammatik: `Erinnere mich morgen um 17 Uhr daran, Datenstrukturen zu lernen.` Auch `heute`, `übermorgen` oder ISO-Datum. Diese Funktion braucht kein LLM. Unklare Angaben lösen keine automatische Erinnerung aus.
- AlarmManager mit exakten Alarmen, wenn erlaubt, sonst ungenauer Alarm; WorkManager als verzögerter Fallback. Wiederherstellung nach Neustart/Zeitänderung, doppelte Auslieferung unterdrückt.
- Lokale Android-Spracheingabe und -ausgabe mit DE/EN-Auswahl, automatischem Vorlesen, Stopp und optionalem Sherpa-ONNX Whisper-/Piper-Import. Siehe Modellanleitung.
- PDF-/UTF-8-TXT-Import, echte PDF-Seitennummern, verschlüsselte FTS5-Abschnitte, begrenzter Kontextabruf und Quellenreferenzen. Bild-PDFs werden als OCR-Fall erkannt.
- Zweisprachige Begriffserklärungen mit Beispielen. Lernkarten mit Selbstbewertung und Wiederholungsintervallen; promptbasierter Lern-, Kommunikationscoach- und Gewohnheitsmodus.
- Optionaler Schutz per Android-Biometrie/Gerätesperre, Screenshot-Schutz, deaktiviertes Cloud-Backup und ausgeschlossene Geräteübertragung.
- Inhalts-Export und -Import als bewusst unverschlüsselte JSON-Datei. Lokale Inhalte und importierte Modelle lassen sich löschen.

## Bewusste Grenzen / noch offen

- Erkannte persönliche Angaben lassen sich automatisch speichern und unter **Gedächtnis → Persönlich** prüfen und bearbeiten. Widersprüchliche Angaben werden nicht automatisch zusammengeführt.
- Kein automatischer Lernplan-/Projektfortschritts-Tracker und keine objektive Lernbewertung. Lernpläne und sokratische Fragen entstehen im LLM-Chat; Kartenbewertungen sind Selbstberichte.
- Keine automatische Morgenübersicht oder Abendreflexionsplanung. Normale wiederkehrende Aufgaben sind möglich.
- Keine OCR, Embeddings, Vektordatenbank, Wake Words, Websuche, Cloud-Fallbacks oder Bildinferenz.
- Der Modellkontext umfasst bis zu 24 aktuelle Nachrichten, drei passende Dokumentabschnitte und im Normalmodus acht passende Gedächtniseinträge. Bei Bedarf entfernt die Engine die ältesten Gesprächsrunden aus dem Modellkontext. Die Nachrichten bleiben im Chat gespeichert.
- Dokumentimport maximal 40 MB / 1500 Seiten; Text wird in 1600-Zeichen-Abschnitte geteilt. Kapitelüberschriften bleiben nur als Teil des extrahierten Texts erhalten.
- Erinnerungen behalten ihre ausdrücklich gespeicherte Zeitzone. Wiederkehrende Termine in einer DST-Lücke werden vorwärts verschoben; im doppelten Herbstzeitraum gilt die frühere Ausführung. Einmalige mehrdeutige Zeiten werden abgelehnt.
- Bei deaktivierten Benachrichtigungen bleibt der Termin sichtbar. Android Force Stop verhindert Alarme bis zum erneuten Öffnen. Energiesparregeln können Zustellung verzögern.
- Sprachmodelle und die tatsächliche Sprachqualität sind auf einem Android-Gerät separat zu prüfen. ZIP-Schemata sind bewusst eingeschränkt.
- Kein Signatur-/Hashvergleich gegen einen externen Modellkatalog in der App: der Nutzer prüft den Anbieter-Hash vor dem Übertragen. Der berechnete Importhash dient der lokalen Dateiintegrität/-identität.
- Für den Gerätewechsel den JSON-Export verwenden. Die verschlüsselte Datenbank ist an den Android Keystore gebunden.

## Build

Voraussetzungen: JDK 17 oder 21, Android SDK Platform 36, Build Tools 35.0.0/AGP-Autoinstallation, NDK `28.0.13004108`, CMake `3.31.6`. Gradle `8.13`, AGP `8.13.2`, Kotlin/Compose-Compiler `2.1.20` sind gepinnt. AndroidX-Versionen sind ein kompatibler, hier gebauter Satz; nicht jede Einzelkomponente ist die jeweils neueste Veröffentlichung. SQLCipher `4.20.0` ist auf dem zum Bau verfügbaren aktuellen Stand.

```bash
# Android SDK bereits installiert; Pfade für deinen Rechner setzen.
export JAVA_HOME=/pfad/zum/jdk
export ANDROID_HOME=/pfad/zum/android-sdk
sdkmanager 'platforms;android-36' 'build-tools;35.0.0' 'ndk;28.0.13004108' 'cmake;3.31.6'
./scripts/fetch-dependencies.sh
# Optional: sdk.dir=/pfad/zum/android-sdk in lokaler local.properties
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
./gradlew :app:assembleRelease
```

`assembleRelease` erstellt standardmäßig eine **unsignierte** APK. `./gradlew -PsideBySide :app:assembleRelease` erstellt die separat installierbare, mit dem lokalen Debug-Schlüssel signierte ARM64-Test-APK im Release-Modus. Eigenen Keystore außerhalb des Repositorys erzeugen, `zipalign` und `apksigner sign` verwenden. Die fertige gelieferte APK wurde separat signiert. Der Wrapper prüft den offiziellen Gradle-SHA-256. Die Sherpa-AAR ist im Archiv enthalten und ihr SHA-256 ist gepinnt. llama.cpp-Quellen sind im vollständigen Quellcodearchiv enthalten; alternativ lädt das Skript den exakten Commit über HTTPS. Es werden keine Trust-/TLS-Prüfungen deaktiviert.

Für einen x86_64-Emulator: `./gradlew -PtestX86 :app:assembleDebug :app:connectedDebugAndroidTest`. Diese Test-APK ist nicht die arm64-Download-APK. Release immer **ohne** `-PtestX86` bauen. Die optionale Buildvariable existiert nur für Entwicklungstests.

## Projektstruktur

- `ui/`: Compose, ViewModel und StateFlow; kein Netzwerkzugriff.
- `inference/`: serialisierte Engine und JNI-Grenze; `cpp/` enthält den echten llama.cpp-Aufruf.
- `data/`: Keystore, SQLCipher, SAF-/PDF-/Modellimporte.
- `domain/`: Datums-/Wiederholungslogik, striktes Aktionsschema, Datenmodelle, Lernkartenintervalle.
- `reminders/`: AlarmManager, Receiver und WorkManager-Fallback.
- `speech/`: Sherpa-ONNX, Mikrofonaufnahme im RAM und AudioTrack.
- `assets/system-v1.txt`: zentraler versionierter Basis-Systemprompt. Nutzereinstellungen werden verschlüsselt gespeichert.

Schema-Version 2 ergänzt beim Öffnen einer vorhandenen Datenbank die Kalender-Tabelle innerhalb einer Transaktion. Höhere unbekannte Versionen werden abgewiesen.

[Modellimport](docs/MODELS.md) · [Berechtigungen und Datenschutz](docs/PRIVACY.md) · [S24-Ultra-Testplan](docs/DEVICE_TEST_PLAN.md) · [Abhängigkeiten/Lizenzen](docs/DEPENDENCIES.md)

Android verlangt für die Aktualisierung einer installierten App dieselbe Paket-ID und denselben Signierschlüssel. Bei einem Wechsel auf eine separat installierbare Version lassen sich die Inhalte per JSON übernehmen.
