# Berechtigungen und lokale Daten

| Berechtigung | Zweck |
|---|---|
| RECORD_AUDIO | Push-to-Talk, erst nach Laufzeitfreigabe |
| POST_NOTIFICATIONS | Private Erinnerungen, Laufzeitfreigabe auf Android 13+ |
| SCHEDULE_EXACT_ALARM | Exakte Alarme, nur falls durch Android erlaubt |
| RECEIVE_BOOT_COMPLETED | Gespeicherte Erinnerungen nach Neustart planen |
| USE_BIOMETRIC | Optionaler App-Zugang mit Android-Biometrie/Gerätesperre |
| WAKE_LOCK | WorkManager-interne zuverlässige Hintergrundausführung |
| ACCESS_NETWORK_STATE | Von WorkManager beigefügte Systemzustandsabfrage; keine Netzwerkübertragung |
| FOREGROUND_SERVICE | Von WorkManager beigefügte Dienstdeklaration; kein eigener Dauer-Sprachdienst |

Die endgültigen APK-Berechtigungen werden im Validierungsbericht dokumentiert. **INTERNET ist nicht erlaubt.** Keine Speicher-Vollzugriffsberechtigung, keine Kontakte, Kamera, Standort oder Kalender. SAF gibt gezielten Dateizugriff auf eine gewählte Quelle/ein Ziel. SAF-Anbieter anderer installierter Apps können ihrerseits Cloudzugänge anbieten: für lokale Abläufe internen Speicher/USB wählen.

SQLCipher-Datenbank mit 32 kryptografisch zufälligen Schlüsselbytes. Der Schlüssel liegt nur AES-GCM-umhüllt im noBackup-Verzeichnis; der Umhüllungsschlüssel bleibt im Android Keystore. Private FTS5-Daten liegen ebenfalls in SQLCipher, temporäre SQLite-Daten im RAM. Modell- und Sprachdateien sind nicht zusätzlich verschlüsselt: sie sind importierte öffentliche Modellartefakte im privaten App-Verzeichnis, keine Chat-/Audioarchive. Der angepasste Systemprompt wird verschlüsselt gespeichert.

Die optionale App-Sperre schützt die Benutzeroberfläche. Sie ist **keine zusätzliche biometrische kryptografische Bindung des Datenbankschlüssels**, damit Receiver die verschlüsselten Aufgaben nach der Geräteentsperrung auch ohne geöffnete App lesen können. Keine Schutzbehauptung gegen ein kompromittiertes/root-Gerät. App-Screenshots sind über FLAG_SECURE blockiert. App-Backup ist deaktiviert; Cloud-Backup und Geräteübertragung schließen alle verwendeten Domains aus.

Die App sendet weder Benachrichtigungstitel noch Aufgabeninhalt auf den Sperrbildschirm; Sichtbarkeit SECRET und generischer Inhalt. Eigene App-Logausgaben enthalten keine Inhalte. Drittbibliotheken und Fehlerpfade gehören zur Logcat-Geräteabnahme (Testplan); es wurde kein unabhängiges Sicherheitsaudit durchgeführt.

Export ist eine ausdrücklich angeforderte Klartext-JSON-Datei, ohne Datenbankschlüssel oder Modellgewichte. Exporte auf anderen Speicherorten werden nicht von „Alle Inhalte löschen“ erfasst. Kein automatisches Cloud-Backup und keine Übertragung an externe KI-Dienste. Inhaltliches Löschen ist keine Garantie physischer Forensik-Sicherheit auf Flash-Speicher.

## Android-Sprachdienste

Wenn du Androids lokale Spracherkennung verwendest, erhält der installierte On-Device-Erkennungsdienst die Mikrofonaufnahme. Beim Android-Vorlesen erhält die installierte Text-in-Sprache-Engine den vorzulesenden Text. JARVIS verwendet die On-Device-API für die Erkennung und bietet nur als offline und installiert gemeldete TTS-Stimmen an. Herunterladen und Verwalten der Sprachpakete erfolgt außerhalb von JARVIS. Die optionalen Sherpa-Pakete verarbeiten Audio und Text in der App.
