package cn.ctgu.timetable.school

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 可选的「自动登录」凭据：学号 + 密码。
 *
 * 只有用户主动开启自动登录时才会写入；使用 Android Keystore 的 AES-GCM 加密，
 * 存在 noBackupFilesDir，不会进系统备份，也不会发往任何服务器。
 * 密码只用于填充学校自己的登录网页，不写日志、不进入 UI 状态。
 */
class CredentialVault(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "ctgu-credentials.bin"))
    private val alias = "ctgu-credentials-v1"

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) throw SchoolFailure("无法读取保存的账号信息。")
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(
                    alias,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
        }.generateKey()
    }

    fun save(username: String, password: String) {
        val data = JsonObject().apply {
            addProperty("username", username)
            addProperty("password", password)
        }.toString().toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        val encrypted = try {
            cipher.doFinal(data)
        } finally {
            data.fill(0)
        }
        val stream = file.startWrite()
        try {
            stream.write(byteArrayOf(1, cipher.iv.size.toByte()))
            stream.write(cipher.iv)
            stream.write(encrypted)
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }

    fun load(): Pair<String, String>? {
        val bytes = try {
            file.readFully()
        } catch (_: java.io.FileNotFoundException) {
            return null
        }
        return runCatching {
            require(bytes.size > 30 && bytes[0].toInt() == 1)
            val ivSize = bytes[1].toInt() and 255
            require(ivSize == 12 && bytes.size > 2 + ivSize + 16)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                key(create = false),
                GCMParameterSpec(128, bytes.copyOfRange(2, 2 + ivSize)),
            )
            val plain = cipher.doFinal(bytes.copyOfRange(2 + ivSize, bytes.size))
            try {
                val obj = JsonParser.parseString(plain.toString(Charsets.UTF_8)).asJsonObject
                val username = obj.get("username")?.asString.orEmpty()
                val password = obj.get("password")?.asString.orEmpty()
                if (username.isBlank() || password.isBlank()) null else username to password
            } finally {
                plain.fill(0)
            }
        }.getOrNull()
    }

    fun clear() {
        file.delete()
        runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
        }
    }
}
