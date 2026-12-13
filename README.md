# Relais (`fr.sakemaer.relais`)

Application Android grand public de messagerie chiffrée, d'appels vocaux et de partage de position sur le réseau **Reticulum (RNS / LXMF / LXST)**.

Conçue selon le principe de *progressive disclosure* : une interface directe et simple pour un usage quotidien, tout en gardant les outils réseau Reticulum complets accessibles dans **Paramètres → Réseau & Avancé**.

---

## 1. Fonctionnalités principales

- **Messagerie LXMF complète** :
  - Messages texte, réponses citées, réactions emoji, fiches de contact (`FIELD_CONTACT_CARD`), accusés de lecture interopérables Relais (`FIELD_READ_RECEIPT`) et fenêtre d'information détaillée (envoi, livraison, lecture).
  - Médias chiffrés localement (`RelaisVault`) : photos, vidéos transcodées, notes vocales **Opus / Concentus**, et fichiers quelconques avec ouverture directe ou enregistrement sur appui long.
  - Groupes LXMF, demandes de messages pour les inconnus (désactivé par défaut), blocage/déblocage, recherche dédiée, archivage/épinglage/sourdine et galerie de médias partagés filtrable par type.
  - Conversation locale chiffrée **Notes à moi-même** (0 trafic réseau, partage Android natif, pièces jointes locales).
- **Position & suivi temps réel** :
  - Partage ponctuel dans le chat (`FIELD_LOCATION_PIN`) et partage continu silencieux (`15 min`, `1 h`, `8 h`, `Illimité`) avec intervalle configurable, niveau de batterie (`SID_BATTERY`) et fonctionnement en arrière-plan / après redémarrage.
  - Carte interactive **MapLibre + OpenFreeMap** dans la fiche contact avec historique des dernières 24 h (ou dernière position connue) et bouton de demande de télémétrie.
- **Appels vocaux LXST** :
  - Appels temps réel **Full-Duplex** et **Push-to-Talk (PTT)** encodés en Opus/Codec2, gestion haut-parleur/Bluetooth, notification d'appel entrant et écran d'appel plein écran (y compris sur écran verrouillé ou hors de l'app via `USE_FULL_SCREEN_INTENT` et `SYSTEM_ALERT_WINDOW`).
- **Confidentialité, sauvegarde & diffusion hors-ligne** :
  - Identité et base SQLite chiffrées localement, noms aléatoires « Adjectif + Animal », renommage local des contacts (tout en conservant le nom annoncé sur le réseau), sauvegarde/restauration chiffrée par phrase secrète (`RELBAK1`), partage direct de l'APK depuis les paramètres et page complète des licences open-source.
- **Réseau & Avancé (Niveau 2)** :
  - Wi-Fi local (`AutoInterface`), Bluetooth Mesh (BLE), LoRa **RNode** (USB-OTG & Bluetooth), serveurs TCP Reticulum, nœud de propagation hors-ligne, explorateur d'annonces réseau et navigateur **NomadNet** (Micron).

---

## 2. Architecture du dépôt

Workspace Gradle multi-modules autonome :

| Module | Rôle |
| --- | --- |
| **`:app`** (`fr.sakemaer.relais`) | Application Android Jetpack Compose organisée en architecture CLEAN *feature-first* (`domain/`, `data/`, `presentation/`, `di/`) avec Koin `4.1.1`. |
| **`:android-reticulum-runtime`** | Runtime Android Reticulum/LXMF/LXST sans aucune permission Android (drivers BLE/Wi-Fi/TCP/USB, pipeline audio `AudioRecord`/`AudioTrack` + Concentus). |
| **`:reticulum-core`** | Cœur protocole pur Kotlin/JVM : RNS (identité, paquets, liens, tables de routage), LXMF (routeur, codecs pièces jointes/groupes/télémétrie/accusés), LXST et pages Micron NomadNet. |
| **`:relais-core`** | Primitives cryptographiques pures Kotlin (`X25519`, `HKDF-SHA256`, `AES-256-GCM`, flux chiffré `BLKVAULT1`). |

---

## 3. Compilation, signature et tests

Configurer d'abord les chemins JDK / Android SDK dans `local.properties` (non versionné) :

```properties
sdk.dir=/chemin/vers/android-sdk
relais.keystore.file=.signing/relais-release.keystore
relais.keystore.password=<mot-de-passe>
relais.key.alias=relais-release
relais.key.password=<mot-de-passe>
```

*(En CI ou ligne de commande, les variables d'environnement `RELAIS_KEYSTORE_FILE`, `RELAIS_KEYSTORE_PASSWORD`, `RELAIS_KEY_ALIAS` et `RELAIS_KEY_PASSWORD` sont également acceptées.)*

Commandes depuis la racine du dépôt :

```bash
# Exécuter toutes les suites unitaires, d'architecture et de vérification Koin
./gradlew :relais-core:test :reticulum-core:test :android-reticulum-runtime:testDebugUnitTest :app:testDebugUnitTest

# Compiler l'APK Release signé (R8 + shrinkResources)
./gradlew :app:assembleRelease
# Sortie : app/build/outputs/apk/release/app-release.apk

# Installer / mettre à jour sur un appareil connecté sans perdre les données
adb install -r app/build/outputs/apk/release/app-release.apk
```

---

## 4. Licences & attributions

Relais s'appuie notamment sur **Reticulum / LXMF / LXST** (Mark Qvist), **Kotlin & Coroutines**, **AndroidX & Jetpack Compose**, **Media3**, **Koin**, **MapLibre Native**, **OpenFreeMap / OpenStreetMap (ODbL)**, **Concentus**, **ZXing** et **Apache Commons Compress**. La liste complète avec versions et textes de licence est embarquée directement dans l'application sous **Paramètres → Licences open-source**.
