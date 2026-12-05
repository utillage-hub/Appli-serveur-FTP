package fr.utillage.transfert;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Le pont de la sauvegarde réseau (NAS) : à exposer sous window.NBSauvegarde.
 *
 * <pre>
 *   SauvegardeReseau.Source fichiers = …;   // les fichiers de l'appli, par chemins relatifs
 *   nas = new PontSauvegarde(this, webView, fichiers, "Mes comptes", "mescomptes",
 *           Arrays.asList("donnees", "tickets"), Arrays.asList("donnees/sauvegardes/"));
 *   webView.addJavascriptInterface(nas, "NBSauvegarde");
 * </pre>
 *
 * Réglages en clair dans des préférences privées, mots de passe dans CoffreSauvegarde.
 * Une seule opération à la fois ; les longues rappellent window.__nas(r). Voir PONT.md.
 */
public class PontSauvegarde {
    private final Activity activite;
    private final WebView vue;
    private final SauvegardeReseau.Source source;
    private final String appli, prefixe;
    private final List<String> racines, exclus;
    private final SharedPreferences prefs;
    private final CoffreSauvegarde coffre;
    private final AtomicBoolean occupe = new AtomicBoolean(false);

    public PontSauvegarde(Activity a, WebView v, SauvegardeReseau.Source source, String appli, String prefixe,
                          List<String> racines, List<String> exclus) {
        this.activite = a; this.vue = v; this.source = source;
        this.appli = appli == null ? "" : appli;
        this.prefixe = prefixe == null || prefixe.isEmpty() ? "sauvegarde" : prefixe;
        this.racines = new ArrayList<String>(racines);
        this.exclus = exclus == null ? Collections.<String>emptyList() : new ArrayList<String>(exclus);
        this.prefs = a.getSharedPreferences("transfert_sauvegarde", Context.MODE_PRIVATE);
        this.coffre = new CoffreSauvegarde(a);
    }

    // ---------- réglages ----------

    @JavascriptInterface public String nasDispo() { return "1"; }

    @JavascriptInterface
    public String nasReglages() {
        try {
            JSONObject o = reglages();
            o.put("appli", appli);
            o.put("mdpNas", coffre.a("nas"));
            o.put("mdpArchive", coffre.a("archive"));
            o.put("derniere", prefs.getString("derniere", ""));
            o.put("essai", prefs.getString("essai", ""));
            o.put("journal", new JSONArray(prefs.getString("journal", "[]")));
            o.put("occupe", occupe.get());
            o.put("reseauLocal", reseauLocal());
            o.put("racines", new JSONArray(racines));
            return o.toString();
        } catch (Exception e) { return erreur(e); }
    }

    private JSONObject reglages() throws Exception {
        JSONObject o = new JSONObject(prefs.getString("reglages", "{}"));
        if (!o.has("dossier")) o.put("dossier", appli);
        if (!o.has("garder")) o.put("garder", 12);
        return o;
    }

    /**
     * Enregistre les réglages. Les mots de passe : absents = inchangés ; vides avec
     * « oublierMdpNas » = effacés. Le mot de passe de chiffrement fait 8 caractères au moins.
     */
    @JavascriptInterface
    public String nasRegler(String json) {
        try {
            JSONObject in = new JSONObject(json == null ? "{}" : json), o = reglages();
            for (String k : new String[]{"hote", "partage", "dossier", "utilisateur", "domaine"})
                if (in.has(k)) o.put(k, in.optString(k, "").trim());
            if (in.has("garder")) o.put("garder", Math.max(1, Math.min(99, in.optInt("garder", 12))));
            if (in.has("cadence")) o.put("cadence", in.getJSONObject("cadence"));
            String mdpArchive = in.optString("mdpArchive", "");
            if (!mdpArchive.isEmpty() && mdpArchive.length() < 8) return erreur("Le mot de passe de chiffrement doit faire 8 caractères au moins.");
            String mdpNas = in.optString("mdpNas", "");
            if (!mdpNas.isEmpty() && !coffre.ranger("nas", mdpNas.toCharArray())) return erreur("Le coffre du téléphone refuse d'enregistrer le mot de passe.");
            if (in.optBoolean("oublierMdpNas", false)) coffre.ranger("nas", null);
            if (!mdpArchive.isEmpty() && !coffre.ranger("archive", mdpArchive.toCharArray())) return erreur("Le coffre du téléphone refuse d'enregistrer le mot de passe.");
            prefs.edit().putString("reglages", o.toString()).apply();
            return "{\"ok\":true}";
        } catch (Exception e) { return erreur(e); }
    }

    /** Efface tout : réglages, mots de passe, journal. Les sauvegardes du NAS restent. */
    @JavascriptInterface
    public String nasOublier() {
        if (occupe.get()) return erreur("Une opération est en cours.");
        prefs.edit().clear().apply();
        coffre.toutEffacer();
        return "{\"ok\":true}";
    }

