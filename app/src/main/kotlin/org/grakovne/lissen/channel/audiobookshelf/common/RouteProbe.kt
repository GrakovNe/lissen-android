package org.grakovne.lissen.channel.audiobookshelf.common

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.grakovne.lissen.common.withSslBypass
import org.grakovne.lissen.common.withTrustedCertificates
import org.grakovne.lissen.domain.connection.LocalUrl
import org.grakovne.lissen.persistence.preferences.ConnectionPreferences
import timber.log.Timber
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Finds which of the configured local addresses runs the server.
 *
 * Addresses are asked at the same time so a dead one does not add up with the others, but the answer
 * is taken in the order the user configured: once one is confirmed the rest are cancelled, so a slow
 * address cannot hold up a good one that already answered. The calls are asynchronous rather than
 * blocking for that reason - a blocking probe cannot be cancelled, and the wait would still be the
 * slowest address of the lot.
 *
 * Confirmation means the server says who it is, not merely that something replied. A private address
 * is tried on whatever network the phone happens to be on, and 192.168.1.x is the most common subnet
 * there: a router admin page or a hotel captive portal answers any HTTP request happily, and treating
 * that as the server would send every API call to a host that does not have it.
 */
@Singleton
class RouteProbe
  @Inject
  constructor(
    @param:ApplicationContext private val context: Context,
    private val connection: ConnectionPreferences,
  ) {
    private var cachedClient: OkHttpClient? = null
    private var cachedConfig: ProbeConfig? = null

    suspend fun firstServing(routes: List<LocalUrl>): LocalUrl? =
      withContext(Dispatchers.IO) {
        coroutineScope {
          val pending = routes.map { route -> async { if (serves(route)) route else null } }

          try {
            // awaited in configured order, so the first address the user listed wins whenever it serves
            pending.firstNotNullOfOrNull { it.await() }
          } finally {
            pending.forEach { it.cancel() }
          }
        }
      }

    private suspend fun serves(route: LocalUrl): Boolean =
      suspendCancellableCoroutine { continuation ->
        val call = probeClient().newCall(pingRequest(route))

        continuation.invokeOnCancellation { call.cancel() }

        call.enqueue(
          object : Callback {
            override fun onFailure(
              call: Call,
              e: IOException,
            ) {
              Timber.d("Local address ${route.route} is not answering: ${e.message}")
              if (continuation.isActive) continuation.resume(false)
            }

            override fun onResponse(
              call: Call,
              response: Response,
            ) {
              val confirmed = confirms(route, response)
              response.close()

              if (continuation.isActive) continuation.resume(confirmed)
            }
          },
        )
      }

    private fun confirms(
      route: LocalUrl,
      response: Response,
    ): Boolean {
      val body = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
      val confirmed = response.isSuccessful && SUCCESS_PATTERN.containsMatchIn(body)

      if (!confirmed) {
        Timber.d("Local address ${route.route} answered but is not the server: http=${response.code}")
      }

      return confirmed
    }

    private fun pingRequest(route: LocalUrl): Request =
      Request
        .Builder()
        .url(route.route.trimEnd('/') + PING_PATH)
        .get()
        .build()

    /** A home server has to be reached by the probe exactly as by the app, so the configured trust settings are reused. */
    private fun probeClient(): OkHttpClient {
      val config = ProbeConfig(connection.getSslBypass(), connection.getClientCertAlias())

      cachedClient
        ?.takeIf { cachedConfig == config }
        ?.let { return it }

      return buildClient(config).also {
        cachedClient = it
        cachedConfig = config
      }
    }

    private fun buildClient(config: ProbeConfig): OkHttpClient {
      val builder =
        when (config.bypassSsl) {
          true -> OkHttpClient.Builder().withSslBypass(context, config.clientCertAlias)
          false -> OkHttpClient.Builder().withTrustedCertificates(context, config.clientCertAlias)
        }

      return builder
        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()
    }

    private data class ProbeConfig(
      val bypassSsl: Boolean,
      val clientCertAlias: String?,
    )

    companion object {
      private const val PING_PATH = "/ping"
      private const val TIMEOUT_SECONDS = 3L

      /** What Audiobookshelf answers on /ping: {"success":true}. */
      private val SUCCESS_PATTERN = Regex(""""success"\s*:\s*true""")
    }
  }
