package fr.sakemaer.relais.service

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.data.db.ContactTrustState
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import fr.sakemaer.relais.features.media.domain.PeerLinkProbePolicy
import fr.sakemaer.relais.features.messaging.domain.PeerRouteLookupPolicy
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteClassifier
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.rns.RnsLinkProbeCoordinator
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Coordinates standard RNS link probing on Android (when opening a conversation/profile
 * or before sending the first media attachment in Auto quality mode).
 */
internal class RelaisPeerLinkProbeHelper {

    private val probeCoordinator = RnsLinkProbeCoordinator()

    suspend fun probePeerIfEligible(
        destHash: String,
        contactsDao: ContactsAndGroupsDao,
        identityDao: IdentityAndSettingsDao,
        engineCoordinator: RelaisNodeEngineCoordinator,
        timeoutMs: Long = 4_500L,
    ) {
        val clean = destHash.trim().lowercase()
        if (!PeerRouteLookupPolicy.isValidPeerDestHash(clean) || SelfNoteConversation.isSelfNote(clean)) return
        val t = engineCoordinator.transport ?: return
        val destBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(clean) }.getOrNull() ?: return
        val contact = contactsDao.getContact(clean)
        val isBlocked = contact?.trustState == ContactTrustState.BLOCKED
        val isTrusted = contact?.trustState == ContactTrustState.TRUSTED
        val onlineTypes = RelaisRuntimeState.snapshot.value.interfaceStatuses
            .asSequence()
            .filter { it.online }
            .map { it.type }
            .toList()
        val hasNonLora = onlineTypes.any { !MediaQualityPolicy.isLoraInterfaceType(it, it) }
        val livePath = t.pathTable.getPath(destBytes)
        val route = livePath?.let {
            PeerRouteClassifier.fromRoute(t.getInterfaceKind(it.interfaceId)?.name, it.interfaceId, it.hops)
        } ?: RelaisRuntimeState.peerRoutes.value[clean]?.let {
            PeerRouteClassifier.fromRoute(it.interfaceType, it.interfaceId, it.hops)
        }
        val canProbe = PeerLinkProbePolicy.shouldProbePeerLink(
            isSelfNote = false,
            isBlocked = isBlocked,
            mediaQualityMode = identityDao.getMediaQualityMode(),
            peerRoute = route,
            hasFreshLinkMetric = t.linkMetrics.get(clean) != null,
            hasOnlineNonLoraInterface = hasNonLora,
            nowMs = System.currentTimeMillis(),
            lastProbeAttemptMs = probeCoordinator.lastAttemptMs(clean),
        )
        if (!canProbe) return

        val peerHint = contact?.publicKeyHex?.takeIf { it.length == 128 }?.let { pk ->
            runCatching { RnsIdentity.fromPublicKey(RelaisCryptoPrimitives.hexToBytes(pk)) }.getOrNull()
        }
        val localForIdentify = if (isTrusted) engineCoordinator.localIdentity else null
        probeCoordinator.probePeerLink(
            transport = t,
            destHash16 = destBytes,
            peerIdentityHint = peerHint,
            localIdentityForIdentify = localForIdentify,
            timeoutMs = timeoutMs,
        )
    }

    suspend fun ensureMetricsBeforeMedia(
        conversationId: String,
        isGroup: Boolean,
        contactsDao: ContactsAndGroupsDao,
        identityDao: IdentityAndSettingsDao,
        engineCoordinator: RelaisNodeEngineCoordinator,
        timeoutMs: Long = 2_500L,
    ) {
        if (!isGroup) {
            probePeerIfEligible(conversationId, contactsDao, identityDao, engineCoordinator, timeoutMs = timeoutMs)
            return
        }
        val localHex = identityDao.getLocalIdentityRow()?.lxmfDestHash.orEmpty()
        val members = contactsDao.listGroupMembers(conversationId, activeOnly = true)
            .map { it.memberDestHash.trim().lowercase() }
            .filter { it.isNotEmpty() && !it.equals(localHex.trim(), ignoreCase = true) }
        if (members.isEmpty()) return
        withTimeoutOrNull(timeoutMs) {
            coroutineScope {
                members.forEach { member ->
                    launch { probePeerIfEligible(member, contactsDao, identityDao, engineCoordinator, timeoutMs = timeoutMs) }
                }
            }
        }
    }
}
