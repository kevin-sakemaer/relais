package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.features.location.domain.model.ContactLocationTrack
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryParser
import fr.sakemaer.relais.reticulum.lxmf.LxmfContactCardCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.shared.core.SharedAnnounce

internal data class DesktopContactProfileMeta(
    val sharedMediaCount: Int = 0,
    val hasTelemetry: Boolean = false,
    val isTelemetryLiveNow: Boolean = false,
    val latestAnnouncedName: String? = null,
)

internal object DesktopContactProfileHelper {
    fun loadContactProfileMeta(
        destHash: String,
        contactsDao: DesktopContactsGroupsDao,
        messagesDao: DesktopMessagesDao,
        announces: List<SharedAnnounce>,
        nowMs: Long = System.currentTimeMillis(),
    ): DesktopContactProfileMeta {
        val clean = destHash.trim().lowercase()
        val mediaCount = messagesDao.countSharedMedia(clean)
        val rows = contactsDao.listRecentTelemetryJson(clean, sinceMs = nowMs - ContactLocationTrack.LAST_24_HOURS_MS)
        val pairs = rows.map { (tsMs, json) -> json to tsMs }
        val overview = ContactTelemetryParser.buildOverview(last24hSamples = pairs, latestFallback = null, nowMs = nowMs).activeWithinWindowAt(nowMs)
        val latestAnnounced = announces.firstOrNull {
            it.destHash.equals(clean, ignoreCase = true) && it.aspect == "lxmf.delivery"
        }?.displayName?.takeIf { it.isNotBlank() }
        return DesktopContactProfileMeta(
            sharedMediaCount = mediaCount,
            hasTelemetry = overview.hasAnyTelemetry,
            isTelemetryLiveNow = overview.isActivelyLiveAt(nowMs),
            latestAnnouncedName = latestAnnounced,
        )
    }

    suspend fun introduceTwoContacts(
        firstDest: String,
        secondDest: String,
        introNote: String,
        contactsDao: DesktopContactsGroupsDao,
        router: LxmfRouter?,
    ): Boolean {
        val activeRouter = router ?: return false
        val first = contactsDao.getContact(firstDest) ?: return false
        val second = contactsDao.getContact(secondDest) ?: return false
        if (first.destHash.equals(second.destHash, ignoreCase = true)) return false
        val cleanNote = introNote.trim()
        val cardOfSecond = LxmfContactCardCodec.ContactCardPayload(
            destHashHex = second.destHash,
            displayName = second.displayName,
            publicKeyHex = second.publicKeyHex.takeIf { it.length == 128 },
            introNote = cleanNote,
        )
        val cardOfFirst = LxmfContactCardCodec.ContactCardPayload(
            destHashHex = first.destHash,
            displayName = first.displayName,
            publicKeyHex = first.publicKeyHex.takeIf { it.length == 128 },
            introNote = cleanNote,
        )
        activeRouter.sendMessage(
            RelaisCryptoPrimitives.hexToBytes(first.destHash),
            content = LxmfContactCardCodec.buildFallbackBody(cardOfSecond),
            fields = LxmfContactCardCodec.encodeFields(cardOfSecond),
        )
        activeRouter.sendMessage(
            RelaisCryptoPrimitives.hexToBytes(second.destHash),
            content = LxmfContactCardCodec.buildFallbackBody(cardOfFirst),
            fields = LxmfContactCardCodec.encodeFields(cardOfFirst),
        )
        return true
    }
}
