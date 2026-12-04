package org.grakovne.lissen.channel.audiobookshelf.common

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.grakovne.lissen.common.withSslBypass
import org.grakovne.lissen.common.withTrustedCertificates
import org.grakovne.lissen.domain.connection.LocalUrl
import org.grakovne.lissen.persistence.preferences.ConnectionPreferences
import timber.log.Timber
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Finds which of the configured local addresses the server answers on.
 *
 * All addresses are asked at the same time so that a dead one costs a single timeout instead of one
 * per address, and the answer keeps the order the user configured: the first address that answers
 * wins, which is what makes a LAN address listed above a mDNS name the preferred one.
 *
 * Any HTTP status counts as an answer. What is being tested is whether the server can be reached at
 * all, so a 401 or a 404 still proves the address works; only a request that cannot complete counts
 * as no answer.
 */
@Singleton
class RouteProbe
  @Inject
  constructor(
    @param:ApplicationContext private val context: Context,
    private val connection: ConnectionPreferences,
  ) {
    suspend fun firstAnswering(routes: List<LocalUrl>): LocalUrl? {
      val answers =
        withContext(Dispatchers.IO) {
          coroutineScope { routes.map { route -> async { route to answers(route) } }.awaitAll() }
        }

      return answers.firstOrNull { it.second }?.first
    }

    private fun answers(route: LocalUrl): Boolean =
      try {
        probeClient().newCall(pingRequest(route)).execute().use { true }
      } catch (ex: Exception) {
        Timber.d("Local address ${route.route} is not answering: ${ex.message}")
        false
      }

    private fun pingRequest(route: LocalUrl): Request =
      Request
        .Builder()
        .url(route.route.trimEnd('/') + PING_PATH)
        .get()
        .build()

    /** A home server has to be reached by the probe exactly as by the app, so the configured trust settings are reused. */
    private fun probeClient(): OkHttpClient {
      val builder =
        when (connection.getSslBypass()) {
          true -> OkHttpClient.Builder().withSslBypass(context, connection.getClientCertAlias())
          false -> OkHttpClient.Builder().withTrustedCertificates(context, connection.getClientCertAlias())
        }

      return builder
        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()
    }

    companion object {
      private const val PING_PATH = "/ping"
      private const val TIMEOUT_SECONDS = 3L
    }
  }
