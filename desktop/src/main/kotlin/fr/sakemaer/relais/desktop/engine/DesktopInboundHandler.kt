package fr.sakemaer.relais.desktop.engine

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.core.time.WallClock
import fr.sakemaer.relais.desktop.data.DesktopContactsGroupsDao
import fr.sakemaer.relais.desktop.data.DesktopIdentityNetworkDao
import fr.sakemaer.relais.desktop.data.DesktopMessagesDao
import fr.sakemaer.relais.desktop.platform.DesktopPlatformActions
import fr.sakemaer.relais.desktop.platform.DesktopVault
import fr.sakemaer.relais.features.advanced.domain.classifyAnnounceAspect
import fr.sakemaer.relais.features.messaging.domain.TypingIndicatorPolicy
import fr.sakemaer.relais.features.messaging.domain.model.PeerTypingState
import fr.sakemaer.relais.features.messaging.domain.model.TypingKind
import fr.sakemaer.relais.features.messaging.domain.usecase.ProcessInboundLxmfUseCase
import fr.sakemaer.relais.features.privacy.domain.policy.NotificationVisibilityPolicy
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.LxmfTelemetryCodec
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import fr.sakemaer.relais.shared.core.SharedAnnounce
import fr.sakemaer.relais.shared.core.SharedTypingActivity
import fr.sakemaer.relais.shared.core.SharedTypingSummary
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class DesktopInboundHandler(
    private val identityDao: DesktopIdentityNetworkDao,
    private val contactsDao: DesktopContactsGroupsDao,
    private val messagesDao: DesktopMessagesDao,
    private val vault: DesktopVault,
    private val platform: DesktopPlatformActions,
) {
    private val typingStates = ConcurrentHashMap<String, MutableMap<String, PeerTypingState>>()
    private val systemWallClock = object : WallClock {
        override fun currentTimeMillis(): Long = System.currentTimeMillis()
    }
    private val storageAdapter = DesktopInboundStorageAdapter(
        identityDao = identityDao,
        contactsDao = contactsDao,
        messagesDao = messagesDao,
        vault = vault,
        typingStates = typingStates,
        onInboundMessageStored = { onInboundMessageSeqIncrement?.invoke() },
    )
    private val processInboundUseCase = ProcessInboundLxmfUseCase(storageAdapter, systemWallClock)

    var onDataChanged: (() -> Unit)? = null
    var onInboundMessageSeqIncrement: (() -> Unit)? = null
    @Volatile var isWindowFocusedProvider: () -> Boolean = { true }
    @Volatile var visibleConversationIdProvider: () -> String? = { null }
    private val typingPruneScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var typingPruneJob: Job? = null

    private fun scheduleTypingExpiryRefresh() {
        val nextExpiry = typingStates.values.asSequence().flatMap { it.values.asSequence() }.minOfOrNull { it.expiresAtMs }
            ?: return
        val waitMs = (nextExpiry - System.currentTimeMillis() + 120L).coerceAtLeast(150L)
        typingPruneJob?.cancel()
        typingPruneJob = typingPruneScope.launch {
            delay(waitMs)
            val now = System.currentTimeMillis()
            var removed = false
            typingStates.entries.forEach { (_, map) ->
                if (map.entries.removeIf { it.value.expiresAtMs < now }) removed = true
            }
            if (removed) onDataChanged?.invoke()
            scheduleTypingExpiryRefresh()
        }
    }

    fun classifyAnnounceAspect(identity: RnsIdentity, destHash: ByteArray): String =
        classifyAnnounceAspect(identity = identity, destinationHash = destHash)

    fun handleAnnounce(
        evt: RnsTransport.InboundAnnounceEvent,
        transport: RnsTransport? = null,
    ): Pair<String, String> {
        val ann = evt.announce
        val aspect = classifyAnnounceAspect(ann.identity, ann.destinationHash)
        val name = when (aspect) {
            "lxmf.propagation" -> {
                val meta = LxmaUriCodec.decodePropagationAnnounceAppData(ann.appData)
                meta.stampCost?.let { transport?.pathTable?.rememberPropagationStampCost(ann.destinationHash, it) }
                meta.stampCostExact?.let { transport?.pathTable?.rememberPropagationStampCostExact(ann.destinationHash, it) }
                meta.perTransferLimitKb?.takeIf { it > 0 }?.let {
                    transport?.pathTable?.rememberPropagationTransferLimitKb(ann.destinationHash, it)
                    identityDao.putSetting(DesktopPropagationSelector.transferLimitKey(ann.destHashHex), it.toString())
                }
                meta.displayName
            }
            "lxmf.delivery" -> {
                val meta = LxmaUriCodec.decodeAnnounceAppData(ann.appData)
                meta.stampCostExact?.let { transport?.pathTable?.rememberLxmfStampCostExact(ann.destinationHash, it) }
                    ?: meta.stampCost?.let { transport?.pathTable?.rememberLxmfStampCost(ann.destinationHash, it) }
                meta.displayName
            }
            else -> LxmaUriCodec.decodeAnnounceAppData(ann.appData).displayName
        }
        val annPubHex = RelaisCryptoPrimitives.toHexLower(ann.identity.publicKey)
        val activePath = transport?.pathTable?.getPath(ann.destinationHash)
        identityDao.upsertAnnounce(
            SharedAnnounce(
                destHash = ann.destHashHex,
                identityHash = ann.identity.hexHash,
                publicKeyHex = annPubHex,
                displayName = name,
                aspect = aspect,
                hops = activePath?.hops ?: ann.hops,
                viaInterface = activePath?.interfaceId ?: evt.interfaceId,
                lastSeenMs = System.currentTimeMillis(),
            ),
        )
        if (aspect == "lxmf.delivery") {
            contactsDao.getContact(ann.destHashHex)?.let { existing ->
                if (existing.publicKeyHex.isBlank() || (name.isNotBlank() && existing.announcedName != name)) {
                    contactsDao.upsertContact(
                        destHash = existing.destHash,
                        displayName = name.ifBlank { existing.displayName },
                        identityHash = ann.identity.hexHash,
                        publicKeyHex = annPubHex,
                        trustState = when {
                            existing.isBlocked -> "BLOCKED"
                            existing.isTrusted -> "TRUSTED"
                            else -> "REQUEST_PENDING"
                        },
                    )
                }
            }
        }
        return aspect to name
    }

    fun handleInboundLxmf(msg: LxmfMessage, router: LxmfRouter, onReplyTelemetry: (String) -> Unit) {
        val senderHex = msg.sourceHex.lowercase()
        if (senderHex == router.deliveryDestHex.lowercase()) return

        if (LxmfTelemetryCodec.isTelemeterRequest(msg.fields) &&
            contactsDao.getContact(senderHex)?.isTrusted == true
        ) {
            onReplyTelemetry(senderHex)
        }

        val notif = processInboundUseCase.execute(msg)
        if (notif != null) {
            val shouldPopup = NotificationVisibilityPolicy.shouldShowMessageNotification(
                appInForeground = isWindowFocusedProvider(),
                isConversationMuted = messagesDao.isMuted(notif.conversationId),
                activeConversationId = visibleConversationIdProvider(),
                incomingConversationId = notif.conversationId,
                messageTimestampMs = if (notif.timestampMs > 0L) notif.timestampMs else (msg.timestampSeconds * 1000.0).toLong(),
                nowMs = System.currentTimeMillis(),
                maxAgeMs = NotificationVisibilityPolicy.DEFAULT_DESKTOP_MAX_AGE_MS,
            )
            if (shouldPopup) {
                platform.notifyMessage(notif.title, notif.preview, notif.conversationId)
            }
        }
        if (typingStates.values.any { it.isNotEmpty() }) {
            scheduleTypingExpiryRefresh()
        }
        onDataChanged?.invoke()
    }

    fun getTypingSummary(convId: String, isGroup: Boolean = false, senderResolver: (String) -> String): SharedTypingSummary? {
        val now = System.currentTimeMillis()
        val m = typingStates[convId.lowercase()] ?: return null
        m.entries.removeIf { it.value.expiresAtMs < now }
        if (m.isEmpty()) return null
        val summary = TypingIndicatorPolicy.summarizeActiveTypers(m.values.toList(), isGroup, senderResolver) ?: return null
        val names = m.keys.map { senderResolver(it) }
        val act = if (summary.allVoice || m.values.any { it.kind == TypingKind.VOICE }) {
            SharedTypingActivity.VOICE
        } else {
            SharedTypingActivity.TEXT
        }
        return SharedTypingSummary(act, names)
    }
}
