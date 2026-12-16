package fr.sakemaer.relais.shared.core

import java.util.Locale

data class SharedLocalizedText(
    val en: String,
    val fr: String,
) {
    fun resolve(languageTag: String? = Locale.getDefault().language): String =
        if (languageTag?.trim()?.lowercase(Locale.ROOT)?.startsWith("fr") == true) fr else en
}

data class SharedChangelogEntry(
    val version: String,
    val date: String,
    val title: SharedLocalizedText,
    val items: List<SharedLocalizedText>,
)

object SharedChangelog {

    val releases: List<SharedChangelogEntry> = listOf(
        SharedChangelogEntry(
            version = "0.4.11",
            date = "2026-12-16",
            title = SharedLocalizedText(
                en = "Message Requests Inbox Routing & Non-Contact Text-Only Policy",
                fr = "Demandes de messages par défaut & inconnus en texte seul",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Restored Message Requests under default privacy settings (non-contacts land quietly in Message Requests in strict text-only mode); enabling unknown messages routes those text-only threads directly into the main inbox with notifications.",
                    fr = "Rétablissement des demandes de messages par défaut (les non-contacts arrivent silencieusement dans Demandes de messages en texte seul) ; l’activation des messages d’inconnus les dirige normalement vers la boîte de réception principale avec notifications.",
                ),
                SharedLocalizedText(
                    en = "Added an Add to Contacts action directly on non-trusted peer profiles across Android and Desktop.",
                    fr = "Ajout d’une action Ajouter aux contacts directement depuis le profil d’un pair non approuvé sur Android et Bureau.",
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.4.10",
            date = "2026-12-16",
            title = SharedLocalizedText(
                en = "End-to-End 1 GiB Disk Streaming & Strict Text-Only Unknown Senders",
                fr = "Streaming disque bout-en-bout jusqu’à 1 Gio & inconnus strictement texte",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Replaced full-payload heap buffering with end-to-end disk streaming across LXMF packing/unpacking, 2-pass constant-RAM Ed25519 signing/verification, multi-segment split RNS resources, encrypted vault I/O, and free-space guards — raising maximum 4K video and file attachment sizes to 1 GiB without out-of-memory errors.",
                    fr = "Remplacement du chargement complet en RAM par du streaming disque bout-en-bout (codage/décodage LXMF, signature/vérification Ed25519 à mémoire constante, ressources RNS multi-segments, coffre chiffré et garde-fou espace libre), portant la limite vidéo 4K et fichier à 1 Gio.",
                ),
                SharedLocalizedText(
                    en = "Enforced strict text-only policy for unknown senders: incoming images, audio, videos, and files from non-contacts are never accepted, untrusted split transfers are cancelled immediately after segment 1, and media-only messages without text are dropped without creating empty message requests.",
                    fr = "Politique strictement texte pour les expéditeurs inconnus : aucun média ou fichier d’un non-contact n’est accepté, les transferts multi-segments non approuvés sont annulés dès le segment 1 et les envois sans texte sont ignorés sans créer de demande vide.",
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.4.9",
            date = "2026-12-16",
            title = SharedLocalizedText(
                en = "Media Quality Settings, Automatic LoRa Fallback & Guardrails",
                fr = "Réglage qualité média, repli LoRa automatique & garde-fous",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Added adaptive Media quality settings (Auto, High quality / Original, Compact 720p, and Low bandwidth / LoRa) across Android and Desktop: Auto reaches 4K/4096 px over local LAN (1–2 hops) and fast TCP links (1–2 hops, MTU > 500, RTT <= 500 ms), adapts per recipient in groups, transcodes video with ffmpeg on Desktop when available, and displays active link quality diagnostics in Contact Details.",
                    fr = "Ajout du réglage adaptatif Qualité des médias (Automatique, Haute qualité / Original, Compact 720p et Bas débit / LoRa) sur Android et Bureau : le mode Automatique atteint la 4K/4096 px en Wi-Fi local (1–2 sauts) et lien TCP rapide (MTU > 500, RTT <= 500 ms), s’adapte par destinataire en groupe, utilise ffmpeg sur Bureau si disponible et affiche le diagnostic temps réel dans Détails du contact.",
                ),
                SharedLocalizedText(
                    en = "Added bidirectional LoRa guardrails preventing incompatible High quality / LoRa combinations with clickable ? explanations and Switch to Auto, disabled video uploads, compressed photos (640 px), and capped files at 64 KiB on LoRa routes or slow-link heuristics while queuing deferred group media for LoRa members.",
                    fr = "Ajout de garde-fous bidirectionnels empêchant d’activer ensemble Haute qualité et LoRa avec bouton ? et passage en Automatique, désactivation vidéo, photos 640 px et fichiers max 64 Kio sous contrainte LoRa avec mise en attente des médias différés pour les membres LoRa en groupe.",
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.4.8",
            date = "2026-12-16",
            title = SharedLocalizedText(
                en = "Receive-Only Telemetry & Instant Conversation Header Names",
                fr = "Télémétrie en réception seule & noms d’en-tête immédiats",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Removed all active telemetry request actions and automatic telemetry polling from Android and Desktop so peer telemetry stays strictly passive receive-only.",
                    fr = "Suppression de toute action manuelle ou automatique de requête de télémétrie sur Android et Bureau afin que la télémétrie reste strictement passive en réception seule.",
                ),
                SharedLocalizedText(
                    en = "Fixed the brief hex address flash in conversation headers when opening chats on launch across Android and Desktop by resolving contact/group titles immediately via ConversationHeaderTitlePolicy.",
                    fr = "Correction du flash d’adresse hexadécimale dans l’en-tête lors de l’ouverture d’une conversation au lancement sur Android et Bureau grâce à ConversationHeaderTitlePolicy.",
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.4.7",
            date = "2026-12-15",
            title = SharedLocalizedText(
                en = "Desktop In-App Video Player, Call Link & Large Offline Sync Fixes",
                fr = "Lecteur vidéo Bureau intégré, correction audio d’appel & gros médias hors-ligne",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Deduplicated simultaneous LAN and TCP LINKREQUEST handshakes by linkId so duplicate paths never overwrite the active encrypted session, restoring Desktop inbound call audio and automatic Phone-to-Desktop Walkie-Talkie mode synchronization (plus gdbus notification fallback on Linux).",
                    fr = "Déduplication par linkId des poignées de main LINKREQUEST simultanées sur LAN et TCP pour éviter l’écrasement de la session chiffrée active, restaurant l’audio entrant des appels sur Bureau et la synchronisation automatique du mode Talkie-Walkie depuis le téléphone (avec secours gdbus sous Linux).",
                ),
                SharedLocalizedText(
                    en = "Fixed retrieval of large offline videos (40+ MB) from LXMF 1.3.2 Propagation Nodes by persisting relay transfer limits across cold restarts, sizing /get batch limits accurately, hardening multi-segment resource assembly, and sharing OutboundDeliveryPolicy on Desktop.",
                    fr = "Correction de la récupération des vidéos volumineuses hors-ligne (40+ Mo) depuis les nœuds de propagation LXMF 1.3.2 : persistance de la limite du relais après redémarrage, calcul exact de la limite /get par lot, assemblage multi-segments durci et partage d’OutboundDeliveryPolicy sur Bureau.",
                ),
                SharedLocalizedText(
                    en = "Added a full-screen in-app Desktop video player with audio sync, seek bar, and Download button inside the player (removing the Download overlay from chat video thumbnails), plus clickable URLs and a full-screen Desktop image lightbox.",
                    fr = "Ajout d’un lecteur vidéo plein écran intégré sur Bureau avec audio synchronisé, barre de progression et bouton Télécharger dans le lecteur (suppression du bouton sur les vignettes vidéo du chat), liens cliquables et visionneuse photo plein écran sur Bureau.",
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.4.6",
            date = "2026-12-15",
            title = SharedLocalizedText(
                en = "Multi-Target Message & Media Forwarding",
                fr = "Transfert multi-destinataires de messages et médias",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Added multi-target message forwarding across Android and Desktop for text, photos, videos, voice notes, audio files, static locations, and contact cards (to Note to Self, trusted contacts, and joined groups), cloning encrypted attachments cleanly in the vault, stripping original replies and reactions, and routing over standard LXMF fields.",
                    fr = "Ajout du transfert multi-destinataires sur Android et Bureau pour les messages texte, photos, vidéos, notes vocales, fichiers, positions fixes et fiches contact (vers Notes personnelles, contacts de confiance et groupes rejoints), avec clonage chiffré indépendant des pièces jointes, retrait des citations/réactions et compatibilité stricte LXMF.",
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.4.5",
            date = "2026-12-15",
            title = SharedLocalizedText(
                en = "Accurate Desktop Notifications & Propagation Deduplication",
                fr = "Notifications Bureau fiables & déduplication de propagation",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Eliminated duplicate, phantom, and multi-day-old Desktop message notifications by checking inbound storage, reaction targets, and group state atomically before emitting alerts, capping Desktop popups to messages within the last 15 minutes, preserving read_at_ms across duplicate inserts, and gating read-marking and popups strictly on Desktop window focus.",
                    fr = "Suppression des notifications Bureau en double, fantômes ou vieilles de plusieurs jours : vérification atomique du stockage et des cibles de réactions avant alerte, plafonnement des popups Bureau aux messages de moins de 15 minutes, préservation du statut lu lors des doublons et contrôle strict par le focus de fenêtre.",
                ),
                SharedLocalizedText(
                    en = "Added persistent known_transient_ids deduplication on Desktop and MDU-safe batched LXMF /get propagation acknowledgment and purge so relayed messages are acknowledged once and not re-fetched or re-notified.",
                    fr = "Ajout de la déduplication persistante known_transient_ids sur Bureau et d’un acquittement/purge LXMF /get par lots compatibles MDU pour éviter de re-télécharger ou re-notifier les messages propagés.",
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.4.4",
            date = "2026-12-15",
            title = SharedLocalizedText(
                en = "Crystal-Clear Desktop Call Audio, Call Ringing & Preserved Drafts",
                fr = "Audio d’appel Bureau clair, sonnerie entrante & conservation du brouillon",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Fixed garbled and choppy Desktop voice call audio by decoding complete RFC 6716 Opus packets (preserving TOC headers for 20 ms and 60 ms multi-frame packets), decoupling speaker playback onto a dedicated buffered queue, repacking outbound 60 ms LXST frames, applying live profile switches, and serializing outbound audio transmission.",
                    fr = "Correction du son haché et incompréhensible lors des appels vocaux sur Bureau : décodage direct des paquets Opus RFC 6716 complets (avec en-tête TOC pour 20 ms et 60 ms), file de lecture audio dédiée non bloquante, regroupement sortant 60 ms LXST, prise en compte des changements de profil en direct et envoi ordonné.",
                ),
                SharedLocalizedText(
                    en = "Added an incoming voice call ringtone, critical OS notification, and window attention request on Desktop, and preserved in-progress message drafts and reply targets across call screens on Desktop and Tablet.",
                    fr = "Ajout d’une sonnerie d’appel entrant, d’une notification système prioritaire et d’une demande d’attention fenêtre sur Bureau, et conservation du texte saisi et de la réponse en cours lorsqu’un appel s’affiche sur Bureau et Tablette.",
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.4.3",
            date = "2026-12-15",
            title = SharedLocalizedText(
                en = "Reliable Video Playback & Aspect-Ratio Thumbnails",
                fr = "Lecture vidéo fiable & vignettes au bon ratio",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Fixed Android black-screen video playback by rendering Media3 PlayerView with TextureView inside the Compose dialog, adding loading/error states, lifecycle pause/resume, and an external player fallback.",
                    fr = "Correction de l’écran noir lors de la lecture vidéo sur Android grâce à l’utilisation de TextureView dans PlayerView, avec indicateur de chargement, gestion d’erreurs, cycle de vie et ouverture externe de secours.",
                ),
                SharedLocalizedText(
                    en = "Fixed Desktop video opening (off-EDT streaming decryption into a private export cache, sanitized filenames with fallback extensions, Linux xdg-open priority, and clickable videos in Shared Media) and preserved original aspect ratios on image and video thumbnails across Android and Desktop.",
                    fr = "Correction de l’ouverture des vidéos sur Bureau (déchiffrement en streaming hors thread UI dans un cache privé, noms assainis avec extension de secours, priorité xdg-open sous Linux et lecture depuis Médias partagés) et conservation du ratio d’origine des vignettes image et vidéo sur Android et Bureau.",
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.4.2",
            date = "2026-12-15",
            title = SharedLocalizedText(
                en = "Desktop Reaction Alignment & Reliable Chat Auto-Scroll",
                fr = "Alignement des réactions Bureau & défilement automatique fiable",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Aligned Desktop reaction pills directly onto the bottom corner of message bubbles just like Android by removing Material 3's hidden 48 dp touch-box expansion.",
                    fr = "Alignement exact des pastilles de réaction sur Bureau sur le coin inférieur des bulles comme sur Android en supprimant l’agrandissement caché de 48 dp de Material 3.",
                ),
                SharedLocalizedText(
                    en = "Fixed chat auto-scroll across Android and Desktop so typing indicators scroll smoothly into view when pinned at the bottom (including in empty Desktop threads, with automatic TTL expiry) without ever resetting your scroll position while reading earlier messages.",
                    fr = "Correction du défilement automatique sur Android et Bureau : l’indicateur de frappe reste visible tout en bas (y compris dans un fil Bureau vide avec expiration automatique) sans jamais réinitialiser votre position lorsque vous lisez l’historique.",
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.4.1",
            date = "2026-12-14",
            title = SharedLocalizedText(
                en = "macOS Microphone Permission & In-App License Notice",
                fr = "Permission microphone macOS & notice de licence",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Added NSMicrophoneUsageDescription to the macOS desktop app bundle so macOS allows microphone access for encrypted voice notes and LXST voice calls.",
                    fr = "Ajout de NSMicrophoneUsageDescription au paquet macOS afin que macOS autorise l'accès au microphone pour les notes vocales chiffrées et les appels vocaux LXST.",
                ),
                SharedLocalizedText(
                    en = "Refined the LXST (0.6.2) telephony wire-interoperability notice displayed in Settings -> Open-source licenses.",
                    fr = "Précision de la mention d'interopérabilité filaire LXST (0.6.2) affichée dans Paramètres -> Licences open source.",
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.4.0",
            date = "2026-12-14",
            title = SharedLocalizedText(
                en = "RNS 1.6.2, LXMF 1.3.2 & LXST 0.6.2 Conformance and Routing Fixes",
                fr = "Conformité RNS 1.6.2, LXMF 1.3.2 & LXST 0.6.2 et correctifs de routage",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Breaking field alignment: moved Relais extension LXMF fields (read receipts, contact cards, capabilities, explicit location pins, reaction removals, typing indicators) from legacy 0x41..0x46 into 0x5201..0x5206 so official LXMF 1.3.2 FIELD_COMMENT (0x41) and FIELD_CONTINUATION (0x42) no longer collide. Both peers should upgrade to 0.4.0+ for receipts, reactions, typing, contact cards, and location pins.",
                    fr = "Migration de rupture des champs LXMF : déplacement des extensions Relais (accusés de lecture, fiches contact, capacités, épingles de position, retraits de réaction, saisie) de 0x41..0x46 vers 0x5201..0x5206 afin de libérer les champs officiels LXMF 1.3.2 FIELD_COMMENT (0x41) et FIELD_CONTINUATION (0x42). Les deux pairs doivent être en 0.4.0+ pour ces fonctions.",
                ),
                SharedLocalizedText(
                    en = "Fixed multi-hop RNS 1.6.2 routing and file transfers: preserved relay nextHop when HEADER_1 LRPROOF arrives without transportId, switched Resource advertisement retries to 4 rounds before failure, answered incoming PATH_REQUEST packets with CONTEXT_PATH_RESPONSE across delivery, propagation, and lxst.telephony destinations, pruned routes tied to disabled or detached interfaces, and increased TCP outbound channel buffering.",
                    fr = "Correction du routage multi-sauts RNS 1.6.2 et des transferts de fichiers : préservation du nextHop relais lors de la réception d'un LRPROOF HEADER_1, réémission de l'annonce Resource jusqu'à 4 fois, réponses CONTEXT_PATH_RESPONSE sur PATH_REQUEST pour LXMF et lxst.telephony, purge des routes d'interfaces désactivées et augmentation du buffer TCP sortant.",
                ),
                SharedLocalizedText(
                    en = "Aligned LXMF 1.3.2 fractional stamp costs, Propagation Node announce metadata validation, and LXST 0.6.2 streaming profiles (0x90/0xA0) verified against upstream Python rns==1.6.2, lxmf==1.3.2, and lxst==0.6.2.",
                    fr = "Alignement des coûts de timbre fractionnaires LXMF 1.3.2, validation des annonces de nœud de propagation et profils LXST 0.6.2 (0x90/0xA0) validés face à Python rns==1.6.2, lxmf==1.3.2 et lxst==0.6.2.",
                ),
                SharedLocalizedText(
                    en = "Added an inline cancel cross (×) button on active and queued file/media uploads across Android and Desktop, immediately cancelling RNS Resource transfers via CONTEXT_RESOURCE_ICL (0x06) and closing stalled links, plus a Retry action in the message options menu for failed sends.",
                    fr = "Ajout d'un bouton croix (×) sur les envois de fichiers/médias actifs ou en attente sur Android et Bureau afin d'annuler immédiatement le transfert RNS Resource via CONTEXT_RESOURCE_ICL (0x06) et libérer le lien, ainsi qu'une option Réessayer dans le menu du message en cas d'échec d'envoi.",
                ),
                SharedLocalizedText(
                    en = "Updated licensing and notices under the Reticulum License (LICENSE and NOTICE), split open-source protocol attribution cleanly, and clarified pre-1.0 / unaudited / experimental LoRa status across documentation and website metadata.",
                    fr = "Mise à jour de la licence sous Reticulum License (LICENSE et NOTICE), séparation claire des attributions protocolaires open-source et précision du statut pré-1.0 / non audité / LoRa expérimental dans les notices et la documentation.",
                ),
                SharedLocalizedText(
                    en = "Started backward-compatible local vault migration from BLKVAULT1 to RELVAULT1: new attachments and .relaisbackup exports write RELVAULT1 headers while legacy BLKVAULT1 files and backups remain readable and upgrade atomically in-place.",
                    fr = "Début de la migration rétrocompatible du coffre local de BLKVAULT1 vers RELVAULT1 : les nouvelles pièces jointes et sauvegardes .relaisbackup utilisent l'en-tête RELVAULT1 tout en gardant la lecture transparente et la migration automatique des anciens fichiers BLKVAULT1.",
                ),
                SharedLocalizedText(
                    en = "Accelerated IFAC and Reticulum transfers: added runtime-verified native JCA/Conscrypt Ed25519 signing/verification with cached expanded keys and enabled RNS 1.6.2 Link MTU Discovery (16 KB over TCP, 1,196 B over Wi-Fi LAN with interface clamping), speeding up multi-megabyte transfers over IFAC relays while staying 100% RNS 1.6.2 compliant.",
                    fr = "Accélération des transferts IFAC et Reticulum : ajout de l'accélération native JCA/Conscrypt pour Ed25519 (vérifiée RFC 8032) avec mise en cache des clés et activation du Link MTU Discovery RNS 1.6.2 (16 Ko sur TCP, 1 196 o sur Wi-Fi LAN avec plafonnement par interface), accélérant fortement les envois de gros fichiers sur relais IFAC tout en restant 100 % conforme RNS 1.6.2.",
                ),
            ),
        ),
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
    ) + legacySharedChangelogReleases

    val latestVersion: String
        get() = releases.first().version
}
