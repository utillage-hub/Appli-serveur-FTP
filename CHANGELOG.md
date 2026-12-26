# Historique

## 0.8.0 — 26/12/2026
Demandé après les premiers essais sur téléphone.
- **Voir avant de télécharger** : vignettes dans la liste, puis photo, pages d'un PDF, image d'une vidéo ou début d'un texte en plein
  écran. C'est le téléphone qui dessine (`Apercu`, `ApercuAndroid`) : l'autre appareil ne reçoit qu'une image réduite, chiffrée en
  protection renforcée. Même aperçu dans l'application.
- **Rejoindre un autre téléphone** (`Rejoindre`, Android 10+) : un seul code relie l'application au Wi-Fi de l'autre et ouvre sa page.
  Le reste du téléphone garde son Internet. Avant Android 10, le nom et le mot de passe s'affichent pour le faire à la main.
- **Point d'accès allumé depuis l'application** (`PointAcces`), avec l'autorisation « Modifier les paramètres système ». Passe par des
  fonctions non officielles d'Android : possible sur Android 7 et avant, et 11 à 15 selon la marque ; retiré à partir d'Android 16. Sinon
  l'écran mène au réglage et continue dès que le point d'accès est allumé.
- Le code Wi-Fi contient aussi l'adresse de la page (champ `U:`, à nous) : un appareil photo ordinaire devrait l'ignorer.
- **Manifeste à compléter** : `CHANGE_NETWORK_STATE`, `WRITE_SETTINGS`, `android:usesCleartextTraffic="true"`. Sans eux, le reste marche
  et la vérification dit ce qui manque.
- La rubrique radio (LoRa, Meshtastic) sort du module : elle vit dans la Caisse.

Pas encore essayé sur de vrais téléphones : point d'accès, Rejoindre, dessin des PDF et des vidéos.

## 0.7.0 — 26/12/2026
- **Trois onglets** : Partager, **Transferts**, Réglages. Ce qui passe n'est plus mélangé à ce qui se règle.
- **Transferts** : en cours avec leur avancement, reçus et envoyés, par jour, avec l'appareil d'en face et l'heure. Un toucher
  pour ouvrir, partager ou retirer de la liste. Pastille sur l'onglet quand un fichier arrive.
- `Historique.java` : une seule liste pour la page, le FTP, LocalSend et l'envoi vers un serveur. 200 lignes, gardées dans le
  dossier privé de l'application, jamais visibles de l'autre appareil. Un transfert coupé reste marqué « Interrompu ».
- Appareils reliés : Déconnecter et Bannir apparaissent en touchant l'appareil. La protection se règle dans Réglages, et ne revient
  dans Partager que si le réseau le demande.
- Pont : `ftpEtat().transferts`, `ftpOublier(id)`. L'hôte n'a rien à changer.

## 0.6.0 — 26/12/2026
**Sécurité**, demandée après l'examen du 26/12. Chaque défaut a son essai (`tests/securite.py`, `tests/EssaiTransfert.java`).
- **Page de partage protégée** : on entre par le code QR (secret de 32 octets, neuf à chaque partage, jamais envoyé sur le
  réseau) ou par un code à 6 chiffres. Chaque demande est signée et ne peut pas être rejouée. 5 erreurs : bloqué 10 minutes.
- **Protection renforcée**, en option et conseillée selon le réseau : tout est chiffré (XSalsa20-Poly1305), les deux écrans
  montrent 6 chiffres à comparer, le code QR ne sert qu'une fois. Un ordinateur sans appareil photo affiche un code que le
  téléphone vient lire.
- **Appareils reliés** : accepter, déconnecter, bannir jusqu'à la fin du partage.
- **Dépôt par morceaux** : intact ou rien, coupé net par « Arrêter », 200 Mo toujours laissés libres. Refus des autres sites.
- **FTP éteint par défaut**, mot de passe tiré au hasard, TLS possible ou exigé, 5 essais, rien n'est jamais écrasé. Lecture
  seule réparée (renommer passait).
- **Fermeture automatique** après 15 minutes sans échange (réglable). Jamais par la 4G/5G ni un VPN.
- LocalSend : « accepter sans demander » exige un code PIN ; place libre vérifiée.

**Wi-Fi direct** : le téléphone crée son réseau, avec un code QR pour le rejoindre. Sans Internet ; avec Internet, l'écran mène au
point d'accès d'Android. Notification : « Arrêter le partage » et « Couper le Wi-Fi direct », sans adresse ni code.

