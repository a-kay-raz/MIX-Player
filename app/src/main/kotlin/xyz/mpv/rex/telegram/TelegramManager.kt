package xyz.mpv.rex.telegram

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import io.github.tdlibandroid.ktx.TdClient
import io.github.tdlibandroid.ktx.TdException
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.drinkless.tdlib.TdApi

/**
 * Owns the single TDLib client for the Telegram source.
 *
 * Notes on the tdlib-android ktx wrapper (verified against 0.1.6):
 * - TdClient(filesDir, verbosityLevel, apiId, apiHash) sends
 *   SetTdlibParameters itself from init(); database lives in filesDir,
 *   downloaded files in filesDir/files.
 * - updates is a SharedFlow with replay 0, so collection must start
 *   BEFORE init() or early authorization states are lost.
 * - send() throws TdException on TdApi.Error.
 */
object TelegramManager {

  private const val TAG = "TelegramManager"
  private const val PAGE_LIMIT = 50
  // One Load-more tap keeps fetching raw search pages until this many
  // playable items are collected (or the streams end). A single raw page
  // can contain zero playable videos - e.g. a document page full of
  // non-video files - which made Load more look like it did nothing.
  private const val MAX_PAGE_ROUNDS = 12
  private const val CHAT_LIST_LIMIT = 500

  // Streaming download window: only this much ahead of the playhead is
  // fetched, never the whole file (limit=0 caused auto-downloading).
  // 16 MiB ahead + 4 MiB back-buffer keeps the whole span within 20 MiB.
  private const val STREAM_WINDOW_BYTES = 16L * 1024L * 1024L
  // Initial ramp: on play tap only this much ahead is fetched until
  // playback is actually flowing, then the window expands to the full
  // 16 MiB. First frame needs ~1-2 MiB; fetching the whole window up
  // front made the data counter jump ~16 MiB before the video even
  // started (and all of it was wasted on a quick back-out). The cap
  // itself is unchanged: 16 MiB ahead / 4 MiB behind once expanded.
  private const val STREAM_INITIAL_WINDOW_BYTES = 4L * 1024L * 1024L
  // Expand once this many bytes have actually been served to mpv from
  // the initial window (demuxer is consuming: playback started or is
  // about to), or when room ahead drops to the critical margin below,
  // or after the fallback delay while a stream is open -- whichever
  // first, so a missed signal can never stall playback on 4 MiB.
  private const val STREAM_RAMP_EXPAND_SERVED_BYTES = 2L * 1024L * 1024L
  private const val STREAM_RAMP_FALLBACK_DELAY_MS = 8_000L
  // Extend/shift the window once the playhead is this close to its end.
  // Half the window: the shift (a fresh DownloadFile stretch) then happens
  // while 8 MiB of cushion is still buffered, not 4 MiB (~1-2 s at high
  // bitrate), so a slow restart does not stall playback. Span cap unchanged.
  private const val STREAM_EXTEND_THRESHOLD_BYTES = 8L * 1024L * 1024L
  // Deferred-shift guard (heavy files): while the download frontier is
  // still this far behind the window end, a shift would only restart
  // the TDLib stretch; shift once the frontier is within this margin
  // of the end, or when room ahead drops to the minimum below (the
  // download is stalled and a re-issue is the escape).
  private const val STREAM_SHIFT_FRONTIER_MARGIN_BYTES = 2L * 1024L * 1024L
  private const val STREAM_SHIFT_MIN_ROOM_BYTES = 2L * 1024L * 1024L
  // Kept behind the playhead on a window shift so demuxer back-reads work.
  private const val STREAM_BACK_BUFFER_BYTES = 4L * 1024L * 1024L
  // Bounded far-away ranges up to this size are metadata probes; larger
  // ones stay main streams so a probe fetch never exceeds the window cap.
  private const val PROBE_MAX_BYTES = 16L * 1024L * 1024L
  // A probe may hold the single TDLib window at most this long before the
  // main stream is allowed to take it back (deadlock escape).
  private const val PROBE_HOLD_TIMEOUT_MS = 4_000L
  // Prefetch started on play tap is cancelled if no stream opens by then.
  private const val PREFETCH_CANCEL_DELAY_MS = 45_000L
  // Upper bound for one auth/folder/page TDLib request.
  private const val SEND_TIMEOUT_MS = 30_000L

  // SupervisorJob alone only stops one child cancelling its siblings; an
  // uncaught exception in a launch would still reach the thread's default
  // handler and crash the process. Route it to log + the error banner.
  private val scope = CoroutineScope(
    SupervisorJob() + Dispatchers.IO +
      CoroutineExceptionHandler { _, throwable ->
        if (throwable !is CancellationException) {
          Log.e(TAG, "Uncaught Telegram coroutine failure", throwable)
          _error.value = humanizeError(throwable)
        }
      },
  )

  private val _authState = MutableStateFlow<TelegramAuthState>(TelegramAuthState.NoCredentials)
  val authState: StateFlow<TelegramAuthState> = _authState.asStateFlow()

  private val _folders = MutableStateFlow<List<TelegramFolder>>(emptyList())
  val folders: StateFlow<List<TelegramFolder>> = _folders.asStateFlow()

  private val _foldersLoading = MutableStateFlow(false)
  val foldersLoading: StateFlow<Boolean> = _foldersLoading.asStateFlow()

  private val _busy = MutableStateFlow(false)
  val busy: StateFlow<Boolean> = _busy.asStateFlow()

  private val _error = MutableStateFlow<String?>(null)
  val error: StateFlow<String?> = _error.asStateFlow()

  private val _meName = MutableStateFlow<String?>(null)
  val meName: StateFlow<String?> = _meName.asStateFlow()

  private val _fileStates = MutableStateFlow<Map<Int, TdApi.File>>(emptyMap())
  val fileStates: StateFlow<Map<Int, TdApi.File>> = _fileStates.asStateFlow()

  private val _cacheSizeBytes = MutableStateFlow<Long?>(null)
  val cacheSizeBytes: StateFlow<Long?> = _cacheSizeBytes.asStateFlow()

  // Files the user explicitly downloaded (persisted) or is downloading now.
  // Only these may show a Downloaded badge / download progress; bytes
  // fetched just to play a video never count as a download.
  private val _explicitDownloadIds = MutableStateFlow<Set<Int>>(emptySet())
  val explicitDownloadIds: StateFlow<Set<Int>> = _explicitDownloadIds.asStateFlow()

  // Files with a manager-owned explicit download running right now. The
  // download lives in the manager scope, so leaving the screen does not
  // cancel it; the UI only observes this flow for its spinner state.
  private val _downloadingIds = MutableStateFlow<Set<Int>>(emptySet())
  val downloadingIds: StateFlow<Set<Int>> = _downloadingIds.asStateFlow()

  @Volatile
  private var appContext: Context? = null

  @Volatile
  private var client: TdClient? = null

  private val generation = AtomicInteger(0)

  @Volatile
  private var meUserId: Long = 0L

  @Volatile
  private var recreateAfterClose: Boolean = false

  @Volatile
  private var credentials: TelegramCredentialsStore.Credentials? = null
  @Volatile
  private var collectJob: Job? = null
  // Serializes every lifecycle transition (start, credential restart,
  // reset, close-after-Closed): a new client is created only after the
  // previous client's close (and database delete) has completed, and
  // ensureStarted can never race a restart window into a second client
  // on the same database directory. Blocks running under this mutex must
  // never join a job that needs it (collectJob is cancelled, not joined).
  private val lifecycleMutex = Mutex()
  // Per-client AuthorizationStateClosed signal. TdClient.close() is
  // fire-and-forget: it only queues TdApi.Close, the native client is
  // destroyed later on the TDLib thread. Creating a new client on the
  // same database (or deleting it) before Closed arrives overlaps two
  // native clients on one DB — the destroyed-mutex SIGSEGV shape.
  private val closedSignals = ConcurrentHashMap<TdClient, CompletableDeferred<Unit>>()
  private val ensureQueued = AtomicBoolean(false)
  private val chatCache = ConcurrentHashMap<Long, TdApi.Chat>()
  private val thumbnailRequests = ConcurrentHashMap.newKeySet<Int>()
  private val fileMutexes = ConcurrentHashMap<Int, Mutex>()
  private val foldersMutex = Mutex()
  // Only the newest loadFolders run may clear _foldersLoading; an older
  // run finishing while a newer one is queued must not hide its spinner.
  private val foldersLoadGeneration = AtomicInteger(0)
  @Volatile
  private var foldersReloadJob: Job? = null
  @Volatile private var lastFoldersLoadAtMs: Long = 0L

  // Archived chats are only fetched when the Archived Chats filter is on.
  @Volatile
  private var includeArchivedChats: Boolean = false

  fun setIncludeArchivedChats(include: Boolean) {
    if (includeArchivedChats == include) return
    includeArchivedChats = include
    refreshFolders()
  }

  /** Per-file streaming state; all fields guarded by synchronized(session). */
  private class StreamSession {
    var mainRefCount: Int = 0
    var probeRefCount: Int = 0
    var auxRefCount: Int = 0
    // Bumped when a new main stream starts far from the current main
    // position (a seek jump). Main handles from an older epoch are stale:
    // mpv has abandoned that connection, so it must never re-aim the
    // download window back to the pre-seek position.
    var mainEpoch: Int = 0
    var mainPosition: Long = 0L
    var windowStart: Long = -1L
    var windowEnd: Long = -1L
    var probeActive: Boolean = false
    var probeStartedAtMs: Long = 0L
    // Initial-ramp state: window is capped at the initial size from
    // rampAnchor until an expand trigger clears this (served bytes,
    // critical room, fallback timer, or a seek which goes full at once).
    var rampPending: Boolean = false
    var rampAnchor: Long = 0L
  }

  /** Handle for one open HTTP range stream; release exactly once. */
  class StreamHandle internal constructor(
    val fileId: Int,
    val isProbe: Boolean,
    val start: Long,
    val end: Long,
    // Bounded range inside the current window (demuxer back-read): served
    // from the main window, never re-aims it and is not a new main stream.
    val isAuxiliary: Boolean = false,
    val epoch: Int = 0,
  ) {
    private val releasedFlag = AtomicBoolean(false)
    val released: Boolean get() = releasedFlag.get()

    /** True only for the first release; concurrent closes lose the race. */
    fun tryRelease(): Boolean = releasedFlag.compareAndSet(false, true)
  }

  private val streamSessions = ConcurrentHashMap<Int, StreamSession>()
  // Files with a user-requested full download; stream close must not cancel.
  private val explicitDownloads = ConcurrentHashMap.newKeySet<Int>()
  // Files explicitly downloaded in this or an earlier session (persisted).
  // Playing one of these must never delete its downloaded copy.
  private val persistedExplicitDownloads = ConcurrentHashMap.newKeySet<Int>()
  // Files whose bytes were fetched only to play (streaming window). When
  // the last stream closes, their TDLib cache copy is deleted so playing
  // never leaves a downloaded file behind. A file that was already fully
  // downloaded before play starts never enters this set (the window ensure
  // returns early), so pre-existing downloads are safe.
  private val streamedFileIds = ConcurrentHashMap.newKeySet<Int>()
  // Streamed files left over from a previous session (app killed while
  // playing, so stream close never ran). Cleaned up on next start.
  private val pendingStreamCleanup = ConcurrentHashMap.newKeySet<Int>()
  private val pendingCleanupRunning = AtomicBoolean(false)

  // ---------------------------------------------------------------- lifecycle

  /**
   * Runs a lifecycle transition on the manager scope (IO), serialized by
   * [lifecycleMutex]. Never call this from inside a lifecycle block, and
   * blocks must not join jobs that need the mutex.
   */
  private fun launchLifecycle(block: suspend () -> Unit) {
    scope.launch {
      lifecycleMutex.withLock { block() }
    }
  }

