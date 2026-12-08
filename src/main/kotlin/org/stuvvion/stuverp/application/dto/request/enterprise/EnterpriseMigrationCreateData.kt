package org.stuvvion.stuverp.application.dto.request.enterprise

data class EnterpriseMigrationCreateData(
    val enterpriseId: String,
    val version: String,
    val description: String,
    val script: String,
)