Limites : la page arrive en HTTP. La protection renforcée arrête ceux qui écoutent ; quelqu'un capable de remplacer la page
en route, sur un réseau qu'il contrôle, resterait un risque. **Android : compilé, pas encore essayé sur un téléphone.**

À faire par l'hôte : permissions `CHANGE_WIFI_STATE`, `ACCESS_NETWORK_STATE`, `NEARBY_WIFI_DEVICES`, `ACCESS_FINE_LOCATION` et
`ACCESS_COARSE_LOCATION` (jusqu'à Android 12) pour le Wi-Fi direct ; fonction `ftLireCode(phrase)` (promesse du texte lu).

## 0.5.0 — 26/12/2026
- **Notification** : icône fixe (dossier et deux flèches) au lieu de la flèche animée d'Android, et bouton « Arrêter le
  partage » dans la barre.
- **Page de l'ordinateur** : la liste se met à jour toute seule (`/liste.json`, relue toutes les 2 s), les nouveaux
  fichiers sont signalés, dépôt par glisser-déposer avec progression. Elle dit quand le partage est arrêté et reprend seule.
- **Écran du téléphone** : partage ouvert = une ligne d'état ; le code se replie dès qu'un appareil est connecté
  (`connectes` dans `ftpEtat()`). « Ajouter des fichiers » passe en premier, réglages et serveur FTP distant repliés.
- Un fichier en cours de copie reste caché, un envoi coupé n'est plus gardé à moitié.

## 0.4.1 — 25/12/2026
Corrections d'affichage reprises de la Caisse à Outils (v1.26), pour qu'elles vivent dans le dépôt de référence.
- Sur téléphone, les tableaux larges de la base informatique se replient en fiches : chaque cellule garde son
  intitulé (`data-l`), plus rien ne déborde.
- Adresses, dossier partagé et messages longs passent à la ligne au lieu de sortir de l'écran.

## 0.4.0 — 05/12/2026

Sauvegarde chiffrée sur un NAS du réseau local (partage Windows SMB 2/3), facultative.

### Ajouté
- `SauvegardeReseau` (sans classe Android) : connexion SMB par **smbj**, archive ZIP chiffrée
  au fil de l'eau (AES-256-GCM par morceaux de 1 Mo, PBKDF2-HMAC-SHA256 à 210 000 tours,
  écrit à la main pour Android 7), envoi sous un nom provisoire puis renommage, rotation
  des N dernières, liste, restauration en deux passages (tout vérifier, puis écrire),
  chemins piégés refusés, adresse `\\NAS\partage\dossier` ou `smb://` comprise.
  Lecture du NAS par blocs bornés (certains serveurs coupent la connexion sur une lecture
  après la fin).
- `PontSauvegarde` (`window.NBSauvegarde`) : réglages, test, envoi à la demande ou
  automatique (reporté hors réseau local), liste, restauration sans rien écraser
  (fichiers différents rangés dans `restauration/<date>/`), journal de 30 entrées.
- `CoffreSauvegarde` : mots de passe chiffrés par une clé AndroidKeyStore.
- `web/sauvegarde-reseau.js` et `.css` : panneau complet (état, envoi avec progression,
  liste et restauration avec confirmation, fréquence, réglages avec contrôles de saisie,
  journal, oubli en deux appuis) et `NasSauvegarde.auto()` pour l'ouverture de l'appli.
- `tests/EssaiSauvegarde.java` : 28 essais, dont un vrai partage SMB 2 local (impacket).
- Appli de test : section « Sauvegarde sur un NAS » du dossier partagé.

### À savoir pour les hôtes
- Rien ne change pour le partage, le FTP et LocalSend : la sauvegarde est un pont à part.
- Nouvelle dépendance si on l'utilise : `com.hierynomus:smbj:0.13.0`. Aucune permission en plus.

## 0.3.0 — 05/12/2026

Compatibilité LocalSend (protocole v2.2), **réécrite en Java sans dépendance** : le module
reste indépendant, LocalSend n'est qu'une couche en plus, désactivable dans les réglages.

### Ajouté
- `LocalSend` : serveur de réception HTTPS (`/register`, `/info`, `/prepare-upload`,
  `/upload`, `/cancel`), découverte multicast (224.0.0.167:53317, annonce et réponse),
  balayage du sous-réseau en secours, ajout d'un appareil par son adresse, envoi.
- Accord de l'utilisateur avant chaque réception (refus automatique au bout de 2 min),
  PIN facultatif (5 essais), vérification SHA-256 de chaque fichier reçu, une seule
  réception à la fois (409), lecture seule respectée.
