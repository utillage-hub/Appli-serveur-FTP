# Le pont entre la page et le natif

La page appelle les méthodes dans `window.NB`, puis dans `window.NBTransfert` si `NB` ne
les a pas. `PontTransfert.java` les fournit toutes : l'exposer sous `NBTransfert` suffit.
Chaque méthode renvoie une chaîne (souvent du JSON) ou `null`. Sans pont, l'écran bascule
en mode « application Android nécessaire ».

| Méthode | Entrée | Sortie | Rôle |
|---|---|---|---|
| `ftpDispo()` | — | `"1"` | Le natif sait partager. |
| `ftpDemarrer(json)` | `{port, utilisateur, motDePasse, ecriture, localsend, alias, pin, accordAuto}`, et *0.6.0* `{ftp, tls, renforce, accord, minutes}` | `{ok:true}` ou `{ok:false, erreur}` | Ouvre le partage. |
| `ftpAppareil(json)` | `{id, quoi}` : `accepter`, `refuser`, `deconnecter`, `bannir` | — | Décide pour un appareil. *0.6.0* |
| `ftpAssocier(texte)` | code QR lu sur l'ordinateur | `"1"` ou `null` | Relie un ordinateur sans appareil photo. *0.6.0* |
| `ftpWifi(quoi)` | `ouvrir`, `fermer`, `reglage`, `apAutoriser`, `apOuvrir` | — | Wi-Fi direct, ou point d'accès d'Android. *0.6.0, 0.8.0* |
| `ftpRejoindre(json)` | `{ssid, motDePasse, url}` | `window.__ftRejoint({etat, texte})` | Rejoint le Wi-Fi d'un autre téléphone et ouvre sa page. États : `demande`, `relie`, `ouvert`, `manuel`, `erreur`, `ferme`. *0.8.0* |
| `ftpApercu(json)` | `{nom, page, max, jeton}` | `window.__ftpApercu({jeton, genre, pages, texte, suite, image})` | Aperçu d'un fichier du dossier, image en JPEG base64. *0.8.0* |
| `ftpMotDePasse()` | — | texte | Mot de passe au hasard. *0.6.0* |
| `ftpOublier(id)` | id d'une ligne, ou `""` pour tout | — | Retire de l'historique ; les fichiers restent. *0.7.0* |
| `ftpArreter()` | — | — | Ferme le partage et le service. |
| `ftpEtat()` | — | voir plus bas | État complet, relu toutes les 2,5 s. |
| `ftpTester()` | — | `[[ok, titre, détail], …]` | Le téléphone se connecte à lui-même (FTP et page). Bloque au plus 3 s. *Depuis 0.2.0.* |
| `ftpAjouter()` | — | — (rappel `__ftpAjout`) | Sélecteur de fichiers du système, copie dans le dossier partagé. |
| `ftpOuvrir(nom)` | nom de fichier | `"1"` ou `null` | Ouvre le fichier avec l'application du système. |
| `ftpPartager(nom)` | nom de fichier | — | Feuille de partage Android. |
| `ftpSupprimer(nom)` | nom de fichier | `"1"` ou `null` | Supprime du dossier partagé. |
| `ftpcLister(json)` | `{hote, port, utilisateur, motDePasse, chemin}` | — (rappel `__ftpc`) | Teste la connexion et liste le serveur distant. |
| `lsRechercher()` | — | — (rappel `__ls`) | Relance les annonces LocalSend et balaie le sous-réseau. *0.3.0* |
| `lsAjouter(ip)` | adresse IPv4 | — (rappel `__ls`) | Ajoute un appareil LocalSend par son adresse. *0.3.0* |
| `lsEnvoyer(json)` | `{empreinte, fichiers[], pin}` | — (rappel `__ls`) | Envoie les fichiers cochés à un appareil LocalSend. *0.3.0* |
| `lsRepondre(session, oui)` | identifiant, booléen | — | Accepte ou refuse une demande de réception. *0.3.0* |
| `ftpcEnvoyer(json)` | la même chose, plus `fichiers[]` (noms) | — (rappel `__ftpc`) | Dépose les fichiers cochés. |

## `ftpEtat()`

```
{ actif, port, portWeb, adresses[], dossier, prive, ecriture,
  recus, envoyes, erreur, manque[], fichiers[], journal[] }
```

- `fichiers[]` : `[{nom, taille, date}]`, `taille` à `-1` pour un dossier.
- `journal[]` : les 60 dernières lignes, la plus récente en tête.
- `transferts` : `[{id, sens: recu|envoye, nom, taille (-1 si inconnue), fait, qui, quand, etat: cours|fini|echec, raison}]`, le plus récent d'abord. *0.7.0*
- `acces` : `{renforce, code, secret, appareils:[{id, nom, ip, etat, chiffres, la}]}` ; `ap` (0.8.0) : `{possible, autorise, etat, raison}` ; `wifi` : `{possible, etat, nom, motDePasse, clients, raison}` ;
  `securite` : `ouvert`, `faible`, `protege`, `entreprise`, `inconnu` ; `fermeDans` : minutes, ou -1. *0.6.0*
- `connectes` : appareils qui ont la page ouverte en ce moment. *0.5.0*
- `erreur` : dernière raison d'échec (service refusé par Android, arrêt forcé), ou `null`. *0.2.0*
- `manque[]` : ce qui manque à l'application hôte, en phrases (manifeste, permission
  refusée). Vide si tout est en place. *0.2.0*
