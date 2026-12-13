package fr.sakemaer.relais.service

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.data.db.ContactsAndGroupsDao
import fr.sakemaer.relais.data.db.IdentityAndSettingsDao
import fr.sakemaer.relais.features.messaging.domain.TypingIndicatorPolicy
import fr.sakemaer.relais.features.messaging.domain.model.GroupTypingCandidate
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteClassifier
import fr.sakemaer.relais.features.messaging.domain.model.PeerRouteInfo
import fr.sakemaer.relais.features.messaging.domain.model.SelfNoteConversation
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfGroupCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfTypingCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Throttles and dispatches ephemeral opportunistic typing / voice-recording signals
 * strictly to capable peers reachable over fast links (LAN/TCP), skipping LoRa/BLE.
 */
internal object RelaisTypingDispatcher {

    private val lastSentByConv = ConcurrentHashMap<String, Pair<TypingKind?, Long>>()

    fun resetLocalThrottle(conversationId: String) {
        val clean = conversationId.trim().lowercase()
        if (clean.isNotEmpty()) {
            lastSentByConv.remove(clean)
        }
    }

    fun notifyLocalActivity(
        conversationId: String,
        isGroup: Boolean,
        activity: TypingKind?,
        identityDao: IdentityAndSettingsDao,
        contactsDao: ContactsAndGroupsDao,
        dispatcher: RelaisOutboundDispatcher,
        engineCoordinator: RelaisNodeEngineCoordinator,
    ) {
        val cleanConv = conversationId.trim().lowercase()
        if (cleanConv.isEmpty() || SelfNoteConversation.isSelfNote(cleanConv)) return
        val now = System.currentTimeMillis()
        val prev = lastSentByConv[cleanConv]
        if (!TypingIndicatorPolicy.shouldTransmitActivity(activity, prev?.first, prev?.second ?: 0L, now)) {
            return
        }
        if (!identityDao.getPrivacySettings().typingIndicatorsEnabled) {
            lastSentByConv.remove(cleanConv)
            return
        }
        val router = engineCoordinator.lxmfRouter ?: return
        val transport = engineCoordinator.transport ?: return
        val routes = RelaisRuntimeState.peerRoutes.value

        val targets: List<String> = if (!isGroup) {
            val peerHex = LxmaUriCodec.normalizeDestHashHex(cleanConv) ?: return
            val contact = contactsDao.getContact(peerHex)
            val route = routes[peerHex]?.toRouteInfo()
            val eligible = TypingIndicatorPolicy.canSendToDirectPeer(
                typingEnabled = true,
                isSelfNote = false,
                peerSupportsTyping = contact?.supportsTypingIndicators == true,
                route = route,
            )
            if (eligible) listOf(peerHex) else emptyList()
        } else {
            val localHex = router.deliveryDestHex.lowercase()
            val peerMembers = contactsDao.listGroupMembers(cleanConv, activeOnly = true)
                .map { it.memberDestHash.trim().lowercase() }
                .filter { it.isNotEmpty() && it != localHex }
                .distinct()
            val candidates = peerMembers.mapNotNull { memberHex ->
                val cleanPeer = LxmaUriCodec.normalizeDestHashHex(memberHex) ?: return@mapNotNull null
                val contact = contactsDao.getContact(cleanPeer)
                GroupTypingCandidate(
                    destHash = cleanPeer,
                    supportsTyping = contact?.supportsTypingIndicators == true,
                    route = routes[cleanPeer]?.toRouteInfo(),
                )
            }
            TypingIndicatorPolicy.filterEligibleGroupTargets(
                typingEnabled = true,
                totalActivePeerCount = peerMembers.size,
                candidates = candidates,
            )
        }

        if (targets.isEmpty()) {
            if (activity == null) lastSentByConv.remove(cleanConv)
            return
        }

        if (activity == null) {
            lastSentByConv.remove(cleanConv)
        } else {
            lastSentByConv[cleanConv] = activity to now
        }

        val wireActivity = when (activity) {
            null -> LxmfTypingCodec.TypingActivity.STOP
            TypingKind.TEXT -> LxmfTypingCodec.TypingActivity.TEXT
            TypingKind.VOICE -> LxmfTypingCodec.TypingActivity.VOICE
        }
        val fields = LinkedHashMap(
            LxmfTypingCodec.encodeTypingFields(wireActivity, TypingIndicatorPolicy.DEFAULT_DISPLAY_TTL_MS),
        )
        if (isGroup) {
            val group = contactsDao.getGroup(cleanConv)
            val members = contactsDao.listGroupMembers(cleanConv, activeOnly = true)
            fields.putAll(
                LxmfGroupCodec.encodeFields(
                    LxmfGroupCodec.GroupEnvelope(
                        groupIdHex = cleanConv,
                        action = LxmfGroupCodec.GroupAction.MESSAGE,
                        groupName = group?.name.orEmpty(),
                        members = members.map {
                            LxmfGroupCodec.GroupMemberDescriptor(
                                it.memberDestHash,
                                it.displayName,
                                it.publicKeyHex.takeIf { pk -> pk.length == 128 },
                            )
                        },
                    ),
                ),
            )
        }

        engineCoordinator.serviceScope.launch(Dispatchers.IO) {
            for (targetHex in targets) {
                val destBytes = runCatching { RelaisCryptoPrimitives.hexToBytes(targetHex) }.getOrNull() ?: continue
                val hint = dispatcher.preseedTargetIdentity(targetHex, transport)
                runCatching { router.sendOpportunisticEphemeral(destBytes, fields, hint) }
            }
        }
    }

    private fun RelaisRuntimeState.PeerRouteSnapshot.toRouteInfo(): PeerRouteInfo =
        PeerRouteClassifier.fromRoute(interfaceType, interfaceId, hops)
}