- `IdentiteTls` : clé RSA-2048 et certificat X.509 auto-signé encodés à la main, gardés
  dans le dossier privé de l'appli (jamais dans le dossier partagé) : l'empreinte reste
  stable. TLS mutuel comme l'appli officielle (empreinte = SHA-256 du certificat, en
  hexadécimal majuscule ; l'empreinte annoncée doit être celle du certificat).
- `Json` : lecture et écriture JSON sans org.json, pour que tout s'essaie hors Android.
- Pont : `lsRechercher`, `lsAjouter`, `lsEnvoyer`, `lsRepondre`, rappel `__ls` ;
  `ftpDemarrer` accepte `localsend`, `alias`, `pin`, `accordAuto` ; `ftpEtat` renvoie `ls`.
- Écran : bloc « Appareils LocalSend à proximité » (envoi des fichiers cochés), carte
  « … veut t'envoyer » avec Accepter / Refuser, réglages LocalSend, ligne LocalSend dans
  la vérification et dans l'auto-test.
- `tests/EssaiLocalSend.java` : 23 essais (deux et trois pairs en TLS mutuel, multicast).
  Conformité vérifiée aussi avec openssl (certificat, TLS 1.2 et 1.3) et curl (TLS mutuel,
  envoi découpé « chunked »).

### À savoir pour les hôtes
- Nouvelle permission dans le manifeste : `CHANGE_WIFI_MULTICAST_STATE` (sinon Android
  jette les annonces : les autres appareils ne voient pas le téléphone tout seuls). Son
  absence est signalée en rouge par la vérification.
- Port 53317 : si l'appli LocalSend officielle tourne sur le même téléphone, elle l'occupe
  et la compatibilité ne démarre pas (le journal le dit).
- Aucun changement cassant : un hôte en 0.2.0 continue de marcher.

## 0.2.0 — 28/11/2026

Objectif : que le partage marche sur téléphone, et que la vérification dise pourquoi
quand il ne marche pas.

### Corrigé
- Android 14+ : si le service était refusé (`FOREGROUND_SERVICE_DATA_SYNC` ou
  `foregroundServiceType` absents), il s'arrêtait sans rien dire et les serveurs restaient
  ouverts. Le refus est maintenant rattrapé, tout est refermé et la raison s'affiche.
- `ServiceFtp.ouvrir()` referme les serveurs si `startForegroundService` échoue.
- `onTimeout()` géré (Android 14 et 15+) : arrêt propre et message.
- Écran : les deux modes (« Partager » et « Déposer ») s'affichaient ensemble quand l'hôte
  n'avait pas de règle `[hidden]`. L'adresse se coupait au milieu du port à 320 px.
  L'icône de fichier de l'animation sortait par le coin.
- Commentaire d'usage de `ServeurWeb` : bon nom de package.
- `README.md` : le service doit être déclaré avec `foregroundServiceType="dataSync"`.
- `PONT.md` décrivait un client synchrone et un champ `noms[]` : il décrit maintenant les
  rappels `__ftpc` / `__ftpAjout` réellement utilisés.

### Ajouté
- `PontTransfert` : toutes les méthodes du pont, prêtes à l'emploi (exposé sous
  `NBTransfert`). `FournisseurFichiers` : ouvrir et partager sans androidx.
- `ftpEtat()` : champs `manque[]` (relecture du manifeste installé et des permissions
  accordées), `erreur`, `ecriture`. Nouvelle méthode `ftpTester()` : le téléphone se
  connecte à lui-même pour séparer « problème de code » et « problème de réseau ».
- `transfert.js` cherche le pont dans `NB` puis `NBTransfert` (compatible avec les hôtes
  existants).
- `tests/` : 16 essais hors Android, `tests/lancer.sh`.
- `demo/` : application Android de test, signée avec une clé de test du dépôt.

### À savoir pour les hôtes
Aucun changement cassant : un hôte en 0.1.0 avec son propre `NB` continue de marcher.
Il doit en revanche corriger son manifeste (type `dataSync` du service, permission
`FOREGROUND_SERVICE_DATA_SYNC`) et déclarer `FournisseurFichiers` s'il utilise `PontTransfert`.

## 0.1.0 — 28/11/2026

Première version du module, extraite de la Caisse à Outils (v1.18 à v1.20).

- Serveur FTP passif sans dépendance Android (`ServeurFtp`), page de partage HTTP
  (`ServeurWeb`), service de premier plan (`ServiceFtp`), client FTP (`ClientFtp`).
- Écran web : code QR (`qr.js`), parcours, liste, client, vérification point par point.
- Essayé hors Android uniquement. **Fonctionnement sur téléphone réel non confirmé.**

Défauts connus à cette version : corrigés en 0.2.0.
