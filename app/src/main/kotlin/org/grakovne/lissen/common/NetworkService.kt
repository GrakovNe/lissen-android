package org.grakovne.lissen.common

import android.content.Context
import android.content.Context.CONNECTIVITY_SERVICE
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.grakovne.lissen.domain.NetworkType
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NetworkService
  @Inject
  constructor(
    @param:ApplicationContext private val context: Context,
  ) : RunningComponent {
    private val connectivityManager = context.getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager

    @Volatile
    private var defaultNetworkHandle: Long? = null

    private val networkGeneration = AtomicLong()

    // the callback reports the current default network right away, so start with the network unavailable
    private val _networkAvailable = MutableStateFlow(false)

    val networkAvailable: StateFlow<Boolean> = _networkAvailable.asStateFlow()

    override fun onCreate() {
      connectivityManager.registerDefaultNetworkCallback(defaultNetworkCallback)
    }

    /** During a handover the new default network is reported before the old one is lost. Only losing the current default means offline. */
    internal val defaultNetworkCallback =
      object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
          defaultNetworkHandle = network.networkHandle
          networkGeneration.incrementAndGet()
          _networkAvailable.value = true
        }

        override fun onCapabilitiesChanged(
          network: Network,
          networkCapabilities: NetworkCapabilities,
        ) {
          if (defaultNetworkHandle != network.networkHandle) return

          _networkAvailable.value = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }

        override fun onLost(network: Network) {
          if (defaultNetworkHandle != network.networkHandle) return

          defaultNetworkHandle = null
          networkGeneration.incrementAndGet()
          _networkAvailable.value = false
        }
      }

    fun getNetworkGeneration(): Long = networkGeneration.get()

    fun reachesPrivateAddresses(): Boolean {
      val network = connectivityManager.activeNetwork ?: return false
      val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false

      return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
        !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
    }

    fun isNetworkAvailable(): Boolean {
      val network = connectivityManager.activeNetwork ?: return false

      val networkCapabilities =
        connectivityManager
          .getNetworkCapabilities(network)
          ?: return false

      return networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun getCurrentNetworkType(): NetworkType? {
      val network = connectivityManager.activeNetwork ?: return null
      val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return null

      return when {
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkType.WIFI
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkType.CELLULAR
        else -> null
      }
    }
  }
