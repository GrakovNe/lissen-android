package org.grakovne.lissen.channel.common

import org.grakovne.lissen.channel.audiobookshelf.common.RouteProbe
import org.grakovne.lissen.channel.audiobookshelf.common.RouteProbe.Companion.REMOTE_TIMEOUT
import org.grakovne.lissen.domain.connection.HostEndpoint
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Settles the scheme of an address: one that carries a scheme is used as it is, one without it is
 * asked protected first and unprotected once the protected one is out of the way.
 */
@Singleton
class HostResolver
  @Inject
  constructor(
    private val routeProbe: RouteProbe,
  ) {
    // what a probe settled on, so the same address is not guessed again for every request
    private val settled = ConcurrentHashMap<String, String>()

    suspend fun resolve(host: String): String? =
      HostEndpoint
        .of(host)
        ?.let { endpoint -> resolve(endpoint) }

    private suspend fun resolve(endpoint: HostEndpoint): String? =
      when (endpoint) {
        is HostEndpoint.Explicit -> endpoint.normalized
        is HostEndpoint.Guessed -> resolveGuessed(endpoint)
      }

    private suspend fun resolveGuessed(endpoint: HostEndpoint.Guessed): String? {
      val key = endpoint.id()

      settled[key]?.let { return it }

      // nothing is remembered when nothing answered, so a timeout does not settle a scheme for good
      return probe(endpoint)?.also { settled[key] = it }
    }

    private suspend fun probe(endpoint: HostEndpoint.Guessed): String? =
      routeProbe.firstServingAddress(endpoint.candidates, timeout = REMOTE_TIMEOUT)

    // the host part, so both a bare and a scheme-typed spelling of the same server share one answer
    private fun HostEndpoint.Guessed.id(): String =
      candidates
        .first()
        .substringAfter("://")
        .trimEnd('/')
  }
