/*
 * Relais app-specific Kotlin lxst.telephony interoperability implementation (:relais-lxst).
 * Based on LXST - Copyright (c) Mark Qvist (unsigned.io), https://github.com/markqvist/LXST
 * Upstream LXST license: CC BY-NC-ND 4.0 (https://creativecommons.org/licenses/by-nc-nd/4.0/)
 * Strictly non-commercial; excluded from CC BY-NC-SA 4.0 derivative/redistribution grants (see relais-lxst/LICENSE).
 */
package fr.sakemaer.relais.reticulum.lxst

import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.rns.RnsAnnounceTimebase
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsTransport

/**
 * Announces `lxst.telephony` destinations and throttles local path-request replies.
 */
internal object LxstTelephonyAnnouncer {

    suspend fun announceTelephony(
        transport: RnsTransport,
        localIdentity: RnsIdentity,
        telephonyDestHash: ByteArray,
        telephonyDestHex: String,
        preferredInterfaceId: String? = null,
        pathResponse: Boolean = false,
    ): Boolean {
        val nameHash = RnsDestination.nameHash(LxstConstants.APP_NAME, LxstConstants.ASPECT_TELEPHONY)
        val dstStamp = transport.getOrCreateDestinationStamp(telephonyDestHash, localIdentity.publicKey, nameHash)
        if (transport.stampConfig.stampDestinations && dstStamp == null) return false
        val pkt = RnsDestination.buildAnnouncePacket(
            identity = localIdentity,
            appName = LxstConstants.APP_NAME,
            LxstConstants.ASPECT_TELEPHONY,
            appData = null,
            context = if (pathResponse) RnsConstants.CONTEXT_PATH_RESPONSE else RnsConstants.CONTEXT_NONE,
            destinationStamp14 = dstStamp,
            linkRequestCost = transport.stampConfig.destinationLinkCost,
            announceEmittedSec = RnsAnnounceTimebase.nextEmittedTimeSec(telephonyDestHex),
        )
        return transport.sendPacket(pkt, preferredInterfaceId)
    }
}
