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
        TelegramManager.ensureStarted(context.applicationContext)
        if (!TelegramManager.awaitReady(8_000L)) return@runCatching null
        val item = TelegramManager.getVideoItem(chatId, messageId) ?: return@runCatching null
        // Full thumbnail file first (download is tiny), minithumbnail as the
        // instant fallback while it arrives.
        val thumbId = item.thumbnailFileId
        if (thumbId != null) {
          TelegramManager.requestThumbnail(thumbId)
          repeat(20) {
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