  fun ensureStarted(context: Context) {
    appContext = context.applicationContext
    if (client != null) return
    // Immediate UI feedback from a cheap prefs check; the heavy work
    // (keystore decrypt, native library load, TdClient init) runs on IO
    // inside the lifecycle block, never on the caller's (UI) thread.
    if (TelegramCredentialsStore(context).hasSaved()) {
      _authState.value = TelegramAuthState.Connecting
    }
    // One queued ensure is enough; it re-checks client/credentials under
    // the mutex, so calls during a restart/reset window queue behind it
    // instead of starting a second client on the same database.
    if (!ensureQueued.compareAndSet(false, true)) return
    launchLifecycle {
      try {
        ensureStartedLocked(context)
      } finally {
        ensureQueued.set(false)
      }
    }
  }

  private fun ensureStartedLocked(context: Context) {
    loadExplicitDownloads(context)
    if (client != null) return
    val saved = TelegramCredentialsStore(context).load()
    if (saved == null) {
      credentials = null
      _authState.value = TelegramAuthState.NoCredentials
      return
    }
    credentials = saved
    startClientLocked(saved)
  }

  /** True when api_id/api_hash are saved; does not start TDLib or decrypt. */
  fun hasSavedCredentials(context: Context): Boolean =
    credentials != null || TelegramCredentialsStore(context).hasSaved()

  /**
   * Saves credentials and (re)starts TDLib with them. Returns false when
   * the encrypted save failed: nothing is started then and the caller
   * shows the error on the setup screen.
   */
  fun saveCredentials(context: Context, apiId: Int, apiHash: String): Boolean {
    appContext = context.applicationContext
    val creds = TelegramCredentialsStore.Credentials(apiId, apiHash.trim())
    if (!TelegramCredentialsStore(context).save(creds)) {
      Log.e(TAG, "Saving Telegram credentials failed")
      return false
    }
    credentials = creds
    _error.value = null
    _authState.value = TelegramAuthState.Connecting
    launchLifecycle {
      val old = client
      if (old == null) {
        loadExplicitDownloads(context)
        startClientLocked(creds)
      } else {
        // Credentials changed under a running client: restart TDLib
        // so the new api_id/api_hash actually apply. The old session
        // database is dropped because it was created under different
        // credentials. Close + delete complete inside the mutex, so
        // no new client can start before they finish.
        generation.incrementAndGet()
        client = null
        clearSessionState()
        clearExplicitDownloads(context)
        TelegramStreamServer.clearRegistered()
        // Collector stays alive until Closed arrives: it is the only
        // place the close-completion signal can be observed.
        if (closeAndDeleteDatabase(old, context)) {
          collectJob?.cancel()
          collectJob = null
          startClientLocked(creds)
        } else {
          _authState.value = TelegramAuthState.Closed
          _error.value = "Telegram is still closing. Tap Reconnect in a moment."
        }
      }
    }
    return true
  }

  /** Closes TDLib, deletes the local database/session and stored credentials. */
  fun resetAll(context: Context) {
    appContext = context.applicationContext
    credentials = null
    recreateAfterClose = false
    _error.value = null
    _authState.value = TelegramAuthState.NoCredentials
    launchLifecycle {
      generation.incrementAndGet()
      val old = client
      client = null
      clearSessionState()
      clearExplicitDownloads(context)
      if (!TelegramCredentialsStore(context).clear()) {
        Log.e(TAG, "Clearing Telegram credentials failed")
        _error.value = "Could not clear saved Telegram credentials."
      }
      _authState.value = TelegramAuthState.NoCredentials
      TelegramStreamServer.clearRegistered()
      closeAndDeleteDatabase(old, context)
      collectJob?.cancel()
      collectJob = null
    }
  }

  /** Clears every per-session cache/flow. Caller handles client/credentials. */
  private fun clearSessionState() {
    chatCache.clear()
    streamSessions.clear()
    explicitDownloads.clear()
    streamedFileIds.clear()
    thumbnailRequests.clear()
    foldersReloadJob?.cancel()
    foldersReloadJob = null
    _folders.value = emptyList()
    _foldersLoading.value = false
    _meName.value = null
    _fileStates.value = emptyMap()
    _cacheSizeBytes.value = null
    _busy.value = false
    meUserId = 0L
  }

