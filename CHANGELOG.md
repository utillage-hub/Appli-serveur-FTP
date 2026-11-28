# Historique

## 0.1.0 — 28/11/2026

Première version du module, extraite de la Caisse à Outils (v1.18 à v1.20).

- Serveur FTP passif sans dépendance Android (`ServeurFtp`), page de partage HTTP
  (`ServeurWeb`), service de premier plan (`ServiceFtp`), client FTP (`ClientFtp`).
- Écran web : code QR (`qr.js`), parcours, liste, client, vérification point par point.
- Essayé hors Android uniquement. **Fonctionnement sur téléphone réel non confirmé.**

### Connu, à corriger
- `FOREGROUND_SERVICE_DATA_SYNC` absente du manifeste de l'hôte → `SecurityException`
  au démarrage du service sur Android 14+.
- `POST_NOTIFICATIONS` à demander à l'exécution sur Android 13+.
- `ServiceFtp.ouvrir()` : les serveurs restent ouverts si `startForegroundService` échoue.
- `onTimeout()` non géré (limite des services `dataSync` sur Android 15+).
- Commentaire d'usage de `ServeurWeb` : mauvais nom de package.
