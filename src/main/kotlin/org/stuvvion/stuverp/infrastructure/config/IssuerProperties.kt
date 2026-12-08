package org.stuvvion.stuverp.infrastructure.config

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.stereotype.Component

@Component
@ConfigurationProperties(prefix = "sri.issuer")
data class IssuerProperties(
    var ruc: String = "",
    var name: String = "",
    var address: String = "",
    var phone: String? = null,
    var establishment: String = "001",
    var emissionPoint: String = "001"
)