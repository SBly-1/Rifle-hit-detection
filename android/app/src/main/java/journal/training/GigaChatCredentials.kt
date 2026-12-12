package journal.training

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal enum class GigaChatScope(val label: Int, val apiValue: String) {
    Personal(R.string.assistant_scope_personal, "GIGACHAT_API_PERS"),
    Business(R.string.assistant_scope_business, "GIGACHAT_API_B2B"),
    Corporate(R.string.assistant_scope_corporate, "GIGACHAT_API_CORP"),
}

internal class GigaChatCredentials(val authorizationKey: String, val scope: GigaChatScope)

internal class GigaChatCredentialStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "gigachat-credentials"))
    private val alias = "journal.gigachat.credentials"

    fun exists(): Boolean = file.baseFile.exists()

    fun read(): GigaChatCredentials {
        val encrypted = file.readFully()
        val key = requireNotNull(keyStore().getKey(alias, null) as? SecretKey)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, encrypted.copyOfRange(0, 12)))
        val data = JSONObject(cipher.doFinal(encrypted.copyOfRange(12, encrypted.size)).decodeToString())
        return GigaChatCredentials(data.getString("key"), GigaChatScope.valueOf(data.getString("scope")))
    }

    fun save(credentials: GigaChatCredentials) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val key = keyStore().getKey(alias, null) as? SecretKey ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build())
                generateKey()
            }
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val data = JSONObject().put("key", credentials.authorizationKey).put("scope", credentials.scope.name)
        val encrypted = cipher.doFinal(data.toString().encodeToByteArray())
        val output = file.startWrite()
        try {
            output.write(cipher.iv)
            output.write(encrypted)
            file.finishWrite(output)
        } catch (failure: Exception) {
            file.failWrite(output)
            throw failure
        }
    }

    fun clear() {
        keyStore().deleteEntry(alias)
        file.delete()
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
}
