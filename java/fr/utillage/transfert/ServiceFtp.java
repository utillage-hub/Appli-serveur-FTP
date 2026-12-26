package fr.utillage.transfert;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedList;
import java.util.List;

/**
 * Garde le serveur FTP en vie tant que le partage est ouvert, même écran éteint ou
 * application en arrière-plan. Android exige pour cela un service de premier plan,
 * c'est-à-dire une notification visible : c'est aussi ce qui permet à l'utilisateur
 * de voir d'un coup d'œil que son téléphone est en train de partager un dossier.
 */
public class ServiceFtp extends Service {

    private static final String CANAL = "transfert";
    private static final int NOTIF = 4201;
    private static final String ARRETER = "fr.utillage.transfert.ARRETER", COUPER_WIFI = "fr.utillage.transfert.COUPER_WIFI";   // boutons de la notification

    private static ServeurFtp serveur;
    private static ServeurWeb web;          // page de partage : c'est elle que vise le code QR
    private static File dossier;
    private static volatile String erreur;  // dernière raison d'échec, lisible par l'écran
    private static final LinkedList<String> journal = new LinkedList<String>();

    private WifiManager.WifiLock verrouWifi;
    private WifiManager.MulticastLock verrouMulticast;   // sans lui, Android jette les annonces LocalSend

    // ---------- LocalSend (compatibilité, désactivable) ----------
    private static volatile LocalSend ls;
    private static volatile boolean lsActif = true, lsAuto = false;
    private static volatile String lsAlias, lsPin;

    /** Réglages LocalSend, pris en compte à la prochaine ouverture du partage. */
    public static void reglerLocalSend(boolean actif, String alias, String pin, boolean accordAuto) {
        lsActif = actif;
        lsAlias = alias == null || alias.trim().isEmpty() ? null : alias.trim();
        lsPin = pin == null || pin.trim().isEmpty() ? null : pin.trim();
        lsAuto = accordAuto && lsPin != null;     // accepter sans demander : seulement si un code protège l'entrée
    }
    public static LocalSend localSend() { return ls; }
    public static boolean localSendActif() { return lsActif; }
    public static String aliasParDefaut() {
        return lsAlias != null ? lsAlias : (Build.MODEL != null && !Build.MODEL.isEmpty() ? Build.MODEL : "Téléphone");
    }

    /** Activité à ouvrir quand on touche la notification. L'application hôte la renseigne
     *  une fois au démarrage : le module ne connaît pas les écrans du projet qui l'accueille. */
    private static Class<?> ecranHote;
    public static void ecranHote(Class<?> c) { ecranHote = c; }

    // ---------- accès depuis l'activité ----------

    public static boolean actif() { return web != null && web.tourne() || serveur != null && serveur.tourne(); }
    private static volatile long fermeMs = 15 * 60000L, ouvertLe;
    private static volatile ServiceFtp vivant;
    /** Minutes restantes avant la fermeture automatique, -1 si elle est désactivée. */
    public static int fermeDans() { if (fermeMs <= 0 || !actif()) return -1; return (int) Math.max(0, (fermeMs - (System.currentTimeMillis() - derniereActivite()) + 59999) / 60000); }
    private static long derniereActivite() { long a = ouvertLe; ServeurWeb w = web; ServeurFtp f = serveur; if (w != null) a = Math.max(a, w.activite()); if (f != null) a = Math.max(a, f.activite()); return Math.max(a, touche); }
    private static volatile long touche;
    /** L'utilisateur se sert du partage depuis le téléphone (ajout de fichier…) : la fermeture automatique repart de zéro. */
    public static void activite() { touche = System.currentTimeMillis(); }
    public static Acces acces() { ServeurWeb w = web; return w == null ? null : w.acces(); }
    /** Coupe un appareil et refuse son adresse partout : page, FTP et LocalSend. */
    public static void bannir(String id) { ServeurWeb w = web; if (w == null) return; String ip = w.acces().bannir(id); if (ip == null) return; w.couper(ip); if (serveur != null) serveur.bannir(ip); if (ls != null) ls.bannir(ip); noter("Appareil banni : " + ip + "."); }
    static void wifiChange() { ServiceFtp v = vivant; if (v != null) v.rafraichirNotification(); }

