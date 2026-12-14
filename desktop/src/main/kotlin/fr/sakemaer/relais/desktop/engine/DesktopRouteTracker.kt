package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.features.messaging.domain.PeerRouteLookupPolicy
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteClassifier
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves live or persisted peer routes (`Local · 1 hop`, `Internet · X hops`, etc.)
 * and triggers rate-limited Reticulum path requests when opening a 1:1 conversation without a live route.
 */
internal class DesktopRouteTracker {

    private data class PathLookupAttempt(
        val timestampMs: Long,
        val onlineInterfaceIds: Set<String>,
    )

    private val lastPathLookups = ConcurrentHashMap<String, PathLookupAttempt>()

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
        scope: CoroutineScope,
    ) {
        val clean = destHash.trim().lowercase()
        if (!PeerRouteLookupPolicy.isValidPeerDestHash(clean)) return
        val t = transport ?: return
        scope.launch {
            val destBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(clean) }.getOrNull() ?: return@launch
            if (t.pathTable.getPath(destBytes) != null) return@launch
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
        }
    }
}
