# Le pont entre la page et le natif

La page appelle les méthodes dans `window.NB`, puis dans `window.NBTransfert` si `NB` ne
les a pas. `PontTransfert.java` les fournit toutes : l'exposer sous `NBTransfert` suffit.
Chaque méthode renvoie une chaîne (souvent du JSON) ou `null`. Sans pont, l'écran bascule
en mode « application Android nécessaire ».

| Méthode | Entrée | Sortie | Rôle |
|---|---|---|---|
| `ftpDispo()` | — | `"1"` | Le natif sait partager. |
| `ftpDemarrer(json)` | `{port, utilisateur, motDePasse, ecriture, localsend, alias, pin, accordAuto}` | `{ok:true}` ou `{ok:false, erreur}` | Ouvre le partage. |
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
