package de.jarvis.offline.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import de.jarvis.offline.domain.CalendarImport
import de.jarvis.offline.domain.readCalendar
import org.apache.commons.compress.archivers.ArchiveEntry
import org.apache.commons.compress.archivers.ArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.time.ZonedDateTime
import java.security.MessageDigest

class Imports(private val context: Context) {
    fun name(uri: Uri): String = context.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use { if(it.moveToFirst()) it.getString(0) else null } ?: "Dokument"
    fun model(uri: Uri, progress: (String)->Unit): String {
        val dir=File(context.noBackupFilesDir,"models").apply { mkdirs() }
        val temp=File(dir,"import.part"); temp.delete()
        try {
            val digest=MessageDigest.getInstance("SHA-256"); var total=0L
            context.contentResolver.openInputStream(uri)!!.use { input -> temp.outputStream().use { out ->
                val magic=ByteArray(4); check(input.read(magic)==4 && magic.contentEquals(byteArrayOf(71,71,85,70))) { "Keine GGUF-Datei" }
                out.write(magic); digest.update(magic); total=4
                val buffer=ByteArray(1024*1024)
                while(true) { val n=input.read(buffer); if(n<0) break
                    check(dir.usableSpace>n+64L*1024*1024) { "Nicht genug freier Speicher" }
                    out.write(buffer,0,n); digest.update(buffer,0,n); total+=n
                    progress("Modell kopieren · ${total/1024/1024} MB")
                }
                out.fd.sync()
            } }
            require(total>1024) { "Modelldatei ist unvollständig" }
            val sha=digest.digest().joinToString("") { "%02x".format(it) }
            val target=File(dir,"$sha.gguf")
            if(target.exists()) temp.delete() else check(temp.renameTo(target)) { "Modelldatei konnte nicht übernommen werden" }
            return target.absolutePath
        } finally { temp.delete() }
    }
    fun document(uri: Uri, repo: Repository): String {
        val title=name(uri).take(180)
        val bytes=context.contentResolver.openInputStream(uri)!!.use { input ->
            val out=java.io.ByteArrayOutputStream(); val buffer=ByteArray(65536); var total=0
            while(true) { val n=input.read(buffer); if(n<0) break; total+=n; require(total<=40*1024*1024) { "Dokument ist größer als 40 MB. Bitte aufteilen." }; out.write(buffer,0,n) }
            out.toByteArray()
        }
        require(bytes.size<=40*1024*1024) { "Dokument ist größer als 40 MB. Bitte aufteilen." }
        val pdf=bytes.take(4).toByteArray().contentEquals("%PDF".toByteArray())
        val pages=if(pdf) PDDocument.load(bytes).use { doc ->
            check(!doc.isEncrypted && doc.currentAccessPermission.canExtractContent()) { "PDF ist geschützt" }
            require(doc.numberOfPages<=1500) { "PDF hat zu viele Seiten. Bitte aufteilen." }
            (1..doc.numberOfPages).map { page -> page as Int? to PDFTextStripper().apply { startPage=page; endPage=page }.getText(doc) }
        } else {
            require(!bytes.contains(0.toByte())) { "Bitte eine UTF-8-TXT-Datei oder PDF wählen" }
            listOf(null to bytes.toString(Charsets.UTF_8))
        }
        check(pages.any { it.second.isNotBlank() }) { "Kein extrahierbarer Text. Diese PDF benötigt lokale OCR; OCR ist noch nicht enthalten." }
        repo.addDocument(title,pages)
        return "$title importiert · ${pages.size} Textseite(n)"
    }
    fun calendar(uri: Uri, now: ZonedDateTime): CalendarImport {
        val limit = 3 * 1024 * 1024
        val bytes = context.contentResolver.openInputStream(uri)?.use { readBounded(it,limit + 1) }
            ?: error("ICS-Datei konnte nicht geöffnet werden.")
        require(bytes.size <= limit) { "Die ICS-Datei ist größer als 3 MB." }
        return try { readCalendar(bytes.inputStream(),now) }
        catch(e: net.fortuna.ical4j.data.ParserException) { throw IllegalArgumentException("Die Datei ist kein lesbarer ICS-Kalender.",e) }
    }

