package fr.utillage.transfert;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.Charset;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * La page de partage : on dépose et on récupère des fichiers depuis n'importe quel navigateur, sans rien installer.
 *
 * Rien n'est servi, sauf la page vide, à un appareil qui n'est pas entré (voir Acces). Chaque demande est signée.
 * En protection renforcée, la liste, les noms et les fichiers sont chiffrés (Boite), dans les deux sens.
 * Écrit sans dépendance Android pour pouvoir être essayé sur un poste de travail.
 */
public class ServeurWeb {

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final int CONNEXIONS = 32, PAR_ADRESSE = 12, MORCEAU = 1 << 20, TRAME = 1 << 18;
    static final long GARDE = 200L << 20;          // place toujours laissée libre sur le téléphone
    private static final long TAILLE_MAX = 20L << 30;

    private final File racine;
    private final int port;
    private final boolean ecriture;
    private final ServeurFtp.Journal journal;
    private final Acces acces;
    private final SecureRandom hasard = new SecureRandom();
    private final byte[] sel = new byte[16];

    private ServerSocket ecoute;
    private volatile boolean tourne;
    private volatile int recus, envoyes, enCours;
    private volatile long activite = System.currentTimeMillis();
    private final Map<Socket, String> sockets = new HashMap<Socket, String>();

    /** Un fichier en cours de dépôt : invisible tant qu'il n'est pas entier. */
    private static final class Depot { String jeton, appareil, nom; File tmp; long taille, recu, vu; Historique.Ligne ligne; }
    private final Map<String, Depot> depots = new LinkedHashMap<String, Depot>();

    public ServeurWeb(File racine, int port, boolean ecriture, ServeurFtp.Journal journal, Acces acces) {
        this.racine = racine; this.port = port; this.ecriture = ecriture; this.journal = journal; this.acces = acces;
        hasard.nextBytes(sel);
    }

    private Apercu apercu;
    /** Qui sait dessiner les aperçus ; sans lui, seuls les textes se voient avant de télécharger. */
    public ServeurWeb apercu(Apercu a) { apercu = a; return this; }
    public Acces acces() { return acces; }
    public boolean ecriture() { return ecriture; }
    public boolean tourne() { return tourne; }
    public int port() { return ecoute != null ? ecoute.getLocalPort() : port; }
    public int recus() { return recus; }
    public int envoyes() { return envoyes; }
    /** Dernier fichier passé ou dernier appareil entré. Une page simplement ouverte ne compte pas. */
    public long activite() { return enCours > 0 ? System.currentTimeMillis() : activite; }
    /** Appareils entrés qui ont la page ouverte (elle relit la liste toutes les 2 s, 10 s si l'onglet est caché). */
    public int connectes() { int n = 0; long t = System.currentTimeMillis(); for (Acces.Appareil a : acces.appareils()) if (Acces.OK.equals(a.etat) && t - a.vu < 15000) n++; return n; }

    private void note(String t) { if (journal != null) { try { journal.ligne(t); } catch (Exception ignore) { } } }

    public synchronized void demarrer() throws IOException {
        if (tourne) return;
        if (!racine.exists() && !racine.mkdirs()) throw new IOException("Dossier inaccessible");
        ecoute = new ServerSocket();
        ecoute.setReuseAddress(true);
        ecoute.bind(new InetSocketAddress((InetAddress) null, port), 16);
        tourne = true;
        Thread t = new Thread(new Runnable() { public void run() { boucle(); } }, "web-ecoute");
        t.setDaemon(true);
        t.start();
    }

    /** Coupure franche : les transferts en cours s'arrêtent, les fichiers incomplets sont effacés, les clés aussi. */
    public synchronized void arreter() {
        tourne = false;
        try { if (ecoute != null) ecoute.close(); } catch (Exception ignore) { }
        couper(null);
        synchronized (depots) { for (Depot d : depots.values()) { d.tmp.delete(); d.ligne.clore("Partage arrêté"); } depots.clear(); }
        acces.fermer();
    }

    /** Ferme les connexions d'une adresse, ou toutes. */
    public void couper(String ip) {
        List<Socket> l = new ArrayList<Socket>();
        synchronized (sockets) { for (Map.Entry<Socket, String> e : sockets.entrySet()) if (ip == null || ip.equals(e.getValue())) l.add(e.getKey()); }
        for (Socket s : l) try { s.close(); } catch (Exception ignore) { }
    }

