package fr.sakemaer.relais.features.advanced

import fr.sakemaer.relais.data.db.InterfaceConfigRow
import fr.sakemaer.relais.data.mapper.toDb
import fr.sakemaer.relais.data.mapper.toDomain
import fr.sakemaer.relais.features.advanced.domain.model.InterfaceConfigModel
import fr.sakemaer.relais.features.messaging.domain.usecase.OutboundDeliveryPolicy
import fr.sakemaer.relais.reticulum.lxmf.LxmfAttachmentsCodec
import fr.sakemaer.relais.reticulum.rns.RnsResourceConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InterfaceIfacConfigTest {

    @Test
    fun interfaceConfigModelSupportsDefaultAndCustomIfacAndMapperRoundTrip() {
        val defaultModel = InterfaceConfigModel(
            id = "tcp_1",
            type = "TCP_CLIENT",
            name = "Public",
            enabled = true,
            host = "127.0.0.1",
            port = 4242,
            groupId = "reticulum",
            btAddress = "",
            freqHz = 868_000_000L,
            bandwidthHz = 125_000L,
            txPowerDbm = 14,
            spreadingFactor = 8,
            codingRate = 5,
        )
        assertEquals("", defaultModel.ifacNetName)
        assertEquals("", defaultModel.ifacPassphrase)

        val ifacRow = InterfaceConfigRow(
            id = "tcp_private_relay",
            type = "TCP_CLIENT",
            name = "PrivateMesh",
            enabled = true,
            host = "198.51.100.10",
            port = 4242,
            ifacNetName = "PRIVATE_MESH",
            ifacPassphrase = "test-passphrase-1234",
        )
        val roundTripped = ifacRow.toDomain().toDb()
        assertEquals("PRIVATE_MESH", roundTripped.ifacNetName)
        assertEquals("test-passphrase-1234", roundTripped.ifacPassphrase)
        assertEquals(ifacRow, roundTripped)
    }

    @Test
    fun fileAttachmentAndSplitResourceLimitsSupport100MiB() {
        val hundredMiB = 100 * 1024 * 1024
        assertTrue(LxmfAttachmentsCodec.MAX_FILE_ATTACHMENT_BYTES >= hundredMiB)
        assertTrue(RnsResourceConstants.MAX_SPLIT_TOTAL_BYTES >= 128 * 1024 * 1024)
        assertEquals(
            OutboundDeliveryPolicy.Plan.DIRECT_OR_PROPAGATED,
            OutboundDeliveryPolicy.choosePlan(hundredMiB, 110_000),
        )
    }
}
