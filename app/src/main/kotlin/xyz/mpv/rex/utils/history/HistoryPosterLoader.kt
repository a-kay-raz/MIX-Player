package xyz.mpv.rex.utils.history

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import xyz.mpv.rex.stream.StremioClient
import xyz.mpv.rex.telegram.TelegramManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Loads history posters saved on RecentlyPlayed entries.
 *
 * Two ref forms: an http(s) poster URL (StreaM) and
 * tgthumb://<chatId>/<messageId> (Telegram), resolved through TDLib so the
 * thumbnail follows the message instead of a stale local path.
 */
object HistoryPosterLoader {
  private val cache = object : LruCache<String, Bitmap>(16 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
  }

  suspend fun load(context: Context, ref: String): Bitmap? {
    cache.get(ref)?.let { return it }
    val bitmap = when {
      ref.startsWith("http://") || ref.startsWith("https://") ->
        runCatching { StremioClient.loadPoster(ref) }.getOrNull()
      ref.startsWith("tgthumb://") -> loadTelegramThumb(context, ref)
      else -> null
    }
    if (bitmap != null) cache.put(ref, bitmap)
    return bitmap
  }

  private suspend fun loadTelegramThumb(context: Context, ref: String): Bitmap? {
    val parts = ref.removePrefix("tgthumb://").split("/")
    val chatId = parts.getOrNull(0)?.toLongOrNull() ?: return null
    val messageId = parts.getOrNull(1)?.toLongOrNull() ?: return null
    return withContext(Dispatchers.IO) {
      runCatching {
        // No saved api_id/api_hash: never start TDLib just for a poster.
        if (!TelegramManager.hasSavedCredentials(context.applicationContext)) {
          return@runCatching null
        }
        // Crash-loop safe mode: never cold-start TDLib just for a poster.
        if (xyz.mpv.rex.utils.StartupGuard.safeMode) {
          return@runCatching null
        }
        TelegramManager.ensureStarted(context.applicationContext)
        // Cold TDLib start (e.g. Recents opened first after a crash) can
        // take well over 8s to reach Ready; giving up there left the card
        // blank for the whole session because nothing retried.
        if (!TelegramManager.awaitReady(25_000L)) return@runCatching null
        val item = TelegramManager.getVideoItem(chatId, messageId)
          ?: TelegramManager.getVideoItem(chatId, messageId)
          ?: return@runCatching null
        // Full thumbnail first, but only briefly: the minithumbnail is
        // already in hand and beats a blank card while a slow thumbnail
        // download stalls.
        val thumbId = item.thumbnailFileId
        if (thumbId != null) {
          TelegramManager.requestThumbnail(thumbId)
          repeat(12) {
            val local = TelegramManager.fileStates.value[thumbId]?.local
            val path = local?.path
            if (!path.isNullOrBlank() &&
              (local.isDownloadingCompleted || local.downloadedPrefixSize > 0L)
            ) {
              BitmapFactory.decodeFile(path)?.let { return@runCatching it }
            }
            delay(250L)
          }
        }
        item.minithumbnail?.takeIf { it.isNotEmpty() }?.let {
          BitmapFactory.decodeByteArray(it, 0, it.size)
        }
      }.getOrNull()
    }
  }
}
