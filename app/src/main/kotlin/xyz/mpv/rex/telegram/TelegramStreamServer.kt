package xyz.mpv.rex.telegram

import android.net.Uri
import android.util.Log
import fi.iki.elonen.NanoHTTPD
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking

/**
 * Loopback-only HTTP range server bridging mpv to TDLib range downloads.
 *
 * URL shape: http://127.0.0.1:<port>/<token>/tg/<chatId>/<messageId>/<fileId>/<fileName>
 * The token is random per server start; the tg/... tail is the stable
 * identity PlayerActivity uses for resume/history, so the changing
 * port/token never breaks playback state.
 */
class TelegramStreamServer private constructor() : NanoHTTPD("127.0.0.1", 0) {

  private val token: String = generateToken()
  private val items = ConcurrentHashMap<String, TelegramVideoItem>()

  fun register(item: TelegramVideoItem): String {
    items[keyOf(item.chatId, item.messageId, item.fileId)] = item
    return urlFor(item)
  }

  fun clearRegistered() {
    items.clear()
  }

  fun itemFor(chatId: Long, messageId: Long, fileId: Int): TelegramVideoItem? =
    items[keyOf(chatId, messageId, fileId)]

  private fun keyOf(chatId: Long, messageId: Long, fileId: Int): String =
    "$chatId:$messageId:$fileId"

  fun urlFor(item: TelegramVideoItem): String {
    val encodedName = Uri.encode(item.fileName)
    return "http://127.0.0.1:$listeningPort/$token/tg/${item.chatId}/${item.messageId}/${item.fileId}/$encodedName"
  }

  override fun serve(session: IHTTPSession): Response {
    val segments = session.uri.split('/').filter { it.isNotEmpty() }
    // [token, "tg", chatId, messageId, fileId, fileName]
    if (segments.size < 6 || segments[0] != token || segments[1] != "tg") {
      return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found")
    }
    val chatId = segments[2].toLongOrNull()
      ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found")
    val messageId = segments[3].toLongOrNull()
      ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found")
    val fileId = segments[4].toIntOrNull()
      ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found")
    val item = items[keyOf(chatId, messageId, fileId)]
      ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not registered")

    val size = item.sizeBytes
    if (size <= 0L) {
      return newFixedLengthResponse(
        Response.Status.INTERNAL_ERROR,
        MIME_PLAINTEXT,
        "Unknown file size",
      )
    }

    val isHead = session.method == Method.HEAD
    val rangeHeader = session.headers["range"]
    var start = 0L
    var end = size - 1
    var partial = false
    // Open-ended (no range, or bytes=start-) is the main sequential stream;
    // bounded ranges may be metadata probes (see TelegramManager.acquireStream).
    var openEnded = true

    if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=")) {
      val spec = rangeHeader.removePrefix("bytes=").substringBefore(',').trim()
      val dash = spec.indexOf('-')
      if (dash >= 0) {
        val startPart = spec.substring(0, dash).trim()
        val endPart = spec.substring(dash + 1).trim()
        if (startPart.isEmpty()) {
          // Suffix range: last N bytes.
          val suffix = endPart.toLongOrNull()
          if (suffix == null || suffix <= 0L) {
            return rangeNotSatisfiable(size)
          }
          start = maxOf(0L, size - suffix)
          end = size - 1
          openEnded = false
        } else {
          val parsedStart = startPart.toLongOrNull()
            ?: return rangeNotSatisfiable(size)
          start = parsedStart
          if (endPart.isEmpty()) {
            end = size - 1
          } else {
            end = minOf(endPart.toLongOrNull() ?: (size - 1), size - 1)
            openEnded = false
          }
        }
        if (start > end || start >= size) {
          return rangeNotSatisfiable(size)
        }
        partial = true
      }
    }

    val length = end - start + 1
    val status = if (partial) Response.Status.PARTIAL_CONTENT else Response.Status.OK

    if (isHead) {
      val response = newFixedLengthResponse(status, item.mimeType, ByteArray(0).inputStream(), 0L)
      addStreamHeaders(response, item, start, end, size, length, partial)
      return response
    }

