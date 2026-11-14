# Tatsächlicher Prüfstand – 14. November 2026

## Bestanden

- Gradle `:app:assembleRelease :app:testReleaseUnitTest :app:lintRelease` mit JDK 21, AGP 8.13.2, SDK 36, NDK 28.0.13004108 und CMake 3.31.6: **BUILD SUCCESSFUL**.
- **24 Unit-Tests, 0 Fehler, 0 Fehlschläge, 0 übersprungen.** Getestet: striktes Aktionsschema, unbekannte Aktionen/Felder/Wiederholungen, vergangene Termine, Zeitzonen, DST-Lücken/-Mehrdeutigkeiten, tägliche/wöchentliche Wiederholungen, deutsche Datumsgrammatik/Jahreswechsel, FTS-Abfragebildung und Wiederholungsintervalle.
- Android Lint Release: **0 Fehler**; verbleibende Warnungen/Hinweise zu neueren AndroidX-Versionen, StorageManager/KTX und Bouncy-Castle-Code. Originalbericht: `lint-release.txt`. Kein TLS-Verhalten der App wurde zum Beheben von Warnungen verändert; die App besitzt keine INTERNET-Berechtigung.
- Echte JNI-Inferenz mit demselben `jarvis.cpp` auf Linux/x86_64 gegen ein vollständiges SmolLM2-135M-Instruct-Q4_K_M-GGUF. SHA-256 gegen die Modellrepository-LFS-Metadaten geprüft.
- Echte JNI-Inferenz mit **Qwen3.5-4B-Q4_K_M**, 2.740.937.888 Bytes, SHA-256 `00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4`. Die Anfrage „Name two colors. 🌍“ lieferte **„Blue and Green.“**. Modellseitiges Chattemplate, UTF-8-Prompt, Tokenstreaming, Abbruch nach dem ersten Callback und erneutes Verwenden/Leeren des Kontexts geprüft. Protokoll: `native-smoke-qwen35.txt`.
- ARM64-APK gebaut, separat mit RSA-3072 signiert. `apksigner verify` bestätigt gültige APK-v3-Signatur. Zertifikat und Prüfausgabe: `apk-signature.txt`.
- APK mit ZIP-Prüfung gelesen; ausschließlich `arm64-v8a`-Bibliotheken enthalten. Alle acht nativen Bibliotheken haben ELF-LOAD-Alignment **16 KiB**. `zipalign -c -P 16 4` bestanden. Kein tatsächlicher Test auf einem Android-Gerät mit 16-KiB-Seiten durchgeführt.
- Finale Manifest-Berechtigungen aus der APK ausgelesen: **keine INTERNET-Berechtigung**. Original: `apk-permissions.txt`.
- Separate x86_64-Debug-APK und Android-Instrumentierungstest-APK erfolgreich gebaut. Diese werden nicht als Produkt-APK geliefert.

## Nicht als bestanden behauptet

- Die Linux-JNI-Tests sind **kein** Android-/Samsung-Gerätetest. Ladezeit, RAM, Tokens/s, Temperatur und Energie auf dem S24 Ultra sind nicht gemessen.
- Android-Instrumentierungstests für Keystore-Roundtrip, verschlüsselte SQLCipher-Speicherung/FTS, falschen Schlüssel und Gedächtnis-/Archivlöschung sind implementiert. Der Software-Emulator dieser Umgebung läuft ohne KVM und benötigt sehr lange zum Booten/Installieren. Das endgültige Ergebnis des Versuchs steht unten.
- Kein vollständiger Android-UI-/Lifecycle-/Biometrie-/Benachrichtigungs-/Neustart-Test bestätigt.
- Whisper-/VITS-Sprachpakete und deren Audioqualität wurden nicht auf einem Android-Gerät getestet. Die echten Sherpa-Aufrufe sind eingebaut und kompiliert; keine Platzhalter-Spracherkennung oder Online-Systemdienste als Ersatz.
- PDF-/TXT-RAG und Export sind implementiert und gebaut, aber noch nicht mit einer repräsentativen Dokumentensammlung auf dem Gerät abgenommen.
- Keine unabhängige Sicherheitsprüfung; insbesondere Logcat-/Fehlerpfade von Drittbibliotheken und Android-Backup-/Transferverhalten auf Samsung gehören zur Geräteabnahme.

## Manuelle nächste Schritte

APK installieren, vollständige lokale GGUF-Datei importieren, optional Sherpa-Sprachpakete importieren und Erinnerungsberechtigungen erteilen. Vor privaten Echtdaten den Testplan `DEVICE_TEST_PLAN.md` ausführen. Nicht implementierte Funktionen der umfassenden Produktbeschreibung sind in README und App-Anleitung ausdrücklich aufgeführt. Diese Lieferung ist keine Behauptung, alle fünf Produktphasen seien vollständig abgenommen.

## Emulatorversuch

Der x86_64-Softwareemulator stellte ADB und den Package-Dienst bereit, hatte seinen Systemstart jedoch noch nicht abgeschlossen. Der APK-Installationsversuch wurde von Androids `StorageManagerService.allocateBytes` mit einer NullPointerException abgebrochen (`PackageManagerInternal` noch nicht initialisiert). Das `/data`-Volume hatte etwa 5,1 GB freien Platz. Der Abbruch stammt aus dem noch nicht bereiten Testsystem, nicht aus gestartetem App-Code. Deshalb werden Installation, UI-Start und die drei Android-Instrumentierungstests **nicht als bestanden** gewertet. Sie müssen auf einem vollständig gestarteten Emulator bzw. dem S24 Ultra ausgeführt werden. Dieser Versuch liefert keinen Nachweis der Android-Laufzeitfunktion.
