package org.grakovne.lissen.domain.connection

import androidx.annotation.Keep
import com.squareup.moshi.JsonClass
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

    private fun String.cleanUrl(): String {
      val validCharacters = Regex("[\\x20-\\x7E]")
      val trimmed =
        this
          .filter { validCharacters.matches(it.toString()) }
          .trim()

      // an empty address must stay empty: fixUriScheme would turn it into a bare "http://", which
      // reads as configured but can only ever fail
      if (trimmed.isEmpty()) return trimmed

      return trimmed.fixUriScheme()
    }
  }
}
