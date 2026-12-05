package org.grakovne.lissen.channel.common

import org.grakovne.lissen.domain.UserAccount
import org.grakovne.lissen.persistence.preferences.SessionPreferences

/** What a login settled on: the account and the address it belongs to, scheme included. */
data class Authorized(
  val host: String,
  val account: UserAccount,
)

abstract class ChannelAuthService(
  private val session: SessionPreferences,
) {
  abstract suspend fun authorize(
    host: String,
    username: String,
    password: String,
    onSuccess: suspend (Authorized) -> Unit,
  ): OperationResult<UserAccount>

  abstract suspend fun startOAuth(
    host: String,
    onSuccess: () -> Unit,
    onFailure: (OperationError) -> Unit,
  )

  /** Exchanges the code for an account, talking to the server the flow started on. */
  abstract suspend fun exchangeToken(
    code: String,
    onSuccess: suspend (Authorized) -> Unit,
    onFailure: (String) -> Unit,
  )

  abstract suspend fun fetchAuthMethods(host: String): OperationResult<AuthData>

  fun persistCredentials(
    host: String,
    username: String,
    token: String?,
    accessToken: String?,
    refreshToken: String?,
  ) {
    session.saveHost(host)
    session.saveUsername(username)

    token?.let { session.saveToken(it) }
    accessToken?.let { session.saveAccessToken(it) }
    refreshToken?.let { session.saveRefreshToken(it) }
  }

  fun examineError(raw: String): OperationError =
    when {
      raw.contains("Invalid redirect_uri") -> OperationError.InvalidRedirectUri
      raw.contains("invalid_host") -> OperationError.MissingCredentialsHost
      else -> OperationError.OAuthFlowFailed
    }
}
