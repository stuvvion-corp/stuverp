package org.stuvvion.stuverp.application.dto.response.auth

data class UsersResponse(
    val users: List<UserDetailDto>,
    val page: Int,
    val limit: Int,
    val total: Long
)
