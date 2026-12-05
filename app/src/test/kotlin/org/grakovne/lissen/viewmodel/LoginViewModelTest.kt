package org.grakovne.lissen.viewmodel

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.grakovne.lissen.channel.audiobookshelf.common.SchemeResolver
import org.grakovne.lissen.channel.common.AuthData
import org.grakovne.lissen.channel.common.AuthMethod
import org.grakovne.lissen.channel.common.ChannelAuthService
import org.grakovne.lissen.channel.common.OperationError
import org.grakovne.lissen.channel.common.OperationResult
import org.grakovne.lissen.content.LissenMediaProvider
import org.grakovne.lissen.domain.UserAccount
import org.grakovne.lissen.persistence.preferences.SessionPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LoginViewModelTest {
  private val testDispatcher = UnconfinedTestDispatcher()
  private val preferences = mockk<SessionPreferences>(relaxed = true)
  private val mediaChannel = mockk<LissenMediaProvider>(relaxed = true)
  private val authService = mockk<ChannelAuthService>(relaxed = true)
  private val schemeResolver = mockk<SchemeResolver>()
  private lateinit var viewModel: LoginViewModel

  @BeforeEach
  fun setup() {
    Dispatchers.setMain(testDispatcher)
    every { preferences.getHost() } returns "http://example.com"
    every { preferences.getUsername() } returns "testuser"
    every { mediaChannel.provideAuthService() } returns authService
    coEvery { schemeResolver.resolve(any(), any()) } answers { firstArg() }
    viewModel = LoginViewModel(preferences, mediaChannel, schemeResolver)
  }

  @AfterEach
  fun teardown() {
    Dispatchers.resetMain()
  }

  @Nested
  inner class InitialState {
    @Test
    fun `host is loaded from preferences`() {
      assertEquals("http://example.com", viewModel.host.value)
    }

    @Test
    fun `username is loaded from preferences`() {
      assertEquals("testuser", viewModel.username.value)
    }

    @Test
    fun `password is initially empty`() {
      assertEquals("", viewModel.password.value)
    }

    @Test
    fun `login state is initially Idle`() {
      assertEquals(LoginViewModel.LoginState.Idle, viewModel.loginState.value)
    }

    @Test
    fun `auth methods are initially empty`() {
      assertEquals(emptyList<AuthMethod>(), viewModel.authMethods.value)
    }
  }

  @Nested
  inner class FieldUpdates {
    @Test
    fun `setHost updates host value`() {
      viewModel.setHost("http://new-host.com")
      assertEquals("http://new-host.com", viewModel.host.value)
    }

    @Test
    fun `setUsername updates username value`() {
      viewModel.setUsername("newuser")
      assertEquals("newuser", viewModel.username.value)
    }

    @Test
    fun `setPassword updates password value`() {
      viewModel.setPassword("secret123")
      assertEquals("secret123", viewModel.password.value)
    }

    @Test
    fun `readyToLogin resets state to Idle`() {
      viewModel.readyToLogin()
      assertEquals(LoginViewModel.LoginState.Idle, viewModel.loginState.value)
    }
  }

  @Nested
  inner class Login {
    @Test
    fun `login succeeds and sets Success state`() {
      viewModel.setPassword("pass")
      val account =
        UserAccount(
          token = "tok",
          accessToken = null,
          refreshToken = null,
          username = "testuser",
          preferredLibraryId = null,
        )
      coEvery { mediaChannel.authorize(any(), any(), any()) } returns OperationResult.Success(account)

      viewModel.login()

      assertEquals(LoginViewModel.LoginState.Success, viewModel.loginState.value)
    }

    @Test
    fun `login sets Error on Unauthorized`() {
      viewModel.setPassword("wrong")
      coEvery { mediaChannel.authorize(any(), any(), any()) } returns
        OperationResult.Error(OperationError.Unauthorized)

      viewModel.login()

      val state = viewModel.loginState.value
      assertInstanceOf(LoginViewModel.LoginState.Error::class.java, state)
      assertEquals(
        OperationError.Unauthorized,
        (state as LoginViewModel.LoginState.Error).message,
      )
    }

    @Test
    fun `login sets Error on NetworkError`() {
      viewModel.setPassword("pass")
      coEvery { mediaChannel.authorize(any(), any(), any()) } returns
        OperationResult.Error(OperationError.NetworkError)

      viewModel.login()

      val state = viewModel.loginState.value
      assertInstanceOf(LoginViewModel.LoginState.Error::class.java, state)
      assertEquals(
        OperationError.NetworkError,
        (state as LoginViewModel.LoginState.Error).message,
      )
    }

    @Test
    fun `login passes host username and password to authorize`() {
      viewModel.setHost("http://srv.com")
      viewModel.setUsername("alice")
      viewModel.setPassword("pw")
      val account = UserAccount(null, null, null, "alice", null)
      coEvery { mediaChannel.authorize("http://srv.com", "alice", "pw") } returns
        OperationResult.Success(account)

      viewModel.login()

      coVerify { mediaChannel.authorize("http://srv.com", "alice", "pw") }
    }

    @Test
    fun `login sets MissingCredentialsHost error when host is empty`() {
      viewModel.setHost("")
      viewModel.setUsername("alice")
      viewModel.setPassword("pw")

      viewModel.login()

      val state = viewModel.loginState.value
      assertInstanceOf(LoginViewModel.LoginState.Error::class.java, state)
      assertEquals(OperationError.MissingCredentialsHost, (state as LoginViewModel.LoginState.Error).message)
      coVerify(exactly = 0) { mediaChannel.authorize(any(), any(), any()) }
    }

    @Test
    fun `login sets MissingCredentialsUsername error when username is empty`() {
      viewModel.setHost("http://srv.com")
      viewModel.setUsername("")
      viewModel.setPassword("pw")

      viewModel.login()

      val state = viewModel.loginState.value
      assertInstanceOf(LoginViewModel.LoginState.Error::class.java, state)
      assertEquals(OperationError.MissingCredentialsUsername, (state as LoginViewModel.LoginState.Error).message)
      coVerify(exactly = 0) { mediaChannel.authorize(any(), any(), any()) }
    }

    @Test
    fun `login sets MissingCredentialsPassword error when password is empty`() {
      viewModel.setHost("http://srv.com")
      viewModel.setUsername("alice")
      viewModel.setPassword("")

      viewModel.login()

      val state = viewModel.loginState.value
      assertInstanceOf(LoginViewModel.LoginState.Error::class.java, state)
      assertEquals(OperationError.MissingCredentialsPassword, (state as LoginViewModel.LoginState.Error).message)
      coVerify(exactly = 0) { mediaChannel.authorize(any(), any(), any()) }
    }
  }

  @Nested
  inner class StartOAuth {
    @Test
    fun `startOAuth sets MissingCredentialsHost error when host is empty`() {
      viewModel.setHost("")

      viewModel.startOAuth()

      val state = viewModel.loginState.value
      assertInstanceOf(LoginViewModel.LoginState.Error::class.java, state)
      assertEquals(OperationError.MissingCredentialsHost, (state as LoginViewModel.LoginState.Error).message)
    }

    @Test
    fun `startOAuth sets Idle state on success`() {
      viewModel.setHost("http://srv.com")
      coEvery { mediaChannel.startOAuth(any(), any(), any()) } coAnswers {
        val onSuccess = secondArg<() -> Unit>()
        onSuccess()
      }

      viewModel.startOAuth()

      assertEquals(LoginViewModel.LoginState.Idle, viewModel.loginState.value)
    }

    @Test
    fun `startOAuth sets Error state on failure`() {
      viewModel.setHost("http://srv.com")
      coEvery { mediaChannel.startOAuth(any(), any(), any()) } coAnswers {
        val onFailure = thirdArg<(OperationError) -> Unit>()
        onFailure(OperationError.OAuthFlowFailed)
      }

      viewModel.startOAuth()

      val state = viewModel.loginState.value
      assertInstanceOf(LoginViewModel.LoginState.Error::class.java, state)
      assertEquals(OperationError.OAuthFlowFailed, (state as LoginViewModel.LoginState.Error).message)
    }
  }

  @Nested
  inner class UpdateAuthData {
    @Test
    fun `updateAuthData populates auth methods on success`() {
      val methods = listOf(AuthMethod.CREDENTIALS, AuthMethod.O_AUTH)
      val authData = AuthData(methods = methods, oauthLoginText = "Login with OAuth")
      coEvery { authService.fetchAuthMethods(any()) } returns OperationResult.Success(authData)

      viewModel.updateAuthData()

      assertEquals(methods, viewModel.authMethods.value)
    }

    @Test
    fun `updateAuthData sets OAuth button text on success`() {
      val authData =
        AuthData(
          methods = listOf(AuthMethod.O_AUTH),
          oauthLoginText = "Custom OAuth",
        )
      coEvery { authService.fetchAuthMethods(any()) } returns OperationResult.Success(authData)

      viewModel.updateAuthData()

      assertEquals("Custom OAuth", viewModel.customOAuthLoginButtonText.value)
    }

    @Test
    fun `updateAuthData clears auth methods on failure`() {
      coEvery { authService.fetchAuthMethods(any()) } returns
        OperationResult.Error(OperationError.NetworkError)

      viewModel.updateAuthData()

      assertEquals(emptyList<AuthMethod>(), viewModel.authMethods.value)
    }

    @Test
    fun `updateAuthData clears OAuth button text on failure`() {
      coEvery { authService.fetchAuthMethods(any()) } returns
        OperationResult.Error(OperationError.NetworkError)

      viewModel.updateAuthData()

      assertEquals(null, viewModel.customOAuthLoginButtonText.value)
    }
  }

  @Nested
  inner class AddressWithoutScheme {
    private val account = UserAccount(null, null, null, "alice", null)

    @BeforeEach
    fun typeBareAddress() {
      viewModel.setHost("sitename.org")
      viewModel.setUsername("alice")
      viewModel.setPassword("pw")
    }

    @Test
    fun `login authorizes against the full URL the address resolved to`() {
      coEvery { schemeResolver.resolve("sitename.org", any()) } returns "https://sitename.org"
      coEvery { mediaChannel.authorize(any(), any(), any()) } returns OperationResult.Success(account)

      viewModel.login()

      coVerify { mediaChannel.authorize("https://sitename.org", "alice", "pw") }
    }

    @Test
    fun `login shows the full URL in the host field`() {
      coEvery { schemeResolver.resolve("sitename.org", any()) } returns "https://sitename.org"
      coEvery { mediaChannel.authorize(any(), any(), any()) } returns OperationResult.Success(account)

      viewModel.login()

      assertEquals("https://sitename.org", viewModel.host.value)
    }

    @Test
    fun `login fails with InvalidCredentialsHost and does not authorize when the scheme cannot be found out`() {
      coEvery { schemeResolver.resolve("sitename.org", any()) } returns null

      viewModel.login()

      val state = viewModel.loginState.value
      assertInstanceOf(LoginViewModel.LoginState.Error::class.java, state)
      assertEquals(OperationError.InvalidCredentialsHost, (state as LoginViewModel.LoginState.Error).message)
      assertEquals("sitename.org", viewModel.host.value)
      coVerify(exactly = 0) { mediaChannel.authorize(any(), any(), any()) }
    }

    @Test
    fun `startOAuth starts the flow on the full URL the address resolved to`() {
      coEvery { schemeResolver.resolve("sitename.org", any()) } returns "http://sitename.org"

      viewModel.startOAuth()

      coVerify { mediaChannel.startOAuth("http://sitename.org", any(), any()) }
    }

    @Test
    fun `startOAuth fails with InvalidCredentialsHost when the scheme cannot be found out`() {
      coEvery { schemeResolver.resolve("sitename.org", any()) } returns null

      viewModel.startOAuth()

      val state = viewModel.loginState.value
      assertEquals(OperationError.InvalidCredentialsHost, (state as LoginViewModel.LoginState.Error).message)
      coVerify(exactly = 0) { mediaChannel.startOAuth(any(), any(), any()) }
    }

    @Test
    fun `updateAuthData asks the full URL the address resolved to`() {
      coEvery { schemeResolver.resolve("sitename.org", any()) } returns "https://sitename.org"

      viewModel.updateAuthData()

      coVerify { authService.fetchAuthMethods("https://sitename.org") }
    }

    @Test
    fun `updateAuthData clears auth methods and asks nothing when the scheme cannot be found out`() {
      coEvery { authService.fetchAuthMethods(any()) } returns
        OperationResult.Success(AuthData(methods = listOf(AuthMethod.O_AUTH), oauthLoginText = null))
      viewModel.setHost("http://other.org")
      viewModel.updateAuthData()
      coEvery { schemeResolver.resolve("sitename.org", any()) } returns null
      viewModel.setHost("sitename.org")

      viewModel.updateAuthData()

      assertEquals(emptyList<AuthMethod>(), viewModel.authMethods.value)
      coVerify(exactly = 0) { authService.fetchAuthMethods("sitename.org") }
    }

    @Test
    fun `an address resolved while typing is not asked again on login`() {
      coEvery { schemeResolver.resolve("sitename.org", any()) } returns "https://sitename.org"
      coEvery { mediaChannel.authorize(any(), any(), any()) } returns OperationResult.Success(account)

      viewModel.updateAuthData()
      viewModel.login()

      coVerify(exactly = 1) { schemeResolver.resolve("sitename.org", any()) }
    }

    @Test
    fun `updateAuthData drops the answer for an address the user has already typed over`() {
      val slow = CompletableDeferred<String?>()
      coEvery { schemeResolver.resolve("sitename.or", any()) } coAnswers { slow.await() }
      coEvery { schemeResolver.resolve("sitename.org", any()) } returns "https://sitename.org"
      coEvery { authService.fetchAuthMethods("https://sitename.org") } returns
        OperationResult.Success(AuthData(methods = listOf(AuthMethod.CREDENTIALS), oauthLoginText = null))

      viewModel.setHost("sitename.or")
      viewModel.updateAuthData()
      viewModel.setHost("sitename.org")
      viewModel.updateAuthData()
      slow.complete("https://sitename.or")

      assertEquals(listOf(AuthMethod.CREDENTIALS), viewModel.authMethods.value)
      coVerify(exactly = 0) { authService.fetchAuthMethods("https://sitename.or") }
    }
  }
}
