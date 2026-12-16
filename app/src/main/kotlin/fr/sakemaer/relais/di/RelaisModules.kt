package fr.sakemaer.relais.di

import fr.sakemaer.relais.core.time.SystemWallClock
import fr.sakemaer.relais.core.time.WallClock
import fr.sakemaer.relais.data.db.ContactTelemetryDao
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.ConversationPrefsAndMediaDao
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.data.db.MessagesAndQueueDao
import fr.sakemaer.relais.data.db.NetworkAndCallsDao
import fr.sakemaer.relais.data.db.RelaisDatabase
import fr.sakemaer.relais.data.db.RelaisVault
import fr.sakemaer.relais.data.repository.RelaisContactsRepository
import fr.sakemaer.relais.data.repository.RelaisInboundStorageAdapter
import fr.sakemaer.relais.data.repository.RelaisLiveLocationSessionRepository
import fr.sakemaer.relais.data.repository.RelaisOnboardingRepository
import fr.sakemaer.relais.features.backup.data.RelaisBackupManager
import fr.sakemaer.relais.features.calls.data.RelaisCallCoordinator
import fr.sakemaer.relais.features.calls.data.RelaisCallRinger
import fr.sakemaer.relais.features.contacts.domain.usecase.AcceptMessageRequestUseCase
import fr.sakemaer.relais.features.contacts.domain.usecase.AddOrUpdateContactUseCase
import fr.sakemaer.relais.features.contacts.domain.usecase.ContactCardSenderPort
import fr.sakemaer.relais.features.contacts.domain.usecase.ContactsRepository
import fr.sakemaer.relais.features.contacts.domain.usecase.IntroduceTwoContactsUseCase
import fr.sakemaer.relais.features.contacts.domain.usecase.RenameContactUseCase
import fr.sakemaer.relais.features.contacts.domain.usecase.ShareContactCardUseCase
import fr.sakemaer.relais.features.groups.data.RelaisGroupsRepository
import fr.sakemaer.relais.features.groups.domain.usecase.CreateGroupUseCase
import fr.sakemaer.relais.features.groups.domain.usecase.GroupsRepository
import fr.sakemaer.relais.features.groups.domain.usecase.ManageGroupMembersUseCase
import fr.sakemaer.relais.features.groups.domain.usecase.RespondToGroupInviteUseCase
import fr.sakemaer.relais.features.location.data.AndroidLocationProvider
import fr.sakemaer.relais.features.location.data.LiveLocationAlarmScheduler
import fr.sakemaer.relais.features.location.data.LiveLocationCoordinator
import fr.sakemaer.relais.features.location.domain.usecase.LiveLocationSessionRepository
import fr.sakemaer.relais.features.location.domain.usecase.ManageLiveLocationSessionUseCase
import fr.sakemaer.relais.features.messaging.domain.usecase.InboundStoragePort
import fr.sakemaer.relais.features.messaging.domain.usecase.ProcessInboundLxmfUseCase
import fr.sakemaer.relais.features.onboarding.domain.usecase.CompleteOnboardingUseCase
import fr.sakemaer.relais.features.onboarding.domain.usecase.OnboardingRepository
import fr.sakemaer.relais.service.RelaisAppForegroundTracker
import fr.sakemaer.relais.service.RelaisDriversManager
import fr.sakemaer.relais.service.RelaisNodeEngineCoordinator
import fr.sakemaer.relais.service.RelaisNotificationPresenter
import fr.sakemaer.relais.service.RelaisOutboundDispatcher
import fr.sakemaer.relais.service.RelaisOutboundGateway
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.bind
import org.koin.dsl.module

val relaisDataModule = module {
    single<WallClock> { SystemWallClock() }
    single { RelaisVault(androidContext()) }
    single { RelaisDatabase(androidContext(), get()) }
    single { IdentityAndSettingsDao(get()) }
    single { ContactsAndGroupsDao(get()) }
    single { MessagesAndQueueDao(get()) }
    single { ContactTelemetryDao(get()) }
    single { NetworkAndCallsDao(get()) }
    single { ConversationPrefsAndMediaDao(get()) }
}

val relaisOnboardingModule = module {
    single<OnboardingRepository> { RelaisOnboardingRepository(get()) }
    factory { CompleteOnboardingUseCase(get()) }
}

val relaisContactsModule = module {
    single<ContactsRepository> { RelaisContactsRepository(get(), get(), get()) }
    factory { AddOrUpdateContactUseCase(get()) }
    factory { AcceptMessageRequestUseCase(get()) }
    factory { ShareContactCardUseCase(get(), get()) }
    factory { IntroduceTwoContactsUseCase(get(), get()) }
    factory { RenameContactUseCase(get()) }
}

val relaisLocationModule = module {
    single { AndroidLocationProvider(androidContext()) }
    single { LiveLocationAlarmScheduler(androidContext()) }
    single<LiveLocationSessionRepository> { RelaisLiveLocationSessionRepository(get()) }
    factory { ManageLiveLocationSessionUseCase(get()) }
    single { LiveLocationCoordinator(get(), get(), get(), get(), get()) }
}

val relaisCallsModule = module {
    single { RelaisCallRinger(androidContext()) }
    single { RelaisCallCoordinator(androidContext(), get(), get(), get(), get(), get(), get()) }
}

val relaisMessagingAndServiceModule = module {
    single { RelaisAppForegroundTracker() }
    single { RelaisNotificationPresenter(androidContext()) }
    single<InboundStoragePort> { RelaisInboundStorageAdapter(get(), get(), get(), get(), get()) }
    factory { ProcessInboundLxmfUseCase(get(), get()) }
    single { RelaisDriversManager(androidContext(), get()) }
    single { RelaisOutboundDispatcher(get(), get(), get(), get(), androidContext()) }
    single {
        RelaisNodeEngineCoordinator(
            appContext = androidContext(),
            identityDao = get(),
            contactsDao = get(),
            networkDao = get(),
            driversManager = get(),
            outboundDispatcher = get(),
            processInboundLxmf = get(),
            callCoordinator = get(),
            liveLocationCoordinator = get(),
            notificationPresenter = get(),
            foregroundTracker = get(),
            prefsDao = get(),
        )
    }
    single { RelaisOutboundGateway(get(), get(), get(), get(), get()) } bind ContactCardSenderPort::class
}

val relaisGroupsModule = module {
    single<GroupsRepository> { RelaisGroupsRepository(get(), get(), get(), get(), get()) }
    factory { CreateGroupUseCase(get(), get()) }
    factory { RespondToGroupInviteUseCase(get()) }
    factory { ManageGroupMembersUseCase(get(), get()) }
}

val relaisBackupModule = module {
    single { RelaisBackupManager(get(), get()) }
}

val relaisAppModules = listOf(
    relaisDataModule,
    relaisOnboardingModule,
    relaisContactsModule,
    relaisLocationModule,
    relaisCallsModule,
    relaisMessagingAndServiceModule,
    relaisGroupsModule,
    relaisBackupModule,
    relaisPresentationPortsModule,
    relaisViewModelsModule,
)
