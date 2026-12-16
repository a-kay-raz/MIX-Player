package xyz.mpv.rex.database.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity
data class RecentlyPlayedEntity(
  @PrimaryKey(autoGenerate = true) val id: Int = 0,
  val filePath: String,
  val fileName: String,
  val videoTitle: String? = null,
  val duration: Long = 0,
  val fileSize: Long = 0,
  val width: Int = 0,
  val height: Int = 0,
  val timestamp: Long,
  val launchSource: String? = null,
  val playlistId: Int? = null,
  val isAudio: Boolean = false,
  val artist: String = "",
  val album: String = "",
  /** Poster/thumbnail for history: http(s) URL, or tgthumb://<chatId>/<messageId>. */
  val posterUrl: String? = null,
  /** Playback-state key (telegram_<chat>_<msg> / stream_<type>_<id>) for resume lookup. */
  val playbackKey: String? = null,
)
