package org.grakovne.lissen.domain.connection

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

sealed interface HostEndpoint {
  // the addresses to try, the protected one first
  val candidates: List<String>

  // the address as it is stored: without a scheme there is nothing to guess yet
  val normalized: String

  data class Explicit(
    override val normalized: String,
  ) : HostEndpoint {
    override val candidates: List<String> = listOf(normalized)
  }

  data class Guessed(
    override val candidates: List<String>,
    override val normalized: String,
  ) : HostEndpoint

  companion object {
    private val SCHEME_PATTERN = Regex("^https?://", RegexOption.IGNORE_CASE)

    // a schemeless address, so one can be probed for
    private fun guess(trimmed: String): List<String> =
      listOfNotNull(
        "https://$trimmed".toHttpUrlOrNull()?.toString(),
        "http://$trimmed".toHttpUrlOrNull()?.toString(),
      )

    fun of(input: String): HostEndpoint? {
      val trimmed = input.trim().trimEnd('/')

      if (trimmed.isEmpty()) return null

      if (SCHEME_PATTERN.containsMatchIn(trimmed)) {
        val normalized = "$trimmed/"
        val url = normalized.toHttpUrlOrNull() ?: return null

        return if (url.host.isEmpty()) null else Explicit(normalized = normalized)
      }

      // a scheme of its own is not an address to connect to
      if (trimmed.equals("https", true) || trimmed.equals("http", true)) return null

      val candidates = guess(trimmed)

      return if (candidates.isEmpty()) null else Guessed(candidates = candidates, normalized = trimmed)
    }
  }
}
