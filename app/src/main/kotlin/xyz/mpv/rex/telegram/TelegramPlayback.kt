package xyz.mpv.rex.telegram

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import xyz.mpv.rex.ui.player.PlayerActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Playback entry points + stable identity encoding for Telegram videos.
 *
 * Stable identity: tg://video/<chatId>/<messageId>/<fileId>/<encodedFileName>
 * (chatId goes in the path, not the host: channel ids are negative and
 * Uri host parsing is not reliable for them.)
 * This is what Recents stores. At play time it is resolved back to a fresh
 * loopback range URL whose path tail is tg/<chatId>/<messageId>/<fileId>/...
 * so PlayerActivity can derive the same resume key regardless of the
 * changing localhost port/token.
 */
object TelegramPlayback {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

  fun stablePath(item: TelegramVideoItem): String {
    return "tg://video/${item.chatId}/${item.messageId}/${item.fileId}/${Uri.encode(item.fileName)}"
  }

  fun isTelegramPath(path: String): Boolean = path.startsWith("tg://")

  /** Resume/history key for a Telegram stream URI, or null if not Telegram. */
  fun identityFromUri(uri: Uri): String? {
    // Only our own loopback stream server is Telegram. A remote URL that
    // merely contains a /tg/<id>/<id> path tail is not.
    val host = uri.host?.lowercase()
    if (host != "127.0.0.1" && host != "localhost") return null
    val segments = uri.pathSegments ?: return null
    val tgIndex = segments.indexOf("tg")
    if (tgIndex < 0 || tgIndex + 2 >= segments.size) return null
    val chatId = segments[tgIndex + 1].toLongOrNull() ?: return null
    val messageId = segments[tgIndex + 2].toLongOrNull() ?: return null
    return "telegram_${chatId}_$messageId"
  }

  /** Stable tg:// path reconstructed from a loopback stream URI, or null. */
  fun stablePathFromUri(uri: Uri): String? {
    val segments = uri.pathSegments ?: return null
    val tgIndex = segments.indexOf("tg")
    if (tgIndex < 0 || tgIndex + 3 >= segments.size) return null
    val chatId = segments[tgIndex + 1].toLongOrNull() ?: return null
    val messageId = segments[tgIndex + 2].toLongOrNull() ?: return null
    val fileId = segments[tgIndex + 3].toIntOrNull() ?: return null
    val fileName = if (tgIndex + 4 < segments.size) {
      segments[tgIndex + 4]
    } else {
      "video_$messageId.mp4"
    }
    return "tg://video/$chatId/$messageId/$fileId/${Uri.encode(fileName)}"
  }

  data class ParsedStablePath(
    val chatId: Long,
    val messageId: Long,
    val fileId: Int,
    val fileName: String,
  )

  fun parseStablePath(path: String): ParsedStablePath? {
    if (!isTelegramPath(path)) return null
    val uri = Uri.parse(path)
    // tg://video/<chatId>/<messageId>/<fileId>/<fileName>
    if (uri.host != "video") return null
    val segments = uri.pathSegments ?: return null
    if (segments.size < 3) return null
    val chatId = segments[0].toLongOrNull() ?: return null
    val messageId = segments[1].toLongOrNull() ?: return null
    val fileId = segments[2].toIntOrNull() ?: return null
    val fileName = if (segments.size >= 4) segments[3] else "video_$messageId.mp4"
    return ParsedStablePath(chatId, messageId, fileId, fileName)
  }

