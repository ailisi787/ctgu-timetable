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
 * 只保存教务网页登录后的 Cookie，不保存学号密码。
 * Cookie 用 Android Keystore 的 AES-GCM 加密后写入 noBackupFilesDir。
 */
class LoginVault(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "ctgu-session.bin"))
    private val alias = "ctgu-session-v1"

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) throw SchoolFailure("无法读取保存的登录信息，请退出账号后重新登录。")
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }

    fun save(session: CtguSession) {
        val data = JsonObject().apply {
            addProperty("cookie", session.cookie)
            addProperty("account", session.account)
        }.toString().toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        val encrypted = try { cipher.doFinal(data) } finally { data.fill(0) }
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

    fun load(): CtguSession? {
        val bytes = try { file.readFully() } catch (_: java.io.FileNotFoundException) { return null }
        require(bytes.size > 30 && bytes[0].toInt() == 1)
        val ivSize = bytes[1].toInt() and 255
        require(ivSize == 12 && bytes.size > 2 + ivSize + 16)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(128, bytes.copyOfRange(2, 2 + ivSize)))
        val plain = cipher.doFinal(bytes.copyOfRange(2 + ivSize, bytes.size))
        return try {
            val obj = JsonParser.parseString(plain.toString(Charsets.UTF_8)).asJsonObject
            val cookie = obj.get("cookie")?.asString.orEmpty()
            val account = obj.get("account")?.asString.orEmpty()
            require(cookie.isNotBlank() && account.isNotBlank())
            CtguSession(cookie, account)
        } finally {
            plain.fill(0)
        }
    }

    fun clear() {
        file.delete()
        check(!file.baseFile.exists())
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
    }
}
