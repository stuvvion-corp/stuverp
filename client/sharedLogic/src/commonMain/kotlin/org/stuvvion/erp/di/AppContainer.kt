package org.stuvvion.erp.di

import io.ktor.client.HttpClient
import org.stuvvion.erp.core.auth.AuthApi
import org.stuvvion.erp.core.auth.SessionManager
import org.stuvvion.erp.core.auth.TokenStore
import org.stuvvion.erp.core.config.EnvironmentConfig
import org.stuvvion.erp.core.http.createApiHttpClient
import org.stuvvion.erp.core.http.createAuthHttpClient
import org.stuvvion.erp.core.storage.SecureStorage
import org.stuvvion.erp.core.time.nowMillis
import org.stuvvion.erp.facade.SessionFacade
import org.stuvvion.erp.features.hr.HrApi

/**
 * Manual composition (no DI framework): exportable to Swift/JS with no extra dependencies.
 * Each platform provides only a [SecureStorage].
 */
class AppContainer(
    val config: EnvironmentConfig,
    secureStorage: SecureStorage,
) {
    internal val now: () -> Long = ::nowMillis

    private val authHttp: HttpClient = createAuthHttpClient(config)

    val auth = AuthApi(config, authHttp)

    val session: SessionManager = SessionManager(auth = auth, tokenStore = TokenStore(secureStorage))

    /** Authenticated HTTP client for the ERP API. */
    val apiClient: HttpClient by lazy { createApiHttpClient(config, session) }

    /** RR. HH. */
    val hr: HrApi by lazy { HrApi(apiClient) }

    /** Full sign-out: revokes the Management session and deletes local credentials. */
    suspend fun signOut() {
        session.signOut()
    }

    /** Facade without advanced Kotlin types for SwiftUI and React. */
    val facade: SessionFacade by lazy { SessionFacade(this) }
}
