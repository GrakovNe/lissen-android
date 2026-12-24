package org.grakovne.lissen.channel.audiobookshelf.common.api

import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.persistence.preferences.ConnectionPreferences
import retrofit2.Response
import timber.log.Timber
import java.io.IOException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlin.coroutines.cancellation.CancellationException

private const val HTTP_NOT_MODIFIED = 304

/**
 * Every endpoint goes through here. A [Cacheable] request is served from [cache] on a 304 and
 * replaces the entry on a 200 that carries an ETag. Transport failures become [OperationResult.Error].
 */
suspend fun <T> safeApiCall(
  connection: ConnectionPreferences,
  cache: ConditionalCache,
  apiCall: suspend () -> Response<T>,
): OperationResult<T> = safeApiCallInternal(connection, cache, apiCall, allowEmptyBody = false)

suspend fun safeApiCallVoid(
  connection: ConnectionPreferences,
  cache: ConditionalCache,
  apiCall: suspend () -> Response<Unit>,
): OperationResult<Unit> = safeApiCallInternal(connection, cache, apiCall, allowEmptyBody = true)

private suspend fun <T> safeApiCallInternal(
  connection: ConnectionPreferences,
  cache: ConditionalCache,
  apiCall: suspend () -> Response<T>,
  allowEmptyBody: Boolean,
): OperationResult<T> =
  try {
    val first = apiCall.invoke()
    val request = first.raw().request
    val conditional = request.tag(Cacheable::class.java) != null
    val key = conditionalCacheKey(request)

    // evicted between sending the validator and reading it back: retry without a validator
    val evicted = conditional && first.code() == HTTP_NOT_MODIFIED && cache.value<Any?>(key) == null
    val response = if (evicted) apiCall.invoke() else first

    if (response.isSuccessful || response.code() == HTTP_NOT_MODIFIED) {
      mapResponse(response, key, conditional, cache, allowEmptyBody)
    } else {
      response.errorBody()?.close()
      errorForCode(response.code())
    }
  } catch (e: SSLHandshakeException) {
    Timber.e("SSL handshake failed: $e")
    sslError(connection)
  } catch (e: SSLPeerUnverifiedException) {
    Timber.e("SSL peer unverified: $e")
    sslError(connection)
  } catch (e: IOException) {
    Timber.e("Unable to make network api call due to: $e")
    OperationResult.Error(OperationError.NetworkError)
  } catch (e: CancellationException) {
    Timber.d("Api call was cancelled. Skipping")
    // cancellation must propagate
    throw e
  } catch (e: Exception) {
    Timber.e("Unable to make network api call due to: $e")
    OperationResult.Error(OperationError.InternalError)
  }

private fun <T> mapResponse(
  response: Response<T>,
  key: String,
  conditional: Boolean,
  cache: ConditionalCache,
  allowEmptyBody: Boolean,
): OperationResult<T> {
  if (response.code() == HTTP_NOT_MODIFIED) {
    return cache
      .value<T>(key)
      ?.let { OperationResult.Success(it) }
      ?: OperationResult.Error(OperationError.InternalError)
  }

  val body = response.body()

  @Suppress("UNCHECKED_CAST")
  return when {
    body != null -> {
      val etag = response.headers()["ETag"]
      // without a validator the entry could never answer a 304
      if (conditional && etag != null) cache.put(key, body, etag)
      OperationResult.Success(body)
    }

    !conditional && (response.code() == 204 || response.code() == 205 || (response.code() in 200..299 && allowEmptyBody)) -> {
      OperationResult.Success(Unit as T)
    }

    else -> {
      Timber.w("Successful response without a body for ${response.raw().request.url.encodedPath}")
      OperationResult.Error(OperationError.InternalError)
    }
  }
}

private fun <R> sslError(connection: ConnectionPreferences): OperationResult<R> =
  if (connection.getClientCertAlias() != null) {
    OperationResult.Error(OperationError.ClientCertificateError)
  } else {
    OperationResult.Error(OperationError.NetworkError)
  }

private fun <R> errorForCode(code: Int): OperationResult<R> =
  when (code) {
    401, 403 -> OperationResult.Error(OperationError.Unauthorized)
    404 -> OperationResult.Error(OperationError.NotFoundError)
    else -> OperationResult.Error(OperationError.InternalError)
  }
