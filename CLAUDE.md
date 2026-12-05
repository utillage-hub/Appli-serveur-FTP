# Module transfert de fichiers — consignes

Module commun aux applications Android du projet (Caisse à Outils, Mes comptes, …).
Même modèle que `utillage-hub/outil-debogage` : **un seul dépôt de référence**, chaque
application en intègre une copie figée, aucune variante propre à une application.

## Règles
- Toute correction se fait ici, puis est recopiée dans chaque application.
- Le numéro est dans `VERSION` (semver), l'historique dans `CHANGELOG.md`.
- Chaque application note la version qu'elle embarque (`VERSION_TRANSFERT`).
- La frontière avec l'hôte tient en trois points, à garder stables :
  1. le manifeste (permissions + déclaration de `ServiceFtp`, voir `README.md`) ;
  2. le pont `window.NB` décrit dans `PONT.md` ;
  3. les variables CSS de couleur de l'hôte.
  Changer l'un d'eux = version majeure, et le noter dans `CHANGELOG.md`.
- `ServeurFtp` et `ClientFtp` ne doivent dépendre d'aucune classe Android (essais sur poste).
- Les essais vont dans `tests/` et doivent pouvoir se relancer.
- LocalSend : **compatible, mais indépendant**. Le protocole est réécrit ici (`LocalSend`,
  `IdentiteTls`, `Json`), sans code ni bibliothèque LocalSend, et reste désactivable. Le
  partage par navigateur (QR, HTTP) et le FTP restent le cœur. `LocalSend`, `IdentiteTls`
  et `Json` ne dépendent d'aucune classe Android.

## Intégrer dans une application
Voir `README.md`, section « Intégrer dans un projet ».
