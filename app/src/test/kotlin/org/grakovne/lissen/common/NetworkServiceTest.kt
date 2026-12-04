package org.grakovne.lissen.common

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import io.mockk.every
import io.mockk.mockk
import org.grakovne.lissen.domain.NetworkType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class NetworkServiceTest {
  private val connectivityManager = mockk<ConnectivityManager>(relaxed = true)
  private val context =
    mockk<Context> {
      every { getSystemService(Context.CONNECTIVITY_SERVICE) } returns connectivityManager
      every { applicationContext } returns this
    }

  private lateinit var networkService: NetworkService

  @BeforeEach
  fun setUp() {
    networkService = NetworkService(context)
  }

  private fun capabilities(
    wifi: Boolean = false,
    cellular: Boolean = false,
    internet: Boolean = true,
  ) = mockk<NetworkCapabilities> {
    every { hasTransport(NetworkCapabilities.TRANSPORT_WIFI) } returns wifi
    every { hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) } returns cellular
    every { hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) } returns internet
  }

  @Nested
  inner class Availability {
    @Test
    fun `no active network means no connectivity`() {
      every { connectivityManager.activeNetwork } returns null

      assertFalse(networkService.isNetworkAvailable())
    }

    @Test
    fun `missing capabilities mean no connectivity`() {
      val network = mockk<Network>()
      every { connectivityManager.activeNetwork } returns network
      every { connectivityManager.getNetworkCapabilities(network) } returns null

      assertFalse(networkService.isNetworkAvailable())
    }

    @Test
    fun `internet capability means connectivity`() {
      val network = mockk<Network>()
      every { connectivityManager.activeNetwork } returns network
      every { connectivityManager.getNetworkCapabilities(network) } returns capabilities()

      assertTrue(networkService.isNetworkAvailable())
    }
  }

  @Nested
  inner class DefaultNetworkTracking {
    private fun network(handle: Long) = mockk<Network> { every { networkHandle } returns handle }

    private fun capabilities(validated: Boolean) =
      mockk<NetworkCapabilities> { every { hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) } returns validated }

    @Test
    fun `losing the default network means offline`() {
      val wifi = network(1L)

      networkService.defaultNetworkCallback.onAvailable(wifi)
      assertTrue(networkService.networkAvailable.value)

      networkService.defaultNetworkCallback.onLost(wifi)
      assertFalse(networkService.networkAvailable.value)
    }

    @Test
    fun `a captive portal counts as offline until the network is validated`() {
      val wifi = network(1L)
      networkService.defaultNetworkCallback.onAvailable(wifi)
      networkService.defaultNetworkCallback.onCapabilitiesChanged(wifi, capabilities(validated = false))
      assertFalse(networkService.networkAvailable.value)

      networkService.defaultNetworkCallback.onCapabilitiesChanged(wifi, capabilities(validated = true))
      assertTrue(networkService.networkAvailable.value)
    }

    @Test
    fun `capabilities of a network that is not the default are ignored`() {
      val wifi = network(1L)
      val other = network(2L)
      networkService.defaultNetworkCallback.onAvailable(wifi)
      networkService.defaultNetworkCallback.onCapabilitiesChanged(other, capabilities(validated = false))

      assertTrue(networkService.networkAvailable.value)
    }

    @Test
    fun `losing the previous network after a handover keeps the device online`() {
      val wifi = network(1L)
      val cellular = network(2L)

      networkService.defaultNetworkCallback.onAvailable(wifi)
      networkService.defaultNetworkCallback.onAvailable(cellular)
      networkService.defaultNetworkCallback.onLost(wifi)

      assertTrue(networkService.networkAvailable.value)

      networkService.defaultNetworkCallback.onLost(cellular)
      assertFalse(networkService.networkAvailable.value)
    }

  }

  @Nested
  inner class NetworkTypeDetection {
    @Test
    fun `detects wifi`() {
      val network = mockk<Network>()
      every { connectivityManager.activeNetwork } returns network
      every { connectivityManager.getNetworkCapabilities(network) } returns capabilities(wifi = true)

      assertEquals(NetworkType.WIFI, networkService.getCurrentNetworkType())
    }

    @Test
    fun `detects cellular`() {
      val network = mockk<Network>()
      every { connectivityManager.activeNetwork } returns network
      every { connectivityManager.getNetworkCapabilities(network) } returns capabilities(cellular = true)

      assertEquals(NetworkType.CELLULAR, networkService.getCurrentNetworkType())
    }

    @Test
    fun `returns null for other transports`() {
      val network = mockk<Network>()
      every { connectivityManager.activeNetwork } returns network
      every { connectivityManager.getNetworkCapabilities(network) } returns capabilities()

      assertNull(networkService.getCurrentNetworkType())
    }

    @Test
    fun `returns null without an active network`() {
      every { connectivityManager.activeNetwork } returns null

      assertNull(networkService.getCurrentNetworkType())
    }
  }


}
