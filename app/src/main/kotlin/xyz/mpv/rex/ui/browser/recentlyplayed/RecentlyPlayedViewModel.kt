package xyz.mpv.rex.ui.browser.recentlyplayed

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import xyz.mpv.rex.database.MpvExDatabase
import xyz.mpv.rex.database.entities.RecentlyPlayedEntity
import xyz.mpv.rex.database.repository.PlaylistRepository
import xyz.mpv.rex.database.repository.VideoMetadataCacheRepository
import xyz.mpv.rex.domain.media.model.Video
import xyz.mpv.rex.domain.recentlyplayed.repository.RecentlyPlayedRepository
import xyz.mpv.rex.stream.StreamLibraryStore
import xyz.mpv.rex.telegram.TelegramPlayback
import xyz.mpv.rex.ui.browser.base.BaseBrowserViewModel
import xyz.mpv.rex.utils.media.MediaFormatter
import xyz.mpv.rex.utils.media.PlaybackStateIndex
import xyz.mpv.rex.utils.permission.PermissionUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File

class RecentlyPlayedViewModel(application: Application) : 
  BaseBrowserViewModel<RecentlyPlayedItem>(application), KoinComponent {
  
  private val recentlyPlayedRepository by inject<RecentlyPlayedRepository>()
  private val playlistRepository by inject<PlaylistRepository>()

  val recentItems: StateFlow<List<RecentlyPlayedItem>> = items

  // Keep for backward compatibility
  private val _recentVideos = MutableStateFlow<List<Video>>(emptyList())
  val recentVideos: StateFlow<List<Video>> = _recentVideos.asStateFlow()

  init {
    loadData()
    
    // Observe changes and update automatically
    viewModelScope.launch {
      val db = org.koin.core.context.GlobalContext.get().get<MpvExDatabase>()
      combine(
        db.recentlyPlayedDao().observeRecentlyPlayed(),
        db.recentlyPlayedDao().observeRecentlyPlayedPlaylists()
      ) { _, _ ->
        // Trigger reload when either database or playlists change
        loadData()
      }.collectLatest { }
    }
  }

  override fun loadData() {
    viewModelScope.launch {
      _isLoading.value = true
      try {
        val entities = recentlyPlayedRepository.getRecentlyPlayed(limit = 50)
        val playbackStates = playbackStateRepository.getAllPlaybackStates()
        val playbackIndex = PlaybackStateIndex.of(playbackStates)
        
        val db = org.koin.core.context.GlobalContext.get().get<MpvExDatabase>()
        val playlistInfos = db.recentlyPlayedDao().getRecentlyPlayedPlaylists(limit = 20)
        
        val appearancePreferences by inject<xyz.mpv.rex.preferences.AppearancePreferences>()
        val browserPreferences by inject<xyz.mpv.rex.preferences.BrowserPreferences>()
        val advancedPreferences by inject<xyz.mpv.rex.preferences.AdvancedPreferences>()
        val watchedThreshold = browserPreferences.watchedThreshold.get()
        val autoRemoveDeleted = advancedPreferences.autoRemoveDeletedFromHistory.get()

        // Old StreaM entries saved only the stream URL; their poster/title/
        // identity still live in Continue Watching, matched by that URL.
        StreamLibraryStore.ensureLoaded(getApplication())
        val continueItems = StreamLibraryStore.continueWatching.value
        // Exact URL first; history stores Uri.toString(), which can
        // re-encode the URL Continue Watching kept verbatim, so also index
        // by the normalized form and by title as fallbacks.
        val continueByUrl = continueItems
          .mapNotNull { item -> item.streamUrl?.let { it to item } }
          .toMap()
        val continueByNormalizedUrl = continueItems
          .mapNotNull { item ->
            item.streamUrl?.let { normalizeUrl(it) to item }
          }
          .toMap()
        // An empty normalized title must never match: unrelated entries
        // whose names strip to "" would otherwise adopt each other's
        // StreaM identity/poster.
        val continueByTitle = continueItems
          .groupBy { normalizeTitle(it.title) }
          .filterKeys { it.isNotEmpty() }
        val libraryByTitle = StreamLibraryStore.library.value
          .groupBy { normalizeTitle(it.name) }
          .filterKeys { it.isNotEmpty() }

        val deadPaths = mutableListOf<String>()
        val videoItems = entities.mapNotNull { entity ->
          try {
            val path = entity.filePath
            val isValidMedia = xyz.mpv.rex.utils.history.RecentlyPlayedOps.isNonFileUri(path) || 
                               xyz.mpv.rex.utils.history.RecentlyPlayedOps.fileExists(path)
            if (autoRemoveDeleted && !isValidMedia) {
              deadPaths.add(path)
              return@mapNotNull null
            }

            // Resolve poster/title/resume identity, backfilling old entries
            // (Telegram from its tg:// path, StreaM from Continue Watching).
            val tgParsed = TelegramPlayback.parseStablePath(entity.filePath)
            // Very old Telegram entries stored the loopback stream URL
            // instead of the stable tg:// path; its tail still carries
            // chat/message ids.
            val tgLoopbackIdentity = if (tgParsed == null) {
              TelegramPlayback.identityFromUri(Uri.parse(entity.filePath))
            } else {
              null
            }
            // StreaM backfill is for stream (http) history entries only.
            // A local file that merely shares a title with a StreaM item
            // must never adopt its identity/poster/resume key.
            val isHttpEntry = entity.filePath.startsWith("http://", ignoreCase = true) ||
              entity.filePath.startsWith("https://", ignoreCase = true)
            val cwItem = if (!isHttpEntry) {
              null
            } else {
              continueByUrl[entity.filePath]
                ?: continueByNormalizedUrl[normalizeUrl(entity.filePath)]
                ?: listOfNotNull(entity.videoTitle, entity.fileName)
                  .firstNotNullOfOrNull { name ->
                    normalizeTitle(name).takeIf { it.isNotEmpty() }
                      ?.let { continueByTitle[it]?.singleOrNull() }
                  }
            }
            val libraryItem = if (cwItem == null && isHttpEntry) {
              listOfNotNull(entity.videoTitle, entity.fileName)
                .firstNotNullOfOrNull { name ->
                  normalizeTitle(name).takeIf { it.isNotEmpty() }
                    ?.let { libraryByTitle[it]?.singleOrNull() }
                }
            } else {
              null
            }
            val posterUrl = entity.posterUrl
              ?: tgParsed?.let { "tgthumb://${it.chatId}/${it.messageId}" }
              ?: tgLoopbackIdentity?.let { identity ->
                val parts = identity.removePrefix("telegram_").split("_")
                if (parts.size == 2) "tgthumb://${parts[0]}/${parts[1]}" else null
              }
              ?: cwItem?.background ?: cwItem?.poster
              ?: libraryItem?.background ?: libraryItem?.poster
            val playbackKey = entity.playbackKey
              ?: tgParsed?.let { "telegram_${it.chatId}_${it.messageId}" }
              ?: tgLoopbackIdentity
              ?: cwItem?.identity
              ?: libraryItem?.let {
                xyz.mpv.rex.stream.streamIdentity(it.type, it.id)
              }
            val cleanTitle = entity.videoTitle?.takeIf { it.isNotBlank() } ?: cwItem?.title
            if (posterUrl != entity.posterUrl || playbackKey != entity.playbackKey ||
              cleanTitle != entity.videoTitle
            ) {
              viewModelScope.launch {
                runCatching {
                  recentlyPlayedRepository.updateHistoryMeta(
                    entity.filePath, posterUrl, playbackKey, cleanTitle,
                  )
                }
              }
            }

            var video = createVideoFromEntity(
              entity, autoRemoveDeleted, posterUrl, playbackKey, cleanTitle,
            )
            if (video != null) {
              // Resume state is keyed by the stable identity for Telegram/
              // StreaM; local files resolve by upstream's size+duration
              // content fingerprint, then legacy path/name keys.
              val state = playbackIndex.forKey(playbackKey)
                ?: playbackIndex.forVideo(video)

              var progress: Float? = null
              var isWatched = false
              var resumePositionSec = 0
              var durationSec = (video.duration / 1000).toInt()

              if (state != null) {
                if (state.savedOrientation != null) {
                  video = video.copy(savedOrientation = state.savedOrientation)
                }

                if (state.hasBeenWatched) {
                  isWatched = true
                }

                if (durationSec <= 0 && state.lastPosition > 0 && state.timeRemaining > 0) {
                  durationSec = state.lastPosition + state.timeRemaining
                  video = video.copy(
                    duration = durationSec * 1000L,
                    durationFormatted = MediaFormatter.formatDuration(durationSec * 1000L),
                  )
                }

                val watched = when {
                  state.lastPosition > 0 -> state.lastPosition.toLong()
                  durationSec > 0 && state.timeRemaining > 0 ->
                    (durationSec - state.timeRemaining).toLong().coerceAtLeast(0L)
                  else -> 0L
                }
                // Finished only when nothing (or almost nothing) is left.
                // hasBeenWatched alone must not hide resume: it is also set
                // at the watched threshold with minutes still remaining.
                val finished = state.timeRemaining <= 0 &&
                  (state.hasBeenWatched || watched <= 3L ||
                    (durationSec > 0 && watched >= durationSec - 1L))
                isWatched = finished && state.hasBeenWatched

                if (watched > 3L && !finished) {
                  // No minimum-progress gate: 47s into a 2h movie is under
                  // 1% but is still a real resume position.
                  resumePositionSec = watched.toInt()
                  if (durationSec > 0) {
                    val progressValue =
                      (watched.toFloat() / durationSec.toFloat()).coerceIn(0f, 1f)
                    if (state.timeRemaining > 0 &&
                      progressValue >= (watchedThreshold / 100f)
                    ) {
                      isWatched = true
                    }
                    progress = progressValue.coerceAtLeast(0.01f)
                  }
                }
              }

              RecentlyPlayedItem.VideoItem(
                video = video,
                timestamp = entity.timestamp,
                progress = progress,
                isWatched = isWatched,
                resumePositionSec = resumePositionSec,
                durationSec = durationSec
              )
            } else null
          } catch (e: Exception) { null }
        }
        
        // Clean up dead file records from database if auto-remove is enabled
        if (autoRemoveDeleted && deadPaths.isNotEmpty()) {
          deadPaths.forEach { path ->
            recentlyPlayedRepository.deleteByFilePath(path)
          }
        }
        
        val deadPlaylistIds = mutableListOf<Int>()
        val playlistItems = playlistInfos.mapNotNull { info ->
          val playlist = playlistRepository.getPlaylistById(info.playlistId)
          if (playlist != null) {
            val count = playlistRepository.getPlaylistItemCount(playlist.id)
            val thumbnailPath = playlistRepository.getEffectiveThumbnailPath(playlist.id)
            RecentlyPlayedItem.PlaylistItem(
              playlist = playlist,
              videoCount = count, 
              mostRecentVideoPath = thumbnailPath ?: "",
              timestamp = info.timestamp
            )
          } else {
            if (autoRemoveDeleted) {
              deadPlaylistIds.add(info.playlistId)
            }
            null
          }
        }

        // Clean up dead playlist records from database if auto-remove is enabled
        if (autoRemoveDeleted && deadPlaylistIds.isNotEmpty()) {
          deadPlaylistIds.forEach { id ->
            recentlyPlayedRepository.deleteByPlaylistId(id)
          }
        }
        
        val allItems = (videoItems + playlistItems).sortedByDescending { it.timestamp }
        _items.value = allItems
        _recentVideos.value = videoItems.map { it.video }
      } catch (e: Exception) {
        Log.e("RecentlyPlayedViewModel", "Error loading recent items", e)
      } finally {
        _isLoading.value = false
      }
    }
  }

  override fun refresh(silent: Boolean) {
    loadData()
  }

  private fun createVideoFromEntity(
    entity: RecentlyPlayedEntity?,
    autoRemoveDeleted: Boolean = true,
    posterUrl: String? = null,
    playbackKey: String? = null,
    cleanTitle: String? = null,
  ): Video? {
    if (entity == null) return null
    val filePath = entity.filePath
    if (autoRemoveDeleted &&
        !xyz.mpv.rex.utils.history.RecentlyPlayedOps.isNonFileUri(filePath) && 
        !xyz.mpv.rex.utils.history.RecentlyPlayedOps.fileExists(filePath)) {
      return null
    }
    val file = File(filePath)
    
    val videoTitle = cleanTitle ?: entity.videoTitle?.takeIf { it.isNotBlank() }
      ?: file.nameWithoutExtension
    // Telegram/StreaM cards show the clean title, never the raw file name/URL.
    val displayName = if (posterUrl != null || playbackKey != null) {
      videoTitle
    } else if (entity.fileName.isNotBlank()) {
      entity.fileName
    } else {
      file.name
    }
    
    val duration = if (entity.duration > 0) entity.duration else 0L
    val size = if (entity.fileSize > 0) entity.fileSize else file.length()
    val dateModified = file.lastModified() / 1000
    val dateAdded = dateModified
    val bucketId = file.parent ?: ""
    val bucketDisplayName = File(bucketId).name

    // Reliable isAudio check: video extensions and video dimensions are never audio
    val isAudio = when {
      xyz.mpv.rex.utils.storage.FileTypeUtils.isAudioFile(file) -> true
      xyz.mpv.rex.utils.storage.FileTypeUtils.isVideoFile(file) -> false
      entity.width > 0 && entity.height > 0 -> false
      else -> entity.isAudio
    }

    return Video(
      id = filePath.hashCode().toLong(),
      title = videoTitle,
      displayName = displayName,
      path = filePath,
      uri = if (filePath.startsWith("/") || filePath.startsWith("file://")) {
        val path = if (filePath.startsWith("file://")) filePath.removePrefix("file://") else filePath
        Uri.fromFile(File(path))
      } else {
        Uri.parse(filePath)
      },
      duration = duration,
      durationFormatted = MediaFormatter.formatDuration(duration),
      size = size,
      sizeFormatted = MediaFormatter.formatFileSize(size),
      dateModified = dateModified,
      dateAdded = dateAdded,
      mimeType = if (isAudio) "audio/*" else "video/*",
      bucketId = bucketId,
      bucketDisplayName = bucketDisplayName,
      width = if (isAudio) 0 else entity.width,
      height = if (isAudio) 0 else entity.height,
      fps = 0f, 
      resolution = if (isAudio) "" else MediaFormatter.formatResolution(entity.width, entity.height),
      isAudio = isAudio,
      artist = entity.artist,
      album = entity.album,
      posterUrl = posterUrl,
      playbackKey = playbackKey,
    )
    }

  suspend fun deleteRecentItems(
    itemsToDelete: List<RecentlyPlayedItem>,
    deleteFiles: Boolean = false,
  ): Pair<Int, Int> {
    return try {
      val videoItems = itemsToDelete.filterIsInstance<RecentlyPlayedItem.VideoItem>()
      val playlistItems = itemsToDelete.filterIsInstance<RecentlyPlayedItem.PlaylistItem>()
      val videoPaths = videoItems.map { it.video.path }.toSet()
      val playlistIds = playlistItems.map { it.playlist.id }.toSet()
      
      // Optimistically remove from UI state immediately
      _items.value = _items.value.filterNot { item ->
        when (item) {
          is RecentlyPlayedItem.VideoItem -> item.video.path in videoPaths
          is RecentlyPlayedItem.PlaylistItem -> item.playlist.id in playlistIds
        }
      }

      var deletedCount = 0
      var failedCount = 0

      if (deleteFiles && videoItems.isNotEmpty()) {
        val (deletedStorage, failedStorage) = deleteVideos(videoItems.map { it.video })
        deletedCount += deletedStorage
        failedCount += failedStorage
      }

      if (videoPaths.isNotEmpty()) {
        videoPaths.forEach { path ->
          recentlyPlayedRepository.deleteByFilePath(path)
          if (!deleteFiles) {
            deletedCount++
          }
        }
      }
      if (playlistIds.isNotEmpty()) {
        playlistIds.forEach { id ->
          recentlyPlayedRepository.deleteByPlaylistId(id)
          deletedCount++
        }
      }
      
      loadData()
      Pair(deletedCount, failedCount)
    } catch (e: Exception) {
      Log.e("RecentlyPlayedViewModel", "Error deleting items from history", e)
      Pair(0, itemsToDelete.size)
    }
  }

  /** Uri round-trip form, so verbatim and re-encoded URLs compare equal. */
  private fun normalizeUrl(url: String): String =
    runCatching { Uri.parse(url).toString() }.getOrDefault(url)

  private fun normalizeTitle(name: String): String =
    name.substringBeforeLast('.', name)
      .lowercase()
      .replace(Regex("[^a-z0-9]+"), " ")
      .trim()

  companion object {
    fun factory(application: Application): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        RecentlyPlayedViewModel(application)
      }
    }
  }
}
