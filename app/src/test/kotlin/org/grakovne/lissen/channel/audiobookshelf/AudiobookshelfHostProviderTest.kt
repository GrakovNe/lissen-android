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
 * Asking the addresses is covered by [org.grakovne.lissen.channel.audiobookshelf.common.RouteProbeTest]
 * against real servers; here the probe stands in for an answer so the choosing and the fallback can be
 * tested on their own.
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

    coVerify(exactly = 0) { routeProbe.firstAnswering(any()) }
  }

  @Test
  fun `does not ask local addresses over cellular`() {
    every { connection.getLocalUrls() } returns listOf(localUrl("http://192.168.1.5:13378"))
    every { networkService.getCurrentNetworkType() } returns NetworkType.CELLULAR

    assertEquals(Host.external(external), runBlocking { provider.resolveHost() })

    coVerify(exactly = 0) { routeProbe.firstAnswering(any()) }
  }

  @Test
  fun `uses the local address the server answers on`() {
    val route = localUrl("http://192.168.1.5:13378")
    every { connection.getLocalUrls() } returns listOf(route)
    answering(route)

    assertEquals(Host.internal(route.route), runBlocking { provider.resolveHost() })
  }

  @Test
  fun `falls back to the external server when no local address answers`() {
    every { connection.getLocalUrls() } returns listOf(localUrl("http://192.168.1.5:13378"))
    nothingAnswers()

    assertEquals(Host.external(external), runBlocking { provider.resolveHost() })
  }

  @Test
  fun `serves the last answer synchronously, for playback and the oauth callback`() {
    val route = localUrl("http://192.168.1.5:13378")
    every { connection.getLocalUrls() } returns listOf(route)
    answering(route)

    runBlocking { provider.resolveHost() }

    assertEquals(Host.internal(route.route), provider.provideHost())
  }

  @Test
  fun `serves the external server synchronously before anything was asked`() {
    every { connection.getLocalUrls() } returns listOf(localUrl("http://192.168.1.5:13378"))

    assertEquals(Host.external(external), provider.provideHost())
  }

  @Test
  fun `drops the local address once it stops answering`() {
    val route = localUrl("http://192.168.1.5:13378")
    every { connection.getLocalUrls() } returns listOf(route)
    answering(route)
    runBlocking { provider.resolveHost() }

    nothingAnswers()

    assertEquals(Host.external(external), runBlocking { provider.resolveHost() })
    assertEquals(Host.external(external), provider.provideHost())
  }

  private fun answering(route: LocalUrl) {
    coEvery { routeProbe.firstAnswering(any()) } returns route
  }

  private fun nothingAnswers() {
    coEvery { routeProbe.firstAnswering(any()) } returns null
  }

  private fun localUrl(route: String) = LocalUrl(route = route)
}
