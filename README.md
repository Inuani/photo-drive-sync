# PhotoDriveSync

Application Android native ultra-légère (Kotlin + Jetpack Compose + WorkManager) pour synchroniser automatiquement tes **photos et vidéos** vers un dossier de ton **Google Drive**, en arrière-plan et sans Play Store.

## Fonctionnalités

- **Détection automatique en arrière-plan** : `WorkManager` avec déclencheur `MediaStore` sur les nouvelles photos et vidéos (+ vérification périodique de secours toutes les heures et réarmement automatique après redémarrage ou mise à jour).
- **Photos + Vidéos (gros fichiers supportés)** : envoi en streaming par blocs de 4 Mo (*Resumable Upload* API Google Drive v3) pour ne jamais saturer la RAM même sur des vidéos 4K.
- **Anti-doublons résilient** : base SQLite locale + tag `appProperties` sur Google Drive (si tu réinstalles l'appli, les fichiers déjà sauvegardés sont reconnus automatiquement).
- **Interface minimaliste** :
  - Connexion Google Drive (`drive.file`)
  - Choix du nom du dossier Drive cible (ex. `Phone Backup`)
  - Options : Inclure les vidéos, Wi-Fi uniquement, Appareil photo uniquement (`DCIM/Camera`), Classement par mois (`AAAA-MM`)
  - Bouton **Synchroniser maintenant** + progression en direct
  - Vérification intégrée des mises à jour GitHub Releases (et compatible **Obtainium**)

---

## Mise en route rapide (Build via GitHub Actions — sans installer le SDK Android)

### 1. Générer ta clé de signature Android (une seule fois)

Cette clé permet à Android de mettre à jour ton APK par-dessus l'ancien sans jamais perdre tes réglages, et donne l'empreinte SHA-1 pour Google Drive.

```bash
chmod +x scripts/generate-keystore.sh
./scripts/generate-keystore.sh
```

> Sauvegarde `photo-drive-sync.p12` dans un endroit sûr (ex. coffre-fort de mots de passe). Il est ignoré par `.gitignore`.

### 2. Configurer Google Cloud Console (gratuit, ~2 minutes)

1. Ouvre [Google Cloud Console](https://console.cloud.google.com/) et crée un projet (ex. `PhotoDriveSync`).
2. Va dans **APIs & Services → Library**, cherche **Google Drive API** et clique sur **Enable**.
3. Va dans **Google Auth Platform / OAuth consent screen** :
   - Type : **External**, statut **Testing** (aucune validation Google requise pour un usage perso).
   - Ajoute ton adresse Gmail dans **Test users**.
4. Va dans **Credentials → Create Credentials → OAuth client ID** :
   - Application type : **Android**
   - Package name : `com.photodrivesync.app`
   - SHA-1 certificate fingerprint : colle le **SHA-1** affiché à l'étape 1.

*(Note : en mode Testing sur Google Cloud, il peut arriver que Google redemande de cliquer une fois sur « Reconnecter » tous les 7 jours ; l'appli t'enverra alors une notification discrète.)*

### 3. Pousser sur GitHub et ajouter les secrets

1. Crée un dépôt GitHub (public ou privé) et pousse ce dossier :
   ```bash
   git init -b main
   git add .
   git commit -m "Initial PhotoDriveSync Android app"
   git remote add origin https://github.com/<TON_USER>/photo-drive-sync.git
   git push -u origin main
   ```
2. Dans GitHub → **Settings → Secrets and variables → Actions → New repository secret**, ajoute :
   - `ANDROID_KEYSTORE_BASE64` : résultat de `base64 -w 0 photo-drive-sync.p12`
   - `ANDROID_KEYSTORE_PASSWORD` : le mot de passe choisi à l'étape 1
   - `ANDROID_KEY_ALIAS` : `photodrivesync`
   - `ANDROID_KEY_PASSWORD` : le même mot de passe

### 4. Générer et installer ton premier APK

Crée un tag de version pour déclencher la compilation signée et publier une GitHub Release :

```bash
git tag v1.0.0
git push origin v1.0.0
```

Quelques minutes plus tard, l'APK `PhotoDriveSync-v1.0.0.apk` apparaît dans l'onglet **Releases** de ton dépôt GitHub :
- Télécharge-le sur ton téléphone Android et installe-le (autorise les *sources inconnues* si demandé).
- Ouvre **PhotoDriveSync**, connecte Google Drive, autorise l'accès à toutes les photos et vidéos, et active **Auto-Sync**.

### 5. Mises à jour futures

À chaque modification du code :
```bash
git tag v1.0.1
git push origin v1.0.1
```
Ensuite sur ton téléphone, soit :
- Depuis l'appli : renseigne `<TON_USER>/photo-drive-sync` dans **Mises à jour & système** → **Vérifier**, puis télécharge l'APK et installe par-dessus.
- Ou automatiquement avec [Obtainium](https://github.com/ImranR98/Obtainium) pointé vers ton dépôt GitHub.
