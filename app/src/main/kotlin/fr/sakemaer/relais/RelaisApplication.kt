package fr.sakemaer.relais

import android.app.Application
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.di.relaisAppModules
import fr.sakemaer.relais.features.calls.presentation.RelaisCallActivity
import fr.sakemaer.relais.service.RelaisAppForegroundTracker
import fr.sakemaer.relais.service.RelaisNodeService
import fr.sakemaer.relais.service.RelaisStartupReceiver
import org.koin.android.ext.android.get
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin

class RelaisApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        if (GlobalContext.getOrNull() == null) {
            startKoin {
                androidContext(this@RelaisApplication)
                modules(relaisAppModules)
            }
        }
        val foregroundTracker: RelaisAppForegroundTracker = get()
        registerActivityLifecycleCallbacks(
            foregroundTracker.createLifecycleCallbacks { it is RelaisCallActivity },
        )
        val identityDao: IdentityAndSettingsDao = get()
        if (identityDao.isOnboardingDone()) {
            RelaisStartupReceiver.scheduleWatchdog(this)
            RelaisNodeService.ensureRunning(this)
        }
    }
}
