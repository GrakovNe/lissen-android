package org.grakovne.lissen.channel.common

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.grakovne.lissen.channel.audiobookshelf.common.RouteProbe
import org.grakovne.lissen.channel.audiobookshelf.common.RouteProbe.Companion.REMOTE_TIMEOUT
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HostResolverTest {
  private val routeProbe = mockk<RouteProbe>()

  private val resolver = HostResolver(routeProbe)

  @Test
  fun `uses a typed scheme as it is without asking anything`() =
    runTest {
      coEvery { routeProbe.firstServingAddress(any(), any()) } returns null

      assertEquals("https://sitename.org/", resolver.resolve("https://sitename.org"))
    }

  @Test
  fun `falls back to the unprotected one when the protected one does not serve`() =
    runTest {
      val candidates = listOf("https://sitename.org/", "http://sitename.org/")
      coEvery { routeProbe.firstServingAddress(candidates, any()) } returns candidates.last()

      assertEquals("http://sitename.org/", resolver.resolve("sitename.org"))
    }

  @Test
  fun `is nothing when neither of the schemes serves`() =
    runTest {
      coEvery { routeProbe.firstServingAddress(any(), any()) } returns null

      assertNull(resolver.resolve("sitename.org"))
    }

  @Test
  fun `is nothing for a blank host`() =
    runTest {
      coEvery { routeProbe.firstServingAddress(any(), any()) } returns null

      assertNull(resolver.resolve("  "))
      coVerify(exactly = 0) { routeProbe.firstServingAddress(any(), any()) }
    }

  @Test
  fun `asks once for an address resolved before`() =
    runTest {
      val candidates = listOf("https://sitename.org/", "http://sitename.org/")
      coEvery { routeProbe.firstServingAddress(candidates, any()) } returns candidates.last()

      assertEquals("http://sitename.org/", resolver.resolve("sitename.org"))
      assertEquals("http://sitename.org/", resolver.resolve("sitename.org"))

      coVerify(exactly = 1) { routeProbe.firstServingAddress(candidates, any()) }
    }

  @Test
  fun `asks again when nothing answered before`() =
    runTest {
      coEvery { routeProbe.firstServingAddress(any(), any()) } returns null

      assertNull(resolver.resolve("sitename.org"))
      assertNull(resolver.resolve("sitename.org"))

      coVerify(exactly = 2) { routeProbe.firstServingAddress(any(), any()) }
    }

  @Test
  fun `asks again for a different address`() =
    runTest {
      coEvery { routeProbe.firstServingAddress(any(), any()) } answers { firstArg<List<String>>().first() }

      assertEquals("https://192.168.1.5:13378/", resolver.resolve("192.168.1.5:13378"))
      assertEquals("https://192.168.1.6:13378/", resolver.resolve("192.168.1.6:13378"))
    }
}
