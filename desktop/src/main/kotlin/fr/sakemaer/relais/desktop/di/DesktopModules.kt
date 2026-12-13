package fr.sakemaer.relais.desktop.di

import fr.sakemaer.relais.desktop.audio.DesktopAudioPipeline
import fr.sakemaer.relais.desktop.data.DesktopBackupService
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopDatabase
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.engine.DesktopAppController
import fr.sakemaer.relais.desktop.engine.DesktopInboundHandler
import fr.sakemaer.relais.desktop.engine.DesktopNodeEngine
import fr.sakemaer.relais.desktop.platform.DesktopAppDirs
import fr.sakemaer.relais.desktop.platform.DesktopMediaAndTileHelper
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.desktop.platform.DesktopPlatformActions
import fr.sakemaer.relais.desktop.platform.DesktopSecretStore
import fr.sakemaer.relais.desktop.platform.DesktopVault
import org.koin.core.module.Module
import org.koin.dsl.module

fun desktopModule(
    dirsOverride: DesktopAppDirs? = null,
    useOsSecretBackend: Boolean = true,
    enableNetworkSockets: Boolean = true,
): Module = module {
    single { dirsOverride ?: DesktopOsPaths.resolveAppDirs() }
    single { DesktopSecretStore(get(), useOsBackend = useOsSecretBackend) }
    single { DesktopVault(get(), get()) }
    single { DesktopPlatformActions(get()) }
    single { DesktopMediaAndTileHelper(get(), get()) }
    single { DesktopDatabase(get()) }
    single { DesktopIdentityNetworkDao(get(), get()) }
    single { DesktopContactsGroupsDao(get(), get()) }
    single { DesktopMessagesDao(get(), get(), get()) }
    single { DesktopBackupService(get(), get()) }
    single { DesktopAudioPipeline() }
    single { DesktopInboundHandler(get(), get(), get(), get(), get()) }
    single { DesktopNodeEngine(get(), get(), get(), get(), get(), get(), enableNetworkSockets) }
    single { DesktopAppController(get(), get(), get(), get(), get(), get(), get(), get(), get()) }
}
