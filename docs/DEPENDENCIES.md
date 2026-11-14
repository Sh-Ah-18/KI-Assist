# Abhängigkeiten und Lizenzen

| Komponente | Festgeschriebener Stand | Lizenz / offizielle Referenz |
|---|---|---|
| llama.cpp / ggml / Jinja-Rendering | `32bdc3a89e6528d3e419024c833c5dabf32c7541` | MIT; https://github.com/ggml-org/llama.cpp ; offizielles `examples/llama.android` und `include/llama.h`/`common/chat.h` geprüft |
| Sherpa-ONNX Android-AAR | 1.12.20 | Apache-2.0; https://github.com/k2-fsa/sherpa-onnx/tree/v1.12.20/sherpa-onnx/kotlin-api |
| ONNX Runtime (in Sherpa-AAR) | vom Sherpa-Release geliefert | MIT; https://github.com/microsoft/onnxruntime |
| SQLCipher Android / Core | 4.20.0 | BSD-3-Clause/BSD-artige Zetetic-Lizenz; https://github.com/sqlcipher/sqlcipher-android ; README/API geprüft |
| PDFBox Android / FontBox | 2.0.27.0 | Apache-2.0; https://github.com/TomRoush/PdfBox-Android |
| Kotlin / Coroutines | 2.1.20 / 1.10.2 | Apache-2.0 |
| Compose-BOM / Material 3 / AndroidX | 2025.04.01 (aufgelöste Versionen siehe Gradle) | Apache-2.0; https://developer.android.com/jetpack/compose/bom/bom-mapping |
| Activity Compose | 1.10.1 | Apache-2.0 |
| Lifecycle / SQLite / WorkManager | 2.9.0 / 2.5.0 / 2.10.1 | Apache-2.0 |
| Bouncy Castle (PDFBox transitiv) | Gradle-Auflösung | Bouncy-Castle/MIT-artige Lizenz; kein Netzwerkprovider wird von der App verwendet |
| JUnit | 4.13.2, nur Tests | EPL-1.0 |
| Gradle / Android Gradle Plugin | 8.13 / 8.13.2, nur Build | Apache-2.0 |

Einige AndroidX-Pins sind älter als die neuesten verfügbaren Versionen. Sie wurden zugunsten eines konsistenten Compiler-/SDK-Satzes verwendet; keine Behauptung, jede Bibliothek sei die neueste. Vollständige Auflösung mit `./gradlew :app:dependencies --configuration releaseRuntimeClasspath`.

Original-Lizenztexte für llama.cpp, Sherpa, SQLCipher und PDFBox sind in `app/src/main/assets/LICENSE-*.txt` enthalten und in der App abrufbar. `third_party/llama.cpp/vendor/` enthält außerdem die Originalhinweise eingebetteter Bibliotheken, etwa nlohmann/json, cpp-httplib, miniaudio und anderer Upstream-Komponenten. Weitere mitausgelieferte Hinweise stehen in den AAR-/JAR-Metadaten. Sprach-/LLM-Gewichte sind nicht in der APK enthalten und haben eigene Lizenzbedingungen; bei Weitergabe separat prüfen.

Kein Analytics-, Werbe-, Cloud- oder HTTP-Client wird im Anwendungscode verwendet. llama-common enthält aus dem Upstream auch Hilfscode zum Download; dieser wird von dieser App nicht aufgerufen. Die fehlende INTERNET-Berechtigung verhindert eigene App-Netzverbindungen auch unabhängig davon.
