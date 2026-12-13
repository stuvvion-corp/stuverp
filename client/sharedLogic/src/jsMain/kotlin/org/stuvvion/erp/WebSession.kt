package org.stuvvion.erp

import kotlin.js.JsExport
import org.stuvvion.erp.core.config.AppEnvironment
import org.stuvvion.erp.core.config.EnvironmentConfig
import org.stuvvion.erp.core.storage.WebSessionStorage
import org.stuvvion.erp.di.AppContainer
import org.stuvvion.erp.facade.SessionFacade

/** Entry point for React. Tokens live in the tab's sessionStorage: a reload keeps the session, 30 min without activity ends it. */
@JsExport
fun createWebSession(authBaseUrl: String, apiBaseUrl: String, environment: String): SessionFacade = AppContainer(
    config = EnvironmentConfig(AppEnvironment.parse(environment), authBaseUrl, apiBaseUrl),
    secureStorage = WebSessionStorage(),
).facade
