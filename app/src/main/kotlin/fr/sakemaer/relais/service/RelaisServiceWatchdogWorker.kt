package fr.sakemaer.relais.service

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class RelaisServiceWatchdogWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params), KoinComponent {

    private val identityDao: IdentityAndSettingsDao by inject()
    private val engineCoordinator: RelaisNodeEngineCoordinator by inject()

    override suspend fun doWork(): Result {
        if (!identityDao.isOnboardingDone()) return Result.success()
        if (!engineCoordinator.isRunning()) {
            RelaisNodeService.ensureRunning(applicationContext)
        } else {
            runCatching { engineCoordinator.syncPropagationNow() }
        }
        return Result.success()
    }
}
