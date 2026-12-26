package fr.utillage.transfert;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.OpenableColumns;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Le pont entre l'écran web (transfert.js) et Android, prêt à l'emploi.
 * L'application hôte n'a plus à réécrire les méthodes de PONT.md :
 *
 * <pre>
 *   pont = new PontTransfert(this, webView);
 *   webView.addJavascriptInterface(pont, "NBTransfert");
 *   // dans onActivityResult :
 *   if (pont.resultat(requestCode, resultCode, data)) return;
 * </pre>
 *
 * transfert.js cherche les méthodes dans window.NB puis dans window.NBTransfert : un hôte
 * qui a déjà son propre objet NB n'a rien à fusionner.
 */
public class PontTransfert {

    public static final int CODE_AJOUT = 4202;

    private final Activity activite;
    private final WebView vue;
    private final File dossier;
    private final boolean prive;

    /** Dossier propre à l'application (Android/data/…/files/Transfert) : aucune permission de stockage. */
    public PontTransfert(Activity a, WebView v) { this(a, v, dossierParDefaut(a), true); }

    public PontTransfert(Activity a, WebView v, File dossier, boolean prive) {
        this.activite = a; this.vue = v; this.dossier = dossier; this.prive = prive;
        dossier.mkdirs();
        FournisseurFichiers.racine(dossier);
        Historique.garder(new File(a.getFilesDir(), "transferts.json"));     // hors du dossier partagé
    }

    public static File dossierParDefaut(Context c) {
        File d = c.getExternalFilesDir("Transfert");
        if (d == null) d = new File(c.getFilesDir(), "Transfert");
        d.mkdirs();
        return d;
    }

    // ---------- partage ----------

    @JavascriptInterface public String ftpDispo() { return "1"; }

    @JavascriptInterface
    public String ftpDemarrer(String json) {
        try {
            JSONObject o = new JSONObject(json == null ? "{}" : json);
            ServiceFtp.reglerLocalSend(o.optBoolean("localsend", true), o.optString("alias", ""),
                    o.optString("pin", ""), o.optBoolean("accordAuto", false));
            ServiceFtp.Choix x = new ServiceFtp.Choix();
            x.port = o.optInt("port", 2121); x.minutes = o.optInt("minutes", 15); x.ecriture = o.optBoolean("ecriture", true);
            x.renforce = o.optBoolean("renforce", false); x.accord = o.optBoolean("accord", false);
            x.ftp = o.optBoolean("ftp", false); x.tls = o.optBoolean("tls", false); x.utilisateur = o.optString("utilisateur", ""); x.motDePasse = o.optString("motDePasse", "");
            ServiceFtp.ouvrir(activite.getApplicationContext(), dossier, x);
            return "{\"ok\":true}";
        } catch (Exception e) {
            return erreur(e.getMessage() != null ? e.getMessage() : e.toString());
        }
    }

    // ---------- qui est relié (0.6.0) ----------

    /** {id, quoi} : accepter, refuser, deconnecter ou bannir. */
    @JavascriptInterface public void ftpAppareil(String json) {
        Acces a = ServiceFtp.acces(); if (a == null) return;
        try {
            JSONObject o = new JSONObject(json); String id = o.optString("id"), q = o.optString("quoi");
            if ("accepter".equals(q)) { a.repondre(id, true); ServiceFtp.activite(); } else if ("refuser".equals(q)) a.repondre(id, false); else if ("deconnecter".equals(q)) a.deconnecter(id); else if ("bannir".equals(q)) ServiceFtp.bannir(id);
        } catch (Exception ignore) { }
    }
    /** Le téléphone a lu le code QR affiché par un ordinateur. "1" si c'en était un. */
    @JavascriptInterface public String ftpAssocier(String texte) { Acces a = ServiceFtp.acces(); return a != null && a.associer(texte) ? "1" : null; }
    /** Mot de passe tiré au hasard, pour le FTP. */
    @JavascriptInterface public String ftpMotDePasse() { java.security.SecureRandom h = new java.security.SecureRandom(); String A = "abcdefghjkmnpqrstuvwxyz23456789"; StringBuilder b = new StringBuilder(); for (int i = 0; i < 10; i++) b.append(A.charAt(h.nextInt(A.length()))); return b.toString(); }
    /** ouvrir, fermer, ou reglage (le point d'accès d'Android, avec Internet). */
    @JavascriptInterface public void ftpWifi(String quoi) {
        if ("ouvrir".equals(quoi)) WifiDirect.ouvrir(activite); else if ("fermer".equals(quoi)) WifiDirect.arreter(); else if ("reglage".equals(quoi)) WifiDirect.reglagePointAcces(activite); else if ("apAutoriser".equals(quoi)) PointAcces.demanderAutorisation(activite); else if ("apOuvrir".equals(quoi)) PointAcces.ouvrir(activite);
    }

