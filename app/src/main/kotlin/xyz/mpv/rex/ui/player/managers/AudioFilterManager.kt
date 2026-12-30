package xyz.mpv.rex.ui.player.managers

import android.util.Log
import `is`.xyz.mpv.MPVLib
import xyz.mpv.rex.preferences.AudioChannels
import xyz.mpv.rex.preferences.EqPreset
import xyz.mpv.rex.ui.player.MPVLifecycleLock

/**
 * Canonical mpv labeled audio filter identifiers and specs.
 *
 * All app-managed audio filters MUST use labeled `af pre` / `af add` / `af remove` commands
 * instead of overwriting the global `af` property directly, so Volume Normalization,
 * Reverse Stereo, Skip Silence, and any user `mpv.conf` filters coexist cleanly.
 */
object AudioFilterLabels {
  const val SKIP_SILENCE = "@mpvex_skipsilence"
  const val SKIP_SILENCE_NAME = "mpvex_skipsilence"
  const val DYNAUDNORM = "@mpvex_dynaudnorm"
  const val REVERSE_STEREO = "@mpvex_reverse_stereo"
  const val NIGHT_MODE = "@mpvex_night_mode"
  const val DIALOGUE_BOOST = "@mpvex_dialogue_boost"
  const val EQ_PRESET = "@mpvex_eq_preset"
  const val LIMITER = "@mpvex_limiter"

  /**
   * FFmpeg `astats` configured for peak-level-only overall measurement (`update_minmax` fast path).
   * Unlike `silencedetect`, `astats` emits per-frame dB statelessly and survives `mp_filter_reset`
   * triggered by libmpv speed-sync's software AO queue trim on speed transitions.
   */
  const val SKIP_SILENCE_FILTER_SPEC =
    "$SKIP_SILENCE:lavfi=[astats=metadata=1:reset=1:measure_perchannel=none:measure_overall=Peak_level]"

  const val SKIP_SILENCE_METADATA_PROPERTY =
    "af-metadata/$SKIP_SILENCE_NAME/lavfi.astats.Overall.Peak_level"

  const val DYNAUDNORM_FILTER_SPEC = "$DYNAUDNORM:dynaudnorm"
  const val REVERSE_STEREO_FILTER_SPEC = "$REVERSE_STEREO:pan=[stereo|c0=c1|c1=c0]"

  // Night mode compressor: threshold 0.089 = -21 dB, 6:1, makeup 1.8
  // (+5 dB) so dialogue below the threshold gets louder while loud
  // peaks are tamed (0 dBFS in lands near -12 dB out, no clipping).
  // Sits before dynaudnorm so tamed peaks are not boosted back up.
  const val NIGHT_MODE_FILTER_SPEC =
    "$NIGHT_MODE:acompressor=threshold=0.089:ratio=6:attack=10:release=300:makeup=1.8:knee=2"

  // Dialogue boost: voice band (1.2/3 kHz) up, low rumble down.
  // Peaking EQ keeps every channel layout (mono/stereo/5.1) intact,
  // unlike dialoguenhance which rewrites the layout.
  val DIALOGUE_BOOST_FILTER_SPEC =
    "$DIALOGUE_BOOST:lavfi=[equalizer=f=250:width_type=o:width=1:g=-3," +
      "equalizer=f=1200:width_type=o:width=1.2:g=5," +
      "equalizer=f=3000:width_type=o:width=1:g=4]"

  // Limiter last in the chain: catches peaks from boost/EQ/night/
  // normalization so high volume does not clip. level=false keeps it
  // a pure limiter (no auto-level pumping).
  const val LIMITER_FILTER_SPEC =
    "$LIMITER:alimiter=limit=0.95:attack=5:release=50:level=false"

  fun eqPresetFilterSpec(preset: EqPreset): String? = when (preset) {
    EqPreset.None -> null
    EqPreset.Bass ->
      "$EQ_PRESET:lavfi=[bass=g=7:f=110,equalizer=f=60:width_type=o:width=1:g=3]"
    EqPreset.Dialogue ->
      "$EQ_PRESET:lavfi=[equalizer=f=200:width_type=o:width=1:g=-3," +
        "equalizer=f=1000:width_type=o:width=1.2:g=3.5," +
        "equalizer=f=2800:width_type=o:width=1:g=3]"
    EqPreset.Treble ->
      "$EQ_PRESET:lavfi=[treble=g=6:f=8000,equalizer=f=5000:width_type=o:width=1:g=3]"
  }
}

