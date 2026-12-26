package fr.utillage.transfert;

import android.Manifest;
import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.wifi.WifiManager;
import android.net.wifi.p2p.WifiP2pConfig;
import android.net.wifi.p2p.WifiP2pGroup;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import java.security.SecureRandom;

/**
 * Le téléphone crée son propre réseau Wi-Fi (groupe Wi-Fi Direct). N'importe quel appareil s'y connecte comme à une box,
 * avec un nom et un mot de passe : aucun autre réseau n'est nécessaire, et le téléphone garde le sien.
 *
 * Sans Internet, toujours : Android ne laisse pas une application partager la connexion mobile. Avec Internet, c'est le
 * point d'accès du téléphone, que l'utilisateur ouvre dans les réglages (reglagePointAcces). De même, c'est le système
 * qui répond aux appareils demandant « y a-t-il Internet ? » : l'application ne peut pas répondre à sa place.
 */
public final class WifiDirect {
    public static final String FERME = "ferme", OUVRE = "ouvre", OUVERT = "ouvert", ACCORD = "accord", ERREUR = "erreur";
    private static final int CODE_ACCORD = 4203;
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static WifiP2pManager gestion;
    private static WifiP2pManager.Channel canal;
    private static volatile String etat = FERME, nom = "", mdp = "", raison = "";
    private static volatile int clients, essai;
    private WifiDirect() { }

    public static String etat() { return etat; }
    public static String nom() { return nom; }
    public static String motDePasse() { return mdp; }
    public static String raison() { return raison; }
    public static int clients() { return clients; }
    public static boolean ouvert() { return OUVERT.equals(etat); }

