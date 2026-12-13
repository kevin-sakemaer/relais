# Guide de contribution — Relais

Merci de vouloir contribuer à **Relais** ! Ce document décrit l'environnement de développement, les commandes de test/build, les règles d'ingénierie et le flux GitHub du projet.

---

## 1. Prérequis

- **JDK 17** (Temurin recommandé)
- **Android SDK 35** (`compileSdk = 35`, `minSdk = 26`) pour compiler `:app` et `:android-reticulum-runtime`
- **Python 3** (scripts de validation release et génération/audit SEO GitHub Pages)
- **GitHub CLI (`gh`)** recommandé pour ouvrir et fusionner les Pull Requests

---

## 2. Configuration locale (Android & signature Release)

Crée un fichier **`local.properties`** à la racine du dépôt (**jamais versionné** — ignoré par `.gitignore`) :

```properties
sdk.dir=/chemin/vers/Android/Sdk

# Uniquement nécessaire pour signer :app:assembleRelease en local
relais.keystore.file=.signing/relais-release.keystore
relais.keystore.password=<mot-de-passe>
relais.key.alias=relais-release
relais.key.password=<mot-de-passe>
```

> **Note** : en ligne de commande ou en CI, les variables d'environnement `RELAIS_KEYSTORE_FILE`, `RELAIS_KEYSTORE_PASSWORD`, `RELAIS_KEY_ALIAS` et `RELAIS_KEY_PASSWORD` remplacent `local.properties`. Les builds Release Android ne retombent **jamais** sur une clé debug.

---

## 3. Commandes utiles

### Lancer et tester en développement

```bash
# Lancer l'application Bureau (Linux / macOS / Windows)
./gradlew :desktop:run

# Lancer tous les tests unitaires, d'architecture, de graphe Koin et Kover 100 %
./gradlew \
  :relais-core:test \
  :reticulum-core:test \
  :relais-shared:desktopTest \
  :relais-shared:testDebugUnitTest \
  :android-reticulum-runtime:testDebugUnitTest \
  :app:testDebugUnitTest \
  :app:koverVerify \
  :desktop:test

# Vérifier l'alignement des versions et du Changelog
python3 scripts/extract-release-info.py --check

# Reconstruire et auditer la landing page bilingue + SEO (dans site/dist/)
python3 scripts/build-and-verify-site.py --verify
```

*(En environnement headless Linux sans serveur graphique X11/Wayland, préfixer `:desktop:test` avec `env -u DISPLAY -u WAYLAND_DISPLAY`.)*

### Compiler, signer & packager

```bash
# APK Android Release signé (sortie : app/build/outputs/apk/release/app-release.apk)
./gradlew :app:assembleRelease

# Mise à jour non destructive sur appareil Android connecté (préserve identité & données)
adb install -r app/build/outputs/apk/release/app-release.apk

# Archive portable Linux (.tar.gz dans dist/)
./packaging/linux/build-tarball.sh 0.3.0
```

> ⚠️ **Ne lancez pas `connectedAndroidTest`** sur un appareil personnel : cette tâche réinitialise les données et l'identité locale de l'application (elle est bloquée par défaut dans `app/build.gradle.kts`). Pour tout détail supplémentaire sur macOS `.dmg`, Windows `.msi`, AppImage ou Flatpak, voir [packaging/README.md](packaging/README.md).

---

## 4. Standards de code & règles de qualité

Toutes les règles complètes d'architecture sont appliquées par les tests d'invariants et documentées dans [AGENTS.md](AGENTS.md) et [ARCHITECTURE.md](ARCHITECTURE.md) :

1. **Architecture CLEAN *feature-first*** : la couche `domain/` doit rester **100 % Kotlin pur** (zéro import `android.*`, `androidx.*`, `java.sql.*`, `org.maplibre.*`) et couverte à **100 % en ligne par Kover** (`:app:koverVerify`).
2. **Plafond strict de 400 lignes** par fichier source `.kt` dans tous les modules (`:relais-core`, `:relais-shared`, `:android-reticulum-runtime`, `:app`, `:desktop`).
3. **Règle d'or sur les tests** :
   - Tout correctif de bug doit d'abord inclure un test anti-régression qui échoue avant le fix.
   - Ne jamais modifier ni affaiblir silencieusement un test existant pour faire passer le build.
4. **Confidentialité dépôt public** : ne jamais commiter de keystore (`.signing/`), `local.properties`, sauvegardes (`*.relaisbackup`), IPs personnelles, hashes Reticulum personnels, coordonnées GPS réelles ou chemins locaux.

---

## 5. Flux GitHub (Trunk-Based Development)

La branche `main` est protégée par des **GitHub Rulesets** : aucun push direct ni *force-push*, et tout merge exige une **Pull Request** avec le check CI **`Verify (Tests, Architecture & Kover)`** vert.

1. Crée une branche courte depuis `main` à jour (`feat/...`, `fix/...`, `refactor/...`, `docs/...`, `chore/...`) :
   ```bash
   git checkout main && git pull --ff-only
   git checkout -b feat/ma-fonctionnalite
   ```
2. Vérifie localement : suite Gradle complète + `:app:koverVerify` + `extract-release-info.py --check` + `build-and-verify-site.py --verify`.
3. Rédige des commits clairs au format **Conventional Commits** (`feat:`, `fix:`, `refactor:`, `test:`, `docs:`, `ci:`, `chore:`).
4. Pousse ta branche et ouvre une Pull Request :
   ```bash
   git push -u origin feat/ma-fonctionnalite
   gh pr create
   gh pr checks --watch
   ```
5. Une fois la CI verte, fusionne en **Squash & Merge** :
   ```bash
   gh pr merge --squash --delete-branch
   ```

---

## 6. Publier une nouvelle version

À chaque évolution destinée aux utilisateurs, synchronise ces fichiers avant d'ouvrir la PR :

1. `versionCode` (+1) et `versionName` dans [app/build.gradle.kts](app/build.gradle.kts)
2. `appVersion` dans [desktop/build.gradle.kts](desktop/build.gradle.kts)
3. `SharedConstants.APP_VERSION` dans [SharedModels.kt](relais-shared/src/commonMain/kotlin/fr/sakemaer/relais/shared/core/SharedModels.kt)
4. Version de repli dans `OpenSourceNotices.kt`
5. Nouvelle entrée bilingue EN/FR en tête d'[AppChangelog.kt](app/src/main/kotlin/fr/sakemaer/relais/features/settings/domain/model/AppChangelog.kt)
6. Assertions de version courante dans les tests dédiés (`NodeMaintenanceAndDeliveryTest.kt`, `OpenSourceNoticesAndVersionTest.kt`, `AppChangelogTest.kt`)

Une fois la PR fusionnée sur `main`, [release.yml](.github/workflows/release.yml) vérifie intégralement la suite CI, compile les 4 cibles (Android APK signé, Linux `.tar.gz`/`.AppImage`, macOS `.dmg`, Windows `.msi`), calcule `SHA256SUMS.txt`, crée le tag `v<version>` (protégé contre toute modification/suppression) et publie la GitHub Release, ce qui redéploie automatiquement le site GitHub Pages via [pages.yml](.github/workflows/pages.yml).