    /** Ce que l'utilisateur a choisi à l'ouverture. */
    public static final class Choix { public int port = 2121, minutes = 15; public String utilisateur = "", motDePasse = ""; public boolean ecriture = true, renforce, accord, ftp, tls; }
    public static ServeurFtp serveur() { return serveur; }
    public static ServeurWeb web() { return web; }
    public static int portWeb() { return web != null && web.tourne() ? web.port() : 0; }
    public static File dossier() { return dossier; }
    /** Dernière erreur (service refusé par Android, arrêt forcé…), ou null. */
    public static String erreur() { return erreur; }

    public static List<String> journal() {
        synchronized (journal) { return new ArrayList<String>(journal); }
    }

    static void noter(String t) {
        synchronized (journal) {
            journal.addFirst(t);
            while (journal.size() > 60) journal.removeLast();
        }
    }

    private static void fermerServeurs() {
        LocalSend l = ls;
        ls = null;
        if (l != null) l.arreter();
        if (web != null) { web.arreter(); web = null; }
        if (serveur != null) { serveur.arreter(); serveur = null; }
    }

    /** Ouvre le partage. Lève une IOException si le port est pris, le dossier inaccessible,
     *  ou si Android refuse le service de premier plan. Dans ce cas, rien ne reste ouvert. */
    public static void ouvrir(final Context c, File racine, final Choix x) throws IOException {
        fermerServeurs();
        synchronized (journal) { journal.clear(); }
        erreur = null; ouvertLe = System.currentTimeMillis(); fermeMs = x.minutes * 60000L;
        List<String> manque = manques(c);
        if (!manque.isEmpty()) noter("Attention : " + manque.get(0));
        File[] restes = racine.listFiles(); if (restes != null) for (File f : restes) if (f.getName().startsWith(".") && f.getName().endsWith(".partiel")) f.delete();   // copies coupées une fois précédente
        ServeurFtp.Journal j = new ServeurFtp.Journal() { public void ligne(String t) { noter(t); } };
        ServeurWeb w = new ServeurWeb(racine, x.port + 1, x.ecriture, j, new Acces(x.renforce, x.accord)).apercu(ApercuAndroid.UN);
        w.demarrer();                       // échoue ici si le port est déjà pris : rien n'est démarré
        web = w; dossier = racine;
        // le FTP n'est ouvert que si on l'a demandé, et jamais sans mot de passe
        if (x.ftp) try {
            if (x.motDePasse.length() < 6) throw new IOException("mot de passe trop court");
            ServeurFtp s = new ServeurFtp(racine, x.port, x.utilisateur, x.motDePasse, x.ecriture, j);
            try { s.tls(IdentiteTls.chargerOuCreer(new File(c.getFilesDir(), "localsend")).contexteServeur().getSocketFactory(), x.tls || x.renforce); } catch (Exception e) { if (x.tls || x.renforce) throw new IOException("chiffrement indisponible"); }
            s.demarrer(); serveur = s;
        } catch (IOException e) { serveur = null; noter("FTP indisponible : " + e.getMessage() + "."); }
        ServeurWeb s = w; File r = racine; boolean ecriture = x.ecriture;
        if (lsActif) demarrerLocalSend(c.getApplicationContext(), s, r, ecriture);
        try {
            Intent i = new Intent(c, ServiceFtp.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
        } catch (Exception e) {             // ForegroundServiceStartNotAllowedException, SecurityException…
            fermerServeurs();
            erreur = "Android a refusé le service de partage : " + e.getClass().getSimpleName()
                    + (e.getMessage() != null ? " — " + e.getMessage() : "");
            noter(erreur);
            throw new IOException(erreur);
        }
    }

    /** La première fois, la clé RSA se génère (1 à 3 s sur un téléphone) : hors du fil appelant. */
    private static void demarrerLocalSend(final Context app, final ServeurWeb proprietaire, final File racine, final boolean ecriture) {
        new Thread(new Runnable() { public void run() {
            try {
                IdentiteTls id = IdentiteTls.chargerOuCreer(new File(app.getFilesDir(), "localsend"));   // hors du dossier partagé
                String marque = Build.MANUFACTURER == null || Build.MANUFACTURER.isEmpty() ? null
                        : Build.MANUFACTURER.substring(0, 1).toUpperCase() + Build.MANUFACTURER.substring(1);
                LocalSend l = new LocalSend(racine, id, aliasParDefaut(), new ServeurFtp.Journal() {
                    public void ligne(String t) { noter(t); }
                }).modele(marque).type("mobile").pin(lsPin).accordAuto(lsAuto).ecriture(ecriture);
                l.demarrer();
                if (web != proprietaire) { l.arreter(); return; }   // partage refermé pendant le démarrage
                ls = l;
            } catch (Exception e) {
                noter("LocalSend indisponible : " + (e.getMessage() != null ? e.getMessage() : e.toString())
                        + (e instanceof java.net.BindException ? " (port 53317 pris : l'appli LocalSend est-elle ouverte sur ce téléphone ?)" : ""));
            }
        }}, "transfert-localsend").start();
    }

    public static void fermer(Context c) {
        fermerServeurs(); WifiDirect.arreter(); PointAcces.arreter(c);
        try { c.stopService(new Intent(c, ServiceFtp.class)); } catch (Exception ignore) { }
    }

    /** Adresses IPv4 de l'appareil sur le réseau local, la plus probable en premier. */
    public static List<String> adresses() {
        List<String> direct = new ArrayList<String>(), wifi = new ArrayList<String>(), autres = new ArrayList<String>();
        try {
            Enumeration<NetworkInterface> cartes = NetworkInterface.getNetworkInterfaces();
            while (cartes != null && cartes.hasMoreElements()) {
                NetworkInterface n = cartes.nextElement();
                String nom = n.getName() == null ? "" : n.getName();
                if (!n.isUp() || n.isLoopback() || Reseau.interdite(nom)) continue;
                Enumeration<InetAddress> ips = n.getInetAddresses();
                while (ips.hasMoreElements()) {
                    InetAddress a = ips.nextElement();
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress() || a.isLinkLocalAddress()) continue;
                    if (nom.startsWith("p2p") && WifiDirect.ouvert() || nom.matches("(ap|softap|swlan|wigig|wlan[1-9]).*")) direct.add(a.getHostAddress());     // le réseau que ce téléphone crée d'abord
                    else if (nom.startsWith("wlan") || nom.startsWith("ap") || nom.startsWith("swlan")) wifi.add(a.getHostAddress());
                    else autres.add(a.getHostAddress());
                }
            }
        } catch (Exception ignore) { }
        direct.addAll(wifi); direct.addAll(autres);
        return direct.isEmpty() ? Collections.<String>emptyList() : direct;
    }

