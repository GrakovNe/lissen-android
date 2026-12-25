package org.grakovne.lissen.channel.common

import io.mockk.mockk
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import retrofit2.Retrofit

class UnitConverterFactoryTest {
  private val factory = UnitConverterFactory()
  private val retrofit = mockk<Retrofit>()

  @Test
  fun `converts any body for Unit to Unit`() {
    val converter = factory.responseBodyConverter(Unit::class.java, emptyArray(), retrofit)

    assertEquals(Unit, converter?.convert("".toResponseBody()))
  }

  @Test
  fun `declines non-Unit types`() {
    assertNull(factory.responseBodyConverter(String::class.java, emptyArray(), retrofit))
  }
}
