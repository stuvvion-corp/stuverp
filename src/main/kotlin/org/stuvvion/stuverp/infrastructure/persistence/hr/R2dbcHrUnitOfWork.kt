package org.stuvvion.stuverp.infrastructure.persistence.hr

import org.springframework.stereotype.Component
import org.springframework.transaction.ReactiveTransactionManager
import org.springframework.transaction.reactive.TransactionalOperator
import org.springframework.transaction.reactive.executeAndAwait
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork

@Component
class R2dbcHrUnitOfWork(transactionManager: ReactiveTransactionManager) : HrUnitOfWork {
    private val operator = TransactionalOperator.create(transactionManager)

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T> inTransaction(block: suspend () -> T): T = operator.executeAndAwait { block() } as T
}