    // ---------- ce que l'application hôte a oublié ----------

    /**
     * Ce qui manque à l'application hôte pour que le partage marche, en phrases lisibles.
     * Vide si tout est en place. Regarde le manifeste réellement installé, pas la doc.
     */
    public static List<String> manques(Context c) {
        List<String> m = new ArrayList<String>();
        try {
            PackageManager pm = c.getPackageManager();
            PackageInfo pi = pm.getPackageInfo(c.getPackageName(), PackageManager.GET_PERMISSIONS);
            List<String> dec = pi.requestedPermissions == null ? new ArrayList<String>()
                    : Arrays.asList(pi.requestedPermissions);
            exige(m, dec, Manifest.permission.INTERNET, 1, "sans elle, aucun serveur ne peut ouvrir de port");
            exige(m, dec, Manifest.permission.ACCESS_WIFI_STATE, 1, "sans elle, le Wi-Fi n'est pas tenu éveillé");
            exige(m, dec, "android.permission.FOREGROUND_SERVICE", 28, "Android refuse de démarrer le service");
            exige(m, dec, "android.permission.FOREGROUND_SERVICE_DATA_SYNC", 34, "Android 14+ arrête le service dès son démarrage");
            exige(m, dec, "android.permission.POST_NOTIFICATIONS", 33, "la notification du partage reste invisible");
            exige(m, dec, "android.permission.CHANGE_NETWORK_STATE", 29, "impossible de rejoindre le Wi-Fi d'un autre téléphone");
            exige(m, dec, "android.permission.WRITE_SETTINGS", 1, "l'appli ne peut pas allumer le point d'accès elle-même");
            if (lsActif) exige(m, dec, "android.permission.CHANGE_WIFI_MULTICAST_STATE", 1, "les appareils LocalSend ne trouvent pas ce téléphone tout seuls");
            if (Build.VERSION.SDK_INT >= 33 && dec.contains("android.permission.POST_NOTIFICATIONS")
                    && c.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
                m.add("Notifications refusées pour cette application : le partage marche, mais sa notification est cachée. À autoriser dans les réglages d'Android.");
            }
            try {
                ServiceInfo si = pm.getServiceInfo(new ComponentName(c, ServiceFtp.class), 0);
                if (Build.VERSION.SDK_INT >= 29 && (si.getForegroundServiceType() & ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) == 0) {
                    m.add("Manifeste : le service ServiceFtp n'a pas android:foregroundServiceType=\"dataSync\". Android 14+ refuse de le démarrer.");
                }
            } catch (PackageManager.NameNotFoundException e) {
                m.add("Manifeste : le service fr.utillage.transfert.ServiceFtp n'est pas déclaré. Le partage s'ouvre puis s'arrête aussitôt.");
            }
        } catch (Exception e) {
            m.add("Impossible de relire le manifeste : " + e);
        }
        return m;
    }

