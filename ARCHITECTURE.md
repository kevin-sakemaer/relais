# Architecture technique — Relais

Ce document détaille l'organisation modulaire, les invariants d'ingénierie, la pile réseau Reticulum et le pipeline de livraison automatisé de **Relais** (`fr.sakemaer.relais`).

---

## 1. Vue d'ensemble multi-modules

Relais est structuré en **6 modules Gradle** strictement découplés afin de partager 100 % du cœur cryptographique, protocolaire et de l'interface Compose Multiplatform entre Android et Desktop (Linux, macOS, Windows) :

```mermaid
flowchart TB
    APP[":app (Android Compose + Koin)"]
    DESK[":desktop (JVM Desktop Compose)"]
    SHARED[":relais-shared (Compose Multiplatform UI + i18n)"]
    RUNTIME[":android-reticulum-runtime (Drivers & Audio Android)"]
    RNS[":reticulum-core (RNS 1.6.2 · LXMF 1.3.2 · LXST · NomadNet)"]
    CORE[":relais-core (Crypto X25519 · HKDF · AES-GCM · BlkVault1)"]

    APP --> SHARED
    APP --> RUNTIME
    APP --> RNS
    APP --> CORE

    DESK --> SHARED
    DESK --> RNS
    DESK --> CORE

    SHARED --> RNS
    SHARED --> CORE

    RUNTIME --> RNS
    RUNTIME --> CORE

    RNS --> CORE
```

