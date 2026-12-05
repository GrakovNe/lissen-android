package org.grakovne.lissen.channel.common

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.grakovne.lissen.channel.audiobookshelf.common.RouteProbe
import org.grakovne.lissen.domain.connection.HostEndpoint
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HostResolver
  @Inject
  constructor(
    private val routeProbe: RouteProbe,
  ) {
    private val guessing = Mutex()
    private val remembered = mutableMapOf<String, String>()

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
      remembered[endpoint.id()]?.let { return it }

      return guessing.withLock {
        remembered[endpoint.id()]
          ?: guess(endpoint)?.also { url ->
            Timber.d("Resolved the schemeless host to $url")
            remembered[endpoint.id()] = url
          }
      }
    }

    private suspend fun guess(endpoint: HostEndpoint.Guessed): String? =
      routeProbe
        .firstServingUrls(endpoint.candidates)
        .takeIf { candidate -> endpoint.candidates.contains(candidate) }

    // the host part, so both a bare and a scheme-typed spelling of the same server share one answer
    private fun HostEndpoint.Guessed.id(): String =
      candidates
        .first()
        .substringAfter("://")
        .trimEnd('/')
  }
