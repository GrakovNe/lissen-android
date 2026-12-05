package org.grakovne.lissen.channel.audiobookshelf.common

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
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
import org.grakovne.lissen.domain.connection.LocalUrl
import org.grakovne.lissen.persistence.preferences.ConnectionPreferences
import timber.log.Timber
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.security.cert.CertificateException
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException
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

    suspend fun firstServing(routes: List<LocalUrl>): LocalUrl? =
      channelFlow {
        routes.forEach { route ->
          launch { if (serves(route)) send(route) }
        }
      }.firstOrNull()

    private suspend fun serves(route: LocalUrl): Boolean = answer(route.route, timeout) == Answer.SERVES

    /**
     * Asks [url] whether it is an Audiobookshelf server and tells how it answered. Waits at most
     * [timeout]; the client keeps the SSL bypass and the client certificate from the connection
     * preferences, so a server is trusted the same way here as by the API client.
     */
    suspend fun answer(
      url: String,
      timeout: Duration,
    ): Answer {
      val request = pingRequest(url) ?: return Answer.SILENT

      return suspendCancellableCoroutine { continuation ->
        val call = client(timeout).newCall(request)

        continuation.invokeOnCancellation { call.cancel() }

        call.enqueue(
          object : Callback {
            override fun onFailure(
              call: Call,
              e: IOException,
            ) {
              Timber.d("Address $url is not answering: ${e.message}")
              continuation.resume(e.toAnswer())
            }

            override fun onResponse(
              call: Call,
              response: Response,
            ) {
              val serves = response.use { confirms(url, it) }
              continuation.resume(if (serves) Answer.SERVES else Answer.REFUSED)
            }
          },
        )
      }
    }

    private fun confirms(
      url: String,
      response: Response,
    ): Boolean {
      val confirmed =
        try {
          response.isSuccessful && SUCCESS_PATTERN.containsMatchIn(response.peekBody(BODY_LIMIT_BYTES).string())
        } catch (e: IOException) {
          false
        }

      if (!confirmed) {
        Timber.d("Address $url answered but is not the server: http=${response.code}")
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

    private fun client(timeout: Duration): OkHttpClient {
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

    private fun IOException.toAnswer(): Answer =
      when {
        this is InterruptedIOException -> Answer.SILENT
        this is ConnectException -> Answer.REFUSED
        this is SSLException && causes().none { it is CertificateException || it is SSLPeerUnverifiedException } -> Answer.REFUSED
        this is SSLException -> Answer.UNTRUSTED
        else -> Answer.SILENT
      }

    private fun Throwable.causes(): Sequence<Throwable> = generateSequence(this) { it.cause }

    /** How an address answered a ping. */
    enum class Answer {
      /** It is an Audiobookshelf server. */
      SERVES,

      /**
       * Something answered at once and turned the request down: the connection was refused, the
       * port does not speak TLS, or a server that is not Audiobookshelf replied.
       */
      REFUSED,

      /** TLS was spoken, but the server's certificate was not trusted. */
      UNTRUSTED,

      /** Nothing answered in time, or the host could not be found. */
      SILENT,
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
