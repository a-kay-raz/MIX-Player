package xyz.mpv.rex.telegram

/** Authorization state shown by the Telegram tab. */
sealed interface TelegramAuthState {
  data object NoCredentials : TelegramAuthState
  data object Connecting : TelegramAuthState
  data object WaitPhone : TelegramAuthState
  data class WaitCode(val phoneNumber: String) : TelegramAuthState
  data class WaitPassword(val hint: String) : TelegramAuthState
  data object Ready : TelegramAuthState
  data object LoggingOut : TelegramAuthState
  data object Closed : TelegramAuthState
  data class Unsupported(val message: String) : TelegramAuthState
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
) {
  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is TelegramFolder) return false
    return chatId == other.chatId &&
      title == other.title &&
      kind == other.kind &&
      photoFileId == other.photoFileId &&
      order == other.order &&
      isPinned == other.isPinned
  }

  override fun hashCode(): Int {
    var result = chatId.hashCode()
    result = 31 * result + title.hashCode()
    result = 31 * result + kind.hashCode()
    result = 31 * result + (photoFileId ?: 0)
    result = 31 * result + order.hashCode()
    result = 31 * result + isPinned.hashCode()
    return result
  }
}

/** A single playable video message inside a folder. */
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
) {
  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other !is TelegramVideoItem) return false
    return chatId == other.chatId &&
      messageId == other.messageId &&
      fileId == other.fileId &&
      title == other.title &&
      sizeBytes == other.sizeBytes &&
      dateSec == other.dateSec
  }

  override fun hashCode(): Int {
    var result = chatId.hashCode()
    result = 31 * result + messageId.hashCode()
    result = 31 * result + fileId
    result = 31 * result + title.hashCode()
    result = 31 * result + sizeBytes.hashCode()
    result = 31 * result + dateSec
    return result
  }
}

/** Pagination cursor for the two parallel message searches (video + document). */
data class TelegramVideoCursor(
  val videoFromMessageId: Long = 0L,
  val documentFromMessageId: Long = 0L,
  val videoDone: Boolean = false,
  val documentDone: Boolean = false,
) {
  val exhausted: Boolean
    get() = videoDone && documentDone
}

data class TelegramVideoPage(
  val items: List<TelegramVideoItem>,
  val nextCursor: TelegramVideoCursor,
)

enum class TelegramVideoSort {
  NEWEST,
  OLDEST,
  NAME,
  SIZE,
}
