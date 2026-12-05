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
  companion object {
    fun empty() = LocalUrl("")
  }

  fun hostCandidates(): List<String> = HostEndpoint.of(route)?.candidates.orEmpty()

  // a schemeless route is kept bare, so probing decides the scheme of it
  fun clean(): LocalUrl = copy(route = HostEndpoint.of(route)?.normalized.orEmpty())

  fun isReachable(): Boolean = hostCandidates().isNotEmpty()
}
