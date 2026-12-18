package fr.sakemaer.relais.shared.core

object SharedChangelog {

    val releases: List<SharedChangelogEntry> = listOf(
        SharedChangelogEntry(
            version = "0.5.1",
            date = "2026-12-18",
            title = SharedLocalizedText(
                en = "Call Button Alignment & Self-Healing Video Recovery",
                fr = "Alignement des boutons d'appel et reprise vidéo automatique",
            ),
            sections = listOf(
                SharedChangelogSection(
                    category = SharedChangelogCategory.CALLS,
                    heading = SharedLocalizedText(en = "Calls & Video", fr = "Appels & Visio"),
                    items = listOf(
                        SharedLocalizedText(
                            en = "Uniform call button spacing on Android: aligned in-call and incoming-call action buttons into equal-width centered columns across French and English labels.",
                            fr = "Espacement uniforme des boutons d'appel sur Android : alignement des boutons en appel et à la réception sur des colonnes égales et centrées en français comme en anglais.",
                        ),
                        SharedLocalizedText(
                            en = "Self-healing video calls: fixed video freezes when calling with video and answering audio-only, eliminated keyframe queue deadlocks on 500-byte links, added automatic video recovery out of temporary audio fallback, and added Android camera/decoder stall watchdogs with software-decoder fallback.",
                            fr = "Visio auto-réparatrice : correction du gel vidéo lorsque l'appelant lance la visio et que l'appelé décroche en audio seul, suppression des blocages de file sur les images clés, reprise automatique après un repli audio temporaire et ajout de garde-fous caméra/décodeur avec repli logiciel sur Android.",
                        ),
                    ),
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.5.0",
            date = "2026-12-18",
            title = SharedLocalizedText(
                en = "Encrypted Video Calls, Call Experience & Faster Conversations",
                fr = "Appels vidéo chiffrés, confort d'appel et discussions plus rapides",
            ),
            sections = listOf(
                SharedChangelogSection(
                    category = SharedChangelogCategory.CALLS,
                    heading = SharedLocalizedText(en = "Calls & Video", fr = "Appels & Visio"),
                    items = listOf(
                        SharedLocalizedText(
                            en = "Encrypted 1-to-1 video calls on Android and Desktop (H.264 / VP8) with strict audio priority, camera or webcam switching, PiP preview, and adaptive quality up to 720p on Wi-Fi or fast links (with automatic audio fallback under congestion and LoRa/BLE guard).",
                            fr = "Appels vidéo chiffrés 1-à-1 sur Android et Bureau (H.264 / VP8) avec priorité stricte à l'audio, choix caméra/webcam, aperçu PiP et qualité adaptative jusqu'en 720p sur Wi-Fi ou lien rapide (avec repli audio automatique et blocage LoRa/BLE).",
                        ),
                        SharedLocalizedText(
                            en = "Complete call controls: 3-way incoming answer (Decline / Audio / Video), live mid-call camera toggle, automatic speakerphone routing, and acoustic echo suppression across Android and Desktop.",
                            fr = "Contrôles d'appel complets : réponse à 3 choix (Refuser / Audio / Vidéo), activation caméra en direct, passage automatique en haut-parleur et atténuation d'écho sur Android et Bureau.",
                        ),
                        SharedLocalizedText(
                            en = "Seamless in-call navigation: persistent Android call notification with live timer and hangup, Back button on the call screen to return to your chat without hanging up, active-call banner inside the conversation, and disabled call buttons while a call is already active.",
                            fr = "Navigation fluide en appel : notification Android persistante avec chrono et raccrochage, bouton Retour sur l'écran d'appel pour revenir au fil sans raccrocher, bandeau d'appel en cours dans la conversation et boutons appel/visio désactivés si un appel est déjà actif.",
                        ),
                        SharedLocalizedText(
                            en = "Smoother Android-to-Android video: fixed mobile camera rotation and aspect ratios, and hardened H.264 transport and decoding to eliminate remote image freezes.",
                            fr = "Visio Android-à-Android fiabilisée : rotation caméra et ratios corrigés, et transport/décodage H.264 renforcés pour éviter tout gel d'image.",
                        ),
                    ),
                ),
                SharedChangelogSection(
                    category = SharedChangelogCategory.CONVERSATIONS,
                    heading = SharedLocalizedText(en = "Conversations", fr = "Conversations"),
                    items = listOf(
                        SharedLocalizedText(
                            en = "Inline call history: voice and video calls (incoming, outgoing, missed, time, and duration) appear chronologically between messages in 1-to-1 chats, with video badges in Call History.",
                            fr = "Appels dans le fil : les appels vocaux et vidéo (heure, direction et durée) s'affichent chronologiquement entre les messages dans les discussions 1-à-1, avec badge vidéo dans l'onglet Appels.",
                        ),
                        SharedLocalizedText(
                            en = "Day separators & floating date pill: messages are grouped by day (Today, Yesterday, weekday name over the last 7 days, then date) with an auto-hiding date pill at the top while scrolling past days.",
                            fr = "Séparateurs de jours & pastille de date : les messages sont séparés par jour (Aujourd'hui, Hier, nom du jour sur les 7 derniers jours, puis date) avec une pastille flottante qui apparaît en haut au défilement et s'efface ensuite.",
                        ),
                        SharedLocalizedText(
                            en = "Faster conversation opening: chats load nearly instantaneously thanks to optimized hardware-backed local encryption, progressive loading, and batched database queries.",
                            fr = "Ouverture des discussions accélérée : chargement quasi instantané grâce au chiffrement matériel optimisé, à l'affichage progressif et aux requêtes groupées.",
                        ),
                    ),
                ),
                SharedChangelogSection(
                    category = SharedChangelogCategory.CONTACTS,
                    heading = SharedLocalizedText(en = "Contacts", fr = "Contacts"),
                    items = listOf(
                        SharedLocalizedText(
                            en = "Cleaner Contact Details: removed the redundant Call button from Contact Details on Android and Desktop (calls start directly from conversations or the Calls tab).",
                            fr = "Fiche contact épurée : suppression du bouton d'appel redondant sur la fiche contact Android et Bureau (lancement direct depuis la conversation ou l'onglet Appels).",
                        ),
                    ),
                ),
                SharedChangelogSection(
                    category = SharedChangelogCategory.GENERAL,
                    heading = SharedLocalizedText(en = "Misc", fr = "Divers"),
                    items = listOf(
                        SharedLocalizedText(
                            en = "Portrait-only mode on Android: locked the Android app to portrait orientation to prevent accidental landscape flips.",
                            fr = "Mode portrait sur Android : verrouillage de l'application Android en mode portrait pour éviter les bascules involontaires en paysage.",
                        ),
                        SharedLocalizedText(
                            en = "Grouped What's New screen: organized changelog entries into clear app sections so changes are easier to read at a glance.",
                            fr = "Nouveautés structurées : regroupement des évolutions par zone de l'application pour une lecture plus claire.",
                        ),
                    ),
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.4.17",
            date = "2026-12-16",
            title = SharedLocalizedText(
                en = "Offline Relay Startup, Path Retry & Relay Lookup Reliability",
                fr = "Fiabilité des relais hors-ligne au démarrage et en sélection manuelle",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Fixed Desktop startup race by subscribing announce and inbound message collectors before opening interfaces, ignored idle LAN-only interfaces without peers, and serialized manual/reconnect propagation syncs via mutex.",
                    fr = "Correction d'une condition de course au démarrage sur Bureau (collecteurs d'annonces et messages lancés avant les interfaces), filtrage des interfaces LAN sans pair découvert et sérialisation par mutex des synchronisations manuelles et à la reconnexion.",
                ),
                SharedLocalizedText(
                    en = "Fixed cold-start PropagationSyncClient link establishment to request a fresh Reticulum path and retry when no cached route exists yet, plus dedicated SQL relay lookup without top-200 announce truncation and strict Manual-mode backup isolation across Android and Desktop.",
                    fr = "Correction de l'établissement de lien à froid dans PropagationSyncClient (demande de route Reticulum et nouvel essai même sans chemin en cache), requête SQL dédiée aux relais hors-ligne sans troncature des 200 annonces et suppression des dépôts de secours non demandés en mode Manuel sur Android et Bureau.",
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.4.16",
            date = "2026-12-16",
            title = SharedLocalizedText(
                en = "Staged Attachment Captions & Pre-Send Image Preview",
                fr = "Légendes sur les pièces jointes et aperçu avant envoi",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Added an attachment staging bar with optional text captions for photos, videos, and files on Android and Desktop via standard LXMF messages (voice notes keep instant send).",
                    fr = "Ajout d’un bandeau de pré-envoi avec légende texte optionnelle pour les photos, vidéos et fichiers sur Android et Bureau via des messages LXMF standard (les notes vocales restent en envoi direct).",
                ),
                SharedLocalizedText(
                    en = "Added a top-right remove cross (×) directly on staged attachments while preserving any typed draft text, plus tap/click full-screen preview for staged photos and preserved reply quotes on send.",
                    fr = "Ajout d’une croix de suppression (×) en haut à droite de la pièce jointe sans perdre le texte saisi, d’un aperçu plein écran des photos avant envoi et de la conservation du message cité lors de l’envoi.",
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.4.15",
            date = "2026-12-16",
            title = SharedLocalizedText(
                en = "Precomputed Video Thumbnails & Glitch-Free Frame-0 Aspect Ratios",
                fr = "Miniatures vidéo précalculées et ratios exacts dès la 1re frame",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Precomputed lightweight encrypted video thumbnails (<= 480px JPEG sidecars) and visual media dimensions at reception, send, forward, and one-time background backfill across Android and Desktop.",
                    fr = "Précalcul de miniatures vidéo légères et chiffrées (sidecar JPEG <= 480 px) ainsi que des dimensions d’affichage à la réception, à l’envoi, au transfert et lors d’un backfill en arrière-plan sur Android et Bureau.",
                ),
                SharedLocalizedText(
                    en = "Rendered conversation video and image bubbles at their exact final aspect ratio from the very first frame on Android and Desktop, eliminating layout/scroll jumps and avoiding full video decryption or ffmpeg spawning on scroll.",
                    fr = "Affichage des bulles vidéo et photo dans la conversation directement au bon ratio dès le premier affichage sur Android et Bureau, supprimant le saut de mise en page et évitant de déchiffrer la vidéo ou de lancer ffmpeg au défilement.",
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.4.14",
            date = "2026-12-16",
            title = SharedLocalizedText(
                en = "Shared Contact Details UI & Copiable Contact Address",
                fr = "Fiche contact unifiée et adresse LXMF copiable",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Displayed the contact's full copiable LXMF address directly under the published name (or under the display name when no custom alias is set) in Contact Details, and removed the redundant Verify security code row.",
                    fr = "Affichage de l’adresse LXMF complète et copiable directement sous le nom publié (ou sous le nom du contact sans alias personnalisé) dans Détails du contact, avec suppression de l’option redondante Vérifier la sécurité.",
                ),
                SharedLocalizedText(
                    en = "Unified Contact Details into a shared Compose Multiplatform screen in :relais-shared so Android and Desktop share the exact same layout, quick-action buttons, published name subtitle, custom alias reset, shared media count, bidirectional contact introductions, and delete confirmation dialog.",
                    fr = "Unification de la fiche contact dans un écran partagé Compose Multiplatform (:relais-shared) afin qu’Android et Bureau partagent exactement la même interface, les raccourcis d’action, le sous-titre Nom publié, la réinitialisation de l’alias, le compteur de médias partagés, les présentations bidirectionnelles et la confirmation de suppression.",
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.4.13",
            date = "2026-12-16",
            title = SharedLocalizedText(
                en = "Instant Link MTU/RTT Probing for First-Transfer 4K & Responder Metrics",
                fr = "Sonde MTU/RTT immédiate dès le 1er média et métriques côté destinataire",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Added standard Reticulum link probing on conversation or Contact Details open and bounded pre-send checks before photos, videos, and files so Auto mode measures MTU and RTT before the very first media transfer instead of waiting for a prior link.",
                    fr = "Ajout d’une sonde Reticulum standard à l’ouverture d’une conversation ou de la fiche contact et juste avant l’envoi de photos, vidéos ou fichiers afin que le mode Auto mesure MTU et RTT dès le tout premier média.",
                ),
                SharedLocalizedText(
                    en = "Recorded inbound link MTU and RTT metrics on the responder side during incoming RnsLink handshakes and direct LXMF/resource deliveries across Android and Desktop.",
                    fr = "Enregistrement des métriques MTU/RTT côté destinataire lors des liens entrants et réceptions LXMF/ressources directes sur Android et Bureau.",
                ),
                SharedLocalizedText(
                    en = "Simplified the Active Media Quality card in Contact Details on Android and Desktop to show the resolved quality tier cleanly with a ? details dialog for route, MTU/RTT metrics, and LoRa limits.",
                    fr = "Simplification de la carte Qualité média active dans Détails du contact sur Android et Bureau avec le palier actif et un bouton ? ouvrant une fenêtre de détails (route, MTU/RTT et limites LoRa).",
                ),
            ),
        ),
        SharedChangelogEntry(
            version = "0.4.12",
            date = "2026-12-16",
            title = SharedLocalizedText(
                en = "Desktop TCP/IFAC Server Editing & Live Interface Diagnostics",
                fr = "Édition des serveurs TCP/IFAC et statut en direct sur Bureau",
            ),
            items = listOf(
                SharedLocalizedText(
                    en = "Added TCP server editing and Community TCP presets to the Desktop Interfaces & Servers screen, preserving enabled/disabled state, passphrase masking, and passphrase-only IFAC badges.",
                    fr = "Ajout de la modification des serveurs TCP et des pré-configurations communautaires dans Interfaces & serveurs sur Bureau, en conservant l’état activé/désactivé, le masquage du mot de passe IFAC et le badge IFAC.",
                ),
                SharedLocalizedText(
                    en = "Surfaced clear Online / Connecting / Offline labels with live connection errors and IFAC mismatch warnings across Android and Desktop, plus non-disruptive Desktop interface reloads.",
                    fr = "Affichage clair des statuts En ligne / Connexion / Hors ligne avec erreurs réseau et alertes de clé IFAC invalide sur Android et Bureau, ainsi que rechargement incrémental des interfaces Bureau.",
                ),
            ),
        ),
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
    ) + legacySharedChangelogReleases

    val latestVersion: String
        get() = releases.first().version
}
