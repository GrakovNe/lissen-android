package org.grakovne.lissen.channel.audiobookshelf.common

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.grakovne.lissen.channel.audiobookshelf.common.api.RequestHeadersProvider
import org.grakovne.lissen.common.withSslBypass
import org.grakovne.lissen.common.withTrustedCertificates
import org.grakovne.lissen.domain.connection.HostEndpoint
import org.grakovne.lissen.domain.connection.LocalUrl
import org.grakovne.lissen.persistence.preferences.ConnectionPreferences
import timber.log.Timber
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.toJavaDuration

@Singleton
class RouteProbe
  @Inject
  constructor(
    @param:ApplicationContext private val context: Context,
    private val connection: ConnectionPreferences,
    private val requestHeadersProvider: RequestHeadersProvider,
  ) {
    internal var timeout: Duration = DEFAULT_TIMEOUT

    @Volatile
    private var probeClient: ProbeClient? = null

    /** The address that answered, as it was asked. An address without a scheme is asked protected
     * first and only unprotected once the protected one is out of the way: a server behind both
     * schemes must not win with cleartext just because it answered first. */
    suspend fun firstServing(routes: List<LocalUrl>): String? =
      routes
        .mapNotNull { route -> route.hostEndpoint() }
        .firstNotNullOfOrNull { endpoint -> serving(endpoint) }

    suspend fun firstServingAddress(urls: List<String>): String? =
      urls
        .mapNotNull { url -> HostEndpoint.of(url) }
        .firstNotNullOfOrNull { endpoint -> serving(endpoint) }

    private suspend fun serving(endpoint: HostEndpoint): String? =
      when (endpoint) {
        is HostEndpoint.Explicit -> endpoint.normalized.takeIf { serves(it) }
        is HostEndpoint.Guessed -> endpoint.candidates.firstOrNull { serves(it) }
      }

    private suspend fun serves(route: String): Boolean {
      val request = pingRequest(route) ?: return false

      return suspendCancellableCoroutine { continuation ->
        val call = client().newCall(request)

        continuation.invokeOnCancellation { call.cancel() }

        call.enqueue(
          object : Callback {
            override fun onFailure(
              call: Call,
              e: IOException,
            ) {
              Timber.d("Address $route is not answering: ${e.message}")
              continuation.resume(false)
            }

            override fun onResponse(
              call: Call,
              response: Response,
            ) {
              continuation.resume(response.use { confirms(route, it) })
            }
          },
        )
      }
    }

    private fun confirms(
      route: String,
      response: Response,
    ): Boolean {
      val confirmed =
        try {
          response.isSuccessful && SUCCESS_PATTERN.containsMatchIn(response.peekBody(BODY_LIMIT_BYTES).string())
        } catch (e: IOException) {
          false
        }

      if (!confirmed) {
        Timber.d("Address $route answered but is not the server: http=${response.code}")
      }

      return confirmed
    }

    private fun pingRequest(route: String): Request? =
      runCatching {
        val url =
          route
            .toHttpUrlOrNull()
            ?.newBuilder()
            ?.addPathSegment(PING_SEGMENT)
            ?.build()
            ?: return null

        Request
          .Builder()
          .url(url)
          .apply { requestHeadersProvider.fetchRequestHeaders().forEach { header(it.name, it.value) } }
          .get()
          .build()
      }.onFailure { Timber.d("Address $route cannot be asked: ${it.message}") }
        .getOrNull()

    private fun client(): OkHttpClient {
      val config = ProbeConfig(connection.getSslBypass(), connection.getClientCertAlias(), timeout)

      probeClient
        ?.takeIf { it.config == config }
        ?.let { return it.client }

      return buildClient(config).also { probeClient = ProbeClient(config, it) }
    }

    private fun buildClient(config: ProbeConfig): OkHttpClient {
      val builder =
        when (config.bypassSsl) {
          true -> OkHttpClient.Builder().withSslBypass(context, config.clientCertAlias)
          false -> OkHttpClient.Builder().withTrustedCertificates(context, config.clientCertAlias)
        }

      return builder
        .callTimeout(config.timeout.toJavaDuration())
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    }

    private data class ProbeConfig(
      val bypassSsl: Boolean,
      val clientCertAlias: String?,
      val timeout: Duration,
    )

    private data class ProbeClient(
      val config: ProbeConfig,
      val client: OkHttpClient,
    )

    companion object {
      private const val PING_SEGMENT = "ping"
      private const val BODY_LIMIT_BYTES = 1024L
      private val DEFAULT_TIMEOUT = 1500.milliseconds
      private val SUCCESS_PATTERN = Regex(""""success"\s*:\s*true""")
    }
  }