- `ecriture` : l'état réel du serveur, `null` s'il est fermé. *0.2.0*
- `ls` : `{active, actif, alias, port, empreinte, appareils[], demande}`. *0.3.0*
  - `active` : la compatibilité est cochée ; `actif` : elle tourne.
  - `appareils[]` : `[{empreinte, alias, ip, type, modele}]`.
  - `demande` : `{session, alias, ip, total, fichiers:[{nom, taille}]}` quand un appareil
    attend l'accord, sinon absent. Répondre avec `lsRepondre`.

## Rappels du natif vers la page

Les opérations longues ne bloquent pas : le natif rappelle la page.

- `window.__ftpAjout(k)` : `k` fichiers ajoutés, `0` si annulé, `-1` si impossible.
- `window.__ftpc(r)` :
  - `{ok:false, erreur}`
  - `{action:"liste", dossier, entrees:[{nom, dossier, taille}]}`
  - `{action:"progres", nom, fait, total}`
  - `{action:"fini", fait}`

- `window.__ls(r)` : *0.3.0*
  - `{ok:false, erreur, code}` (`code` 401 = PIN, 403 = refusé, 409 = occupé)
  - `{action:"attente", alias}` : l'autre appareil doit accepter
  - `{action:"progres", nom, fait, total}`, `{action:"fini", fait, alias}`
  - `{action:"recherche", trouves}`, `{action:"ajoute", alias}`

Les appels synchrones doivent rendre la main vite (ils tournent sur le fil du pont
JavaScript, pas sur le fil principal).

## Sauvegarde sur un NAS — `window.NBSauvegarde` *0.4.0*

Pont séparé, facultatif : `PontSauvegarde.java`, exposé sous `NBSauvegarde` (la page le
cherche aussi dans `NB`). L'hôte lui donne ses fichiers par une `SauvegardeReseau.Source`
(chemins relatifs), les dossiers à prendre et ceux à laisser :

```java
nas = new PontSauvegarde(this, webView, source, "Mes comptes", "mescomptes",
        Arrays.asList("donnees", "tickets"), Arrays.asList("donnees/sauvegardes/"));
webView.addJavascriptInterface(nas, "NBSauvegarde");
```

| Méthode | Entrée | Sortie | Rôle |
|---|---|---|---|
| `nasDispo()` | — | `"1"` | Le natif sait sauvegarder. |
| `nasReglages()` | — | voir plus bas | Réglages et état, **sans** les mots de passe. |
| `nasRegler(json)` | `{hote, partage, dossier, utilisateur, domaine, garder, cadence, mdpNas, mdpArchive, oublierMdpNas}` | `{ok:true}` ou `{ok:false, erreur}` | Enregistre. Un mot de passe absent ou vide reste inchangé ; `mdpArchive` fait 8 caractères au moins. |
| `nasOublier()` | — | `{ok:true}` | Efface réglages, mots de passe (et la clé du coffre) et journal. Les sauvegardes du NAS restent. |
| `nasTester()` | — | — (rappel `__nas`) | Se connecte, crée le dossier si besoin, écrit puis efface un petit fichier. |
| `nasEnvoyer(mode)` | `"main"` ou `"auto"` | — (rappel `__nas`) | Nouvelle sauvegarde, puis n'en garde que `garder`. En `auto`, sans réseau local : reportée sans essai. |
| `nasLister()` | — | — (rappel `__nas`) | Les sauvegardes du dossier, la plus récente en tête. |
| `nasRestaurer(nom, mdp)` | nom, mot de passe (vide : celui du coffre) | — (rappel `__nas`) | Vérifie toute l'archive, puis remet les fichiers **sans rien écraser**. |

Une seule opération à la fois : sinon `{ok:false, erreur:"Une opération est déjà en cours."}`.

### `nasReglages()`

```
{ hote, partage, dossier, utilisateur, domaine, garder, cadence:{n, unite, preset},
  appli, mdpNas, mdpArchive, derniere, essai, journal[], occupe, reseauLocal, racines[] }
```

- `mdpNas`, `mdpArchive` : vrai si un mot de passe est rangé (jamais sa valeur).
- `derniere` : date de la dernière sauvegarde réussie ; `essai` : du dernier envoi tenté.
- `journal[]` : 30 entrées au plus, `{date, etat, texte, nom?, fichiers?, taille?, duree?}`,
  `etat` = `ok`, `echec`, `reportee` ou `restauree`.
- `cadence` est rangée pour la page : c'est `sauvegarde-reseau.js` qui décide quand c'est le moment.

### Rappels `window.__nas(r)`

- `{action:"progres", pourcent, texte}` (deux par seconde au plus)
- `{action:"test", ok, erreur?}`
- `{action:"fini", nom, fichiers, taille, duree, effacees, auto}`
- `{action:"liste", sauvegardes:[{nom, taille, date}]}`
- `{action:"restauree", nom, remis, identiques, misDeCote[], dossier}` : un fichier absent du
  téléphone est remis à sa place ; un fichier différent est rangé dans
  `restauration/<date>/<chemin>` et listé dans `misDeCote` : à l'hôte de fusionner.
- `{action:"reportee", raison:"wifi"}`
- `{ok:false, action, erreur, auto}` : `action` = `test`, `envoi`, `liste` ou `restauration`.

### Format du fichier `.usave`

`USAVE001` · sel (16 octets) · itérations (entier, 210 000) · préfixe de nonce (8), puis des
morceaux de 1 Mo au plus : longueur (entier, bit de poids fort = dernier morceau) suivie de
AES-256-GCM(morceau). Nonce = préfixe ‖ numéro ; données associées = numéro ‖ « dernier ».
Clé = PBKDF2-HMAC-SHA256(mot de passe en UTF-8, sel, itérations). Dedans : un ZIP des fichiers
(photos et PDF rangés sans recompression). Un morceau modifié, déplacé ou manquant est refusé.

