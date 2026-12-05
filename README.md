# Transfert de fichiers par code QR et serveur FTP

Module commun à nos applications Android : il ouvre un **partage de fichiers sur le Wi-Fi
local**, affiche un **code QR**, et l'appareil d'en face récupère ou dépose des fichiers
**depuis son navigateur, sans rien installer**. Un serveur FTP tourne à côté pour les
logiciels qui l'exigent, et un client FTP permet de déposer sur un serveur déjà en place.

Il est né dans la Caisse à Outils (v1.18 à v1.20) et en a été sorti pour servir aux autres
projets. L'application hôte ne fait que l'intégrer.

## Ce que ça fait

| | |
|---|---|
| **Recevoir** | Le téléphone ouvre un partage. En face, on scanne le code QR, une page s'ouvre dans le navigateur, on dépose ou on télécharge. |
| **Envoyer** | Le téléphone se connecte à un serveur FTP existant (NAS, machine, ordinateur) et y dépose les fichiers cochés. |
| **Vérifier** | Une vérification point par point dit ce qui manque : pont natif, adresse Wi-Fi, port, page navigateur, dossier, droit de dépôt. |

## Contenu

```
java/fr/utillage/transfert/
  ServeurFtp.java          serveur FTP passif, sans dépendance, avec un main() pour l'essayer sur un poste
  ServeurWeb.java          serveur HTTP minimal : la page de partage, dépôt en multipart, téléchargement
  ClientFtp.java           client FTP passif : LIST, MLSD, STOR, reprise
  ServiceFtp.java          service de premier plan Android : garde le partage en vie, tient le WifiLock,
                           relit le manifeste installé et dit ce qui manque, se teste lui-même
  PontTransfert.java       le pont window.NB prêt à l'emploi : l'hôte n'a plus à le réécrire
  LocalSend.java           compatibilité LocalSend v2 (découverte, réception, envoi), sans dépendance
  IdentiteTls.java         clé et certificat auto-signé de l'appareil, TLS mutuel
  Json.java                JSON minimal, pour que tout s'essaie hors Android
  FournisseurFichiers.java « Ouvrir » et « Partager » un fichier reçu, sans androidx
web/
  qr.js                    encodeur de code QR écrit à la main (mode octet, correction M, versions 1 à 10)
  transfert.js             l'écran : parcours, QR, liste des fichiers, client, vérification point par point
  transfert.css            les styles, qui reprennent les variables de couleur du projet hôte
demo/                      application Android de test : un hôte minimal qui compile le module tel quel
tests/                     essais hors Android (tests/lancer.sh)
PONT.md                    le contrat entre la page et le natif
```

## Intégrer dans un projet

1. Copier `java/fr/utillage/transfert/` dans les sources Android, et `web/` à côté des
   pages de l'application. Noter la version copiée (`VERSION_TRANSFERT`).
2. Dans le manifeste, recopier le bloc de `demo/app/src/main/AndroidManifest.xml` repéré
   « Module transfert de fichiers » : les sept permissions (dont
   `CHANGE_WIFI_MULTICAST_STATE` pour LocalSend), le **service avec
   `android:foregroundServiceType="dataSync"`** et le **fournisseur de fichiers**. Sans le
   type de service ou sans `FOREGROUND_SERVICE_DATA_SYNC`, Android 14+ arrête le partage
   dès son ouverture.
3. Dans l'activité (voir `demo/…/MainActivity.java`, lignes « HÔTE ») :
   ```java
   ServiceFtp.ecranHote(MonActivite.class);
   if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
   pont = new PontTransfert(this, webView);
   webView.addJavascriptInterface(pont, "NBTransfert");
   // dans onActivityResult :
   if (pont.resultat(requestCode, resultCode, data)) return;
   ```
   Un hôte qui a déjà son propre objet `NB` le garde : `transfert.js` cherche dans `NB`
   puis dans `NBTransfert`.
4. Dans la page : fournir `esc, el, store, parse, fmt, toast, clipCopy, haptic` (version
   minimale dans `demo/app/src/main/assets/hote.js`), inclure `qr.js`, `transfert.js`,
   `transfert.css`, puis `view.append(el(ftCard())); ftBind(view);`
5. Ouvrir l'écran, « Ça ne marche pas : vérifier point par point » : la ligne
   « Installation de l'application » doit être verte.

Dans un artifact ou un site, sans pont natif, l'écran se charge et explique qu'il faut
l'application : aucun partage réseau n'est possible depuis une page web.

## LocalSend

Depuis 0.3.0, quand le partage est ouvert, le téléphone apparaît aussi dans l'appli
[LocalSend](https://localsend.org) des ordinateurs et téléphones du même Wi-Fi, et voit
ceux qui l'ont. Le protocole est réécrit ici, en Java, sans reprendre de code LocalSend :
le module ne dépend de rien et ne demande pas d'installer LocalSend. C'est une couche en
plus, désactivable (« Compatible LocalSend » dans les réglages du partage) ; le partage
par navigateur et le FTP restent le cœur.

Ce que la spécification publiée ne dit pas et que l'appli officielle exige (relevé dans
son code) : TLS mutuel, empreinte = SHA-256 du certificat en hexadécimal majuscule,
empreinte annoncée = celle du certificat présenté. Port 53317 en TCP et UDP.

## Essayer

- **Hors Android** : `tests/lancer.sh` (FTP aller-retour 3 Mo, dépôt web 4 Mo, noms
  accentués, sortie du dossier refusée, lecture seule, arrêt propre ; LocalSend entre
  deux et trois pairs : TLS mutuel, accord, refus, PIN, 409, 422, multicast).
- **Sur un téléphone** : compiler l'application de test.
  ```bash
  cd demo && gradle assembleRelease      # ANDROID_HOME pointant sur le SDK
  # → demo/app/build/outputs/apk/release/app-release.apk
  ```
  Elle est signée avec `demo/cle-test.jks` (clé de test, publique, à ne jamais réutiliser
  pour une vraie application) : chaque nouvelle version s'installe par-dessus la précédente.
  Son bouton « Copier le rapport » donne l'état complet à coller dans une conversation.
- **Dans un navigateur (artefact)** : `python3 demo/artefact/construire.py` assemble une page
  autonome à partir de `web/` et de la page de l'appli de test, avec un pont simulé
  (`demo/artefact/demo.js`). Mode démo seulement : une page web ne peut pas ouvrir de port.
  Publiée sur claude.ai : « Transfert de fichiers » (artefact `122e16ca-c62c-40e5-8b16-ff19398fca17`).

## Sécurité

- Le serveur refuse toute sortie du dossier partagé (vérification par chemin canonique).
- Identifiant et mot de passe vides ouvrent le partage à tout le monde sur le réseau :
  c'est annoncé dans l'écran.
- Rien n'est chiffré : c'est un partage de réseau local, pas un transfert sur Internet.
- Le partage ne survit pas à un arrêt du service : `START_NOT_STICKY`, pour ne jamais
  rouvrir un partage à l'insu de l'utilisateur.

## État

Voir `CHANGELOG.md`. Hors Android : 16 + 23 essais, tous réussis. Sur téléphone : à confirmer avec
l'application de test.