  /** Plays [items] in the existing REX player as a playlist. */
  fun playItems(context: Context, items: List<TelegramVideoItem>, index: Int) {
    if (items.isEmpty() || index !in items.indices) return
    val server = try {
      TelegramStreamServer.getInstance()
    } catch (e: Exception) {
      Toast.makeText(context, "Could not start the stream server: ${e.message}", Toast.LENGTH_LONG).show()
      return
    }
    val uris = ArrayList<Uri>()
    for (item in items) {
      uris.add(Uri.parse(server.register(item)))
    }
    val current = items[index]
    // Start the bounded download window now, before the player opens and
    // probes, so first bytes arrive sooner. Only the tapped item, not the
    // whole playlist.
    TelegramManager.prefetchStream(current)
    val intent = Intent(Intent.ACTION_VIEW, uris[index])
    intent.setClass(context, PlayerActivity::class.java)
    intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
    intent.putParcelableArrayListExtra("playlist", uris)
    intent.putStringArrayListExtra("playlist_titles", ArrayList(items.map { it.title }))
    intent.putExtra("playlist_index", index)
    intent.putExtra("internal_launch", true)
    intent.putExtra("launch_source", "telegram")
    intent.putExtra("title", current.title)
    intent.putExtra("filename", current.fileName)
    intent.putExtra("telegram_identity", "telegram_${current.chatId}_${current.messageId}")
    // Dimensions let orientation (Video/Smart) settle before the stream
    // probes, instead of jumping after load.
    if (current.width > 0) intent.putExtra("width", current.width)
    if (current.height > 0) intent.putExtra("height", current.height)
    intent.setDataAndType(uris[index], current.mimeType)
    if (context !is Activity) {
      intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
  }

  /**
   * Aims the prefetch window at the resume position (estimated byte offset
   * from duration) before mpv opens the stream, instead of byte 0.
   * No-op when the item/duration is unknown; the first range request
   * re-aims the window exactly either way.
   */
  fun prefetchForResume(uri: Uri, startPositionSeconds: Double) {
    if (startPositionSeconds <= 0.0) return
    val segments = uri.pathSegments ?: return
    val tgIndex = segments.indexOf("tg")
    if (tgIndex < 0 || tgIndex + 3 >= segments.size) return
    val chatId = segments[tgIndex + 1].toLongOrNull() ?: return
    val messageId = segments[tgIndex + 2].toLongOrNull() ?: return
    val fileId = segments[tgIndex + 3].toIntOrNull() ?: return
    val item = TelegramStreamServer.getInstance().itemFor(chatId, messageId, fileId) ?: return
    if (item.durationSec <= 0 || item.sizeBytes <= 0L) return
    val fraction = (startPositionSeconds / item.durationSec).coerceIn(0.0, 1.0)
    val offset = (item.sizeBytes * fraction).toLong()
    TelegramManager.prefetchStreamAt(item, offset)
  }

  /** Resolves a stored tg:// path (from Recents) and plays it. */
  fun playStored(context: Context, stablePath: String) {
    val parsed = parseStablePath(stablePath)
    if (parsed == null) {
      Toast.makeText(context, "Invalid Telegram video link", Toast.LENGTH_SHORT).show()
      return
    }
    val appContext = context.applicationContext
    TelegramManager.ensureStarted(appContext)
    // Login-needed states cannot become Ready on their own: toast at once
    // instead of hanging on awaitReady. Connecting/LoggingOut still wait.
    when (TelegramManager.authState.value) {
      is TelegramAuthState.NoCredentials -> {
        Toast.makeText(
          context,
          "Complete Telegram setup/login in the Telegram tab first.",
          Toast.LENGTH_LONG,
        ).show()
        return
      }
      is TelegramAuthState.WaitPhone,
      is TelegramAuthState.WaitCode,
      is TelegramAuthState.WaitPassword,
      is TelegramAuthState.Unsupported,
      is TelegramAuthState.Closed -> {
        Toast.makeText(
          context,
          "Telegram login is not complete. Finish login in the Telegram tab first.",
          Toast.LENGTH_LONG,
        ).show()
        return
      }
      else -> Unit
    }
    scope.launch {
      val ready = withContext(Dispatchers.IO) {
        TelegramManager.awaitReady(20_000L)
      }
      if (!ready) {
        Toast.makeText(
          context,
          "Telegram login is not ready. Check login in the Telegram tab.",
          Toast.LENGTH_LONG,
        ).show()
        return@launch
      }
      val item = try {
        withContext(Dispatchers.IO) {
          TelegramManager.getVideoItem(parsed.chatId, parsed.messageId)
        }
      } catch (e: Exception) {
        null
      }
      if (item == null) {
        Toast.makeText(
          context,
          "Telegram video not found (it may have been deleted)",
          Toast.LENGTH_LONG,
        ).show()
        return@launch
      }
      playItems(context, listOf(item), 0)
    }
  }
}
