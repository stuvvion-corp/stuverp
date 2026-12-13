package org.stuvvion.erp

import android.app.Application
import org.stuvvion.erp.core.config.AppEnvironment
import org.stuvvion.erp.core.config.EnvironmentConfig
import org.stuvvion.erp.core.storage.AndroidSecureStorage
import org.stuvvion.erp.di.AppContainer

class ErpApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(
            config = EnvironmentConfig(
                environment = AppEnvironment.parse(BuildConfig.APP_ENV),
                authBaseUrl = BuildConfig.AUTH_BASE_URL,
                apiBaseUrl = BuildConfig.API_BASE_URL,
            ),
            secureStorage = AndroidSecureStorage(this),
        )
    }
}
