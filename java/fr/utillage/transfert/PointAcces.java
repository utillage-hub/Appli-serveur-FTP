package fr.utillage.transfert;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.Executor;

/**
 * Le point d'accès du téléphone, avec Internet, allumé depuis l'application.
 *
 * Android ne prévoit rien d'officiel pour une application ordinaire. Il l'accepte pourtant avec l'autorisation « Modifier les
 * paramètres système », donnée une fois : Android 11 à 15 par TetheringManager, Android 7 et avant par WifiManager. Android 16
 * a commencé à retirer cette possibilité, et des opérateurs ou des marques la bloquent. On essaie donc, et si le téléphone
 * refuse on ouvre son réglage : l'écran suit tout seul dès que le point d'accès s'allume, d'où que vienne le geste.
 *
 * Le nom et le mot de passe du point d'accès restent cachés aux applications : l'utilisateur les recopie une seule fois.
 */
public final class PointAcces {
    public static final String FERME = "ferme", OUVRE = "ouvre", OUVERT = "ouvert", ERREUR = "erreur";
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static volatile boolean nous, essai; private static volatile String raison = "";
    private PointAcces() { }

    /** Ce téléphone laisse peut-être une application allumer le point d'accès. Le vrai verdict vient à l'essai. */
    public static boolean possible() { return Build.VERSION.SDK_INT >= 30 || Build.VERSION.SDK_INT <= 25; }
    public static boolean autorise(Context c) { return Build.VERSION.SDK_INT < 23 || Settings.System.canWrite(c); }
    public static String raison() { return raison; }

    /** Allumé, par nous ou par l'utilisateur : Android garde le dernier état annoncé. */
    public static boolean allume(Context c) {
        try { Intent i = Build.VERSION.SDK_INT >= 33 ? c.getApplicationContext().registerReceiver(null, new IntentFilter("android.net.wifi.WIFI_AP_STATE_CHANGED"), Context.RECEIVER_EXPORTED) : c.getApplicationContext().registerReceiver(null, new IntentFilter("android.net.wifi.WIFI_AP_STATE_CHANGED")); return i != null && i.getIntExtra("wifi_state", 0) == 13; }
        catch (RuntimeException e) { return false; }
    }
    public static String etat(Context c) { if (allume(c)) { essai = false; raison = ""; return OUVERT; } return essai ? OUVRE : raison.isEmpty() ? FERME : ERREUR; }

    public static void demanderAutorisation(final Activity a) {
        ui.post(new Runnable() { public void run() { try { a.startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + a.getPackageName()))); } catch (RuntimeException e) { raison = "Ce téléphone n'a pas ce réglage."; } } });
    }

    public static void ouvrir(final Context c) {
        if (allume(c)) return; raison = ""; if (!possible()) { rate("Cette version d'Android ne le permet pas aux applis."); return; } if (!autorise(c)) { rate("Il manque l'autorisation « Modifier les paramètres système »."); return; }
        essai = true;
        ui.post(new Runnable() { public void run() { try { if (Build.VERSION.SDK_INT >= 30) neuf(c.getApplicationContext(), true); else ancien(c.getApplicationContext(), true); } catch (Throwable e) { refus(e); } } });
        ui.postDelayed(new Runnable() { public void run() { if (essai && !allume(c)) rate("Le point d'accès n'a pas démarré."); } }, 15000);
    }

    /** Éteint seulement ce que l'application a allumé. */
    public static void arreter(final Context c) {
        essai = false; raison = ""; if (!nous) return; nous = false;
        ui.post(new Runnable() { public void run() { try { if (Build.VERSION.SDK_INT >= 30) neuf(c.getApplicationContext(), false); else ancien(c.getApplicationContext(), false); } catch (Throwable e) { ServiceFtp.noter("Point d'accès : à éteindre dans les réglages du téléphone."); } } });
    }

    private static void rate(String r) { essai = false; raison = r; ServiceFtp.noter("Point d'accès : " + r); }
    private static void refus(Throwable e) { Throwable t = e instanceof InvocationTargetException && e.getCause() != null ? e.getCause() : e; rate(t instanceof SecurityException ? "Ce téléphone réserve ce geste à ses propres réglages." : "Ce téléphone ne le permet pas (" + t.getClass().getSimpleName() + ")."); }

    @SuppressLint("WrongConstant") private static void neuf(Context c, boolean on) throws Exception {
        Object g = c.getSystemService("tethering"); if (g == null) throw new IllegalStateException(); Class<?> k = Class.forName("android.net.TetheringManager");
        if (!on) { k.getMethod("stopTethering", int.class).invoke(g, 0); return; }
        Class<?> r = Class.forName("android.net.TetheringManager$StartTetheringCallback");
        Object retour = Proxy.newProxyInstance(r.getClassLoader(), new Class<?>[]{r}, new InvocationHandler() { public Object invoke(Object p, Method m, Object[] a) {
            String n = m.getName(); if (n.equals("onTetheringStarted")) { nous = true; essai = false; raison = ""; ServiceFtp.wifiChange(); }
            else if (n.equals("onTetheringFailed")) { int e = a != null && a.length > 0 && a[0] instanceof Integer ? (Integer) a[0] : -1; rate(e == 14 ? "Cette version d'Android réserve ce geste à ses propres réglages." : e == 11 ? "Ton opérateur demande une vérification : passe par le réglage." : "Android a refusé (code " + e + ")."); }
            else if (n.equals("hashCode")) return System.identityHashCode(p); else if (n.equals("equals")) return p == a[0]; else if (n.equals("toString")) return "retour";
            return null; } });
        Executor x = new Executor() { public void execute(Runnable q) { ui.post(q); } };
        Class<?> q = Class.forName("android.net.TetheringManager$TetheringRequest"), b = Class.forName("android.net.TetheringManager$TetheringRequest$Builder");
        k.getMethod("startTethering", q, Executor.class, r).invoke(g, b.getMethod("build").invoke(b.getConstructor(int.class).newInstance(0)), x, retour);
    }

    @SuppressWarnings("deprecation") private static void ancien(Context c, boolean on) throws Exception {
        WifiManager w = (WifiManager) c.getSystemService(Context.WIFI_SERVICE); if (on) w.setWifiEnabled(false);
        Object ok = WifiManager.class.getMethod("setWifiApEnabled", WifiConfiguration.class, boolean.class).invoke(w, null, on); if (on) { if (Boolean.TRUE.equals(ok)) nous = true; else rate("Android a refusé."); }
    }
}