/**
 * Manages labeled mpv audio filters without clobbering sibling or user-configured filters.
 *
 * Canonical ordering:
 *   1. `@mpvex_skipsilence` (prepended via `af pre` so loudness is measured BEFORE normalization)
 *   2. `@mpvex_dialogue_boost`, `@mpvex_eq_preset` (voice/EQ shaping first)
 *   3. `@mpvex_night_mode` (compressor with makeup gain)
 *   4. `@mpvex_dynaudnorm`
 *   5. `@mpvex_limiter` (peak safety after every gain stage)
 *   6. `@mpvex_reverse_stereo`
 */
class AudioFilterManager(
  private val canAccessMpv: () -> Boolean = {
    MPVLifecycleLock.isNativeInitialized && !MPVLifecycleLock.isTearingDown.value
  },
  private val getPropertyString: (String) -> String? = { MPVLib.getPropertyString(it) },
  private val setPropertyString: (String, String) -> Unit = { prop, value ->
    MPVLib.setPropertyString(prop, value)
  },
  private val executeCommand: (Array<out String>) -> Unit = { cmd ->
    MPVLib.command(*cmd)
  },
) {
  private fun hasFilter(label: String): Boolean {
    val currentAf = runCatching { getPropertyString("af") }.getOrNull() ?: return false
    return currentAf.contains(label)
  }

  /**
   * Prepends or removes the Skip Silence analysis filter.
   * Always uses `af pre` so loudness is measured upstream of `dynaudnorm`.
   */
  fun setSkipSilence(enabled: Boolean) {
    if (!canAccessMpv()) return
    runCatching {
      if (enabled) {
        if (!hasFilter(AudioFilterLabels.SKIP_SILENCE)) {
          executeCommand(arrayOf("af", "pre", AudioFilterLabels.SKIP_SILENCE_FILTER_SPEC))
        }
      } else {
        executeCommand(arrayOf("af", "remove", AudioFilterLabels.SKIP_SILENCE))
      }
    }
  }

  fun removeSkipSilence() {
    setSkipSilence(false)
  }

  private fun setLabeledFilter(label: String, spec: String, enabled: Boolean) {
    if (!canAccessMpv()) return
    runCatching {
      if (enabled) {
        if (!hasFilter(label)) {
          executeCommand(arrayOf("af", "add", spec))
        }
      } else if (hasFilter(label)) {
        executeCommand(arrayOf("af", "remove", label))
      }
    }
  }

  fun setDialogueBoost(enabled: Boolean) {
    setLabeledFilter(
      AudioFilterLabels.DIALOGUE_BOOST,
      AudioFilterLabels.DIALOGUE_BOOST_FILTER_SPEC,
      enabled,
    )
  }

  fun setLimiter(enabled: Boolean) {
    setLabeledFilter(AudioFilterLabels.LIMITER, AudioFilterLabels.LIMITER_FILTER_SPEC, enabled)
  }

  fun setNightMode(enabled: Boolean) {
    if (!canAccessMpv()) return
    runCatching {
      if (enabled) {
        if (!hasFilter(AudioFilterLabels.NIGHT_MODE)) {
          executeCommand(arrayOf("af", "add", AudioFilterLabels.NIGHT_MODE_FILTER_SPEC))
        }
      } else {
        executeCommand(arrayOf("af", "remove", AudioFilterLabels.NIGHT_MODE))
      }
    }
  }

  fun setVolumeNormalization(enabled: Boolean) {
    if (!canAccessMpv()) return
    runCatching {
      if (enabled) {
        if (!hasFilter(AudioFilterLabels.DYNAUDNORM)) {
          executeCommand(arrayOf("af", "add", AudioFilterLabels.DYNAUDNORM_FILTER_SPEC))
        }
      } else {
        executeCommand(arrayOf("af", "remove", AudioFilterLabels.DYNAUDNORM))
      }
    }
  }

  fun setReverseStereo(enabled: Boolean) {
    if (!canAccessMpv()) return
    runCatching {
      if (enabled) {
        if (!hasFilter(AudioFilterLabels.REVERSE_STEREO)) {
          executeCommand(arrayOf("af", "add", AudioFilterLabels.REVERSE_STEREO_FILTER_SPEC))
        }
      } else {
        executeCommand(arrayOf("af", "remove", AudioFilterLabels.REVERSE_STEREO))
      }
    }
  }

  /**
   * Applies an [AudioChannels] mode without overwriting the global `af` property.
   */
  fun setAudioChannels(channels: AudioChannels) {
    if (!canAccessMpv()) return
    runCatching {
      if (channels == AudioChannels.ReverseStereo) {
        setPropertyString(AudioChannels.AutoSafe.property, AudioChannels.AutoSafe.value)
        setReverseStereo(true)
      } else {
        setReverseStereo(false)
        setPropertyString(channels.property, channels.value)
      }
    }
  }

  // Last EQ preset this manager applied; null means unknown (fresh
  // manager, filter may have come from init append or a handoff), so
  // the first sync re-applies it to guarantee the spec matches.
  private var appliedEqPreset: EqPreset? = null

  /**
   * Synchronizes all managed audio filters from current preferences in canonical order.
   * Safe to call on both fresh MPV init and handoff from [xyz.mpv.rex.ui.player.HeadlessPlaybackController].
   *
   * `af add` only appends, so a filter toggled on later would land
   * after the limiter/night stages it must feed into. When the live
   * chain order (or the EQ spec) does not match the desired one, the
   * managed filters are removed and re-added in canonical order;
   * when it already matches, sync is a no-op.
   */
  fun syncFromPreferences(
    volumeNormalization: Boolean,
    audioChannels: AudioChannels,
    skipSilenceEnabled: Boolean,
    nightMode: Boolean = false,
    dialogueBoost: Boolean = false,
    limiter: Boolean = false,
    eqPreset: EqPreset = EqPreset.None,
  ) {
    if (!canAccessMpv()) return
    val desired = buildList {
      if (dialogueBoost) {
        add(AudioFilterLabels.DIALOGUE_BOOST to AudioFilterLabels.DIALOGUE_BOOST_FILTER_SPEC)
      }
      AudioFilterLabels.eqPresetFilterSpec(eqPreset)?.let { spec ->
        add(AudioFilterLabels.EQ_PRESET to spec)
      }
      if (nightMode) {
        add(AudioFilterLabels.NIGHT_MODE to AudioFilterLabels.NIGHT_MODE_FILTER_SPEC)
      }
      if (volumeNormalization) {
        add(AudioFilterLabels.DYNAUDNORM to AudioFilterLabels.DYNAUDNORM_FILTER_SPEC)
      }
      if (limiter) {
        add(AudioFilterLabels.LIMITER to AudioFilterLabels.LIMITER_FILTER_SPEC)
      }
      if (audioChannels == AudioChannels.ReverseStereo) {
        add(AudioFilterLabels.REVERSE_STEREO to AudioFilterLabels.REVERSE_STEREO_FILTER_SPEC)
      }
    }
    runCatching {
      val currentAf = getPropertyString("af").orEmpty()
      val managedLabels = listOf(
        AudioFilterLabels.DIALOGUE_BOOST,
        AudioFilterLabels.EQ_PRESET,
        AudioFilterLabels.NIGHT_MODE,
        AudioFilterLabels.DYNAUDNORM,
        AudioFilterLabels.LIMITER,
        AudioFilterLabels.REVERSE_STEREO,
      )
      val presentInOrder = managedLabels
        .filter { currentAf.contains(it) }
        .sortedBy { currentAf.indexOf(it) }
      val eqSpecStale = eqPreset != EqPreset.None && appliedEqPreset != eqPreset
      if (presentInOrder != desired.map { it.first } || eqSpecStale) {
        presentInOrder.forEach { label ->
          executeCommand(arrayOf("af", "remove", label))
        }
        desired.forEach { (_, spec) ->
          executeCommand(arrayOf("af", "add", spec))
        }
      }
      // Verify the chain actually landed: a user mpv.conf `af=` line
      // replaces the init appends, and a failed `af add` is otherwise
      // silent. Retry anything missing via the af-append property and
      // log the live chain so Dump logs prove what is running.
      val liveAf = getPropertyString("af").orEmpty()
      val missing = desired.filter { (label, _) -> !liveAf.contains(label) }
      missing.forEach { (_, spec) -> setPropertyString("af-append", spec) }
      if (desired.isNotEmpty() || missing.isNotEmpty()) {
        Log.i(
          "AudioFilterManager",
          "af chain desired=${desired.map { it.first }} missing=${missing.map { it.first }} " +
            "live=${getPropertyString("af").orEmpty().take(300)}",
        )
      }
      appliedEqPreset = eqPreset
      // Channel layout property (reverse-stereo pan itself is in the
      // chain above; setAudioChannels would re-append it out of order).
      if (audioChannels == AudioChannels.ReverseStereo) {
        setPropertyString(AudioChannels.AutoSafe.property, AudioChannels.AutoSafe.value)
      } else {
        setPropertyString(audioChannels.property, audioChannels.value)
      }
    }
    // Prepend last (via `af pre`) so `@mpvex_skipsilence` is guaranteed
    // to measure loudness ahead of every gain stage.
    setSkipSilence(skipSilenceEnabled)
  }

  fun clearManagedFilters() {
    if (!canAccessMpv()) return
    removeSkipSilence()
    setDialogueBoost(false)
    setLabeledFilter(AudioFilterLabels.EQ_PRESET, "", false)
    appliedEqPreset = EqPreset.None
    setNightMode(false)
    setVolumeNormalization(false)
    setLimiter(false)
    setReverseStereo(false)
  }
}
