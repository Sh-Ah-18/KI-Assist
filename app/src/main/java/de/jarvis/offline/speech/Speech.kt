package de.jarvis.offline.speech

import android.media.*
import com.k2fsa.sherpa.onnx.*
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class Speech {
    private val recording=AtomicBoolean(false)
    private val speaking=AtomicBoolean(false)
    fun prepareRecording() { recording.set(true) }
    fun prepareSpeaking() { speaking.set(true) }
    fun stopRecording() { recording.set(false) }
    fun stopSpeaking() { speaking.set(false) }
    @Suppress("MissingPermission")
    fun recordAndRecognize(root: String, language: String): String {
        val base=File(root); require(base.isDirectory) { "Zuerst ein lokales Whisper-Sprachpaket importieren" }
        val encoder=base.walkTopDown().first { it.name=="encoder.int8.onnx" }
        val dir=encoder.parentFile!!
        require(File(dir,"decoder.int8.onnx").isFile && File(dir,"tokens.txt").isFile) { "Sprachpaket ist unvollständig" }
        val recognizer=OfflineRecognizer(config=OfflineRecognizerConfig(modelConfig=OfflineModelConfig(
            whisper=OfflineWhisperModelConfig(encoder=encoder.path,decoder=File(dir,"decoder.int8.onnx").path,language=language,task="transcribe"),tokens=File(dir,"tokens.txt").path,numThreads=4)))
        try {
            val min=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)
            check(min>0) { "Mikrofonformat nicht verfügbar" }
            val audio=AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,min*2)
            try {
                check(audio.state==AudioRecord.STATE_INITIALIZED) { "Mikrofon nicht verfügbar" }
                val samples=FloatArray(16000*45); val buffer=ShortArray(1600); var offset=0
                if(!recording.get()) return ""
                audio.startRecording()
                while(recording.get() && offset<samples.size) {
                    val n=audio.read(buffer,0,minOf(buffer.size,samples.size-offset))
                    check(n>=0) { "Audioaufnahme fehlgeschlagen" }
                    for(i in 0 until n) samples[offset++]=buffer[i]/32768f
                }
                audio.stop()
                if(offset<1600) return ""
                val stream=recognizer.createStream()
                try { stream.acceptWaveform(samples.copyOf(offset),16000); recognizer.decode(stream); return recognizer.getResult(stream).text }
                finally { stream.release(); samples.fill(0f); buffer.fill(0) }
            } finally { recording.set(false); audio.release() }
        } finally { recognizer.release() }
    }
    fun speak(text: String, root: String) {
        val base=File(root); require(base.isDirectory) { "Zuerst ein lokales VITS/Piper-Sprachpaket importieren" }
        val model=base.walkTopDown().first { it.name=="model.onnx" }; val dir=model.parentFile!!
        require(File(dir,"tokens.txt").isFile && File(dir,"espeak-ng-data").isDirectory) { "Sprachpaket unvollständig" }
        val tts=OfflineTts(config=OfflineTtsConfig(model=OfflineTtsModelConfig(vits=OfflineTtsVitsModelConfig(model=model.path,tokens=File(dir,"tokens.txt").path,dataDir=File(dir,"espeak-ng-data").path),numThreads=3)))
        if(!speaking.get()) { tts.release(); return }
        try {
            val rate=tts.sampleRate()
            val output=AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(AudioTrack.getMinBufferSize(rate,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_FLOAT).coerceAtLeast(rate*4)).setTransferMode(AudioTrack.MODE_STREAM).build()
            try {
                check(output.state==AudioTrack.STATE_INITIALIZED) { "Audioausgabe konnte nicht gestartet werden." }
                output.play()
                var written=0L
                var writeFailed=false
                for (line in text.lineSequence().flatMap { it.chunked(400).asSequence() }) {
                    if(!speaking.get() || writeFailed) break
                    tts.generateWithCallback(line,callback={ samples ->
                        var position=0
                        while(position<samples.size && speaking.get()) {
                            val count=output.write(samples,position,minOf(2048,samples.size-position),AudioTrack.WRITE_BLOCKING)
                            if(count<=0) { writeFailed=true; break }
                            position+=count
                            written+=count
                        }
                        if(speaking.get() && position==samples.size) 1 else 0
                    })
                }
                check(!writeFailed || !speaking.get()) { "Audio konnte nicht wiedergegeben werden." }
                val deadline=System.nanoTime()+10_000_000_000L
                while(speaking.get() && output.playbackHeadPosition.toLong()<written && System.nanoTime()<deadline) Thread.sleep(15)
            } finally { try { output.stop() } finally { output.release() } }
        } finally { speaking.set(false); tts.release() }
    }
}