| Module | Cibles | Responsabilités principales |
| --- | --- | --- |
| **`:relais-core`** | Pure Kotlin / JVM | Primitives cryptographiques (`Ed25519`, `X25519`, `HKDF-SHA256`, `AES-256-GCM`), chiffrement par blocs de médias (`BLKVAULT1`), contrat horloge. |
| **`:reticulum-core`** | Pure Kotlin / JVM | Implémentation Reticulum (RNS `1.6.2`, `PathTable`, `RnsLink`, ressources fragmentées jusqu'à 1 Go, `IFAC`), routeur **LXMF `1.3.2`** (tampons non étendus, nœuds de propagation), téléphonie **LXST** (signalisations FDX/PTT), navigateur Micron **NomadNet**. |
| **`:relais-shared`** | KMP (`Android` + `Desktop JVM`) | Design system Material 3 (`RelaisSharedTheme`), composants partagés, disposition adaptative 2/3/4 volets, écrans Compose Multiplatform, codecs Opus Concentus / Ogg RFC 7845 / QR ZXing, format de sauvegarde `RELBAK1`, catalogue EN/FR généré depuis `strings.xml`. |
| **`:android-reticulum-runtime`** | Android Library | Drivers réseau Android (Wi-Fi Multicast `AutoInterface`, BLE Mesh GATT/Advertising, LoRa RNode USB-OTG & Bluetooth SPP, TCP client), pipeline audio `AudioRecord`/`AudioTrack`, scanner QR Camera2. **Contrainte stricte : zéro `<uses-permission>` dans son `AndroidManifest.xml`.** |
| **`:app`** | Android Application | Client Android Jetpack Compose *feature-first* (`fr.sakemaer.relais`), base SQLite chiffrée via Keystore Android, service persistant `RelaisNodeService` (`FOREGROUND_SERVICE_REMOTE_MESSAGING` + `stopWithTask="false"`), carte **MapLibre**, notifications & appels plein écran. |
| **`:desktop`** | JVM Desktop | Client Desktop Linux / macOS / Windows (`1280×800`), moteur réseau `DesktopNodeEngine`, pipeline audio `javax.sound.sampled`, SQLite JDBC WAL chiffré (`secret-tool` / Trousseau macOS / DPAPI Windows), raccourcis clavier & glisser-déposer, packagings natifs (`tar.gz`, AppImage, Flatpak, `.dmg`, `.msi`). |

---

## 2. Clean Architecture & invariants structurels

### Organisation *feature-first* (`features/<feature>/`)
Chaque fonctionnalité dans `:app` respecte 4 couches unidirectionnelles reliées par **Koin 4.1.1** :
- **`domain/`** (**Kotlin pur uniquement** — `0` import `android.*`, `androidx.*`, `java.sql.*`, `org.maplibre.*`) :
  - `model/` : modèles immuables et règles métier.
  - `repository/` : interfaces de ports.
  - `usecase/` : actions métier atomiques (1 UseCase = 1 action).
- **`data/`** : implémentations I/O (`dto/`, `mapper/` unique par frontière externe, `datasource/`, `repository/`).
- **`presentation/`** : état UI immuable, ViewModels minces, écrans Compose sans dépendance directe DB/service.
- **`di/`** : modules Koin vérifiés statiquement par `RelaisKoinGraphVerificationTest`.

### Garde-fous automatisés
- **Plafond de taille** : chaque fichier `.kt` source dans tous les modules applicatifs est limité à **400 lignes maximum** (`RelaisArchitectureInvariantsTest`, `RelaisCoreArchitectureInvariantsTest`, `DesktopArchitectureAndDbTest`), sans aucune dérogation (`architecture/file-size-ratchet.properties` reste vide).
- **Couverture Kover 100 %** : toutes les classes `fr.sakemaer.relais.features.*.domain.*` doivent atteindre **100 % de couverture ligne** (`:app:koverVerify`).

---

## 3. Responsables uniques (*Single Owners*)

| Domaine | Responsable Android (`:app`) | Responsable Desktop (`:desktop`) |
| --- | --- | --- |
| **Cycle de vie nœud & radios** | `RelaisNodeEngineCoordinator` + `RelaisDriversManager` dans `RelaisNodeService` | `DesktopNodeEngine` |
| **Stockage SQLite & coffre médias** | `RelaisDatabaseSchema` (`DB_VERSION >= 6`) + `RelaisVault` | `DesktopDatabase` + `DesktopVault` |
| **Envois sortants & reprises** | `RelaisOutboundDispatcher` + `RelaisOutboundRecovery` | `DesktopNodeEngine.flushOutboundQueue` |
| **Télémétrie & position temps réel** | `LiveLocationCoordinator` + `LocationFixQualityPolicy` | `DesktopAppController` + `DesktopMediaAndTileHelper` |
| **Appels vocaux LXST & audio** | `RelaisCallCoordinator` + `AndroidOpusLxstAudioPipeline` | `LxstCallEngine` + `DesktopAudioPipeline` |

---

## 4. Pile protocolaire, chiffrement & interopérabilité

- **Identités & adresses** : clés locales `Ed25519` (signatures) + `X25519` (échange de clés) générées localement sans serveur ni numéro ; liens d'invitation `lxma://` embarquant la clé publique vérifiée.
- **Chiffrement au repos** :
  - Médias et pièces jointes chiffrés en blocs `BLKVAULT1` (AES-256-GCM) liés au Keystore Android ou au trousseau système Desktop (`secret-tool`, Keychain, DPAPI).
  - Sauvegarde portable `RELBAK1` dérivée par **PBKDF2** et chiffrée **AES-256-GCM**.
- **Extensions LXMF optionnelles Relais** (ignorées proprement par Sideband, Columba et MeshChat) :
  - `0x41` (`FIELD_READ_RECEIPT`) : accusés de lecture chiffrés.
  - `0x42` (`FIELD_CONTACT_CARD`) : présentation / fiche de contact.
  - `0x43` (`FIELD_CLIENT_CAPABILITIES`) : capacités supportées par le pair.
  - `0x44` (`FIELD_LOCATION_PIN`) : distinction nette entre une épingle GPS explicite dans la discussion et la télémétrie silencieuse (`FIELD_TELEMETRY` / `FIELD_TELEMETRY_STREAM`) stockée uniquement dans `contact_telemetry_samples`.
- **Sécurité par défaut** : messages et appels d'expéditeurs inconnus désactivés par défaut ; isolation optionnelle des liens TCP par réseau/mot de passe **IFAC**.

---

## 5. Tests (4 niveaux) & CI/CD

### Contrat de test à 4 niveaux
1. **Niveau 1 — Tests unitaires JVM** (`:relais-core`, `:reticulum-core`, `:relais-shared`, `:app`, `:desktop`) : logique `domain/`, codecs binaires, vecteurs Python RNS 1.6.2 / LXMF 1.3.2, boucle locale chiffrée Desktop, et captures de rendu Compose headless.
2. **Niveau 2 — Tests d'architecture & DI** : pureté `domain/`, plafond 400 lignes, `Koin verify()`, manifestes, signature Release, exhaustivité des traductions EN/FR.
3. **Niveau 3 — Tests instrumentés non destructifs (`am instrument`)** : sur bases et fichiers temporaires isolés nettoyés en `@After` (jamais `connectedAndroidTest`).
4. **Niveau 4 — Porte Release & Smoke** : vérification `aapt2` + `apksigner`, installation non destructive `adb install -r`, contrôle `logcat`, archive Linux + lancement binaire isolé.

### Pipelines GitHub Actions & GitHub Pages
- **[.github/workflows/ci.yml](.github/workflows/ci.yml)** (`Verify (Tests, Architecture & Kover)`) : obligatoire avant tout *Squash & Merge* sur `main` ; vérifie alignement des versions, audit SEO du site web, syntaxe des scripts packaging, tests multi-modules et **Kover 100 %**.
- **[.github/workflows/release.yml](.github/workflows/release.yml)** : sur merge vers `main` avec une version non encore taguée, ré-exécute intégralement `ci.yml`, compile Android APK signé (`RELAIS_KEYSTORE_*`), Linux (`.tar.gz` + `.AppImage`), macOS (`.dmg`) et Windows (`.msi`), génère `SHA256SUMS.txt`, crée le tag immutable `v<version>` et publie la GitHub Release.
- **[.github/workflows/pages.yml](.github/workflows/pages.yml)** + **[scripts/build-and-verify-site.py](scripts/build-and-verify-site.py)** : génère le site statique bilingue (`/` en anglais, `/fr/` en français), `sitemap.xml`, `robots.txt` et JSON-LD (`SoftwareApplication`, `FAQPage`), valide le SEO et déploie sur `https://kevin-sakemaer.github.io/relais/`.
