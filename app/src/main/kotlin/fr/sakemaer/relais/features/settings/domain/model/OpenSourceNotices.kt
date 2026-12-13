package fr.sakemaer.relais.features.settings.domain.model

import fr.sakemaer.relais.shared.core.SharedLicenseType
import fr.sakemaer.relais.shared.core.SharedOpenSourceLibrary
import fr.sakemaer.relais.shared.core.SharedOpenSourceNotices
import fr.sakemaer.relais.shared.core.formatSharedAppVersionDisplay

typealias LicenseType = SharedLicenseType
typealias OpenSourceLibrary = SharedOpenSourceLibrary

fun formatAppVersionDisplay(versionName: String?): String =
    formatSharedAppVersionDisplay(versionName)

object OpenSourceNotices {
    val libraries: List<OpenSourceLibrary>
        get() = SharedOpenSourceNotices.androidLibraries
}