    fun speechPackage(uri: Uri, kind: String): String {
        require(kind in setOf("asr","tts"))
        val base = File(context.noBackupFilesDir,"speech").apply { mkdirs() }
        val staging = File(base,"$kind.part").apply { deleteRecursively(); mkdirs() }
        try {
            val stream = context.contentResolver.openInputStream(uri)?.buffered()
                ?: error("Sprachpaket konnte nicht geöffnet werden.")
            stream.use { input ->
                input.mark(3)
                val header = readBounded(input,3)
                input.reset()
                val archive: ArchiveInputStream<out ArchiveEntry> = when {
                    header.contentEquals(byteArrayOf(66,90,104)) && kind == "tts" ->
                        TarArchiveInputStream(BZip2CompressorInputStream(input))
                    header.size >= 2 && header[0] == 80.toByte() && header[1] == 75.toByte() ->
                        ZipArchiveInputStream(input)
                    else -> error("Wähle ein ZIP oder ein Piper-Archiv im Format tar.bz2.")
                }
                archive.use { extractSpeech(it,staging,base) }
            }
            val modelDir = staging.walkTopDown().filter { it.isDirectory }.firstOrNull { dir ->
                File(dir,"tokens.txt").isFile && if(kind=="asr") {
                    File(dir,"encoder.int8.onnx").isFile && File(dir,"decoder.int8.onnx").isFile
                } else {
                    File(dir,"espeak-ng-data").isDirectory &&
                        dir.listFiles()?.any { it.isFile && it.extension=="onnx" } == true
                }
            } ?: error(if(kind=="asr") "Whisper benötigt encoder.int8.onnx, decoder.int8.onnx und tokens.txt."
                else "Piper benötigt ein ONNX-Modell, tokens.txt und espeak-ng-data im selben Ordner.")
            if(kind=="tts" && !File(modelDir,"model.onnx").isFile) {
                val model = modelDir.listFiles()?.singleOrNull { it.isFile && it.extension=="onnx" }
                    ?: error("Das Piper-Archiv muss genau ein ONNX-Modell enthalten.")
                check(model.renameTo(File(modelDir,"model.onnx"))) { "Piper-Modell konnte nicht übernommen werden." }
            }
            val dest = File(base,"$kind-${System.nanoTime()}")
            check(staging.renameTo(dest)) { "Sprachpaket konnte nicht übernommen werden." }
            return dest.absolutePath
        } finally { staging.deleteRecursively() }
    }

    private fun readBounded(input: java.io.InputStream, limit: Int): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(minOf(limit,8192))
        while(output.size() < limit) {
            val count = input.read(buffer,0,minOf(buffer.size,limit-output.size()))
            if(count < 0) break
            output.write(buffer,0,count)
        }
        return output.toByteArray()
    }

    private fun extractSpeech(archive: ArchiveInputStream<out ArchiveEntry>, staging: File, base: File) {
        var total = 0L
        var count = 0
        val buffer = ByteArray(65536)
        while(true) {
            val entry = archive.nextEntry ?: break
            check(++count <= 15_000) { "Zu viele Archiveinträge." }
            require(entry !is TarArchiveEntry || entry.isDirectory || (entry.isFile && !entry.isSymbolicLink && !entry.isLink && !entry.isSparse)) {
                "Das Archiv enthält einen nicht unterstützten Eintrag."
            }
            val target = File(staging,entry.name)
            require(target.canonicalPath.startsWith(staging.canonicalPath+File.separator)) { "Unsicherer Archivpfad." }
            if(entry.isDirectory) { target.mkdirs(); continue }
            target.parentFile?.mkdirs()
            target.outputStream().use { out ->
                while(true) {
                    val size = archive.read(buffer)
                    if(size < 0) break
                    total += size
                    require(total <= 2L*1024*1024*1024 && base.usableSpace > 64L*1024*1024) { "Sprachpaket zu groß oder Speicher voll." }
                    out.write(buffer,0,size)
                }
            }
        }
    }
}
