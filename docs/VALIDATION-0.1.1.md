# JARVIS 0.1.1 – Startkorrektur, 14. November 2026

## Reproduzierter Fehler der alten APK

Die originale x86_64-Test-APK von 0.1.0 wurde auf einem vollständig gestarteten Android-11-/API-30-Emulator installiert. Der Zugriff auf das echte Repository brach mit dieser SQLCipher-Ausnahme ab:

`SQLiteException: Queries can be performed using SQLiteDatabase query or rawQuery methods only.`

Der Stack verweist auf `Repository.kt:20`, also `execSQL("PRAGMA secure_delete=ON")`. Diese Anweisung gibt eine Ergebniszeile zurück; `execSQL` darf auf Android dafür nicht verwendet werden. Der vorherige ViewModel-Fehlerfang verbarg die Ursache hinter der allgemeinen Speichermeldung und sperrte damit alle Bereiche vor dem Modellimport. Das war ein Fehler der App und kein fehlendes GGUF-Modell.

## Korrektur

- Ergebnisliefernde Datenbank-Pragmas werden über Cursor ausgeführt und vollständig gelesen. Fremdschlüssel werden über die Datenbank-API aktiviert.
- Fehler bei der Initialisierung schließen die geöffnete Verbindung. Wiederholen verwendet den vorhandenen Keystore-Schlüssel; keine automatische Neuerzeugung bei bestehender Datenbank.
- Der SQLCipher-Standardhandler für Beschädigungen wird durch einen nicht löschenden Handler ersetzt. Auch ein beschädigtes Datenbankfile wird nicht stillschweigend entfernt oder neu angelegt.
- Die Kopfzeile berücksichtigt Statusleiste und Displayausschnitt. Inhalts-Inset-Padding wird korrekt konsumiert.
- Der Startbildschirm unterscheidet Laden und Startfehler. Bei einem Fehler gibt es einen inhaltsfreien Diagnosecode, eine Anleitung und „Erneut versuchen“.
- Fehler beim Wiederherstellen von Erinnerungen sperren nicht mehr den ansonsten bereiten Chat oder den Modellimport.
- VersionCode 2, VersionName 0.1.1; identische Signatur zur gelieferten 0.1.0. Die neue APK ist als Update vorgesehen, ohne vorherige Deinstallation oder Datenlöschung.

## Tatsächlich ausgeführte Prüfungen

- ARM64 `assembleRelease`, `testReleaseUnitTest`, `lintRelease`: erfolgreich. **24 JVM-Tests bestanden**, keine übersprungenen Tests.
- Originale 0.1.0 auf Android: **ein erwarteter Baseline-Fehlschlag** reproduziert die Datenbankausnahme. Danach wurde 0.1.1 mit `pm install -r` installiert, ohne `pm clear` oder Deinstallation.
- Auf Android 11/API 30, x86_64, ohne KVM: **8 Android-Instrumentierungstests bestanden, 0 fehlgeschlagen, 0 ignoriert**.
  - Fresh-Install-Datenbank, verschlüsselter Chat und FTS-Suche, Schließen und Wiederöffnen.
  - Übernahme der von 0.1.0 hinterlassenen leeren Datenbank mit exakt derselben umhüllten Schlüsseldatei.
  - Reproduktion des falschen PRAGMA-Aufrufs und Prüfung der korrigierten Sicherheitseinstellungen.
  - Echte beschädigte Datenbankseite: Fehlermeldung statt Löschen/Ersetzen der Datei.
  - Keystore-Roundtrip; falscher Datenbankschlüssel wird abgewiesen; archivierte Gedächtnisquellen und Löschung.
  - Start der echten MainActivity, sichtbarer JARVIS-Titel unterhalb der Android-Systemleisten, Navigation zu Gedächtnis/Aufgaben/Bibliothek/Lernen/Optionen und Start des echten Android-Dateiauswahldialogs über „GGUF importieren“.
- Ein erster UI-Testlauf wurde durch einen „System UI isn't responding“-Dialog des Softwareemulators verdeckt. Der Android-Dateidialog war laut ActivityManager bereits dargestellt. Der Testaufbau wurde so korrigiert, dass ausschließlich dieser fremde System-UI-Bootdialog mit „Wait“ geschlossen wird. Die ursprüngliche Dateiauswahl- und Layoutprüfung bleibt unverändert; kein JARVIS-Fehler wird ausgeblendet. Der anschließende vollständige Lauf einschließlich der zusätzlichen Beschädigungsprüfung bestand alle acht Tests.
- Die finale APK-Signatur wurde mit `apksigner verify` geprüft und ihr Zertifikat mit der ursprünglichen APK verglichen. `zipalign -c -P 16 4` ist bestanden. Versionsnummer und fehlende INTERNET-Berechtigung werden aus der fertigen APK gelesen.

Originalprotokolle liegen in `validation-0.1.1/`.

## Grenzen

Kein physisches S24 Ultra ist angeschlossen. Die Android-Laufzeitprüfung oben bezieht sich auf den x86_64-Testbuild; die ausgelieferte APK ist ARM64. Ein erfolgreicher vollständiger GGUF-Import mit anschließender Qwen-Inferenz wurde in diesem Durchlauf auf Android nicht behauptet: geprüft ist der echte Dateiauswahldialog. Die vorherigen echten Qwen3.5-JNI-Tests auf dem Entwicklungsrechner bleiben dokumentiert; die native Engine wurde bei diesem Fix nicht geändert. Sprachmodelle und die übrigen Produktmodule behalten die in README beschriebenen Abnahmegrenzen.

Ein zusätzlicher API-35-Softwareemulator war wegen System-/ART-Timeouts instabil und wird nicht als erfolgreicher Test gezählt. Es wurden keine Sicherheitsprüfungen oder assertions deaktiviert, um einen App-Test zum Bestehen zu bringen.