    private void boucle() {
        while (tourne) {
            try {
                final Socket s = ecoute.accept(); final String ip = s.getInetAddress().getHostAddress();
                boolean oui = Reseau.permise(s) && !acces.banni(ip);
                synchronized (sockets) { int n = 0; for (String x : sockets.values()) if (x.equals(ip)) n++; if (sockets.size() >= CONNEXIONS || n >= PAR_ADRESSE) oui = false; if (oui) sockets.put(s, ip); }
                if (!oui) { s.close(); continue; }
                s.setSoTimeout(30000);
                Thread t = new Thread(new Runnable() { public void run() { try { servir(s, ip); } finally { synchronized (sockets) { sockets.remove(s); } } } }, "web-client");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (tourne) note("Web : connexion refusée.");
            }
        }
    }

    // ---------- une requête ----------

    private static final class Demande { String methode, chemin, id, n, signature, hote; long taille = -1; }

    private void servir(Socket s, String ip) {
        try {
            BufferedInputStream in = new BufferedInputStream(s.getInputStream(), 32768);
            OutputStream out = new BufferedOutputStream(s.getOutputStream(), 32768);
            String ligne = lireLigne(in); if (ligne == null) return;
            String[] m = ligne.split(" "); if (m.length < 2) return;
            Demande d = new Demande(); d.methode = m[0]; d.chemin = m[1];
            String h; int lignes = 0;
            while ((h = lireLigne(in)) != null && !h.isEmpty()) {
                if (++lignes > 64) return;
                int p = h.indexOf(':'); if (p < 0) continue;
                String k = h.substring(0, p).trim().toLowerCase(Locale.US), v = h.substring(p + 1).trim();
                if (k.equals("content-length")) { try { d.taille = Long.parseLong(v); } catch (Exception e) { return; } }
                else if (k.equals("host")) d.hote = v; else if (k.equals("x-i")) d.id = v; else if (k.equals("x-n")) d.n = v; else if (k.equals("x-s")) d.signature = v;
            }
            if (!Reseau.hoteCorrect(d.hote)) texte(out, "403 Forbidden", "Adresse refusée.");
            else traiter(d, in, out, ip);
            out.flush();
        } catch (Exception e) {
            // connexion coupée en cours de route : rien à faire
        } finally {
            try { s.close(); } catch (Exception ignore) { }
        }
    }

    private void traiter(Demande d, InputStream in, OutputStream out, String ip) throws Exception {
        boolean get = "GET".equals(d.methode), post = "POST".equals(d.methode); String c = d.chemin;
        if (get && (c.equals("/") || c.startsWith("/?"))) { byte[] p = PagePartage.html().getBytes(UTF8); entete(out, "200 OK", "text/html; charset=utf-8", p.length, null); out.write(p); return; }
        if (get && c.equals("/accueil")) { json(out, "{\"renforce\":" + acces.renforce() + "}"); return; }
        if (post && c.equals("/entrer")) { entrer(corps(in, d.taille, 4096), out, ip); return; }
        if (get && c.startsWith("/f/")) { lien(c, out, ip); return; }

        Acces.Appareil a = acces.verifier(d.id, d.n, d.signature, d.methode, c, ip);
        if (a == null) { texte(out, "401 Unauthorized", "Accès refusé."); return; }
        if (post && c.equals("/partir")) { acces.deconnecter(a.id); json(out, "{}"); return; }
        if (get && c.equals("/liste") && !Acces.OK.equals(a.etat)) { json(out, "{\"etat\":\"" + a.etat + "\"}"); return; }
        if (!Acces.OK.equals(a.etat)) { texte(out, "403 Forbidden", "En attente de l'accord du téléphone."); return; }
        if (get && c.equals("/liste")) repondre(out, a, liste());
        else if (get && c.startsWith("/v/")) voir(c.substring(3).split("/"), a, out);
        else if (get && c.startsWith("/c/")) chiffre(c.substring(3), a, out);
        else if (post && c.equals("/depot")) ouvrirDepot(clair(corps(in, d.taille, 65536), a), a, out);
        else if (post && c.startsWith("/depot/")) suite(c.substring(7).split("/"), d.taille, in, a, out);
        else texte(out, "404 Not Found", "Page inconnue.");
    }

