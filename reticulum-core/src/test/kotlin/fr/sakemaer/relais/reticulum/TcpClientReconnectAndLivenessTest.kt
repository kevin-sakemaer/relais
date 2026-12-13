package fr.sakemaer.relais.reticulum

import fr.sakemaer.relais.reticulum.interfaces.TcpClientInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class TcpClientReconnectAndLivenessTest {

    @Test
    fun forceReconnectClosesConnectedSocketAndInvokesOnConnected() = runBlocking {
        val server = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress("127.0.0.1", 0))
        }
        val accepted = CopyOnWriteArrayList<Socket>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val acceptJob = scope.launch {
            while (!server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                accepted.add(client)
            }
        }
        val connectCount = AtomicInteger(0)
        val iface = TcpClientInterface(
            id = "tcp_force_test",
            name = "force",
            host = "127.0.0.1",
            port = server.localPort,
            scope = scope,
            initialBackoffMs = 50L,
            readIdleTimeoutMs = 30_000L,
            onConnected = { connectCount.incrementAndGet() },
        )
        try {
            iface.start()
            withTimeout(5_000L) {
                while (connectCount.get() < 1 || !iface.isOnline || accepted.size < 1) delay(20L)
            }

            iface.forceReconnect()
            withTimeout(5_000L) {
                while (connectCount.get() < 2 || !iface.isOnline || accepted.size < 2) delay(20L)
            }
            assertTrue("Expected at least 2 connections after forceReconnect", connectCount.get() >= 2)
            assertTrue("Expected at least 2 accepted sockets", accepted.size >= 2)
        } finally {
            runCatching { iface.stop() }
            runCatching { server.close() }
            accepted.forEach { runCatching { it.close() } }
            acceptJob.cancel()
            scope.cancel()
        }
    }

    @Test
    fun idleReadTimeoutRecoversZombieSocketAutomatically() = runBlocking {
        val server = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress("127.0.0.1", 0))
        }
        val accepted = CopyOnWriteArrayList<Socket>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val acceptJob = scope.launch {
            while (!server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                accepted.add(client)
            }
        }
        val connectCount = AtomicInteger(0)
        val iface = TcpClientInterface(
            id = "tcp_idle_test",
            name = "idle",
            host = "127.0.0.1",
            port = server.localPort,
            scope = scope,
            initialBackoffMs = 50L,
            readIdleTimeoutMs = 150L,
            onConnected = { connectCount.incrementAndGet() },
        )
        try {
            iface.start()
            withTimeout(5_000L) {
                while (connectCount.get() < 2) delay(25L)
            }
            assertTrue("Expected automatic reconnect after read idle timeout", connectCount.get() >= 2)
        } finally {
            runCatching { iface.stop() }
            runCatching { server.close() }
            accepted.forEach { runCatching { it.close() } }
            acceptJob.cancel()
            scope.cancel()
        }
    }
}