    // ---------- opérations longues ----------

    @JavascriptInterface
    public void nasTester() {
        lancer("test", new Tache() { public void faire(SauvegardeReseau.Config c) throws Exception {
            String r = SauvegardeReseau.tester(c);
            JSONObject o = new JSONObject(); o.put("action", "test"); o.put("ok", r.isEmpty());
            if (!r.isEmpty()) o.put("erreur", r);
            rappel(o);
        }});
    }

    /** mode : "main" (bouton) ou "auto" (à l'ouverture, quand c'est le moment). */
    @JavascriptInterface
    public void nasEnvoyer(final String mode) {
        final boolean auto = "auto".equals(mode);
        if (auto && !reseauLocal()) {
            noter("reportee", "Pas de Wi-Fi : retentée à la prochaine ouverture.", null);
            rappelSimple("{\"action\":\"reportee\",\"raison\":\"wifi\"}");
            return;
        }
        lancer("envoi", new Tache() { public void faire(SauvegardeReseau.Config c) throws Exception {
            char[] mdp = coffre.lire("archive");
            if (mdp == null) throw new Exception("Mot de passe de chiffrement manquant : saisis-le dans les réglages du NAS.");
            prefs.edit().putString("essai", maintenant()).apply();
            try {
                SauvegardeReseau.Resultat r = SauvegardeReseau.envoyer(c, source, racines, exclus, mdp, progression());
                prefs.edit().putString("derniere", maintenant()).apply();
                JSONObject j = new JSONObject();
                j.put("nom", r.nom); j.put("fichiers", r.fichiers); j.put("taille", r.taille); j.put("duree", r.duree); j.put("effacees", r.effacees);
                noter("ok", auto ? "Automatique" : "Manuelle", j);
                j.put("action", "fini"); j.put("auto", auto);
                rappel(j);
            } finally { Arrays.fill(mdp, '\0'); }
        }
        public void echec(String m) {
            noter(auto ? "reportee" : "echec", m, null);
        }}, auto);
    }

    @JavascriptInterface
    public void nasLister() {
        lancer("liste", new Tache() { public void faire(SauvegardeReseau.Config c) throws Exception {
            JSONArray a = new JSONArray();
            for (SauvegardeReseau.Info i : SauvegardeReseau.lister(c)) {
                JSONObject j = new JSONObject(); j.put("nom", i.nom); j.put("taille", i.taille); j.put("date", i.date); a.put(j);
            }
            JSONObject o = new JSONObject(); o.put("action", "liste"); o.put("sauvegardes", a);
            rappel(o);
        }});
    }

    /**
     * Restaure une sauvegarde. mdp vide : celui du coffre. Rien n'est écrasé : un fichier absent
     * est remis à sa place ; un fichier différent est rangé dans restauration/<date>/<chemin>,
     * et la page décide quoi en faire (fusion des données par l'application hôte).
     */
    @JavascriptInterface
    public void nasRestaurer(final String nom, final String mdpSaisi) {
        lancer("restauration", new Tache() { public void faire(SauvegardeReseau.Config c) throws Exception {
            char[] mdp = mdpSaisi != null && !mdpSaisi.isEmpty() ? mdpSaisi.toCharArray() : coffre.lire("archive");
            if (mdp == null) throw new Exception("Saisis le mot de passe de chiffrement de cette sauvegarde.");
            final String dossier = "restauration/" + new SimpleDateFormat("yyyy-MM-dd_HH'h'mm", Locale.FRANCE).format(new Date());
            final int[] cpt = new int[3];             // remis, identiques, mis de côté
            final JSONArray deCote = new JSONArray();
            SauvegardeReseau.Source dest = new SauvegardeReseau.Source() {
                public List<String> lister(String d) { return source.lister(d); }
                public byte[] lire(String ch) { return source.lire(ch); }
                public boolean ecrire(String ch, byte[] d) {
                    byte[] l = source.lire(ch);
                    if (l == null) { if (source.ecrire(ch, d)) { cpt[0]++; return true; } return false; }
                    if (Arrays.equals(l, d)) { cpt[1]++; return true; }
                    if (source.ecrire(dossier + "/" + ch, d)) { cpt[2]++; deCote.put(ch); return true; }
                    return false;
                }
            };
            try { SauvegardeReseau.restaurer(c, nom, mdp, dest, progression()); }
            finally { Arrays.fill(mdp, '\0'); }
            JSONObject o = new JSONObject();
            o.put("action", "restauree"); o.put("nom", nom); o.put("remis", cpt[0]); o.put("identiques", cpt[1]);
            o.put("misDeCote", deCote); o.put("dossier", dossier);
            noter("restauree", nom, null);
            rappel(o);
        }});
    }