    val handle = TelegramManager.acquireStream(item.fileId, start, end, openEnded)
    // Aim the download window now, in parallel with mpv reading headers,
    // instead of only when the first body read arrives.
    TelegramManager.kickStream(handle, size)
    val stream = TelegramRangeInputStream(item, start, end, handle)
    val response = newFixedLengthResponse(status, item.mimeType, stream, length)
    addStreamHeaders(response, item, start, end, size, length, partial)
    return response
  }

  private fun addStreamHeaders(
    response: Response,
    item: TelegramVideoItem,
    start: Long,
    end: Long,
    size: Long,
    length: Long,
    partial: Boolean,
  ) {
    response.addHeader("Accept-Ranges", "bytes")
    response.addHeader("Content-Length", length.toString())
    response.addHeader("Cache-Control", "no-store")
    if (partial) {
      response.addHeader("Content-Range", "bytes $start-$end/$size")
    }
  }

  private fun rangeNotSatisfiable(size: Long): Response {
    val response = newFixedLengthResponse(
      Response.Status.RANGE_NOT_SATISFIABLE,
      MIME_PLAINTEXT,
      "Range not satisfiable",
    )
    response.addHeader("Content-Range", "bytes */$size")
    return response
  }

  companion object {
    private const val TAG = "TelegramStreamServer"

    @Volatile
    private var instance: TelegramStreamServer? = null

    fun getInstance(): TelegramStreamServer {
      val existing = instance
      if (existing != null) return existing
      return synchronized(this) {
        val current = instance
        if (current != null) {
          current
        } else {
          val created = TelegramStreamServer()
          created.start()
          Log.d(TAG, "Started on 127.0.0.1:${created.listeningPort}")
          instance = created
          created
        }
      }
    }

    /** Drops registered stream items (logout/reset). Server keeps running. */
    fun clearRegistered() {
      instance?.clearRegistered()
    }

    private fun generateToken(): String {
      val bytes = ByteArray(16)
      SecureRandom().nextBytes(bytes)
      val builder = StringBuilder()
      for (byte in bytes) {
        builder.append(String.format("%02x", byte.toInt() and 0xFF))
      }
      return builder.toString()
    }
  }
}

/**
 * Reads [start]..[end] from TDLib's partial file, waiting for the bounded
 * download window to cover the read position. A seek by mpv arrives as a new
 * open-ended HTTP range request, which re-aims the window. Closing releases
 * the stream handle; the last close cancels the download.
 */
