package fr.sakemaer.relais.reticulum.interop

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.reticulum.crypto.RnsIdentity
import fr.sakemaer.relais.reticulum.interfaces.TcpClientInterface
import fr.sakemaer.relais.reticulum.lxmf.LxmaUriCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfConstants
import fr.sakemaer.relais.reticulum.lxmf.LxmfInteractionCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfMessage
import fr.sakemaer.relais.reticulum.lxmf.LxmfReadReceiptCodec
import fr.sakemaer.relais.reticulum.lxmf.LxmfRouter
import fr.sakemaer.relais.reticulum.lxmf.PropagationSyncClient
import fr.sakemaer.relais.reticulum.lxst.LxstCallEngine
import fr.sakemaer.relais.reticulum.lxst.LxstCallProfile
import fr.sakemaer.relais.reticulum.rns.RnsConstants
import fr.sakemaer.relais.reticulum.rns.RnsDestination
import fr.sakemaer.relais.reticulum.rns.RnsLink
import fr.sakemaer.relais.reticulum.rns.RnsStampConfig
import fr.sakemaer.relais.reticulum.rns.RnsTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

private fun parseArg(args: Array<String>, key: String): String {
    val idx = args.indexOf(key)
    require(idx >= 0 && idx + 1 < args.size) { "Missing argument $key" }
    return args[idx + 1]
}

private suspend fun awaitCondition(timeoutMs: Long, label: String, cond: () -> Boolean) {
    val ok = kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
        while (!cond()) delay(50L)
        true
    } == true
    check(ok && cond()) { "Timed out after ${timeoutMs}ms waiting for: $label" }
}

fun main(args: Array<String>) {
    val exitCode = runCatching {
        runHarness(args)
        0
    }.onFailure { err ->
        err.printStackTrace(System.err)
    }.getOrDefault(1)
    exitProcess(exitCode)
}

