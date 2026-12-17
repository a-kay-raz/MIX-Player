package xyz.mpv.rex.ui.player

import xyz.mpv.rex.preferences.AudioChannels

/**
 * The ONE place that builds mpv's `af` audio filter chain.
 *
 * Every audio toggle (channels/reverse, night mode, volume normalization)
 * recomputes the whole chain through here, so filters can never overwrite
 * or duplicate each other. Pitch correction is not in `af`: mpv applies
 * its internal scaletempo via `audio-pitch-correction`, so it composes
 * with this chain without conflict.
 *
 * Order: pan first (channel layout/swap), then the night-mode compressor
 * (tames loud peaks), then dynaudnorm last (evens overall loudness after
 * peaks are tamed, so explosions are not boosted back up).
 */
object AudioFilterChain {
  // threshold 0.125 = -18 dB, gentle 4:1, slow release to avoid pumping.
  private const val NIGHT_MODE_FILTER =
    "acompressor=threshold=0.125:ratio=4:attack=20:release=250"
  private const val REVERSE_STEREO_FILTER = "pan=[stereo|c0=c1|c1=c0]"
  private const val NORMALIZATION_FILTER = "dynaudnorm"

  fun build(
    channels: AudioChannels,
    volumeNormalization: Boolean,
    nightMode: Boolean,
  ): String =
    listOfNotNull(
      REVERSE_STEREO_FILTER.takeIf { channels == AudioChannels.ReverseStereo },
      NIGHT_MODE_FILTER.takeIf { nightMode },
      NORMALIZATION_FILTER.takeIf { volumeNormalization },
    ).joinToString(",")
}
