package fr.utillage.transfert.demo;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import fr.utillage.transfert.PontSauvegarde;
import fr.utillage.transfert.PontTransfert;
import fr.utillage.transfert.SauvegardeReseau;
import fr.utillage.transfert.ServiceFtp;

/**
 * Application de test du module transfert de fichiers : un hôte minimal, sans rien d'autre.
 * Elle montre aussi ce qu'un hôte doit faire, ligne par ligne (repérées par « HÔTE »).
 */
public class MainActivity extends Activity {

    private WebView vue;
    private PontTransfert pont;

    @Override
    protected void onCreate(Bundle etat) {
        super.onCreate(etat);
        requestWindowFeature(Window.FEATURE_NO_TITLE);

        ServiceFtp.ecranHote(MainActivity.class);                 // HÔTE 1 : la notification ramène ici

        // HÔTE 2 : Android 13+ demande l'accord pour la notification du partage
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }

        vue = new WebView(this);
        WebSettings r = vue.getSettings();
        r.setJavaScriptEnabled(true);
        r.setDomStorageEnabled(true);
        r.setAllowFileAccess(true);
        vue.setWebViewClient(new WebViewClient());
        vue.setWebChromeClient(new WebChromeClient());

        pont = new PontTransfert(this, vue);                       // HÔTE 3 : le pont du module
        vue.addJavascriptInterface(pont, "NBTransfert");
        // HÔTE 5 (facultatif, 0.4.0) : sauvegarde chiffrée sur un NAS, ici du dossier partagé
        vue.addJavascriptInterface(new PontSauvegarde(this, vue, SauvegardeReseau.dossier(PontTransfert.dossierParDefaut(this)),
                "Transfert test", "transfert", java.util.Arrays.asList(""), null), "NBSauvegarde");
        vue.addJavascriptInterface(new Demo(), "NBDemo");          // propre à l'appli de test

        setContentView(vue);
        vue.loadUrl("file:///android_asset/index.html");
    }

    @Override
    protected void onActivityResult(int code, int resultat, Intent data) {
        if (pont != null && pont.resultat(code, resultat, data)) return;   // HÔTE 4 : sélecteur de fichiers
        super.onActivityResult(code, resultat, data);
    }

    @Override
    public void onBackPressed() {
        if (vue != null && vue.canGoBack()) vue.goBack(); else super.onBackPressed();
    }

    /** Petites fonctions de l'hôte de test : versions, presse-papiers, vibration, réglages. */
    class Demo {
        @JavascriptInterface public String version() { return BuildConfig.VERSION_TRANSFERT; }
        @JavascriptInterface public String android() {
            return "Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ") · "
                    + Build.MANUFACTURER + " " + Build.MODEL;
        }
        @JavascriptInterface public void copier(String t) {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("transfert", t));
        }
        @JavascriptInterface public void vibrer() {
            try {
                Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
                if (v == null) return;
                if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(15, VibrationEffect.DEFAULT_AMPLITUDE));
                else v.vibrate(15);
            } catch (Exception ignore) { }
        }
        @JavascriptInterface public void reglages() {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        }
    }
}
