package org.grakovne.lissen.channel.audiobookshelf

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.grakovne.lissen.channel.audiobookshelf.common.RouteProbe
import org.grakovne.lissen.common.NetworkService
import org.grakovne.lissen.domain.connection.LocalUrl
import org.grakovne.lissen.persistence.preferences.ConnectionPreferences
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class AudiobookshelfHostProviderTest {
  private val session = mockk<SessionPreferences>()
  private val connection = mockk<ConnectionPreferences>()
  private val networkService = mockk<NetworkService>()
  private val routeProbe = mockk<RouteProbe>()

  private lateinit var provider: AudiobookshelfHostProvider

  private val external = "https://external.example"
  private val route = LocalUrl(route = "http://192.168.1.5:13378/")

  // the address the probe reports back is the one used, not the route as it was typed
  private val served = "http://192.168.1.5:13378/"

  @BeforeEach
  fun setUp() {
    every { session.getHost() } returns external
    every { connection.getLocalUrls() } returns listOf(route)
    every { networkService.reachesPrivateAddresses() } returns true
    every { networkService.getNetworkGeneration() } returns 1L
    serving(served)

    provider = AudiobookshelfHostProvider(session, connection, networkService, routeProbe)
  }

  @Test
  fun `returns null without a configured server`() {
    every { session.getHost() } returns null

    assertNull(resolveHost())
    assertNull(provider.provideHost())
  }

  @Test
  fun `serves the external server when no local addresses are configured`() {
    every { connection.getLocalUrls() } returns emptyList()

    assertEquals(Host.external(external), resolveHost())
    assertProbed(times = 0)
  }

  @Test
  fun `does not ask local addresses on a network that cannot reach them`() {
    every { networkService.reachesPrivateAddresses() } returns false

    assertEquals(Host.external(external), resolveHost())
    assertProbed(times = 0)
  }

  @Test
  fun `uses the local address the server serves on`() {
    assertEquals(Host.internal(served), resolveHost())
  }

  @Test
  fun `uses the scheme the probe settled on rather than the typed one`() {
    val bare = LocalUrl(route = "192.168.1.5:13378")
    every { connection.getLocalUrls() } returns listOf(bare)
    serving("https://192.168.1.5:13378/")

    assertEquals(Host.internal("https://192.168.1.5:13378/"), resolveHost())
  }

  @Test
  fun `falls back to the external server when no local address serves`() {
    serving(null)

    assertEquals(Host.external(external), resolveHost())
  }

  @Test
  fun `probes once while the network stays the same`() {
    repeat(5) { resolveHost() }

    assertProbed(times = 1)
  }

  @Test
  fun `shares one probe between concurrent requests`() =
    runTest {
      val answer = CompletableDeferred<String?>()
      coEvery { routeProbe.firstServing(any()) } coAnswers { answer.await() }

      val requests = List(5) { async { provider.resolveHost() } }
      testScheduler.advanceUntilIdle()
      answer.complete(served)

      assertEquals(List(5) { Host.internal(served) }, requests.awaitAll())
      assertProbed(times = 1)
    }

  @Test
  fun `probes again when the default network changed`() {
    resolveHost()
    every { networkService.getNetworkGeneration() } returns 2L
    resolveHost()

    assertProbed(times = 2)
  }

  @Test
  fun `probes again when the configured addresses changed`() {
    resolveHost()
    every { connection.getLocalUrls() } returns listOf(LocalUrl(route = "http://192.168.1.9:13378/"))
    resolveHost()

    assertProbed(times = 2)
  }

  @Test
  fun `probes again after a request over the internal host could not be delivered`() {
    resolveHost()
    provider.invalidateInternalHost()
    resolveHost()

    assertProbed(times = 2)
  }

  @Test
  fun `keeps the external host after a request over it could not be delivered`() {
    serving(null)

    resolveHost()
    provider.invalidateInternalHost()
    resolveHost()

    assertProbed(times = 1)
  }

  @Test
  fun `probes again after the host was invalidated`() {
    serving(null)

    resolveHost()
    provider.invalidateHost()
    resolveHost()

    assertProbed(times = 2)
  }

  @Test
  fun `serves the resolved host synchronously`() {
    resolveHost()

    assertEquals(Host.internal(route.route), provider.provideHost())
  }

  @Test
  fun `serves the external server synchronously before anything was resolved`() {
    assertEquals(Host.external(external), provider.provideHost())
    assertProbed(times = 0)
  }

  @Test
  fun `serves the external server synchronously once the internal host was invalidated`() {
    resolveHost()

    provider.invalidateInternalHost()

    assertEquals(Host.external(external), provider.provideHost())
  }

  @Test
  fun `serves the external server synchronously after the network changed`() {
    resolveHost()

    every { networkService.getNetworkGeneration() } returns 2L

    assertEquals(Host.external(external), provider.provideHost())
  }

  @Test
  fun `serves the external server synchronously after the address was removed`() {
    resolveHost()

    every { connection.getLocalUrls() } returns emptyList()

    assertEquals(Host.external(external), provider.provideHost())
  }

  @Test
  fun `drops the local address once it stops serving`() {
    resolveHost()

    every { networkService.getNetworkGeneration() } returns 2L
    serving(null)

    assertEquals(Host.external(external), resolveHost())
    assertEquals(Host.external(external), provider.provideHost())
  }

  private fun resolveHost(): Host? = runBlocking { provider.resolveHost() }

  private fun serving(address: String?) {
    coEvery { routeProbe.firstServing(any()) } returns address
  }

  private fun assertProbed(times: Int) {
    coVerify(exactly = times) { routeProbe.firstServing(any()) }
  }
}