    private void entrer(byte[] b, OutputStream out, String ip) throws Exception {
        Map<String, Object> m; try { m = Json.objet(new String(b, UTF8)); } catch (RuntimeException e) { texte(out, "400 Bad Request", "Demande illisible."); return; }
        String id = Json.texte(m, "i", ""); boolean connu = acces.present(id);
        String e = acces.entrer(id, Json.texte(m, "m", ""), Json.texte(m, "p", ""), Json.texte(m, "nom", ""), ip);
        if (!connu && acces.present(id)) { activite = System.currentTimeMillis(); note(Acces.OK.equals(e) ? "Entré : " + ip + "." : "Demande d'accès de " + ip + ", à accepter."); }
        else if (Acces.CODE.equals(e) || Acces.REFUS.equals(e)) note("Accès refusé à " + ip + ".");
        else if (Acces.BLOQUE.equals(e)) note("Trop d'essais depuis " + ip + " : bloqué 10 minutes.");
        json(out, "{\"etat\":\"" + e + "\",\"renforce\":" + acces.renforce() + "}");
    }

    // ---------- voir avant de télécharger ----------

    /** ref : de quoi il s'agit ; ref/page/taille : une image. Ne compte pas comme un fichier envoyé. */
    private void voir(String[] p, Acces.Appareil a, OutputStream out) throws Exception {
        File f = parRef(p[0]); if (f == null) { texte(out, "404 Not Found", "Fichier introuvable."); return; }
        Apercu x = apercu == null ? SANS_DESSIN : apercu; activite = System.currentTimeMillis();
        if (p.length < 3) { repondre(out, a, Json.ecrire(x.fiche(f))); return; }
        int page, max; try { page = Integer.parseInt(p[1]); max = Integer.parseInt(p[2]); } catch (NumberFormatException e) { texte(out, "400 Bad Request", "Demande illisible."); return; }
        byte[] i = x.image(f, page, max); if (i == null) { texte(out, "404 Not Found", "Pas d'aperçu."); return; }
        if (acces.renforce()) { byte[] n = new byte[24]; hasard.nextBytes(n); i = Boite.fermer(i, n, a.boite); }
        entete(out, "200 OK", acces.renforce() ? "application/octet-stream" : "image/jpeg", i.length, null); out.write(i);
    }
    private static final Apercu SANS_DESSIN = new Apercu() { protected byte[] dessiner(File f, String g, int p, int m) { return null; } protected int pages(File f) { return 0; } };

    // ---------- télécharger ----------

    private String ref(File f) { try { java.security.MessageDigest h = java.security.MessageDigest.getInstance("SHA-256"); h.update(sel); return Acces.b64(h.digest(f.getName().getBytes(UTF8)), 15); } catch (Exception e) { throw new IllegalStateException(e); } }
    /** Le fichier d'une référence : seulement un de ceux de la liste, donc jamais un chemin choisi par l'autre bout. */
    private File parRef(String r) { for (File f : fichiers()) if (Acces.egal(ref(f), r)) return f; return null; }

    private void lien(String c, OutputStream out, String ip) throws IOException {
        String[] p = c.substring(3).split("[?]", 2), q = p.length > 1 ? p[1].split("[.]") : new String[0];
        Acces.Appareil a = q.length == 3 && !acces.renforce() ? acces.lien(q[0], q[1], q[2], p[0], ip) : null;
        if (a == null) { texte(out, "401 Unauthorized", "Ce lien n'est plus valable. Reviens sur la page du partage."); return; }
        File f = parRef(p[0]); if (f == null) { texte(out, "404 Not Found", "Fichier introuvable."); return; }
        entete(out, "200 OK", "application/octet-stream", f.length(), "attachment; filename*=UTF-8''" + encoder(f.getName()));
        InputStream fi = new FileInputStream(f); enCours(1); Historique.Ligne h = Historique.debut(Historique.ENVOYE, f.getName(), f.length(), a.nom);
        try { byte[] b = new byte[65536]; int n; while ((n = fi.read(b)) > 0) { if (!tourne) throw new IOException("arrêté"); out.write(b, 0, n); h.avance(n); } out.flush(); h.fini(null); } finally { fi.close(); enCours(-1); h.clore("Interrompu"); }
        parti(f, a);
    }

