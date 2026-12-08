package org.stuvvion.stuverp.application.dto.request.auth

data class AdminRegisterRequest(
    val email: String,
    val password: String,
    val firstName: String,
    val lastName: String,
    val username: String? = null
)