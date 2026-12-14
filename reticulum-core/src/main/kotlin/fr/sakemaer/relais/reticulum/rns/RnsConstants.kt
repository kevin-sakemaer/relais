package fr.sakemaer.relais.reticulum.rns

/**
 * Reticulum Network Stack (RNS) protocol constants matching the Python reference implementation.
 */
object RnsConstants {
    const val MTU = 500
    const val AUTO_LAN_HW_MTU = 1_196
    const val IFAC_MIN_SIZE = 1
    const val MAX_LINK_MTU = 16_384
    const val MAX_PACKET_SIZE = 32_768
    const val TRUNCATED_HASH_BYTES = 16
    const val NAME_HASH_BYTES = 10
    const val RANDOM_HASH_BYTES = 10
    const val RATCHET_BYTES = 32
    const val SIGNATURE_BYTES = 64
    const val PUBLIC_KEY_BYTES = 64

    const val HEADER_MINSIZE = 19 // flags(1) + hops(1) + dest(16) + context(1)
    const val HEADER_MAXSIZE = 35 // flags(1) + hops(1) + transportId(16) + dest(16) + context(1)
    const val PATHFINDER_M = 128

    // Header types
    const val HEADER_1 = 0x00
    const val HEADER_2 = 0x01

    // Propagation types
    const val PROPAGATION_BROADCAST = 0x00
    const val PROPAGATION_TRANSPORT = 0x01

    // Context flags
    const val FLAG_UNSET = 0x00
    const val FLAG_SET = 0x01

    // Destination types
    const val DEST_SINGLE = 0x00
    const val DEST_GROUP = 0x01
    const val DEST_PLAIN = 0x02
    const val DEST_LINK = 0x03

    // Packet types
    const val PKT_DATA = 0x00
    const val PKT_ANNOUNCE = 0x01
    const val PKT_LINKREQUEST = 0x02
    const val PKT_PROOF = 0x03

    // Packet contexts
    const val CONTEXT_NONE = 0x00
    const val CONTEXT_RESOURCE = 0x01
    const val CONTEXT_RESOURCE_ADV = 0x02
    const val CONTEXT_RESOURCE_REQ = 0x03
    const val CONTEXT_RESOURCE_HMU = 0x04
    const val CONTEXT_RESOURCE_PRF = 0x05
    const val CONTEXT_RESOURCE_ICL = 0x06
    const val CONTEXT_RESOURCE_RCL = 0x07
    const val CONTEXT_CACHE_REQUEST = 0x08
    const val CONTEXT_REQUEST = 0x09
    const val CONTEXT_RESPONSE = 0x0A
    const val CONTEXT_PATH_RESPONSE = 0x0B
    const val CONTEXT_COMMAND = 0x0C
    const val CONTEXT_COMMAND_STATUS = 0x0D
    const val CONTEXT_CHANNEL = 0x0E
    const val CONTEXT_KEEPALIVE = 0xFA
    const val CONTEXT_LINKIDENTIFY = 0xFB
    const val CONTEXT_LINKCLOSE = 0xFC
    const val CONTEXT_LINKPROOF = 0xFD
    const val CONTEXT_LRRTT = 0xFE
    const val CONTEXT_LRPROOF = 0xFF

    // Link signalling MTU / mode defaults
    const val LINK_ECPUBSIZE = 64
    const val LINK_SIGNAL_BYTES = 3
    const val LINK_MODE_AES256_CBC = 1

    // Reticulum 1.6.x & LXMF 1.3.x Proof-of-Work Stamps
    const val STAMP_LENGTH = 14
    const val EXT_HEADER_LENGTH = 2
    const val LR_COST_LENGTH = 2
    const val EXT_PAYLOAD_LENGTH = EXT_HEADER_LENGTH + STAMP_LENGTH + LR_COST_LENGTH // 18
    const val EXT_PAYLOAD_MARKER = 0xC1
    const val PR_EXT_PAYLOAD_LENGTH = EXT_HEADER_LENGTH + STAMP_LENGTH // 16
    const val PR_LENGTH = TRUNCATED_HASH_BYTES * 3 // 48: destHash + transportId + tag
    const val PR_STAMPED_LENGTH = PR_LENGTH + PR_EXT_PAYLOAD_LENGTH // 64
    const val LXMF_STAMP_LENGTH = 32
    const val STAMP_COST_CAP = 100.0
    const val LINK_COST_CAP = 40.0
    const val DEFAULT_DESTINATION_COST = 23.5
    const val DEFAULT_DESTINATION_VALUE = 25.0
    const val DEFAULT_PR_COST = 15.8
    const val DEFAULT_PR_VALUE = 15.8
    const val DEFAULT_LR_COST = 12.5
}
