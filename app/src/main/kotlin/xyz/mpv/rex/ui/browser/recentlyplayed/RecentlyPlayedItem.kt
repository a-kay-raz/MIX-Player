package xyz.mpv.rex.ui.browser.recentlyplayed

import xyz.mpv.rex.database.entities.PlaylistEntity
import xyz.mpv.rex.domain.media.model.Video

sealed class RecentlyPlayedItem {
  abstract val timestamp: Long

  data class VideoItem(
    val video: Video,
    override val timestamp: Long,
    val progress: Float? = null,
    val isWatched: Boolean = false,
    /** Resume position in seconds, 0 when not started/finished. */
    val resumePositionSec: Int = 0,
    val durationSec: Int = 0,
  ) : RecentlyPlayedItem()

  data class PlaylistItem(
    val playlist: PlaylistEntity,
    val videoCount: Int,
    val mostRecentVideoPath: String,
    override val timestamp: Long,
  ) : RecentlyPlayedItem()
}
