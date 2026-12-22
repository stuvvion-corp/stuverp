package org.stuvvion.stuverp.infrastructure.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock
import java.time.ZoneId

@Configuration
class GlConfig {
    /** Reloj de la contabilidad: fecha contable en hora de Ecuador. Inyectable para pruebas. */
    @Bean("glClock")
    fun glClock(): Clock = Clock.system(ZoneId.of("America/Guayaquil"))
}