    private static void exige(List<String> m, List<String> dec, String perm, int depuis, String pourquoi) {
        if (Build.VERSION.SDK_INT >= depuis && !dec.contains(perm)) {
            m.add("Manifeste : permission " + perm.substring(perm.lastIndexOf('.') + 1) + " absente — " + pourquoi + ".");
        }
    }

    // ---------- auto-test : le téléphone se connecte à lui-même ----------

    /**
     * Ouvre une connexion vers sa propre adresse Wi-Fi, comme le ferait l'appareil d'en face.
     * Si ça passe ici mais pas depuis l'ordinateur, le code est hors de cause : c'est le
     * réseau (isolation Wi-Fi de la box, réseau invité, pare-feu). À appeler hors du fil
     * principal : chaque essai attend au plus 1,5 s.
     * Renvoie des lignes "1|titre|détail" (réussi) ou "0|titre|détail" (échoué).
     */
    public static List<String> autoTest() {
        List<String> r = new ArrayList<String>();
        List<String> ad = adresses();
        if (!actif()) { r.add("0|Connexion à soi-même|Le partage est fermé."); return r; }
        if (ad.isEmpty()) { r.add("0|Connexion à soi-même|Aucune adresse Wi-Fi."); return r; }
        String ip = ad.get(0);
        if (serveur != null) r.add(essai(ip, serveur.port(), null, "220", "Serveur FTP (" + ip + ":" + serveur.port() + ")"));
        if (portWeb() > 0) {
            r.add(essai(ip, portWeb(), "GET / HTTP/1.0\r\nHost: " + ip + "\r\n\r\n", "HTTP/1.", "Page navigateur (" + ip + ":" + portWeb() + ")"));
        }
        if (lsActif) {
            LocalSend l = ls;
            String t = "LocalSend (" + ip + ":" + LocalSend.PORT + ")";
            if (l == null) r.add("0|" + t + "|Pas démarré : regarde le journal.");
            else {
                Socket s = new Socket();
                try { s.connect(new InetSocketAddress(ip, l.port()), 1500); r.add("1|" + t + "|Port ouvert, « " + l.alias() + " » visible des autres appareils LocalSend."); }
                catch (Exception e) { r.add("0|" + t + "|Injoignable depuis le téléphone lui-même : " + e.getMessage()); }
                finally { try { s.close(); } catch (IOException ignore) { } }
            }
        }
        return r;
    }

