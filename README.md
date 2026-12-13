<div align="center">
  <img src="packaging/icons/relais.svg" alt="Logo Relais" width="76">
  <h1>Relais</h1>
  <p>
    <strong>Messagerie privée, appels vocaux et partage de position — sans numéro de téléphone, sans compte et sans serveur central.</strong>
  </p>
  <p>
    <a href="https://kevin-sakemaer.github.io/relais/fr/">Site officiel (FR)</a> ·
    <a href="https://kevin-sakemaer.github.io/relais/">Official Website (EN)</a> ·
    <a href="https://github.com/kevin-sakemaer/relais/releases/latest">Télécharger</a> ·
    <a href="docs/screenshots/README.md">Galerie de captures</a>
  </p>
</div>

---

Relais vous permet d'échanger des messages, des photos, des notes vocales et des appels audio chiffrés de bout en bout sur **Android, Linux, macOS et Windows** — **avec ou sans connexion Internet**.

Sous une interface simple et familière au quotidien, Relais s'appuie sur le réseau décentralisé **Reticulum** : à la maison sur le même Wi-Fi, à proximité en Bluetooth, à longue portée avec une petite radio LoRa, ou à travers Internet via des relais publics ou un relais privé familial.

---

## Aperçu de l'application

![Relais Desktop — Interface 4 volets en thème sombre](docs/screenshots/desktop-messaging-dark.png)

<table>
  <tr>
    <td align="center" width="50%">
      <img src="docs/screenshots/mobile-chats-dark.png" alt="Relais Mobile — Liste des discussions" width="260"><br>
      <sub>Discussions, groupes et <em>Notes à moi-même</em></sub>
    </td>
    <td align="center" width="50%">
      <img src="docs/screenshots/mobile-conversation-light.png" alt="Relais Mobile — Fil de conversation" width="260"><br>
      <sub>Conversation chiffrée et accusé de lecture</sub>
    </td>
  </tr>
</table>

👉 **[Voir toutes les captures (8 vues : thème clair/sombre, appels, QR code, paramètres, premier lancement)](docs/screenshots/README.md)**

---

## Ce que vous pouvez faire avec Relais

- **Discuter en privé ou en groupe** : messages texte, réponses citées, réactions emoji, accusés de lecture, indicateurs d'écriture, photos, vidéos, fichiers et notes vocales — plus un espace chiffré **Notes à moi-même** qui reste uniquement sur votre appareil.
- **Communiquer même sans Internet** : Relais bascule automatiquement entre votre **Wi-Fi local**, le **Bluetooth à proximité**, une radio **LoRa** (USB ou Bluetooth) et **Internet** (relais communautaires ou serveur privé).
- **Passer des appels vocaux chiffrés** : appels directs habituels ou mode **talkie-walkie** (*Push-to-Talk*) pour les liaisons radio ou à faible débit.
- **Partager votre position sur carte** : envoyez un point GPS ponctuel dans la discussion ou activez un partage temporaire/continu avec affichage de la batterie sur la carte intégrée.
- **Protéger votre vie privée par défaut** : aucune inscription, aucun numéro de téléphone, aucun annuaire central ; les inconnus ne peuvent pas vous joindre sans votre accord.
- **Emporter votre compte partout** : ajoutez vos proches par **QR Code** et exportez à tout moment une **sauvegarde chiffrée** (`.relaisbackup`) protégée par mot de passe pour la restaurer sur téléphone ou ordinateur.
- **Échanger avec d'autres applications libres** : Relais communique directement avec Sideband, Columba, MeshChat et les nœuds NomadNet.

---

## Télécharger Relais

Les installeurs prêts à l'emploi sont publiés sur la page des **[Releases GitHub](https://github.com/kevin-sakemaer/relais/releases/latest)** avec leur fichier d'empreintes `SHA256SUMS.txt` :

| Plateforme | Format | Lien |
| --- | --- | --- |
| **Android** | APK signé (`Android 8.0+`, téléphone & tablette) | [Télécharger sur GitHub Releases](https://github.com/kevin-sakemaer/relais/releases/latest) |
| **Linux** | `AppImage` portable, archive `.tar.gz`, manifest Flatpak | [Télécharger](https://github.com/kevin-sakemaer/relais/releases/latest) · [Guide Linux](packaging/README.md) |
| **macOS** | Image disque `.dmg` (Apple Silicon) | [Télécharger sur GitHub Releases](https://github.com/kevin-sakemaer/relais/releases/latest) |
| **Windows** | Installeur `.msi` (64 bits) | [Télécharger sur GitHub Releases](https://github.com/kevin-sakemaer/relais/releases/latest) |

---

## Aller plus loin

- **[ARCHITECTURE.md](ARCHITECTURE.md)** — Organisation des 6 modules, couche cryptographique, protocoles Reticulum / LXMF / LXST et pipeline CI/CD.
- **[CONTRIBUTING.md](CONTRIBUTING.md)** — Prérequis, compilation Android/Desktop, tests automatisés, règles de code et processus de Pull Request.
- **[packaging/README.md](packaging/README.md)** — Détails de packaging Desktop (`tar.gz`, `AppImage`, `Flatpak`, `dmg`, `msi`).

---

## Licences & attributions

Relais repose sur des briques open source reconnues, notamment **Reticulum / LXMF / LXST** (Mark Qvist), **Kotlin & Jetpack Compose / Compose Multiplatform**, **Koin**, **MapLibre Native**, **OpenStreetMap (ODbL)**, **Concentus (Opus)**, **ZXing** et **SQLite**. La liste complète des licences est directement consultable dans l'application sous **Paramètres → Licences open-source**.
