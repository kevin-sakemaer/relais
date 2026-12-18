package fr.sakemaer.relais.reticulum.lxmf

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives

/**
 * LXMF protocol constants and domain models.
 */
object LxmfConstants {
    const val APP_NAME = "lxmf"
    const val ASPECT_DELIVERY = "delivery"
    const val ASPECT_PROPAGATION = "propagation"

    const val DESTINATION_LENGTH = 16
    const val SIGNATURE_LENGTH = 64
    const val STAMP_SIZE = 32

    // Delivery methods
    const val METHOD_OPPORTUNISTIC = 0x01
    const val METHOD_DIRECT = 0x02
    const val METHOD_PROPAGATED = 0x03

    // Standard LXMF field keys
    const val FIELD_EMBEDDED_LXMS = 0x01
    const val FIELD_TELEMETRY = 0x02
    const val FIELD_TELEMETRY_STREAM = 0x03
    const val FIELD_ICON_APPEARANCE = 0x04
    const val FIELD_FILE_ATTACHMENTS = 0x05
    const val FIELD_IMAGE = 0x06
    const val FIELD_AUDIO = 0x07
    const val FIELD_THREAD = 0x08
    const val FIELD_COMMANDS = 0x09
    const val FIELD_RESULTS = 0x0A
    const val FIELD_GROUP = 0x0B
    const val FIELD_TICKET = 0x0C
    const val FIELD_EVENT = 0x0D
    const val FIELD_RNR_REFS = 0x0E
    const val FIELD_RENDERER = 0x0F

    // App-extension legacy map (fallback for older Columba / MeshChatX peers)
    const val FIELD_APP_EXTENSIONS_LEGACY = 0x10

    // Canonical LXMF 1.3.2 / MeshChatX / Columba reply fields
    const val FIELD_REPLY_TO = 0x30
    const val FIELD_REPLY_QUOTE = 0x31

    // Canonical LXMF 1.3.2 / Columba interaction fields (0x40..0x42)
    const val FIELD_REACTION = 0x40
    const val REACTION_TO = 0x00
    const val REACTION_CONTENT = 0x01
    const val REACTION_ACTION = 0x02
    const val REACTION_ACTION_ADD = 1
    const val REACTION_ACTION_REMOVE = 2

    const val FIELD_COMMENT = 0x41
    const val COMMENT_FOR = 0x00
    const val FIELD_CONTINUATION = 0x42
    const val CONTINUATION_OF = 0x00

    // Official LXMF 1.3.2 custom / non-specific / debug fields
    const val FIELD_CUSTOM_TYPE = 0xFB
    const val FIELD_CUSTOM_DATA = 0xFC
    const val FIELD_CUSTOM_META = 0xFD
    const val FIELD_NON_SPECIFIC = 0xFE
    const val FIELD_DEBUG = 0xFF

    // Relais extension fields (0x5201..0x5206), strictly outside official 0x00..0x80 range
    const val FIELD_READ_RECEIPT = 0x5201
    const val READ_RECEIPT_TARGETS = 0x00
    const val READ_RECEIPT_AT_MS = 0x01

    const val FIELD_CONTACT_CARD = 0x5202
    const val CONTACT_DEST_HASH = 0x00
    const val CONTACT_NAME = 0x01
    const val CONTACT_PUBLIC_KEY = 0x02
    const val CONTACT_NOTE = 0x03

    const val FIELD_CLIENT_CAPABILITIES = 0x5203
    const val CAP_READ_RECEIPTS = 1
    const val CAP_TYPING_INDICATOR = 2
    const val CAP_VIDEO_CALL = 4
    const val CAP_DEFAULT_MASK = CAP_READ_RECEIPTS or CAP_TYPING_INDICATOR or CAP_VIDEO_CALL

    // Explicit chat location pin marker (`1` / `true`), distinguishing intentional in-chat pins
    // from silent live telemetry or Sideband piggybacked telemetry. Non-Relais peers ignore unknown keys.
    const val FIELD_LOCATION_PIN = 0x5204

    // Explicit reaction removal field, safely ignored by non-Relais peers
    const val FIELD_REACTION_REMOVE = 0x5205

    // Ephemeral typing indicator (`FIELD_TYPING_INDICATOR = 0x5206`)
    const val FIELD_TYPING_INDICATOR = 0x5206
    const val TYPING_ACTION = 0x00
    const val TYPING_TTL_MS = 0x01
    const val TYPING_ACTION_STOP = 0
    const val TYPING_ACTION_TEXT = 1
    const val TYPING_ACTION_VOICE = 2

    // Inner map keys and actions for standard FIELD_GROUP (0x0B)
    const val GROUP_ID = 0x00
    const val GROUP_ACTION = 0x01
    const val GROUP_NAME = 0x02
    const val GROUP_MEMBERS = 0x03
    const val GROUP_ACTOR = 0x04

    const val GROUP_ACTION_INVITE = 1
    const val GROUP_ACTION_MESSAGE = 2
    const val GROUP_ACTION_RENAME = 3
    const val GROUP_ACTION_MEMBER_ADD = 4
    const val GROUP_ACTION_MEMBER_LEAVE = 5

    const val WORKBLOCK_EXPAND_ROUNDS = 3000
    const val WORKBLOCK_EXPAND_ROUNDS_PN = 1000
}

data class LxmfMessage(
    val destinationHash: ByteArray,
    val sourceHash: ByteArray,
    val timestampSeconds: Double,
    val title: String,
    val content: String,
    val fields: Map<Int, Any?> = emptyMap(),
    val signature: ByteArray? = null,
    val stamp: ByteArray? = null,
    val messageHash: ByteArray? = null,
    val signatureValid: Boolean = false,
) {
    val destinationHex: String get() = RelaisCryptoPrimitives.toHexLower(destinationHash)
    val sourceHex: String get() = RelaisCryptoPrimitives.toHexLower(sourceHash)
    val messageHashHex: String get() = messageHash?.let { RelaisCryptoPrimitives.toHexLower(it) } ?: ""
}
