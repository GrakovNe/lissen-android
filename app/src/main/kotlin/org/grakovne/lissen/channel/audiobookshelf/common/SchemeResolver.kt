package org.grakovne.lissen.channel.audiobookshelf.common

import org.grakovne.lissen.channel.audiobookshelf.common.RouteProbe.Answer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Turns an address the user typed into a full URL with a scheme, so only full URLs are stored.
 *
 * An address with http:// or https:// is returned as it is, without asking the network; one with
 * any other scheme is not an address of a server and gives nothing. An address without
 * one is asked over https first; http is asked only when https turned the request down at once
 * (refused connection, a port that does not speak TLS, a server that is not Audiobookshelf).
 * When https is silent or its certificate is not trusted, nothing is returned and http is not
 * asked, so a server that is merely slow or behind an untrusted certificate is never downgraded.
 */
@Singleton
class SchemeResolver
  @Inject
  constructor(
    private val routeProbe: RouteProbe,
  ) {
    suspend fun resolve(
      input: String,
      timeout: Duration = REMOTE_TIMEOUT,
    ): String? {
      val address = input.trim()

      return when {
        address.isEmpty() -> null
        WEB_SCHEME.containsMatchIn(address) -> address
        ANY_SCHEME.containsMatchIn(address) -> null
        else -> guess(address, timeout)
      }
    }

    private suspend fun guess(
      address: String,
      timeout: Duration,
    ): String? {
      val secure = "$HTTPS$address"

      return when (routeProbe.answer(secure, timeout)) {
        Answer.SERVES -> secure
        Answer.REFUSED -> "$HTTP$address".takeIf { routeProbe.answer(it, timeout) == Answer.SERVES }
        Answer.UNTRUSTED, Answer.SILENT -> null
      }
    }

    companion object {
      val REMOTE_TIMEOUT = 10.seconds
      val LOCAL_TIMEOUT = 3.seconds

      private const val HTTPS = "https://"
      private const val HTTP = "http://"
      private val WEB_SCHEME = Regex("^https?://", RegexOption.IGNORE_CASE)
      private val ANY_SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")
    }
  }
