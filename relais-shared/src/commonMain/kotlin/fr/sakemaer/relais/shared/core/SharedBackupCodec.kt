package fr.sakemaer.relais.shared.core

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

data class SharedBackupContactEntry(
    val destHash: String,
    val displayName: String,
    val identityHash: String,
    val publicKeyHex: String,
    val trustState: String,
)

data class SharedBackupGroupMember(
    val destHash: String,
    val displayName: String,
    val publicKeyHex: String,
)

data class SharedBackupGroupEntry(
    val groupId: String,
    val name: String,
    val members: List<SharedBackupGroupMember>,
)

data class SharedBackupPayload(
    val displayName: String,
    val privateKeyHex: String,
    val contacts: List<SharedBackupContactEntry>,
    val groups: List<SharedBackupGroupEntry>,
)

/**
 * Passphrase-encrypted backup format (`RELBAK1:` + 16B salt + `BLKVAULT1`),
 * wire-compatible with Android Relais `.relaisbackup` files.
 */
object SharedBackupCodec {

    private val MAGIC = "RELBAK1:".toByteArray(Charsets.US_ASCII)
    private const val SALT_BYTES = 16
    private const val PAYLOAD_VERSION = 1

    fun encrypt(
        payload: SharedBackupPayload,
        passphrase: CharArray,
        pbkdf2Iterations: Int = RelaisCryptoPrimitives.DEFAULT_PBKDF2_ITERATIONS,
    ): ByteArray {
        require(passphrase.isNotEmpty()) { "Passphrase required" }
        val encoded = encodeBinary(payload)
        val salt = RelaisCryptoPrimitives.randomBytes(SALT_BYTES)
        val key = RelaisCryptoPrimitives.deriveKeyPbkdf2(passphrase, salt, iterations = pbkdf2Iterations)
        return try {
            val out = ByteArrayOutputStream()
            out.write(MAGIC)
            out.write(salt)
            RelaisCryptoPrimitives.encryptStreamBlkVault1(key, ByteArrayInputStream(encoded), out)
            out.toByteArray()
        } finally {
            RelaisCryptoPrimitives.wipeBytes(key)
            RelaisCryptoPrimitives.wipeBytes(encoded)
        }
    }

    fun decrypt(
        encryptedBytes: ByteArray,
        passphrase: CharArray,
        pbkdf2Iterations: Int = RelaisCryptoPrimitives.DEFAULT_PBKDF2_ITERATIONS,
    ): SharedBackupPayload? {
        if (passphrase.isEmpty()) return null
        if (encryptedBytes.size <= MAGIC.size + SALT_BYTES) return null
        for (i in MAGIC.indices) {
            if (encryptedBytes[i] != MAGIC[i]) return null
        }
        val salt = encryptedBytes.copyOfRange(MAGIC.size, MAGIC.size + SALT_BYTES)
        val body = encryptedBytes.copyOfRange(MAGIC.size + SALT_BYTES, encryptedBytes.size)
        val key = RelaisCryptoPrimitives.deriveKeyPbkdf2(passphrase, salt, iterations = pbkdf2Iterations)
        return try {
            val plainOut = ByteArrayOutputStream()
            RelaisCryptoPrimitives.decryptStreamBlkVault1(key, ByteArrayInputStream(body), plainOut)
            val plain = plainOut.toByteArray()
            val decoded = decodeBinary(plain)
            RelaisCryptoPrimitives.wipeBytes(plain)
            decoded
        } catch (_: Exception) {
            null
        } finally {
            RelaisCryptoPrimitives.wipeBytes(key)
        }
    }

    private fun encodeBinary(p: SharedBackupPayload): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.writeInt(PAYLOAD_VERSION)
            writeStr(out, p.displayName)
            writeStr(out, p.privateKeyHex)
            out.writeInt(p.contacts.size)
            for (c in p.contacts) {
                writeStr(out, c.destHash)
                writeStr(out, c.displayName)
                writeStr(out, c.identityHash)
                writeStr(out, c.publicKeyHex)
                writeStr(out, c.trustState)
            }
            out.writeInt(p.groups.size)
            for (g in p.groups) {
                writeStr(out, g.groupId)
                writeStr(out, g.name)
                out.writeInt(g.members.size)
                for (m in g.members) {
                    writeStr(out, m.destHash)
                    writeStr(out, m.displayName)
                    writeStr(out, m.publicKeyHex)
                }
            }
        }
        return baos.toByteArray()
    }

    private fun decodeBinary(raw: ByteArray): SharedBackupPayload? = runCatching {
        DataInputStream(ByteArrayInputStream(raw)).use { inp ->
            if (inp.readInt() != PAYLOAD_VERSION) return null
            val displayName = readStr(inp)
            val privKeyHex = readStr(inp)
            val contactCount = inp.readInt().coerceIn(0, 50_000)
            val contacts = ArrayList<SharedBackupContactEntry>(contactCount)
            repeat(contactCount) {
                contacts.add(
                    SharedBackupContactEntry(
                        destHash = readStr(inp),
                        displayName = readStr(inp),
                        identityHash = readStr(inp),
                        publicKeyHex = readStr(inp),
                        trustState = readStr(inp),
                    ),
                )
            }
            val groupCount = inp.readInt().coerceIn(0, 10_000)
            val groups = ArrayList<SharedBackupGroupEntry>(groupCount)
            repeat(groupCount) {
                val gid = readStr(inp)
                val gname = readStr(inp)
                val memberCount = inp.readInt().coerceIn(0, 1_000)
                val members = ArrayList<SharedBackupGroupMember>(memberCount)
                repeat(memberCount) {
                    members.add(
                        SharedBackupGroupMember(
                            destHash = readStr(inp),
                            displayName = readStr(inp),
                            publicKeyHex = readStr(inp),
                        ),
                    )
                }
                groups.add(SharedBackupGroupEntry(gid, gname, members))
            }
            SharedBackupPayload(displayName, privKeyHex, contacts, groups)
        }
    }.getOrNull()

    private fun writeStr(out: DataOutputStream, value: String) {
        val b = value.toByteArray(Charsets.UTF_8)
        out.writeInt(b.size)
        out.write(b)
    }

    private fun readStr(inp: DataInputStream): String {
        val len = inp.readInt()
        require(len in 0..(1024 * 1024)) { "Invalid backup string length: $len" }
        val buf = ByteArray(len)
        inp.readFully(buf)
        return String(buf, Charsets.UTF_8)
    }
}
