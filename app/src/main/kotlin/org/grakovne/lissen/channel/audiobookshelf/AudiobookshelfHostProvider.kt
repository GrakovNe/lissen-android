package org.grakovne.lissen.channel.audiobookshelf

import androidx.annotation.Keep
import org.grakovne.lissen.channel.audiobookshelf.common.RouteProbe
import org.grakovne.lissen.common.NetworkService
import org.grakovne.lissen.domain.NetworkType
import org.grakovne.lissen.domain.connection.LocalUrl
import org.grakovne.lissen.persistence.preferences.ConnectionPreferences
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Decides between the configured server address and one of the local addresses.
 *
 * Asking the local addresses costs a round trip per address, so the answer is kept and reused for as
 * long as the phone stays on the same network: [resolveHost] probes only when the network or the
 * configured addresses changed, and [invalidateHost] drops the answer once a request over it turns out
 * undeliverable. Without that, every single API call would pay for a probe it does not need.
 *
 * [provideHost] serves the current answer without touching the network, for the places that read the
 * host synchronously: playback building a stream URI, and the OAuth callback.
 */
@Singleton
class AudiobookshelfHostProvider
  @Inject
  constructor(
    private val session: SessionPreferences,
    private val connection: ConnectionPreferences,
    private val networkService: NetworkService,
    private val routeProbe: RouteProbe,
  ) {
    private val lock = Any()

    private var decision: Decision? = null

    fun provideHost(): Host? =
      synchronized(lock) {
        val external = externalHost() ?: return null

        // a choice made on another network is not a choice at all, and this read cannot probe: the
        // external address is the safe answer until the next request re-asks
        val chosen = decision?.takeIf { it.key.networkGeneration == networkService.getNetworkGeneration() }
        if (chosen == null && decision != null) {
          Timber.d("Dropping the chosen host: the network changed")
          decision = null
        }

        chosen?.host ?: external
      }

    suspend fun resolveHost(): Host? {
      val external = externalHost() ?: return null
      val key = ProbeKey(networkService.getNetworkGeneration(), routeIds())

      synchronized(lock) {
        decision
          ?.takeIf { it.key == key }
          ?.let { return it.host }
      }

      val host = probe(external)

      synchronized(lock) {
        decision = Decision(key, host)
      }

      return host
    }

    /**
     * Forget the chosen host so the next request probes again. Called when a request over the chosen
     * host could not be delivered at all: the server may have gone away, or the phone may have moved
     * to a network the callback has not reported yet.
     */
    fun invalidateHost() {
      synchronized(lock) {
        if (decision == null) return

        Timber.d("Invalidating the chosen host after a request that could not be delivered")
        decision = null
      }
    }

    private suspend fun probe(external: Host): Host {
      val routes = probeableRoutes()

      val route =
        if (routes.isEmpty()) {
          null
        } else {
          routeProbe.firstServing(routes)
        }

      return route
        ?.let { Host.internal(it.route) }
        ?: external
    }

    /**
     * Local addresses are not worth asking over cellular: a private address cannot be reached there,
     * and waiting out the timeout would only delay the request.
     */
    private fun probeableRoutes(): List<LocalUrl> {
      if (networkService.getCurrentNetworkType() == NetworkType.CELLULAR) {
        Timber.d("Ignoring local addresses: connected over cellular")
        return emptyList()
      }

      return connection.getLocalUrls()
    }

    private fun routeIds(): Set<UUID> = connection.getLocalUrls().map { it.id }.toSet()

    private fun externalHost(): Host? = session.getHost()?.let(Host.Companion::external)

    private data class Decision(
      val key: ProbeKey,
      val host: Host,
    )

    private data class ProbeKey(
      val networkGeneration: Long,
      val routeIds: Set<UUID>,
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
