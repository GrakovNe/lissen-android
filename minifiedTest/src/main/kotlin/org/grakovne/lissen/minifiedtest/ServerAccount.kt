package org.grakovne.lissen.minifiedtest

import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

data class ServerBook(
  val id: String,
  val title: String,
)

data class ServerProgress(
  val isFinished: Boolean,
  val currentTime: Double,
  val lastUpdate: Long,
  val finishedAt: Long?,
)

class ServerAccount private constructor(
  private val host: String,
  private val token: String,
  private val defaultLibraryId: String,
) {
  /** The other tests open the first book, on parallel shards of this account; needs two books. */
  fun lastBookByTitle(): ServerBook {
    val item =
      JSONObject(get("/api/libraries/$defaultLibraryId/items?sort=media.metadata.title&desc=1&limit=1"))
        .getJSONArray("results")
        .getJSONObject(0)
    return ServerBook(id = item.getString("id"), title = item.getJSONObject("media").getJSONObject("metadata").getString("title"))
  }

  fun progress(itemId: String): ServerProgress {
    val json = JSONObject(get("/api/me/progress/$itemId"))
    return ServerProgress(
      isFinished = json.getBoolean("isFinished"),
      currentTime = json.getDouble("currentTime"),
      lastUpdate = json.getLong("lastUpdate"),
      finishedAt = json.optLong("finishedAt").takeIf { it > 0 },
    )
  }

  /** A position change in the same request as the mark unfinishes it. */
  fun finishAt(
    itemId: String,
    currentTime: Double,
  ) {
    patch("/api/me/progress/$itemId", """{"currentTime":$currentTime}""")
    patch("/api/me/progress/$itemId", """{"isFinished":true}""")
  }

  /** Dropping the mark resets the position, so the position goes in a second request. */
  fun unfinishAt(
    itemId: String,
    currentTime: Double,
  ) {
    patch("/api/me/progress/$itemId", """{"isFinished":false}""")
    patch("/api/me/progress/$itemId", """{"currentTime":$currentTime}""")
  }

  private fun request(path: String) = Request.Builder().url(host + path).header("Authorization", "Bearer $token")

  private fun get(path: String): String = request(path).build().send()

  private fun patch(
    path: String,
    body: String,
  ) {
    request(path).patch(body.toRequestBody(JSON)).build().send()
  }

  companion object {
    private val JSON = "application/json".toMediaType()

    private const val MAX_QUOTA_WAIT_SECONDS = 600L

    private val client = OkHttpClient()

    private fun Request.send(): String =
      client.newCall(this).execute().use { response ->
        val body = response.body.string()
        if (!response.isSuccessful) throw AssertionError("$method $url failed with ${response.code}: $body")
        body
      }

    private fun loginRequest(): Request {
      val body = JSONObject().put("username", E2E_USERNAME).put("password", E2E_PASSWORD).toString()
      return Request
        .Builder()
        .url("${E2E_HOST.trimEnd('/')}/login")
        .post(body.toRequestBody(JSON))
        .build()
    }

    /** Sleeps until the next quota window if the server rejects logins as too many; false if it does not. */
    fun awaitLoginQuota(): Boolean {
      val resetSeconds =
        try {
          client.newCall(loginRequest()).execute().use { response ->
            if (response.code != 429) return false
            (response.header("RateLimit-Reset") ?: response.header("Retry-After"))?.toLongOrNull()
          }
        } catch (ex: IOException) {
          Log.w(E2E_TAG, "could not check the login quota", ex)
          return false
        }
      val waitSeconds = (resetSeconds ?: MAX_QUOTA_WAIT_SECONDS).coerceIn(1, MAX_QUOTA_WAIT_SECONDS)
      Log.w(E2E_TAG, "the server login quota is used up, waiting ${waitSeconds}s")
      Thread.sleep((waitSeconds + 1) * 1_000)
      return true
    }

    fun login(): ServerAccount {
      val host = E2E_HOST.trimEnd('/')
      val json =
        JSONObject(
          try {
            loginRequest().send()
          } catch (ex: AssertionError) {
            if (!awaitLoginQuota()) throw ex
            loginRequest().send()
          },
        )
      return ServerAccount(
        host = host,
        token = json.getJSONObject("user").getString("accessToken"),
        defaultLibraryId = json.getString("userDefaultLibraryId"),
      )
    }
  }
}