    // ---------- mécanique ----------

    private abstract static class Tache {
        abstract void faire(SauvegardeReseau.Config c) throws Exception;
        void echec(String message) { }
    }

    private void lancer(String quoi, Tache t) { lancer(quoi, t, false); }

    private void lancer(final String quoi, final Tache t, final boolean auto) {
        if (!occupe.compareAndSet(false, true)) { rappelSimple(erreurJson("Une opération est déjà en cours.", quoi)); return; }
        new Thread(new Runnable() { public void run() {
            SauvegardeReseau.Config c = null;
            try {
                c = config();
                t.faire(c);
            } catch (Throwable e) {
                String m = e.getMessage() != null ? e.getMessage() : e.toString();
                t.echec(m);
                try {
                    JSONObject o = new JSONObject(); o.put("ok", false); o.put("action", quoi); o.put("erreur", m); o.put("auto", auto);
                    rappel(o);
                } catch (Exception ignored) { }
            } finally {
                if (c != null) Arrays.fill(c.motDePasse, '\0');
                occupe.set(false);
            }
        }}, "transfert-sauvegarde-" + quoi).start();
    }

    private SauvegardeReseau.Config config() throws Exception {
        JSONObject o = reglages();
        SauvegardeReseau.Config c = new SauvegardeReseau.Config();
        c.hote = o.optString("hote", ""); c.partage = o.optString("partage", ""); c.dossier = o.optString("dossier", "");
        c.utilisateur = o.optString("utilisateur", ""); c.domaine = o.optString("domaine", "");
        c.garder = o.optInt("garder", 12); c.prefixe = prefixe;
        char[] m = coffre.lire("nas");
        c.motDePasse = m != null ? m : new char[0];
        if (c.hote.trim().isEmpty()) throw new Exception("Indique l'adresse du NAS dans les réglages.");
        return c;
    }

    private SauvegardeReseau.Progression progression() {
        return new SauvegardeReseau.Progression() {
            long dernier = 0; int pct = -1;
            public void avancer(int p, String texte) {
                long t = System.currentTimeMillis();
                if (p == pct && t - dernier < 400) return;          // pas plus de deux rappels par seconde
                if (p != 100 && t - dernier < 150) return;
                dernier = t; pct = p;
                try { JSONObject o = new JSONObject(); o.put("action", "progres"); o.put("pourcent", p); o.put("texte", texte); rappel(o); }
                catch (Exception ignored) { }
            }
        };
    }

    private synchronized void noter(String etat, String texte, JSONObject details) {
        try {
            JSONArray a = new JSONArray(prefs.getString("journal", "[]")), b = new JSONArray();
            JSONObject e = details != null ? new JSONObject(details.toString()) : new JSONObject();
            e.put("date", maintenant()); e.put("etat", etat); e.put("texte", texte);
            b.put(e);
            for (int k = 0; k < a.length() && b.length() < 30; k++) b.put(a.get(k));
            prefs.edit().putString("journal", b.toString()).apply();
        } catch (Exception ignored) { }
    }

    private static String maintenant() {
        return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.FRANCE).format(new Date());
    }

    /** Vrai si le téléphone a une adresse sur un réseau local (Wi-Fi ou câble), sans permission. */
    static boolean reseauLocal() {
        try {
            Enumeration<NetworkInterface> l = NetworkInterface.getNetworkInterfaces();
            while (l != null && l.hasMoreElements()) {
                NetworkInterface n = l.nextElement();
                String nom = n.getName() == null ? "" : n.getName();
                if (!n.isUp() || n.isLoopback() || !(nom.startsWith("wlan") || nom.startsWith("eth") || nom.startsWith("swlan"))) continue;
                for (Enumeration<InetAddress> a = n.getInetAddresses(); a.hasMoreElements(); ) {
                    InetAddress x = a.nextElement();
                    if (x instanceof Inet4Address && x.isSiteLocalAddress()) return true;
                }
            }
        } catch (Exception ignored) { }
        return false;
    }

    private static String erreur(Exception e) { return erreur(e.getMessage() != null ? e.getMessage() : e.toString()); }
    private static String erreur(String m) { return erreurJson(m, null); }
    private static String erreurJson(String m, String action) {
        try { JSONObject o = new JSONObject(); o.put("ok", false); o.put("erreur", m); if (action != null) o.put("action", action); return o.toString(); }
        catch (Exception e) { return "{\"ok\":false}"; }
    }

    private void rappel(JSONObject o) { rappelSimple(o.toString()); }

    private void rappelSimple(final String arg) {
        vue.post(new Runnable() { public void run() {
            vue.evaluateJavascript("window.__nas&&window.__nas(" + arg + ")", null);
        }});
    }
}
