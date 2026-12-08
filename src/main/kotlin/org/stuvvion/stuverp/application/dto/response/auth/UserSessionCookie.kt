package org.stuvvion.stuverp.application.dto.response.auth

data class UserSessionCookie(
    val sessionId: String,
    val userId: String
)