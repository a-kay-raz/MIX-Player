package xyz.mpv.rex.preferences

import androidx.annotation.StringRes
import xyz.mpv.rex.R
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.preferences.preference.getEnum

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
  val value: String,
) {
  Auto(R.string.pref_audio_channels_auto, "auto"),
  AutoSafe(R.string.pref_audio_channels_auto_safe, "auto-safe"),
  Mono(R.string.pref_audio_channels_mono, "mono"),
  Stereo(R.string.pref_audio_channels_stereo, "stereo"),
  // Layout forced to stereo; the L/R swap itself is a pan filter in the
  // shared af chain (see AudioFilterChain).
  ReverseStereo(R.string.pref_audio_channels_stereo_reversed, "stereo"),
}
