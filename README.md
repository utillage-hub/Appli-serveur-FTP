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
  ServeurWeb.java          serveur HTTP minimal : la page de partage, dépôt par morceaux, téléchargement
  Acces.java               qui a le droit d'entrer : code, code QR, signatures, chiffres à comparer, bannis (0.6.0)
  Boite.java               chiffrement des échanges (XSalsa20-Poly1305), sans dépendance (0.6.0)
  Apercu.java, ApercuAndroid.java   voir un fichier avant de le télécharger (0.8.0)
  PointAcces.java          allumer le point d'accès, si le téléphone l'accepte (0.8.0)
  Rejoindre.java           aller chez un autre téléphone : son Wi-Fi et sa page, d'un seul code (0.8.0)
  Historique.java          ce qui a été reçu et envoyé, et ce qui passe en ce moment (0.7.0)
  Reseau.java              le partage ne répond qu'au réseau local (0.6.0)
  WifiDirect.java          le téléphone crée son propre Wi-Fi (0.6.0)
  PagePartage.java         la page servie, fabriquée par outils/construire.py : ne pas modifier à la main
  ClientFtp.java           client FTP passif : LIST, MLSD, STOR, reprise
  ServiceFtp.java          service de premier plan Android : garde le partage en vie, tient le WifiLock,
                           relit le manifeste installé et dit ce qui manque, se teste lui-même
  PontTransfert.java       le pont window.NB prêt à l'emploi : l'hôte n'a plus à le réécrire
  LocalSend.java           compatibilité LocalSend v2 (découverte, réception, envoi), sans dépendance
  IdentiteTls.java         clé et certificat auto-signé de l'appareil, TLS mutuel
  Json.java                JSON minimal, pour que tout s'essaie hors Android
  FournisseurFichiers.java « Ouvrir » et « Partager » un fichier reçu, sans androidx
  SauvegardeReseau.java    sauvegarde chiffrée sur un partage SMB (NAS), sans classe Android (0.4.0)
  PontSauvegarde.java      le pont window.NBSauvegarde : réglages, envoi, liste, restauration, journal
  CoffreSauvegarde.java    les mots de passe de la sauvegarde, chiffrés par le coffre Android
web/
  qr.js                    encodeur de code QR écrit à la main (mode octet, correction M, versions 1 à 10)
  transfert.js             l'écran : parcours, QR, liste des fichiers, client, vérification point par point
  transfert.css            les styles, qui reprennent les variables de couleur du projet hôte
  page/                    la source de la page ouverte par l'autre appareil
  sauvegarde-reseau.js     le panneau « Sauvegarde sur le NAS » et la sauvegarde automatique
  sauvegarde-reseau.css    ses styles (variables de couleur de l'hôte, sinon valeurs neutres)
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
  deux et trois pairs : TLS mutuel, accord, refus, PIN, 409, 422, multicast ; sauvegarde
  NAS : archive chiffrée, mauvais mot de passe, altération, troncature, chemins piégés, et
  avec `smbserver.py` d'impacket un vrai partage SMB 2 : envoi, rotation, restauration).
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

## Sauvegarde sur un NAS

Depuis 0.4.0, facultatif : une **archive chiffrée** des fichiers de l'application (données,
photos, documents) est déposée sur un **partage Windows (SMB 2/3)** du réseau de la maison :
NAS Synology, QNAP, box, PC. Les N dernières sont gardées (12 par défaut), les plus
anciennes effacées. À la demande, ou automatiquement à l'ouverture de l'appli quand c'est le
moment (même choix de fréquence que la sauvegarde locale), sur le Wi-Fi seulement : si le NAS
ne répond pas, nouvel essai à l'ouverture suivante.

- Chiffrement sur le téléphone avant l'envoi (AES-256-GCM par morceaux, clé tirée d'un mot
  de passe choisi par l'utilisateur) : le NAS ne voit qu'un fichier illisible, noms compris.
- Mots de passe (NAS et chiffrement) rangés chiffrés par une clé du coffre Android
  (`CoffreSauvegarde`), jamais renvoyés à la page.
- Restauration en deux passages : tout est vérifié avant d'écrire quoi que ce soit, et
  **rien n'est écrasé** (voir `PONT.md`).
- `SauvegardeReseau` ne dépend d'aucune classe Android ; seule dépendance : **smbj** (Apache 2.0)
  `implementation "com.hierynomus:smbj:0.13.0"` dans le `build.gradle` de l'hôte.

Intégrer : copier aussi `web/sauvegarde-reseau.js` et `.css`, créer le `PontSauvegarde`
(PONT.md), puis `NasSauvegarde.ouvrir(conteneur, {toast, appli, apresRestauration})` dans
l'écran voulu et `NasSauvegarde.auto({toast})` au démarrage. Aucune permission en plus.

## Sécurité

- Le serveur refuse toute sortie du dossier partagé (vérification par chemin canonique).
- **Protection simple** : personne n'entre sans le code QR ou le code à 6 chiffres. Les demandes sont signées, mais les
  fichiers passent en clair sur le Wi-Fi : bien chez soi, ou par Wi-Fi direct (déjà chiffré par WPA2).
- **Protection renforcée** : tout est chiffré et les deux écrans montrent les mêmes 6 chiffres. À prendre sur le Wi-Fi des
  autres. L'écran la conseille selon le réseau.
- **Ce qu'elle n'arrête pas** : la page elle-même arrive en HTTP. Quelqu'un qui tient le réseau et remplace la page en route
  pourrait la piéger. En cas de doute, passer par le Wi-Fi direct.
- Le FTP est éteint par défaut. Sans TLS, son mot de passe circule en clair : l'écran le dit.
- Fermeture automatique, appareils à déconnecter ou bannir, arrêt immédiat depuis la notification.
- Le partage ne survit pas à un arrêt du service : `START_NOT_STICKY`, pour ne jamais
  rouvrir un partage à l'insu de l'utilisateur.

## État

Voir `CHANGELOG.md`. Hors Android : `tests/lancer.sh`, tous réussis (le vrai partage SMB demande impacket). Le Wi-Fi direct n'a pas encore été essayé en vrai. Sur téléphone : à confirmer avec
l'application de test.
