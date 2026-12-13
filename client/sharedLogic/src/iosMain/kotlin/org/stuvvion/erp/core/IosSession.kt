package org.stuvvion.erp

import org.stuvvion.erp.core.config.AppEnvironment
import org.stuvvion.erp.core.config.EnvironmentConfig
import org.stuvvion.erp.core.storage.KeychainSecureStorage
import org.stuvvion.erp.di.AppContainer
import org.stuvvion.erp.facade.SessionFacade

/** Entry point for SwiftUI: `IosSessionKt.createIosSession(...)`. Tokens are stored in the Keychain. */
fun createIosSession(authBaseUrl: String, apiBaseUrl: String, environment: String): SessionFacade = AppContainer(
    config = EnvironmentConfig(AppEnvironment.parse(environment), authBaseUrl, apiBaseUrl),
    secureStorage = KeychainSecureStorage(),
).facade
