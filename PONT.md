# Le pont entre la page et le natif

La page appelle `window.NB`. Chaque méthode renvoie une chaîne (souvent du JSON) ou `null`.
Si `window.NB` n'existe pas, l'écran bascule en mode « application Android nécessaire ».

| Méthode | Entrée | Sortie | Rôle |
|---|---|---|---|
| `ftpDispo()` | — | `"1"` ou `null` | Le natif sait partager. |
| `ftpDemarrer(json)` | `{port, utilisateur, motDePasse, ecriture}` | `{ok:true}` ou `{ok:false, erreur}` | Ouvre le partage. |
| `ftpArreter()` | — | — | Ferme le partage et le service. |
| `ftpEtat()` | — | `{actif, port, portWeb, adresses[], dossier, fichiers[], journal[], recus, envoyes}` | État complet, relu toutes les 2,5 s. |
| `ftpAjouter()` | — | — | Ouvre le sélecteur de fichiers du système et copie dans le dossier partagé. |
| `ftpOuvrir(nom)` | nom de fichier | `"1"` ou `null` | Ouvre le fichier avec l'application du système. |
| `ftpPartager(nom)` | nom de fichier | — | Feuille de partage Android. |
| `ftpSupprimer(nom)` | nom de fichier | `"1"` ou `null` | Supprime du dossier partagé. |
| `ftpcLister(json)` | `{hote, port, utilisateur, motDePasse, chemin}` | `{ok, erreur, fichiers[]}` | Teste la connexion et liste le serveur distant. |
| `ftpcEnvoyer(json)` | la même chose, plus `noms[]` | `{ok, erreur, envoyes}` | Dépose les fichiers cochés. |

Les appels sont **synchrones** : ils doivent rendre la main vite. Les transferts longs se
font dans un fil d'exécution côté natif, et la page lit l'avancement dans `ftpEtat()`.

`fichiers[]` : `[{nom, taille, date}]`. `journal[]` : les 60 dernières lignes, la plus
récente en tête.
