package xyz.mpv.rex.preferences

import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.preferences.preference.getEnum
import xyz.mpv.rex.ui.player.Debanding

class DecoderPreferences(
  preferenceStore: PreferenceStore,
) {
  val profile = preferenceStore.getString("mpv_profile", "fast")
  val tryHWDecoding = preferenceStore.getBoolean("try_hw_dec", true)

  /**
   * Decoder the user picked in the player Decoder sheet ("mediacodec" = HW+ by default).
   * Only an explicit sheet selection writes this; a per-file hardware fallback to software
   * (hwdec-current = "no") never does, so one unsupported file cannot pin every later
   * file to SW.
   */
  val decoderMode = preferenceStore.getString("decoder_mode", "mediacodec")

  /**
   * hwdec value every new file starts from.
   *
   * mediacodec-copy must NOT be in the automatic chain: the pre-existing
   * code omitted it on purpose ("often causes Surface-related crashes on
   * certain devices"), and putting it back proved the point on the
   * realme GT NEO 3T — a 10-bit HEVC stream that direct mediacodec
   * rejected and software decoding played fine (build 14) killed the
   * whole process on a black screen (build 17) once the copy path was
   * tried before SW. A native crash mid-chain never reaches the SW
   * fallback. So HW+ falls back straight to SW like before; files the
   * direct path accepts still decode in hardware (the common case, and
   * the heat/battery win). Copy never runs at all: the Decoder sheet
   * offers only HW+ and SW.
   */
  fun effectiveHwdec(): String {
    if (!tryHWDecoding.get()) return "no"
    return when (decoderMode.get()) {
      "mediacodec" -> "mediacodec,no"
      // Stored copy/auto-copy choices from earlier builds must not keep
      // crashing every start: copy is the Surface-crash path on this
      // device family, so map them onto the safe direct chain. "auto"
      // maps there too: mpv picking for itself could pick copy.
      "mediacodec-copy", "auto-copy", "auto" -> "mediacodec,no"
      "no" -> "no"
      else -> "mediacodec,no"
    }
  }
  val gpuNext = preferenceStore.getBoolean("gpu_next")
  val useVulkan = preferenceStore.getBoolean("use_vulkan", false)
  val useYUV420P = preferenceStore.getBoolean("use_yuv420p", false)

  val debanding = preferenceStore.getEnum("debanding", Debanding.None)
  val debandIterations = preferenceStore.getInt("deband_iterations", 1)
  val debandThreshold = preferenceStore.getInt("deband_threshold", 48)
  val debandRange = preferenceStore.getInt("deband_range", 16)
  val debandGrain = preferenceStore.getInt("deband_grain", 32)

  val brightnessFilter = preferenceStore.getInt("filter_brightness")
  val saturationFilter = preferenceStore.getInt("filter_saturation")
  val gammaFilter = preferenceStore.getInt("filter_gamma")
  val contrastFilter = preferenceStore.getInt("filter_contrast")
  val hueFilter = preferenceStore.getInt("filter_hue")
  val sharpnessFilter = preferenceStore.getInt("filter_sharpness")

  // Anime4K Preferences
  val enableAnime4K = preferenceStore.getBoolean("enable_anime4k", false)
  val anime4kMode = preferenceStore.getString("anime4k_mode", "OFF")
  val anime4kQuality = preferenceStore.getString("anime4k_quality", "FAST")

  // HdrToys Preferences
  val enableHdrToys = preferenceStore.getBoolean("enable_hdrtoys", false)
  val hdrToysToneMapping = preferenceStore.getString("hdrtoys_tone_mapping", "ASTRA")
  val hdrToysGamutMapping = preferenceStore.getString("hdrtoys_gamut_mapping", "BOTTOSSON")

  /**
   * Puts every setting on the advanced rendering screen back to its default.
   *
   * Kept next to the preferences it covers so the two cannot drift: adding a preference to that
   * screen means adding its default here, in one function, and the reset button picks it up.
   * None of these take effect until the next file is opened, which matches every other renderer
   * setting in the app.
   */
  fun resetAdvanced() {
    gpuNext.delete()
    useVulkan.delete()
    useYUV420P.delete()
    debanding.delete()
    enableAnime4K.delete()
    anime4kMode.delete()
    anime4kQuality.delete()
    enableHdrToys.delete()
    hdrToysToneMapping.delete()
    hdrToysGamutMapping.delete()
  }
}

