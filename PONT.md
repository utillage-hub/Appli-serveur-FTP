# Le pont entre la page et le natif

La page appelle les méthodes dans `window.NB`, puis dans `window.NBTransfert` si `NB` ne
les a pas. `PontTransfert.java` les fournit toutes : l'exposer sous `NBTransfert` suffit.
Chaque méthode renvoie une chaîne (souvent du JSON) ou `null`. Sans pont, l'écran bascule
en mode « application Android nécessaire ».

| Méthode | Entrée | Sortie | Rôle |
|---|---|---|---|
| `ftpDispo()` | — | `"1"` | Le natif sait partager. |
| `ftpDemarrer(json)` | `{port, utilisateur, motDePasse, ecriture}` | `{ok:true}` ou `{ok:false, erreur}` | Ouvre le partage. |
| `ftpArreter()` | — | — | Ferme le partage et le service. |
| `ftpEtat()` | — | voir plus bas | État complet, relu toutes les 2,5 s. |
| `ftpTester()` | — | `[[ok, titre, détail], …]` | Le téléphone se connecte à lui-même (FTP et page). Bloque au plus 3 s. *Depuis 0.2.0.* |
| `ftpAjouter()` | — | — (rappel `__ftpAjout`) | Sélecteur de fichiers du système, copie dans le dossier partagé. |
| `ftpOuvrir(nom)` | nom de fichier | `"1"` ou `null` | Ouvre le fichier avec l'application du système. |
| `ftpPartager(nom)` | nom de fichier | — | Feuille de partage Android. |
| `ftpSupprimer(nom)` | nom de fichier | `"1"` ou `null` | Supprime du dossier partagé. |
| `ftpcLister(json)` | `{hote, port, utilisateur, motDePasse, chemin}` | — (rappel `__ftpc`) | Teste la connexion et liste le serveur distant. |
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

## Rappels du natif vers la page

Les opérations longues ne bloquent pas : le natif rappelle la page.

- `window.__ftpAjout(k)` : `k` fichiers ajoutés, `0` si annulé, `-1` si impossible.
- `window.__ftpc(r)` :
  - `{ok:false, erreur}`
  - `{action:"liste", dossier, entrees:[{nom, dossier, taille}]}`
  - `{action:"progres", nom, fait, total}`
  - `{action:"fini", fait}`

Les appels synchrones doivent rendre la main vite (ils tournent sur le fil du pont
JavaScript, pas sur le fil principal).
