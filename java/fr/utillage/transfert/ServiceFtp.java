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

    private static ServeurFtp serveur;
    private static ServeurWeb web;          // page de partage : c'est elle que vise le code QR
    private static File dossier;
    private static volatile String erreur;  // dernière raison d'échec, lisible par l'écran
    private static final LinkedList<String> journal = new LinkedList<String>();

    private WifiManager.WifiLock verrouWifi;

    /** Activité à ouvrir quand on touche la notification. L'application hôte la renseigne
     *  une fois au démarrage : le module ne connaît pas les écrans du projet qui l'accueille. */
    private static Class<?> ecranHote;
    public static void ecranHote(Class<?> c) { ecranHote = c; }

    // ---------- accès depuis l'activité ----------

    public static boolean actif() { return serveur != null && serveur.tourne(); }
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
        if (web != null) { web.arreter(); web = null; }
        if (serveur != null) { serveur.arreter(); serveur = null; }
    }

    /** Ouvre le partage. Lève une IOException si le port est pris, le dossier inaccessible,
     *  ou si Android refuse le service de premier plan. Dans ce cas, rien ne reste ouvert. */
    public static void ouvrir(Context c, File racine, int port, String utilisateur, String mdp, boolean ecriture) throws IOException {
        fermer(c);
        synchronized (journal) { journal.clear(); }
        erreur = null;
        List<String> manque = manques(c);
        if (!manque.isEmpty()) noter("Attention : " + manque.get(0));
        ServeurFtp s = new ServeurFtp(racine, port, utilisateur, mdp, ecriture, new ServeurFtp.Journal() {
            public void ligne(String t) { noter(t); }
        });
        s.demarrer();                       // échoue ici si le port est déjà pris : rien n'est démarré
        serveur = s;
        dossier = racine;
        // le partage par navigateur vit sur le port suivant ; s'il échoue, le FTP marche quand même
        try {
            ServeurWeb w = new ServeurWeb(racine, port + 1, ecriture, new ServeurFtp.Journal() {
                public void ligne(String t) { noter(t); }
            });
            w.demarrer();
            web = w;
        } catch (IOException e) {
            web = null;
            noter("Page navigateur indisponible (port " + (port + 1) + " occupé).");
        }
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

    public static void fermer(Context c) {
        fermerServeurs();
        try { c.stopService(new Intent(c, ServiceFtp.class)); } catch (Exception ignore) { }
    }

    /** Adresses IPv4 de l'appareil sur le réseau local, la plus probable en premier. */
    public static List<String> adresses() {
        List<String> wifi = new ArrayList<String>(), autres = new ArrayList<String>();
        try {
            Enumeration<NetworkInterface> cartes = NetworkInterface.getNetworkInterfaces();
            while (cartes != null && cartes.hasMoreElements()) {
                NetworkInterface n = cartes.nextElement();
                if (!n.isUp() || n.isLoopback()) continue;
                String nom = n.getName() == null ? "" : n.getName();
                Enumeration<InetAddress> ips = n.getInetAddresses();
                while (ips.hasMoreElements()) {
                    InetAddress a = ips.nextElement();
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress() || a.isLinkLocalAddress()) continue;
                    if (nom.startsWith("wlan") || nom.startsWith("ap") || nom.startsWith("swlan")) wifi.add(a.getHostAddress());
                    else autres.add(a.getHostAddress());
                }
            }
        } catch (Exception ignore) { }
        wifi.addAll(autres);
        return wifi.isEmpty() ? Collections.<String>emptyList() : wifi;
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
        r.add(essai(ip, serveur.port(), null, "220", "Serveur FTP (" + ip + ":" + serveur.port() + ")"));
        if (portWeb() > 0) {
            r.add(essai(ip, portWeb(), "GET / HTTP/1.0\r\nHost: " + ip + "\r\n\r\n", "HTTP/1.", "Page navigateur (" + ip + ":" + portWeb() + ")"));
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
        if (!demarrerNotification()) return START_NOT_STICKY;
        try {
            WifiManager w = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (w != null) {
                verrouWifi = w.createWifiLock(Build.VERSION.SDK_INT >= 29 ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                        : WifiManager.WIFI_MODE_FULL_HIGH_PERF, "transfert:ftp");
                verrouWifi.setReferenceCounted(false);
                verrouWifi.acquire();
            }
        } catch (Exception ignore) { }
        return START_NOT_STICKY;      // si Android nous arrête, on ne relance pas un partage à l'insu de l'utilisateur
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
            List<String> ip = adresses();
            String texte = ip.isEmpty() ? "En attente du Wi-Fi"
                    : (web != null && web.tourne() ? "http://" + ip.get(0) + ":" + web.port()
                                                   : "ftp://" + ip.get(0) + ":" + (serveur != null ? serveur.port() : 2121));
            Intent retour = ecranHote != null ? new Intent(this, ecranHote)
                    : getPackageManager().getLaunchIntentForPackage(getPackageName());
            PendingIntent ouvrir = retour == null ? null : PendingIntent.getActivity(this, 0, retour,
                    Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);

            Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CANAL) : new Notification.Builder(this);
            b.setContentTitle("Partage de fichiers ouvert");
            b.setContentText(texte);
            b.setSmallIcon(android.R.drawable.stat_sys_upload);
            b.setOngoing(true);
            if (ouvrir != null) b.setContentIntent(ouvrir);
            if (Build.VERSION.SDK_INT >= 21) b.setVisibility(Notification.VISIBILITY_PUBLIC);

            Notification n = Build.VERSION.SDK_INT >= 16 ? b.build() : b.getNotification();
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
        verrouWifi = null;
        fermerServeurs();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent i) { return null; }
}
