package org.stuvvion.stuverp.infrastructure.config

import org.springframework.transaction.reactive.TransactionContextManager
import org.stuvvion.stuverp.core.enums.DataSourceType
import reactor.core.publisher.Mono

object TransactionContextHolder {
    fun getDataSourceType(): Mono<Any> {
        return TransactionContextManager.currentContext()
            .map { context ->
                if (context.isCurrentTransactionReadOnly) DataSourceType.READ_ONLY else DataSourceType.READ_WRITE
            }
            .map { it as Any }
            .defaultIfEmpty(DataSourceType.READ_WRITE as Any)
    }
}