    /** Fichier chiffré : 8 octets tirés au hasard, puis des trames « longueur (4) ‖ boîte(dernière ? 1 : 0 ‖ contenu) ». */
    private void chiffre(String r, Acces.Appareil a, OutputStream out) throws IOException {
        File f = parRef(r); if (f == null) { texte(out, "404 Not Found", "Fichier introuvable."); return; }
        long t = f.length(), trames = Math.max(1, (t + TRAME - 1) / TRAME);
        entete(out, "200 OK", "application/octet-stream", 8 + t + trames * (4 + 16 + 1), null);
        byte[] nonce = new byte[24], tete = new byte[8], clair = new byte[TRAME + 1], sortie = new byte[4 + 16 + TRAME + 1]; hasard.nextBytes(tete); out.write(tete);
        System.arraycopy("partage1".getBytes(UTF8), 0, nonce, 0, 8); System.arraycopy(tete, 0, nonce, 8, 8);
        InputStream fi = new FileInputStream(f); enCours(1); Historique.Ligne h = Historique.debut(Historique.ENVOYE, f.getName(), t, a.nom);
        try {
            long reste = t;
            for (long i = 0; i < trames; i++) {
                int n = 0, veut = (int) Math.min(TRAME, reste); while (n < veut) { int x = fi.read(clair, 1 + n, veut - n); if (x < 0) throw new IOException("fichier raccourci"); n += x; }
                reste -= n; clair[0] = (byte) (i == trames - 1 ? 1 : 0); for (int k = 0; k < 8; k++) nonce[23 - k] = (byte) (i >>> (8 * k));
                int l = n + 1 + 16; for (int k = 0; k < 4; k++) sortie[k] = (byte) (l >>> (24 - 8 * k));
                Boite.fermer(clair, n + 1, nonce, a.boite, sortie, 4);
                if (!tourne) throw new IOException("arrêté"); out.write(sortie, 0, 4 + l); h.avance(n);
            }
            out.flush(); h.fini(null);
        } finally { fi.close(); enCours(-1); h.clore("Interrompu"); }
        parti(f, a);
    }

    private void parti(File f, Acces.Appareil a) { envoyes++; activite = System.currentTimeMillis(); note(f.getName() + " récupéré par " + a.nom + "."); }
    private synchronized void enCours(int d) { enCours += d; }

    // ---------- déposer, morceau par morceau ----------

    private void ouvrirDepot(byte[] b, Acces.Appareil a, OutputStream out) throws Exception {
        if (!ecriture) { texte(out, "403 Forbidden", "Le partage est en lecture seule."); return; }
        if (b == null) { texte(out, "400 Bad Request", "Demande illisible."); return; }
        Map<String, Object> m = Json.objet(new String(b, UTF8)); Depot d = new Depot(); d.taille = Json.nombre(m, "taille", -1); d.nom = nomSur(Json.texte(m, "nom", "")); d.appareil = a.id; d.vu = System.currentTimeMillis();
        if (d.taille < 0 || d.taille > TAILLE_MAX) { texte(out, "413 Payload Too Large", "Fichier trop gros."); return; }
        long promis = 0; int siens = 0;
        synchronized (depots) {
            for (java.util.Iterator<Depot> i = depots.values().iterator(); i.hasNext(); ) { Depot x = i.next(); if (System.currentTimeMillis() - x.vu > 600000) { x.tmp.delete(); x.ligne.clore("Interrompu"); i.remove(); } else { promis += x.taille - x.recu; if (x.appareil.equals(a.id)) siens++; } }
            if (siens >= 4) { texte(out, "429 Too Many Requests", "Trop de dépôts à la fois."); return; }
            if (racine.getUsableSpace() - promis - d.taille < GARDE) { texte(out, "507 Insufficient Storage", "Plus assez de place sur le téléphone."); return; }
            byte[] j = new byte[12]; hasard.nextBytes(j); d.jeton = Acces.b64(j); d.tmp = new File(racine, "." + d.jeton + ".partiel"); if (!d.tmp.createNewFile()) throw new IOException("jeton");
            d.ligne = Historique.debut(Historique.RECU, d.nom, d.taille, a.nom);
            depots.put(d.jeton, d);
        }
        if (d.taille == 0) finir(d, a);
        repondre(out, a, "{\"d\":\"" + d.jeton + "\",\"morceau\":" + MORCEAU + "}");
    }

