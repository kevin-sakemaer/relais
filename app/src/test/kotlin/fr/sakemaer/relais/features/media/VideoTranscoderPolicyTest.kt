package fr.sakemaer.relais.features.media

import fr.sakemaer.relais.features.media.data.VideoTranscoder
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoTranscoderPolicyTest {

    @Test
    fun videoLimitsAndResolutionTargetsMatch64MiBPolicy() {
        assertEquals(64 * 1024 * 1024, VideoTranscoder.MAX_VIDEO_MEDIA_BYTES)
        assertEquals(16L * 1024L * 1024L, VideoTranscoder.FAST_PATH_MAX_BYTES)

        assertEquals(1080, VideoTranscoder.chooseTargetHeight(18_000L))
        assertEquals(1080, VideoTranscoder.chooseTargetHeight(30_000L))
        assertEquals(720, VideoTranscoder.chooseTargetHeight(60_000L))
        assertEquals(720, VideoTranscoder.chooseTargetHeight(120_000L))
        assertEquals(480, VideoTranscoder.chooseTargetHeight(180_000L))
    }
}
