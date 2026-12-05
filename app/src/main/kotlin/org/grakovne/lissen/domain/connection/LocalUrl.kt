package org.grakovne.lissen.domain.connection

import androidx.annotation.Keep
import com.squareup.moshi.JsonClass
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.grakovne.lissen.domain.fixUriScheme
import java.util.UUID

@Keep
@JsonClass(generateAdapter = true)
data class LocalUrl(
  val route: String,
  val id: UUID = UUID.randomUUID(),
) {
  companion object {
    fun empty() = LocalUrl("")

    fun LocalUrl.clean(): LocalUrl = this.copy(route = this.route.cleanUrl())

    fun LocalUrl.isReachable(): Boolean = this.route.toHttpUrlOrNull() != null

    private fun String.cleanUrl(): String {
      val validCharacters = Regex("[\\x20-\\x7E]")
      val trimmed =
        this
          .filter { validCharacters.matches(it.toString()) }
          .trim()

      // an address without a scheme stays as it is, so it is not reachable and is never stored
      if (!trimmed.startsWith("http://", true) && !trimmed.startsWith("https://", true)) return trimmed

      return trimmed.fixUriScheme()
    }
  }
}
