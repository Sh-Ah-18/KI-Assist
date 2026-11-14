package de.jarvis.offline.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.io.File

object Vault {
    private const val ALIAS = "jarvis.database.wrap.v1"
    @Synchronized fun databaseKey(context: Context): ByteArray {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val wrapped = File(context.noBackupFilesDir, "database-key.v1")
        if (!store.containsAlias(ALIAS)) {
            check(!wrapped.exists()) { "Keystore-Schlüssel fehlt. Daten werden nicht überschrieben." }
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
                generateKey()
            }
        }
        val key = store.getKey(ALIAS, null) as SecretKey
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        if (wrapped.exists()) {
            val b = wrapped.readBytes(); check(b.size == 60) { "Beschädigter Datenbankschlüssel" }
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, b.copyOfRange(0, 12)))
            return cipher.doFinal(b.copyOfRange(12, b.size))
        }
        check(!context.getDatabasePath("jarvis.db").exists()) { "Verschlüsselte Datenbank vorhanden, Schlüssel fehlt" }
        val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val tmp = File(context.noBackupFilesDir, "key.tmp")
        tmp.outputStream().use { it.write(cipher.iv + cipher.doFinal(raw)); it.fd.sync() }
        check(tmp.renameTo(wrapped)) { "Schlüssel konnte nicht gesichert werden" }
        return raw
    }
}
