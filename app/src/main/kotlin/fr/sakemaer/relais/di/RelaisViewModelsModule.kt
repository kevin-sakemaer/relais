package fr.sakemaer.relais.di

import fr.sakemaer.relais.data.repository.RelaisMessagingQueryRepository
import fr.sakemaer.relais.data.repository.RelaisProfileAndSettingsQueryRepository
import fr.sakemaer.relais.features.advanced.presentation.AdvancedNetworkViewModel
import fr.sakemaer.relais.features.calls.data.RelaisCallControlAdapter
import fr.sakemaer.relais.features.calls.domain.repository.CallControlGateway
import fr.sakemaer.relais.features.calls.presentation.CallActivityViewModel
import fr.sakemaer.relais.features.contacts.presentation.ContactProfileViewModel
import fr.sakemaer.relais.features.groups.presentation.GroupInfoViewModel
import fr.sakemaer.relais.features.media.data.RelaisAttachmentMediaAdapter
import fr.sakemaer.relais.features.media.domain.repository.AttachmentContentReader
import fr.sakemaer.relais.features.media.presentation.SharedMediaViewModel
import fr.sakemaer.relais.features.messaging.domain.repository.MessagingQueryPort
import fr.sakemaer.relais.features.messaging.presentation.ChatsViewModel
import fr.sakemaer.relais.features.messaging.presentation.ConversationViewModel
import fr.sakemaer.relais.features.onboarding.data.RelaisPermissionStatusAdapter
import fr.sakemaer.relais.features.onboarding.domain.repository.PermissionStatusReader
import fr.sakemaer.relais.features.settings.data.RelaisApkShareGateway
import fr.sakemaer.relais.features.settings.domain.repository.ApkShareGateway
import fr.sakemaer.relais.features.settings.domain.repository.ProfileNetworkQueryPort
import fr.sakemaer.relais.features.settings.presentation.SettingsViewModel
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val relaisPresentationPortsModule = module {
    single<AttachmentContentReader> { RelaisAttachmentMediaAdapter(androidContext(), get()) }
    single<PermissionStatusReader> { RelaisPermissionStatusAdapter(androidContext()) }
    single<ApkShareGateway> { RelaisApkShareGateway(androidContext(), get(), get()) }
    single<CallControlGateway> { RelaisCallControlAdapter(get(), get(), get()) }
    single<MessagingQueryPort> {
        RelaisMessagingQueryRepository(get(), get(), get(), get(), get(), get())
    }
    single<ProfileNetworkQueryPort> {
        RelaisProfileAndSettingsQueryRepository(
            appContext = androidContext(),
            db = get(),
            identityDao = get(),
            contactsDao = get(),
            networkDao = get(),
            telemetryDao = get(),
            liveLocationUseCase = get(),
            outboundGateway = get(),
            engineCoordinator = get(),
        )
    }
}

val relaisViewModelsModule = module {
    viewModel { ChatsViewModel(get(), get(), get(), get()) }
    viewModel { ConversationViewModel(get(), get()) }
    viewModel { ContactProfileViewModel(get(), get(), get()) }
    viewModel { GroupInfoViewModel(get(), get(), get(), get()) }
    viewModel { SharedMediaViewModel(get(), get()) }
    viewModel { SettingsViewModel(get(), get()) }
    viewModel { AdvancedNetworkViewModel(get(), get()) }
    viewModel { CallActivityViewModel(get(), get()) }
}
