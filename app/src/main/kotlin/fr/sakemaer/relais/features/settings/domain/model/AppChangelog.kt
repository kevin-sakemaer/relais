package fr.sakemaer.relais.features.settings.domain.model

data class LocalizedText(
    val en: String,
    val fr: String,
) {
    fun resolve(languageTag: String?): String =
        if (languageTag?.trim()?.lowercase()?.startsWith("fr") == true) fr else en
}

data class ChangelogRelease(
    val version: String,
    val date: String,
    val title: LocalizedText,
    val items: List<LocalizedText>,
)

object AppChangelog {

    val releases: List<ChangelogRelease> = listOf(
        ChangelogRelease(
            version = "0.3.1",
            date = "2026-12-13",
            title = LocalizedText(
                en = "Desktop Hover Polish & Pointing Cursors",
                fr = "Survols Bureau soignés & curseurs interactifs",
            ),
            items = listOf(
                LocalizedText(
                    en = "Refined Desktop hover shapes across conversation headers, bubbles, reaction emojis, filter chips, and action rows, added right-click message context menus, and applied native pointing-hand cursors everywhere.",
                    fr = "Affinage des effets de survol Bureau (en-tête arrondi, bulles, émojis circulaires, puces de filtre, listes d’actions), menu contextuel au clic droit sur les messages et curseur main sur tous les contrôles.",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.3.0",
            date = "2026-12-13",
            title = LocalizedText(
                en = "Desktop App (Linux, macOS & Windows) + Shared Core",
                fr = "Application Bureau (Linux, macOS & Windows) + Cœur partagé",
            ),
            items = listOf(
                LocalizedText(
                    en = "Launched the native Compose Multiplatform Desktop client with identical Signal-style 3/4-pane UI, encrypted SQLite storage, Reticulum LAN/TCP+IFAC networking, LXST Opus voice calls, telemetry map, and Linux/macOS/Windows packaging.",
                    fr = "Lancement du client Bureau natif Compose Multiplatform avec l’interface 3/4 colonnes identique à la tablette, stockage SQLite chiffré, réseau Reticulum LAN/TCP+IFAC, appels vocaux LXST Opus, carte télémétrie et packaging Linux/macOS/Windows.",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.2.32",
            date = "2026-12-13",
            title = LocalizedText(
                en = "Unified Close Button Across Tablet Overlays",
                fr = "Bouton fermer unifié sur Tablette & Bureau",
            ),
            items = listOf(
                LocalizedText(
                    en = "Replaced left back arrows with a consistent far-right close (×) button across New Chat, New Call, New Group, Search, Message Requests, Archived Chats, and Contact/Group panels on Tablet & Desktop.",
                    fr = "Remplacement de la flèche retour par une croix (×) à droite sur Nouvelle discussion, Nouvel appel, Nouveau groupe, Recherche, Demandes de messages, Discussions archivées et fiches Contact/Groupe sur Tablette & Bureau.",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.2.31",
            date = "2026-12-13",
            title = LocalizedText(
                en = "Clean Tab State Reset on Tablet & Desktop",
                fr = "Réinitialisation des onglets sur Tablette & Bureau",
            ),
            items = listOf(
                LocalizedText(
                    en = "Reset active conversation and panel state when switching between Messages and Calls (or returning from Settings/QR), ensuring Calls no longer keeps an open conversation in the right pane.",
                    fr = "Réinitialisation de la conversation et des panneaux ouverts lors du changement entre Messages et Appels (ou au retour depuis Paramètres/QR), évitant qu'une conversation reste affichée à droite dans Appels.",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.2.30",
            date = "2026-12-13",
            title = LocalizedText(
                en = "Full-Workspace QR Scanner & Bounded Camera Preview",
                fr = "Scanner QR pleine largeur & aperçu caméra maîtrisé",
            ),
            items = listOf(
                LocalizedText(
                    en = "Expanded the QR Scanner to use the full workspace beside the left navigation rail on Tablet/Desktop (highlighting the QR rail icon and removing the redundant close button).",
                    fr = "Affichage du Scanner QR sur toute la largeur disponible à côté du rail gauche sur Tablette & Bureau (icône QR mise en surbrillance et suppression du bouton fermer redondant).",
                ),
                LocalizedText(
                    en = "Bounded the QR camera preview size and action controls on wide screens so the viewfinder, hint text, and manual link field fit cleanly without overflowing vertically.",
                    fr = "Limitation de la taille de l'aperçu caméra QR et des champs sur grand écran afin que le viseur, l'aide et le champ de collage restent confortablement visibles sans débordement vertical.",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.2.29",
            date = "2026-12-13",
            title = LocalizedText(
                en = "Full-Workspace Settings on Tablet & Desktop",
                fr = "Paramètres pleine largeur sur Tablette & Bureau",
            ),
            items = listOf(
                LocalizedText(
                    en = "Expanded Settings to use the full workspace beside the left navigation rail (hiding the middle conversation/call list and removing the redundant back arrow on the root Settings page).",
                    fr = "Affichage des Paramètres sur toute la largeur disponible à côté du rail de navigation gauche (masquage de la liste centrale et suppression de la flèche retour redondante).",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.2.28",
            date = "2026-12-13",
            title = LocalizedText(
                en = "Right-Aligned Close Button for Tablet Side Panel",
                fr = "Bouton de fermeture à droite sur le panneau latéral tablette",
            ),
            items = listOf(
                LocalizedText(
                    en = "Replaced the left back arrow with a far-right close (×) button on Contact Details, Group Info, and Shared Media when opened in the Tablet/Desktop side inspector.",
                    fr = "Remplacement de la flèche retour par une croix (×) tout à droite sur les panneaux latéraux Fiche contact, Infos du groupe et Médias partagés sur tablette et bureau.",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.2.27",
            date = "2026-12-13",
            title = LocalizedText(
                en = "Note to Self Immediate Read Status",
                fr = "Statut Lu immédiat dans Note à moi-même",
            ),
            items = listOf(
                LocalizedText(
                    en = "Marked Note to Self messages as Read immediately upon creation (with automatic backfill for existing notes).",
                    fr = "Les messages de Note à moi-même passent désormais immédiatement en statut Lu (avec mise à jour automatique des notes existantes).",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.2.26",
            date = "2026-12-13",
            title = LocalizedText(
                en = "Refined Onboarding Card for Tablet & Desktop",
                fr = "Onboarding centré sur Tablette & Bureau",
            ),
            items = listOf(
                LocalizedText(
                    en = "Centered the welcome and permission onboarding screens inside a 480dp Material 3 card on wide Tablet & Desktop displays instead of stretching across the entire screen.",
                    fr = "Affichage des écrans d’accueil et d’autorisations dans une carte centrée de 480dp sur tablette et bureau au lieu d’occuper toute la largeur de l’écran.",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.2.25",
            date = "2026-12-13",
            title = LocalizedText(
                en = "Tablet & Desktop Multi-Pane Layout",
                fr = "Interface Tablette & Bureau multi-colonnes",
            ),
            items = listOf(
                LocalizedText(
                    en = "Added a Signal-inspired multi-pane layout on wide screens (840dp+): left Messages/Calls rail, middle conversation or call list, main conversation pane, and side contact/group inspector panel on 1100dp+ displays.",
                    fr = "Ajout d’un affichage multi-colonnes inspiré de Signal sur grands écrans (840dp+) : barre Messages/Appels à gauche, liste des discussions ou appels, fil principal et panneau latéral Contact/Groupe sur écrans 1100dp+.",
                ),
                LocalizedText(
                    en = "Integrated active and incoming voice calls directly into the detail pane with a live return-to-call banner when switching back to chats.",
                    fr = "Intégration des appels vocaux actifs et entrants dans le panneau principal avec bandeau d’appel en cours pour revenir à l’appel à tout moment.",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.2.24",
            date = "2026-12-13",
            title = LocalizedText(
                en = "Compact Live Location Header & Group Stop Card",
                fr = "Indicateur de position épuré & arrêt sur les groupes",
            ),
            items = listOf(
                LocalizedText(
                    en = "Replaced the full-width active live-location banner in conversations with the same green location icon next to the contact or group name in the top bar.",
                    fr = "Remplacement du bandeau plein écran de position en direct dans les discussions par l’icône verte à côté du nom du contact ou du groupe dans la barre supérieure.",
                ),
                LocalizedText(
                    en = "Unified live-location stop management inside Contact Details and Group Info.",
                    fr = "Centralisation de la carte d’arrêt du partage en direct dans la fiche contact et les infos du groupe.",
                ),
                LocalizedText(
                    en = "Fixed intermittent blank or slow Contact Details opening (instant initial display while decrypting telemetry in the background, and race-free screen selection during back transitions).",
                    fr = "Correction de l’écran vide ou lent à l’ouverture de la fiche contact (affichage instantané pendant le déchiffrement de la télémétrie et sélection sans conflit lors des transitions retour).",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.2.23",
            date = "2026-12-13",
            title = LocalizedText(
                en = "Predictive Back & Fluid Hero Transitions",
                fr = "Animations fluides, Heroes & retour prédictif",
            ),
            items = listOf(
                LocalizedText(
                    en = "Enabled native Android 15 Predictive Back gestures with live card shrinking over the previous screen, plus Material 3 depth transitions across screens and tabs.",
                    fr = "Activation du retour prédictif Android 15 avec rétrécissement fluide de la page sur l’écran précédent et transitions Material 3 entre les écrans et onglets.",
                ),
                LocalizedText(
                    en = "Added Hero shared-element animations for conversation avatars and titles (list -> chat -> contact/group info) as well as photo thumbnails -> full-screen lightbox.",
                    fr = "Ajout des animations Hero sur les avatars et titres (liste -> discussion -> fiche contact/groupe) ainsi que sur l’ouverture plein écran des photos.",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.2.22",
            date = "2026-12-13",
            title = LocalizedText(
                en = "Unified Contact Telemetry & Non-GPS Sensors",
                fr = "Télémétrie complète et capteurs sans GPS",
            ),
            items = listOf(
                LocalizedText(
                    en = "Accepted non-GPS LXMF telemetry packets (battery-only laptops/servers, CPU, RAM, storage, temperature, humidity, pressure, light, and radio RSSI/SNR).",
                    fr = "Prise en charge de la télémétrie LXMF sans GPS (batterie seule pour ordinateurs/serveurs, CPU, RAM, stockage, température, humidité, pression, luminosité et signal radio RSSI/SNR).",
                ),
                LocalizedText(
                    en = "Replaced the location action on Contact Details with a dedicated Telemetry screen, adding a vertical details menu in the map toolbar when extra sensor telemetry is present.",
                    fr = "Remplacement du bouton position sur la fiche contact par un écran Télémétrie unifié, avec un menu détails vertical sur la carte lorsque d’autres capteurs sont disponibles.",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.2.21",
            date = "2026-12-12",
            title = LocalizedText(
                en = "Reliable Incoming & Missed Call History",
                fr = "Correction de l’historique des appels reçus",
            ),
            items = listOf(
                LocalizedText(
                    en = "Fixed missing incoming, declined, missed, and busy call records when hanging up or resetting call state immediately, and recorded accurate talk duration.",
                    fr = "Correction des appels entrants, refusés, manqués ou occupés qui n’apparaissaient pas dans l’historique lors d’un raccrochage rapide, avec calcul exact de la durée d’appel.",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.2.20",
            date = "2026-12-12",
            title = LocalizedText(
                en = "Automatic Route & Hop Lookup in Conversations",
                fr = "Découverte automatique de route et de sauts",
            ),
            items = listOf(
                LocalizedText(
                    en = "Automatically requests the Reticulum path when opening a 1:1 conversation that has no active route yet, resolving live transport type (Local, Internet, BLE, LoRa) and hop count.",
                    fr = "Interroge automatiquement le réseau Reticulum à l’ouverture d’une conversation 1:1 sans route active pour afficher le type de transport (Local, Internet, BLE, LoRa) et le nombre de sauts.",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.2.19",
            date = "2026-12-12",
            title = LocalizedText(
                en = "Transport-Aware Typing & Voice Recording Indicators",
                fr = "Indicateurs de frappe et d’enregistrement vocal",
            ),
            items = listOf(
                LocalizedText(
                    en = "Added ephemeral typing and voice-recording indicators (animated bubble at the bottom of the chat and live preview in the conversations list), enabled over Wi-Fi LAN and Internet and automatically disabled on LoRa/BLE.",
                    fr = "Ajout des indicateurs éphémères de frappe et d’enregistrement vocal (bulle animée en bas du fil et aperçu en direct dans la liste des conversations), actifs en Wi-Fi local et Internet et désactivés automatiquement sur LoRa/BLE.",
                ),
                LocalizedText(
                    en = "Supported small groups (with count summary when multiple members type simultaneously) and added a Typing Indicators toggle in Settings -> Privacy.",
                    fr = "Prise en charge des petits groupes (avec compteur lorsque plusieurs personnes écrivent ensemble) et ajout d’un interrupteur dans Paramètres -> Confidentialité.",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.2.18",
            date = "2026-12-12",
            title = LocalizedText(
                en = "Distinct Read Receipt Badge",
                fr = "Badge distinct pour les messages lus",
            ),
            items = listOf(
                LocalizedText(
                    en = "Added a filled accent double-check circle badge under read messages and aligned Message Info status with Read state.",
                    fr = "Ajout d’une pastille pleine accentuée avec double coche sous les messages lus et alignement du statut dans Détails du message.",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.2.17",
            date = "2026-12-12",
            title = LocalizedText(
                en = "Reliable Read Receipts Across All Media & Messages",
                fr = "Accusés de lecture fiables sur tous les médias et messages",
            ),
            items = listOf(
                LocalizedText(
                    en = "Eliminated an opening race where messages could be marked read locally before contact read-receipt capability loaded, silently dropping receipts for photos, files, videos, voice notes, and text.",
                    fr = "Suppression d’une condition de course à l’ouverture qui marquait les messages lus localement avant le chargement du contact et faisait perdre les accusés de lecture (images, fichiers, vidéos, notes vocales et texte).",
                ),
                LocalizedText(
                    en = "Added persistent retry queuing and opportunistic-sized read-receipt batches, plus monotonic delivery-state protection for large media transfers.",
                    fr = "Ajout d’une file de réessai persistante et d’envois opportunistes groupés pour les accusés de lecture, ainsi qu’une protection contre l’écrasement d’état sur les gros médias.",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.2.16",
            date = "2026-12-12",
            title = LocalizedText(
                en = "GPS Accuracy Filtering & Outlier Cleanup",
                fr = "Filtrage GPS anti-positions aberrantes",
            ),
            items = listOf(
                LocalizedText(
                    en = "Added accuracy, freshness, and GPS-over-network ranking plus 2-fix spike confirmation so erratic cell/Wi-Fi jumps are no longer broadcast during live location sharing.",
                    fr = "Ajout du filtrage par précision, fraîcheur, priorité GPS et confirmation en 2 points afin d’éviter d’envoyer des sauts aberrants en position en direct.",
                ),
                LocalizedText(
                    en = "Filtered coarse outliers and single-point teleportation spikes out of the 24-hour contact location history map.",
                    fr = "Nettoyage automatique des points imprécis et pics de téléportation dans l’historique de position sur 24h.",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.2.15",
            date = "2026-12-12",
            title = LocalizedText(
                en = "Clean Overlay Transitions (Contact, Group & Media)",
                fr = "Transitions propres (Détails contact, groupe & médias)",
            ),
            items = listOf(
                LocalizedText(
                    en = "Eliminated stale-data flashes when opening or switching between Contact Details, Group Info, and Shared Media screens.",
                    fr = "Suppression du bref flash des données précédentes lors de l’ouverture ou du passage entre Détails du contact, Infos du groupe et Médias partagés.",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.2.14",
            date = "2026-12-12",
            title = LocalizedText(
                en = "Manual Announce Button & Smooth UI Transitions",
                fr = "Bouton d’annonce manuelle & transitions UI fluides",
            ),
            items = listOf(
                LocalizedText(
                    en = "Added a manual announce megaphone button in the Network Announces screen to broadcast your identity on demand.",
                    fr = "Ajout d’un bouton mégaphone dans l’écran Annonces réseau pour diffuser manuellement votre annonce sur le réseau.",
                ),
                LocalizedText(
                    en = "Eliminated the brief flash of the previous conversation when switching threads and stabilized Shared Media row layouts with fixed-size cached thumbnails.",
                    fr = "Suppression du bref flash de l’ancienne conversation lors du changement de fil et stabilisation de la liste Médias partagés grâce à des vignettes de taille fixe mises en cache.",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.2.13",
            date = "2026-12-12",
            title = LocalizedText(
                en = "LXMF 1.3.2 Propagation Stamps, Proof Verification & Routing",
                fr = "Tampons de propagation LXMF 1.3.2, preuves & routage",
            ),
            items = listOf(
                LocalizedText(
                    en = "Upgraded propagation deposits to LXMF 1.3.2 non-expanded 32-byte stamps with fractional cost parsing, multi-segment resource transfers, and real packet proof / rejection verification.",
                    fr = "Mise à niveau des dépôts propagés vers les tampons non étendus LXMF 1.3.2 sur 32 octets avec lecture du coût fractionnaire, transferts multi-segments et vérification réelle de preuve ou de rejet.",
                ),
                LocalizedText(
                    en = "Added automatic path re-discovery before direct link retries, separated TCP reconnect announces from offline network-switch debounces, and paced periodic re-announces to 65 minutes for RNS 1.6.2 compatibility.",
                    fr = "Ajout d’une re-découverte de chemin avant nouvelle tentative de lien direct, séparation de l’annonce à la reconnexion TCP et espacement des ré-annonces périodiques à 65 minutes pour la compatibilité RNS 1.6.2.",
                ),
            ),
        ),
        ChangelogRelease(
            version = "0.2.12",
            date = "2026-12-12",
            title = LocalizedText(
                en = "1080p/64 MB Videos & Python RNS 1 MiB Resource Interop",
                fr = "Vidéos 1080p/64 Mo & interop segments RNS 1 Mio",
            ),
            items = listOf(
                LocalizedText(
                    en = "Aligned RnsResource segment size to canonical 1 MiB (MAX_EFFICIENT_SIZE) for full compatibility with Python Reticulum/lxmd propagation nodes on transfers above 3 MB.",
                    fr = "Alignement de la taille des segments RnsResource sur la norme 1 Mio (MAX_EFFICIENT_SIZE) pour assurer la compatibilité des transferts > 3 Mo avec les nœuds Python Reticulum/lxmd.",
                ),
                LocalizedText(
                    en = "Raised transcoded video limit from 8 MB to 64 MB (1080p up to 30s, 720p up to 2 min, automatic 480p fallback) and dynamically applied propagation node transfer limits during send and offline sync.",
                    fr = "Augmentation du plafond vidéo transcodée de 8 Mo à 64 Mo (1080p jusqu’à 30s, 720p jusqu’à 2 min, secours automatique 480p) et prise en compte dynamique de la limite du nœud de propagation à l’envoi et à la synchro hors-ligne.",
                ),
            ),
        ),
    ) + legacyChangelogReleases

    val latestVersion: String
        get() = releases.first().version
}