  /**
   * Closes [old] and waits for its AuthorizationStateClosed (native
   * teardown complete), up to 10 s. Returns false on timeout: the
   * caller must then neither delete the database nor start a new
   * client on it.
   */
  private suspend fun closeAndWait(old: TdClient?): Boolean {
    if (old == null) return true
    val signal = closedSignals[old]
    if (signal?.isCompleted == true) return true
    try {
      old.close()
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "close failed", e)
    }
    if (signal == null) {
      // Client created before signals existed / already handled: give
      // native teardown a bounded grace period.
      delay(1500)
      return true
    }
    val closed = withTimeoutOrNull(10_000) { signal.await() } != null
    if (closed) closedSignals.remove(old)
    if (!closed) Log.w(TAG, "TDLib close timed out; database left untouched")
    return closed
  }

  /** Closes [old] and deletes the TDLib database. False = close timed out, nothing deleted. */
  private suspend fun closeAndDeleteDatabase(old: TdClient?, context: Context): Boolean {
    if (!closeAndWait(old)) return false
    try {
      tdlibDir(context).deleteRecursively()
    } catch (e: Exception) {
      Log.w(TAG, "tdlib dir delete failed", e)
    }
    return true
  }

  fun dismissError() {
    _error.value = null
  }

  private fun tdlibDir(context: Context): File = File(context.filesDir, "tdlib")

  // ---------------------------------------------------- explicit downloads

  private fun explicitDownloadsPrefs(context: Context) =
    context.getSharedPreferences("telegram_downloads", Context.MODE_PRIVATE)

  private fun loadExplicitDownloads(context: Context) {
    try {
      loadExplicitDownloadsInternal(context)
    } catch (e: Exception) {
      Log.w(TAG, "loadExplicitDownloads failed", e)
    }
  }

  private fun loadExplicitDownloadsInternal(context: Context) {
    val prefs = explicitDownloadsPrefs(context)
    val saved = prefs.getStringSet("explicit_file_ids", emptySet()) ?: emptySet()
    persistedExplicitDownloads.addAll(saved.mapNotNull { it.toIntOrNull() })
    val streamed = prefs.getStringSet("streamed_file_ids", emptySet()) ?: emptySet()
    pendingStreamCleanup.addAll(
      streamed.mapNotNull { it.toIntOrNull() }
        .filter { !streamedFileIds.contains(it) },
    )
    publishExplicitDownloadIds()
    if (pendingStreamCleanup.isNotEmpty() &&
      pendingCleanupRunning.compareAndSet(false, true)
    ) {
      scope.launch {
        try {
          cleanupPendingStreamedFiles()
        } finally {
          pendingCleanupRunning.set(false)
        }
      }
    }
  }

  private fun persistStreamedFileIds() {
    val context = appContext ?: return
    try {
      explicitDownloadsPrefs(context).edit()
        .putStringSet(
          "streamed_file_ids",
          (streamedFileIds + pendingStreamCleanup).map { it.toString() }.toSet(),
        )
        .apply()
    } catch (e: Exception) {
      Log.w(TAG, "persistStreamedFileIds failed", e)
    }
  }

  /** Deletes play-only cache left behind when the app died mid-playback. */
  private suspend fun cleanupPendingStreamedFiles() {
    if (!awaitReady(30_000L)) return
    // The pending ids belong to the session that was current when this
    // cleanup started waiting; a restart/reset/login change since then
    // means they must not be deleted from the new session.
    val cleanupGeneration = generation.get()
    val current = client ?: return
    pendingStreamCleanup.toList().forEach { fileId ->
      if (cleanupGeneration != generation.get()) return
      val mutex = fileMutexes.computeIfAbsent(fileId) { Mutex() }
      mutex.withLock {
        val session = streamSessions[fileId]
        val inUse = session != null && synchronized(session) {
          session.mainRefCount > 0 || session.probeRefCount > 0 ||
          session.auxRefCount > 0
        }
        // A fresh play of the same file owns cleanup now; explicit
        // downloads are never deleted.
        if (!inUse && !streamedFileIds.contains(fileId) &&
          !explicitDownloads.contains(fileId) &&
          !persistedExplicitDownloads.contains(fileId)
        ) {
          try {
            current.send(TdApi.CancelDownloadFile(fileId, false))
            current.send(TdApi.DeleteFile(fileId))
          } catch (e: Exception) {
            Log.w(TAG, "pending stream cleanup failed for $fileId", e)
          }
        }
        pendingStreamCleanup.remove(fileId)
        persistStreamedFileIds()
      }
    }
    refreshCacheSize()
  }

  private fun publishExplicitDownloadIds() {
    _explicitDownloadIds.value = persistedExplicitDownloads + explicitDownloads
  }

  /** Records a completed user-requested download so play never deletes it. */
  private fun markExplicitDownload(context: Context, fileId: Int) {
    persistedExplicitDownloads.add(fileId)
    streamedFileIds.remove(fileId)
    pendingStreamCleanup.remove(fileId)
    persistStreamedFileIds()
    try {
      explicitDownloadsPrefs(context).edit()
        .putStringSet(
          "explicit_file_ids",
          persistedExplicitDownloads.map { it.toString() }.toSet(),
        )
        .apply()
    } catch (e: Exception) {
      Log.w(TAG, "markExplicitDownload persist failed", e)
    }
    publishExplicitDownloadIds()
  }

  private fun persistExplicitDownloads() {
    val context = appContext ?: return
    try {
      explicitDownloadsPrefs(context).edit()
        .putStringSet(
          "explicit_file_ids",
          persistedExplicitDownloads.map { it.toString() }.toSet(),
        )
        .apply()
    } catch (e: Exception) {
      Log.w(TAG, "persistExplicitDownloads failed", e)
    }
  }

  private fun clearExplicitDownloads(context: Context) {
    persistedExplicitDownloads.clear()
    pendingStreamCleanup.clear()
    try {
      explicitDownloadsPrefs(context).edit().clear().apply()
    } catch (e: Exception) {
      Log.w(TAG, "clearExplicitDownloads failed", e)
    }
    publishExplicitDownloadIds()
  }

  /**
   * Creates and initializes the TDLib client. Lifecycle mutex must be
   * held (see [launchLifecycle]); the previous client, if any, is already
   * fully closed. Any failure leaves a terminal Closed state with an
   * error, never a stuck Connecting spinner or a half-started client.
   */
  private fun startClientLocked(creds: TelegramCredentialsStore.Credentials) {
    val context = appContext ?: return
    if (client != null) return
    _authState.value = TelegramAuthState.Connecting
    var newClient: TdClient? = null
    try {
      System.loadLibrary("tdjni")
      val myGeneration = generation.incrementAndGet()
      val created = TdClient(
        filesDir = tdlibDir(context).absolutePath,
        verbosityLevel = 1,
        apiId = creds.apiId,
        apiHash = creds.apiHash,
      )
      newClient = created
      client = created
      closedSignals[created] = CompletableDeferred()
      // Collect BEFORE init(): the wrapper's updates flow has replay 0.
      collectJob?.cancel()
      collectJob = scope.launch {
        supervisorScope {
          launch {
            try {
              created.errors.collect { throwable ->
                if (myGeneration == generation.get()) {
                  Log.w(TAG, "tdlib error", throwable)
                  _error.value = humanizeError(throwable)
                }
              }
            } catch (e: CancellationException) {
              throw e
            } catch (e: Throwable) {
              // Errors-flow death must not cancel updates collection
              // (supervisorScope) or crash the process.
              Log.e(TAG, "tdlib errors collection failed", e)
            }
          }
          try {
            created.updates.collect { update ->
              if (update is TdApi.UpdateAuthorizationState &&
                update.authorizationState is TdApi.AuthorizationStateClosed
              ) {
                closedSignals[created]?.complete(Unit)
              }
              if (myGeneration == generation.get()) {
                try {
                  handleUpdate(update, myGeneration)
                } catch (e: CancellationException) {
                  throw e
                } catch (e: Throwable) {
                  // One bad update must not kill collection for the
                  // whole session.
                  Log.e(TAG, "handleUpdate failed", e)
                }
              }
            }
          } catch (e: CancellationException) {
            throw e
          } catch (e: Throwable) {
            Log.e(TAG, "tdlib updates collection failed", e)
            if (myGeneration == generation.get() && client === created) {
              _error.value = "Telegram connection lost. Tap Reconnect."
              launchLifecycle { teardownFailedClient(created, myGeneration) }
            }
          }
        }
      }
      created.init()
      scope.launch {
        try {
          created.awaitInit()
          if (myGeneration == generation.get() && client === created) {
            refreshAuthState()
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          if (myGeneration == generation.get() && client === created) {
            Log.w(TAG, "awaitInit failed", e)
            _error.value = humanizeError(e)
            launchLifecycle { teardownFailedClient(created, myGeneration) }
          }
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Throwable) {
      Log.e(TAG, "startClient failed", e)
      generation.incrementAndGet()
      collectJob?.cancel()
      collectJob = null
      if (client === newClient) client = null
      _error.value =
        "Could not start Telegram: ${e.message ?: e.javaClass.simpleName}"
      _authState.value = TelegramAuthState.Closed
      val failed = newClient
      if (failed != null) {
        // Queued behind the current lifecycle transition so a following
        // start cannot overlap this close on the same database.
        launchLifecycle { closeAndWait(failed) }
      }
    }
  }

  /** Tears down a broken client so Reconnect can start a fresh one. */
  private suspend fun teardownFailedClient(failed: TdClient, failedGeneration: Int) {
    if (failedGeneration != generation.get() || client !== failed) return
    generation.incrementAndGet()
    client = null
    clearSessionState()
    _authState.value = TelegramAuthState.Closed
    closeAndWait(failed)
    collectJob?.cancel()
    collectJob = null
  }

  private suspend fun refreshAuthState() {
    val current = client ?: return
    val refreshGeneration = generation.get()
    try {
      val state = sendWithTimeout { current.send(TdApi.GetAuthorizationState()) }
      if (refreshGeneration == generation.get() && client === current) {
        onAuthorizationState(state, refreshGeneration)
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "GetAuthorizationState failed", e)
    }
  }

  private fun handleUpdate(update: TdApi.Update, updateGeneration: Int) {
    when (update) {
      is TdApi.UpdateAuthorizationState ->
        onAuthorizationState(update.authorizationState, updateGeneration)
      is TdApi.UpdateNewChat -> {
        val chat = update.chat
        if (chat != null) chatCache[chat.id] = chat
      }
      is TdApi.UpdateChatTitle -> {
        val chat = chatCache[update.chatId]
        if (chat != null) chat.title = update.title
        if (_authState.value == TelegramAuthState.Ready) {
          scheduleFoldersReload()
        }
      }
      is TdApi.UpdateChatPhoto -> {
        val chat = chatCache[update.chatId]
        if (chat != null) chat.photo = update.photo
        if (_authState.value == TelegramAuthState.Ready) {
          scheduleFoldersReload()
        }
      }
      is TdApi.UpdateChatPosition -> {
        if (_authState.value == TelegramAuthState.Ready) {
          scheduleFoldersReload()
        }
      }
      is TdApi.UpdateFile -> {
        val file = update.file
        if (file != null) {
          _fileStates.value = _fileStates.value + (file.id to file)
        }
      }
      else -> Unit
    }
  }

  private fun onAuthorizationState(
    state: TdApi.AuthorizationState?,
    stateGeneration: Int,
  ) {
    when (state) {
      is TdApi.AuthorizationStateWaitTdlibParameters -> {
        // The ktx wrapper sends SetTdlibParameters from init().
        _authState.value = TelegramAuthState.Connecting
      }
      is TdApi.AuthorizationStateWaitPhoneNumber -> {
        _authState.value = TelegramAuthState.WaitPhone
      }
      is TdApi.AuthorizationStateWaitCode -> {
        val info = state.codeInfo
        _authState.value = TelegramAuthState.WaitCode(
          phoneNumber = info?.phoneNumber ?: "",
          canResend = info?.nextType != null,
          resendTimeoutSec = info?.timeout ?: 0,
        )
      }
      is TdApi.AuthorizationStateWaitPassword -> {
        _authState.value = TelegramAuthState.WaitPassword(state.passwordHint ?: "")
      }
      is TdApi.AuthorizationStateReady -> {
        val wasReady = _authState.value == TelegramAuthState.Ready
        _authState.value = TelegramAuthState.Ready
        _error.value = null
        if (!wasReady) {
          scope.launch {
            loadMe()
            loadFolders()
            refreshCacheSize()
          }
        }
      }
      is TdApi.AuthorizationStateLoggingOut -> {
        _authState.value = TelegramAuthState.LoggingOut
      }
      is TdApi.AuthorizationStateClosed -> {
        // A stale client closing during a credential restart/reset: the
        // lifecycle transition owns the state, do not touch it here.
        if (stateGeneration != generation.get()) return
        generation.incrementAndGet()
        val shouldRecreate = recreateAfterClose
        recreateAfterClose = false
        client = null
        collectJob?.cancel()
        collectJob = null
        clearSessionState()
        // Persisted explicit/streamed fileIds belong to the closed
        // session's account; a different account logging in next must not
        // inherit its Downloaded badges or play-only cleanup marks.
        val closedContext = appContext
        if (closedContext != null) {
          clearExplicitDownloads(closedContext)
        } else {
          persistedExplicitDownloads.clear()
          pendingStreamCleanup.clear()
          publishExplicitDownloadIds()
        }
        TelegramStreamServer.clearRegistered()
        val creds = credentials
        if (shouldRecreate && creds != null) {
          _authState.value = TelegramAuthState.Connecting
          launchLifecycle {
            // Closed already arrived: native teardown is complete, no
            // second close() on the destroyed client. A reset/save
            // queued meanwhile still wins because it runs after this
            // and re-checks credentials/client.
            val currentCreds = credentials
            if (client == null && currentCreds != null) {
              startClientLocked(currentCreds)
            }
          }
        } else {
          _authState.value = TelegramAuthState.Closed
          // Closed already arrived; nothing left to close.
        }
      }
      is TdApi.AuthorizationStateWaitRegistration -> {
        _authState.value = TelegramAuthState.Unsupported(
          "This phone number is not registered on Telegram yet. " +
            "Registration is not supported here: register in the official " +
            "Telegram app first, then log in here. Or change the number.",
          canChangeNumber = true,
        )
      }
      is TdApi.AuthorizationStateWaitEmailAddress -> {
        _authState.value = TelegramAuthState.Unsupported(
          "Telegram is asking for an email address to authorize this " +
            "login, which is not supported here. Change the number to " +
            "log in with a phone number instead, or reset setup.",
          canChangeNumber = true,
        )
      }
      is TdApi.AuthorizationStateWaitEmailCode -> {
        val pattern = state.codeInfo?.emailAddressPattern?.takeIf { it.isNotBlank() }
        _authState.value = TelegramAuthState.Unsupported(
          "Telegram sent a login code to your email" +
            (if (pattern != null) " ($pattern)" else "") +
            ". Email-code login is not supported here. Change the number " +
            "to log in with a phone number instead, or reset setup.",
          canChangeNumber = true,
        )
      }
      is TdApi.AuthorizationStateWaitOtherDeviceConfirmation -> {
        val link = state.link?.takeIf { it.isNotBlank() }
        _authState.value = TelegramAuthState.Unsupported(
          "Confirm this login on another device: open Telegram on a " +
            "device where you are already logged in and confirm" +
            (if (link != null) " using this link:\n$link" else "") +
            ". This screen continues automatically once confirmed.",
        )
      }
      is TdApi.AuthorizationStateWaitPremiumPurchase -> {
        _authState.value = TelegramAuthState.Unsupported(
          "Telegram requires a Premium purchase to log in with this " +
            "phone number, which is not supported here. Change the " +
            "number or reset setup.",
          canChangeNumber = true,
        )
      }
      is TdApi.AuthorizationStateClosing -> {
        _authState.value = TelegramAuthState.LoggingOut
      }
      else -> {
        Log.d(TAG, "Unhandled authorization state: $state")
        _authState.value = TelegramAuthState.Unsupported(
          "This login step is not supported in the app " +
            "(${state?.javaClass?.simpleName ?: "unknown"}). Reset setup to start over.",
        )
      }
    }
  }

  /** A TDLib send that did not answer within [SEND_TIMEOUT_MS]. */
  private class TelegramSendTimeoutException :
    Exception("Telegram request timed out. Check your connection and try again.")

  /**
   * Bounds a TDLib request so a hung send cannot leave a spinner (busy,
   * folders, page load) running forever; the timeout surfaces as a clear
   * error the caller already knows how to show.
   */
  private suspend fun <T> sendWithTimeout(block: suspend () -> T): T {
    try {
      return withTimeout(SEND_TIMEOUT_MS) { block() }
    } catch (e: TimeoutCancellationException) {
      throw TelegramSendTimeoutException()
    }
  }

  // ---------------------------------------------------------------- auth actions

  fun submitPhoneNumber(phoneNumber: String) {
    val current = client ?: return
    scope.launch {
      _busy.value = true
      _error.value = null
      try {
        sendWithTimeout {
          current.send(
            TdApi.SetAuthenticationPhoneNumber(
              phoneNumber.trim(),
              TdApi.PhoneNumberAuthenticationSettings(
                false,
                false,
                false,
                false,
                false,
                null,
                emptyArray<String>(),
              ),
            ),
          )
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (client === current) _error.value = humanizeError(e)
      } finally {
        _busy.value = false
      }
    }
  }

  fun submitCode(code: String) {
    val current = client ?: return
    scope.launch {
      _busy.value = true
      _error.value = null
      try {
        sendWithTimeout { current.send(TdApi.CheckAuthenticationCode(code.trim())) }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (client === current) _error.value = humanizeError(e)
      } finally {
        _busy.value = false
      }
    }
  }

  /**
   * Re-sends the OTP. TDLib accepts this only in WaitCode when next_type
   * is not null and the server timeout has passed; the UI enables the
   * button from WaitCode.canResend/resendTimeoutSec.
   */
  fun resendCode() {
    val current = client ?: return
    scope.launch {
      _busy.value = true
      _error.value = null
      try {
        sendWithTimeout {
          current.send(
            TdApi.ResendAuthenticationCode(TdApi.ResendCodeReasonUserRequest()),
          )
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (client === current) _error.value = humanizeError(e)
      } finally {
        _busy.value = false
      }
    }
  }

  fun submitPassword(password: String) {
    val current = client ?: return
    scope.launch {
      _busy.value = true
      _error.value = null
      try {
        sendWithTimeout { current.send(TdApi.CheckAuthenticationPassword(password)) }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (client === current) _error.value = humanizeError(e)
      } finally {
        _busy.value = false
      }
    }
  }

  fun logout() {
    val current = client ?: return
    recreateAfterClose = true
    _authState.value = TelegramAuthState.LoggingOut
    scope.launch {
      try {
        sendWithTimeout { current.send(TdApi.LogOut()) }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (client === current) {
          recreateAfterClose = false
          _error.value = humanizeError(e)
          refreshAuthState()
        }
      }
    }
  }

  private fun humanizeError(throwable: Throwable): String {
    if (throwable is TelegramSendTimeoutException) {
      return throwable.message ?: "Telegram request timed out."
    }
    val raw = throwable.message ?: throwable.toString()
    return when {
      raw.contains("PHONE_NUMBER_INVALID") -> "Invalid phone number. Include the country code, for example +91..."
      raw.contains("PHONE_CODE_INVALID") -> "Incorrect OTP code."
      raw.contains("PHONE_CODE_EXPIRED") -> "OTP code expired. Try logging in again."
      raw.contains("PASSWORD_HASH_INVALID") -> "Incorrect 2FA password."
      raw.contains("API_ID_INVALID") -> "Invalid api_id/api_hash. Reset setup and enter the correct values."
      raw.contains("FLOOD_WAIT") -> "Telegram rate limit reached. Try again after some time. ($raw)"
      throwable is TdException -> "Telegram error ${throwable.code}: $raw"
      else -> raw
    }
  }

  // ---------------------------------------------------------------- folders

  private suspend fun loadMe() {
    val current = client ?: return
    try {
      val me = sendWithTimeout { current.send(TdApi.GetMe()) }
      if (client !== current) return
      meUserId = me.id
      val first = me.firstName ?: ""
      val last = me.lastName ?: ""
      _meName.value = listOf(first, last).filter { it.isNotBlank() }.joinToString(" ")
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "GetMe failed", e)
    }
  }

  fun refreshFolders() {
    if (_authState.value != TelegramAuthState.Ready) return
    foldersReloadJob?.cancel()
    scope.launch { loadFolders() }
  }

  /**
   * Chat position/title/photo updates arrive in bursts (every new message
   * in any chat moves its position). Reloading the whole folder list per
   * update kept CPU and network awake in the background; coalesce a burst
   * into one reload after a short quiet period.
   */
  private fun scheduleFoldersReload() {
    if (_authState.value != TelegramAuthState.Ready) return
    foldersReloadJob?.cancel()
    foldersReloadJob = scope.launch {
      // Debounce bursts (2 s quiet) and also enforce a minimum interval
      // between automatic reloads: busy channels produce position updates
      // forever, and a full 500-chat reload every few seconds kept CPU
      // and radio awake in the background. Manual refresh bypasses this.
      val sinceLast = System.currentTimeMillis() - lastFoldersLoadAtMs
      delay(maxOf(2_000L, 30_000L - sinceLast))
      loadFolders()
    }
  }

  private suspend fun loadFolders() {
    val current = client ?: return
    if (_authState.value != TelegramAuthState.Ready) return
    val loadGeneration = generation.get()
    lastFoldersLoadAtMs = System.currentTimeMillis()
    val myGeneration = foldersLoadGeneration.incrementAndGet()
    foldersMutex.withLock {
      _foldersLoading.value = true
      try {
        val result = ArrayList<TelegramFolder>()
        val seenChatIds = HashSet<Long>()
        // Main list always; archive list only when the filter is on. Main is
        // loaded first so a chat present in both lists keeps its main entry.
        val chatLists = ArrayList<TdApi.ChatList>()
        chatLists.add(TdApi.ChatListMain())
        if (includeArchivedChats) chatLists.add(TdApi.ChatListArchive())
        for (chatList in chatLists) {
          // Page through the chat list until TDLib says there is no more.
          var guard = 0
          while (guard < 50) {
            guard++
            try {
              sendWithTimeout { current.send(TdApi.LoadChats(chatList, 100)) }
            } catch (e: TdException) {
              if (e.code == 404) break
              throw e
            }
          }
          val chats = sendWithTimeout {
            current.send(TdApi.GetChats(chatList, CHAT_LIST_LIMIT))
          }
          val ids = chats.chatIds ?: LongArray(0)
          for (chatId in ids) {
            if (!seenChatIds.add(chatId)) continue
            val chat = chatCache[chatId] ?: try {
              sendWithTimeout { current.send(TdApi.GetChat(chatId)) }
                .also { chatCache[chatId] = it }
            } catch (e: TelegramSendTimeoutException) {
              throw e
            } catch (e: CancellationException) {
              throw e
            } catch (e: Exception) {
              null
            }
            if (chat != null) {
              folderFromChat(chat)?.let { result.add(it) }
            }
          }
        }
        // Saved Messages may not be in the main list yet; make sure it exists.
        val myId = meUserId
        if (myId != 0L && result.none { it.kind == TelegramFolderKind.SAVED }) {
          try {
            val savedChat = sendWithTimeout {
              current.send(TdApi.CreatePrivateChat(myId, true))
            }
            chatCache[savedChat.id] = savedChat
            folderFromChat(savedChat)?.let { result.add(it) }
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            Log.w(TAG, "CreatePrivateChat(Saved Messages) failed", e)
          }
        }
        result.sortWith(
          compareByDescending<TelegramFolder> { it.isPinned }
            .thenByDescending { it.order }
            .thenBy { it.title.lowercase() },
        )
        // A reset/restart during the load cleared the list; a stale
        // result must not repopulate it.
        if (loadGeneration == generation.get()) {
          _folders.value = result
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "loadFolders failed", e)
        if (loadGeneration == generation.get()) {
          _error.value = humanizeError(e)
        }
      } finally {
        // Only the newest run clears the spinner; a newer queued run
        // keeps it until it finishes itself.
        if (myGeneration == foldersLoadGeneration.get()) {
          _foldersLoading.value = false
        }
      }
    }
  }

  private fun folderFromChat(chat: TdApi.Chat): TelegramFolder? {
    val type = chat.type ?: return null
    val kind = when (type) {
      is TdApi.ChatTypeSupergroup -> {
        if (type.isChannel) TelegramFolderKind.CHANNEL else TelegramFolderKind.GROUP
      }
      is TdApi.ChatTypeBasicGroup -> TelegramFolderKind.GROUP
      is TdApi.ChatTypePrivate -> {
        if (meUserId != 0L && type.userId == meUserId) {
          TelegramFolderKind.SAVED
        } else {
          return null
        }
      }
      else -> return null
    }
    var order = 0L
    var pinned = false
    var inMainList = false
    var inArchiveList = false
    var archiveOrder = 0L
    var archivePinned = false
    val positions = chat.positions
    if (positions != null) {
      for (position in positions) {
        if (position == null) continue
        when (position.list) {
          is TdApi.ChatListMain -> {
            inMainList = true
            order = position.order
            pinned = position.isPinned
          }
          is TdApi.ChatListArchive -> {
            inArchiveList = true
            archiveOrder = position.order
            archivePinned = position.isPinned
          }
          else -> Unit
        }
      }
    }
    // A chat pinned in the archive also appears in the main list; it counts
    // as archived only when it is not in the main list, matching what the
    // main-list-only folder view showed before the filter existed.
    val isArchived = inArchiveList && !inMainList
    if (isArchived) {
      order = archiveOrder
      pinned = archivePinned
    }
    val notificationSettings = chat.notificationSettings
    val isMuted = notificationSettings != null &&
      !notificationSettings.useDefaultMuteFor &&
      notificationSettings.muteFor > 0
    val photo = chat.photo
    val small = photo?.small
    val mini = photo?.minithumbnail
    val title = if (kind == TelegramFolderKind.SAVED) {
      "Saved Messages"
    } else {
      chat.title?.takeIf { it.isNotBlank() } ?: "Chat ${chat.id}"
    }
    return TelegramFolder(
      chatId = chat.id,
      title = title,
      kind = kind,
      photoFileId = small?.id,
      minithumbnail = mini?.data,
      order = order,
      isPinned = pinned,
      isArchived = isArchived,
      isMuted = isMuted,
    )
  }

  // ---------------------------------------------------------------- videos

  suspend fun loadVideoPage(
    chatId: Long,
    query: String,
    cursor: TelegramVideoCursor,
    includeAudio: Boolean,
  ): TelegramVideoPage {
    val current = client ?: throw IllegalStateException("Not logged in to Telegram")
    var videoFrom = cursor.videoFromMessageId
    var documentFrom = cursor.documentFromMessageId
    var audioFrom = cursor.audioFromMessageId
    var videoDone = cursor.videoDone
    var documentDone = cursor.documentDone
    var audioDone = cursor.audioDone || !includeAudio
    val byMessageId = LinkedHashMap<Long, TelegramVideoItem>()

    suspend fun searchChat(filter: TdApi.SearchMessagesFilter, from: Long): TdApi.FoundChatMessages =
      sendWithTimeout {
        current.send(
          TdApi.SearchChatMessages(
            chatId,
            null,
            query,
            null,
            from,
            0,
            PAGE_LIMIT,
            filter,
          ),
        )
      }

    fun collect(found: TdApi.FoundChatMessages) {
      val messages = found.messages ?: return
      for (message in messages) {
        if (message == null) continue
        val item = videoItemFromMessage(message) ?: continue
        if (!includeAudio && item.isAudio) continue
        if (!byMessageId.containsKey(item.messageId)) {
          byMessageId[item.messageId] = item
        }
      }
    }

    // Fetch raw pages until a full page of playable items is collected or
    // every stream is exhausted. A stream ends only when TDLib reports no
    // next message (nextFromMessageId == 0) or the cursor stops advancing;
    // an empty/short raw page with a live cursor is NOT the end.
    var rounds = 0
    while (
      byMessageId.size < PAGE_LIMIT &&
      !(videoDone && documentDone && audioDone) &&
      rounds < MAX_PAGE_ROUNDS
    ) {
      rounds++
      if (!videoDone) {
        val found = searchChat(TdApi.SearchMessagesFilterVideo(), videoFrom)
        collect(found)
        val next = found.nextFromMessageId
        if (next == 0L || next == videoFrom) videoDone = true
        videoFrom = next
      }
      if (!documentDone) {
        val found = searchChat(TdApi.SearchMessagesFilterDocument(), documentFrom)
        collect(found)
        val next = found.nextFromMessageId
        if (next == 0L || next == documentFrom) documentDone = true
        documentFrom = next
      }
      if (!audioDone) {
        val found = searchChat(TdApi.SearchMessagesFilterAudio(), audioFrom)
        collect(found)
        val next = found.nextFromMessageId
        if (next == 0L || next == audioFrom) audioDone = true
        audioFrom = next
      }
    }

    val items = byMessageId.values.sortedWith(
      compareByDescending<TelegramVideoItem> { it.dateSec }
        .thenByDescending { it.messageId },
    )
    return TelegramVideoPage(
      items = items,
      nextCursor = TelegramVideoCursor(
        videoFromMessageId = videoFrom,
        documentFromMessageId = documentFrom,
        audioFromMessageId = audioFrom,
        videoDone = videoDone,
        documentDone = documentDone,
        audioDone = audioDone,
      ),
    )
  }

  /**
   * Library mode: one flat list across all chats via global SearchMessages
   * (video + document, plus audio when the filter is on). Each filter is its
   * own stream paged by TDLib's opaque nextOffset. Archived chats are only
   * included when [includeArchived] is on (null chat list = all lists).
   */
  suspend fun loadLibraryPage(
    query: String,
    cursor: TelegramLibraryCursor,
    includeAudio: Boolean,
    includeArchived: Boolean,
  ): TelegramLibraryPage {
    val current = client ?: throw IllegalStateException("Not logged in to Telegram")
    var videoOffset = cursor.videoOffset
    var documentOffset = cursor.documentOffset
    var audioOffset = cursor.audioOffset
    var videoDone = cursor.videoDone
    var documentDone = cursor.documentDone
    var audioDone = cursor.audioDone || !includeAudio
    val byKey = LinkedHashMap<String, TelegramVideoItem>()

    suspend fun searchAll(
      filter: TdApi.SearchMessagesFilter,
      offset: String,
    ): TdApi.FoundMessages =
      sendWithTimeout {
        current.send(
          TdApi.SearchMessages(
            if (includeArchived) null else TdApi.ChatListMain(),
            query,
            offset,
            PAGE_LIMIT,
            filter,
            null,
            0,
            0,
          ),
        )
      }

    fun collect(found: TdApi.FoundMessages) {
      val messages = found.messages ?: return
      for (message in messages) {
        if (message == null) continue
        val item = videoItemFromMessage(message) ?: continue
        if (!includeAudio && item.isAudio) continue
        val key = "${item.chatId}:${item.messageId}"
        if (!byKey.containsKey(key)) byKey[key] = item
      }
    }

    // Same paging loop as the folder page: keep fetching until a full page
    // of playable items is collected; a stream ends only on an empty
    // nextOffset or a cursor that stops advancing.
    var rounds = 0
    while (
      byKey.size < PAGE_LIMIT &&
      !(videoDone && documentDone && audioDone) &&
      rounds < MAX_PAGE_ROUNDS
    ) {
      rounds++
      if (!videoDone) {
        val found = searchAll(TdApi.SearchMessagesFilterVideo(), videoOffset)
        collect(found)
        val next = found.nextOffset ?: ""
        if (next.isEmpty() || next == videoOffset) videoDone = true
        videoOffset = next
      }
      if (!documentDone) {
        val found = searchAll(TdApi.SearchMessagesFilterDocument(), documentOffset)
        collect(found)
        val next = found.nextOffset ?: ""
        if (next.isEmpty() || next == documentOffset) documentDone = true
        documentOffset = next
      }
      if (!audioDone) {
        val found = searchAll(TdApi.SearchMessagesFilterAudio(), audioOffset)
        collect(found)
        val next = found.nextOffset ?: ""
        if (next.isEmpty() || next == audioOffset) audioDone = true
        audioOffset = next
      }
    }

    // Fill in owning chat titles for the flat list subtitle.
    val chatTitles = HashMap<Long, String>()
    for (chatId in byKey.values.map { it.chatId }.distinct()) {
      val chat = chatCache[chatId] ?: try {
        sendWithTimeout { current.send(TdApi.GetChat(chatId)) }
          .also { chatCache[chatId] = it }
      } catch (e: TelegramSendTimeoutException) {
        throw e
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        null
      }
      val title = when {
        chat == null -> ""
        meUserId != 0L && (chat.type as? TdApi.ChatTypePrivate)?.userId == meUserId ->
          "Saved Messages"
        else -> chat.title?.takeIf { it.isNotBlank() } ?: ""
      }
      chatTitles[chatId] = title
    }

    val items = byKey.values
      .map { item -> item.copy(chatTitle = chatTitles[item.chatId] ?: "") }
      .sortedWith(
        compareByDescending<TelegramVideoItem> { it.dateSec }
          .thenByDescending { it.chatId }
          .thenByDescending { it.messageId },
      )
    return TelegramLibraryPage(
      items = items,
      nextCursor = TelegramLibraryCursor(
        videoOffset = videoOffset,
        documentOffset = documentOffset,
        audioOffset = audioOffset,
        videoDone = videoDone,
        documentDone = documentDone,
        audioDone = audioDone,
      ),
    )
  }

  suspend fun getVideoItem(chatId: Long, messageId: Long): TelegramVideoItem? {
    val current = client ?: return null
    val message = sendWithTimeout { current.send(TdApi.GetMessage(chatId, messageId)) }
    return videoItemFromMessage(message)
  }

  fun videoItemFromMessage(message: TdApi.Message): TelegramVideoItem? {
    val content = message.content ?: return null
    return when (content) {
      is TdApi.MessageVideo -> {
        val video = content.video ?: return null
        val file = video.video ?: return null
        val caption = content.caption?.text ?: ""
        val fileName = video.fileName?.takeIf { it.isNotBlank() }
          ?: caption.lineSequence().firstOrNull()?.takeIf { it.isNotBlank() }
          ?: "video_${message.id}.mp4"
        val thumbnail = video.thumbnail
        TelegramVideoItem(
          chatId = message.chatId,
          messageId = message.id,
          fileId = file.id,
          title = displayTitle(fileName, caption),
          fileName = fileName,
          caption = caption,
          durationSec = video.duration,
          sizeBytes = fileSizeOf(file),
          dateSec = message.date,
          mimeType = video.mimeType?.takeIf { it.isNotBlank() } ?: "video/mp4",
          width = video.width,
          height = video.height,
          thumbnailFileId = thumbnail?.file?.id,
          minithumbnail = video.minithumbnail?.data,
        )
      }
      is TdApi.MessageAudio -> {
        val audio = content.audio ?: return null
        val file = audio.audio ?: return null
        val caption = content.caption?.text ?: ""
        val fileName = audio.fileName?.takeIf { it.isNotBlank() } ?: "audio_${message.id}.mp3"
        val audioTitle = audio.title?.takeIf { it.isNotBlank() }
        val performer = audio.performer?.takeIf { it.isNotBlank() }
        val title = when {
          audioTitle != null && performer != null -> "$performer - $audioTitle"
          audioTitle != null -> audioTitle
          else -> displayTitle(fileName, caption)
        }
        TelegramVideoItem(
          chatId = message.chatId,
          messageId = message.id,
          fileId = file.id,
          title = title,
          fileName = fileName,
          caption = caption,
          durationSec = audio.duration,
          sizeBytes = fileSizeOf(file),
          dateSec = message.date,
          mimeType = audio.mimeType?.takeIf { it.isNotBlank() } ?: mimeFromExtension(fileName),
          width = 0,
          height = 0,
          thumbnailFileId = audio.albumCoverThumbnail?.file?.id,
          minithumbnail = audio.albumCoverMinithumbnail?.data,
          isAudio = true,
        )
      }
      is TdApi.MessageDocument -> {
        val document = content.document ?: return null
        val file = document.document ?: return null
        val mime = document.mimeType ?: ""
        val isVideo = isVideoDocument(mime, document.fileName ?: "")
        val isAudio = !isVideo && isAudioDocument(mime, document.fileName ?: "")
        if (!isVideo && !isAudio) return null
        val fileName = document.fileName?.takeIf { it.isNotBlank() }
          ?: if (isAudio) "audio_${message.id}" else "video_${message.id}"
        val caption = content.caption?.text ?: ""
        val thumbnail = document.thumbnail
        TelegramVideoItem(
          chatId = message.chatId,
          messageId = message.id,
          fileId = file.id,
          title = displayTitle(fileName, caption),
          fileName = fileName,
          caption = caption,
          durationSec = 0,
          sizeBytes = fileSizeOf(file),
          dateSec = message.date,
          mimeType = mime.takeIf { it.isNotBlank() } ?: mimeFromExtension(fileName),
          width = 0,
          height = 0,
          thumbnailFileId = thumbnail?.file?.id,
          minithumbnail = document.minithumbnail?.data,
          isAudio = isAudio,
        )
      }
      else -> null
    }
  }

  private fun displayTitle(fileName: String, caption: String): String {
    val name = fileName.trim()
    if (name.isNotBlank() && !name.startsWith("video_")) return name
    val firstLine = caption.lineSequence().firstOrNull()?.trim().orEmpty()
    return firstLine.ifBlank { name.ifBlank { "Video" } }
  }

  private fun fileSizeOf(file: TdApi.File): Long {
    val size = file.size
    if (size > 0L) return size
    val expected = file.expectedSize
    return if (expected > 0L) expected else 0L
  }

  private fun isVideoDocument(mimeType: String, fileName: String): Boolean {
    if (mimeType.startsWith("video/", ignoreCase = true)) return true
    val ext = fileName.substringAfterLast('.', "").lowercase()
    return ext in VIDEO_EXTENSIONS
  }

  private fun isAudioDocument(mimeType: String, fileName: String): Boolean {
    if (mimeType.startsWith("audio/", ignoreCase = true)) return true
    val ext = fileName.substringAfterLast('.', "").lowercase()
    return ext in AUDIO_EXTENSIONS
  }

  private fun mimeFromExtension(fileName: String): String {
    return when (fileName.substringAfterLast('.', "").lowercase()) {
      "mkv" -> "video/x-matroska"
      "webm" -> "video/webm"
      "avi" -> "video/x-msvideo"
      "mov" -> "video/quicktime"
      "m4v" -> "video/x-m4v"
      "ts" -> "video/mp2t"
      "flv" -> "video/x-flv"
      "wmv" -> "video/x-ms-wmv"
      "3gp" -> "video/3gpp"
      "mp3" -> "audio/mpeg"
      "m4a" -> "audio/mp4"
      "aac" -> "audio/aac"
      "flac" -> "audio/flac"
      "ogg", "opus" -> "audio/ogg"
      "wav" -> "audio/wav"
      "wma" -> "audio/x-ms-wma"
      else -> "video/mp4"
    }
  }

  // ---------------------------------------------------------------- files / streaming

  fun requestThumbnail(fileId: Int) {
    val current = client ?: return
    // Already downloaded (or downloading): fileState is the proof, a new
    // DownloadFile would only restart/spam. A completed flag with no path
    // is stale (cache cleared), so that still re-requests.
    val known = _fileStates.value[fileId]?.local
    if (known != null &&
      (known.isDownloadingActive ||
        (known.isDownloadingCompleted && !known.path.isNullOrBlank()))
    ) {
      return
    }
    if (!thumbnailRequests.add(fileId)) return
    scope.launch {
      try {
        val file = sendWithTimeout {
          current.send(TdApi.DownloadFile(fileId, 1, 0L, 0L, false))
        }
        _fileStates.value = _fileStates.value + (file.id to file)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "thumbnail download failed for $fileId", e)
      } finally {
        // Always release the id: on failure a later composition/entry can
        // retry, on success the fileState guard above stops re-requests.
        thumbnailRequests.remove(fileId)
      }
    }
  }

  suspend fun getFileState(fileId: Int): TdApi.File? {
    val current = client ?: return null
    return try {
      val file = current.send(TdApi.GetFile(fileId))
      _fileStates.value = _fileStates.value + (file.id to file)
      file
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "GetFile failed for $fileId", e)
      null
    }
  }

  // ---------------------------------------------------------- stream sessions

  private fun sessionFor(fileId: Int): StreamSession =
    streamSessions.computeIfAbsent(fileId) { StreamSession() }

  /**
   * Registers one open HTTP range stream and classifies it. A small bounded
   * request far from the main position (e.g. mpv reading the moov tail) is a
   * probe: it may borrow the single TDLib download window, but the main
   * window is restored when it closes. Open-ended requests (start/seek) are
   * always the main stream.
   */
  fun acquireStream(fileId: Int, start: Long, end: Long, openEnded: Boolean): StreamHandle {
    val session = sessionFor(fileId)
    return synchronized(session) {
      val mainPos = session.mainPosition
      val farFromMain = end < mainPos - STREAM_BACK_BUFFER_BYTES ||
        start > mainPos + STREAM_WINDOW_BYTES
      when {
        // Bounded far-away range (moov/index tail): a probe up to the
        // window cap. Classifying a large index read as the main stream stole
        // the window and moved mainPosition to the index, so the real
        // main stream then fought it for the window after every seek.
        !openEnded && session.mainRefCount > 0 && farFromMain &&
          end - start + 1 <= PROBE_MAX_BYTES -> {
          session.probeRefCount++
          StreamHandle(fileId, isProbe = true, start, end, epoch = session.mainEpoch)
        }
        // Bounded range fully inside the window (demuxer back-read):
        // auxiliary. It must not become a new main stream or move
        // mainPosition. One reaching past the window end is not auxiliary:
        // nothing would download its tail. One starting before the window
        // start is not auxiliary either: the window download never fetches
        // those bytes, so an auxiliary wait would hang until timeout; it
        // falls through to a main stream and re-aims the window instead.
        !openEnded && session.mainRefCount > 0 &&
          session.windowStart >= 0L && start >= session.windowStart &&
          session.windowEnd > 0L && end < session.windowEnd -> {
          session.auxRefCount++
          StreamHandle(
            fileId, isProbe = false, start, end,
            isAuxiliary = true, epoch = session.mainEpoch,
          )
        }
        else -> {
          // Open-ended main stream. A start far from the current main
          // position is a seek jump: bump the epoch so the previous main
          // connection (which mpv may not have closed yet) goes stale and
          // can no longer re-aim the window back to the old position --
          // that ping-pong restarted the TDLib download repeatedly and
          // was a large part of the seek loading time.
          if (session.mainRefCount > 0 &&
            (start < mainPos - STREAM_BACK_BUFFER_BYTES ||
              start > mainPos + STREAM_WINDOW_BYTES)
          ) {
            session.mainEpoch++
            // Seek jump: full window at once, ramp is only for the
            // initial start.
            session.rampPending = false
          }
          session.mainRefCount++
          session.mainPosition = start
          StreamHandle(fileId, isProbe = false, start, end, epoch = session.mainEpoch)
        }
      }
    }
  }

  /** True when [handle] is a main stream abandoned by a later seek jump. */
  private fun isStaleMain(handle: StreamHandle): Boolean {
    if (handle.isProbe || handle.isAuxiliary) return false
    val session = streamSessions[handle.fileId] ?: return false
    return synchronized(session) { handle.epoch != session.mainEpoch }
  }

  /**
   * Starts aiming the download window as soon as the HTTP request arrives,
   * in parallel with mpv reading the response headers, instead of waiting
   * for the first body read to trigger it.
   */
  fun kickStream(handle: StreamHandle, fileSize: Long) {
    if (handle.isAuxiliary || isStaleMain(handle)) return
    scope.launch {
      if (handle.isProbe) {
        ensureProbeWindow(handle, fileSize)
      } else {
        val session = streamSessions[handle.fileId]
        // Fresh open with no window yet (no prefetch ran): arm the
        // initial ramp here too. A seek inside an open session always
        // has a window tracked, so it never re-arms.
        if (session != null) armRampIfFresh(handle.fileId, session, handle.start)
        val outsideWindow = session == null || synchronized(session) {
          session.windowStart < 0L || handle.start < session.windowStart ||
            handle.start >= session.windowEnd
        }
        ensureMainWindow(handle.fileId, handle.start, force = outsideWindow, fileSize = fileSize)
      }
    }
  }

  /**
   * Arms the initial ramp when no window is tracked yet for this open
   * session, and schedules the fallback expansion. The fallback only
   * fires while a main stream is open: a prefetch the user backed out
   * of must not expand (that would defeat the data saving), and its
   * own idle cancel still applies.
   */
  private fun armRampIfFresh(fileId: Int, session: StreamSession, anchor: Long) {
    val armed = synchronized(session) {
      if (session.windowStart >= 0L || session.rampPending) {
        false
      } else {
        session.rampPending = true
        session.rampAnchor = anchor
        true
      }
    }
    if (!armed) return
    scope.launch {
      delay(STREAM_RAMP_FALLBACK_DELAY_MS)
      val expandAt = synchronized(session) {
        if (session.rampPending && session.mainRefCount > 0) {
          session.rampPending = false
          session.mainPosition
        } else {
          null
        }
      }
      if (expandAt != null) {
        ensureMainWindow(fileId, expandAt, force = false)
      }
    }
  }

  /** Tracks the main playhead so probe restore/extension aim at the right place. */
  fun noteStreamPosition(handle: StreamHandle, position: Long) {
    if (handle.isProbe || handle.isAuxiliary || handle.released) return
    if (isStaleMain(handle)) return
    val session = streamSessions[handle.fileId] ?: return
    val expand = synchronized(session) {
      if (position > session.mainPosition) session.mainPosition = position
      // Bytes are flowing to the demuxer: playback has started (or is
      // filling its cache to start), so expand to the full window.
      if (session.rampPending &&
        position - session.rampAnchor >= STREAM_RAMP_EXPAND_SERVED_BYTES
      ) {
        session.rampPending = false
        true
      } else {
        false
      }
    }
    if (expand) {
      scope.launch { ensureMainWindow(handle.fileId, position, force = false) }
    }
  }

  /**
   * Releases one stream. Last stream out cancels the download (unless a
   * user-requested full download is running); a closing probe hands the
   * window back to the main stream.
   */
  fun releaseStream(handle: StreamHandle) {
    if (!handle.tryRelease()) return
    val session = streamSessions[handle.fileId] ?: return
    var restoreMainAt: Long? = null
    var cancel = false
    synchronized(session) {
      if (handle.isProbe) {
        session.probeRefCount = maxOf(0, session.probeRefCount - 1)
        if (session.probeRefCount == 0) {
          // Only restore when the probe actually borrowed the window;
          // otherwise this was a needless ensure/GetFile round trip.
          if (session.probeActive && session.mainRefCount > 0) {
            restoreMainAt = session.mainPosition
          }
          session.probeActive = false
        }
      } else if (handle.isAuxiliary) {
        session.auxRefCount = maxOf(0, session.auxRefCount - 1)
      } else {
        session.mainRefCount = maxOf(0, session.mainRefCount - 1)
      }
      if (session.mainRefCount == 0 && session.probeRefCount == 0 &&
        session.auxRefCount == 0
      ) {
        restoreMainAt = null
        cancel = true
        session.windowStart = -1L
        session.windowEnd = -1L
        session.probeActive = false
        session.rampPending = false
      }
    }
    val restoreAt = restoreMainAt
    if (restoreAt != null) {
      scope.launch { ensureMainWindow(handle.fileId, restoreAt, force = true) }
    } else if (cancel) {
      scope.launch { cancelStreamDownload(handle.fileId) }
    }
  }

  /**
   * Starts the bounded window download as soon as play is tapped, before mpv
   * probes, so the first bytes are already arriving. Resume position is not
   * known here, so this starts at 0; a resume seek re-aims the window via
   * the first open-ended range request. Cancelled if no stream opens.
   */
  fun prefetchStream(item: TelegramVideoItem) = prefetchStreamAt(item, 0L)

  /**
   * Prefetch aimed at a resume position instead of byte 0, so a resumed
   * video does not first download the head of the file and then re-aim.
   * [offset] is an estimate; the first real range request corrects it.
   */
  fun prefetchStreamAt(item: TelegramVideoItem, offset: Long) {
    val session = sessionFor(item.fileId)
    val alreadyPlaying = synchronized(session) {
      if (session.mainRefCount == 0) session.mainPosition = offset
      session.mainRefCount > 0
    }
    if (alreadyPlaying) return
    // Play tap: fetch only the initial window until playback flows.
    armRampIfFresh(item.fileId, session, offset)
    scope.launch {
      ensureMainWindow(
        item.fileId, offset, force = false, fileSize = item.sizeBytes, allowIdle = true,
      )
      delay(PREFETCH_CANCEL_DELAY_MS)
      val stillIdle = synchronized(session) {
        session.mainRefCount == 0 && session.probeRefCount == 0 &&
          session.auxRefCount == 0
      }
      if (stillIdle) cancelStreamDownload(item.fileId)
    }
  }

  /**
   * Cancels the streaming download unless a stream/explicit download needs
   * it, then deletes the bytes fetched only for playback. Play means play:
   * the TDLib cache copy must not stay behind as a downloaded file. Only
   * files marked streamed (bytes fetched by the window in this session)
   * are deleted, and never a file the user explicitly downloaded.
   */
  private suspend fun cancelStreamDownload(fileId: Int) {
    val current = client ?: return
    val mutex = fileMutexes.computeIfAbsent(fileId) { Mutex() }
    mutex.withLock {
      // Re-check under the file mutex: a new stream may have opened while
      // this cancel was queued, and it must not lose its download.
      val session = streamSessions[fileId]
      val inUse = session != null && synchronized(session) {
        session.mainRefCount > 0 || session.probeRefCount > 0 ||
        session.auxRefCount > 0
      }
      if (inUse || explicitDownloads.contains(fileId)) return@withLock
      try {
        // CancelDownloadFile(fileId, onlyIfPending): false stops an active
        // download too; a completed file is left alone by TDLib.
        current.send(TdApi.CancelDownloadFile(fileId, false))
      } catch (e: Exception) {
        Log.w(TAG, "CancelDownloadFile failed for $fileId", e)
      }
      val wasStreamed = streamedFileIds.remove(fileId)
      if (wasStreamed) persistStreamedFileIds()
      if (wasStreamed && !persistedExplicitDownloads.contains(fileId)) {
        try {
          // DeleteFile removes the file from the TDLib cache, including a
          // copy that completed while streaming (watched to the end).
          current.send(TdApi.DeleteFile(fileId))
        } catch (e: Exception) {
          Log.w(TAG, "DeleteFile failed for $fileId", e)
        }
        // Refresh the cached state so no Downloaded badge/% lingers in UI.
        try {
          val file = current.send(TdApi.GetFile(fileId))
          _fileStates.value = _fileStates.value + (file.id to file)
        } catch (e: Exception) {
          Log.w(TAG, "GetFile after DeleteFile failed for $fileId", e)
        }
        refreshCacheSize()
      }
    }
  }

  private fun availableEnd(file: TdApi.File, fileSize: Long): Long {
    val local = file.local ?: return 0L
    return if (local.isDownloadingCompleted) {
      maxOf(fileSize, local.downloadOffset + local.downloadedPrefixSize)
    } else {
      local.downloadOffset + local.downloadedPrefixSize
    }
  }

  private fun bytesAvailable(file: TdApi.File?, offset: Long, minBytes: Long, fileSize: Long): Boolean {
    if (file == null) return false
    val local = file.local ?: return false
    if (local.isDownloadingCompleted) return true
    return offset >= local.downloadOffset &&
      availableEnd(file, fileSize) >= offset + minBytes
  }

  private suspend fun startWindowDownload(
    current: TdClient,
    fileId: Int,
    offset: Long,
    limit: Long,
  ): TdApi.File? {
    return try {
      val file = current.send(TdApi.DownloadFile(fileId, 32, offset, limit, false))
      // Bytes fetched only to play: mark for cache deletion on stream close.
      if (streamedFileIds.add(fileId)) persistStreamedFileIds()
      _fileStates.value = _fileStates.value + (file.id to file)
      file
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "DownloadFile failed for $fileId at $offset limit $limit", e)
      null
    }
  }

  /**
   * Ensures the bounded main window covers [offset] with room ahead.
   * TDLib keeps one download stretch per file; re-issuing DownloadFile with
   * the same offset and a larger limit extends it, and shifting the offset
   * (keeping a small back-buffer) drops bytes far behind the playhead so
   * storage does not grow to the whole file.
   */
  private suspend fun ensureMainWindow(
    fileId: Int,
    offset: Long,
    force: Boolean,
    fileSize: Long = 0L,
    allowIdle: Boolean = false,
  ): TdApi.File? {
    val current = client ?: return null
    if (explicitDownloads.contains(fileId)) return _fileStates.value[fileId]
    val session = sessionFor(fileId)
    val mutex = fileMutexes.computeIfAbsent(fileId) { Mutex() }
    return mutex.withLock {
      if (explicitDownloads.contains(fileId)) return@withLock _fileStates.value[fileId]
      // A queued ensure must not restart the download after the last stream
      // closed and cancelled it (prefetch is the only idle caller).
      val idle = synchronized(session) {
        session.mainRefCount == 0 && session.probeRefCount == 0 &&
          session.auxRefCount == 0
      }
      if (idle && !allowIdle) return@withLock _fileStates.value[fileId]
      // Duplicate ensure (kickStream + first read, extension kicks) with
      // the window already issued and downloading: cached UpdateFile
      // state is proof enough, skip the GetFile TDLib round trip that
      // serialized behind the file mutex on every ensure.
      val cachedFile = _fileStates.value[fileId]
      val cachedLocal = cachedFile?.local
      if (cachedFile != null && cachedLocal != null &&
        (cachedLocal.isDownloadingCompleted ||
          (cachedLocal.isDownloadingActive && synchronized(session) {
            session.windowStart >= 0L &&
              cachedLocal.downloadOffset == session.windowStart &&
              offset >= session.windowStart &&
              (session.windowEnd - offset > STREAM_EXTEND_THRESHOLD_BYTES ||
                // Initial ramp: 4 MiB room is the whole window; do not
                // fall through to a GetFile on every duplicate ensure
                // while it is downloading healthily.
                (session.rampPending &&
                  session.windowEnd - offset > STREAM_SHIFT_MIN_ROOM_BYTES)) &&
              !session.probeActive
          }))
      ) {
        return@withLock cachedFile
      }
      val file = getFileState(fileId) ?: return@withLock null
      val local = file.local
      if (local != null && local.isDownloadingCompleted) return@withLock file
      val size = if (fileSize > 0L) fileSize else fileSizeOf(file)
      val active = local?.isDownloadingActive == true

      val probeHolding = synchronized(session) {
        session.probeActive &&
          System.currentTimeMillis() - session.probeStartedAtMs < PROBE_HOLD_TIMEOUT_MS
      }
      if (probeHolding && !force) {
        // A probe borrowed the window; wait for its close (which restores
        // the main window) instead of thrashing it back and forth.
        return@withLock file
      }

      val windowStart: Long
      val windowEnd: Long
      var rampActive: Boolean
      synchronized(session) {
        windowStart = session.windowStart
        windowEnd = session.windowEnd
        if (offset > session.mainPosition) session.mainPosition = offset
        // Ramp applies only near its anchor (the initial start). An
        // ensure far from the anchor is a seek/resume correction:
        // full window at once.
        rampActive = session.rampPending &&
          offset >= session.rampAnchor - STREAM_INITIAL_WINDOW_BYTES &&
          offset <= session.rampAnchor + STREAM_INITIAL_WINDOW_BYTES
        if (session.rampPending && !rampActive) session.rampPending = false
      }
      val inWindow = windowStart >= 0L && offset >= windowStart && offset < windowEnd
      val roomAhead = if (inWindow) windowEnd - offset else 0L
      // Room in the initial window is critical and playback has not
      // triggered expansion yet: expand now rather than stall.
      if (rampActive && inWindow && roomAhead <= STREAM_SHIFT_MIN_ROOM_BYTES) {
        synchronized(session) { session.rampPending = false }
        rampActive = false
      }
      val windowReachesEof = size > 0L && windowEnd >= size
      if (inWindow && (roomAhead > STREAM_EXTEND_THRESHOLD_BYTES ||
          windowReachesEof ||
          // Initial window downloading with healthy room: no extension
          // until an expand trigger clears the ramp.
          (rampActive && roomAhead > STREAM_SHIFT_MIN_ROOM_BYTES))
      ) {
        val downloadingElsewhere = local != null && local.downloadOffset != windowStart
        if (downloadingElsewhere || (!active && availableEnd(file, size) < windowEnd)) {
          // Window download stopped early (cancel/restart): resume it.
          return@withLock startWindowDownload(
            current, fileId, windowStart, windowEnd - windowStart,
          )
        }
        return@withLock file
      }
      if (inWindow && active && local?.downloadOffset == windowStart &&
        roomAhead > STREAM_SHIFT_MIN_ROOM_BYTES &&
        availableEnd(file, size) < windowEnd - STREAM_SHIFT_FRONTIER_MARGIN_BYTES
      ) {
        // Heavy/slow download: the frontier is still well behind the
        // window end, so shifting now only re-issues DownloadFile at a
        // new offset and restarts the TDLib stretch that is already
        // struggling to keep up -- the shift itself becomes the stall,
        // once per 8 MiB consumed. The current stretch already reaches
        // roomAhead past the playhead; defer the shift until the
        // frontier nears the window end (or room gets critical, the
        // stalled-download escape). Extension kicks re-check as reads
        // advance, so the shift still lands before the end.
        return@withLock file
      }

      // Extend in place only while the total span stays within
      // back-buffer + window (20 MiB); otherwise shift so old bytes
      // behind the playhead are dropped.
      val extendInPlace = inWindow && offset - windowStart <= STREAM_BACK_BUFFER_BYTES
      val newStart = when {
        extendInPlace -> windowStart
        // Seek jump: offset is outside the current window, so those bytes are
        // not downloaded yet. TDLib downloads sequentially from the stretch
        // start, so starting 4 MiB behind the seek target meant downloading
        // 4 MiB before the first needed byte arrived -- the seek buffering.
        // Start exactly at the target; a demuxer back-read arrives as its own
        // range request and re-aims then.
        !inWindow -> offset
        offset <= STREAM_BACK_BUFFER_BYTES -> 0L
        else -> offset - STREAM_BACK_BUFFER_BYTES
      }
      var newEnd = offset +
        if (rampActive) STREAM_INITIAL_WINDOW_BYTES else STREAM_WINDOW_BYTES
      if (rampActive) {
        // Never fetch past anchor + initial size while ramping, even
        // if this ensure's offset drifted ahead of the anchor.
        val rampAnchor = synchronized(session) { session.rampAnchor }
        newEnd = minOf(newEnd, rampAnchor + STREAM_INITIAL_WINDOW_BYTES)
        if (newEnd <= offset) {
          // Offset already at/past the ramp cap: expand to full.
          synchronized(session) { session.rampPending = false }
          newEnd = offset + STREAM_WINDOW_BYTES
        }
      }
      if (size > 0L) newEnd = minOf(newEnd, size)
      if (newEnd <= offset) newEnd = offset + 1
      val alreadyIssued = synchronized(session) {
        val same = session.windowStart == newStart && session.windowEnd == newEnd &&
          !session.probeActive
        session.windowStart = newStart
        session.windowEnd = newEnd
        session.probeActive = false
        same
      }
      if (alreadyIssued && active && local?.downloadOffset == newStart) {
        // This exact stretch is already downloading (fallback re-ensure):
        // re-issuing DownloadFile restarts the TDLib download for nothing.
        return@withLock file
      }
      startWindowDownload(current, fileId, newStart, newEnd - newStart)
    }
  }

  /** Fetches exactly a probe range; main window is restored on probe close. */
  private suspend fun ensureProbeWindow(handle: StreamHandle, fileSize: Long): TdApi.File? {
    val current = client ?: return null
    if (explicitDownloads.contains(handle.fileId)) return _fileStates.value[handle.fileId]
    val session = sessionFor(handle.fileId)
    val mutex = fileMutexes.computeIfAbsent(handle.fileId) { Mutex() }
    return mutex.withLock {
      if (explicitDownloads.contains(handle.fileId)) {
        return@withLock _fileStates.value[handle.fileId]
      }
      val idle = synchronized(session) { session.probeRefCount == 0 }
      if (idle) return@withLock _fileStates.value[handle.fileId]
      val file = getFileState(handle.fileId) ?: return@withLock null
      val local = file.local
      if (local != null && local.isDownloadingCompleted) return@withLock file
      if (bytesAvailable(file, handle.start, handle.end - handle.start + 1, fileSize)) {
        return@withLock file
      }
      if (local != null && local.isDownloadingActive &&
        local.downloadOffset == handle.start
      ) {
        // Probe fetch already running; don't restart it on fallback polls.
        return@withLock file
      }
      synchronized(session) {
        session.probeActive = true
        session.probeStartedAtMs = System.currentTimeMillis()
      }
      startWindowDownload(
        current, handle.fileId, handle.start, handle.end - handle.start + 1,
      )
    }
  }

  /**
   * Waits until at least [minBytes] are readable from [offset] (or the file
   * is complete / timeout). Fast path returns cached UpdateFile state with
   * no TDLib round trip; waiting polls the cached _fileStates value (so a
   * released handle exits at once), with a GetFile fallback in case
   * an update is missed or the download stalled inactive.
   */
  suspend fun waitForBytes(
    handle: StreamHandle,
    offset: Long,
    minBytes: Long,
    timeoutMs: Long,
    fileSize: Long,
  ): TdApi.File? {
    // Deadline first: every ensure/send below is bounded by the time
    // left, so a hung TDLib send or a contended file mutex cannot hold
    // this read past the timeout the caller asked for.
    val deadline = System.currentTimeMillis() + timeoutMs
    fun remainingMs(): Long = deadline - System.currentTimeMillis()
    val fileId = handle.fileId
    val cached = _fileStates.value[fileId]
    // Connection already closed by mpv: fail at once instead of waiting
    // out the timeout (and never re-aim the window for a dead stream).
    if (handle.released) return cached
    if (bytesAvailable(cached, offset, minBytes, fileSize)) {
      if (!handle.isProbe && !handle.isAuxiliary && !isStaleMain(handle)) {
        // Kick window extension early, before the playhead reaches the end.
        val session = streamSessions[fileId]
        val needsExtend = session != null && synchronized(session) {
          // During the initial ramp the window end is always within
          // the extend threshold; only kick when room is critical
          // (that ensure expands to the full window), not per read.
          (!session.rampPending ||
            session.windowEnd - offset <= STREAM_SHIFT_MIN_ROOM_BYTES) &&
          session.windowEnd in 1..(offset + STREAM_EXTEND_THRESHOLD_BYTES) &&
            (fileSize <= 0L || session.windowEnd < fileSize) &&
            // Mirror ensureMainWindow's deferred shift: while the
            // frontier lags well behind the window end on a heavy
            // file, kicking an ensure per read chunk would only spam
            // GetFile behind the file mutex for a shift that is
            // deliberately deferred. Kick again once the frontier
            // nears the end or room ahead gets critical.
            run {
              val local = cached?.local
              val frontier = if (cached != null) availableEnd(cached, fileSize) else 0L
              local?.isDownloadingActive != true ||
                frontier >= session.windowEnd - STREAM_SHIFT_FRONTIER_MARGIN_BYTES ||
                session.windowEnd - offset <= STREAM_SHIFT_MIN_ROOM_BYTES
            }
        }
        if (needsExtend) {
          // Async: bytes for THIS read are already here, and the extension
          // has the 8 MiB cushion to land in. Awaiting the GetFile +
          // DownloadFile round trips here stalled the very read that
          // triggered the extension, once per window shift.
          scope.launch {
            ensureMainWindow(fileId, offset, force = false, fileSize = fileSize)
          }
        }
      }
      return cached
    }

    if (isStaleMain(handle)) {
      // Abandoned by a seek jump and the bytes are not already here: fail
      // this read at once so the old connection closes instead of waiting
      // (and, via the fallback below, re-aiming the window back here).
      return cached
    }

    // A main-stream read outside the current window is a seek/start: it must
    // take the window back from a metadata probe immediately instead of
    // waiting out the probe hold. In-window extension stays non-forcing so
    // normal playback does not thrash the window against a probe.
    val seekOutsideWindow = !handle.isProbe && run {
      val session = streamSessions[fileId]
      session == null || synchronized(session) {
        session.windowStart < 0L || offset < session.windowStart || offset >= session.windowEnd
      }
    }
    var latest = when {
      handle.isProbe -> {
        val remaining = remainingMs()
        if (remaining <= 0L) {
          cached
        } else {
          withTimeoutOrNull(remaining) { ensureProbeWindow(handle, fileSize) }
            ?: _fileStates.value[fileId] ?: cached
        }
      }
      // Auxiliary back-read inside the window: the main window download
      // already covers it, just wait for the frontier to arrive.
      handle.isAuxiliary -> cached
      else -> {
        val remaining = remainingMs()
        if (remaining <= 0L) {
          cached
        } else {
          withTimeoutOrNull(remaining) {
            ensureMainWindow(fileId, offset, force = seekOutsideWindow, fileSize = fileSize)
          } ?: _fileStates.value[fileId] ?: cached
        }
      }
    }
    while (true) {
      if (handle.released) return latest
      if (bytesAvailable(latest, offset, minBytes, fileSize)) return latest
      val remaining = deadline - System.currentTimeMillis()
      if (remaining <= 0L) return latest
      // Event-driven wait: UpdateFile publishes into _fileStates, so wake
      // the moment the frontier covers this read instead of up to 100 ms
      // late on a poll (added latency on every seek/start chunk wait,
      // plus pointless wakeups while buffering). The 500 ms slice cap
      // keeps a released handle exiting promptly; the 2 s fallback below
      // still refreshes state in case an update is ever missed.
      val sliceMs = minOf(remaining, 500L)
      val updated = withTimeoutOrNull(sliceMs) {
        _fileStates.first { states ->
          bytesAvailable(states[fileId], offset, minBytes, fileSize)
        }[fileId]
      }
      if (updated != null) return updated
      // Slice expired without the bytes: loop until the ~1 s fallback
      // cadence below is due, without busy-waiting.
      if (remaining > 500L) {
        val waitStart = System.currentTimeMillis()
        while (System.currentTimeMillis() - waitStart < 500L) {
          if (handle.released) return latest
          val state = _fileStates.value[fileId]
          if (bytesAvailable(state, offset, minBytes, fileSize)) return state
          val left = deadline - System.currentTimeMillis()
          if (left <= 0L) return latest
          val woken = withTimeoutOrNull(minOf(left, 500L)) {
            _fileStates.first { states ->
              bytesAvailable(states[fileId], offset, minBytes, fileSize)
            }[fileId]
          }
          if (woken != null) return woken
        }
      }
      if (handle.released) return latest
      if (isStaleMain(handle)) return latest
      // Fallback: refresh state, and re-ensure only when the download is
      // not already running towards this offset. Re-ensuring every 2 s
      // while a healthy download was in flight took the file mutex (and a
      // GetFile round trip) away from a concurrent seek's ensure.
      val getRemaining = remainingMs()
      if (getRemaining <= 0L) return latest
      latest = withTimeoutOrNull(getRemaining) { getFileState(fileId) } ?: latest
      val local = latest?.local
      if (local != null && !local.isDownloadingCompleted &&
        !bytesAvailable(latest, offset, minBytes, fileSize)
      ) {
        val session = streamSessions[fileId]
        val windowCovers = session != null && synchronized(session) {
          offset >= session.windowStart && offset < session.windowEnd &&
            !session.probeActive
        }
        val downloadRunning = local.isDownloadingActive &&
          (handle.isProbe || windowCovers)
        if (!downloadRunning && !handle.isAuxiliary) {
          val ensureRemaining = remainingMs()
          if (ensureRemaining <= 0L) return latest
          latest = if (handle.isProbe) {
            withTimeoutOrNull(ensureRemaining) {
              ensureProbeWindow(handle, fileSize)
            } ?: latest
          } else {
            // This read has already waited ~1 s for bytes that are not
            // here. If a metadata probe borrowed the single download
            // window (heavy files: big moov/cues tail reads), the main
            // frontier is frozen until the probe closes or the 4 s
            // probe hold expires -- force the window back now instead
            // of stalling playback for the rest of the hold. The probe
            // read itself fails/retries as its own range request.
            val probeBorrowed = session != null && synchronized(session) {
              session.probeActive
            }
            withTimeoutOrNull(ensureRemaining) {
              ensureMainWindow(
                fileId, offset,
                force = seekOutsideWindow || probeBorrowed,
                fileSize = fileSize,
              )
            } ?: latest
          }
        }
      }
    }
  }

  suspend fun awaitReady(timeoutMs: Long): Boolean {
    val deadline = System.currentTimeMillis() + timeoutMs
    // Startup race: ensureStarted launches pending-stream cleanup before
    // startClient flips NoCredentials -> Connecting, so NoCredentials gets
    // a short grace before it counts as "no login coming".
    var noCredentialsSinceMs = 0L
    while (true) {
      when (_authState.value) {
        is TelegramAuthState.Ready -> return true
        // States that only user action in the Telegram tab can move:
        // waiting the full timeout would just hang play/poster callers.
        is TelegramAuthState.WaitPhone,
        is TelegramAuthState.WaitCode,
        is TelegramAuthState.WaitPassword,
        is TelegramAuthState.Unsupported,
        is TelegramAuthState.Closed -> return false
        is TelegramAuthState.NoCredentials -> {
          if (noCredentialsSinceMs == 0L) {
            noCredentialsSinceMs = System.currentTimeMillis()
          }
          if (System.currentTimeMillis() - noCredentialsSinceMs >= 2_000L) {
            return false
          }
        }
        // Connecting / LoggingOut (recreate -> Connecting -> next state).
        else -> noCredentialsSinceMs = 0L
      }
      if (System.currentTimeMillis() >= deadline) return false
      delay(200L)
    }
  }

  // ---------------------------------------------------------------- cache / download

  fun refreshCacheSize() {
    val current = client ?: return
    scope.launch {
      try {
        val stats = sendWithTimeout { current.send(TdApi.GetStorageStatistics(0)) }
        if (client === current) _cacheSizeBytes.value = stats.size
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "GetStorageStatistics failed", e)
      }
    }
  }

  fun clearCache() {
    val current = client ?: return
    scope.launch {
      _busy.value = true
      try {
        // Snapshot before wiping: streamed files still playing - their
        // play-only mark must survive or the bytes re-downloaded after
        // the wipe would stay behind as a "downloaded" file when the
        // stream closes.
        val activeStreamedIds = streamedFileIds.filter { fileId ->
          val session = streamSessions[fileId]
          session != null && synchronized(session) {
            session.mainRefCount > 0 || session.probeRefCount > 0 ||
            session.auxRefCount > 0
          }
        }.toSet()
        // No send timeout here: optimizing a large cache can
        // legitimately take longer than a normal request.
        val stats = current.send(
          TdApi.OptimizeStorage(
            0L,
            0,
            0,
            0,
            emptyArray<TdApi.FileType>(),
            LongArray(0),
            LongArray(0),
            true,
            0,
          ),
        )
        thumbnailRequests.clear()
        // Cached copies are gone: persisted explicit downloads no longer
        // exist in the cache, so their Downloaded badge must go too (the
        // copy in the public Downloads folder is untouched). In-progress
        // explicit downloads keep their mark.
        persistedExplicitDownloads.clear()
        persistExplicitDownloads()
        publishExplicitDownloadIds()
        streamedFileIds.retainAll(activeStreamedIds)
        pendingStreamCleanup.clear()
        persistStreamedFileIds()
        // Refresh every known file state so no stale completed/path (and
        // no false Downloaded badge) lingers in the UI.
        // Visible thumbnails re-request themselves: their completed flag
        // flips to false in the refreshed state.
        _fileStates.value.keys.toList().forEach { fileId ->
          getFileState(fileId)
        }
        // Cached bytes are gone; forget window tracking (keep refcounts) so
        // the next read restarts the window instead of trusting stale state.
        streamSessions.values.forEach { session ->
          synchronized(session) {
            session.windowStart = -1L
            session.windowEnd = -1L
            session.probeActive = false
            // Cache wipe mid-play is a recovery: next window is full.
            session.rampPending = false
          }
        }
        _cacheSizeBytes.value = stats.size
        refreshCacheSize()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (client === current) _error.value = humanizeError(e)
      } finally {
        _busy.value = false
      }
    }
  }

  /**
   * Downloads the whole video and copies it to the public Downloads folder
   * (API 29+) or the app external Downloads dir (older). Returns a display
   * location string.
   */
  suspend fun downloadVideoToDownloads(
    context: Context,
    item: TelegramVideoItem,
  ): String {
    appContext = context.applicationContext
    // Atomic duplicate guard: a second download of the same file (double
    // tap, or UI + manager path racing) must not run two copies.
    if (!explicitDownloads.add(item.fileId)) {
      throw IllegalStateException("Download already in progress")
    }
    publishExplicitDownloadIds()
    _downloadingIds.value = _downloadingIds.value + item.fileId
    try {
      loadExplicitDownloads(context)
      val downloadGeneration = generation.get()
      val location = downloadVideoToDownloadsInternal(context, item, downloadGeneration)
      // Only a completed explicit download earns the Downloaded badge and
      // protection from the play-only cache cleanup, across sessions. A
      // reset/restart during the download drops the session, so its
      // badge must not be written into the next one.
      if (downloadGeneration == generation.get()) {
        markExplicitDownload(context, item.fileId)
      }
      return location
    } finally {
      explicitDownloads.remove(item.fileId)
      publishExplicitDownloadIds()
      _downloadingIds.value = _downloadingIds.value - item.fileId
    }
  }

  /**
   * Starts an explicit download owned by the manager scope: leaving the
   * screen (or the UI coroutine being cancelled) does not kill it.
   * Progress/badge state is published via [downloadingIds] /
   * [explicitDownloadIds]; [onResult] is invoked on the main thread.
   * A duplicate request for a file already downloading is ignored.
   */
  fun startExplicitDownload(
    context: Context,
    item: TelegramVideoItem,
    onResult: (Result<String>) -> Unit,
  ) {
    val appCtx = context.applicationContext
    appContext = appCtx
    if (!explicitDownloads.add(item.fileId)) return
    publishExplicitDownloadIds()
    _downloadingIds.value = _downloadingIds.value + item.fileId
    scope.launch {
      var result: Result<String>? = null
      try {
        loadExplicitDownloads(appCtx)
        val downloadGeneration = generation.get()
        val location = downloadVideoToDownloadsInternal(appCtx, item, downloadGeneration)
        if (downloadGeneration == generation.get()) {
          markExplicitDownload(appCtx, item.fileId)
        }
        result = Result.success(location)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        result = Result.failure(e)
      } finally {
        explicitDownloads.remove(item.fileId)
        publishExplicitDownloadIds()
        _downloadingIds.value = _downloadingIds.value - item.fileId
      }
      val finalResult = result
      if (finalResult != null) {
        try {
          withContext(Dispatchers.Main) { onResult(finalResult) }
        } catch (e: Exception) {
          Log.w(TAG, "download result callback failed", e)
        }
      }
    }
  }

  private suspend fun downloadVideoToDownloadsInternal(
    context: Context,
    item: TelegramVideoItem,
    downloadGeneration: Int,
  ): String {
    val current = client ?: throw IllegalStateException("Not logged in to Telegram")
    val mutex = fileMutexes.computeIfAbsent(item.fileId) { Mutex() }
    // Only the download start is serialized with streaming; the long poll
    // below must not hold the file mutex or playback of the same file blocks.
    mutex.withLock {
      val file = withTimeoutOrNull(SEND_TIMEOUT_MS) { getFileState(item.fileId) }
      val local = file?.local
      if (local == null || !local.isDownloadingCompleted) {
        val started = sendWithTimeout {
          current.send(TdApi.DownloadFile(item.fileId, 16, 0L, 0L, false))
        }
        _fileStates.value = _fileStates.value + (started.id to started)
      }
    }
    var attempts = 0
    while (true) {
      // Reset/restart/logout during the download: the session (and its
      // file ids) is gone, stop instead of polling a dead file state.
      if (downloadGeneration != generation.get()) {
        throw IllegalStateException("Download cancelled")
      }
      // UpdateFile already maintains fileStates; polling TDLib with GetFile
      // twice a second for up to 30 minutes was pure wakeup waste. Read the
      // local map and only round-trip every 5s as a safety net.
      val cached = _fileStates.value[item.fileId]?.local
      if (cached != null && cached.isDownloadingCompleted) {
        break
      }
      if (attempts % 10 == 0) {
        val stateLocal =
          withTimeoutOrNull(SEND_TIMEOUT_MS) { getFileState(item.fileId) }?.local
        if (stateLocal != null && stateLocal.isDownloadingCompleted) {
          break
        }
      }
      attempts++
      if (attempts > 3600) {
        try {
          current.send(TdApi.CancelDownloadFile(item.fileId, false))
        } catch (e: Exception) {
          Log.w(TAG, "CancelDownloadFile after download timeout failed", e)
        }
        throw IllegalStateException("Download timeout")
      }
      delay(500)
    }
    val completed = withTimeoutOrNull(SEND_TIMEOUT_MS) { getFileState(item.fileId) }
    val localPath = completed?.local?.path
    if (localPath.isNullOrBlank()) {
      throw IllegalStateException("Downloaded file path not found")
    }

    val source = File(localPath)
    if (!source.exists()) {
      throw IllegalStateException("Downloaded file is missing")
    }
    val safeName = item.fileName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val resolver = context.contentResolver
      val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
        put(MediaStore.MediaColumns.MIME_TYPE, item.mimeType)
        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
      }
      val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        ?: throw IllegalStateException("Could not create the file in Downloads")
      try {
        val output = resolver.openOutputStream(uri)
          ?: throw IllegalStateException("Could not open the Downloads file")
        output.use { out ->
          source.inputStream().use { input -> input.copyTo(out) }
        }
      } catch (e: Exception) {
        // No orphan/partial entry left in Downloads on copy failure.
        try {
          resolver.delete(uri, null, null)
        } catch (deleteError: Exception) {
          Log.w(TAG, "Deleting partial Downloads entry failed", deleteError)
        }
        throw e
      }
      "Downloads/$safeName"
    } else {
      val dir = File(
        context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
        "Telegram",
      )
      if (!dir.exists()) dir.mkdirs()
      val dest = File(dir, safeName)
      try {
        source.inputStream().use { input ->
          dest.outputStream().use { out -> input.copyTo(out) }
        }
      } catch (e: Exception) {
        try {
          dest.delete()
        } catch (deleteError: Exception) {
          Log.w(TAG, "Deleting partial download file failed", deleteError)
        }
        throw e
      }
      dest.absolutePath
    }
  }

  private val VIDEO_EXTENSIONS = setOf(
    "mp4", "mkv", "webm", "avi", "mov", "m4v", "ts", "flv", "wmv", "3gp", "mpg", "mpeg",
  )

  private val AUDIO_EXTENSIONS = setOf(
    "mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "wma",
  )
}
