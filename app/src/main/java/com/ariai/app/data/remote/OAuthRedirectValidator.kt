package com.ariai.app.data.remote

import com.ariai.app.util.tx
import java.io.IOException
import net.openid.appauth.AuthorizationRequest
import net.openid.appauth.AuthorizationResponse
import net.openid.appauth.ResponseTypeValues

/** Validates every value binding an AppAuth redirect to its pending authorization. */
internal object OAuthRedirectValidator {
    private const val MAX_AUTHORIZATION_CODE_LENGTH = 8_192

    fun validate(pending: PendingOAuthAuthorization, response: AuthorizationResponse) {
        val request = response.request
        val challenge = OAuthPkce.codeChallenge(pending.codeVerifier)
        val stateMatches = statesMatch(pending, response, request)
        val redirectMatches = request.redirectUri.toString() == pending.config.redirectUri
        val configurationValid = configurationMatches(pending, request)
        val pkceValid = pkceMatches(pending, request, challenge)
        val authorizationCode = response.authorizationCode

        requireMatch(stateMatches)
        requireMatch(redirectMatches)
        requireMatch(configurationValid)
        requireMatch(pkceValid)
        requireMatch(request.clientId == pending.config.clientId)
        requireMatch(request.responseType == ResponseTypeValues.CODE)
        requireMatch(!authorizationCode.isNullOrBlank())
        requireMatch(authorizationCode.orEmpty().length <= MAX_AUTHORIZATION_CODE_LENGTH)
    }

    private fun statesMatch(
        pending: PendingOAuthAuthorization,
        response: AuthorizationResponse,
        request: AuthorizationRequest
    ): Boolean {
        if (!OAuthPkce.matchesState(pending.state, response.state)) return false
        return OAuthPkce.matchesState(pending.state, request.state)
    }

    private fun configurationMatches(
        pending: PendingOAuthAuthorization,
        request: AuthorizationRequest
    ): Boolean {
        if (request.configuration.authorizationEndpoint.toString() != pending.config.authorizationEndpoint) {
            return false
        }
        return request.configuration.tokenEndpoint.toString() == pending.config.tokenEndpoint
    }

    private fun pkceMatches(
        pending: PendingOAuthAuthorization,
        request: AuthorizationRequest,
        challenge: String
    ): Boolean {
        if (request.codeVerifier != pending.codeVerifier) return false
        if (request.codeVerifierChallenge != challenge) return false
        return request.codeVerifierChallengeMethod == OAuthPkce.CODE_CHALLENGE_METHOD_S256
    }

    private fun requireMatch(matches: Boolean) {
        if (!matches) throw IOException(tx("The OAuth redirect did not match the pending sign-in."))
    }
}
