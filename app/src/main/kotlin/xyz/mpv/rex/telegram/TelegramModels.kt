package xyz.mpv.rex.telegram

/** Authorization state shown by the Telegram tab. */
sealed interface TelegramAuthState {
  data object NoCredentials : TelegramAuthState
  data object Connecting : TelegramAuthState
  data object WaitPhone : TelegramAuthState
  data class WaitCode(
    val phoneNumber: String,
    /** True when TDLib says another code type can be re-sent (next_type). */
    val canResend: Boolean = false,
    /** Server timeout before the code can be re-sent, in seconds. */
    val resendTimeoutSec: Int = 0,
  ) : TelegramAuthState
  data class WaitPassword(val hint: String) : TelegramAuthState
  data object Ready : TelegramAuthState
  data object LoggingOut : TelegramAuthState
  data object Closed : TelegramAuthState
  data class Unsupported(
    val message: String,
    /** True when SetAuthenticationPhoneNumber is accepted from this state. */
    val canChangeNumber: Boolean = false,
  ) : TelegramAuthState
}

enum class TelegramFolderKind {
  CHANNEL,
  GROUP,
  SAVED,
}

/** A Telegram channel/group presented as a folder. */
data class TelegramFolder(
  val chatId: Long,
  val title: String,
  val kind: TelegramFolderKind,
  val photoFileId: Int?,
  val minithumbnail: ByteArray?,
  val order: Long,
  val isPinned: Boolean,
  /** True only when the chat is in the archive list and not in the main list. */
  val isArchived: Boolean = false,
  val isMuted: Boolean = false,
) {
  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is TelegramFolder) return false
    return chatId == other.chatId &&
      title == other.title &&
      kind == other.kind &&
      photoFileId == other.photoFileId &&
      order == other.order &&
      isPinned == other.isPinned &&
      isArchived == other.isArchived &&
      isMuted == other.isMuted
  }

  override fun hashCode(): Int {
    var result = chatId.hashCode()
    result = 31 * result + title.hashCode()
    result = 31 * result + kind.hashCode()
    result = 31 * result + (photoFileId ?: 0)
    result = 31 * result + order.hashCode()
    result = 31 * result + isPinned.hashCode()
    result = 31 * result + isArchived.hashCode()
    result = 31 * result + isMuted.hashCode()
    return result
  }
}

/** A single playable video (or, with the audio filter on, audio) message. */
data class TelegramVideoItem(
  val chatId: Long,
  val messageId: Long,
  val fileId: Int,
  val title: String,
  val fileName: String,
  val caption: String,
  val durationSec: Int,
  val sizeBytes: Long,
  val dateSec: Int,
  val mimeType: String,
  val width: Int,
  val height: Int,
  val thumbnailFileId: Int?,
  val minithumbnail: ByteArray?,
  val isAudio: Boolean = false,
  /** Owning chat title; filled in Library mode, empty inside a folder. */
  val chatTitle: String = "",
) {
  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is TelegramVideoItem) return false
    return chatId == other.chatId &&
      messageId == other.messageId &&
      fileId == other.fileId &&
      title == other.title &&
      sizeBytes == other.sizeBytes &&
      dateSec == other.dateSec &&
      isAudio == other.isAudio
  }

  override fun hashCode(): Int {
    var result = chatId.hashCode()
    result = 31 * result + messageId.hashCode()
    result = 31 * result + fileId
    result = 31 * result + title.hashCode()
    result = 31 * result + sizeBytes.hashCode()
    result = 31 * result + dateSec
    result = 31 * result + isAudio.hashCode()
    return result
  }
}

/** Pagination cursor for the parallel message searches (video + document + audio). */
data class TelegramVideoCursor(
  val videoFromMessageId: Long = 0L,
  val documentFromMessageId: Long = 0L,
  val audioFromMessageId: Long = 0L,
  val videoDone: Boolean = false,
  val documentDone: Boolean = false,
  val audioDone: Boolean = false,
) {
  val exhausted: Boolean
    get() = videoDone && documentDone && audioDone
}

/**
 * Pagination cursor for Library mode: one global SearchMessages stream per
 * filter, each paged by TDLib's opaque nextOffset string (empty = no more).
 */
data class TelegramLibraryCursor(
  val videoOffset: String = "",
  val documentOffset: String = "",
  val audioOffset: String = "",
  val videoDone: Boolean = false,
  val documentDone: Boolean = false,
  val audioDone: Boolean = false,
) {
  val exhausted: Boolean
    get() = videoDone && documentDone && audioDone
}

data class TelegramLibraryPage(
  val items: List<TelegramVideoItem>,
  val nextCursor: TelegramLibraryCursor,
)

data class TelegramVideoPage(
  val items: List<TelegramVideoItem>,
  val nextCursor: TelegramVideoCursor,
)
