package fr.sakemaer.relais.shared.core

internal val legacySharedChangelogReleases: List<SharedChangelogEntry> = listOf(
    SharedChangelogEntry(
        version = "0.3.13",
        date = "2026-12-13",
        title = SharedLocalizedText(
            en = "Desktop Hover Message Actions, Android Menu Parity & Switch Glitch Fix",
            fr = "Actions de message au survol, parité Android & fluidité sur Bureau",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Added a hover 3-dot action button beside Desktop message rows (left of your messages, right of peer messages) alongside right-click, keeping full visual parity with the Android message menu.",
                fr = "Ajout d’un bouton à trois points au survol des messages sur Bureau (à gauche de vos messages, à droite de ceux du contact) en plus du clic droit, avec la même présentation que sur Android.",
            ),
            SharedLocalizedText(
                en = "Aligned Desktop message actions 1:1 with Android: quick reaction gating, Reply, Copy, Save/Download (omitted on voice notes), Message Info dialog, Delete confirmation dialog, and unified rounded hover items across all Desktop menus.",
                fr = "Alignement 1:1 du menu des messages sur Bureau avec Android : réactions rapides restreintes aux messages reçus, Répondre, Copier, Enregistrer/Télécharger (hors notes vocales), fenêtre Infos du message, confirmation de suppression et survols arrondis dans tous les menus.",
            ),
            SharedLocalizedText(
                en = "Eliminated the Desktop message list glitch when switching conversations by updating the active thread snapshot synchronously and anchoring the message list to the bottom from the first frame.",
                fr = "Suppression du glitch d’affichage lors du changement de conversation sur Bureau grâce au chargement synchrone de la discussion active et à l’ancrage direct en bas du fil dès la première image.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.3.12",
        date = "2026-12-13",
        title = SharedLocalizedText(
            en = "Auto/Manual Propagation Mode Parity & Sync Failover",
            fr = "Parité Auto/Manuel des relais de propagation & basculement automatique",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Added Android-parity Automatic (closest announce) and Manual (32-hex node or list pick) Offline Relay selection on Desktop with a copy button and sync status.",
                fr = "Ajout sur ordinateur de la sélection Automatique (nœud le plus proche) et Manuelle (hash 32 caractères ou liste) des relais hors-ligne avec copie et statut de synchronisation, comme sur Android.",
            ),
            SharedLocalizedText(
                en = "Added automatic cooldown failover across Android and Desktop in Auto mode: after 2 consecutive sync failures on an unreachable relay, the client switches to the next healthy propagation node and retries sync immediately.",
                fr = "Ajout d’un basculement automatique en mode Auto sur Android et ordinateur : après 2 échecs de synchronisation consécutifs sur un relais injoignable, le client bascule vers le relais sain le plus proche et relance la synchronisation immédiatement.",
            ),
            SharedLocalizedText(
                en = "Pre-seeded relay public keys and refreshed sync immediately when changing Offline Relay settings.",
                fr = "Pré-chargement de la clé publique du relais et synchronisation immédiate lors d’un changement de relais hors-ligne.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.3.10",
        date = "2026-12-13",
        title = SharedLocalizedText(
            en = "Desktop Route & Hop Header, Persistent Read Receipts & Single-Instance Lock",
            fr = "Route et sauts sur Bureau, file d’accusés de lecture et verrou d’instance unique",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Added the live transport type and hop count subtitle (Local, Internet, BLE, LoRa) under the contact name in Desktop conversations, with automatic Reticulum path lookup on open.",
                fr = "Ajout de l’indicateur de type de connexion et du nombre de sauts (Local, Internet, BLE, LoRa) sous le nom du contact sur Bureau, avec recherche de route automatique à l’ouverture.",
            ),
            SharedLocalizedText(
                en = "Added persistent read-receipt retry queuing and opportunistic-safe batching on Desktop (sharing ReadReceiptDeliveryPolicy with Android) so read receipts are never lost across offline periods or reconnects.",
                fr = "Ajout d’une file de réessai persistante et d’envois groupés sur Bureau (partageant ReadReceiptDeliveryPolicy avec Android) pour ne jamais perdre d’accusé de lecture lors d’une déconnexion ou d’un redémarrage.",
            ),
            SharedLocalizedText(
                en = "Added a Desktop single-instance file lock to prevent duplicate instances from competing over SQLite or LAN UDP sockets.",
                fr = "Ajout d’un verrou d’instance unique sur Bureau pour éviter que deux processus concurrents n’entrent en conflit sur la base SQLite ou les ports UDP LAN.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.3.11",
        date = "2026-12-13",
        title = SharedLocalizedText(
            en = "Clock-Aligned Shared GPS Polling & Battery Optimization",
            fr = "Poll GPS mutualisé sur créneaux ronds & économie de batterie",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Replaced continuous GPS tracking with a shared clock-aligned scheduler (sending an immediate fix on start, then one shared GNSS fix on round boundaries such as 12:00, 12:05, 12:10) and shut down all location listeners between slots.",
                fr = "Remplacement du suivi GPS continu par un ordonnanceur partagé aligné sur l’horloge (un point immédiat au démarrage puis 1 seul réveil GPS aux créneaux ronds : 12:00, 12:05, 12:10…) avec coupure complète du GPS entre deux envois.",
            ),
            SharedLocalizedText(
                en = "Added single-flight fix coalescing and a 20-second shared fix cache across all active shared sessions plus hybrid AlarmManager Doze wakeups.",
                fr = "Mutualisation « single-flight » avec cache de 20 secondes entre tous les destinataires actifs (1 seule acquisition GNSS et lecture batterie par créneau) et réveil hybride AlarmManager face au mode Doze.",
            ),
            SharedLocalizedText(
                en = "Updated live location update frequencies to 1 min, 5 min, 10 min, 15 min, and 30 min (added 10 min and removed 30 sec with automatic fallback to 1 min).",
                fr = "Mise à jour des fréquences de partage à 1 min, 5 min, 10 min, 15 min et 30 min (ajout de 10 min et retrait de 30 s avec repli automatique vers 1 min).",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.3.9",
        date = "2026-12-13",
        title = SharedLocalizedText(
            en = "Linux Wi-Fi LAN AutoInterface, Desktop RNS 1.6.2 Sync Parity & Route Upgrades",
            fr = "AutoInterface Wi-Fi Linux, synchro Bureau RNS 1.6.2 et persistance des routes",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Added Linux predictable Wi-Fi interface support (wlp*/wlo*/wlx*) to AutoInterface while ignoring virtual container/VM bridges (virbr*, docker*, veth*, br-*), and fixed IPv4 LAN fallback receiver liveness alongside a local rnsd daemon.",
                fr = "Prise en charge des interfaces Wi-Fi Linux (wlp*/wlo*/wlx*) dans AutoInterface en ignorant les ponts virtuels (virbr*, docker*, veth*, br-*), et maintien fiable du repli LAN IPv4 lorsque rnsd occupe le port IPv6.",
            ),
            SharedLocalizedText(
                en = "Brought Desktop to RNS 1.6.2 parity with persistent SQLite destination stamp caching, periodic re-announces, automatic propagation sync, backup propagation nodes, and immediate LAN peer discovery announces.",
                fr = "Alignement du client Bureau sur RNS 1.6.2 avec cache SQLite des tampons d’annonce, ré-annonces périodiques, synchronisation automatique du relais de propagation, relais de secours et annonces dès détection d’un pair local.",
            ),
            SharedLocalizedText(
                en = "Persisted shorter LAN/hub route upgrades directly into SQLite, prevented emitting invalid unstamped announces when stamps are required, and scaled multi-hop Direct Link timeouts smoothly.",
                fr = "Mise à jour persistante en base SQLite des meilleures routes locales ou Internet découvertes, blocage des annonces non estampillées lorsque RNS 1.6.2 l’exige et adaptation du délai de lien direct multi-sauts.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.3.8",
        date = "2026-12-13",
        title = SharedLocalizedText(
            en = "Foreground Chat Notifications, Desktop Auto-Read & Sentence Capitalization",
            fr = "Notifications en premier plan, lecture auto Bureau et majuscules automatiques",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Enabled Android incoming message notifications whenever the app is open on the conversation list, Calls tab, Settings, or a different thread (suppressing only notifications for the conversation currently visible on screen).",
                fr = "Affichage des notifications de messages entrants sur Android lorsque l’application est ouverte sur la liste des conversations, les appels, les paramètres ou une autre discussion (seule la discussion actuellement affichée reste silencieuse).",
            ),
            SharedLocalizedText(
                en = "Automatically marked incoming Desktop messages as read and sent encrypted read receipts immediately when arriving in an already-open conversation.",
                fr = "Marquage automatique comme lu et envoi immédiat des accusés de lecture sur Bureau lorsqu’un message arrive dans la conversation déjà ouverte.",
            ),
            SharedLocalizedText(
                en = "Enabled sentence-start auto-capitalization in conversation composers on Android and Desktop while keeping URLs and Backspace lowercase overrides intact.",
                fr = "Activation de la majuscule automatique en début de message et après la ponctuation de fin de phrase dans la zone de saisie sur Android et Bureau.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.3.7",
        date = "2026-12-13",
        title = SharedLocalizedText(
            en = "Rich Media Thumbnails & Inline Voice Playback in Replies",
            fr = "Miniatures et lecture audio dans les citations de réponse",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Upgraded reply quotes and composer reply banners on Android and Desktop to display rounded photo/video thumbnails, exact attached file names and sizes, and an inline Play/Pause control for listening to quoted voice notes directly from a reply bubble.",
                fr = "Enrichissement des citations de réponse et bannières de composition sur Android et Bureau avec miniatures photo/vidéo arrondies, nom et taille du fichier cité, et bouton Lecture/Pause intégré pour écouter directement une note vocale citée.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.3.6",
        date = "2026-12-13",
        title = SharedLocalizedText(
            en = "Unified Bubbles, Reply Jump Navigation & Android Swipe-to-Reply",
            fr = "Bulles unifiées, saut vers message cité et swipe-to-reply",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Aligned Desktop message bubbles with Android's asymmetric tail shape, incoming surface tones, reaction pill styling, and circular Read status badge (always keeping Read dominant over delivery retries).",
                fr = "Alignement des bulles Bureau sur le style Android : forme asymétrique avec encoche, couleurs entrantes, pastilles de réactions et badge circulaire Lu prioritaire sur tout réessai.",
            ),
            SharedLocalizedText(
                en = "Added tap-to-jump navigation with brief message highlight when tapping any reply quote on both Android and Desktop, visible reply labels/emojis for photos, videos, voice notes, files, locations, and contact cards, plus Android swipe gestures (swipe right on incoming messages to reply, swipe left on your own messages to self-reply).",
                fr = "Ajout de la navigation par appui sur le message cité avec surbrillance temporaire sur Android et Bureau, d’aperçus visibles pour les réponses aux photos, vidéos, notes vocales, fichiers, positions et fiches contact, ainsi que du geste de réponse par glissement sur Android (droite pour répondre à un contact, gauche pour s’auto-répondre).",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.3.5",
        date = "2026-12-13",
        title = SharedLocalizedText(
            en = "Visual Breathing Room in Action Lists & Bottom Sheets",
            fr = "Espacement amélioré dans les listes d’actions",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Introduced SharedSectionDivider with 8 dp vertical padding and increased vertical row spacing on Android and shared screens so the first action row in Settings, Contact Details, Group Info, Bottom Sheets (chat/message actions, APK share), and pickers no longer sits flush against the divider line.",
                fr = "Ajout de SharedSectionDivider avec marge verticale de 8 dp et ajustement de l’espacement des lignes sous Android et les écrans partagés afin que le premier élément des listes (Paramètres, Détails du contact, Infos du groupe, menus contextuels et sélecteurs) ne soit plus collé au trait de séparation.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.3.4",
        date = "2026-12-13",
        title = SharedLocalizedText(
            en = "Unified Reusable Cross-Platform UI Components",
            fr = "Unification des composants UI réutilisables Android & Bureau",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Extracted shared reusable Compose UI bricks into :relais-shared (SharedConversationHeader, SharedReplyQuoteBlock, SharedReplyComposerBanner, SharedQuickReactionBar, SharedOutgoingStatusIcon, SharedEmptyState, SharedConversationRowContent, SharedDestructiveConfirmDialog, SharedActionRow, SharedFilterChip) and wired both Android and Desktop onto this single canonical implementation.",
                fr = "Extraction des briques Compose réutilisables dans :relais-shared (SharedConversationHeader, SharedReplyQuoteBlock, SharedReplyComposerBanner, SharedQuickReactionBar, SharedOutgoingStatusIcon, SharedEmptyState, SharedConversationRowContent, SharedDestructiveConfirmDialog, SharedActionRow, SharedFilterChip) et bascule d’Android et du Bureau sur cette implémentation unique.",
            ),
            SharedLocalizedText(
                en = "Aligned rounded hover/touch feedback, clipped interactive rows, circular quick reactions, and empty states across phones, tablets, and desktops while enforcing cross-platform UI guards in CI.",
                fr = "Alignement des retours visuels arrondis au survol et au appui, des lignes interactives découpées, des réactions circulaires et des écrans vides sur mobile, tablette et Bureau avec garde-fous CI dédiés.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.3.3",
        date = "2026-12-13",
        title = SharedLocalizedText(
            en = "Reliable Direct Link Proofs & Burst Outbound Delivery",
            fr = "Preuves de livraison Direct Link & fiabilité des rafales",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Verified cryptographic packet proofs (both explicit 96-byte and Python RNS implicit 64-byte link proofs) on inline Direct Link messages (<= 380 B) before closing the link, and activated responder links when LRRTT arrives late or out of order.",
                fr = "Vérification cryptographique des preuves de paquet (96 octets explicite et 64 octets implicite compatible RNS Python) sur les messages Direct Link <= 380 o avant fermeture du lien, avec activation côté récepteur si LRRTT arrive en retard ou désordonné.",
            ),
            SharedLocalizedText(
                en = "Distinguished Propagation Node deposits from end-to-end delivery on Desktop (showing a single Sent check instead of double-check Delivered until the recipient reads or receives directly), serialized per-peer outbound bursts, switched Desktop typing indicators to ephemeral opportunistic packets, preserved wire-hash tracking across queue retries, chunked Desktop read-receipt batches, and recorded announce stamp/transfer metadata.",
                fr = "Distinction entre dépôt sur nœud de propagation (1 coche Envoyé) et livraison directe sur Bureau, sérialisation des rafales sortantes par pair, indicateurs de frappe Bureau éphémères, suivi des empreintes sur réessais, découpage des accusés de lecture et enregistrement des métadonnées d’annonces.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.3.2",
        date = "2026-12-13",
        title = SharedLocalizedText(
            en = "Reliable Telemetry Loading & 24-Hour Expiry",
            fr = "Chargement fiable de la télémétrie & expiration 24h",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Eliminated false “No telemetry yet” screens caused by opening Telemetry while local DB decryption was still loading, re-subscribing in the background, or StrongBox hardware keystore contention.",
                fr = "Correction des faux écrans « Aucune télémétrie reçue » lorsque la télémétrie s’ouvrait pendant le déchiffrement SQLite local, une reconnexion ou un accès concurrent au Keystore StrongBox.",
            ),
            SharedLocalizedText(
                en = "Enforced strict 24-hour local telemetry expiry across Android and Desktop so empty telemetry appears only when no non-expired data exists in the database.",
                fr = "Application stricte de l’expiration à 24 h sur Android et Bureau afin que l’écran vide n’apparaisse que s’il n’existe aucune donnée valide de moins de 24 h en base locale.",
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
            en = "Desktop App (Linux, macOS & Windows) + Shared Core",
            fr = "Application Bureau (Linux, macOS & Windows) + Cœur partagé",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Launched the native Compose Multiplatform Desktop client with identical Signal-style 3/4-pane UI, encrypted SQLite storage, Reticulum LAN/TCP+IFAC networking, LXST Opus voice calls, telemetry map, and Linux/macOS/Windows packaging.",
                fr = "Lancement du client Bureau natif Compose Multiplatform avec l’interface 3/4 colonnes identique à la tablette, stockage SQLite chiffré, réseau Reticulum LAN/TCP+IFAC, appels vocaux LXST Opus, carte télémétrie et packaging Linux/macOS/Windows.",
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
                en = "Replaced left back arrows with a consistent far-right close (×) button across New Chat, New Call, New Group, Search, Message Requests, Archived Chats, and Contact/Group panels on Tablet & Desktop.",
                fr = "Remplacement de la flèche retour par une croix (×) à droite sur Nouvelle discussion, Nouvel appel, Nouveau groupe, Recherche, Demandes de messages, Discussions archivées et fiches Contact/Groupe sur Tablette & Bureau.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.31",
        date = "2026-12-13",
        title = SharedLocalizedText(
            en = "Clean Tab State Reset on Tablet & Desktop",
            fr = "Réinitialisation des onglets sur Tablette & Bureau",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Reset active conversation and panel state when switching between Messages and Calls (or returning from Settings/QR), ensuring Calls no longer keeps an open conversation in the right pane.",
                fr = "Réinitialisation de la conversation et des panneaux ouverts lors du changement entre Messages et Appels (ou au retour depuis Paramètres/QR), évitant qu'une conversation reste affichée à droite dans Appels.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.30",
        date = "2026-12-13",
        title = SharedLocalizedText(
            en = "Full-Workspace QR Scanner & Bounded Camera Preview",
            fr = "Scanner QR pleine largeur & aperçu caméra maîtrisé",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Expanded the QR Scanner to use the full workspace beside the left navigation rail on Tablet/Desktop (highlighting the QR rail icon and removing the redundant close button).",
                fr = "Affichage du Scanner QR sur toute la largeur disponible à côté du rail gauche sur Tablette & Bureau (icône QR mise en surbrillance et suppression du bouton fermer redondant).",
            ),
            SharedLocalizedText(
                en = "Bounded the QR camera preview size and action controls on wide screens so the viewfinder, hint text, and manual link field fit cleanly without overflowing vertically.",
                fr = "Limitation de la taille de l'aperçu caméra QR et des champs sur grand écran afin que le viseur, l'aide et le champ de collage restent confortablement visibles sans débordement vertical.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.29",
        date = "2026-12-13",
        title = SharedLocalizedText(
            en = "Full-Workspace Settings on Tablet & Desktop",
            fr = "Paramètres pleine largeur sur Tablette & Bureau",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Expanded Settings to use the full workspace beside the left navigation rail (hiding the middle conversation/call list and removing the redundant back arrow on the root Settings page).",
                fr = "Affichage des Paramètres sur toute la largeur disponible à côté du rail de navigation gauche (masquage de la liste centrale et suppression de la flèche retour redondante).",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.28",
        date = "2026-12-13",
        title = SharedLocalizedText(
            en = "Right-Aligned Close Button for Tablet Side Panel",
            fr = "Bouton de fermeture à droite sur le panneau latéral tablette",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Replaced the left back arrow with a far-right close (×) button on Contact Details, Group Info, and Shared Media when opened in the Tablet/Desktop side inspector.",
                fr = "Remplacement de la flèche retour par une croix (×) tout à droite sur les panneaux latéraux Fiche contact, Infos du groupe et Médias partagés sur tablette et bureau.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.27",
        date = "2026-12-13",
        title = SharedLocalizedText(
            en = "Note to Self Immediate Read Status",
            fr = "Statut Lu immédiat dans Note à moi-même",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Marked Note to Self messages as Read immediately upon creation (with automatic backfill for existing notes).",
                fr = "Les messages de Note à moi-même passent désormais immédiatement en statut Lu (avec mise à jour automatique des notes existantes).",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.26",
        date = "2026-12-13",
        title = SharedLocalizedText(
            en = "Refined Onboarding Card for Tablet & Desktop",
            fr = "Onboarding centré sur Tablette & Bureau",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Centered the welcome and permission onboarding screens inside a 480dp Material 3 card on wide Tablet & Desktop displays instead of stretching across the entire screen.",
                fr = "Affichage des écrans d’accueil et d’autorisations dans une carte centrée de 480dp sur tablette et bureau au lieu d’occuper toute la largeur de l’écran.",
            ),
        ),
    ),
    SharedChangelogEntry(
        version = "0.2.25",
        date = "2026-12-13",
        title = SharedLocalizedText(
            en = "Tablet & Desktop Multi-Pane Layout",
            fr = "Interface Tablette & Bureau multi-colonnes",
        ),
        items = listOf(
            SharedLocalizedText(
                en = "Added a Signal-inspired multi-pane layout on wide screens (840dp+): left Messages/Calls rail, middle conversation or call list, main conversation pane, and side contact/group inspector panel on 1100dp+ displays.",
                fr = "Ajout d’un affichage multi-colonnes inspiré de Signal sur grands écrans (840dp+) : barre Messages/Appels à gauche, liste des discussions ou appels, fil principal et panneau latéral Contact/Groupe sur écrans 1100dp+.",
            ),
            SharedLocalizedText(
                en = "Integrated active and incoming voice calls directly into the detail pane with a live return-to-call banner when switching back to chats.",
                fr = "Intégration des appels vocaux actifs et entrants dans le panneau principal avec bandeau d’appel en cours pour revenir à l’appel à tout moment.",
            ),
        ),
    ),
) + legacyOlderSharedChangelogReleases
