package org.grakovne.lissen.channel.audiobookshelf.common.api

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import org.grakovne.lissen.channel.audiobookshelf.AudiobookshelfHostProvider
import org.grakovne.lissen.channel.audiobookshelf.Host
import org.grakovne.lissen.channel.audiobookshelf.common.client.AudiobookshelfApiClient
import org.grakovne.lissen.channel.audiobookshelf.common.converter.LoginResponseConverter
import org.grakovne.lissen.channel.common.ApiClient
import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.domain.UserAccount
import org.grakovne.lissen.persistence.preferences.ConnectionPreferences
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import retrofit2.Response
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AudioBookShelfApiService
  @Inject
  constructor(
    @param:ApplicationContext private val context: Context,
    private val hostProvider: AudiobookshelfHostProvider,
    private val session: SessionPreferences,
    private val connection: ConnectionPreferences,
    private val requestHeadersProvider: RequestHeadersProvider,
    private val loginResponseConverter: LoginResponseConverter,
    private val conditionalCache: ConditionalCache,
  ) {
    private var cachedConfig: ClientConfig? = null
    private var clientCache: ChannelClients? = null

    internal var clientFactory: (Host?) -> ChannelClients? = ::createClients

    private val mutex = Mutex()

    suspend fun <T> makeRequest(apiCall: suspend (client: AudiobookshelfApiClient) -> Response<T>): OperationResult<T> =
      executeWithRetry(
        networkError = { OperationResult.Error(OperationError.NetworkError) },
        call = { client -> safeApiCall(connection, conditionalCache) { apiCall.invoke(client) } },
      )

    private suspend fun <R> executeWithRetry(
      networkError: () -> R,
      call: suspend (client: AudiobookshelfApiClient) -> R,
    ): R {
      val accessToken = session.getAccessToken()

      val result =
        getClientInstance()
          ?.let { call.invoke(it) }
          ?: return networkError()

      if (failureCode(result) == OperationError.NetworkError) {
        Timber.d("Request could not be delivered, dropping the chosen host")
        hostProvider.invalidateHost()
      }

      if (failureCode(result) == OperationError.Unauthorized) {
        Timber.d("Request returned 401, refreshing token and retrying")
        refreshToken(accessToken)

        return getClientInstance()
          ?.let { call.invoke(it) }
          ?: networkError()
      }

      return result
    }

    private fun <R> failureCode(result: R): OperationError? =
      when (result) {
        is OperationResult.Error<*> -> result.code
        else -> null
      }

    private suspend fun refreshToken(usedAccessToken: String?) {
      mutex.withLock {
        if (session.getAccessToken() != usedAccessToken) {
          Timber.d("Access token already refreshed by a concurrent request, skipping refresh")
          return@withLock
        }

        val currentToken = session.getRefreshToken() ?: return@withLock

        val refreshResult =
          getClientInstance()
            ?.let { safeApiCall(connection, conditionalCache) { it.refreshToken(currentToken) } }
            ?.map { loginResponseConverter.apply(it) }
            ?: return

        when (refreshResult) {
          is OperationResult.Error<*> -> {
            Timber.d("Refresh token update failed: code=${refreshResult.code}")
            if (refreshResult.code == OperationError.Unauthorized) {
              session.clearCredentials()
            }
          }

          is OperationResult.Success<UserAccount> -> {
            Timber.d(
              "Refresh token updated: hasAccessToken=${refreshResult.data.accessToken != null}, hasRefreshToken=${refreshResult.data.refreshToken != null}",
            )

            refreshResult.data.refreshToken?.let { session.saveRefreshToken(it) }
            refreshResult.data.accessToken?.let { session.saveAccessToken(it) }
          }
        }
      }
    }

    suspend fun provideHttpClient(): OkHttpClient? = getClients()?.http

    private suspend fun getClientInstance(): AudiobookshelfApiClient? = getClients()?.api

    /**
     * The client for the current configuration, rebuilt only when that configuration changes.
     *
     * The host is resolved here because this is where a host change has to land: the address is part
     * of the client, so picking a different one means building a new client. Resolving it is cheap on
     * the way in - the provider keeps its answer until the network or the configured addresses change,
     * and re-probes on its own once a request turns out undeliverable.
     */
    private suspend fun getClients(): ChannelClients? {
      val config =
        ClientConfig(
          host = hostProvider.resolveHost(),
          headers = requestHeadersProvider.fetchRequestHeaders().map { it.name to it.value },
          bypassSsl = connection.getSslBypass(),
          clientCertAlias = connection.getClientCertAlias(),
        )

      synchronized(this) {
        clientCache
          ?.takeIf { config == cachedConfig }
          ?.let { return it }

        return clientFactory(config.host)
          ?.also {
            clientCache = it
            cachedConfig = config
          }
      }
    }

    private fun createClients(resolvedHost: Host?): ChannelClients? {
      // the host is handed in rather than read again here: the client has to be built for the very
      // host the cached config was keyed on, or a concurrent network change could pair one with the other
      val host = resolvedHost?.url
      val headers = requestHeadersProvider.fetchRequestHeaders()

      if (host.isNullOrBlank()) {
        return null
      }

      val client =
        ApiClient(
          host = host,
          session = session,
          connection = connection,
          requestHeaders = headers,
          context = context,
          interceptors = listOf(ConditionalCacheInterceptor(conditionalCache)),
        )

      val api =
        client
          .retrofit
          ?.create(AudiobookshelfApiClient::class.java)
          ?: return null

      return ChannelClients(api = api, http = client.httpClient)
    }

    internal data class ClientConfig(
      val host: Host?,
      val headers: List<Pair<String, String>>,
      val bypassSsl: Boolean,
      val clientCertAlias: String?,
    )

    internal data class ChannelClients(
      val api: AudiobookshelfApiClient,
      val http: OkHttpClient,
    )
  }
