package fr.sakemaer.relais.features.settings.domain.repository

interface ApkShareGateway {
    fun shareInstalledApk(): Boolean
    fun sendInstalledApkToContact(recipientDestHash: String): Boolean
}