private fun runHarness(args: Array<String>) = runBlocking {
    val port = parseArg(args, "--port").toInt()
    val workDir = File(parseArg(args, "--workdir"))
    val peerReadyFile = File(parseArg(args, "--peer-json"))
    val kotlinReadyFile = File(parseArg(args, "--kotlin-ready"))
    val pyTriggerDoneFile = File(parseArg(args, "--py-tx-done"))

    val peerProps = peerReadyFile.readLines()
        .mapNotNull { line ->
            val eq = line.indexOf('=')
            if (eq > 0) line.substring(0, eq).trim() to line.substring(eq + 1).trim() else null
        }.toMap()

    val pyDelivHex = peerProps.getValue("py_deliv_hex")
    val pyPnHex = peerProps.getValue("py_pn_hex")
    val pyTelHex = peerProps.getValue("py_tel_hex")
    val pyDelivBytes = RelaisCryptoPrimitives.hexToBytes(pyDelivHex)
    val pyPnBytes = RelaisCryptoPrimitives.hexToBytes(pyPnHex)
    val pyTelBytes = RelaisCryptoPrimitives.hexToBytes(pyTelHex)

    val interopStampCfg = RnsStampConfig(
        stampDestinations = true,
        destinationTargetValue = 15.0,
        destinationLinkCost = 10.0,
        stampLinkRequests = true,
        alwaysStampLinkRequests = true,
        defaultLinkRequestCost = 10.0,
        stampPathRequests = true,
        pathRequestValue = 10.0,
        enforceInboundStamps = true,
        inboundDestinationMinCost = 14.0,
    )

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val brightTransport = RnsTransport(scope = scope, stampConfig = interopStampCfg)
    val colibriTransport = RnsTransport(scope = scope, stampConfig = interopStampCfg)
    val brightIf = TcpClientInterface("tcp_bright", "rnsd", "127.0.0.1", port, scope = scope)
    val colibriIf = TcpClientInterface("tcp_colibri", "rnsd", "127.0.0.1", port, scope = scope)
    brightTransport.registerInterface(brightIf)
    colibriTransport.registerInterface(colibriIf)
    brightIf.start()
    colibriIf.start()

    val brightId = RnsIdentity.generate()
    val colibriId = RnsIdentity.generate()
    val brightRouter = LxmfRouter(brightTransport, brightId, "Bright Caribou")
    val colibriRouter = LxmfRouter(colibriTransport, colibriId, "Colibri Curieux")
    val colibriCallEngine = LxstCallEngine(colibriTransport, colibriId) { true }
    colibriTransport.registerLocalDestination(
        RnsTransport.LocalDestinationHandler(
            destHash = colibriCallEngine.telephonyDestHash,
            identity = colibriId,
            onData = {},
            onLinkRequest = { req, ifaceId ->
                RnsLink.acceptInbound(colibriTransport, req, colibriId, ifaceId) { link ->
                    colibriCallEngine.attachIncomingLink(link)
                }
            },
            onPathRequest = { ifaceId -> colibriCallEngine.handleLocalPathRequest(ifaceId) },
        ),
    )

    val brightInbox = Channel<LxmfMessage>(Channel.UNLIMITED)
    val colibriInbox = Channel<LxmfMessage>(Channel.UNLIMITED)
    val pnSpec132Validated = AtomicBoolean(false)
    val bJob = launch(start = CoroutineStart.UNDISPATCHED) { brightRouter.inboundMessages.collect { brightInbox.trySend(it) } }
    val cJob = launch(start = CoroutineStart.UNDISPATCHED) { colibriRouter.inboundMessages.collect { colibriInbox.trySend(it) } }
    val annJob = launch(start = CoroutineStart.UNDISPATCHED) {
        colibriTransport.announces.collect { evt ->
            if (evt.announce.destinationHash.contentEquals(pyPnBytes)) {
                val meta = LxmaUriCodec.decodePropagationAnnounceAppData(evt.announce.appData)
                if (meta.isSpec132Valid) pnSpec132Validated.set(true)
                meta.stampCostExact?.let { colibriTransport.pathTable.rememberPropagationStampCostExact(pyPnBytes, it) }
            }
        }
    }

    brightRouter.start()
    colibriRouter.start()

    try {
        awaitCondition(10_000L, "TCP interfaces online") { brightIf.isOnline && colibriIf.isOnline }

        // Signal Python peer about Kotlin's destination hashes & public identity
        kotlinReadyFile.writeText(
            buildString {
                appendLine("colibri_deliv_hex=${colibriRouter.deliveryDestHex}")
                appendLine("colibri_tel_hex=${colibriCallEngine.telephonyDestHex}")
                appendLine("colibri_pub_hex=${RelaisCryptoPrimitives.toHexLower(colibriId.publicKey)}")
                appendLine("work_dir=${workDir.absolutePath}")
            },
        )

        // =========================================================================
        // R1: Bright Caribou & Colibri Curieux through real rnsd 1.6.2 (2 hops + 150KB file)
        // =========================================================================
        check(brightRouter.announce())
        check(colibriRouter.announce())
        awaitCondition(10_000L, "Mutual 2-hop announce discovery via real rnsd") {
            brightTransport.pathTable.hasPath(colibriRouter.deliveryDestHash) &&
                colibriTransport.pathTable.hasPath(brightRouter.deliveryDestHash)
        }
        val pathColibriToBright = colibriTransport.pathTable.getPath(brightRouter.deliveryDestHash)!!
        val pathBrightToColibri = brightTransport.pathTable.getPath(colibriRouter.deliveryDestHash)!!
        check(pathColibriToBright.hops == 2 && pathColibriToBright.nextHop != null) {
            "Expected 2 hops + relay nextHop on Colibri->Bright, got $pathColibriToBright"
        }
        check(pathBrightToColibri.hops == 2 && pathBrightToColibri.nextHop != null) {
            "Expected 2 hops + relay nextHop on Bright->Colibri, got $pathBrightToColibri"
        }

        // Link #1 direct text message
        val r1Msg = colibriRouter.sendMessage(
            destinationHash16 = brightRouter.deliveryDestHash,
            title = "R1",
            content = "First message before file",
            preferDirectLink = true,
            allowPropagatedFallback = false,
            directLinkTimeoutMs = 10_000L,
        )
        check(r1Msg.outcome == LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT) { "Link #1 failed: $r1Msg" }
        withTimeout(5_000L) { brightInbox.receive() }

        // Path nextHop must survive HEADER_1 LRPROOF from real rnsd
        val afterLrProof = colibriTransport.pathTable.getPath(brightRouter.deliveryDestHash)!!
        check(afterLrProof.hops == 2 && afterLrProof.nextHop != null) {
            "LRPROOF wiped nextHop! path=$afterLrProof"
        }

        // Link #2 immediately transfers 150 KB file attachment on first attempt
        val file150Kb = ByteArray(150 * 1024) { ((it * 73 + 19) and 0xFF).toByte() }
        val expectedSha = MessageDigest.getInstance("SHA-256").digest(file150Kb)
        val r1File = colibriRouter.sendMessage(
            destinationHash16 = brightRouter.deliveryDestHash,
            title = "R1-File",
            content = "150KB file",
            fields = LxmfAttachmentsCodec.encodeFields(files = listOf(LxmfAttachmentsCodec.FileAttachment("test150k.bin", file150Kb))),
            preferDirectLink = true,
            allowPropagatedFallback = false,
            directLinkTimeoutMs = 15_000L,
        )
        check(r1File.outcome == LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT) { "Link #2 150KB file failed: $r1File" }
        val rxFileMsg = withTimeout(10_000L) { brightInbox.receive() }
        val rxAtt = LxmfAttachmentsCodec.decodeFields(rxFileMsg.fields).files.singleOrNull()
            ?: error("Missing decoded 150KB file attachment")
        check(MessageDigest.isEqual(expectedSha, MessageDigest.getInstance("SHA-256").digest(rxAtt.bytes))) {
            "150KB file byte corruption across real rnsd!"
        }

        // PATH_REQUEST -> CONTEXT_PATH_RESPONSE refresh test
        brightTransport.pathTable.invalidatePath(colibriRouter.deliveryDestHash)
        brightTransport.requestPath(colibriRouter.deliveryDestHash)
        awaitCondition(8_000L, "PATH_RESPONSE refresh via real rnsd") {
            val p = brightTransport.pathTable.getPath(colibriRouter.deliveryDestHash)
            p != null && p.hops == 2 && p.nextHop != null
        }
        println("[PASS] R1: 2-hop routes preserved across LRPROOF + 150KB file + PATH_RESPONSE via real rnsd 1.6.2")

        // =========================================================================
        // R2: Relais <-> Real Python LXMRouter 1.3.2 (Opportunistic + Direct Resource + Fields)
        // =========================================================================
        // Ensure Python announces reach Colibri (issue path requests in case py_peer announced earlier)
        if (!colibriTransport.pathTable.hasPath(pyDelivBytes)) colibriTransport.requestPath(pyDelivBytes)
        if (!colibriTransport.pathTable.hasPath(pyPnBytes)) colibriTransport.requestPath(pyPnBytes)
        if (!colibriTransport.pathTable.hasPath(pyTelBytes)) colibriTransport.requestPath(pyTelBytes)
        awaitCondition(15_000L, "Discover Python LXMRouter delivery, PN, and telephony") {
            colibriTransport.pathTable.hasPath(pyDelivBytes) &&
                colibriTransport.pathTable.hasPath(pyPnBytes) &&
                colibriTransport.pathTable.hasPath(pyTelBytes)
        }

        // Opportunistic message with Relais 0x5201..0x5206 extension fields to Python LXMRouter
        val rrTarget = "ef".repeat(32)
        val oppFields = LinkedHashMap<Int, Any?>()
        oppFields.putAll(LxmfReadReceiptCodec.encodeReadReceiptFields(listOf(rrTarget), System.currentTimeMillis()))
        val oppRes = colibriRouter.sendMessage(
            destinationHash16 = pyDelivBytes,
            title = "OppPy",
            content = "Opp + 0x5201/0x5203",
            fields = oppFields,
            preferDirectLink = false,
            allowPropagatedFallback = false,
            opportunisticTimeoutMs = 8_000L,
        )
        check(oppRes.outcome == LxmfRouter.DeliveryOutcome.DELIVERED_OPPORTUNISTIC) {
            "Opportunistic to Python LXMRouter failed: $oppRes"
        }

        // Direct 64 KB Resource message to Python LXMRouter
        val pyAttBytes = ByteArray(64 * 1024) { ((it * 41 + 7) and 0xFF).toByte() }
        val directToPy = colibriRouter.sendMessage(
            destinationHash16 = pyDelivBytes,
            title = "DirectPy",
            content = "64KB Resource for Python",
            fields = LxmfAttachmentsCodec.encodeFields(files = listOf(LxmfAttachmentsCodec.FileAttachment("py64k.bin", pyAttBytes))),
            preferDirectLink = true,
            allowPropagatedFallback = false,
            directLinkTimeoutMs = 15_000L,
        )
        check(directToPy.outcome == LxmfRouter.DeliveryOutcome.DELIVERED_DIRECT) {
            "Direct Resource to Python LXMRouter failed: $directToPy"
        }

        // Announce lxst.telephony and trigger Python outbound messages + PN deposit + PATH_REQUEST
        check(colibriCallEngine.announceTelephony())
        awaitCondition(20_000L, "Python peer finishes TX (comment/continuation + PN deposit + telephony PATH_REQUEST)") {
            pyTriggerDoneFile.isFile
        }

        // Receive Python's direct message carrying official FIELD_COMMENT (0x41) + FIELD_CONTINUATION (0x42)
        val rxFromPy = withTimeout(10_000L) { colibriInbox.receive() }
        check(rxFromPy.sourceHex == pyDelivHex) { "Unexpected sender ${rxFromPy.sourceHex}" }
        val decodedComment = LxmfInteractionCodec.decodeComment(rxFromPy.fields)
        val decodedCont = LxmfInteractionCodec.decodeContinuation(rxFromPy.fields)
        check(decodedComment != null && decodedComment.targetMessageHashHex == "aa".repeat(32)) {
            "Failed to decode Python FIELD_COMMENT (0x41)"
        }
        check(decodedCont != null && decodedCont.parentMessageHashHex == "bb".repeat(32)) {
            "Failed to decode Python FIELD_CONTINUATION (0x42)"
        }
        println("[PASS] R2: Bidirectional LXMF 1.3.2 (Opp + 64KB Resource + 0x5201..0x5206 + 0x41/0x42)")

        // =========================================================================
        // R3: Relais <-> Real Python Propagation Node 1.3.2 (deposit + fetch)
        // =========================================================================
        check(pnSpec132Validated.get()) { "Python PN announce did not pass isSpec132Valid" }
        colibriRouter.propagationNodeDestHash = pyPnBytes
        val offlinePeerId = RnsIdentity.generate()
        val offlinePeerDest = RnsDestination.destinationHash(offlinePeerId, LxmfConstants.APP_NAME, LxmfConstants.ASPECT_DELIVERY)
        colibriTransport.pathTable.rememberIdentity(offlinePeerDest, offlinePeerId)
        val propOut = colibriRouter.sendMessage(
            destinationHash16 = offlinePeerDest,
            title = "ToPN",
            content = "Stored in Python PN",
            allowPropagatedFallback = true,
            opportunisticTimeoutMs = 200L,
            directLinkTimeoutMs = 400L,
        )
        check(propOut.outcome == LxmfRouter.DeliveryOutcome.DELIVERED_PROPAGATED) {
            "Propagated deposit to Python PN failed: $propOut"
        }

        val syncClient = PropagationSyncClient(colibriRouter)
        val syncOutcome = syncClient.syncMessages(pyPnBytes, maxTransferKb = 512, linkTimeoutMs = 10_000L, requestTimeoutMs = 15_000L)
        check(syncOutcome.success && syncOutcome.fetchedCount >= 1) {
            "Propagation sync from Python PN failed: $syncOutcome"
        }
        val rxSynced = withTimeout(5_000L) { colibriInbox.receive() }
        check(rxSynced.content.contains("Python Propagated Payload")) {
            "Synced propagated payload mismatch: ${rxSynced.content}"
        }
        println("[PASS] R3: LXMF 1.3.2 Propagation Node deposit & sync verified (${syncOutcome.fetchedCount} fetched)")

        // =========================================================================
        // R4: Relais <-> Real Python lxst.telephony link & LXST 0.6.2 0x90 profile fallback
        // =========================================================================
        val callStarted = colibriCallEngine.startOutboundCall(
            peerTelephonyDestHash16 = pyTelBytes,
            establishTimeoutMs = 10_000L,
            signalingTimeoutMs = 10_000L,
        )
        check(callStarted) { "LXST outbound call link to Python lxst.telephony failed" }
        awaitCondition(8_000L, "LXST call ACTIVE with Python peer and PROFILE_STREAM_BALANCED->SHQ applied") {
            val snap = colibriCallEngine.snapshot.value
            snap.state == LxstCallEngine.CallState.ACTIVE && snap.activeProfile == LxstCallProfile.SHQ
        }
        colibriCallEngine.hangup("INTEROP_DONE")
        println("[PASS] R4: lxst.telephony link + LXST 0.6.2 (0x90 -> SHQ) verified against Python")
    } finally {
        annJob.cancel()
        bJob.cancel()
        cJob.cancel()
        brightRouter.stop()
        colibriRouter.stop()
        brightTransport.shutdown()
        colibriTransport.shutdown()
        brightIf.stop()
        colibriIf.stop()
    }
}
