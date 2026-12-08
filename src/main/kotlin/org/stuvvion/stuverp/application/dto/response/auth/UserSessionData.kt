package org.stuvvion.stuverp.application.dto.response.auth

data class UserSessionData(
    val sessionId: String,
    val userId: String,
    val token: String,
    val roles: List<String> = emptyList(),
    val permissions: List<String> = emptyList()
)