    public static boolean possible(Context c) { return c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT); }
    private static String permission() { return Build.VERSION.SDK_INT >= 33 ? "android.permission.NEARBY_WIFI_DEVICES" : Manifest.permission.ACCESS_FINE_LOCATION; }
    private static boolean accordee(Context c) { return Build.VERSION.SDK_INT < 23 || c.checkSelfPermission(permission()) == PackageManager.PERMISSION_GRANTED; }

    /** Ouvre le réseau. Si Android doit d'abord demander un accord, etat() vaut « accord » : rappeler ouvrir() ensuite. */
    public static void ouvrir(final Activity a) {
        ui.post(new Runnable() { public void run() {
            if (OUVERT.equals(etat) || OUVRE.equals(etat)) return;
            raison = "";
            if (!possible(a)) { rate("Ce téléphone ne sait pas créer de réseau Wi-Fi Direct. Utilise le point d'accès du téléphone."); return; }
            if (!accordee(a)) { etat = ACCORD; raison = Build.VERSION.SDK_INT >= 33 ? "Android demande l'accord « appareils à proximité »." : "Android demande l'accord « position » : il l'exige pour créer un réseau Wi-Fi. La position n'est ni lue ni gardée."; a.requestPermissions(new String[]{permission()}, CODE_ACCORD); return; }
            WifiManager w = (WifiManager) a.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (w != null && !w.isWifiEnabled()) { etat = ACCORD; raison = "Allume le Wi-Fi du téléphone, puis réessaie."; ouvrirReglage(a, Build.VERSION.SDK_INT >= 29 ? "android.settings.panel.action.WIFI" : Settings.ACTION_WIFI_SETTINGS); return; }
            if (Build.VERSION.SDK_INT >= 28 && Build.VERSION.SDK_INT < 33 && !((LocationManager) a.getSystemService(Context.LOCATION_SERVICE)).isLocationEnabled()) { etat = ACCORD; raison = "Allume la localisation, puis réessaie : cette version d'Android l'exige pour créer un réseau."; ouvrirReglage(a, Settings.ACTION_LOCATION_SOURCE_SETTINGS); return; }
            creer(a.getApplicationContext());
        } });
    }

    private static void ouvrirReglage(Activity a, String action) { try { a.startActivity(new Intent(action)); } catch (RuntimeException e) { /* l'écran dit quoi faire */ } }

    private static void creer(final Context c) {
        etat = OUVRE; clients = 0; final int moi = ++essai;
        gestion = (WifiP2pManager) c.getSystemService(Context.WIFI_P2P_SERVICE);
        canal = gestion == null ? null : gestion.initialize(c, Looper.getMainLooper(), new WifiP2pManager.ChannelListener() { public void onChannelDisconnected() { if (moi == essai) rate("Android a coupé le Wi-Fi direct."); } });
        if (canal == null) { rate("Le Wi-Fi direct ne répond pas sur ce téléphone."); return; }
        // un groupe resté d'une fois précédente empêcherait d'en créer un neuf
        gestion.removeGroup(canal, new WifiP2pManager.ActionListener() { public void onSuccess() { ui.postDelayed(new Runnable() { public void run() { lancer(moi); } }, 600); } public void onFailure(int r) { lancer(moi); } });
        ui.postDelayed(new Runnable() { public void run() { if (moi == essai && OUVRE.equals(etat)) { arreter(); rate("Le réseau n'a pas démarré. Éteins puis rallume le Wi-Fi, et réessaie."); } } }, 20000);
    }

    @SuppressLint("MissingPermission") private static void lancer(final int moi) {
        if (moi != essai || !OUVRE.equals(etat)) return;
        WifiP2pManager.ActionListener l = new WifiP2pManager.ActionListener() {
            public void onSuccess() { suivre(moi); }
            public void onFailure(int r) { if (moi == essai) rate(r == WifiP2pManager.BUSY ? "Le Wi-Fi est occupé. Réessaie dans quelques secondes." : r == WifiP2pManager.P2P_UNSUPPORTED ? "Ce téléphone ne sait pas créer de réseau Wi-Fi Direct." : "Android a refusé de créer le réseau."); }
        };
        try { if (Build.VERSION.SDK_INT >= 29) neuf(l); else gestion.createGroup(canal, l); } catch (RuntimeException e) { rate("Android a refusé : " + e.getClass().getSimpleName()); }
    }

    /** Android 10 et plus : nom et mot de passe neufs à chaque ouverture, donc un ancien invité ne revient pas tout seul. */
    @TargetApi(29) @SuppressLint("MissingPermission") private static void neuf(WifiP2pManager.ActionListener l) {
        SecureRandom h = new SecureRandom(); String A = "abcdefghjkmnpqrstuvwxyz23456789"; StringBuilder p = new StringBuilder(), n = new StringBuilder();
        for (int i = 0; i < 12; i++) p.append(A.charAt(h.nextInt(A.length()))); for (int i = 0; i < 2; i++) n.append(A.charAt(h.nextInt(A.length())));
        gestion.createGroup(canal, new WifiP2pConfig.Builder().setNetworkName("DIRECT-" + n + "-Partage").setPassphrase(p.toString()).enablePersistentMode(false).build(), l);
    }

    /** Relit le groupe : nom, mot de passe, nombre d'appareils. */
    @SuppressLint("MissingPermission") private static void suivre(final int moi) {
        if (moi != essai || canal == null || !(OUVRE.equals(etat) || OUVERT.equals(etat))) return;
        try { gestion.requestGroupInfo(canal, new WifiP2pManager.GroupInfoListener() { public void onGroupInfoAvailable(WifiP2pGroup g) {
            if (moi != essai) return;
            if (g != null && g.isGroupOwner() && g.getPassphrase() != null) { nom = g.getNetworkName(); mdp = g.getPassphrase(); clients = g.getClientList().size(); etat = OUVERT; }
            else if (OUVERT.equals(etat)) { essai++; vider(); etat = FERME; raison = "Le Wi-Fi direct s'est arrêté."; ServiceFtp.wifiChange(); return; }
            ui.postDelayed(new Runnable() { public void run() { suivre(moi); } }, OUVERT.equals(etat) ? 2500 : 500);
            ServiceFtp.wifiChange();
        } }); } catch (RuntimeException e) { rate("Android a refusé : " + e.getClass().getSimpleName()); }
    }

    private static void vider() { nom = ""; mdp = ""; clients = 0; }
    private static void rate(String r) { essai++; vider(); etat = ERREUR; raison = r; ServiceFtp.noter("Wi-Fi direct : " + r); }

    /** Coupe le réseau : tous les appareils qui y étaient sont déconnectés. */
    public static void arreter() {
        essai++; final WifiP2pManager g = gestion; final WifiP2pManager.Channel c = canal; boolean tournait = OUVERT.equals(etat) || OUVRE.equals(etat); etat = FERME; raison = ""; vider(); canal = null;
        if (g != null && c != null && tournait) g.removeGroup(c, new WifiP2pManager.ActionListener() { public void onSuccess() { fin(c); } public void onFailure(int r) { fin(c); } });
    }
    private static void fin(WifiP2pManager.Channel c) { if (Build.VERSION.SDK_INT >= 27) try { c.close(); } catch (RuntimeException e) { /* déjà fermé */ } }

    /** Le réglage « Point d'accès » d'Android, pour partager aussi Internet. */
    public static void reglagePointAcces(final Activity a) {
        ui.post(new Runnable() { public void run() {
            try { a.startActivity(new Intent().setComponent(new ComponentName("com.android.settings", "com.android.settings.TetherSettings"))); }
            catch (RuntimeException e) { ouvrirReglage(a, Settings.ACTION_WIRELESS_SETTINGS); }
        } });
    }

    /** ouvert, faible, protege, entreprise ou inconnu : sert à conseiller la protection renforcée. */
    public static String securiteReseau(Context c) {
        if (Build.VERSION.SDK_INT < 31) return "inconnu";
        try {
            WifiManager w = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            int t = w.getConnectionInfo().getCurrentSecurityType();
            return t == 0 || t == 6 ? "ouvert" : t == 1 ? "faible" : t == 2 || t == 4 ? "protege" : t == 3 || t == 5 || t == 9 ? "entreprise" : "inconnu";   // WifiInfo.SECURITY_TYPE_*
        } catch (RuntimeException e) { return "inconnu"; }
    }
}
