package fr.sakemaer.relais.reticulum.rns

import fr.sakemaer.relais.core.crypto.RelaisCryptoPrimitives
import fr.sakemaer.relais.core.crypto.X25519Curve
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Multi-threaded PoW stamp and stamped X25519 keypair miners for [RnsStamps].
 */
internal object RnsStampMiners {

    private val useJcaX25519: Boolean by lazy {
        runCatching {
            val kpg = KeyPairGenerator.getInstance("X25519")
            val kp = kpg.generateKeyPair()
            val pubEnc = kp.public.encoded
            val privEnc = kp.private.encoded
            if (pubEnc.size < 32 || privEnc.size < 32) return@runCatching false
            val pub32 = pubEnc.copyOfRange(pubEnc.size - 32, pubEnc.size)
            val priv32 = privEnc.copyOfRange(privEnc.size - 32, privEnc.size)
            val ok = X25519Curve.publicKeyFromPrivate(priv32).contentEquals(pub32)
            java.util.Arrays.fill(priv32, 0.toByte())
            ok
        }.getOrDefault(false)
    }

    fun generateStampBlocking(
        material: ByteArray,
        targetCost: Double,
        stampSize: Int = RnsConstants.STAMP_LENGTH,
        timeoutMs: Long = 45_000L,
        workerCount: Int = RnsStamps.defaultWorkerCount(),
    ): RnsStamps.StampResult? {
        require(stampSize >= 8) { "Stamp size must be >= 8 bytes" }
        val fp = RnsStamps.costToFp(targetCost)
        if (fp <= 0) {
            val s = RelaisCryptoPrimitives.randomBytes(stampSize)
            return RnsStamps.StampResult(s, RnsStamps.stampValue(material, s))
        }
        val target32 = RnsStamps.targetBytes32FromFp(fp)
        val targetW0 = readIntBE(target32, 0)
        val targetW1 = readIntBE(target32, 4)

        if (Thread.currentThread().isInterrupted) return null
        val midstate = Sha256MidstateEngine(material, stampSize)
        val stopped = AtomicBoolean(false)
        val winner = AtomicReference<RnsStamps.StampResult?>(null)
        val deadlineNs = System.nanoTime() + timeoutMs * 1_000_000L
        val threads = ArrayList<Thread>(workerCount)

        for (w in 0 until workerCount) {
            val t = Thread({
                val rng = SecureRandom()
                val seed = ByteArray(stampSize).also { rng.nextBytes(it) }
                val runner = midstate.newRunner(seed)
                var ctrLo = 0
                var checkCtr = 0
                while (!stopped.get()) {
                    if (runner.digestTopMatches(targetW0, targetW1)) {
                        val candidate = runner.extractSuffix()
                        if (RnsStamps.stampValid(candidate, targetCost, material)) {
                            val value = RnsStamps.stampValue(material, candidate)
                            if (winner.compareAndSet(null, RnsStamps.StampResult(candidate, value))) {
                                stopped.set(true)
                            }
                            break
                        }
                    }
                    runner.incrementCounter(ctrLo++)
                    checkCtr++
                    if (checkCtr >= 4096) {
                        checkCtr = 0
                        if (System.nanoTime() > deadlineNs) {
                            stopped.set(true)
                            break
                        }
                    }
                }
            }, "rns-stamp-$w").apply {
                isDaemon = true
                priority = (Thread.NORM_PRIORITY - 1).coerceAtLeast(Thread.MIN_PRIORITY)
            }
            threads.add(t)
            t.start()
        }
        if (!awaitWorkers(threads, stopped, deadlineNs)) return null
        return winner.get()
    }