    @JavascriptInterface public void ftpArreter() { ServiceFtp.fermer(activite.getApplicationContext()); }

    @JavascriptInterface
    public String ftpEtat() {
        try {
            JSONObject o = new JSONObject();
            ServeurFtp s = ServiceFtp.serveur();
            ServeurWeb w = ServiceFtp.web();
            o.put("actif", ServiceFtp.actif());
            o.put("port", s != null ? s.port() : 0);
            o.put("version", "0.8.0");
            o.put("fermeDans", ServiceFtp.fermeDans());
            o.put("securite", WifiDirect.securiteReseau(activite));
            JSONObject wi = new JSONObject(); wi.put("possible", WifiDirect.possible(activite)); wi.put("etat", WifiDirect.etat()); wi.put("nom", WifiDirect.nom()); wi.put("motDePasse", WifiDirect.motDePasse()); wi.put("clients", WifiDirect.clients()); wi.put("raison", WifiDirect.raison()); o.put("wifi", wi);
            JSONObject pa = new JSONObject(); pa.put("possible", PointAcces.possible()); pa.put("autorise", PointAcces.autorise(activite)); pa.put("etat", PointAcces.etat(activite)); pa.put("raison", PointAcces.raison()); o.put("ap", pa);
            o.put("rejoindre", Rejoindre.possible());
            Acces ac = ServiceFtp.acces();
            if (ac != null && ServiceFtp.actif()) {
                JSONObject q = new JSONObject(); q.put("renforce", ac.renforce()); q.put("code", ac.code()); q.put("secret", ac.secret()); JSONArray l = new JSONArray(); long t = System.currentTimeMillis();
                for (Acces.Appareil x : ac.appareils()) { JSONObject e = new JSONObject(); e.put("id", x.id); e.put("nom", x.nom); e.put("ip", x.ip); e.put("etat", x.etat); e.put("chiffres", x.chiffres); e.put("la", t - x.vu < 15000); l.put(e); }
                q.put("appareils", l); o.put("acces", q);
            }
            o.put("portWeb", ServiceFtp.portWeb());
            o.put("adresses", new JSONArray(ServiceFtp.adresses()));
            o.put("dossier", dossier.getAbsolutePath());
            o.put("prive", prive);
            o.put("ecriture", w != null ? w.ecriture() : JSONObject.NULL);
            LocalSend ls = ServiceFtp.localSend();
            o.put("recus", (s != null ? s.recus() : 0) + (w != null ? w.recus() : 0) + (ls != null ? ls.recus() : 0));
            o.put("connectes", w != null ? w.connectes() : 0);     // navigateurs qui ont la page ouverte en ce moment
            o.put("envoyes", (s != null ? s.envoyes() : 0) + (w != null ? w.envoyes() : 0) + (ls != null ? ls.envoyes() : 0));
            o.put("ls", etatLocalSend(ls));
            o.put("erreur", ServiceFtp.erreur() != null ? ServiceFtp.erreur() : JSONObject.NULL);
            o.put("manque", new JSONArray(ServiceFtp.manques(activite)));
            JSONArray f = new JSONArray();
            File[] l = dossier.listFiles();
            if (l != null) {
                Arrays.sort(l, new Comparator<File>() {
                    public int compare(File a, File b) { return Long.compare(b.lastModified(), a.lastModified()); }
                });
                for (File x : l) {
                    if (x.getName().startsWith(".")) continue;     // fichiers en cours de réception LocalSend
                    JSONObject e = new JSONObject();
                    e.put("nom", x.getName());
                    e.put("taille", x.isDirectory() ? -1 : x.length());
                    e.put("date", x.lastModified());
                    f.put(e);
                }
            }
            o.put("fichiers", f);
            o.put("transferts", new JSONArray(Json.ecrire(Historique.liste())));
            o.put("journal", new JSONArray(ServiceFtp.journal()));
            return o.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static Object etatLocalSend(LocalSend l) throws Exception {
        JSONObject o = new JSONObject();
        o.put("active", ServiceFtp.localSendActif());
        o.put("actif", l != null && l.tourne());
        o.put("alias", l != null ? l.alias() : ServiceFtp.aliasParDefaut());
        if (l == null) return o;
        o.put("port", l.port());
        o.put("empreinte", l.empreinte().substring(0, 8));
        JSONArray a = new JSONArray();
        for (LocalSend.Appareil x : l.appareils()) {
            JSONObject j = new JSONObject();
            j.put("empreinte", x.empreinte); j.put("alias", x.alias); j.put("ip", x.ip);
            j.put("type", x.type == null ? JSONObject.NULL : x.type);
            j.put("modele", x.modele == null ? JSONObject.NULL : x.modele);
            a.put(j);
        }
        o.put("appareils", a);
        LocalSend.Demande d = l.demande();
        if (d != null) {
            JSONObject j = new JSONObject();
            j.put("session", d.session); j.put("alias", d.alias); j.put("ip", d.ip); j.put("total", d.total);
            JSONArray f = new JSONArray();
            for (java.util.Map<String, Object> x : d.fichiers) {
                JSONObject e = new JSONObject();
                e.put("nom", Json.texte(x, "fileName", "?"));
                e.put("taille", Json.nombre(x, "size", 0));
                f.put(e);
            }
            j.put("fichiers", f);
            o.put("demande", j);
        }
        return o;
    }

    // ---------- LocalSend ----------

    /** Relance les annonces et balaie le sous-réseau. Rappel : __ls({action:"recherche", trouves}). */
    @JavascriptInterface
    public void lsRechercher() {
        final LocalSend l = ServiceFtp.localSend();
        if (l == null) { rappel("__ls", erreur("LocalSend n'est pas démarré : ouvre le partage.")); return; }
        new Thread(new Runnable() { public void run() {
            l.annoncer();
            int n = l.balayer(ServiceFtp.adresses());
            rappel("__ls", "{\"action\":\"recherche\",\"trouves\":" + Math.max(n, l.appareils().size()) + "}");
        }}, "transfert-ls-recherche").start();
    }

    /** Ajoute un appareil par son adresse (quand ni l'annonce ni le balayage ne passent). */
    @JavascriptInterface
    public void lsAjouter(final String ip) {
        final LocalSend l = ServiceFtp.localSend();
        if (l == null) { rappel("__ls", erreur("LocalSend n'est pas démarré : ouvre le partage.")); return; }
        new Thread(new Runnable() { public void run() {
            try {
                LocalSend.Appareil a = l.enregistrer(ip.trim(), LocalSend.PORT, "https", null);
                rappel("__ls", "{\"action\":\"ajoute\",\"alias\":" + JSONObject.quote(a != null ? a.alias : ip) + "}");
            } catch (Exception e) {
                rappel("__ls", erreur("Aucun appareil LocalSend à " + ip + " (" + e.getMessage() + ")."));
            }
        }}, "transfert-ls-ajout").start();
    }

    /** Envoie les fichiers cochés : {empreinte, fichiers[], pin}. Rappels __ls progres / fini / erreur. */
    @JavascriptInterface
    public void lsEnvoyer(final String json) {
        final LocalSend l = ServiceFtp.localSend();
        if (l == null) { rappel("__ls", erreur("LocalSend n'est pas démarré : ouvre le partage.")); return; }
        new Thread(new Runnable() { public void run() {
            try {
                JSONObject o = new JSONObject(json);
                final LocalSend.Appareil a = l.appareil(o.optString("empreinte", ""));
                if (a == null) throw new Exception("Cet appareil n'est plus visible. Relance la recherche.");
                JSONArray noms = o.optJSONArray("fichiers");
                List<File> f = new ArrayList<File>();
                for (int k = 0; noms != null && k < noms.length(); k++) { File x = fichier(noms.getString(k)); if (x != null) f.add(x); }
                if (f.isEmpty()) throw new Exception("Aucun fichier à envoyer.");
                rappel("__ls", "{\"action\":\"attente\",\"alias\":" + JSONObject.quote(a.alias) + "}");
                int n = l.envoyer(a, f, o.optString("pin", ""), new LocalSend.Progres() {
                    public void fichier(String nom, int fait, int total) {
                        if (nom != null) rappel("__ls", "{\"action\":\"progres\",\"nom\":" + JSONObject.quote(nom) + ",\"fait\":" + fait + ",\"total\":" + total + "}");
                    }
                });
                rappel("__ls", "{\"action\":\"fini\",\"fait\":" + n + ",\"alias\":" + JSONObject.quote(a.alias) + "}");
            } catch (LocalSend.Refus r) {
                rappel("__ls", "{\"ok\":false,\"code\":" + r.code + ",\"erreur\":" + JSONObject.quote(r.getMessage()) + "}");
            } catch (Exception e) {
                rappel("__ls", erreur(e.getMessage() != null ? e.getMessage() : e.toString()));
            }
        }}, "transfert-ls-envoi").start();
    }

    /** Réponse de l'utilisateur à une demande de réception. */
    @JavascriptInterface
    public void lsRepondre(String session, boolean oui) {
        LocalSend l = ServiceFtp.localSend();
        if (l != null) l.repondre(session, oui);
    }

    /** Vérification approfondie : le téléphone se connecte à lui-même. Bloque au plus 3 s. */
    @JavascriptInterface
    public String ftpTester() {
        JSONArray r = new JSONArray();
        for (String l : ServiceFtp.autoTest()) {
            String[] p = l.split("\\|", 3);
            JSONArray e = new JSONArray();
            e.put("1".equals(p[0])); e.put(p[1]); e.put(p.length > 2 ? p[2] : "");
            r.put(e);
        }
        return r.toString();
    }

    /** Oublie une ligne de l'historique (son id), ou tout ce qui est terminé (texte vide). Les fichiers restent. */
    @JavascriptInterface public void ftpOublier(String id) { Historique.oublier(id == null || id.isEmpty() ? null : id); }

    // ---------- aller chez l'autre, et voir avant d'ouvrir (0.8.0) ----------

    /** {ssid, motDePasse, url} : se relie au Wi-Fi de l'autre pour cette application seulement, puis ouvre sa page. */
    @JavascriptInterface public void ftpRejoindre(String json) {
        try { JSONObject o = new JSONObject(json); Rejoindre.aller(activite, dossier, o.optString("ssid", ""), o.optString("motDePasse", ""), o.optString("url", ""), new Rejoindre.Suivi() { public void dit(String etat, String texte) { rappel("__ftRejoint", "{\"etat\":" + JSONObject.quote(etat) + ",\"texte\":" + JSONObject.quote(texte) + "}"); } }); } catch (Exception ignore) { }
    }

    /** {nom, page, max, jeton} : aperçu d'un fichier du dossier. Réponse par window.__ftpApercu({jeton, genre, pages, texte, image}). */
    @JavascriptInterface public void ftpApercu(final String json) {
        new Thread(new Runnable() { public void run() { try {
            JSONObject o = new JSONObject(json); File f = fichier(o.getString("nom")); if (f == null) return; int page = o.optInt("page", 0), max = o.optInt("max", 1200);
            JSONObject r = max <= 240 ? new JSONObject() : new JSONObject(Json.ecrire(ApercuAndroid.UN.fiche(f))); r.put("jeton", o.optString("jeton")); byte[] i = ApercuAndroid.UN.image(f, page, max); if (i != null) r.put("image", android.util.Base64.encodeToString(i, android.util.Base64.NO_WRAP)); rappel("__ftpApercu", r.toString());
        } catch (Exception ignore) { } } }, "transfert-apercu").start();
    }

    // ---------- fichiers du dossier partagé ----------

    private File fichier(String nom) {
        if (nom == null || nom.isEmpty() || nom.contains("/") || nom.contains("\\") || nom.equals("..")) return null;
        File f = new File(dossier, nom);
        return f.isFile() ? f : null;
    }

    @JavascriptInterface
    public void ftpAjouter() {
        activite.runOnUiThread(new Runnable() { public void run() {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            try { activite.startActivityForResult(i, CODE_AJOUT); }
            catch (ActivityNotFoundException e) { rappel("__ftpAjout", "-1"); }
        }});
    }

    /** À appeler depuis onActivityResult de l'hôte. Vrai si la réponse était pour nous. */
    public boolean resultat(int code, int resultat, Intent data) {
        if (code == Rejoindre.CODE) return Rejoindre.fichiersChoisis(resultat, data);
        if (code != CODE_AJOUT) return false;
        if (resultat != Activity.RESULT_OK || data == null) { rappel("__ftpAjout", "0"); return true; }
        final List<Uri> uris = new ArrayList<Uri>();
        ClipData clip = data.getClipData();
        if (clip != null) for (int k = 0; k < clip.getItemCount(); k++) uris.add(clip.getItemAt(k).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        new Thread(new Runnable() { public void run() {
            int n = 0;
            for (Uri u : uris) if (copier(u)) n++;
            ServiceFtp.activite();
            rappel("__ftpAjout", String.valueOf(n));
        }}, "transfert-ajout").start();
        return true;
    }

    private boolean copier(Uri u) {
        String nom = null;
        Cursor c = null;
        try {
            c = activite.getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) nom = c.getString(0);
        } catch (Exception ignore) {
        } finally { if (c != null) c.close(); }
        if (nom == null) nom = u.getLastPathSegment();
        if (nom == null) nom = "fichier";
        nom = nom.replace('/', '_').replace('\\', '_');
        File cible = new File(dossier, nom);
        int k = 1;
        String base = nom, ext = "";
        int p = nom.lastIndexOf('.');
        if (p > 0) { base = nom.substring(0, p); ext = nom.substring(p); }
        while (cible.exists()) cible = new File(dossier, base + " (" + (k++) + ")" + ext);
        InputStream in = null; OutputStream out = null; File tmp = null;
        try {
            in = activite.getContentResolver().openInputStream(u);
            if (in == null) return false;
            tmp = new File(dossier, "." + cible.getName() + ".partiel");   // invisible en face tant qu'il n'est pas entier
            out = new FileOutputStream(tmp);
            byte[] b = new byte[65536]; int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            out.close(); out = null;
            if (!tmp.renameTo(cible)) throw new java.io.IOException("copie impossible");
            ServiceFtp.noter("Ajouté depuis le téléphone : " + cible.getName());
            return true;
        } catch (Exception e) {
            if (tmp != null) tmp.delete();
            ServiceFtp.noter("Ajout impossible : " + nom + " (" + e.getMessage() + ")");
            return false;
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignore) { }
            try { if (out != null) out.close(); } catch (Exception ignore) { }
        }
    }

    @JavascriptInterface
    public String ftpOuvrir(String nom) {
        File f = fichier(nom); if (f == null) return null;
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(FournisseurFichiers.uri(activite, f), FournisseurFichiers.type(f.getName()));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try { activite.startActivity(i); return "1"; } catch (ActivityNotFoundException e) { return null; }
    }

    @JavascriptInterface
    public void ftpPartager(String nom) {
        File f = fichier(nom); if (f == null) return;
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType(FournisseurFichiers.type(f.getName()));
        i.putExtra(Intent.EXTRA_STREAM, FournisseurFichiers.uri(activite, f));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        Intent ch = Intent.createChooser(i, f.getName());
        ch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { activite.startActivity(ch); } catch (Exception ignore) { }
    }

    @JavascriptInterface
    public String ftpSupprimer(String nom) {
        File f = fichier(nom);
        if (f != null && f.delete()) { ServiceFtp.noter("Supprimé : " + nom); return "1"; }
        return null;
    }

    // ---------- client : déposer sur un serveur existant ----------

    @JavascriptInterface
    public void ftpcLister(final String json) {
        new Thread(new Runnable() { public void run() {
            ClientFtp c = new ClientFtp();
            try {
                JSONObject o = new JSONObject(json);
                connecter(c, o);
                JSONArray e = new JSONArray();
                for (ClientFtp.Entree x : c.lister()) {
                    JSONObject j = new JSONObject();
                    j.put("nom", x.nom); j.put("dossier", x.dossier); j.put("taille", x.taille);
                    e.put(j);
                }
                JSONObject r = new JSONObject();
                r.put("action", "liste"); r.put("dossier", c.dossier()); r.put("entrees", e);
                rappel("__ftpc", r.toString());
            } catch (Exception e) {
                rappel("__ftpc", erreur(e.getMessage() != null ? e.getMessage() : e.toString()));
            } finally { c.fermer(); }
        }}, "transfert-client").start();
    }

    @JavascriptInterface
    public void ftpcEnvoyer(final String json) {
        new Thread(new Runnable() { public void run() {
            ClientFtp c = new ClientFtp();
            try {
                JSONObject o = new JSONObject(json);
                JSONArray noms = o.optJSONArray("fichiers");
                if (noms == null) noms = o.optJSONArray("noms");
                if (noms == null) noms = new JSONArray();
                connecter(c, o);
                int fait = 0;
                for (int k = 0; k < noms.length(); k++) {
                    String nom = noms.getString(k);
                    File f = fichier(nom); if (f == null) continue;
                    JSONObject p = new JSONObject();
                    p.put("action", "progres"); p.put("nom", nom); p.put("fait", fait); p.put("total", noms.length());
                    rappel("__ftpc", p.toString());
                    Historique.Ligne h = Historique.debut(Historique.ENVOYE, nom, f.length(), "Serveur " + o.optString("hote", ""));
                    try { c.envoyerFichier(f, nom, h); h.fini(null); } finally { h.clore("Interrompu"); }
                    ServiceFtp.noter("Envoyé au serveur : " + nom);
                    fait++;
                }
                JSONObject r = new JSONObject();
                r.put("action", "fini"); r.put("fait", fait);
                rappel("__ftpc", r.toString());
            } catch (Exception e) {
                rappel("__ftpc", erreur(e.getMessage() != null ? e.getMessage() : e.toString()));
            } finally { c.fermer(); }
        }}, "transfert-client").start();
    }

    private static void connecter(ClientFtp c, JSONObject o) throws Exception {
        String hote = o.optString("hote", "").trim();
        if (hote.isEmpty()) throw new Exception("Adresse du serveur vide.");
        c.connecter(hote, o.optInt("port", 21), o.optString("utilisateur", ""), o.optString("motDePasse", ""));
        String ch = o.optString("chemin", "").trim();
        if (!ch.isEmpty() && !ch.equals("/")) c.aller(ch);
    }

    // ---------- utilitaires ----------

    private static String erreur(String m) {
        try { JSONObject o = new JSONObject(); o.put("ok", false); o.put("erreur", m); return o.toString(); }
        catch (Exception e) { return "{\"ok\":false}"; }
    }

    private void rappel(final String fonction, final String arg) {
        vue.post(new Runnable() { public void run() {
            vue.evaluateJavascript("window." + fonction + "&&window." + fonction + "(" + arg + ")", null);
        }});
    }
}
