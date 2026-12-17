package xyz.mpv.rex.ui.player

/**
 * Preferred-language matching for track selection.
 *
 * Handles ISO 639-1 <-> 639-2 pairs both ways (hin <-> hi), region tags
 * (hi-IN, en-US), a typed language name ("hindi"), and tracks whose lang
 * tag is missing/und but whose title names the language ("Hindi 5.1").
 */
object LanguageMatching {
  // code aliases (639-1, 639-2/B, 639-2/T) -> names that may appear in titles
  private val groups: List<Pair<Set<String>, Set<String>>> = listOf(
    setOf("hi", "hin") to setOf("hindi"),
    setOf("en", "eng") to setOf("english"),
    setOf("ta", "tam") to setOf("tamil"),
    setOf("te", "tel") to setOf("telugu"),
    setOf("ml", "mal") to setOf("malayalam"),
    setOf("kn", "kan") to setOf("kannada"),
    setOf("mr", "mar") to setOf("marathi"),
    setOf("bn", "ben") to setOf("bengali", "bangla"),
    setOf("pa", "pan") to setOf("punjabi", "panjabi"),
    setOf("gu", "guj") to setOf("gujarati"),
    setOf("or", "ori", "ory") to setOf("odia", "oriya"),
    setOf("ur", "urd") to setOf("urdu"),
    setOf("as", "asm") to setOf("assamese"),
    setOf("ja", "jpn") to setOf("japanese"),
    setOf("ko", "kor") to setOf("korean"),
    setOf("zh", "chi", "zho") to setOf("chinese", "mandarin", "cantonese"),
    setOf("es", "spa") to setOf("spanish"),
    setOf("fr", "fre", "fra") to setOf("french"),
    setOf("de", "ger", "deu") to setOf("german"),
    setOf("it", "ita") to setOf("italian"),
    setOf("pt", "por") to setOf("portuguese"),
    setOf("ru", "rus") to setOf("russian"),
    setOf("ar", "ara") to setOf("arabic"),
    setOf("tr", "tur") to setOf("turkish"),
    setOf("id", "ind") to setOf("indonesian"),
    setOf("th", "tha") to setOf("thai"),
    setOf("vi", "vie") to setOf("vietnamese"),
    setOf("nl", "dut", "nld") to setOf("dutch"),
    setOf("sv", "swe") to setOf("swedish"),
    setOf("no", "nor") to setOf("norwegian"),
    setOf("da", "dan") to setOf("danish"),
    setOf("fi", "fin") to setOf("finnish"),
    setOf("pl", "pol") to setOf("polish"),
    setOf("cs", "cze", "ces") to setOf("czech"),
    setOf("sk", "slo", "slk") to setOf("slovak"),
    setOf("hu", "hun") to setOf("hungarian"),
    setOf("ro", "rum", "ron") to setOf("romanian"),
    setOf("el", "gre", "ell") to setOf("greek"),
    setOf("he", "heb") to setOf("hebrew"),
    setOf("fa", "per", "fas") to setOf("persian", "farsi"),
    setOf("ps", "pus") to setOf("pashto"),
    setOf("sd", "snd") to setOf("sindhi"),
    setOf("ne", "nep") to setOf("nepali"),
    setOf("si", "sin") to setOf("sinhala"),
    setOf("my", "bur", "mya") to setOf("burmese"),
    setOf("km", "khm") to setOf("khmer"),
    setOf("ms", "may", "msa") to setOf("malay"),
  )

  private fun normalizeCode(raw: String): String =
    raw.trim().lowercase().substringBefore('-').substringBefore('_')

  private fun groupFor(codeOrName: String): Pair<Set<String>, Set<String>>? {
    val key = normalizeCode(codeOrName)
    return groups.firstOrNull { key in it.first || key in it.second }
  }

  /** True when [preferred] (code or name) matches the track lang/title. */
  fun matches(preferred: String, trackLang: String, trackTitle: String): Boolean {
    val pref = normalizeCode(preferred)
    if (pref.isEmpty()) return false
    val lang = normalizeCode(trackLang)
    val group = groupFor(pref)
    if (lang.isNotEmpty() && lang != "und") {
      if (lang == pref) return true
      if (group != null && lang in group.first) return true
      // Unknown code family: keep the old prefix behaviour (en -> eng handled
      // above; this covers codes not in the table).
      if (group == null && (lang.startsWith(pref) || pref.startsWith(lang))) return true
      return false
    }
    // No usable lang tag: fall back to the language name in the title.
    val names = group?.second ?: setOf(pref)
    val title = trackTitle.lowercase()
    return names.any { name ->
      Regex("(?<![a-z])" + Regex.escape(name) + "(?![a-z])").containsMatchIn(title)
    }
  }

  /** Lang-only equivalence, for remembered-choice matching. */
  fun sameLanguage(a: String, b: String): Boolean {
    val left = normalizeCode(a)
    val right = normalizeCode(b)
    if (left.isEmpty() || right.isEmpty()) return false
    if (left == right) return true
    val group = groupFor(left)
    return if (group != null) right in group.first
    else left.startsWith(right) || right.startsWith(left)
  }
}
