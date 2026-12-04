package org.grakovne.lissen.channel.audiobookshelf

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.grakovne.lissen.channel.audiobookshelf.common.RouteProbe
import org.grakovne.lissen.common.NetworkService
import org.grakovne.lissen.domain.NetworkType
import org.grakovne.lissen.domain.connection.LocalUrl
import org.grakovne.lissen.persistence.preferences.ConnectionPreferences
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * Whether an address actually serves the server is covered by
 * [org.grakovne.lissen.channel.audiobookshelf.common.RouteProbeTest] against real servers. Here the
 * probe stands in for an answer so that the choosing, the fallback and - most importantly - how often
 * the probe is paid for can be tested on their own.
 */
class AudiobookshelfHostProviderTest {
  private val session = mockk<SessionPreferences>()
  private val connection = mockk<ConnectionPreferences>()
  private val networkService = mockk<NetworkService>()
  private val routeProbe = mockk<RouteProbe>()

  private lateinit var provider: AudiobookshelfHostProvider

  private val external = "https://external.example"

  @BeforeEach
  fun setUp() {
    every { session.getHost() } returns external
    every { connection.getLocalUrls() } returns emptyList()
    every { networkService.getCurrentNetworkType() } returns NetworkType.WIFI
    every { networkService.getNetworkGeneration() } returns 1L

    provider = AudiobookshelfHostProvider(session, connection, networkService, routeProbe)
  }

  @Test
  fun `returns null without a configured server`() {
    every { session.getHost() } returns null

    assertNull(runBlocking { provider.resolveHost() })
    assertNull(provider.provideHost())
  }

  @Test
  fun `serves the external server when no local addresses are configured`() {
    assertEquals(Host.external(external), runBlocking { provider.resolveHost() })

    coVerify(exactly = 0) { routeProbe.firstServing(any()) }
  }

  @Test
  fun `does not ask local addresses over cellular`() {
    every { connection.getLocalUrls() } returns listOf(localUrl("http://192.168.1.5:13378"))
    every { networkService.getCurrentNetworkType() } returns NetworkType.CELLULAR

    assertEquals(Host.external(external), runBlocking { provider.resolveHost() })

    coVerify(exactly = 0) { routeProbe.firstServing(any()) }
  }

  /**
   * A VPN is neither Wi-Fi nor cellular, and a Tailscale address is reachable over it even while the
   * phone is on mobile data - so the cellular shortcut must not apply to it.
   */
  @Test
  fun `asks local addresses over a vpn`() {
    val route = localUrl("http://100.100.100.100:13378")
    every { connection.getLocalUrls() } returns listOf(route)
    every { networkService.getCurrentNetworkType() } returns null
    serving(route)

    assertEquals(Host.internal(route.route), runBlocking { provider.resolveHost() })

    coVerify(exactly = 1) { routeProbe.firstServing(listOf(route)) }
  }

  @Test
  fun `uses the local address the server serves on`() {
    val route = localUrl("http://192.168.1.5:13378")
    every { connection.getLocalUrls() } returns listOf(route)
    serving(route)

    assertEquals(Host.internal(route.route), runBlocking { provider.resolveHost() })
  }

  @Test
  fun `falls back to the external server when no local address serves`() {
    every { connection.getLocalUrls() } returns listOf(localUrl("http://192.168.1.5:13378"))
    nothingServes()

    assertEquals(Host.external(external), runBlocking { provider.resolveHost() })
  }

  /**
   * The cost the whole cache exists to avoid: a probe per address before every single API call would
   * double the traffic at home and add a timeout to every request on a network where the address is
   * not reachable.
   */
  @Test
  fun `probes once and reuses the answer while the network stays the same`() {
    val route = localUrl("http://192.168.1.5:13378")
    every { connection.getLocalUrls() } returns listOf(route)
    serving(route)

    repeat(5) { runBlocking { provider.resolveHost() } }

    coVerify(exactly = 1) { routeProbe.firstServing(any()) }
  }

