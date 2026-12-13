package org.stuvvion.erp.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import org.stuvvion.erp.core.config.AppEnvironment
import org.stuvvion.erp.core.config.EnvironmentConfig
import org.stuvvion.erp.core.http.ApiJson

/** Management (identidad) y el backend del producto viven en hosts distintos: las pruebas verifican el enrutamiento. */
val testConfig = EnvironmentConfig(AppEnvironment.DEV, "http://management.test", "http://api.test")

fun mockClient(handler: MockRequestHandler) = HttpClient(MockEngine(handler)) {
    install(ContentNegotiation) { json(ApiJson) }
}