private class TelegramRangeInputStream(
  private val item: TelegramVideoItem,
  start: Long,
  private val end: Long,
  private val handle: TelegramManager.StreamHandle,
) : InputStream() {

  private var position: Long = start
  private var lastNotedPosition: Long = start
  private var randomAccessFile: RandomAccessFile? = null
  private var currentPath: String? = null
  // Frontier/path from the last waitForBytes result. NanoHTTPD reads in
  // small chunks, so smooth playback was paying a runBlocking +
  // waitForBytes round trip per chunk even with megabytes already
  // downloaded ahead.
  private var knownAvailableEnd: Long = 0L
  private var knownPath: String? = null
  private var knownCompleted: Boolean = false
  // NanoHTTPD copies the body in small (16 KiB) chunks; serving those
  // straight from RandomAccessFile paid a seek+read syscall per chunk
  // and, at the frontier, a waitForBytes round trip per chunk. Fill a
  // larger internal buffer from already-downloaded bytes instead and
  // serve the small reads from memory.
  private val fillBuffer = ByteArray(FILL_BUFFER_BYTES)
  private var fillLength: Int = 0
  private var fillIndex: Int = 0
  private var fillsDone: Int = 0
  private val closedFlag = AtomicBoolean(false)
  private val closed: Boolean get() = closedFlag.get()

  override fun read(): Int {
    val single = ByteArray(1)
    val count = read(single, 0, 1)
    return if (count == 1) single[0].toInt() and 0xFF else -1
  }

  override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
    if (closed) return -1
    if (length == 0) return 0
    if (position > end) return -1
    if (fillIndex < fillLength) {
      val count = minOf(length, fillLength - fillIndex)
      System.arraycopy(fillBuffer, fillIndex, buffer, offset, count)
      fillIndex += count
      position += count
      return count
    }
    val wanted = minOf(FILL_BUFFER_BYTES.toLong(), end - position + 1)
    // First fill waits for only a small chunk so first frame / seek
    // landing is not held for a big refill; later frontier fills wait
    // for a larger burst so the demuxer is fed smoothly instead of
    // stuttering on 64 KiB dribbles while cache-pause-wait=0 resumes
    // playback the moment any data flows.
    val waitChunk = if (fillsDone == 0) WAIT_CHUNK_BYTES else FRONTIER_WAIT_BYTES
    val waitBytes = minOf(wanted, waitChunk)
    if (position - lastNotedPosition >= NOTE_POSITION_STEP_BYTES) {
      lastNotedPosition = position
      TelegramManager.noteStreamPosition(handle, position)
    }
    // Fast path: this chunk is already downloaded and the frontier is
    // far ahead, so no window extension is due either (extension kicks
    // at 8 MiB of room; frontier <= window end). Read straight from
    // disk. Near the frontier, fall through to waitForBytes, which
    // kicks the extension and waits event-driven.
    val fastPath = knownPath
    if (fastPath != null && position + wanted <= knownAvailableEnd &&
      (knownCompleted || knownAvailableEnd - position > EXTEND_ROOM_BYTES)
    ) {
      val raf = openFile(fastPath)
      raf.seek(position)
      val count = raf.read(fillBuffer, 0, wanted.toInt())
      if (count > 0) {
        fillsDone++
        fillLength = count
        fillIndex = 0
        return read(buffer, offset, length)
      }
      // Unexpected EOF on supposedly-downloaded bytes: forget the
      // frontier and let the waiting path re-check real state.
      knownAvailableEnd = 0L
      knownPath = null
      knownCompleted = false
    }
    val file = runBlocking {
      TelegramManager.waitForBytes(handle, position, waitBytes, WAIT_TIMEOUT_MS, item.sizeBytes)
    }
    val local = file?.local
      ?: throw IOException("Telegram file state unavailable")
    val path = local.path
    if (path.isNullOrBlank()) {
      throw IOException("Telegram partial file path unavailable")
    }
    val availableEnd = if (local.isDownloadingCompleted) {
      item.sizeBytes
    } else {
      local.downloadOffset + local.downloadedPrefixSize
    }
    if (position >= availableEnd) {
      if (local.isDownloadingCompleted) return -1
      throw IOException("Telegram download window timeout at $position")
    }
    knownAvailableEnd = availableEnd
    knownPath = path
    knownCompleted = local.isDownloadingCompleted
    val readable = minOf(wanted, availableEnd - position)
    val raf = openFile(path)
    raf.seek(position)
    val count = raf.read(fillBuffer, 0, readable.toInt())
    if (count <= 0) {
      if (local.isDownloadingCompleted) return -1
      throw IOException("Telegram partial file read returned $count at $position")
    }
    fillsDone++
    fillLength = count
    fillIndex = 0
    return read(buffer, offset, length)
  }

  override fun available(): Int {
    val remaining = end - position + 1
    return if (remaining <= 0L) 0 else minOf(remaining, Int.MAX_VALUE.toLong()).toInt()
  }

  override fun close() {
    if (!closedFlag.compareAndSet(false, true)) return
    try {
      randomAccessFile?.close()
    } catch (e: Exception) {
      // Ignore.
    }
    randomAccessFile = null
    currentPath = null
    // Refcounted in the manager: last stream out cancels the download,
    // a closing probe restores the main window. Idempotent there too.
    TelegramManager.releaseStream(handle)
  }

  private fun openFile(path: String): RandomAccessFile {
    val existing = randomAccessFile
    if (existing != null && currentPath == path) return existing
    try {
      existing?.close()
    } catch (e: Exception) {
      // Ignore.
    }
    val opened = RandomAccessFile(File(path), "r")
    randomAccessFile = opened
    currentPath = path
    return opened
  }

  companion object {
    private const val WAIT_CHUNK_BYTES = 64L * 1024L
    private const val FRONTIER_WAIT_BYTES = 256L * 1024L
    private const val FILL_BUFFER_BYTES = 256 * 1024
    // Finer playhead notes: probe classification/restore aim at
    // mainPosition, which lagged up to 1 MiB behind the real read.
    private const val NOTE_POSITION_STEP_BYTES = 256L * 1024L
    private const val WAIT_TIMEOUT_MS = 60_000L
    // Matches TelegramManager's extension threshold: beyond this much
    // downloaded room, no window extension can be due.
    private const val EXTEND_ROOM_BYTES = 8L * 1024L * 1024L
  }
}