    private void suite(String[] p, long taille, InputStream in, Acces.Appareil a, OutputStream out) throws Exception {
        Depot d; synchronized (depots) { d = depots.get(p[0]); }
        long pos; try { pos = Long.parseLong(p[1]); } catch (Exception e) { pos = -1; }
        if (d == null || !d.appareil.equals(a.id) || pos != d.recu) { texte(out, "409 Conflict", "Dépôt inconnu."); return; }
        enCours(1);
        try {
            byte[] b = corps(in, taille, MORCEAU + 64); int debut = 0;
            if (acces.renforce()) { b = clair(b, a); if (b == null || b.length < 8) { texte(out, "400 Bad Request", "Morceau abîmé."); return; } long o = 0; for (int i = 0; i < 8; i++) o = o << 8 | (b[i] & 255); if (o != pos) { texte(out, "400 Bad Request", "Morceau abîmé."); return; } debut = 8; }
            if (pos + b.length - debut > d.taille || b.length == debut) { texte(out, "400 Bad Request", "Taille inattendue."); return; }
            RandomAccessFile r = new RandomAccessFile(d.tmp, "rw"); try { r.seek(pos); r.write(b, debut, b.length - debut); } finally { r.close(); }
            d.recu += b.length - debut; d.ligne.avance(b.length - debut); d.vu = System.currentTimeMillis();
        } finally { enCours(-1); }
        if (d.recu == d.taille) finir(d, a);
        json(out, "{\"recu\":" + d.recu + "}");
    }

    private void finir(Depot d, Acces.Appareil a) throws IOException {
        synchronized (depots) { depots.remove(d.jeton); if (!tourne) { d.tmp.delete(); d.ligne.clore("Partage arrêté"); return; } File cible = libre(racine, d.nom); if (!d.tmp.renameTo(cible)) { d.tmp.delete(); d.ligne.clore("Écriture impossible"); throw new IOException("écriture impossible"); }
            d.ligne.fini(cible.getName()); recus++; activite = System.currentTimeMillis(); note(cible.getName() + " reçu de " + a.nom + "."); }
    }

    // ---------- lire et répondre ----------

    private static byte[] corps(InputStream in, long taille, int max) throws IOException {
        if (taille < 0 || taille > max) throw new IOException("taille refusée");
        byte[] b = new byte[(int) taille]; int n = 0; while (n < b.length) { int x = in.read(b, n, b.length - n); if (x < 0) throw new IOException("coupé"); n += x; } return b;
    }
    /** Contenu d'une demande : tel quel, ou sorti de sa boîte (nonce ‖ contrôle ‖ contenu) en protection renforcée. */
    private byte[] clair(byte[] b, Acces.Appareil a) {
        if (!acces.renforce()) return b; if (b.length < 40) return null;
        byte[] n = java.util.Arrays.copyOf(b, 24); return Boite.ouvrir(b, 24, b.length - 24, n, a.boite);
    }
    private void repondre(OutputStream o, Acces.Appareil a, String j) throws IOException {
        if (!acces.renforce()) { json(o, j); return; }
        byte[] n = new byte[24]; hasard.nextBytes(n); byte[] b = Boite.fermer(j.getBytes(UTF8), n, a.boite); entete(o, "200 OK", "application/octet-stream", b.length, null); o.write(b);
    }
    private void json(OutputStream o, String j) throws IOException { byte[] b = j.getBytes(UTF8); entete(o, "200 OK", "application/json; charset=utf-8", b.length, null); o.write(b); }
    private void texte(OutputStream o, String etat, String t) throws IOException { byte[] b = t.getBytes(UTF8); entete(o, etat, "text/plain; charset=utf-8", b.length, null); o.write(b); }

    private void entete(OutputStream o, String etat, String type, long taille, String disposition) throws IOException {
        StringBuilder b = new StringBuilder("HTTP/1.1 ").append(etat).append("\r\nContent-Type: ").append(type).append("\r\nContent-Length: ").append(taille).append("\r\n");
        if (disposition != null) b.append("Content-Disposition: ").append(disposition).append("\r\n");
        // la page n'appelle que le téléphone, ne s'affiche dans aucun autre site et ne laisse pas de trace
        b.append("Content-Security-Policy: default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data: blob:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'\r\n")
         .append("X-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\nReferrer-Policy: no-referrer\r\nCross-Origin-Resource-Policy: same-origin\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n");
        o.write(b.toString().getBytes(UTF8));
    }

    private static String lireLigne(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream(); int c;
        while ((c = in.read()) != -1) { if (c == '\n') break; if (c != '\r') b.write(c); if (b.size() > 8192) throw new IOException("ligne trop longue"); }
        if (c == -1 && b.size() == 0) return null;
        return new String(b.toByteArray(), UTF8);
    }

    // ---------- noms et liste ----------

