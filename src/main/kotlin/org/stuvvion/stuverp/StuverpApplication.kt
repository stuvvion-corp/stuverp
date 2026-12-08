package org.stuvvion.stuverp

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.data.r2dbc.repository.config.EnableR2dbcRepositories

@SpringBootApplication
@EnableR2dbcRepositories(basePackages = ["org.stuvvion.stuverp.infrastructure.persistence.repository"])
class StuverpApplication

fun main(args: Array<String>) {
    runApplication<StuverpApplication>(*args)
}