    private static String essai(String ip, int port, String envoi, String attendu, String titre) {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(ip, port), 1500);
            s.setSoTimeout(1500);
            if (envoi != null) { OutputStream o = s.getOutputStream(); o.write(envoi.getBytes("UTF-8")); o.flush(); }
            InputStream in = s.getInputStream();
            byte[] b = new byte[64];
            int n = in.read(b);
            String lu = n > 0 ? new String(b, 0, n, "UTF-8") : "";
            if (lu.startsWith(attendu)) return "1|" + titre + "|Répond correctement.";
            return "0|" + titre + "|Réponse inattendue : " + lu.trim();
        } catch (Exception e) {
            return "0|" + titre + "|Injoignable depuis le téléphone lui-même : " + e.getMessage();
        } finally {
            try { s.close(); } catch (IOException ignore) { }
        }
    }

    // ---------- cycle de vie du service ----------

    @Override
    public int onStartCommand(Intent intent, int drapeaux, int id) {
        if (intent != null && ARRETER.equals(intent.getAction())) {   // « Arrêter le partage » depuis la barre de notification
            noter("Partage arrêté depuis la notification.");
            fermerServeurs(); WifiDirect.arreter(); PointAcces.arreter(this);
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && COUPER_WIFI.equals(intent.getAction())) { noter("Wi-Fi direct coupé depuis la notification."); WifiDirect.arreter(); rafraichirNotification(); return START_NOT_STICKY; }
        vivant = this; veille.removeCallbacks(surveille); veille.postDelayed(surveille, 20000);
        if (!demarrerNotification()) return START_NOT_STICKY;
        try {
            WifiManager w = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (w != null) {
                verrouWifi = w.createWifiLock(Build.VERSION.SDK_INT >= 29 ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                        : WifiManager.WIFI_MODE_FULL_HIGH_PERF, "transfert:ftp");
                verrouWifi.setReferenceCounted(false);
                verrouWifi.acquire();
                if (lsActif) {
                    try {
                        verrouMulticast = w.createMulticastLock("transfert:localsend");
                        verrouMulticast.setReferenceCounted(false);
                        verrouMulticast.acquire();
                    } catch (SecurityException e) {
                        noter("LocalSend : permission CHANGE_WIFI_MULTICAST_STATE absente, découverte automatique limitée.");
                    }
                }
            }
        } catch (Exception ignore) { }
        return START_NOT_STICKY;      // si Android nous arrête, on ne relance pas un partage à l'insu de l'utilisateur
    }

    private final android.os.Handler veille = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable surveille = new Runnable() { public void run() {
        if (vivant != ServiceFtp.this || !actif()) return;
        if (fermeMs > 0 && System.currentTimeMillis() - derniereActivite() > fermeMs) {
            erreur = "Partage refermé tout seul après " + fermeMs / 60000 + " minutes sans échange."; noter(erreur);
            fermerServeurs(); WifiDirect.arreter(); stopForeground(true); stopSelf(); return;
        }
        rafraichirNotification(); veille.postDelayed(this, 20000);
    } };
    private String affiche = "";
    private void rafraichirNotification() {
        if (!actif()) return; String cle = etatCourt() + WifiDirect.etat(); if (cle.equals(affiche)) return; affiche = cle;
        try { ((NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).notify(NOTIF, notification()); } catch (RuntimeException ignore) { }
    }
    /** Pas d'adresse ni de code ici : la notification se lit sur l'écran verrouillé. */
    private static String etatCourt() {
        Acces a = acces(); int n = 0, att = 0; if (a != null) for (Acces.Appareil x : a.appareils()) if (Acces.ATTENTE.equals(x.etat)) att++; else n++;
        return (att > 0 ? "Un appareil attend ton accord" : n == 0 ? "Aucun appareil relié" : n == 1 ? "1 appareil relié" : n + " appareils reliés") + (WifiDirect.ouvert() ? " · Wi-Fi direct ouvert" : "");
    }

    /** Passe le service au premier plan. Faux si Android refuse : tout est alors refermé. */
    private boolean demarrerNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26 && nm != null) {
                NotificationChannel canal = new NotificationChannel(CANAL, "Transfert de fichiers", NotificationManager.IMPORTANCE_LOW);
                canal.setDescription("Affiché pendant qu'un dossier est partagé sur le réseau local.");
                canal.setShowBadge(false);
                nm.createNotificationChannel(canal);
            }
            Notification n = notification(); affiche = etatCourt() + WifiDirect.etat();
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIF, n);
            }
            return true;
        } catch (Exception e) {
            // Android 14+ sans FOREGROUND_SERVICE_DATA_SYNC ou sans foregroundServiceType :
            // c'est ici que tout s'arrêtait sans rien dire.
            erreur = "Android a refusé le service de partage : " + e.getClass().getSimpleName()
                    + (e.getMessage() != null ? " — " + e.getMessage() : "");
            noter(erreur);
            fermerServeurs();
            stopSelf();
            return false;
        }
    }

    private Notification notification() {
        Intent retour = ecranHote != null ? new Intent(this, ecranHote)
                : getPackageManager().getLaunchIntentForPackage(getPackageName());
        PendingIntent ouvrir = retour == null ? null : PendingIntent.getActivity(this, 0, retour,
                Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CANAL) : new Notification.Builder(this);
        b.setContentTitle("Partage de fichiers actif");
        b.setContentText(etatCourt());
        // icône fixe : celle d'Android (stat_sys_upload) est animée et fait croire à un téléchargement sans fin
        if (Build.VERSION.SDK_INT >= 23) b.setSmallIcon(icone()); else b.setSmallIcon(android.R.drawable.stat_sys_upload_done);
        b.setOnlyAlertOnce(true);
        b.setShowWhen(false);
        PendingIntent arret = PendingIntent.getService(this, 1, new Intent(this, ServiceFtp.class).setAction(ARRETER),
                Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        b.addAction(new Notification.Action.Builder(null, "Arrêter le partage", arret).build());
        if (WifiDirect.ouvert()) b.addAction(new Notification.Action.Builder(null, "Couper le Wi-Fi direct", PendingIntent.getService(this, 2, new Intent(this, ServiceFtp.class).setAction(COUPER_WIFI),
                Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0)).build());
        b.setOngoing(true);
        if (ouvrir != null) b.setContentIntent(ouvrir);
        if (Build.VERSION.SDK_INT >= 21) b.setVisibility(Notification.VISIBILITY_PUBLIC);

        return b.build();
    }

    /** Un dossier et deux flèches, dessinés ici : le module n'a pas de ressources à faire recopier par l'hôte. */
    private static android.graphics.drawable.Icon icone() {
        int t = 96;
        android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(t, t, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(b);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF); p.setStyle(android.graphics.Paint.Style.STROKE); p.setStrokeWidth(8);
        p.setStrokeJoin(android.graphics.Paint.Join.ROUND); p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
        android.graphics.Path d = new android.graphics.Path();
        d.moveTo(10, 78); d.lineTo(10, 20); d.lineTo(36, 20); d.lineTo(46, 32); d.lineTo(86, 32); d.lineTo(86, 78); d.close();
        d.moveTo(36, 68); d.lineTo(36, 46); d.moveTo(28, 54); d.lineTo(36, 46); d.lineTo(44, 54);
        d.moveTo(60, 44); d.lineTo(60, 66); d.moveTo(52, 58); d.lineTo(60, 66); d.lineTo(68, 58);
        c.drawPath(d, p);
        return android.graphics.drawable.Icon.createWithBitmap(b);
    }

    /** Android 15+ : un service dataSync est arrêté au bout de 6 h cumulées par jour. */
    public void onTimeout(int idDemarrage, int type) { arretForce(); }

    /** Android 14 (API 34). Remplacée par la version à deux arguments à partir d'Android 15. */
    public void onTimeout(int idDemarrage) { arretForce(); }

    private void arretForce() {
        erreur = "Android a fermé le partage : durée maximale atteinte pour aujourd'hui. Rouvre-le.";
        noter(erreur);
        fermerServeurs();
        stopSelf();
    }

    @Override
    public void onDestroy() {
        try { if (verrouWifi != null && verrouWifi.isHeld()) verrouWifi.release(); } catch (Exception ignore) { }
        try { if (verrouMulticast != null && verrouMulticast.isHeld()) verrouMulticast.release(); } catch (Exception ignore) { }
        verrouMulticast = null;
        verrouWifi = null;
        if (vivant == this) vivant = null; veille.removeCallbacks(surveille);
        fermerServeurs(); WifiDirect.arreter();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent i) { return null; }
}
