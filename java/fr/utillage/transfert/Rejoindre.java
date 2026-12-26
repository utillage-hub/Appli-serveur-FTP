package fr.utillage.transfert;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.net.URLDecoder;

/**
 * Aller chercher des fichiers chez un autre téléphone, d'un seul code : le Wi-Fi et la page s'ouvrent ensemble.
 *
 * Depuis Android 10, une application peut demander un Wi-Fi pour elle seule. Android montre une demande, puis relie
 * l'application à ce Wi-Fi ; le reste du téléphone garde son Internet par les données mobiles (et par son Wi-Fi habituel
 * si la puce en tient deux à la fois). En fermant la page, on quitte ce Wi-Fi et tout redevient comme avant.
 *
 * La page vient d'un autre appareil : on n'ouvre qu'une adresse du réseau local, elle ne peut pas mener ailleurs, et la seule
 * chose qu'elle obtienne ici est de déposer un fichier dans le dossier de transfert, comme un téléchargement ordinaire.
 */
final class Rejoindre {
    static final int CODE = 4203;
    interface Suivi { void dit(String etat, String texte); }

    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static ConnectivityManager gestion; private static ConnectivityManager.NetworkCallback retour; private static volatile Network reseau;
    private static Dialog ecran; private static WebView page; private static ValueCallback<Uri[]> choix; private static int essai;
    private Rejoindre() { }

    /** Un seul geste pour le Wi-Fi et la page. Avant Android 10, il faut rejoindre le Wi-Fi à la main. */
    static boolean possible() { return Build.VERSION.SDK_INT >= 29; }

    /** Seulement http, une adresse chiffrée en nombres, et sur le réseau local. */
    static boolean adressePermise(String url) {
        try { URL u = new URL(url); return "http".equals(u.getProtocol()) && u.getUserInfo() == null && u.getHost().matches("\\d{1,3}(\\.\\d{1,3}){3}") && Reseau.locale(InetAddress.getByName(u.getHost())) && u.getPath().matches("/?"); } catch (Exception e) { return false; }
    }

    static void aller(final Activity a, final File dossier, final String ssid, final String mdp, final String url, final Suivi s) {
        if (!url.isEmpty() && !adressePermise(url)) { s.dit("erreur", "Ce code ne mène pas à un partage du réseau local."); return; }
        ui.post(new Runnable() { public void run() {
            quitter(); final int moi = ++essai;
            if (ssid.isEmpty()) { if (url.isEmpty()) s.dit("erreur", "Ce code n'est pas celui d'un partage."); else ouvrirPage(a, dossier, url, s); return; }
            if (!possible()) { s.dit("manuel", ""); return; }
            WifiManager w = (WifiManager) a.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (w != null && !w.isWifiEnabled()) { try { a.startActivity(new Intent(Settings.Panel.ACTION_WIFI)); } catch (RuntimeException ignore) { } s.dit("erreur", "Le Wi-Fi est éteint. Allume-le, puis recommence."); return; }
            try { demander(a, dossier, ssid, mdp, url, s, moi); } catch (RuntimeException e) { s.dit("manuel", ""); }
        } });
    }

