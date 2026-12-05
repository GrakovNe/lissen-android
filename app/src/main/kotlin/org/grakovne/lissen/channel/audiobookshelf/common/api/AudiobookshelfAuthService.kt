package org.grakovne.lissen.channel.audiobookshelf.common.api

import android.content.Context
import android.content.Intent
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import org.grakovne.lissen.channel.audiobookshelf.common.client.AudiobookshelfApiClient
import org.grakovne.lissen.channel.audiobookshelf.common.converter.AuthMethodResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.converter.LoginResponseConverter
import org.grakovne.lissen.channel.audiobookshelf.common.model.auth.AuthMethodResponse
import org.grakovne.lissen.channel.audiobookshelf.common.model.user.CredentialsLoginRequest
import org.grakovne.lissen.channel.audiobookshelf.common.model.user.LoggedUserResponse
import org.grakovne.lissen.channel.audiobookshelf.common.oauth.AuthClient
import org.grakovne.lissen.channel.audiobookshelf.common.oauth.AuthHost
import org.grakovne.lissen.channel.audiobookshelf.common.oauth.AuthScheme
import org.grakovne.lissen.channel.common.ApiClient
import org.grakovne.lissen.channel.common.AuthData
import org.grakovne.lissen.channel.common.AuthData.Companion.empty
import org.grakovne.lissen.channel.common.Authorized
import org.grakovne.lissen.channel.common.AuthorizedAuthData
import org.grakovne.lissen.channel.common.ChannelAuthService
import org.grakovne.lissen.channel.common.HostResolver
import org.grakovne.lissen.channel.common.OAuthContextCache
import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.channel.common.createOkHttpClient
import org.grakovne.lissen.channel.common.randomPkce
import org.grakovne.lissen.common.moshi
import org.grakovne.lissen.domain.UserAccount
import org.grakovne.lissen.persistence.preferences.ConnectionPreferences
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import timber.log.Timber
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AudiobookshelfAuthService
  @Inject
  constructor(
    @param:ApplicationContext private val context: Context,
    private val loginResponseConverter: LoginResponseConverter,
    private val requestHeadersProvider: RequestHeadersProvider,
    private val session: SessionPreferences,
    private val connection: ConnectionPreferences,
    private val contextCache: OAuthContextCache,
    private val authMethodResponseConverter: AuthMethodResponseConverter,
    private val hostResolver: HostResolver,
  ) : ChannelAuthService(session) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override suspend fun authorize(
      host: String,
      username: String,
      password: String,
      onSuccess: suspend (Authorized) -> Unit,
    ): OperationResult<UserAccount> {
      Timber.d("Authorizing with credentials for $host")

      val resolved = hostResolver.resolve(host) ?: return OperationResult.Error(OperationError.InvalidCredentialsHost)

      lateinit var apiService: AudiobookshelfApiClient

      try {
        val apiClient =
          ApiClient(
            host = resolved,
            session = session,
            connection = connection,
            requestHeaders = requestHeadersProvider.fetchRequestHeaders(),
            context = context,
          )

        apiService = apiClient.retrofit
          ?.create(AudiobookshelfApiClient::class.java)
          ?: return OperationResult.Error(OperationError.InternalError)
      } catch (e: Exception) {
        Timber.e("Unable to build API client for $host due to: ${e.message}")
        return OperationResult.Error(OperationError.InternalError)
      }

      val response: OperationResult<LoggedUserResponse> =
        safeApiCall(connection, ConditionalCache()) { apiService.login(CredentialsLoginRequest(username, password)) }

      return response
        .foldAsync(
          onSuccess = {
            loginResponseConverter
              .apply(it)
              .also { onSuccess(Authorized(host = resolved, account = it)) }
              .let { OperationResult.Success(it) }
          },
          onFailure = { OperationResult.Error(it.code) },
        )
    }

    override suspend fun fetchAuthMethods(host: String): OperationResult<AuthorizedAuthData> {
      Timber.d("Fetching auth methods for $host")
      return withContext(Dispatchers.IO) {
        val resolved =
          hostResolver.resolve(host)
            ?: return@withContext OperationResult.Success(AuthorizedAuthData(empty, host))

        try {
          val url =
            resolved
              .toUri()
              .buildUpon()
              .appendEncodedPath("status")
              .build()

          val client =
            createOkHttpClient(
              requestHeaders = connection.getCustomHeaders(),
              session = session,
              connection = connection,
              context = context,
            )
          val request =
            Request
              .Builder()
              .url(url.toString())
              .get()
              .build()
          val response = client.newCall(request).execute()

          if (!response.isSuccessful) {
            response.close()
            return@withContext OperationResult.Success(AuthorizedAuthData(empty, resolved))
          }

          val body = response.body.string()

          val authMethod =
            moshi
              .adapter(AuthMethodResponse::class.java)
              .fromJson(body)
              ?: return@withContext OperationResult.Success(AuthorizedAuthData(empty, resolved))

          val converted = authMethodResponseConverter.apply(authMethod)
          OperationResult.Success(AuthorizedAuthData(converted, resolved))
        } catch (e: Exception) {
          Timber.w("Unable to fetch auth methods, falling back to empty due to: ${e.message}")
          OperationResult.Success(AuthorizedAuthData(empty, resolved))
        }
      }
    }

    override suspend fun startOAuth(
      host: String,
      onSuccess: () -> Unit,
      onFailure: (OperationError) -> Unit,
    ) {
      Timber.d("Starting OAuth flow for $host")

      val resolved =
        hostResolver.resolve(host)
          ?: run {
            onFailure(OperationError.InvalidCredentialsHost)
            return
          }

      // the callback runs in another activity, and the session must not carry a scheme that is not proven yet
      contextCache.storeHost(resolved)

      val pkce = randomPkce()
      contextCache.storePkce(pkce)

      val url =
        resolved
          .toUri()
          .buildUpon()
          .appendEncodedPath("auth/openid/")
          .appendQueryParameter("code_challenge", pkce.challenge)
          .appendQueryParameter("code_challenge_method", "S256")
          .appendQueryParameter("redirect_uri", "$AuthScheme://$AuthHost")
          .appendQueryParameter("client_id", AuthClient)
          .appendQueryParameter("response_type", "code")
          .appendQueryParameter("state", pkce.state)
          .build()

      val request =
        Request
          .Builder()
          .url(url.toString())
          .get()
          .build()

      createOkHttpClient(requestHeaders = connection.getCustomHeaders(), session = session, connection = connection, context = context)
        .newBuilder()
        .followRedirects(false)
        .build()
        .newCall(request)
        .enqueue(
          object : Callback {
            override fun onFailure(
              call: Call,
              e: IOException,
            ) {
              Timber.e(e, "OAuth flow failed for $host")
              onFailure(examineError(e.message ?: ""))
            }

            override fun onResponse(
              call: Call,
              response: Response,
            ) {
              response.use {
                Timber.d("OAuth redirect received from ABS: status=${response.code}")

                if (response.code != 302) {
                  val body =
                    try {
                      response.body.string()
                    } catch (ex: IOException) {
                      ex.message ?: ""
                    }
                  onFailure(examineError(body))
                  return
                }

                val location =
                  response
                    .header("Location")
                    ?: kotlin.run {
                      onFailure(examineError("invalid_redirect"))
                      return
                    }

                try {
                  val cookieHeaders: List<String> = response.headers("Set-Cookie")
                  contextCache.storeCookies(cookieHeaders)

                  onSuccess()
                  forwardAuthRequest(location)
                } catch (ex: Exception) {
                  Timber.e("Unable to process OAuth redirect due to: ${ex.message}")
                  onFailure(examineError(ex.message ?: ""))
                }
              }
            }
          },
        )
    }

    fun forwardAuthRequest(url: String) {
      val customTabsIntent = CustomTabsIntent.Builder().build()
      customTabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_NO_HISTORY or Intent.FLAG_ACTIVITY_NEW_TASK)
      customTabsIntent.launchUrl(context, url.toUri())
    }

    override suspend fun exchangeToken(
      code: String,
      onSuccess: suspend (Authorized) -> Unit,
      onFailure: (String) -> Unit,
    ) {
      val host = contextCache.readHost()

      if (host.isEmpty()) {
        Timber.e("OAuth token exchange has no server to talk to")
        onFailure("invalid_host")
        return
      }

      val pkce = contextCache.readPkce()
      val cookie = contextCache.readCookies()

      contextCache.clearPkce()
      contextCache.clearCookies()
      contextCache.clearHost()

      val callbackUrl =
        host
          .toUri()
          .buildUpon()
          .appendEncodedPath("auth/openid/callback")
          .appendQueryParameter("state", pkce.state)
          .appendQueryParameter("code", code)
          .appendQueryParameter("code_verifier", pkce.verifier)
          .build()

      val client =
        createOkHttpClient(requestHeaders = connection.getCustomHeaders(), session = session, connection = connection, context = context)

      val request =
        Request
          .Builder()
          .url(callbackUrl.toString())
          .addHeader("Cookie", cookie)
          .build()

      client
        .newCall(request)
        .enqueue(
          object : Callback {
            override fun onFailure(
              call: Call,
              e: IOException,
            ) {
              Timber.e(e, "OAuth callback request failed for $host")
              onFailure(e.message ?: "")
            }

            override fun onResponse(
              call: Call,
              response: Response,
            ) {
              val raw =
                response
                  .body
                  .string()

              val user =
                try {
                  moshi
                    .adapter(LoggedUserResponse::class.java)
                    .fromJson(raw)
                    ?.let { loginResponseConverter.apply(it) }
                    ?.let { Authorized(host = host, account = it) }
                    ?: run {
                      Timber.e("OAuth token exchange returned an empty or unparseable user payload for $host (status=${response.code})")
                      onFailure("empty_user")
                      return
                    }
                } catch (ex: Exception) {
                  Timber.e("Unable to get User data from response: $ex")
                  onFailure(ex.message ?: "")
                  return
                }

              scope.launch { onSuccess(user) }
            }
          },
        )
    }
  }
