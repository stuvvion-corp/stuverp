package org.stuvvion.stuverp.core.model.tenant

import java.time.Instant
import java.util.UUID

data class Tenant(
    val id: UUID,
    val name: String,
    val subdomain: String,
    val databaseName: String,
    val region: String,
    val isActive: Boolean,
    val createdAt: Instant
)
