package org.stuvvion.stuverp.application.dto.response.auth

import org.stuvvion.stuverp.core.model.auth.AuthResponse as DomainAuthResponse

fun DomainAuthResponse.toResponse(): AuthResponse = AuthResponse(
    accessToken = accessToken,
    refreshToken = refreshToken,
    tokenType = tokenType,
    expiresIn = expiresIn,
    user = UserResponse.from(user)
)