  @Test
  fun `probes again when the default network changed`() {
    val route = localUrl("http://192.168.1.5:13378")
    every { connection.getLocalUrls() } returns listOf(route)
    serving(route)

    runBlocking { provider.resolveHost() }
    every { networkService.getNetworkGeneration() } returns 2L
    runBlocking { provider.resolveHost() }

    coVerify(exactly = 2) { routeProbe.firstServing(any()) }
  }

  @Test
  fun `probes again when the configured addresses changed`() {
    every { connection.getLocalUrls() } returns listOf(localUrl("http://192.168.1.5:13378"))
    serving(null)

    runBlocking { provider.resolveHost() }
    every { connection.getLocalUrls() } returns listOf(localUrl("http://192.168.1.9:13378"))
    runBlocking { provider.resolveHost() }

    coVerify(exactly = 2) { routeProbe.firstServing(any()) }
  }

  /**
   * The network callback can lag behind reality, so a request that could not be delivered has to be
   * enough to make the choice again rather than keep failing on a host that is gone.
   */
  @Test
  fun `probes again after a request could not be delivered`() {
    val route = localUrl("http://192.168.1.5:13378")
    every { connection.getLocalUrls() } returns listOf(route)
    serving(route)

    runBlocking { provider.resolveHost() }
    provider.invalidateHost()
    runBlocking { provider.resolveHost() }

    coVerify(exactly = 2) { routeProbe.firstServing(any()) }
  }

  @Test
  fun `invalidating without a chosen host is a no-op`() {
    provider.invalidateHost()

    coVerify(exactly = 0) { routeProbe.firstServing(any()) }
  }

  @Test
  fun `serves the chosen host synchronously, for playback and the oauth callback`() {
    val route = localUrl("http://192.168.1.5:13378")
    every { connection.getLocalUrls() } returns listOf(route)
    serving(route)

    runBlocking { provider.resolveHost() }

    assertEquals(Host.internal(route.route), provider.provideHost())
  }

  @Test
  fun `serves the external server synchronously before anything was asked`() {
    every { connection.getLocalUrls() } returns listOf(localUrl("http://192.168.1.5:13378"))

    assertEquals(Host.external(external), provider.provideHost())
  }

  /**
   * Walking out of range of the server while listening must not keep building stream URIs for an
   * address that is no longer reachable: the invalidation has to be visible to the synchronous read too.
   */
  @Test
  fun `serves the external server synchronously once the local choice was invalidated`() {
    val route = localUrl("http://192.168.1.5:13378")
    every { connection.getLocalUrls() } returns listOf(route)
    serving(route)
    runBlocking { provider.resolveHost() }

    provider.invalidateHost()

    assertEquals(Host.external(external), provider.provideHost())
  }

  /**
   * The synchronous read cannot probe, so it has to notice a network change on its own: otherwise the
   * next track keeps being built for an address that is no longer reachable.
   */
  @Test
  fun `serves the external server synchronously after the network changed`() {
    val route = localUrl("http://192.168.1.5:13378")
    every { connection.getLocalUrls() } returns listOf(route)
    serving(route)
    runBlocking { provider.resolveHost() }
    assertEquals(Host.internal(route.route), provider.provideHost())

    every { networkService.getNetworkGeneration() } returns 2L

    assertEquals(Host.external(external), provider.provideHost())
  }

  @Test
  fun `drops the local address once it stops serving`() {
    val route = localUrl("http://192.168.1.5:13378")
    every { connection.getLocalUrls() } returns listOf(route)
    serving(route)
    runBlocking { provider.resolveHost() }

    every { networkService.getNetworkGeneration() } returns 2L
    nothingServes()

    assertEquals(Host.external(external), runBlocking { provider.resolveHost() })
    assertEquals(Host.external(external), provider.provideHost())
  }

  private fun serving(route: LocalUrl?) {
    coEvery { routeProbe.firstServing(any()) } returns route
  }

  private fun nothingServes() {
    serving(null)
  }

  private fun localUrl(route: String) = LocalUrl(route = route)
}
