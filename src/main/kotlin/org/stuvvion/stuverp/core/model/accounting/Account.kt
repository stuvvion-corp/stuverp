package org.stuvvion.stuverp.core.model.accounting

import org.stuvvion.stuverp.core.enums.type.AccountType
import java.util.UUID

data class Account(
    val id: UUID = UUID.randomUUID(),
    val tenantId: UUID,
    val code: String,
    val name: String,
    val type: AccountType,
    val level: Int,
    val parentId: UUID? = null,
    val isDeletable: Boolean = true
)