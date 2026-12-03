# Lokale Modelle vorbereiten

## Qwen3.5-4B Q4_K_M

Die App enthält bewusst kein mehrere Gigabyte großes Modell. Eine vollständige Instruct-GGUF-Datei vom Entwicklungsrechner herunterladen und per USB übertragen. Nicht `mmproj`, nicht eine einzelne Datei eines Split-Modells verwenden.

Ein beim Entwicklertest tatsächlich abgerufener Stand:

- Quelle: https://huggingface.co/unsloth/Qwen3.5-4B-GGUF
- Datei: `Qwen3.5-4B-Q4_K_M.gguf`
- Größe: 2.740.937.888 Bytes
- Im Modellrepository angegebener LFS/SHA-256: `00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4`
- Dieser Hash bezeichnet genau diesen Stand, nicht beliebige spätere Updates. Das Ergebnis des tatsächlich durchgeführten Tests steht in VALIDATION.md.

```bash
sha256sum Qwen3.5-4B-Q4_K_M.gguf
```

Danach **Optionen → GGUF importieren**. Die App kopiert in den privaten Speicher. Für Original und Kopie ausreichend freien Platz einplanen (mindestens ungefähr 6 GB plus App und Sprachpakete). Die ursprüngliche Datei wird nicht von der App gelöscht. Start: Kontext 4096, Threads 6, Temperatur 0,7, Antworttokens 512. Das Modell benötigt zusätzlich zum Dateispeicher mehrere GB RAM. Andere speicherintensive Apps schließen. CPU-Inferenz kann langsam sein und das Gerät erwärmen. Bei 45 °C gemeldeter Akkutemperatur beginnt keine neue Inferenz; im Energiesparmodus werden nur zwei Threads verwendet. Das ist keine vollständige thermische Leistungsregelung.

Das GGUF muss ein Chattemplate enthalten. Die App rendert dessen Jinja-Template mit `enable_thinking=false`; kein fest einprogrammiertes Qwen-Chatformat. Keine visuellen Eingaben. Abbruch beim Verlassen der App; Modell wird anschließend entladen.

## 8B auf dem Galaxy S24 Ultra

Als größeres Modell kannst du [Qwen3-8B Q4_K_M](https://huggingface.co/Qwen/Qwen3-8B-GGUF) probieren. Verwende die vollständige GGUF-Datei für `Q4_K_M`. Beginne in den Optionen mit **2048 Kontexttokens, 4 Threads, Temperatur 0,7 und 384 Antworttokens**. Schließe speicherintensive Apps und beginne mit einem neuen Chat. Für Original und importierte Kopie zusammen sind rund 10 GB Gerätespeicher einzuplanen. Der RAM-Bedarf liegt darüber, was die Modellgewichte allein belegen, weil Kontext und Laufzeit zusätzliche Speicherbereiche benötigen. Tempo und Stabilität sind auf dem S24 Ultra noch zu messen. Wenn Android die App beendet oder das Modell nicht lädt, teste zuerst Qwen3.5-4B.

## Sprache direkt auf Android

In **Optionen → Offline-Sprache** die gewünschte Sprache einstellen. Für das Mikrofon ist ab Android 12 ein On-Device-Erkennungsdienst mit Offline-Sprachpaket nötig. Je nach Android-Version und Anbieter findest du die Downloads in den Einstellungen zur Spracheingabe. Für die Sprachausgabe gibt es in den Android-Einstellungen unter **Text-in-Sprache** die installierbaren Stimmen. In JARVIS kannst du eine installierte Offline-Stimme auswählen und probehören. Du kannst Mikrofon und Vorlesen im Flugmodus testen.

## Optional: Sherpa-ONNX Whisper

Offizielle Referenzen:

- https://github.com/k2-fsa/sherpa-onnx/tree/v1.12.20
- https://k2-fsa.github.io/sherpa/onnx/pretrained_models/whisper/index.html

Ein **multilinguales** Sherpa-ONNX-Whisper-Tiny/Base-Paket nehmen; `.en` ist nur Englisch. Die zum Modell gehörenden Dateien verwenden. Für diesen Importer die Dateinamen im ZIP normalisieren:

```text
whisper/
  encoder.int8.onnx
  decoder.int8.onnx
  tokens.txt
```

Die Originaldateien heißen oft `tiny-encoder.int8.onnx` / `tiny-decoder.int8.onnx`; nur für das ZIP in die oben genannten Namen umbenennen. Die drei Dateien müssen im selben Verzeichnis liegen. Nicht beliebige ONNX-Dateien verschiedener Modelle mischen. ZIP unter Optionen als Whisper-ZIP importieren. Aufnahmetaste starten/stoppen; Text wird erst nach Prüfung ins Eingabefeld übernommen. Kein Wake Word, kein permanentes Mithören. Rohaufnahme bleibt im RAM.

## Optional: Sherpa-ONNX VITS/Piper

- https://k2-fsa.github.io/sherpa/onnx/tts/pretrained_models/vits.html
- Männliche deutsche Stimme: [Thorsten Medium für Sherpa-ONNX](https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-de_DE-thorsten-medium.tar.bz2). Das Archiv entpacken, die enthaltene ONNX-Datei im Importordner in `model.onnx` umbenennen und den Ordner mit `tokens.txt` und `espeak-ng-data` als ZIP packen.

Ein für Sherpa aufbereitetes deutsches VITS/Piper-Paket nehmen. Inhalt des ZIP:

```text
stimme/
  model.onnx
  tokens.txt
  espeak-ng-data/
    ... vollständiger Inhalt aus dem passenden Modellpaket ...
```

Ein nacktes Piper-ONNX ohne `tokens.txt`/Phonemizer-Daten reicht nicht. Diese Version unterstützt genau diese VITS-Variante, nicht Kokoro/Matcha/andere TTS-Architekturen. Lizenz und Quellenangaben der gewählten Stimme beachten; Stimm- und Whisper-Modelle werden nicht mitgeliefert. Importierte Pakete auf vertrauenswürdiger Quelle und Hash prüfen.

ZIPs mit Pfadtraversierung, mehr als 15.000 Einträgen oder mehr als 2 GiB entpacktem Inhalt werden abgelehnt. Bei Speicherfehler bleibt das vorherige Paket erhalten. Es gibt keinen automatischen Download oder Online-Ersatz.
