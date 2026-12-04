package org.grakovne.lissen.channel.audiobookshelf

import androidx.annotation.Keep
import org.grakovne.lissen.channel.audiobookshelf.common.RouteProbe
import org.grakovne.lissen.common.NetworkService
import org.grakovne.lissen.domain.NetworkType
import org.grakovne.lissen.domain.connection.LocalUrl
import org.grakovne.lissen.persistence.preferences.ConnectionPreferences
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Decides between the configured server address and one of the local addresses.
 *
 * [resolveHost] asks the local addresses and remembers whichever answered first, so the choice is
 * re-made whenever it is needed rather than being held until something restarts. [provideHost] serves
 * that last answer without touching the network, for the places that read the host synchronously:
 * playback building a stream URI, and the OAuth callback.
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
    @Volatile
    private var localHost: Host? = null

    fun provideHost(): Host? = localHost ?: externalHost()

    suspend fun resolveHost(): Host? {
      val external = externalHost() ?: return null

      val routes = probeableRoutes()
      localHost =
        if (routes.isEmpty()) {
          null
        } else {
          routeProbe.firstAnswering(routes)?.let { Host.internal(it.route) }
        }

      return localHost ?: external
    }

    /**
     * Local addresses are not worth asking over cellular: a private address cannot be reached there,
     * and waiting out the timeout would only delay every request.
     */
    private fun probeableRoutes(): List<LocalUrl> {
      if (networkService.getCurrentNetworkType() == NetworkType.CELLULAR) {
        Timber.d("Ignoring local addresses: connected over cellular")
        return emptyList()
      }

      return connection.getLocalUrls()
    }

    private fun externalHost(): Host? = session.getHost()?.let(Host.Companion::external)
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
