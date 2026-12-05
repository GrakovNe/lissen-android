package org.grakovne.lissen.domain.connection

import androidx.annotation.Keep
import com.squareup.moshi.JsonClass
import java.util.UUID

@Keep
@JsonClass(generateAdapter = true)
data class LocalUrl(
  val route: String,
  val id: UUID = UUID.randomUUID(),
) {
  // an address is what was typed, minus what an address cannot hold
  fun hostEndpoint(): HostEndpoint? = HostEndpoint.of(route.replace(UNPRINTABLE, ""))

  // a schemeless address is kept as it was typed, so probing decides its scheme
  fun clean(): LocalUrl = copy(route = hostEndpoint()?.normalized.orEmpty())

  fun isReachable(): Boolean = hostEndpoint() != null

  companion object {
    fun empty() = LocalUrl("")

    private val UNPRINTABLE = Regex("[^\\u0020-\\u007E]")
  }
}
