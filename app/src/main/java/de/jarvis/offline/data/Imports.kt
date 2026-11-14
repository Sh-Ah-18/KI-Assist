package de.jarvis.offline.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.util.zip.ZipInputStream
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
    fun speechZip(uri: Uri, kind: String): String {
        require(kind in setOf("asr","tts"))
        val base=File(context.noBackupFilesDir,"speech").apply { mkdirs() }
        val staging=File(base,"$kind.part"); staging.deleteRecursively(); staging.mkdirs()
        try {
            var total=0L; var count=0
            ZipInputStream(context.contentResolver.openInputStream(uri)!!).use { zip ->
                while(true) {
                    val entry=zip.nextEntry ?: break
                    check(++count<=15000) { "Zu viele ZIP-Einträge" }
                    val target=File(staging,entry.name)
                    require(target.canonicalPath.startsWith(staging.canonicalPath+File.separator)) { "Unsicherer ZIP-Pfad" }
                    if(entry.isDirectory) { target.mkdirs(); continue }
                    target.parentFile!!.mkdirs()
                    target.outputStream().use { out -> val b=ByteArray(65536)
                        while(true) { val n=zip.read(b); if(n<0) break; total+=n
                            require(total<=2L*1024*1024*1024 && base.usableSpace>64L*1024*1024) { "Sprachpaket zu groß oder Speicher voll" }
                            out.write(b,0,n)
                        }
                    }
                }
            }
            val files=staging.walkTopDown().filter { it.isFile }.toList()
            fun has(name: String)=files.any { it.name==name }
            if(kind=="asr") require(has("encoder.int8.onnx") && has("decoder.int8.onnx") && has("tokens.txt")) { "Whisper-Paket benötigt encoder.int8.onnx, decoder.int8.onnx und tokens.txt im selben Ordner (siehe Anleitung)." }
            else require(has("model.onnx") && has("tokens.txt") && files.any { it.parentFile?.name=="espeak-ng-data" || it.path.contains("espeak-ng-data/") }) { "VITS/Piper-Paket benötigt model.onnx, tokens.txt und espeak-ng-data (siehe Anleitung)." }
            val dest=File(base,"$kind-${System.nanoTime()}"); check(staging.renameTo(dest))
            return dest.absolutePath
        } finally { staging.deleteRecursively() }
    }
}