    @TargetApi(29) private static void demander(final Activity a, final File dossier, String ssid, String mdp, final String url, final Suivi s, final int moi) {
        WifiNetworkSpecifier.Builder b = new WifiNetworkSpecifier.Builder().setSsid(ssid); if (!mdp.isEmpty()) b.setWpa2Passphrase(mdp);
        NetworkRequest q = new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).setNetworkSpecifier(b.build()).build();
        gestion = (ConnectivityManager) a.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
        retour = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) { if (moi != essai) return; reseau = n; gestion.bindProcessToNetwork(n); s.dit("relie", ""); if (!url.isEmpty()) ouvrirPage(a, dossier, url, s); }
            @Override public void onUnavailable() { if (moi != essai) return; quitter(); s.dit("erreur", "Le Wi-Fi n'a pas été rejoint. Rapproche les téléphones et recommence."); }
            @Override public void onLost(Network n) { if (moi != essai) return; quitter(); s.dit("ferme", "L'autre téléphone a coupé son Wi-Fi."); }
        };
        s.dit("demande", ""); gestion.requestNetwork(q, retour, ui, 60000);
    }

    /** Ferme la page, quitte ce Wi-Fi, rend au téléphone son réseau habituel. */
    static void quitter() {
        essai++; if (choix != null) { choix.onReceiveValue(null); choix = null; }
        Dialog d = ecran; ecran = null; if (d != null) try { d.dismiss(); } catch (RuntimeException ignore) { }
        WebView v = page; page = null; if (v != null) { v.loadUrl("about:blank"); if (v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v); v.destroy(); }
        reseau = null; if (gestion != null && retour != null) { try { gestion.bindProcessToNetwork(null); } catch (RuntimeException ignore) { } try { gestion.unregisterNetworkCallback(retour); } catch (RuntimeException ignore) { } } retour = null;
    }

    @SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface"}) private static void ouvrirPage(final Activity a, final File dossier, final String url, final Suivi s) {
        if (a.isFinishing()) return; final Uri base = Uri.parse(url); final float dp = a.getResources().getDisplayMetrics().density;
        boolean nuit = (a.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES; int fond = nuit ? 0xFF1F0A19 : 0xFFFFF0F1, encre = nuit ? 0xFFFFF1EC : 0xFF2B0D22;
        final Dialog d = new Dialog(a, nuit ? android.R.style.Theme_Material_NoActionBar : android.R.style.Theme_Material_Light_NoActionBar);
        LinearLayout tout = new LinearLayout(a); tout.setOrientation(LinearLayout.VERTICAL); tout.setBackgroundColor(fond); tout.setFitsSystemWindows(true);
        LinearLayout haut = new LinearLayout(a); haut.setGravity(Gravity.CENTER_VERTICAL); haut.setPadding((int) (16 * dp), 0, (int) (4 * dp), 0);
        TextView t = new TextView(a); t.setText("Chez l'autre téléphone"); t.setTextSize(17); t.setTextColor(encre); haut.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        Button f = new Button(a, null, android.R.attr.borderlessButtonStyle); f.setText("Quitter"); f.setAllCaps(false); f.setTextSize(16); f.setTextColor(nuit ? 0xFFFF9DB0 : 0xFFA40C30); f.setMinHeight((int) (48 * dp)); haut.addView(f);
        tout.addView(haut, new LinearLayout.LayoutParams(-1, (int) (56 * dp)));
        final WebView v = new WebView(a); v.setBackgroundColor(fond); WebSettings r = v.getSettings(); r.setJavaScriptEnabled(true); r.setDomStorageEnabled(true); r.setAllowFileAccess(false); r.setAllowContentAccess(false); r.setGeolocationEnabled(false); r.setBuiltInZoomControls(true); r.setDisplayZoomControls(false);
        final Depot depot = new Depot(a, dossier, base.getHost()); v.addJavascriptInterface(depot, "CAISSE");
        v.setWebViewClient(new WebViewClient() {
            @Override @SuppressWarnings("deprecation") public boolean shouldOverrideUrlLoading(WebView w, String u) {
                Uri x = Uri.parse(u); if (!base.getHost().equals(x.getHost()) || base.getPort() != x.getPort() || !"http".equals(x.getScheme())) return true;     // on reste chez l'autre téléphone
                if (x.getPath() != null && x.getPath().startsWith("/f/")) { depot.telecharger(u); return true; } return false;
            }
            @Override @TargetApi(23) public void onReceivedError(WebView w, WebResourceRequest q, WebResourceError e) { if (q.isForMainFrame()) ui.postDelayed(new Runnable() { public void run() { if (page == v) v.loadUrl(url); } }, 1500); }     // le réseau vient d'arriver : on réessaie
        });
        v.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> c, FileChooserParams p) {
                if (choix != null) choix.onReceiveValue(null); choix = c; Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try { a.startActivityForResult(i, CODE); return true; } catch (RuntimeException e) { choix = null; return false; }
            }
        });
        tout.addView(v, new LinearLayout.LayoutParams(-1, 0, 1)); d.setContentView(tout);
        Window w = d.getWindow(); if (w != null) { w.setLayout(-1, -1); w.setStatusBarColor(fond); w.setNavigationBarColor(nuit ? fond : Color.BLACK); if (Build.VERSION.SDK_INT >= 23 && !nuit) w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR); }
        f.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { d.cancel(); } });
        d.setOnKeyListener(new DialogInterface.OnKeyListener() { public boolean onKey(DialogInterface x, int k, android.view.KeyEvent e) { if (k != android.view.KeyEvent.KEYCODE_BACK || !v.canGoBack()) return false; if (e.getAction() == android.view.KeyEvent.ACTION_UP) v.goBack(); return true; } });     // retour ferme d'abord l'aperçu
        d.setOnCancelListener(new DialogInterface.OnCancelListener() { public void onCancel(DialogInterface x) { quitter(); s.dit("ferme", ""); } });
        ecran = d; page = v; d.show(); v.loadUrl(url); s.dit("ouvert", "");
    }

    static boolean fichiersChoisis(int resultat, Intent i) {
        ValueCallback<Uri[]> c = choix; choix = null; if (c == null) return true; Uri[] r = null;
        if (resultat == Activity.RESULT_OK && i != null) { if (i.getClipData() != null) { r = new Uri[i.getClipData().getItemCount()]; for (int k = 0; k < r.length; k++) r[k] = i.getClipData().getItemAt(k).getUri(); } else if (i.getData() != null) r = new Uri[]{i.getData()}; }
        c.onReceiveValue(r); return true;
    }

    /** Ce que la page de l'autre peut faire ici : rien d'autre que déposer un fichier dans le dossier de transfert. */
    static final class Depot {
        private final Activity a; private final File dossier; private final String qui;
        private File partiel; private FileOutputStream sortie; private String nom; private Historique.Ligne ligne;
        Depot(Activity a, File dossier, String qui) { this.a = a; this.dossier = dossier; this.qui = qui; }

        @JavascriptInterface public synchronized boolean debut(String n, double taille) {
            abandon("Interrompu"); if (dossier.getUsableSpace() - (long) taille < 200L << 20) { dire("Pas assez de place sur ce téléphone."); return false; }
            try { nom = ServeurWeb.nomSur(n); partiel = File.createTempFile(".recu-", ".part", dossier); sortie = new FileOutputStream(partiel); ligne = Historique.debut(Historique.RECU, nom, (long) taille, qui); return true; } catch (Exception e) { abandon("Refusé"); return false; }
        }
        @JavascriptInterface public synchronized boolean morceau(String b64) {
            if (sortie == null) return false; try { byte[] b = Base64.decode(b64, Base64.DEFAULT); if (dossier.getUsableSpace() < 200L << 20) { abandon("Place insuffisante"); return false; } sortie.write(b); ligne.avance(b.length); return true; } catch (Exception e) { abandon("Interrompu"); return false; }
        }
        @JavascriptInterface public synchronized void fin(boolean bon) {
            if (sortie == null) return; if (!bon) { abandon("Interrompu"); return; }
            try { sortie.close(); sortie = null; File f = ServeurWeb.libre(dossier, nom); if (!partiel.renameTo(f)) throw new java.io.IOException(); partiel = null; ligne.fini(f.getName()); ligne = null; dire(f.getName() + " est dans tes transferts."); } catch (Exception e) { abandon("Interrompu"); }
        }
        private void abandon(String r) { if (sortie != null) try { sortie.close(); } catch (Exception ignore) { } sortie = null; if (partiel != null) partiel.delete(); partiel = null; if (ligne != null) ligne.clore(r); ligne = null; }
        private void dire(final String t) { ui.post(new Runnable() { public void run() { Toast.makeText(a, t, Toast.LENGTH_LONG).show(); } }); }

        /** Le lien signé ne sert qu'une fois : on l'intercepte avant que la page ne l'ouvre. */
        void telecharger(final String u) {
            new Thread(new Runnable() { public void run() { HttpURLConnection c = null; Depot d = new Depot(a, dossier, qui); try {
                Network n = reseau; URL x = new URL(u); c = (HttpURLConnection) (n == null ? x.openConnection() : n.openConnection(x)); c.setConnectTimeout(8000); c.setReadTimeout(30000); c.setInstanceFollowRedirects(false);
                if (c.getResponseCode() != 200) { dire("L'autre téléphone a refusé."); return; }
                String e = c.getHeaderField("Content-Disposition"), m = "fichier"; int p = e == null ? -1 : e.indexOf("filename*=UTF-8''"); if (p >= 0) m = URLDecoder.decode(e.substring(p + 17).split(";")[0].replace("+", "%2B"), "UTF-8");
                String l = c.getHeaderField("Content-Length"); long taille = l == null ? 0 : Long.parseLong(l.trim()); if (!d.debut(m, taille)) return; InputStream in = c.getInputStream(); byte[] b = new byte[65536]; int k; long vu = 0;
                while ((k = in.read(b)) >= 0) { d.sortie.write(b, 0, k); d.ligne.avance(k); vu += k; } d.fin(l == null || vu == taille); if (l != null && vu != taille) dire("Interrompu, recommence.");
            } catch (Exception e) { d.fin(false); dire("Interrompu, recommence."); } finally { if (c != null) c.disconnect(); } } }, "transfert-recuperer").start();
        }
    }
}
