package org.stuvvion.stuverp.application.dto.request.auth

data class SuperAdminCreateRequest(
    val username: String? = null,
    val firstName: String,
    val lastName: String,
    val email: String,
    val password: String,
)