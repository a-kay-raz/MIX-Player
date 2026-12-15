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
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
  private const val SEEK_SLACK_BYTES = 8L * 1024L * 1024L
  private const val CHAT_LIST_LIMIT = 500

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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

  @Volatile
  private var appContext: Context? = null

  @Volatile
  private var client: TdClient? = null

  private val generation = AtomicInteger(0)

  @Volatile
  private var meUserId: Long = 0L

  @Volatile
  private var recreateAfterClose: Boolean = false

  private var credentials: TelegramCredentialsStore.Credentials? = null
  private var collectJob: Job? = null
  private val chatCache = ConcurrentHashMap<Long, TdApi.Chat>()
  private val thumbnailRequests = ConcurrentHashMap.newKeySet<Int>()
  private val fileMutexes = ConcurrentHashMap<Int, Mutex>()
  private val foldersMutex = Mutex()

  // ---------------------------------------------------------------- lifecycle

  fun ensureStarted(context: Context) {
    appContext = context.applicationContext
    if (client != null) return
    val store = TelegramCredentialsStore(context)
    val saved = store.load()
    if (saved == null) {
      _authState.value = TelegramAuthState.NoCredentials
      return
    }
    credentials = saved
    startClient(saved)
  }

  fun saveCredentials(context: Context, apiId: Int, apiHash: String) {
    appContext = context.applicationContext
    val creds = TelegramCredentialsStore.Credentials(apiId, apiHash.trim())
    TelegramCredentialsStore(context).save(creds)
    credentials = creds
    _error.value = null
    val old = client
    if (old == null) {
      startClient(creds)
    } else {
      // Credentials changed under a running client: restart TDLib so the new
      // api_id/api_hash actually apply. The old session database is dropped
      // because it was created under different credentials.
      generation.incrementAndGet()
      client = null
      collectJob?.cancel()
      collectJob = null
      chatCache.clear()
      thumbnailRequests.clear()
      _folders.value = emptyList()
      scope.launch {
        try {
          old.close()
        } catch (e: Exception) {
          Log.w(TAG, "close for credential change failed", e)
        }
        delay(1500)
        try {
          tdlibDir(context).deleteRecursively()
        } catch (e: Exception) {
          Log.w(TAG, "tdlib dir delete failed", e)
        }
        startClient(creds)
      }
    }
  }

  /** Closes TDLib, deletes the local database/session and stored credentials. */
  fun resetAll(context: Context) {
    appContext = context.applicationContext
    generation.incrementAndGet()
    recreateAfterClose = false
    collectJob?.cancel()
    collectJob = null
    val old = client
    client = null
    credentials = null
    chatCache.clear()
    thumbnailRequests.clear()
    _folders.value = emptyList()
    _meName.value = null
    _cacheSizeBytes.value = null
    _fileStates.value = emptyMap()
    _authState.value = TelegramAuthState.NoCredentials
    TelegramCredentialsStore(context).clear()
    TelegramStreamServer.clearRegistered()
    scope.launch {
      try {
        old?.close()
      } catch (e: Exception) {
        Log.w(TAG, "close failed", e)
      }
      delay(1500)
      try {
        tdlibDir(context).deleteRecursively()
      } catch (e: Exception) {
        Log.w(TAG, "tdlib dir delete failed", e)
      }
    }
  }

  fun dismissError() {
    _error.value = null
  }

  private fun tdlibDir(context: Context): File = File(context.filesDir, "tdlib")

  private fun startClient(creds: TelegramCredentialsStore.Credentials) {
    val context = appContext ?: return
    if (client != null) return
    _authState.value = TelegramAuthState.Connecting
    try {
      System.loadLibrary("tdjni")
    } catch (e: Throwable) {
      Log.e(TAG, "loadLibrary tdjni failed", e)
      _error.value = "Telegram native library load nahi hui: ${e.message}"
      _authState.value = TelegramAuthState.Closed
      return
    }
    val myGeneration = generation.incrementAndGet()
    val newClient = TdClient(
      filesDir = tdlibDir(context).absolutePath,
      verbosityLevel = 1,
      apiId = creds.apiId,
      apiHash = creds.apiHash,
    )
    client = newClient
    // Collect BEFORE init(): the wrapper's updates flow has replay 0.
    collectJob?.cancel()
    collectJob = scope.launch {
      launch {
        newClient.errors.collect { throwable ->
          if (myGeneration == generation.get()) {
            Log.w(TAG, "tdlib error", throwable)
            _error.value = humanizeError(throwable)
          }
        }
      }
      newClient.updates.collect { update ->
        if (myGeneration == generation.get()) {
          handleUpdate(update)
        }
      }
    }
    newClient.init()
    scope.launch {
      try {
        newClient.awaitInit()
        if (myGeneration == generation.get()) {
          refreshAuthState()
        }
      } catch (e: Exception) {
        if (myGeneration == generation.get()) {
          Log.w(TAG, "awaitInit failed", e)
          _error.value = humanizeError(e)
        }
      }
    }
  }

  private suspend fun refreshAuthState() {
    val current = client ?: return
    try {
      val state = current.send(TdApi.GetAuthorizationState())
      onAuthorizationState(state)
    } catch (e: Exception) {
      Log.w(TAG, "GetAuthorizationState failed", e)
    }
  }

  private fun handleUpdate(update: TdApi.Update) {
    when (update) {
      is TdApi.UpdateAuthorizationState -> onAuthorizationState(update.authorizationState)
      is TdApi.UpdateNewChat -> {
        val chat = update.chat
        if (chat != null) chatCache[chat.id] = chat
      }
      is TdApi.UpdateChatTitle -> {
        val chat = chatCache[update.chatId]
        if (chat != null) chat.title = update.title
        if (_authState.value == TelegramAuthState.Ready) {
          scope.launch { loadFolders() }
        }
      }
      is TdApi.UpdateChatPhoto -> {
        val chat = chatCache[update.chatId]
        if (chat != null) chat.photo = update.photo
        if (_authState.value == TelegramAuthState.Ready) {
          scope.launch { loadFolders() }
        }
      }
      is TdApi.UpdateChatPosition -> {
        if (_authState.value == TelegramAuthState.Ready) {
          scope.launch { loadFolders() }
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

  private fun onAuthorizationState(state: TdApi.AuthorizationState?) {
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
        _authState.value = TelegramAuthState.WaitCode(info?.phoneNumber ?: "")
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
        val shouldRecreate = recreateAfterClose
        recreateAfterClose = false
        val old = client
        client = null
        collectJob?.cancel()
        collectJob = null
        chatCache.clear()
        thumbnailRequests.clear()
        _folders.value = emptyList()
        _meName.value = null
        _fileStates.value = emptyMap()
        _cacheSizeBytes.value = null
        _busy.value = false
        meUserId = 0L
        TelegramStreamServer.clearRegistered()
        scope.launch {
          try {
            old?.close()
          } catch (e: Exception) {
            Log.w(TAG, "close after Closed failed", e)
          }
        }
        val creds = credentials
        if (shouldRecreate && creds != null) {
          startClient(creds)
        } else {
          _authState.value = TelegramAuthState.Closed
        }
      }
      else -> {
        Log.d(TAG, "Unhandled authorization state: $state")
        _authState.value = TelegramAuthState.Unsupported(
          "Ye login step app me support nahi hai (${state?.javaClass?.simpleName ?: "unknown"}). " +
            "Telegram app me pehle login complete karke phir yahan try karo.",
        )
      }
    }
  }

  // ---------------------------------------------------------------- auth actions

  fun submitPhoneNumber(phoneNumber: String) {
    val current = client ?: return
    scope.launch {
      _busy.value = true
      _error.value = null
      try {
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
      } catch (e: Exception) {
        _error.value = humanizeError(e)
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
        current.send(TdApi.CheckAuthenticationCode(code.trim()))
      } catch (e: Exception) {
        _error.value = humanizeError(e)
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
        current.send(TdApi.CheckAuthenticationPassword(password))
      } catch (e: Exception) {
        _error.value = humanizeError(e)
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
        current.send(TdApi.LogOut())
      } catch (e: Exception) {
        recreateAfterClose = false
        _error.value = humanizeError(e)
        refreshAuthState()
      }
    }
  }

  private fun humanizeError(throwable: Throwable): String {
    val raw = throwable.message ?: throwable.toString()
    return when {
      raw.contains("PHONE_NUMBER_INVALID") -> "Phone number galat hai. Country code ke saath likho, jaise +91..."
      raw.contains("PHONE_CODE_INVALID") -> "OTP code galat hai."
      raw.contains("PHONE_CODE_EXPIRED") -> "OTP code expire ho gaya. Dobara login try karo."
      raw.contains("PASSWORD_HASH_INVALID") -> "2FA password galat hai."
      raw.contains("API_ID_INVALID") -> "api_id/api_hash galat hai. Setup reset karke sahi values daalo."
      raw.contains("FLOOD_WAIT") -> "Telegram ne rate limit lagayi hai, thodi der baad try karo. ($raw)"
      throwable is TdException -> "Telegram error ${throwable.code}: $raw"
      else -> raw
    }
  }

  // ---------------------------------------------------------------- folders

  private suspend fun loadMe() {
    val current = client ?: return
    try {
      val me = current.send(TdApi.GetMe())
      meUserId = me.id
      val first = me.firstName ?: ""
      val last = me.lastName ?: ""
      _meName.value = listOf(first, last).filter { it.isNotBlank() }.joinToString(" ")
    } catch (e: Exception) {
      Log.w(TAG, "GetMe failed", e)
    }
  }

  fun refreshFolders() {
    if (_authState.value != TelegramAuthState.Ready) return
    scope.launch { loadFolders() }
  }

  private suspend fun loadFolders() {
    val current = client ?: return
    if (_authState.value != TelegramAuthState.Ready) return
    foldersMutex.withLock {
      _foldersLoading.value = true
      try {
        // Page through the main chat list until TDLib says there is no more.
        var guard = 0
        while (guard < 50) {
          guard++
          try {
            current.send(TdApi.LoadChats(TdApi.ChatListMain(), 100))
          } catch (e: TdException) {
            if (e.code == 404) break
            throw e
          }
        }
        val chats = current.send(TdApi.GetChats(TdApi.ChatListMain(), CHAT_LIST_LIMIT))
        val ids = chats.chatIds ?: LongArray(0)
        val result = ArrayList<TelegramFolder>()
        for (chatId in ids) {
          val chat = chatCache[chatId] ?: try {
            current.send(TdApi.GetChat(chatId)).also { chatCache[chatId] = it }
          } catch (e: Exception) {
            null
          }
          if (chat != null) {
            folderFromChat(chat)?.let { result.add(it) }
          }
        }
        // Saved Messages may not be in the main list yet; make sure it exists.
        val myId = meUserId
        if (myId != 0L && result.none { it.kind == TelegramFolderKind.SAVED }) {
          try {
            val savedChat = current.send(TdApi.CreatePrivateChat(myId, true))
            chatCache[savedChat.id] = savedChat
            folderFromChat(savedChat)?.let { result.add(it) }
          } catch (e: Exception) {
            Log.w(TAG, "CreatePrivateChat(Saved Messages) failed", e)
          }
        }
        result.sortWith(
          compareByDescending<TelegramFolder> { it.isPinned }
            .thenByDescending { it.order }
            .thenBy { it.title.lowercase() },
        )
        _folders.value = result
      } catch (e: Exception) {
        Log.w(TAG, "loadFolders failed", e)
        _error.value = humanizeError(e)
      } finally {
        _foldersLoading.value = false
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
    val positions = chat.positions
    if (positions != null) {
      for (position in positions) {
        if (position != null && position.list is TdApi.ChatListMain) {
          order = position.order
          pinned = position.isPinned
        }
      }
    }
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
    )
  }

  // ---------------------------------------------------------------- videos

  suspend fun loadVideoPage(
    chatId: Long,
    query: String,
    cursor: TelegramVideoCursor,
  ): TelegramVideoPage {
    val current = client ?: throw IllegalStateException("Telegram login nahi hai")
    var videoFrom = cursor.videoFromMessageId
    var documentFrom = cursor.documentFromMessageId
    var videoDone = cursor.videoDone
    var documentDone = cursor.documentDone
    val byMessageId = LinkedHashMap<Long, TelegramVideoItem>()

    if (!videoDone) {
      val found = current.send(
        TdApi.SearchChatMessages(
          chatId,
          null,
          query,
          null,
          videoFrom,
          0,
          PAGE_LIMIT,
          TdApi.SearchMessagesFilterVideo(),
        ),
      )
      val messages = found.messages
      if (messages != null) {
        for (message in messages) {
          if (message == null) continue
          val item = videoItemFromMessage(message)
          if (item != null) byMessageId[item.messageId] = item
        }
      }
      videoFrom = found.nextFromMessageId
      if (videoFrom == 0L || messages == null || messages.isEmpty()) videoDone = true
    }

    if (!documentDone) {
      val found = current.send(
        TdApi.SearchChatMessages(
          chatId,
          null,
          query,
          null,
          documentFrom,
          0,
          PAGE_LIMIT,
          TdApi.SearchMessagesFilterDocument(),
        ),
      )
      val messages = found.messages
      if (messages != null) {
        for (message in messages) {
          if (message == null) continue
          val item = videoItemFromMessage(message)
          if (item != null && !byMessageId.containsKey(item.messageId)) {
            byMessageId[item.messageId] = item
          }
        }
      }
      documentFrom = found.nextFromMessageId
      if (documentFrom == 0L || messages == null || messages.isEmpty()) documentDone = true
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
        videoDone = videoDone,
        documentDone = documentDone,
      ),
    )
  }

  suspend fun getVideoItem(chatId: Long, messageId: Long): TelegramVideoItem? {
    val current = client ?: return null
    val message = current.send(TdApi.GetMessage(chatId, messageId))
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
      is TdApi.MessageDocument -> {
        val document = content.document ?: return null
        val file = document.document ?: return null
        val mime = document.mimeType ?: ""
        val fileName = document.fileName?.takeIf { it.isNotBlank() } ?: "video_${message.id}"
        if (!isVideoDocument(mime, fileName)) return null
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
      else -> "video/mp4"
    }
  }

  // ---------------------------------------------------------------- files / streaming

  fun requestThumbnail(fileId: Int) {
    val current = client ?: return
    if (!thumbnailRequests.add(fileId)) return
    scope.launch {
      try {
        val file = current.send(TdApi.DownloadFile(fileId, 1, 0L, 0L, false))
        _fileStates.value = _fileStates.value + (file.id to file)
      } catch (e: Exception) {
        thumbnailRequests.remove(fileId)
        Log.w(TAG, "thumbnail download failed for $fileId", e)
      }
    }
  }

  suspend fun getFileState(fileId: Int): TdApi.File? {
    val current = client ?: return null
    return try {
      val file = current.send(TdApi.GetFile(fileId))
      _fileStates.value = _fileStates.value + (file.id to file)
      file
    } catch (e: Exception) {
      Log.w(TAG, "GetFile failed for $fileId", e)
      null
    }
  }

  /**
   * Makes sure TDLib is downloading [fileId] covering [offset] towards the
   * end of the file. TDLib keeps a single download window per file, so a
   * seek outside the current window restarts the download at the new offset.
   */
  suspend fun ensureDownloadWindow(fileId: Int, offset: Long): TdApi.File? {
    val current = client ?: return null
    val mutex = fileMutexes.computeIfAbsent(fileId) { Mutex() }
    return mutex.withLock {
      val file = getFileState(fileId) ?: return@withLock null
      val local = file.local
      if (local != null && local.isDownloadingCompleted) return@withLock file
      val downloadOffset = local?.downloadOffset ?: 0L
      val prefix = local?.downloadedPrefixSize ?: 0L
      val active = local?.isDownloadingActive == true
      val coversOffset = offset >= downloadOffset && offset < downloadOffset + prefix
      if (active && offset >= downloadOffset &&
        offset <= downloadOffset + prefix + SEEK_SLACK_BYTES
      ) {
        // Already downloading from at or before the requested offset to EOF,
        // and the offset is close enough that the window will reach it soon.
        return@withLock file
      }
      if (!active && coversOffset) {
        // Bytes are on disk but download stopped (e.g. app restart): resume
        // from the end of the downloaded prefix so playback can continue.
        val resumeFrom = downloadOffset + prefix
        return@withLock startDownload(current, fileId, resumeFrom)
      }
      startDownload(current, fileId, offset)
    }
  }

  private suspend fun startDownload(
    current: TdClient,
    fileId: Int,
    offset: Long,
  ): TdApi.File? {
    return try {
      val file = current.send(TdApi.DownloadFile(fileId, 32, offset, 0L, false))
      _fileStates.value = _fileStates.value + (file.id to file)
      file
    } catch (e: Exception) {
      Log.w(TAG, "DownloadFile failed for $fileId at $offset", e)
      null
    }
  }

  /**
   * Waits until at least [minBytes] are readable from [offset] (or the file
   * is complete / timeout). Returns the latest file state, or null.
   */
  suspend fun waitForBytes(
    fileId: Int,
    offset: Long,
    minBytes: Long,
    timeoutMs: Long,
  ): TdApi.File? {
    val deadline = System.currentTimeMillis() + timeoutMs
    var latest = ensureDownloadWindow(fileId, offset)
    while (true) {
      val file = latest
      if (file != null) {
        val local = file.local
        if (local != null) {
          if (local.isDownloadingCompleted) return file
          val availableEnd = local.downloadOffset + local.downloadedPrefixSize
          if (offset >= local.downloadOffset && availableEnd >= offset + minBytes) {
            return file
          }
          if (offset < local.downloadOffset ||
            (!local.isDownloadingActive && availableEnd < offset + minBytes)
          ) {
            latest = ensureDownloadWindow(fileId, offset)
          }
        }
      }
      if (System.currentTimeMillis() >= deadline) return latest
      delay(120)
      latest = getFileState(fileId) ?: latest
    }
  }

  suspend fun awaitReady(timeoutMs: Long): Boolean {
    if (_authState.value == TelegramAuthState.Ready) return true
    val result = withTimeoutOrNull(timeoutMs) {
      while (_authState.value != TelegramAuthState.Ready) {
        delay(200)
      }
      true
    }
    return result == true
  }

  // ---------------------------------------------------------------- cache / download

  fun refreshCacheSize() {
    val current = client ?: return
    scope.launch {
      try {
        val stats = current.send(TdApi.GetStorageStatistics(0))
        _cacheSizeBytes.value = stats.size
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
        _cacheSizeBytes.value = stats.size
        refreshCacheSize()
      } catch (e: Exception) {
        _error.value = humanizeError(e)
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
    val current = client ?: throw IllegalStateException("Telegram login nahi hai")
    val mutex = fileMutexes.computeIfAbsent(item.fileId) { Mutex() }
    // Only the download start is serialized with streaming; the long poll
    // below must not hold the file mutex or playback of the same file blocks.
    mutex.withLock {
      val file = getFileState(item.fileId)
      val local = file?.local
      if (local == null || !local.isDownloadingCompleted) {
        val started = current.send(TdApi.DownloadFile(item.fileId, 16, 0L, 0L, false))
        _fileStates.value = _fileStates.value + (started.id to started)
      }
    }
    var attempts = 0
    while (true) {
      val state = getFileState(item.fileId)
      val stateLocal = state?.local
      if (stateLocal != null && stateLocal.isDownloadingCompleted) {
        break
      }
      attempts++
      if (attempts > 3600) {
        throw IllegalStateException("Download timeout")
      }
      delay(500)
    }
    val completed = getFileState(item.fileId)
    val localPath = completed?.local?.path
    if (localPath.isNullOrBlank()) {
      throw IllegalStateException("Downloaded file path nahi mila")
    }

    val source = File(localPath)
    if (!source.exists()) {
      throw IllegalStateException("Downloaded file missing hai")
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
        ?: throw IllegalStateException("Downloads me file create nahi hui")
      val output = resolver.openOutputStream(uri)
        ?: throw IllegalStateException("Downloads file open nahi hui")
      output.use { out ->
        source.inputStream().use { input -> input.copyTo(out) }
      }
      "Downloads/$safeName"
    } else {
      val dir = File(
        context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
        "Telegram",
      )
      if (!dir.exists()) dir.mkdirs()
      val dest = File(dir, safeName)
      source.inputStream().use { input ->
        dest.outputStream().use { out -> input.copyTo(out) }
      }
      dest.absolutePath
    }
  }

  private val VIDEO_EXTENSIONS = setOf(
    "mp4", "mkv", "webm", "avi", "mov", "m4v", "ts", "flv", "wmv", "3gp", "mpg", "mpeg",
  )
}
