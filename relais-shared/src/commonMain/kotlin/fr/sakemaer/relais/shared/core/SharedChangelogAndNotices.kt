package fr.sakemaer.relais.shared.core

import java.util.Locale

data class SharedLocalizedText(val en: String, val fr: String) {
    fun resolve(languageTag: String = Locale.getDefault().language): String =
        if (languageTag.trim().lowercase(Locale.ROOT).startsWith("fr")) fr else en
}

data class SharedChangelogEntry(
    val version: String,
    val date: String,
    val title: SharedLocalizedText,
    val items: List<SharedLocalizedText>,
)

data class SharedOpenSourceItem(
    val name: String,
    val version: String,
    val author: String,
    val spdxLicense: String,
    val url: String,
    val description: String,
)

object SharedCatalogData {

    val changelog: List<SharedChangelogEntry> = listOf(
        SharedChangelogEntry(
            version = "0.3.2",
            date = "2026-12-13",
            title = SharedLocalizedText(
                en = "Reliable Telemetry Loading & 24-Hour Expiry",
                fr = "Chargement fiable de la télémétrie & expiration 24h",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Eliminated false “No telemetry yet” screens while local DB decryption was still loading or StrongBox keystore access contended, and enforced strict 24-hour local telemetry expiry across Android and Desktop.",
                    fr = "Suppression des faux écrans « Aucune télémétrie reçue » pendant le déchiffrement SQLite ou en cas de contention StrongBox, avec expiration stricte à 24 h sur Android et Bureau.",
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.3.1",
            date = "2026-12-13",
            title = SharedLocalizedText(
                en = "Desktop Hover Polish & Pointing Cursors",
                fr = "Survols Bureau soignés & curseurs interactifs",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Refined Desktop hover shapes across conversation headers, bubbles, reaction emojis, filter chips, and action rows, added right-click message context menus, and applied native pointing-hand cursors everywhere.",
                    fr = "Affinage des effets de survol Bureau (en-tête arrondi, bulles, émojis circulaires, puces de filtre, listes d’actions), menu contextuel au clic droit sur les messages et curseur main sur tous les contrôles.",
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.3.0",
            date = "2026-12-13",
            title = SharedLocalizedText(
                en = "Desktop App (Linux / macOS / Windows) & Shared KMP Core",
                fr = "Application Bureau (Linux / macOS / Windows) & Cœur KMP partagé",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Added the native Compose Multiplatform Desktop client with identical Signal-style 3/4-pane layout, encrypted SQLite storage, Reticulum LAN/TCP+IFAC networking, LXST Opus voice calls, and portable Linux/macOS/Windows packaging.",
                    fr = "Ajout du client Bureau natif Compose Multiplatform reprenant à l'identique le layout 3/4 colonnes, le stockage SQLite chiffré, le réseau Reticulum LAN/TCP+IFAC, les appels vocaux LXST Opus et le packaging Linux/macOS/Windows.",
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.2.32",
            date = "2026-12-13",
            title = SharedLocalizedText(
                en = "Unified Close Button Across Tablet Overlays",
                fr = "Bouton fermer unifié sur Tablette & Bureau",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Replaced left back arrows with a far-right close (×) button across New Chat, New Call, New Group, Search, Requests, Archived Chats, and Contact/Group inspectors.",
                    fr = "Remplacement de la flèche retour par une croix (×) à droite sur Nouvelle discussion, Nouvel appel, Nouveau groupe, Recherche, Demandes, Archives et fiches Contact/Groupe.",
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.2.31",
            date = "2026-12-13",
            title = SharedLocalizedText(
                en = "Clean Tab State Reset",
                fr = "Réinitialisation des onglets",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Reset active conversation and overlay state when switching between Messages and Calls.",
                    fr = "Réinitialisation de la conversation active lors du passage entre Messages et Appels.",
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.2.30",
            date = "2026-12-13",
            title = SharedLocalizedText(
                en = "Full-Workspace QR Scanner",
                fr = "Scanner QR pleine largeur",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Expanded QR workspace beside the left navigation rail and bounded scanner preview dimensions.",
                    fr = "Affichage du QR en pleine largeur à côté du rail gauche avec aperçu caméra dimensionné.",
                ),
            ),
        ),
    )

    val openSourceLibraries: List<SharedOpenSourceItem> = listOf(
        SharedOpenSourceItem(
            name = "Reticulum Network Stack, LXMF & LXST",
            version = "Protocol 1.6.2 / 1.3.2",
            author = "Mark Qvist (unsigned.io)",
            spdxLicense = "Reticulum License (MIT)",
            url = "https://reticulum.network",
            description = "Cryptographic mesh networking, LXMF messaging, and LXST real-time voice transport.",
        ),
        SharedOpenSourceItem(
            name = "JetBrains Compose Multiplatform & Material 3",
            version = "1.8.2",
            author = "JetBrains s.r.o. / Google LLC",
            spdxLicense = "Apache-2.0",
            url = "https://www.jetbrains.com/compose-multiplatform/",
            description = "Declarative Material 3 UI shared cleanly across Android, Linux, macOS, and Windows.",
        ),
        SharedOpenSourceItem(
            name = "SQLite & Xerial sqlite-jdbc",
            version = "3.49.1.0",
            author = "Taro L. Saito / SQLite Authors",
            spdxLicense = "Apache-2.0",
            url = "https://github.com/xerial/sqlite-jdbc",
            description = "Embedded relational persistence with WAL mode on Desktop JVM.",
        ),
        SharedOpenSourceItem(
            name = "Concentus Pure-Java Opus",
            version = "1.0.2",
            author = "Logan Stromberg / Xiph.Org",
            spdxLicense = "BSD-3-Clause",
            url = "https://github.com/lostromb/concentus",
            description = "Pure-JVM Opus audio codec powering LXST calls and Ogg/Opus voice notes.",
        ),
        SharedOpenSourceItem(
            name = "ZXing Core",
            version = "3.5.3",
            author = "ZXing Authors",
            spdxLicense = "Apache-2.0",
            url = "https://github.com/zxing/zxing",
            description = "QR code generation and decoding for Reticulum lxma:// identity sharing.",
        ),
        SharedOpenSourceItem(
            name = "Apache Commons Compress",
            version = "1.21",
            author = "Apache Software Foundation",
            spdxLicense = "Apache-2.0",
            url = "https://commons.apache.org/proper/commons-compress/",
            description = "BZip2 resource compression/decompression for Reticulum large links.",
        ),
        SharedOpenSourceItem(
            name = "Koin DI",
            version = "4.1.1",
            author = "Kotzilla / Arnaud Giuliani",
            spdxLicense = "Apache-2.0",
            url = "https://insert-koin.io",
            description = "Multiplatform dependency injection container.",
        ),
    )
}
