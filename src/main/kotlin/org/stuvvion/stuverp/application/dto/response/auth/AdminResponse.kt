package org.stuvvion.stuverp.application.dto.response.auth

data class AdminResponse(
    val message: String? = null,
    val token: String? = null,
    val user: UserDetailDto? = null,
    val error: String? = null
)
