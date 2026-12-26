package org.grakovne.lissen.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.runBlocking
import org.grakovne.lissen.channel.audiobookshelf.AudiobookshelfHostProvider
import org.grakovne.lissen.channel.audiobookshelf.Host
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.content.LissenMediaProvider
import org.grakovne.lissen.domain.Library
import org.grakovne.lissen.domain.connection.LocalUrl
import org.grakovne.lissen.persistence.preferences.ConnectionPreferences
import org.grakovne.lissen.persistence.preferences.LibraryPreferences
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import javax.inject.Inject

@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class HostChangeAcceptanceTest {
  @get:Rule(order = 0)
  val hiltRule = HiltAndroidRule(this)

  @Inject
  lateinit var mediaProvider: LissenMediaProvider

  @Inject
  lateinit var hostProvider: AudiobookshelfHostProvider

  @Inject
  lateinit var session: SessionPreferences

  @Inject
  lateinit var connection: ConnectionPreferences

  @Inject
  lateinit var libraryPreferences: LibraryPreferences

  private var previousHost: String? = null
  private var previousUsername: String? = null
  private var previousToken: String? = null
  private var previousAccessToken: String? = null
  private var previousRefreshToken: String? = null
  private var previousServerVersion: String? = null
  private var previousPreferredLibrary: Library? = null
  private var previousForceCache: Boolean = false
  private var previousLocalUrls: List<LocalUrl> = emptyList()

  @Before
  fun setUp() {
    hiltRule.inject()
    previousHost = session.getHost()
    previousUsername = session.getUsername()
    previousToken = session.getToken()
    previousAccessToken = session.getAccessToken()
    previousRefreshToken = session.getRefreshToken()
    previousServerVersion = session.getServerVersion()
    previousPreferredLibrary = libraryPreferences.getPreferredLibrary()
    previousForceCache = libraryPreferences.isForceCache()
    previousLocalUrls = connection.getLocalUrls()
    connection.saveLocalUrls(emptyList())
  }

  @After
  fun tearDown() {
    session.clear()
    previousHost?.let(session::saveHost)
    previousUsername?.let(session::saveUsername)
    previousToken?.let(session::saveToken)
    previousAccessToken?.let(session::saveAccessToken)
    previousRefreshToken?.let(session::saveRefreshToken)
    previousServerVersion?.let(session::saveServerVersion)

    if (previousPreferredLibrary != null) {
      libraryPreferences.savePreferredLibrary(previousPreferredLibrary!!)
    } else {
      libraryPreferences.clearActive()
      if (previousForceCache) libraryPreferences.enableForceCache()
    }
    connection.saveLocalUrls(previousLocalUrls)
  }

  @Test
  fun changingTheConfiguredHostSwitchesTheResolvedHostOnTheRealServer() {
    val base = E2E_HOST.trimEnd('/')

    runBlocking {
      session.saveHost(base)

      val login =
        mediaProvider.authorize(base, E2E_USERNAME, E2E_PASSWORD)
      assertTrue("login to $base failed", login is OperationResult.Success)

      // a real request through AudioBookShelfApiService caches the host decision
      val before = mediaProvider.fetchServerVersion()
      assertTrue("fetchServerVersion on $base failed", before is OperationResult.Success)

      assertEquals(Host.external(base), hostProvider.resolveHost())
      assertEquals(Host.external(base), hostProvider.provideHost())

      // the same server under a different URL: only the saved host changes, no disconnect or re-login
      session.saveHost("$base/")

      assertEquals(Host.external("$base/"), hostProvider.resolveHost())
      assertEquals(Host.external("$base/"), hostProvider.provideHost())

      val after = mediaProvider.fetchServerVersion()
      assertTrue("fetchServerVersion on $base/ failed", after is OperationResult.Success)
    }
  }
}
