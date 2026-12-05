package org.grakovne.lissen.domain.connection

import org.grakovne.lissen.common.moshi
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LocalUrlTest {
  @Test
  fun `empty creates a blank LocalUrl`() {
    val url = LocalUrl.empty()

    assertEquals("", url.route)
  }

  @Test
  fun `reads an address saved by an older version that also stored a network name`() {
    val adapter = moshi.adapter(LocalUrl::class.java)

    val saved = adapter.fromJson("""{"ssid":"HomeWifi","route":"http://192.168.1.5:13378/"}""")

    assertEquals("http://192.168.1.5:13378/", saved?.route)
  }

  @Test
  fun `clean keeps a well-formed route intact aside from the trailing slash`() {
    val result = LocalUrl(route = "http://10.0.0.1").clean()

    assertEquals("http://10.0.0.1/", result.route)
  }

  @Test
  fun `clean leaves a bare host route schemeless so probing can decide it`() {
    val result = LocalUrl(route = "10.0.0.1:8080").clean()

    assertEquals("10.0.0.1:8080", result.route)
  }

  @Test
  fun `an endpoint lists a bare host both ways, protected first`() {
    val endpoint = LocalUrl(route = "10.0.0.1:8080").hostEndpoint()

    assertEquals(listOf("https://10.0.0.1:8080/", "http://10.0.0.1:8080/"), endpoint?.candidates)
  }

  @Test
  fun `clean preserves an existing https scheme`() {
    val result = LocalUrl(route = "https://10.0.0.1:8080").clean()

    assertEquals("https://10.0.0.1:8080/", result.route)
  }

  @Test
  fun `clean trims whitespace around the route`() {
    val result = LocalUrl(route = "  http://10.0.0.1  ").clean()

    assertEquals("http://10.0.0.1/", result.route)
  }

  @Test
  fun `clean strips non-printable characters from the route`() {
    val result = LocalUrl(route = "http://10.0.0.1\n").clean()

    assertEquals("http://10.0.0.1/", result.route)
  }
}
