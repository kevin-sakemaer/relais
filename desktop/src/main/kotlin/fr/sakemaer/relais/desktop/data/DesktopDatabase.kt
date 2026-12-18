package fr.sakemaer.relais.desktop.data

import fr.sakemaer.relais.desktop.platform.DesktopAppDirs
import fr.sakemaer.relais.desktop.platform.DesktopOsPaths
import fr.sakemaer.relais.reticulum.interfaces.KnownReticulumTcpServers
import java.sql.Connection
import java.sql.DriverManager

class DesktopDatabase(private val dirs: DesktopAppDirs) : AutoCloseable {

    val connection: Connection by lazy {
        Class.forName("org.sqlite.JDBC")
        val conn = DriverManager.getConnection("jdbc:sqlite:${dirs.dbFile.absolutePath}")
        DesktopOsPaths.ensurePrivateFile(dirs.dbFile, dirs.os)
        conn.createStatement().use { st ->
            st.execute("PRAGMA journal_mode=WAL")
            st.execute("PRAGMA foreign_keys=ON")
            st.execute("PRAGMA busy_timeout=5000")
        }
        createSchema(conn)
        seedDefaults(conn)
        conn
    }

    @Synchronized
    fun <T> withDb(block: (Connection) -> T): T = block(connection)

    private fun createSchema(conn: Connection) {
        conn.createStatement().use { st ->
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS local_identity (
                    id INTEGER PRIMARY KEY CHECK(id = 1),
                    display_name TEXT NOT NULL,
                    avatar_path TEXT NOT NULL DEFAULT '',
                    identity_hash TEXT NOT NULL,
                    lxmf_dest_hash TEXT NOT NULL,
                    public_key_hex TEXT NOT NULL,
                    enc_priv_key TEXT NOT NULL,
                    onboarding_done INTEGER NOT NULL DEFAULT 0,
                    created_at_ms INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS contacts (
                    dest_hash TEXT PRIMARY KEY,
                    display_name TEXT NOT NULL,
                    avatar_path TEXT NOT NULL DEFAULT '',
                    identity_hash TEXT NOT NULL DEFAULT '',
                    public_key_hex TEXT NOT NULL DEFAULT '',
                    trust_state TEXT NOT NULL,
                    verified_at_ms INTEGER NOT NULL DEFAULT 0,
                    created_at_ms INTEGER NOT NULL,
                    updated_at_ms INTEGER NOT NULL,
                    supports_read_receipts INTEGER NOT NULL DEFAULT 0,
                    custom_name TEXT NOT NULL DEFAULT '',
                    capabilities_mask INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS groups (
                    group_id TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    avatar_path TEXT NOT NULL DEFAULT '',
                    membership_state TEXT NOT NULL,
                    invited_by_hash TEXT NOT NULL DEFAULT '',
                    created_at_ms INTEGER NOT NULL,
                    updated_at_ms INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS group_members (
                    group_id TEXT NOT NULL,
                    member_dest_hash TEXT NOT NULL,
                    display_name TEXT NOT NULL DEFAULT '',
                    public_key_hex TEXT NOT NULL DEFAULT '',
                    active INTEGER NOT NULL DEFAULT 1,
                    PRIMARY KEY(group_id, member_dest_hash)
                )
                """.trimIndent(),
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS messages (
                    message_hash TEXT PRIMARY KEY,
                    conversation_id TEXT NOT NULL,
                    conversation_type TEXT NOT NULL,
                    sender_dest_hash TEXT NOT NULL,
                    outgoing INTEGER NOT NULL,
                    enc_body TEXT NOT NULL DEFAULT '',
                    message_kind TEXT NOT NULL,
                    delivery_state TEXT NOT NULL,
                    attachment_path TEXT NOT NULL DEFAULT '',
                    attachment_mime TEXT NOT NULL DEFAULT '',
                    attachment_name TEXT NOT NULL DEFAULT '',
                    attachment_size_bytes INTEGER NOT NULL DEFAULT 0,
                    media_duration_ms INTEGER NOT NULL DEFAULT 0,
                    enc_metadata_json TEXT NOT NULL DEFAULT '',
                    reply_to_hash TEXT NOT NULL DEFAULT '',
                    enc_reply_quote TEXT NOT NULL DEFAULT '',
                    timestamp_ms INTEGER NOT NULL,
                    read_at_ms INTEGER NOT NULL DEFAULT 0,
                    delivered_at_ms INTEGER NOT NULL DEFAULT 0,
                    peer_read_at_ms INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            st.execute("CREATE INDEX IF NOT EXISTS idx_relais_msg_conv ON messages(conversation_id, timestamp_ms)")
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS message_wire_hashes (
                    wire_hash TEXT PRIMARY KEY,
                    message_hash TEXT NOT NULL,
                    recipient_dest_hash TEXT NOT NULL DEFAULT ''
                )
                """.trimIndent(),
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS pending_outbound_queue (
                    queue_id TEXT PRIMARY KEY,
                    message_hash TEXT NOT NULL,
                    target_dest_hash TEXT NOT NULL,
                    group_id TEXT NOT NULL DEFAULT '',
                    reason TEXT NOT NULL,
                    attempts INTEGER NOT NULL DEFAULT 0,
                    next_retry_ms INTEGER NOT NULL,
                    created_at_ms INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS message_reactions (
                    target_hash TEXT NOT NULL,
                    conversation_id TEXT NOT NULL,
                    sender_hash TEXT NOT NULL,
                    emoji TEXT NOT NULL,
                    timestamp_ms INTEGER NOT NULL,
                    PRIMARY KEY(target_hash, sender_hash, emoji)
                )
                """.trimIndent(),
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS call_history (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    peer_dest_hash TEXT NOT NULL DEFAULT '',
                    peer_identity_hash TEXT NOT NULL DEFAULT '',
                    contact_label TEXT NOT NULL DEFAULT '',
                    direction TEXT NOT NULL,
                    started_at_ms INTEGER NOT NULL,
                    duration_sec INTEGER NOT NULL DEFAULT 0,
                    status_reason TEXT NOT NULL DEFAULT '',
                    is_read INTEGER NOT NULL DEFAULT 1,
                    has_video INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS interfaces (
                    id TEXT PRIMARY KEY,
                    type TEXT NOT NULL,
                    name TEXT NOT NULL,
                    enabled INTEGER NOT NULL DEFAULT 1,
                    host TEXT NOT NULL DEFAULT '',
                    port INTEGER NOT NULL DEFAULT 4242,
                    group_id TEXT NOT NULL DEFAULT 'reticulum',
                    ifac_netname TEXT NOT NULL DEFAULT '',
                    enc_ifac_passphrase TEXT NOT NULL DEFAULT ''
                )
                """.trimIndent(),
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS announces (
                    dest_hash TEXT PRIMARY KEY,
                    identity_hash TEXT NOT NULL,
                    public_key_hex TEXT NOT NULL,
                    display_name TEXT NOT NULL,
                    aspect TEXT NOT NULL,
                    hops INTEGER NOT NULL DEFAULT 0,
                    via_interface TEXT NOT NULL DEFAULT '',
                    last_seen_ms INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS nomad_bookmarks (
                    node_hash TEXT NOT NULL,
                    path TEXT NOT NULL,
                    title TEXT NOT NULL,
                    added_at_ms INTEGER NOT NULL,
                    PRIMARY KEY(node_hash, path)
                )
                """.trimIndent(),
            )
            st.execute("CREATE TABLE IF NOT EXISTS settings (k TEXT PRIMARY KEY, v TEXT NOT NULL)")
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS conversation_prefs (
                    conversation_id TEXT PRIMARY KEY,
                    archived INTEGER NOT NULL DEFAULT 0,
                    pinned INTEGER NOT NULL DEFAULT 0,
                    muted INTEGER NOT NULL DEFAULT 0,
                    updated_at_ms INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS contact_telemetry_samples (
                    sample_id TEXT PRIMARY KEY,
                    sender_dest_hash TEXT NOT NULL,
                    enc_metadata_json TEXT NOT NULL,
                    timestamp_ms INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            st.execute("CREATE INDEX IF NOT EXISTS idx_relais_tel_sender ON contact_telemetry_samples(sender_dest_hash, timestamp_ms DESC)")
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS known_transient_ids (
                    transient_id TEXT PRIMARY KEY,
                    seen_at_ms INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            st.execute("CREATE INDEX IF NOT EXISTS idx_known_transient_seen ON known_transient_ids(seen_at_ms)")
            st.execute("DELETE FROM known_transient_ids WHERE seen_at_ms < ${System.currentTimeMillis() - 35L * 86_400_000L}")
            runCatching { st.execute("ALTER TABLE call_history ADD COLUMN has_video INTEGER NOT NULL DEFAULT 0") }
        }
    }

    private fun seedDefaults(conn: Connection) {
        val count = conn.createStatement().use { st ->
            st.executeQuery("SELECT COUNT(*) FROM interfaces").use { rs -> if (rs.next()) rs.getInt(1) else 0 }
        }
        if (count == 0) {
            conn.prepareStatement(
                "INSERT OR IGNORE INTO interfaces(id, type, name, enabled, host, port, group_id) VALUES(?,?,?,?,?,?,?)",
            ).use { ps ->
                ps.setString(1, "auto_lan"); ps.setString(2, "AUTO_LAN"); ps.setString(3, "LAN AutoInterface")
                ps.setInt(4, 1); ps.setString(5, ""); ps.setInt(6, 0); ps.setString(7, "reticulum")
                ps.executeUpdate()
                for (srv in KnownReticulumTcpServers.all.filter { it.defaultSeeded }) {
                    ps.setString(1, srv.id); ps.setString(2, "TCP_CLIENT"); ps.setString(3, srv.name)
                    ps.setInt(4, if (srv.defaultEnabled) 1 else 0); ps.setString(5, srv.host); ps.setInt(6, srv.port); ps.setString(7, "reticulum")
                    ps.executeUpdate()
                }
            }
        }
    }

    override fun close() {
        runCatching { connection.close() }
    }
}