    fun generateStampedKeyBlocking(
        material: ByteArray,
        targetCost: Double,
        timeoutMs: Long = 15_000L,
        workerCount: Int = RnsStamps.defaultWorkerCount(),
    ): RnsStamps.StampedKeyResult? {
        val fp = RnsStamps.costToFp(targetCost)
        if (fp <= 0) {
            val kp = X25519Curve.generateKeyPair()
            return RnsStamps.StampedKeyResult(kp, RnsStamps.stampValue(material, kp.publicKey))
        }
        val target32 = RnsStamps.targetBytes32FromFp(fp)
        val targetW0 = readIntBE(target32, 0)
        val targetW1 = readIntBE(target32, 4)

        if (Thread.currentThread().isInterrupted) return null
        val midstate = Sha256MidstateEngine(material, X25519Curve.KEY_BYTES)
        val stopped = AtomicBoolean(false)
        val winner = AtomicReference<RnsStamps.StampedKeyResult?>(null)
        val deadlineNs = System.nanoTime() + timeoutMs * 1_000_000L
        val jcaOk = useJcaX25519
        val threads = ArrayList<Thread>(workerCount)

        for (w in 0 until workerCount) {
            val t = Thread({
                val kpg = if (jcaOk) KeyPairGenerator.getInstance("X25519") else null
                val rng = if (kpg == null) SecureRandom() else null
                val runner = midstate.newRunner(ByteArray(X25519Curve.KEY_BYTES))
                var checkCtr = 0
                while (!stopped.get()) {
                    val pub32: ByteArray
                    val priv32: ByteArray
                    if (kpg != null) {
                        val kp = kpg.generateKeyPair()
                        val pe = kp.public.encoded
                        val ke = kp.private.encoded
                        pub32 = pe.copyOfRange(pe.size - 32, pe.size)
                        priv32 = ke.copyOfRange(ke.size - 32, ke.size)
                    } else {
                        val kp = X25519Curve.generateKeyPair(rng!!)
                        pub32 = kp.publicKey
                        priv32 = kp.privateKey
                    }
                    runner.setSuffix(pub32)
                    if (runner.digestTopMatches(targetW0, targetW1) &&
                        RnsStamps.stampValid(pub32, targetCost, material)
                    ) {
                        val value = RnsStamps.stampValue(material, pub32)
                        val pair = X25519Curve.KeyPair(privateKey = priv32, publicKey = pub32)
                        if (winner.compareAndSet(null, RnsStamps.StampedKeyResult(pair, value))) {
                            stopped.set(true)
                        } else {
                            pair.wipePrivate()
                        }
                        break
                    } else {
                        java.util.Arrays.fill(priv32, 0.toByte())
                    }
                    checkCtr++
                    if (checkCtr >= 64) {
                        checkCtr = 0
                        if (System.nanoTime() > deadlineNs) {
                            stopped.set(true)
                            break
                        }
                    }
                }
            }, "rns-lrstamp-$w").apply {
                isDaemon = true
                priority = (Thread.NORM_PRIORITY - 1).coerceAtLeast(Thread.MIN_PRIORITY)
            }
            threads.add(t)
            t.start()
        }
        if (!awaitWorkers(threads, stopped, deadlineNs)) return null
        return winner.get()
    }

    private fun awaitWorkers(
        threads: List<Thread>,
        stopped: AtomicBoolean,
        deadlineNs: Long,
    ): Boolean {
        try {
            for (t in threads) {
                val remainingMs = ((deadlineNs - System.nanoTime()) / 1_000_000L).coerceAtLeast(1L)
                t.join(remainingMs + 250L)
            }
            return true
        } catch (_: InterruptedException) {
            stopped.set(true)
            threads.forEach { it.interrupt() }
            Thread.currentThread().interrupt()
            return false
        } finally {
            stopped.set(true)
        }
    }

    private fun readIntBE(buf: ByteArray, offset: Int): Int =
        ((buf[offset].toInt() and 0xFF) shl 24) or
            ((buf[offset + 1].toInt() and 0xFF) shl 16) or
            ((buf[offset + 2].toInt() and 0xFF) shl 8) or
            (buf[offset + 3].toInt() and 0xFF)
}
