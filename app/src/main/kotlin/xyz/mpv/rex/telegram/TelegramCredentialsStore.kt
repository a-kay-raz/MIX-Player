package xyz.mpv.rex.telegram

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores the user-entered Telegram api_id/api_hash encrypted with an
 * Android Keystore AES-GCM key. Nothing is baked into the APK or repo.
 */
class TelegramCredentialsStore(context: Context) {

  data class Credentials(
    val apiId: Int,
    val apiHash: String,
  )

  private val prefs =
    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  fun load(): Credentials? {
    val ivB64 = prefs.getString(KEY_IV, null) ?: return null
    val dataB64 = prefs.getString(KEY_DATA, null) ?: return null
    return try {
      val iv = Base64.decode(ivB64, Base64.NO_WRAP)
      val data = Base64.decode(dataB64, Base64.NO_WRAP)
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
      val plain = String(cipher.doFinal(data), Charsets.UTF_8)
      val parts = plain.split("\n", limit = 2)
      if (parts.size != 2) return null
      val apiId = parts[0].trim().toIntOrNull() ?: return null
      val apiHash = parts[1].trim()
      if (apiId <= 0 || apiHash.isEmpty()) null else Credentials(apiId, apiHash)
    } catch (e: Exception) {
      null
    }
  }

  /** Cheap presence check (no keystore decrypt) for UI state decisions. */
  fun hasSaved(): Boolean = prefs.contains(KEY_IV) && prefs.contains(KEY_DATA)

  /**
   * Encrypts and stores the credentials. Returns false on any keystore /
   * cipher / disk failure so the caller can show an error instead of
   * silently starting TDLib with credentials that were never saved.
   * commit() (not apply()) so a disk failure is reported, not hidden.
   */
  fun save(credentials: Credentials): Boolean {
    return try {
      val plain = "${credentials.apiId}\n${credentials.apiHash}".toByteArray(Charsets.UTF_8)
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
      val iv = cipher.iv
      val data = cipher.doFinal(plain)
      prefs.edit()
        .putString(KEY_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
        .putString(KEY_DATA, Base64.encodeToString(data, Base64.NO_WRAP))
        .commit()
    } catch (e: Exception) {
      false
    }
  }

  /** Returns false when the stored credentials could not be removed. */
  fun clear(): Boolean {
    return try {
      prefs.edit().remove(KEY_IV).remove(KEY_DATA).commit()
    } catch (e: Exception) {
      false
    }
  }

  private fun getOrCreateKey(): SecretKey {
    val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER)
    keyStore.load(null)
    val existing = keyStore.getKey(KEY_ALIAS, null)
    if (existing is SecretKey) return existing
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
    val spec = KeyGenParameterSpec.Builder(
      KEY_ALIAS,
      KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
    )
      .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
      .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
      .setKeySize(256)
      .build()
    generator.init(spec)
    return generator.generateKey()
  }

  companion object {
    private const val PREFS_NAME = "telegram_secure"
    private const val KEY_IV = "api_iv"
    private const val KEY_DATA = "api_data"
    private const val KEY_ALIAS = "rex_tg_credentials"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
  }
}
