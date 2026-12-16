package fr.sakemaer.relais.shared.core

internal val legacyOlderSharedChangelogReleases: List<SharedChangelogEntry> = listOf(
    SharedChangelogEntry(
        version = "0.2.20",
        date = "2026-12-12",
        title = SharedLocalizedText(
            en = "Automatic Route & Hop Lookup in Conversations",
            fr = "Découverte automatique de route et de sauts",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Automatically requests the Reticulum path when opening a 1:1 conversation that has no active route yet, resolving live transport type (Local, Internet, BLE, LoRa) and hop count.",
                fr = "Interroge automatiquement le réseau Reticulum à l’ouverture d’une conversation 1:1 sans route active pour afficher le type de transport (Local, Internet, BLE, LoRa) et le nombre de sauts.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.19",
        date = "2026-12-12",
        title = SharedLocalizedText(
            en = "Transport-Aware Typing & Voice Recording Indicators",
            fr = "Indicateurs de frappe et d’enregistrement vocal",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Added ephemeral typing and voice-recording indicators (animated bubble at the bottom of the chat and live preview in the conversations list), enabled over Wi-Fi LAN and Internet and automatically disabled on LoRa/BLE.",
                fr = "Ajout des indicateurs éphémères de frappe et d’enregistrement vocal (bulle animée en bas du fil et aperçu en direct dans la liste des conversations), actifs en Wi-Fi local et Internet et désactivés automatiquement sur LoRa/BLE.",
            ),
            SharedLocalizedText(
                en = "Supported small groups (with count summary when multiple members type simultaneously) and added a Typing Indicators toggle in Settings -> Privacy.",
                fr = "Prise en charge des petits groupes (avec compteur lorsque plusieurs personnes écrivent ensemble) et ajout d’un interrupteur dans Paramètres -> Confidentialité.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.18",
        date = "2026-12-12",
        title = SharedLocalizedText(
            en = "Distinct Read Receipt Badge",
            fr = "Badge distinct pour les messages lus",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Added a filled accent double-check circle badge under read messages and aligned Message Info status with Read state.",
                fr = "Ajout d’une pastille pleine accentuée avec double coche sous les messages lus et alignement du statut dans Détails du message.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.17",
        date = "2026-12-12",
        title = SharedLocalizedText(
            en = "Reliable Read Receipts Across All Media & Messages",
            fr = "Accusés de lecture fiables sur tous les médias et messages",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Eliminated an opening race where messages could be marked read locally before contact read-receipt capability loaded, silently dropping receipts for photos, files, videos, voice notes, and text.",
                fr = "Suppression d’une condition de course à l’ouverture qui marquait les messages lus localement avant le chargement du contact et faisait perdre les accusés de lecture (images, fichiers, vidéos, notes vocales et texte).",
            ),
            SharedLocalizedText(
                en = "Added persistent retry queuing and opportunistic-sized read-receipt batches, plus monotonic delivery-state protection for large media transfers.",
                fr = "Ajout d’une file de réessai persistante et d’envois opportunistes groupés pour les accusés de lecture, ainsi qu’une protection contre l’écrasement d’état sur les gros médias.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.16",
        date = "2026-12-12",
        title = SharedLocalizedText(
            en = "GPS Accuracy Filtering & Outlier Cleanup",
            fr = "Filtrage GPS anti-positions aberrantes",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Added accuracy, freshness, and GPS-over-network ranking plus 2-fix spike confirmation so erratic cell/Wi-Fi jumps are no longer broadcast during live location sharing.",
                fr = "Ajout du filtrage par précision, fraîcheur, priorité GPS et confirmation en 2 points afin d’éviter d’envoyer des sauts aberrants en position en direct.",
            ),
            SharedLocalizedText(
                en = "Filtered coarse outliers and single-point teleportation spikes out of the 24-hour contact location history map.",
                fr = "Nettoyage automatique des points imprécis et pics de téléportation dans l’historique de position sur 24h.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.15",
        date = "2026-12-12",
        title = SharedLocalizedText(
            en = "Clean Overlay Transitions (Contact, Group & Media)",
            fr = "Transitions propres (Détails contact, groupe & médias)",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Eliminated stale-data flashes when opening or switching between Contact Details, Group Info, and Shared Media screens.",
                fr = "Suppression du bref flash des données précédentes lors de l’ouverture ou du passage entre Détails du contact, Infos du groupe et Médias partagés.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.14",
        date = "2026-12-12",
        title = SharedLocalizedText(
            en = "Manual Announce Button & Smooth UI Transitions",
            fr = "Bouton d’annonce manuelle & transitions UI fluides",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Added a manual announce megaphone button in the Network Announces screen to broadcast your identity on demand.",
                fr = "Ajout d’un bouton mégaphone dans l’écran Annonces réseau pour diffuser manuellement votre annonce sur le réseau.",
            ),
            SharedLocalizedText(
                en = "Eliminated the brief flash of the previous conversation when switching threads and stabilized Shared Media row layouts with fixed-size cached thumbnails.",
                fr = "Suppression du bref flash de l’ancienne conversation lors du changement de fil et stabilisation de la liste Médias partagés grâce à des vignettes de taille fixe mises en cache.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.13",
        date = "2026-12-12",
        title = SharedLocalizedText(
            en = "LXMF 1.3.2 Propagation Stamps, Proof Verification & Routing",
            fr = "Tampons de propagation LXMF 1.3.2, preuves & routage",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Upgraded propagation deposits to LXMF 1.3.2 non-expanded 32-byte stamps with fractional cost parsing, multi-segment resource transfers, and real packet proof / rejection verification.",
                fr = "Mise à niveau des dépôts propagés vers les tampons non étendus LXMF 1.3.2 sur 32 octets avec lecture du coût fractionnaire, transferts multi-segments et vérification réelle de preuve ou de rejet.",
            ),
            SharedLocalizedText(
                en = "Added automatic path re-discovery before direct link retries, separated TCP reconnect announces from offline network-switch debounces, and paced periodic re-announces to 65 minutes for RNS 1.6.2 compatibility.",
                fr = "Ajout d’une re-découverte de chemin avant nouvelle tentative de lien direct, séparation de l’annonce à la reconnexion TCP et espacement des ré-annonces périodiques à 65 minutes pour la compatibilité RNS 1.6.2.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.12",
        date = "2026-12-12",
        title = SharedLocalizedText(
            en = "1080p/64 MB Videos & Python RNS 1 MiB Resource Interop",
            fr = "Vidéos 1080p/64 Mo & interop segments RNS 1 Mio",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Aligned RnsResource segment size to canonical 1 MiB (MAX_EFFICIENT_SIZE) for full compatibility with Python Reticulum/lxmd propagation nodes on transfers above 3 MB.",
                fr = "Alignement de la taille des segments RnsResource sur la norme 1 Mio (MAX_EFFICIENT_SIZE) pour assurer la compatibilité des transferts > 3 Mo avec les nœuds Python Reticulum/lxmd.",
            ),
            SharedLocalizedText(
                en = "Raised transcoded video limit from 8 MB to 64 MB (1080p up to 30s, 720p up to 2 min, automatic 480p fallback) and dynamically applied propagation node transfer limits during send and offline sync.",
                fr = "Augmentation du plafond vidéo transcodée de 8 Mo à 64 Mo (1080p jusqu’à 30s, 720p jusqu’à 2 min, secours automatique 480p) et prise en compte dynamique de la limite du nœud de propagation à l’envoi et à la synchro hors-ligne.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.11",
        date = "2026-12-12",
        title = SharedLocalizedText(
            en = "TCP IFAC Authentication & 100 MB File Transfers",
            fr = "Authentification TCP IFAC et fichiers jusqu’à 100 Mo",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Added Reticulum IFAC (network name & passphrase) authentication and packet masking on TCP client interfaces, with encrypted passphrase storage and in-place editing of saved TCP servers.",
                fr = "Ajout de l’authentification et du masquage Reticulum IFAC (nom réseau et mot de passe) sur les interfaces TCP client, avec stockage chiffré du mot de passe et modification directe des serveurs TCP enregistrés.",
            ),
            SharedLocalizedText(
                en = "Raised arbitrary file attachment and split RnsResource transfer limits to support files up to 100 MB (128 MB split resource budget).",
                fr = "Augmentation de la limite d’envoi de fichiers joints et des ressources RnsResource découpées jusqu’à 100 Mo (128 Mo de budget total multi-segments).",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.10",
        date = "2026-12-12",
        title = SharedLocalizedText(
            en = "QR Scanner Preview Aspect Ratio Fix",
            fr = "Correctif du ratio caméra du scanner QR",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Fixed distorted camera preview inside the square QR viewfinder by selecting supported Camera2 stream sizes and applying a center-crop aspect-ratio transform.",
                fr = "Correction de la déformation de l’aperçu caméra dans le carré du scanner QR grâce à la sélection de résolutions Camera2 supportées et à un recadrage centré conservant le ratio.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.9",
        date = "2026-12-12",
        title = SharedLocalizedText(
            en = "Live Route & Hop Indicator in Chats",
            fr = "Indicateur d’interface et de sauts en direct",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Added a live subtitle beneath the contact name showing the active transport interface (Local, Internet, BLE, LoRa, Mesh) and hop count, updating automatically on route upgrades.",
                fr = "Ajout d’un sous-titre en direct sous le nom du contact indiquant l’interface utilisée (Local, Internet, BLE, LoRa, Mesh) et le nombre de sauts, mis à jour automatiquement.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.8",
        date = "2026-12-12",
        title = SharedLocalizedText(
            en = "Direct Wi-Fi LAN Routing Priority",
            fr = "Priorité au routage direct Wi-Fi LAN",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Protected 1-hop direct Wi-Fi LAN routes in PathTable against being overwritten by 2-hop TCP relay announces, and allowed shorter-hop LAN announces/LRPROOFs to upgrade existing TCP routes immediately.",
                fr = "Protection des routes directes Wi-Fi à 1 saut dans PathTable contre l’écrasement par un relais TCP à 2 sauts, et bascule immédiate vers le LAN dès réception d’un announce ou LRPROOF plus court.",
            ),
            SharedLocalizedText(
                en = "Added parallel LINKREQUEST probing on AutoInterface Wi-Fi LAN, instant local path-request replies, immediate announce on LAN peer discovery, and IPv4 subnet broadcast fallback when routers filter IPv6 multicast.",
                fr = "Envoi parallèle de LINKREQUEST sur le Wi-Fi local, réponses locales aux path-requests, annonce immédiate à la découverte d’un pair Wi-Fi et découverte/transport IPv4 en secours si le routeur filtre le multicast IPv6.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.7",
        date = "2026-12-12",
        title = SharedLocalizedText(
            en = "4-5x Faster Transfers & Startup Recovery",
            fr = "Transferts 4-5× plus rapides & reprise au démarrage",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Added adaptive RnsResource receive window scaling (up to 75 packets per round-trip on fast links) and faster sender pacing to significantly speed up large files and APK transfers.",
                fr = "Ajout d’une fenêtre RnsResource adaptative (jusqu’à 75 paquets par aller-retour sur liens rapides) et accélération de l’envoi pour transférer les gros fichiers et APK bien plus rapidement.",
            ),
            SharedLocalizedText(
                en = "Added automatic recovery on service startup for messages left in SENDING after an app update or process kill (recent sends re-queue; expired ones mark failed).",
                fr = "Reprise automatique au démarrage des messages restés en attente d’envoi après une mise à jour ou fermeture forcée (remise en file des récents, passage en erreur des anciens).",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.6",
        date = "2026-12-12",
        title = SharedLocalizedText(
            en = "Smooth Media Conversation Layout",
            fr = "Affichage fluide des images & vidéos",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Eliminated layout jumps when opening or scrolling conversations with images and videos by using deterministic thumbnail dimensions, an in-memory LRU thumbnail cache, and clean initial scroll positioning.",
                fr = "Suppression des sauts de mise en page à l’ouverture ou au défilement d’une conversation avec images ou vidéos grâce à des dimensions de vignettes fixes, un cache LRU en mémoire et un positionnement initial propre.",
            ),
        ),
    ),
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
