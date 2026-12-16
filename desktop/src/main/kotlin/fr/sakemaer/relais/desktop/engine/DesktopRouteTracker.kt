package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.features.media.domain.MediaQualityPolicy
import fr.sakemaer.relais.features.media.domain.PeerLinkProbePolicy
import fr.sakemaer.relais.features.messaging.domain.PeerRouteLookupPolicy
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteClassifier
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.rns.RnsLinkProbeCoordinator
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves live or persisted peer routes (`Local · 1 hop`, `Internet · X hops`, etc.),
 * triggers rate-limited Reticulum path requests, and performs standard RNS link probing.
 */
internal class DesktopRouteTracker {

    private data class PathLookupAttempt(
        val timestampMs: Long,
        val onlineInterfaceIds: Set<String>,
    )

    private val lastPathLookups = ConcurrentHashMap<String, PathLookupAttempt>()
    private val probeCoordinator = RnsLinkProbeCoordinator()

    fun resolvePeerRoute(
        destHash: String,
        transport: RnsTransport?,
        identityDao: DesktopIdentityNetworkDao,
    ): PeerRouteInfo? {
        val clean = destHash.trim().lowercase()
        if (!PeerRouteLookupPolicy.isValidPeerDestHash(clean)) return null
        val destBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(clean) }.getOrNull() ?: return null
        val livePath = transport?.pathTable?.getPath(destBytes)
        if (livePath != null) {
            return PeerRouteClassifier.fromRoute(
                interfaceTypeOrKind = transport.getInterfaceKind(livePath.interfaceId)?.name,
                interfaceId = livePath.interfaceId,
                hops = livePath.hops,
            )
        }
        val persisted = identityDao.listAnnounces(500).firstOrNull {
            it.destHash.equals(clean, ignoreCase = true)
        } ?: return null
        val configuredIface = identityDao.getInterfaces().firstOrNull { it.id == persisted.viaInterface }
        if (configuredIface != null && !configuredIface.enabled) return null
        val ifaceType = configuredIface?.type
        return PeerRouteClassifier.fromRoute(
            interfaceTypeOrKind = ifaceType,
            interfaceId = persisted.viaInterface,
            hops = persisted.hops,
        )
    }

    fun requestPeerRouteIfMissing(
        destHash: String,
        transport: RnsTransport?,
        contactsDao: DesktopContactsGroupsDao,
        identityDao: DesktopIdentityNetworkDao,
        localIdentityProvider: () -> RnsIdentity?,
        scope: CoroutineScope,
    ) {
        val clean = destHash.trim().lowercase()
        if (!PeerRouteLookupPolicy.isValidPeerDestHash(clean)) return
        val t = transport ?: return
        scope.launch(Dispatchers.IO) {
            val destBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(clean) }.getOrNull() ?: return@launch
            if (t.pathTable.getPath(destBytes) != null) {
                probePeerIfEligible(clean, t, contactsDao, identityDao, localIdentityProvider(), timeoutMs = 4_500L)
                return@launch
            }
            val isBlocked = contactsDao.getContact(clean)?.isBlocked == true
            val onlineIds = t.getRegisteredInterfaces().asSequence().filter { it.isOnline }.map { it.id }.toSet()
            val now = System.currentTimeMillis()
            var allowed = false
            lastPathLookups.compute(clean) { _, prev ->
                val canReq = PeerRouteLookupPolicy.shouldRequestPathOnOpen(
                    isGroup = false,
                    destHash = clean,
                    isBlocked = isBlocked,
                    hasLivePath = false,
                    onlineInterfaceIds = onlineIds,
                    nowMs = now,
                    lastAttemptMs = prev?.timestampMs ?: 0L,
                    lastAttemptInterfaceIds = prev?.onlineInterfaceIds.orEmpty(),
                )
                if (canReq) {
                    allowed = true
                    PathLookupAttempt(now, onlineIds)
                } else {
                    prev
                }
            }
            if (!allowed) return@launch
            runCatching { t.requestPath(destBytes) }
            probePeerIfEligible(clean, t, contactsDao, identityDao, localIdentityProvider(), timeoutMs = 4_500L)
        }
    }

    suspend fun probePeerIfEligible(
        destHash: String,
        transport: RnsTransport?,
        contactsDao: DesktopContactsGroupsDao,
        identityDao: DesktopIdentityNetworkDao,
        localIdentity: RnsIdentity?,
        timeoutMs: Long = 4_500L,
    ) {
        val clean = destHash.trim().lowercase()
        if (!PeerRouteLookupPolicy.isValidPeerDestHash(clean) || SelfNoteConversation.isSelfNote(clean)) return
        val t = transport ?: return
        val destBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(clean) }.getOrNull() ?: return
        val contact = contactsDao.getContact(clean)
        val hasNonLora = t.getRegisteredInterfaces().any {
            it.isOnline && !MediaQualityPolicy.isLoraInterfaceType(it.kind.name, it.id)
        }
        val canProbe = PeerLinkProbePolicy.shouldProbePeerLink(
            isSelfNote = false,
            isBlocked = contact?.isBlocked == true,
            mediaQualityMode = identityDao.loadAppSettings().mediaQualityMode,
            peerRoute = resolvePeerRoute(clean, t, identityDao),
            hasFreshLinkMetric = t.linkMetrics.get(clean) != null,
            hasOnlineNonLoraInterface = hasNonLora,
            nowMs = System.currentTimeMillis(),
            lastProbeAttemptMs = probeCoordinator.lastAttemptMs(clean),
        )
        if (!canProbe) return

        val peerHint = contact?.publicKeyHex?.takeIf { it.length == 128 }?.let { pk ->
            runCatching { RnsIdentity.fromPublicKey(RelaisCryptoPrimitives.hexToBytes(pk)) }.getOrNull()
        }
        val localForIdentify = if (contact?.isTrusted == true) localIdentity else null
        probeCoordinator.probePeerLink(
            transport = t,
            destHash16 = destBytes,
            peerIdentityHint = peerHint,
            localIdentityForIdentify = localForIdentify,
            timeoutMs = timeoutMs,
        )
    }

    suspend fun ensurePeerLinkMetricsBeforeMedia(
        convId: String,
        isGroup: Boolean,
        transport: RnsTransport?,
        contactsDao: DesktopContactsGroupsDao,
        identityDao: DesktopIdentityNetworkDao,
        localIdentity: RnsIdentity?,
        timeoutMs: Long = 2_500L,
    ) {
        if (!isGroup) {
            probePeerIfEligible(convId, transport, contactsDao, identityDao, localIdentity, timeoutMs = timeoutMs)
            return
        }
        val localHex = identityDao.getLocalIdentityRow()?.lxmfDestHex.orEmpty()
        val members = contactsDao.listGroupMembers(convId)
            .map { it.memberDestHash.trim().lowercase() }
            .filter { it.isNotEmpty() && !it.equals(localHex.trim(), ignoreCase = true) }
        if (members.isEmpty()) return
        withTimeoutOrNull(timeoutMs) {
            coroutineScope {
                members.forEach { member ->
                    launch { probePeerIfEligible(member, transport, contactsDao, identityDao, localIdentity, timeoutMs = timeoutMs) }
                }
            }
        }
    }
}
