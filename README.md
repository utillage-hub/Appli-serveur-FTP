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
  ServeurFtp.java    serveur FTP passif, sans dépendance, avec un main() pour l'essayer sur un poste
  ServeurWeb.java    serveur HTTP minimal : la page de partage, dépôt en multipart, téléchargement
  ServiceFtp.java    service de premier plan Android : garde le partage en vie, tient le WifiLock
  ClientFtp.java     client FTP passif : LIST, MLSD, STOR, reprise
web/
  qr.js              encodeur de code QR écrit à la main (mode octet, correction M, versions 1 à 10)
  transfert.js       l'écran : parcours en trois étapes, QR, liste des fichiers, client, vérification
  transfert.css      les styles, qui reprennent les variables de couleur du projet hôte
PONT.md              le contrat entre la page et le natif : les méthodes que l'hôte doit exposer
```

## Intégrer dans un projet

1. Copier `java/fr/utillage/transfert/` dans les sources Android, ou changer le `package`
   pour celui du projet.
2. Au démarrage de l'activité : `ServiceFtp.ecranHote(MonActivite.class);` pour que la
   notification ramène au bon écran. Sans cet appel, elle ouvre l'écran de lancement.
3. Exposer le pont JavaScript décrit dans `PONT.md` sous le nom `window.NB`.
4. Dans la page : inclure `qr.js`, `transfert.js`, `transfert.css`, puis appeler
   `view.append(el(ftCard())); ftBind(view);`
5. Déclarer dans le manifeste : `INTERNET`, `ACCESS_WIFI_STATE`, `FOREGROUND_SERVICE`,
   `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS`, et le service `ServiceFtp`.

Dans un artifact ou un site, sans pont natif, l'écran se charge et explique qu'il faut
l'application : aucun partage réseau n'est possible depuis une page web.

## Essayer sans Android

```bash
javac -d /tmp/tf java/fr/utillage/transfert/ServeurFtp.java java/fr/utillage/transfert/ClientFtp.java
java -cp /tmp/tf fr.utillage.transfert.ServeurFtp /un/dossier 2121 caisse outils
```

`ServeurFtp` et `ClientFtp` ne dépendent d'aucune classe Android : ils se compilent et
s'exécutent sur un poste de travail, ce qui permet d'essayer le protocole pour de bon.

## Sécurité

- Le serveur refuse toute sortie du dossier partagé (vérification par chemin canonique).
- Identifiant et mot de passe vides ouvrent le partage à tout le monde sur le réseau :
  c'est annoncé dans l'écran.
- Rien n'est chiffré : c'est un partage de réseau local, pas un transfert sur Internet.
- Le partage ne survit pas à un arrêt du service : `START_NOT_STICKY`, pour ne jamais
  rouvrir un partage à l'insu de l'utilisateur.

## État

Le serveur, le client et la page web ont été essayés hors Android (aller-retour de 3 Mo,
envoi de 4 Mo en multipart, noms accentués, sortie du dossier refusée, 68 codes QR décodés
avec OpenCV). **Le fonctionnement sur un téléphone réel reste à confirmer** : c'est le
premier chantier de ce dépôt.
