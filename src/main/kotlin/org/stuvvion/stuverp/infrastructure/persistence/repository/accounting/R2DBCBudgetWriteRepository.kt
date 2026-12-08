package org.stuvvion.stuverp.infrastructure.persistence.repository.accounting

import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.accounting.BudgetEntity
import java.util.UUID

interface R2DBCBudgetWriteRepository : CoroutineCrudRepository<BudgetEntity, UUID>
