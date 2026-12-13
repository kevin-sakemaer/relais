package fr.sakemaer.relais.features.settings.domain.model

internal val legacyChangelogReleases: List<ChangelogRelease> = listOf(
    ChangelogRelease(
        version = "0.2.11",
        date = "2026-12-12",
        title = LocalizedText(
            en = "TCP IFAC Authentication & 100 MB File Transfers",
            fr = "Authentification TCP IFAC et fichiers jusqu’à 100 Mo",
        ),
        items = listOf(
            LocalizedText(
                en = "Added Reticulum IFAC (network name & passphrase) authentication and packet masking on TCP client interfaces, with encrypted passphrase storage and in-place editing of saved TCP servers.",
                fr = "Ajout de l’authentification et du masquage Reticulum IFAC (nom réseau et mot de passe) sur les interfaces TCP client, avec stockage chiffré du mot de passe et modification directe des serveurs TCP enregistrés.",
            ),
            LocalizedText(
                en = "Raised arbitrary file attachment and split RnsResource transfer limits to support files up to 100 MB (128 MB split resource budget).",
                fr = "Augmentation de la limite d’envoi de fichiers joints et des ressources RnsResource découpées jusqu’à 100 Mo (128 Mo de budget total multi-segments).",
            ),
        ),
    ),
    ChangelogRelease(
        version = "0.2.10",
        date = "2026-12-12",
        title = LocalizedText(
            en = "QR Scanner Preview Aspect Ratio Fix",
            fr = "Correctif du ratio caméra du scanner QR",
        ),
        items = listOf(
            LocalizedText(
                en = "Fixed distorted camera preview inside the square QR viewfinder by selecting supported Camera2 stream sizes and applying a center-crop aspect-ratio transform.",
                fr = "Correction de la déformation de l’aperçu caméra dans le carré du scanner QR grâce à la sélection de résolutions Camera2 supportées et à un recadrage centré conservant le ratio.",
            ),
        ),
    ),
    ChangelogRelease(
        version = "0.2.9",
        date = "2026-12-12",
        title = LocalizedText(
            en = "Live Route & Hop Indicator in Chats",
            fr = "Indicateur d’interface et de sauts en direct",
        ),
        items = listOf(
            LocalizedText(
                en = "Added a live subtitle beneath the contact name showing the active transport interface (Local, Internet, BLE, LoRa, Mesh) and hop count, updating automatically on route upgrades.",
                fr = "Ajout d’un sous-titre en direct sous le nom du contact indiquant l’interface utilisée (Local, Internet, BLE, LoRa, Mesh) et le nombre de sauts, mis à jour automatiquement.",
            ),
        ),
    ),
    ChangelogRelease(
        version = "0.2.8",
        date = "2026-12-12",
        title = LocalizedText(
            en = "Direct Wi-Fi LAN Routing Priority",
            fr = "Priorité au routage direct Wi-Fi LAN",
        ),
        items = listOf(
            LocalizedText(
                en = "Protected 1-hop direct Wi-Fi LAN routes in PathTable against being overwritten by 2-hop TCP relay announces, and allowed shorter-hop LAN announces/LRPROOFs to upgrade existing TCP routes immediately.",
                fr = "Protection des routes directes Wi-Fi à 1 saut dans PathTable contre l’écrasement par un relais TCP à 2 sauts, et bascule immédiate vers le LAN dès réception d’un announce ou LRPROOF plus court.",
            ),
            LocalizedText(
                en = "Added parallel LINKREQUEST probing on AutoInterface Wi-Fi LAN, instant local path-request replies, immediate announce on LAN peer discovery, and IPv4 subnet broadcast fallback when routers filter IPv6 multicast.",
                fr = "Envoi parallèle de LINKREQUEST sur le Wi-Fi local, réponses locales aux path-requests, annonce immédiate à la découverte d’un pair Wi-Fi et découverte/transport IPv4 en secours si le routeur filtre le multicast IPv6.",
            ),
        ),
    ),
    ChangelogRelease(
        version = "0.2.7",
        date = "2026-12-12",
        title = LocalizedText(
            en = "4-5x Faster Transfers & Startup Recovery",
            fr = "Transferts 4-5× plus rapides & reprise au démarrage",
        ),
        items = listOf(
            LocalizedText(
                en = "Added adaptive RnsResource receive window scaling (up to 75 packets per round-trip on fast links) and faster sender pacing to significantly speed up large files and APK transfers.",
                fr = "Ajout d’une fenêtre RnsResource adaptative (jusqu’à 75 paquets par aller-retour sur liens rapides) et accélération de l’envoi pour transférer les gros fichiers et APK bien plus rapidement.",
            ),
            LocalizedText(
                en = "Added automatic recovery on service startup for messages left in SENDING after an app update or process kill (recent sends re-queue; expired ones mark failed).",
                fr = "Reprise automatique au démarrage des messages restés en attente d’envoi après une mise à jour ou fermeture forcée (remise en file des récents, passage en erreur des anciens).",
            ),
        ),
    ),
    ChangelogRelease(
        version = "0.2.6",
        date = "2026-12-12",
        title = LocalizedText(
            en = "Smooth Media Conversation Layout",
            fr = "Affichage fluide des images & vidéos",
        ),
        items = listOf(
            LocalizedText(
                en = "Eliminated layout jumps when opening or scrolling conversations with images and videos by using deterministic thumbnail dimensions, an in-memory LRU thumbnail cache, and clean initial scroll positioning.",
                fr = "Suppression des sauts de mise en page à l’ouverture ou au défilement d’une conversation avec images ou vidéos grâce à des dimensions de vignettes fixes, un cache LRU en mémoire et un positionnement initial propre.",
            ),
        ),
    ),
    ChangelogRelease(
        version = "0.2.5",
        date = "2026-12-12",
        title = LocalizedText(
            en = "Upload Progress & Reaction Sync",
            fr = "Barre d’envoi & synchro des réactions",
        ),
        items = listOf(
            LocalizedText(
                en = "Added a live progress bar on outgoing file and media attachments of any size while uploading.",
                fr = "Ajout d’une barre de progression en direct sur l’envoi des fichiers et médias de toute taille.",
            ),
            LocalizedText(
                en = "Removing a reaction now propagates silently over LXMF to the peer and updates their conversation.",
                fr = "Le retrait d’une réaction est désormais synchronisé silencieusement via LXMF sur le téléphone du correspondant.",
            ),
            LocalizedText(
                en = "Disabled adding reactions to your own outgoing messages.",
                fr = "Désactivation de l’ajout de réactions sur ses propres messages.",
            ),
        ),
    ),
    ChangelogRelease(
        version = "0.2.4",
        date = "2026-12-12",
        title = LocalizedText(
            en = "Large File & Direct APK Transfer Fix",
            fr = "Correctif transfert de gros fichiers & APK",
        ),
        items = listOf(
            LocalizedText(
                en = "Fixed a crash when sharing the Relais APK (~48 MB) directly to a contact by raising the LXMF file attachment codec limit from 8 MB to 80 MB.",
                fr = "Correction du crash lors du partage direct de l’APK Relais (~48 Mo) à un contact en portant la limite du codec de pièces jointes LXMF de 8 Mo à 80 Mo.",
            ),
            LocalizedText(
                en = "Reduced memory allocations during large LXMF transfers, enabled largeHeap, and added in-flight deduplication plus crash-proof outbound error handling.",
                fr = "Réduction de l’empreinte mémoire lors des gros transferts LXMF, activation de largeHeap, déduplication des envois en cours et gestion sécurisée des erreurs d’envoi.",
            ),
        ),
    ),
    ChangelogRelease(
        version = "0.2.3",
        date = "2026-12-12",
        title = LocalizedText(
            en = "Unread Badge & Notification Fix",
            fr = "Correctif pastille non lue & notifications",
        ),
        items = listOf(
            LocalizedText(
                en = "Fixed a race condition where the unread badge could remain stuck at 1 after opening a conversation directly from a notification.",
                fr = "Correction d’une race condition où la pastille de messages non lus pouvait rester bloquée à 1 après ouverture depuis une notification.",
            ),
            LocalizedText(
                en = "Reused the existing activity instance on notification tap (FLAG_ACTIVITY_SINGLE_TOP) and triggered immediate read marking for consecutive inbound messages.",
                fr = "Réutilisation de l’activité au tap sur une notification (FLAG_ACTIVITY_SINGLE_TOP) et marquage immédiat lors de messages consécutifs.",
            ),
        ),
    ),
    ChangelogRelease(
        version = "0.2.2",
        date = "2026-12-12",
        title = LocalizedText(
            en = "Direct APK Sharing to Contacts",
            fr = "Partage direct de l’APK aux contacts",
        ),
        items = listOf(
            LocalizedText(
                en = "Tapping “Share Relais app (APK)” now lets you send the app directly to a Relais contact or tap “Other…” to open the Android share sheet.",
                fr = "Cliquer sur « Partager l’application Relais (APK) » permet d’envoyer l’app directement à un contact Relais, ou de choisir « Autre… » pour ouvrir la feuille de partage Android.",
            ),
            LocalizedText(
                en = "Added multi-segment Reticulum Resource transfers so large files such as the Relais APK transfer cleanly between peers.",
                fr = "Support des transferts Resource Reticulum multi-segments pour envoyer des fichiers volumineux (comme l’APK Relais) entre pairs.",
            ),
        ),
    ),
    ChangelogRelease(
        version = "0.2.1",
        date = "2026-12-12",
        title = LocalizedText(
            en = "In-app Changelog",
            fr = "Journal des nouveautés intégré",
        ),
        items = listOf(
            LocalizedText(
                en = "Added a Changelog entry in Settings (and clickable version footer) to follow release notes directly in the app.",
                fr = "Ajout d’une entrée Changelog dans les Paramètres (et sur le pied de page de version) pour suivre les évolutions directement dans l’app.",
            ),
        ),
    ),
    ChangelogRelease(
        version = "0.2.0",
        date = "2026-12-12",
        title = LocalizedText(
            en = "Fast Delivery, Media & Rich Chat",
            fr = "Livraison rapide, Médias & Chat enrichi",
        ),
        items = listOf(
            LocalizedText(
                en = "Enabled TCP keepalive and idle read timeout, plus forced TCP reconnect on Wi-Fi/cellular switches to eliminate half-open sockets.",
                fr = "Activation du keepalive TCP, d’un timeout d’inactivité et de la reconnexion forcée sur bascule Wi-Fi/4G pour éviter les sockets bloquées.",
            ),
            LocalizedText(
                en = "Added periodic Propagation Node sync (30s foreground, 2 min background), 15-min re-announces, backup relay fallback, and 2-min max queue backoff.",
                fr = "Synchro périodique du nœud Propagation (30 s au premier plan, 2 min en arrière-plan), ré-annonces toutes les 15 min, relais de secours et backoff plafonné à 2 min.",
            ),
            LocalizedText(
                en = "Made links in chat messages clickable to open in the external browser.",
                fr = "Liens cliquables dans les messages pour ouverture directe dans le navigateur externe.",
            ),
            LocalizedText(
                en = "Displayed chat images as compact thumbnails opening the zoomable in-app viewer instead of external apps.",
                fr = "Affichage des images en miniatures dans le chat avec ouverture en grand dans la visionneuse zoomable intégrée.",
            ),
            LocalizedText(
                en = "Classified photos sent as files under the Photos tab in Shared Media and tightened reaction pills onto bubbles.",
                fr = "Classement des photos envoyées comme fichiers dans l’onglet Photos des médias partagés et rapprochement des réactions sur les bulles.",
            ),
            LocalizedText(
                en = "Updated the Relais app icon.",
                fr = "Nouvelle icône d’application Relais.",
            ),
        ),
    ),
    ChangelogRelease(
        version = "0.1.0",
        date = "2026-12-01",
        title = LocalizedText(
            en = "Initial Relais Release",
            fr = "Version initiale de Relais",
        ),
        items = listOf(
            LocalizedText(
                en = "End-to-end encrypted Reticulum/LXMF messaging, LXST voice calls, and Opus voice notes.",
                fr = "Messagerie chiffrée de bout en bout Reticulum/LXMF, appels vocaux LXST et notes vocales Opus.",
            ),
            LocalizedText(
                en = "Live location sharing, offline maps, LAN/TCP/BLE/LoRa RNode interfaces, and NomadNet browser.",
                fr = "Partage de position en direct, cartes hors ligne, interfaces LAN/TCP/BLE/LoRa RNode et navigateur NomadNet.",
            ),
            LocalizedText(
                en = "Guided permission onboarding, encrypted backups, and default-closed privacy controls.",
                fr = "Onboarding guidé des permissions, sauvegardes chiffrées et confidentialité fermée par défaut.",
            ),
        ),
    ),
)