    static File libre(File dossier, String nom) {
        File f = new File(dossier, nom); int p = nom.lastIndexOf('.');
        for (int k = 1; f.exists() && k < 5000; k++) f = new File(dossier, p > 0 ? nom.substring(0, p) + " (" + k + ")" + nom.substring(p) : nom + " (" + k + ")");
        return f;
    }

    /** Ne garde que le nom du fichier, jamais un chemin, jamais un fichier caché : on ne sort pas du dossier partagé. */
    static String nomSur(String nom) {
        String n = nom.replace('\\', '/'); n = n.substring(n.lastIndexOf('/') + 1).replaceAll("[\\x00-\\x1f\\x7f:*?\"<>|\u202a-\u202e\u2066-\u2069]", "_").trim();
        if (n.startsWith(".")) n = "_" + n.substring(1);
        if (n.length() > 150) { int p = n.lastIndexOf('.'); String e = p > 0 && n.length() - p <= 12 ? n.substring(p) : ""; n = n.substring(0, 150 - e.length()) + e; }
        return n.isEmpty() || n.equals("_") ? "fichier-" + System.currentTimeMillis() : n;
    }

    static String encoder(String s) {
        StringBuilder b = new StringBuilder();
        for (byte x : s.getBytes(UTF8)) { int v = x & 255; if ((v >= 'a' && v <= 'z') || (v >= 'A' && v <= 'Z') || (v >= '0' && v <= '9') || v == '.' || v == '-' || v == '_') b.append((char) v); else b.append('%').append(String.format("%02X", v)); }
        return b.toString();
    }

    /** Fichiers complets, le plus récent en premier. Les copies en cours (nom en « . ») ne se voient pas. */
    private List<File> fichiers() {
        File[] l = racine.listFiles(); List<File> r = new ArrayList<File>();
        if (l != null) for (File f : l) if (f.isFile() && !f.getName().startsWith(".")) r.add(f);
        Collections.sort(r, new java.util.Comparator<File>() { public int compare(File a, File b) { return Long.compare(b.lastModified(), a.lastModified()); } });
        return r;
    }

    private String liste() {
        List<Object> l = new ArrayList<Object>();
        for (File f : fichiers()) { Map<String, Object> m = new LinkedHashMap<String, Object>(); m.put("r", ref(f)); m.put("nom", f.getName()); m.put("taille", f.length()); m.put("date", f.lastModified()); String g = Apercu.genre(f.getName()); m.put("g", apercu != null || g.equals(Apercu.TEXTE) ? g : Apercu.AUCUN); l.add(m); }
        Map<String, Object> o = new LinkedHashMap<String, Object>(); o.put("etat", "ok"); o.put("ecriture", ecriture); o.put("fichiers", l); return Json.ecrire(o);
    }

    /** java fr.utillage.transfert.ServeurWeb &lt;dossier&gt; [port] [renforce] : essai depuis un poste. */
    public static void main(String[] args) throws Exception {
        final ServeurWeb s = new ServeurWeb(new File(args.length > 0 ? args[0] : "."), args.length > 1 ? Integer.parseInt(args[1]) : 8080, true, new ServeurFtp.Journal() { public void ligne(String t) { System.out.println("[web] " + t); } }, new Acces(args.length > 2, false));
        s.demarrer(); System.out.println("PRET " + s.port() + " " + s.acces.secret() + " " + s.acces.code());
        java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(System.in)); String l;     // commandes des essais
        try { s.apercu((Apercu) Class.forName("ApercuEssai").getConstructor().newInstance()); } catch (Exception sansDessin) { /* essai sans aperçu */ }
        while ((l = r.readLine()) != null) {
            String[] p = l.split(" ");
            if (p[0].equals("liste")) { StringBuilder b = new StringBuilder("APPAREILS"); for (Acces.Appareil a : s.acces.appareils()) b.append(' ').append(a.id).append(',').append(a.etat).append(',').append(a.chiffres); System.out.println(b); }
            else if (p[0].equals("oui")) { s.acces.repondre(p[1], true); System.out.println("FAIT"); } else if (p[0].equals("bannir")) { s.couper(s.acces.bannir(p[1])); System.out.println("FAIT"); }
            else if (p[0].equals("associer")) System.out.println("ASSOCIE " + s.acces.associer(p[1])); else if (p[0].equals("secret")) System.out.println("SECRET " + s.acces.secret() + " " + s.acces.code());
            else if (p[0].equals("fin")) { s.arreter(); System.out.println("ARRETE"); }
        }
    }
}
