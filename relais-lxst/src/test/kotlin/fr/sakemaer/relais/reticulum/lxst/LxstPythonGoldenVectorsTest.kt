package fr.sakemaer.relais.reticulum.lxst

import fr.sakemaer.relais.reticulum.rns.ReticulumSpecVersions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Offline verification of `:relais-lxst` telephony protocol constants against golden vectors
 * generated directly from unmodified upstream PyPI `lxst==0.6.2`.
 */
class LxstPythonGoldenVectorsTest {

    private class JsonParser(private val src: String) {
        private var pos = 0

        fun parseValue(): Any? {
            skipWs()
            if (pos >= src.length) error("Unexpected EOF")
            return when (val ch = src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                '-', in '0'..'9' -> parseNumber()
                else -> error("Unexpected char '$ch' at $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            pos++
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (src[pos] == '}') { pos++; return map }
            while (true) {
                skipWs()
                val key = parseString()
                skipWs()
                require(src[pos] == ':')
                pos++
                val value = parseValue()
                map[key] = value
                skipWs()
                if (src[pos] == '}') { pos++; return map }
                require(src[pos] == ',')
                pos++
            }
        }

        private fun parseArray(): List<Any?> {
            pos++
            val list = ArrayList<Any?>()
            skipWs()
            if (src[pos] == ']') { pos++; return list }
            while (true) {
                list.add(parseValue())
                skipWs()
                if (src[pos] == ']') { pos++; return list }
                require(src[pos] == ',')
                pos++
            }
        }

        private fun parseString(): String {
            require(src[pos] == '"')
            pos++
            val sb = StringBuilder()
            while (src[pos] != '"') {
                val c = src[pos++]
                if (c == '\\') {
                    when (val esc = src[pos++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            sb.append(src.substring(pos, pos + 4).toInt(16).toChar())
                            pos += 4
                        }
                        else -> sb.append(esc)
                    }
                } else sb.append(c)
            }
            pos++
            return sb.toString()
        }

        private fun parseNumber(): Number {
            val start = pos
            while (pos < src.length && src[pos] in "-+0123456789.eE") pos++
            val raw = src.substring(start, pos)
            return if (raw.contains('.') || raw.contains('e') || raw.contains('E')) raw.toDouble() else raw.toLong()
        }

        private fun expect(lit: String) {
            require(src.startsWith(lit, pos))
            pos += lit.length
        }

        private fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }
    }

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "relais-lxst/build.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Suppress("UNCHECKED_CAST")
    private fun loadVectors(root: File): Map<String, Any?> {
        val vecFile = File(root, "reticulum-core/src/test/resources/spec-golden-vectors.json")
        return JsonParser(vecFile.readText(Charsets.UTF_8)).parseValue() as Map<String, Any?>
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun lxst062ConstantsMatchPyPiVectors() {
        val root = findRepoRoot()
        val vec = loadVectors(root)
        val versions = vec["versions"] as Map<String, Any?>
        assertEquals(ReticulumSpecVersions.LXST_VERSION, versions["lxst"])

        val lxstLicense = File(root, "relais-lxst/LICENSE").readText(Charsets.UTF_8)
        val lxstNotice = File(root, "relais-lxst/NOTICE").readText(Charsets.UTF_8)
        assertTrue(lxstLicense.contains(ReticulumSpecVersions.LXST_VERSION))
        assertTrue(lxstNotice.contains(ReticulumSpecVersions.LXST_VERSION))

        val lxst = vec["lxst"] as Map<String, Any?>
        assertEquals((lxst["status_busy"] as Number).toInt(), LxstConstants.STATUS_BUSY)
        assertEquals((lxst["status_rejected"] as Number).toInt(), LxstConstants.STATUS_REJECTED)
        assertEquals((lxst["status_calling"] as Number).toInt(), LxstConstants.STATUS_CALLING)
        assertEquals((lxst["status_available"] as Number).toInt(), LxstConstants.STATUS_AVAILABLE)
        assertEquals((lxst["status_ringing"] as Number).toInt(), LxstConstants.STATUS_RINGING)
        assertEquals((lxst["status_connecting"] as Number).toInt(), LxstConstants.STATUS_CONNECTING)
        assertEquals((lxst["status_established"] as Number).toInt(), LxstConstants.STATUS_ESTABLISHED)
        assertEquals((lxst["preferred_mode"] as Number).toInt(), LxstConstants.PREFERRED_MODE)
        assertEquals((lxst["preferred_profile"] as Number).toInt(), LxstConstants.PREFERRED_PROFILE)
        assertEquals((lxst["mode_full_duplex"] as Number).toInt(), LxstConstants.MODE_FULL_DUPLEX)
        assertEquals((lxst["mode_half_duplex"] as Number).toInt(), LxstConstants.MODE_HALF_DUPLEX)
        assertEquals((lxst["profile_quality_medium"] as Number).toInt(), LxstConstants.PROFILE_QUALITY_MEDIUM)
        assertEquals((lxst["profile_quality_high"] as Number).toInt(), LxstConstants.PROFILE_QUALITY_HIGH)
        assertEquals((lxst["profile_quality_max"] as Number).toInt(), LxstConstants.PROFILE_QUALITY_MAX)
        assertEquals((lxst["profile_latency_ultra_low"] as Number).toInt(), LxstConstants.PROFILE_LATENCY_ULTRA_LOW)
        assertEquals((lxst["profile_latency_low"] as Number).toInt(), LxstConstants.PROFILE_LATENCY_LOW)
        assertEquals((lxst["profile_stream_balanced"] as Number).toInt(), LxstConstants.PROFILE_STREAM_BALANCED)
        assertEquals((lxst["profile_stream_high"] as Number).toInt(), LxstConstants.PROFILE_STREAM_HIGH)
    }
}
