package org.grakovne.lissen.channel.audiobookshelf

import androidx.annotation.Keep
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.grakovne.lissen.channel.audiobookshelf.common.RouteProbe
import org.grakovne.lissen.common.NetworkService
import org.grakovne.lissen.persistence.preferences.ConnectionPreferences
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AudiobookshelfHostProvider
  @Inject
  constructor(
    private val session: SessionPreferences,
    private val connection: ConnectionPreferences,
    private val networkService: NetworkService,
    private val routeProbe: RouteProbe,
  ) {
    private val probing = Mutex()

    @Volatile
    private var decision: Decision? = null

    fun provideHost(): Host? {
      val external = externalHost() ?: return null

      return decidedHost(probeKey(external)) ?: external
    }

    suspend fun resolveHost(): Host? {
      val external = externalHost() ?: return null

      decidedHost(probeKey(external))?.let { return it }

      return probing.withLock {
        val key = probeKey(external)

        decidedHost(key)
          ?: probe(external).also { decision = Decision(key, it) }
      }
    }

    // Forces a re-probe; invalidation alone could be lost to a probe already in flight.
    suspend fun reprobeHost(): Host? {
      val external = externalHost() ?: return null

      return probing.withLock {
        val key = probeKey(external)

        probe(external).also { decision = Decision(key, it) }
      }
    }

    fun invalidateInternalHost() {
      if (decision?.host?.type != HostType.INTERNAL) return

      Timber.d("Dropping the internal host: a request over it could not be delivered")
      decision = null
    }

    private fun decidedHost(key: ProbeKey): Host? = decision?.takeIf { it.key == key }?.host

    private suspend fun probe(external: Host): Host {
      val routes = connection.getLocalUrls()

      if (routes.isEmpty() || !networkService.reachesPrivateAddresses()) {
        return external
      }

      return routeProbe
        .firstServing(routes)
        ?.let { Host.internal(it.route) }
        ?.also { Timber.d("Using internal host: ${it.url}") }
        ?: external
    }

    private fun probeKey(external: Host) =
      ProbeKey(
        external = external.url,
        networkGeneration = networkService.getNetworkGeneration(),
        routes = connection.getLocalUrls().map { it.route }.toSet(),
      )

    private fun externalHost(): Host? = session.getHost()?.let(Host.Companion::external)

    private data class Decision(
      val key: ProbeKey,
      val host: Host,
    )

    private data class ProbeKey(
      val external: String,
      val networkGeneration: Long,
      val routes: Set<String>,
    )
  }

@Keep
enum class HostType {
  INTERNAL,
  EXTERNAL,
}

data class Host(
  val url: String,
  val type: HostType,
) {
  companion object {
    fun external(url: String) = Host(url, HostType.EXTERNAL)

    fun internal(url: String) = Host(url, HostType.INTERNAL)
  }
}
