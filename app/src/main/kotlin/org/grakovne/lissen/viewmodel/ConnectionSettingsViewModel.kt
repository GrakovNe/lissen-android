package org.grakovne.lissen.viewmodel

import androidx.annotation.OptIn
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.grakovne.lissen.channel.audiobookshelf.AudiobookshelfHostProvider
import org.grakovne.lissen.channel.audiobookshelf.Host
import org.grakovne.lissen.channel.audiobookshelf.common.SchemeResolver
import org.grakovne.lissen.channel.audiobookshelf.common.SchemeResolver.Companion.LOCAL_TIMEOUT
import org.grakovne.lissen.channel.audiobookshelf.common.api.ConditionalCache
import org.grakovne.lissen.channel.common.DEFAULT_USER_AGENT
import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.content.LissenMediaProvider
import org.grakovne.lissen.domain.connection.LocalUrl
import org.grakovne.lissen.domain.connection.LocalUrl.Companion.clean
import org.grakovne.lissen.domain.connection.LocalUrl.Companion.isReachable
import org.grakovne.lissen.domain.connection.ServerRequestHeader
import org.grakovne.lissen.domain.connection.ServerRequestHeader.Companion.clean
import org.grakovne.lissen.persistence.preferences.ConnectionPreferences
import org.grakovne.lissen.persistence.preferences.PreferencesReset
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import org.grakovne.lissen.playback.MediaRepository
import org.grakovne.lissen.playback.service.OfflineSessionSyncService
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
@OptIn(UnstableApi::class)
class ConnectionSettingsViewModel
  @Inject
  constructor(
    private val mediaChannel: LissenMediaProvider,
    private val session: SessionPreferences,
    private val connection: ConnectionPreferences,
    private val mediaRepository: MediaRepository,
    private val preferencesReset: PreferencesReset,
    private val offlineSessionSyncService: OfflineSessionSyncService,
    private val conditionalCache: ConditionalCache,
    private val hostProvider: AudiobookshelfHostProvider,
    private val schemeResolver: SchemeResolver,
  ) : ViewModel() {
    private val _host = MutableStateFlow<Host?>(session.getHost()?.let { Host.external(it) })
    val host: StateFlow<Host?> = _host.asStateFlow()

    private val _serverVersion = MutableStateFlow<String?>(session.getServerVersion())
    val serverVersion: StateFlow<String?> = _serverVersion.asStateFlow()

    private val _username = MutableStateFlow<String?>(session.getUsername())
    val username: StateFlow<String?> = _username.asStateFlow()

    private val _customHeaders = MutableStateFlow(connection.getCustomHeaders())
    val customHeaders: StateFlow<List<ServerRequestHeader>> = _customHeaders.asStateFlow()

    private val _localUrls = MutableStateFlow(connection.getLocalUrls())
    val localUrls: StateFlow<List<LocalUrl>> = _localUrls.asStateFlow()

    private val _bypassSsl = MutableStateFlow(connection.getSslBypass())
    val bypassSsl: StateFlow<Boolean> = _bypassSsl.asStateFlow()

    val clientCertAlias = connection.clientCertAliasFlow

    private val _userAgent = MutableStateFlow(connection.getUserAgent())
    val userAgent: StateFlow<String> = _userAgent.asStateFlow()

    fun hasCredentials() = session.hasCredentials()

    fun refreshConnectionInfo() {
      fetchConnectionHost()

      viewModelScope.launch {
        when (val response = mediaChannel.fetchConnectionInfo()) {
          is OperationResult.Error -> {}

          is OperationResult.Success -> {
            _username.value = response.data.username
            _serverVersion.value = response.data.serverVersion

            cacheServerInfo()
          }
        }
      }
    }

    fun preferBypassSsl(value: Boolean) {
      Timber.d("User action: preferBypassSsl $value")
      _bypassSsl.value = value
      connection.saveSslBypass(value)
    }

    fun saveClientCertAlias(alias: String?) = connection.saveClientCertAlias(alias)

    fun clearClientCertAlias() = connection.clearClientCertAlias()

    fun onLocalNetworkAccessGranted() {
      refreshHost { hostProvider.reprobeHost() }
    }

    private val _localUrlErrors = MutableSharedFlow<OperationError>(extraBufferCapacity = 1)
    val localUrlErrors: SharedFlow<OperationError> = _localUrlErrors.asSharedFlow()

    /**
     * Adds a local address. One typed without a scheme is stored with the scheme its server
     * answered on; when that cannot be found out, nothing is stored and [localUrlErrors] tells so.
     */
    fun addLocalUrl(route: String) {
      Timber.d("User action: addLocalUrl $route")
      viewModelScope.launch {
        val url = schemeResolver.resolve(route, LOCAL_TIMEOUT)

        when (url) {
          null -> _localUrlErrors.tryEmit(OperationError.InvalidCredentialsHost)
          else -> updateLocalUrls(_localUrls.value + LocalUrl(url))
        }
      }
    }

    fun updateLocalUrls(urls: List<LocalUrl>) {
      val meaningfulRoutes =
        urls
          .map { it.clean() }
          .filter { it.isReachable() }
          .distinctBy { it.route }

      _localUrls.value = meaningfulRoutes
      connection.saveLocalUrls(meaningfulRoutes)
      refreshHost { hostProvider.resolveHost() }
    }

    fun updateUserAgent(value: String) {
      val sanitized = value.replace(Regex("[\\x00-\\x08\\x0A-\\x1F\\x7F]"), "").trim()
      connection.saveUserAgent(sanitized)
      _userAgent.value = sanitized
    }

    fun resetUserAgent() {
      connection.clearUserAgent()
      _userAgent.value = DEFAULT_USER_AGENT
    }

    fun updateCustomHeaders(headers: List<ServerRequestHeader>) {
      _customHeaders.value = headers

      val meaningfulHeaders =
        headers
          .map { it.clean() }
          .distinctBy { it.name }
          .filterNot { it.name.isEmpty() }
          .filterNot { it.value.isEmpty() }

      connection.saveCustomHeaders(meaningfulHeaders)
    }

    fun logout() {
      Timber.d("User action: logout")

      conditionalCache.invalidateAll()
      mediaRepository.clearPlayingBook()
      preferencesReset.clearAll()

      // There is no account left to upload the offline rows to, so they are dropped too.
      offlineSessionSyncService.dropAllSessions()
    }

    private fun cacheServerInfo() {
      serverVersion.value?.let { session.saveServerVersion(it) }
      username.value?.let { session.saveUsername(it) }
    }

    private fun fetchConnectionHost() {
      val host =
        when (val response = mediaChannel.fetchConnectionHost()) {
          is OperationResult.Error -> session.getHost()?.let { Host.external(it) }
          is OperationResult.Success -> response.data
        }

      host?.let { _host.value = it }
    }

    private var refreshHostJob: Job? = null

    // Completion order is not call order: a slower probe for older routes must not overwrite a fresher host.
    private fun refreshHost(resolve: suspend () -> Host?) {
      refreshHostJob?.cancel()
      refreshHostJob =
        viewModelScope.launch {
          resolve()?.let { _host.value = it }
        }
    }
  }
