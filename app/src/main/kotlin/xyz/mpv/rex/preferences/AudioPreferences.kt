package xyz.mpv.rex.preferences

import androidx.annotation.StringRes
import xyz.mpv.rex.R
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.preferences.preference.getEnum
import xyz.mpv.rex.ui.player.managers.SkipSilenceConfig
import xyz.mpv.rex.ui.player.managers.SkipSilenceMode
import xyz.mpv.rex.ui.player.managers.SkipSilenceSource

class AudioPreferences(
  preferenceStore: PreferenceStore,
) {
  val preferredLanguages = preferenceStore.getString("audio_preferred_languages")
  val defaultAudioDelay = preferenceStore.getInt("audio_delay_default")
  val audioPitchCorrection = preferenceStore.getBoolean("audio_pitch_correction", true)
  val audioChannels = preferenceStore.getEnum("audio_channels", AudioChannels.AutoSafe)
  val volumeBoostCap = preferenceStore.getInt("audio_volume_boost_cap", 30)
  val automaticBackgroundPlayback = preferenceStore.getBoolean("automatic_background_playback", false)
  val volumeNormalization = preferenceStore.getBoolean("audio_volume_normalization", false)
  val nightMode = preferenceStore.getBoolean("audio_night_mode", false)
  val dialogueBoost = preferenceStore.getBoolean("audio_dialogue_boost", false)
  val limiter = preferenceStore.getBoolean("audio_limiter", false)
  val eqPreset = preferenceStore.getEnum("audio_eq_preset", EqPreset.None)
  val skipSilenceMode = preferenceStore.getEnum("audio_skip_silence_mode", SkipSilenceMode.FAST_FORWARD)
  val skipSilenceSource = preferenceStore.getEnum("audio_skip_silence_source", SkipSilenceSource.AUDIO)
  val skipSilenceAlwaysOn = preferenceStore.getBoolean("audio_skip_silence_always_on", false)
  val skipSilenceSpeed = preferenceStore.getFloat("audio_skip_silence_speed", SkipSilenceConfig.DEFAULT_BOOST_SPEED)
  val skipSilenceThresholdDb = preferenceStore.getInt("audio_skip_silence_threshold_db", SkipSilenceConfig.DEFAULT_THRESHOLD_DB)
  val skipSilenceMinDurationMs = preferenceStore.getInt("audio_skip_silence_min_duration_ms", SkipSilenceConfig.DEFAULT_MIN_DURATION_MS)
  val skipSilenceTrimMinMs = preferenceStore.getInt("audio_skip_silence_trim_min_ms", SkipSilenceConfig.DEFAULT_TRIM_MIN_MS)
  val skipSilenceEdgeBufferMs = preferenceStore.getInt("audio_skip_silence_edge_buffer_ms", SkipSilenceConfig.DEFAULT_EDGE_BUFFER_MS)
  val skipSilenceIgnoreSdh = preferenceStore.getBoolean("audio_skip_silence_ignore_sdh", true)
  val pickerPath = preferenceStore.getString("audio_picker_path")
  val openPickerAtVideoLocation = preferenceStore.getBoolean("audio_open_at_video_location", true)
}

/**
 * [value] is the mpv `audio-channels` value. Stored preference is the enum
 * name, so fixing the previously swapped Auto/AutoSafe values keeps the
 * user's visible choice and makes behaviour match its label: the default
 * "Auto Safe" now really runs mpv `auto-safe` (mpv's own default), and
 * "Auto" now really runs `auto`.
 */
enum class AudioChannels(
  @StringRes val title: Int,
  val property: String,
  val value: String,
) {
  Auto(R.string.pref_audio_channels_auto, "audio-channels", "auto"),
  AutoSafe(R.string.pref_audio_channels_auto_safe, "audio-channels", "auto-safe"),
  Mono(R.string.pref_audio_channels_mono, "audio-channels", "mono"),
  Stereo(R.string.pref_audio_channels_stereo, "audio-channels", "stereo"),
  // Layout forced to stereo; the L/R swap itself is a labeled pan filter
  // managed by AudioFilterManager, never a raw `af` write.
  ReverseStereo(R.string.pref_audio_channels_stereo_reversed, "audio-channels", "stereo"),
}

enum class EqPreset(
  @StringRes val title: Int,
) {
  None(R.string.pref_audio_eq_preset_none),
  Bass(R.string.pref_audio_eq_preset_bass),
  Dialogue(R.string.pref_audio_eq_preset_dialogue),
  Treble(R.string.pref_audio_eq_preset_treble),
}
