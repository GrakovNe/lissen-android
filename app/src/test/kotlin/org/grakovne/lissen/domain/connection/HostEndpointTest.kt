package org.grakovne.lissen.domain.connection

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class HostEndpointTest {
  private fun endpointOf(input: String): HostEndpoint? = HostEndpoint.of(input)

  @Test
  fun `leaves a typed scheme as it is`() {
    assertEquals("https://sitename.org/", (endpointOf("https://sitename.org") as HostEndpoint.Explicit).normalized)
  }

  @Test
  fun `does not guess for a typed scheme`() {
    assertEquals(listOf("http://sitename.org/"), endpointOf("http://sitename.org")?.candidates)
  }

  @Test
  fun `lists the protected variant first without a scheme`() {
    assertEquals(listOf("https://sitename.org/", "http://sitename.org/"), endpointOf("sitename.org")?.candidates)
  }

  @Test
  fun `guesses for a bare local address`() {
    assertEquals(listOf("https://192.168.1.5:13378/", "http://192.168.1.5:13378/"), endpointOf("192.168.1.5:13378")?.candidates)
  }

  @Test
  fun `keeps the path of the address`() {
    assertEquals(
      listOf("https://sitename.org/audiobookshelf", "http://sitename.org/audiobookshelf"),
      endpointOf("sitename.org/audiobookshelf")?.candidates,
    )
  }

  @Test
  fun `tolerates surrounding spaces and a trailing slash`() {
    assertEquals("https://sitename.org/", (endpointOf("  https://sitename.org/  ") as HostEndpoint.Explicit).normalized)
  }

  @Test
  fun `is nothing for a blank input`() {
    assertNull(endpointOf("   "))
  }

  @Test
  fun `is nothing for a scheme without an address behind it`() {
    assertNull(endpointOf("https"))
  }
}
