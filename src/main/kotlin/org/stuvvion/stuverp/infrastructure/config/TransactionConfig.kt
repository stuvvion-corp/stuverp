package org.stuvvion.stuverp.infrastructure.config

import io.r2dbc.spi.ConnectionFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.r2dbc.connection.R2dbcTransactionManager
import org.springframework.transaction.ReactiveTransactionManager

@Configuration
class TransactionConfig {

    @Bean
    fun transactionManager(writeConnectionFactory: ConnectionFactory): ReactiveTransactionManager =
        R2dbcTransactionManager(writeConnectionFactory)
}