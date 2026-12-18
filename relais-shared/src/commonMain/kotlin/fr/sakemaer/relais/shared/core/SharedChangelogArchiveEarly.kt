package fr.sakemaer.relais.shared.core

internal val earlyLegacySharedChangelogReleases: List<SharedChangelogEntry> = listOf(
    SharedChangelogEntry(
        version = "0.2.5",
        date = "2026-12-12",
        title = SharedLocalizedText(
            en = "Upload Progress & Reaction Sync",
            fr = "Barre d’envoi & synchro des réactions",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Added a live progress bar on outgoing file and media attachments of any size while uploading.",
                fr = "Ajout d’une barre de progression en direct sur l’envoi des fichiers et médias de toute taille.",
            ),
            SharedLocalizedText(
                en = "Removing a reaction now propagates silently over LXMF to the peer and updates their conversation.",
                fr = "Le retrait d’une réaction est désormais synchronisé silencieusement via LXMF sur le téléphone du correspondant.",
            ),
            SharedLocalizedText(
                en = "Disabled adding reactions to your own outgoing messages.",
                fr = "Désactivation de l’ajout de réactions sur ses propres messages.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.4",
        date = "2026-12-12",
        title = SharedLocalizedText(
            en = "Large File & Direct APK Transfer Fix",
            fr = "Correctif transfert de gros fichiers & APK",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Fixed a crash when sharing the Relais APK (~48 MB) directly to a contact by raising the LXMF file attachment codec limit from 8 MB to 80 MB.",
                fr = "Correction du crash lors du partage direct de l’APK Relais (~48 Mo) à un contact en portant la limite du codec de pièces jointes LXMF de 8 Mo à 80 Mo.",
            ),
            SharedLocalizedText(
                en = "Reduced memory allocations during large LXMF transfers, enabled largeHeap, and added in-flight deduplication plus crash-proof outbound error handling.",
                fr = "Réduction de l’empreinte mémoire lors des gros transferts LXMF, activation de largeHeap, déduplication des envois en cours et gestion sécurisée des erreurs d’envoi.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.3",
        date = "2026-12-12",
        title = SharedLocalizedText(
            en = "Unread Badge & Notification Fix",
            fr = "Correctif pastille non lue & notifications",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Fixed a race condition where the unread badge could remain stuck at 1 after opening a conversation directly from a notification.",
                fr = "Correction d’une race condition où la pastille de messages non lus pouvait rester bloquée à 1 après ouverture depuis une notification.",
            ),
            SharedLocalizedText(
                en = "Reused the existing activity instance on notification tap (FLAG_ACTIVITY_SINGLE_TOP) and triggered immediate read marking for consecutive inbound messages.",
                fr = "Réutilisation de l’activité au tap sur une notification (FLAG_ACTIVITY_SINGLE_TOP) et marquage immédiat lors de messages consécutifs.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.2",
        date = "2026-12-12",
        title = SharedLocalizedText(
            en = "Direct APK Sharing to Contacts",
            fr = "Partage direct de l’APK aux contacts",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Tapping “Share Relais app (APK)” now lets you send the app directly to a Relais contact or tap “Other…” to open the Android share sheet.",
                fr = "Cliquer sur « Partager l’application Relais (APK) » permet d’envoyer l’app directement à un contact Relais, ou de choisir « Autre… » pour ouvrir la feuille de partage Android.",
            ),
            SharedLocalizedText(
                en = "Added multi-segment Reticulum Resource transfers so large files such as the Relais APK transfer cleanly between peers.",
                fr = "Support des transferts Resource Reticulum multi-segments pour envoyer des fichiers volumineux (comme l’APK Relais) entre pairs.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.1",
        date = "2026-12-12",
        title = SharedLocalizedText(
            en = "In-app Changelog",
            fr = "Journal des nouveautés intégré",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Added a Changelog entry in Settings (and clickable version footer) to follow release notes directly in the app.",
                fr = "Ajout d’une entrée Changelog dans les Paramètres (et sur le pied de page de version) pour suivre les évolutions directement dans l’app.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.0",
        date = "2026-12-12",
        title = SharedLocalizedText(
            en = "Fast Delivery, Media & Rich Chat",
            fr = "Livraison rapide, Médias & Chat enrichi",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Enabled TCP keepalive and idle read timeout, plus forced TCP reconnect on Wi-Fi/cellular switches to eliminate half-open sockets.",
                fr = "Activation du keepalive TCP, d’un timeout d’inactivité et de la reconnexion forcée sur bascule Wi-Fi/4G pour éviter les sockets bloquées.",
            ),
            SharedLocalizedText(
                en = "Added periodic Propagation Node sync (30s foreground, 2 min background), 15-min re-announces, backup relay fallback, and 2-min max queue backoff.",
                fr = "Synchro périodique du nœud Propagation (30 s au premier plan, 2 min en arrière-plan), ré-annonces toutes les 15 min, relais de secours et backoff plafonné à 2 min.",
            ),
            SharedLocalizedText(
                en = "Made links in chat messages clickable to open in the external browser.",
                fr = "Liens cliquables dans les messages pour ouverture directe dans le navigateur externe.",
            ),
            SharedLocalizedText(
                en = "Displayed chat images as compact thumbnails opening the zoomable in-app viewer instead of external apps.",
                fr = "Affichage des images en miniatures dans le chat avec ouverture en grand dans la visionneuse zoomable intégrée.",
            ),
            SharedLocalizedText(
                en = "Classified photos sent as files under the Photos tab in Shared Media and tightened reaction pills onto bubbles.",
                fr = "Classement des photos envoyées comme fichiers dans l’onglet Photos des médias partagés et rapprochement des réactions sur les bulles.",
            ),
            SharedLocalizedText(
                en = "Updated the Relais app icon.",
                fr = "Nouvelle icône d’application Relais.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.1.0",
        date = "2026-12-01",
        title = SharedLocalizedText(
            en = "Initial Relais Release",
            fr = "Version initiale de Relais",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "End-to-end encrypted Reticulum/LXMF messaging, LXST voice calls, and Opus voice notes.",
                fr = "Messagerie chiffrée de bout en bout Reticulum/LXMF, appels vocaux LXST et notes vocales Opus.",
            ),
            SharedLocalizedText(
                en = "Live location sharing, offline maps, LAN/TCP/BLE/LoRa RNode interfaces, and NomadNet browser.",
                fr = "Partage de position en direct, cartes hors ligne, interfaces LAN/TCP/BLE/LoRa RNode et navigateur NomadNet.",
            ),
            SharedLocalizedText(
                en = "Guided permission onboarding, encrypted backups, and default-closed privacy controls.",
                fr = "Onboarding guidé des permissions, sauvegardes chiffrées et confidentialité fermée par défaut.",
            ),
        ),
    ),
)
