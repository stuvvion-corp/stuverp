package org.stuvvion.stuverp.application.dto.response.rbac

data class PermissionData(
    val id: String,
    val code: String,
    val name: String,
    val description: String?
)