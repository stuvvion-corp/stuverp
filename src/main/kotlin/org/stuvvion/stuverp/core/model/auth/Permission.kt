package org.stuvvion.stuverp.core.model.auth

import java.util.UUID

data class Permission(
    val id: UUID,
    val code: String,
    val module: String,
    val name: String,
    val description: String?,
    val isSystem: Boolean = true
)