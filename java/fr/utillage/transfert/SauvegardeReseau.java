package fr.utillage.transfert;

import com.hierynomus.msdtyp.AccessMask;
import com.hierynomus.msfscc.FileAttributes;
import com.hierynomus.msfscc.fileinformation.FileIdBothDirectoryInformation;
import com.hierynomus.mssmb2.SMB2CreateDisposition;
import com.hierynomus.mssmb2.SMB2CreateOptions;
import com.hierynomus.mssmb2.SMB2ShareAccess;
import com.hierynomus.smbj.SMBClient;
import com.hierynomus.smbj.SmbConfig;
import com.hierynomus.smbj.auth.AuthenticationContext;
import com.hierynomus.smbj.connection.Connection;
import com.hierynomus.smbj.session.Session;
import com.hierynomus.smbj.share.DiskShare;
import com.hierynomus.smbj.share.File;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Date;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Sauvegarde chiffrée sur un partage réseau (NAS, box, PC Windows) : SMB 2/3, le plus standard.
 *
 * - Les fichiers de l'application (données, photos, documents) sont mis dans une archive ZIP,
 *   chiffrée au fil de l'eau (AES-256-GCM par morceaux de 1 Mo, clé tirée du mot de passe de
 *   sauvegarde par PBKDF2-SHA256) : sur le NAS, le fichier est illisible sans ce mot de passe.
 * - Les N dernières sauvegardes sont gardées (12 par défaut), les plus anciennes effacées.
 * - Aucune classe Android : la partie réseau et chiffrement s'essaie sur un poste (tests/).
 *
 * Format d'un fichier .usave :
 *   "USAVE001" | sel (16) | itérations (int) | préfixe de nonce (8)
 *   puis des morceaux : longueur (int, bit de poids fort = dernier morceau) | AES-GCM(morceau)
 *   nonce = préfixe ‖ numéro du morceau (int) ; données associées = numéro ‖ « dernier ».
 *   Un morceau manquant, déplacé ou altéré, ou une archive tronquée, est refusé.
 */
public final class SauvegardeReseau {
    private SauvegardeReseau() { }

    /** Les fichiers de l'application hôte, par chemins relatifs (« donnees/operations.json »). */
    public interface Source {
        /** Noms des fichiers et sous-dossiers (ceux-ci terminés par « / ») d'un dossier ; vide s'il n'existe pas. */
        List<String> lister(String dossier);
        byte[] lire(String chemin);
        boolean ecrire(String chemin, byte[] donnees);
    }

    public interface Progression { void avancer(int pourcent, String texte); }

    /** Une Source sur un dossier ordinaire (application de test, essais sur poste). */
    public static Source dossier(final java.io.File racine) {
        return new Source() {
            private java.io.File f(String ch) throws IOException {
                java.io.File x = new java.io.File(racine, ch);
                if (!x.getCanonicalPath().startsWith(racine.getCanonicalPath())) throw new IOException("hors du dossier");
                return x;
            }
            public List<String> lister(String d) {
                List<String> out = new ArrayList<>();
                try {
                    String[] l = f(d).list();
                    if (l == null) return out;
                    Arrays.sort(l);
                    for (String n : l) out.add(new java.io.File(f(d), n).isDirectory() ? n + "/" : n);
                } catch (IOException ignored) { }
                return out;
            }
            public byte[] lire(String ch) {
                try {
                    java.io.File x = f(ch); if (!x.isFile()) return null;
                    try (InputStream in = new java.io.FileInputStream(x)) {
                        ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[65536]; int n;
                        while ((n = in.read(b)) > 0) o.write(b, 0, n);
                        return o.toByteArray();
                    }
                } catch (IOException e) { return null; }
            }
            public boolean ecrire(String ch, byte[] d) {
                try {
                    java.io.File x = f(ch); x.getParentFile().mkdirs();
                    try (OutputStream o = new java.io.FileOutputStream(x)) { o.write(d); }
                    return true;
                } catch (IOException e) { return false; }
            }
        };
    }

    public static final class Config {
        public String hote = "";        // nas.local, 192.168.1.10, \\NAS\partage ou smb://NAS/partage/dossier
        public String partage = "";     // nom du partage (ex. « sauvegardes »)
        public String dossier = "";     // sous-dossier dans le partage (ex. « Mes comptes »)
        public String utilisateur = "";
        public String domaine = "";
        public char[] motDePasse = new char[0];
        public String prefixe = "sauvegarde";
        public int garder = 12;

        /** Accepte aussi une adresse complète : \\NAS\partage\dossier ou smb://NAS/partage/dossier. */
        public void normaliser() {
            String h = hote == null ? "" : hote.trim().replace('\\', '/');
            if (h.toLowerCase(Locale.ROOT).startsWith("smb:")) h = h.substring(4);
            while (h.startsWith("/")) h = h.substring(1);
            String[] p = h.split("/", 3);
            hote = p[0];
            if (p.length > 1 && (partage == null || partage.isEmpty())) partage = p[1];
            if (p.length > 2 && (dossier == null || dossier.isEmpty())) dossier = p[2];
            partage = partage == null ? "" : partage.replace('\\', '/').replaceAll("^/+|/+$", "");
            dossier = dossier == null ? "" : dossier.replace('\\', '/').replaceAll("^/+|/+$", "");
            if (garder < 1) garder = 1;
            prefixe = prefixe == null || prefixe.isEmpty() ? "sauvegarde" : prefixe.replaceAll("[^A-Za-z0-9_-]", "_");
        }
    }

    public static final class Info {
        public final String nom; public final long taille, date;
        Info(String n, long t, long d) { nom = n; taille = t; date = d; }
    }

    static final String EXT = ".usave";
    static final byte[] MAGIQUE = "USAVE001".getBytes(StandardCharsets.US_ASCII);
    static final int MORCEAU = 1 << 20, ITERATIONS = 210000;

    /* ---------- Connexion SMB ---------- */
    private static final class Lien implements AutoCloseable {
        final SMBClient client; final Connection cx; final Session session; final DiskShare part;
        Lien(Config c) throws IOException {
            c.normaliser();
            if (c.hote.isEmpty()) throw new IOException("Adresse du NAS manquante.");
            if (c.partage.isEmpty()) throw new IOException("Nom du partage manquant (ex. « sauvegardes »).");
            SmbConfig cfg = SmbConfig.builder().withTimeout(20, TimeUnit.SECONDS).withSoTimeout(30, TimeUnit.SECONDS).build();
            client = new SMBClient(cfg);
            try {
                String h = c.hote; int port = 445, dp = h.lastIndexOf(':');
                if (dp > 0 && h.indexOf(':') == dp) { port = Integer.parseInt(h.substring(dp + 1)); h = h.substring(0, dp); }
                cx = client.connect(h, port);
                AuthenticationContext auth = c.utilisateur.isEmpty() ? AuthenticationContext.guest() : new AuthenticationContext(c.utilisateur, c.motDePasse, c.domaine);
                session = cx.authenticate(auth);
                try { part = (DiskShare) session.connectShare(c.partage); }
                catch (com.hierynomus.mssmb2.SMBApiException e) {
                    if (String.valueOf(e.getMessage()).contains("ACCESS_DENIED")) throw new IOException("Cet utilisateur n'a pas accès au partage « " + c.partage + " ».", e);
                    throw new IOException("Le partage « " + c.partage + " » n'existe pas sur le NAS. Vérifie son nom (majuscules comprises).", e);
                }
            } catch (IOException e) { client.close(); throw e; }
            catch (Exception e) { client.close(); throw new IOException(message(e), e); }
        }
        @Override public void close() { try { part.close(); } catch (Exception ignored) { } try { session.close(); } catch (Exception ignored) { } client.close(); }
    }

    static String message(Throwable e) {
        String m = String.valueOf(e.getMessage());
        if (m.contains("STATUS_LOGON_FAILURE")) return "Utilisateur ou mot de passe refusé par le NAS.";
        if (m.contains("STATUS_BAD_NETWORK_NAME")) return "Ce partage n'existe pas sur le NAS.";
        if (m.contains("NOT_SUPPORTED") || m.contains("Negotiat")) return "Le NAS ne parle pas SMB 2 ou 3 : active-les dans ses réglages (SMB 1 est trop ancien).";
        if (m.contains("STATUS_ACCESS_DENIED")) return "Accès refusé : cet utilisateur ne peut pas écrire dans ce dossier.";
        if (e instanceof java.net.UnknownHostException) return "NAS introuvable : vérifie son adresse.";
        if (e instanceof java.net.ConnectException || e instanceof java.net.SocketTimeoutException) return "Le NAS ne répond pas : même Wi-Fi ? partage Windows (SMB) activé ?";
        return m;
    }

    private static String chemin(Config c, String nom) { return c.dossier.isEmpty() ? nom : c.dossier.replace('/', '\\') + "\\" + nom; }

    /** Vrai si le dossier existe. Certains serveurs répondent « fichier introuvable » au lieu de « non » : c'est « non ». */
    private static boolean existe(DiskShare d, String ch) {
        try { return d.folderExists(ch); }
        catch (com.hierynomus.mssmb2.SMBApiException e) {
            String m = String.valueOf(e.getMessage());
            if (m.contains("NO_SUCH_FILE") || m.contains("NOT_FOUND")) return false;
            throw e;
        }
    }

    private static void creerDossiers(DiskShare d, String dossier) {
        if (dossier.isEmpty()) return;
        StringBuilder sb = new StringBuilder();
        for (String p : dossier.split("/")) {
            if (p.isEmpty()) continue;
            if (sb.length() > 0) sb.append('\\');
            sb.append(p);
            if (!existe(d, sb.toString())) {
                try { d.mkdir(sb.toString()); }
                catch (com.hierynomus.mssmb2.SMBApiException e) { if (!String.valueOf(e.getMessage()).contains("COLLISION")) throw e; }
            }
        }
    }

    /** "" si tout va bien, sinon une phrase qui dit quoi corriger. Écrit puis efface un petit fichier. */
    public static String tester(Config c) {
        try (Lien l = new Lien(c)) {
            creerDossiers(l.part, c.dossier);
            String essai = chemin(c, ".essai-" + System.currentTimeMillis());
            try (File f = l.part.openFile(essai, EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.DELETE), EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL), SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OVERWRITE_IF, null)) {
                f.write(new byte[]{1, 2, 3}, 0);
            }
            l.part.rm(essai);
            return "";
        } catch (Exception e) { return message(e); }
    }

    /** Les sauvegardes présentes, les plus récentes d'abord. */
    public static List<Info> lister(Config c) throws IOException {
        try (Lien l = new Lien(c)) { return lister(l, c); }
        catch (IOException e) { throw e; }
        catch (Exception e) { throw new IOException(message(e), e); }
    }

    private static List<Info> lister(Lien l, Config c) {
        List<Info> out = new ArrayList<>();
        if (!c.dossier.isEmpty() && !existe(l.part, c.dossier.replace('/', '\\'))) return out;
        for (FileIdBothDirectoryInformation f : l.part.list(c.dossier.replace('/', '\\'))) {
            String n = f.getFileName();
            if (n.startsWith(c.prefixe + "_") && n.endsWith(EXT)) out.add(new Info(n, f.getEndOfFile(), f.getLastWriteTime().toEpochMillis()));
        }
        out.sort((a, b) -> b.nom.compareTo(a.nom));
        return out;
    }

    /**
     * Envoie une nouvelle sauvegarde, puis n'en garde que c.garder. Renvoie le résultat.
     * racines : dossiers ou fichiers à prendre (« donnees », « tickets ») ;
     * exclus : préfixes à laisser de côté (« donnees/sauvegardes/ »).
     */
    public static Resultat envoyer(Config c, Source src, List<String> racines, List<String> exclus, char[] mdpChiffrement, Progression p) throws IOException {
        if (mdpChiffrement == null || mdpChiffrement.length < 8) throw new IOException("Mot de passe de chiffrement trop court (8 caractères au moins).");
        c.normaliser();
        List<String> fichiers = fichiers(src, racines, exclus);
        if (fichiers.isEmpty()) throw new IOException("Rien à sauvegarder.");
        String nom = c.prefixe + "_" + new SimpleDateFormat("yyyy-MM-dd_HH'h'mm'm'ss", Locale.FRANCE).format(new Date()) + EXT;
        String tmp = nom + ".partiel";
        long debut = System.currentTimeMillis();
        try (Lien l = new Lien(c)) {
            creerDossiers(l.part, c.dossier);
            int n;
            try (File f = l.part.openFile(chemin(c, tmp), EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.DELETE), EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL), SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OVERWRITE_IF, EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE));
                 OutputStream brut = f.getOutputStream()) {
                n = ecrireArchive(brut, src, fichiers, mdpChiffrement, p);
            } catch (IOException e) {
                try { l.part.rm(chemin(c, tmp)); } catch (Exception ignored) { }
                throw e;
            }
            // renommée seulement quand tout est écrit : jamais de sauvegarde à moitié dans la liste
            try (File f = l.part.openFile(chemin(c, tmp), EnumSet.of(AccessMask.DELETE, AccessMask.GENERIC_WRITE), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null)) {
                f.rename(chemin(c, nom), true);
            }
            if (p != null) p.avancer(97, "Nettoyage des anciennes sauvegardes");
            List<Info> L = lister(l, c);
            long taille = 0;
            for (Info i : L) if (i.nom.equals(nom)) taille = i.taille;
            int effacees = 0;
            for (int k = c.garder; k < L.size(); k++) { try { l.part.rm(chemin(c, L.get(k).nom)); effacees++; } catch (Exception ignored) { } }
            if (p != null) p.avancer(100, "Terminé");
            return new Resultat(nom, n, taille, effacees, System.currentTimeMillis() - debut);
        } catch (IOException e) { throw e; }
        catch (Exception e) { throw new IOException(message(e), e); }
    }

    public static final class Resultat {
        public final String nom; public final int fichiers, effacees; public final long taille, duree;
        Resultat(String n, int f, long t, int e, long d) { nom = n; fichiers = f; taille = t; effacees = e; duree = d; }
    }

    /** La liste des fichiers à prendre, triée, sans doublon. */
    static List<String> fichiers(Source src, List<String> racines, List<String> exclus) {
        List<String> out = new ArrayList<>();
        for (String r : racines) {
            String x = r.replaceAll("^/+|/+$", "");
            List<String> sous = src.lister(x);
            if (sous.isEmpty() && src.lire(x) != null && !x.isEmpty()) out.add(x);   // un fichier seul
            else collecter(src, x, out);
        }
        List<String> garde = new ArrayList<>();
        for (String f : new java.util.TreeSet<>(out)) {
            boolean ex = f.contains("..") || f.endsWith(".partiel");
            for (String e : exclus == null ? Collections.<String>emptyList() : exclus) if (f.startsWith(e)) ex = true;
            if (!ex) garde.add(f);
        }
        return garde;
    }

    /** Écrit l'archive chiffrée (ZIP chiffré par morceaux). Renvoie le nombre de fichiers mis dedans. */
    static int ecrireArchive(OutputStream brut, Source src, List<String> fichiers, char[] mdp, Progression p) throws IOException {
        int i = 0, n = 0;
        try (OutputStream chiffre = new Chiffreur(brut, mdp); ZipOutputStream zip = new ZipOutputStream(chiffre)) {
            for (String ch : fichiers) {
                byte[] b = src.lire(ch); i++;
                if (b == null) continue;
                ZipEntry e = new ZipEntry(ch);
                // les photos et PDF sont déjà compressés : on les range tels quels, c'est bien plus rapide
                if (dejaCompresse(ch)) { e.setMethod(ZipEntry.STORED); e.setSize(b.length); e.setCompressedSize(b.length); java.util.zip.CRC32 crc = new java.util.zip.CRC32(); crc.update(b); e.setCrc(crc.getValue()); }
                zip.putNextEntry(e); zip.write(b); zip.closeEntry(); n++;
                if (p != null) p.avancer(Math.min(95, i * 95 / fichiers.size()), ch);
            }
            zip.putNextEntry(new ZipEntry(".sauvegarde.txt"));
            zip.write(("Sauvegarde chiffrée — " + n + " fichiers — " + new Date()).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return n;
    }

    static boolean dejaCompresse(String n) {
        String x = n.toLowerCase(Locale.ROOT);
        return x.endsWith(".jpg") || x.endsWith(".jpeg") || x.endsWith(".png") || x.endsWith(".webp") || x.endsWith(".pdf") || x.endsWith(".zip") || x.endsWith(".xlsx") || x.endsWith(".mp4");
    }

    private static void collecter(Source s, String dossier, List<String> out) {
        for (String n : s.lister(dossier)) {
            String ch = dossier.isEmpty() ? n : dossier + "/" + n;
            if (n.endsWith("/")) collecter(s, ch.substring(0, ch.length() - 1), out); else out.add(ch);
        }
    }

    /**
     * Récupère une sauvegarde. Deux passages : le premier lit tout et vérifie chaque morceau
     * (mot de passe, altération, troncature) sans rien écrire ; le second remet les fichiers.
     * C'est la Source de destination qui décide de ne pas écraser (voir PontSauvegarde).
     * Renvoie le nombre de fichiers remis.
     */
    public static int restaurer(Config c, String nom, char[] mdp, Source dest, Progression p) throws IOException {
        if (!nom.endsWith(EXT) || nom.contains("/") || nom.contains("\\") || nom.startsWith(".")) throw new IOException("Nom de sauvegarde invalide.");
        try (Lien l = new Lien(c)) {
            int bloc = (int) Math.max(65536, Math.min(1 << 20, l.cx.getNegotiatedProtocol().getMaxReadSize()));
            try (File f = l.part.openFile(chemin(c, nom), EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null)) {
                long total = Math.max(1, f.getFileInformation().getStandardInformation().getEndOfFile());
                verifier(new Lecture(f, total, bloc), mdp, p, total);
                return extraire(new Lecture(f, total, bloc), mdp, dest, p, total);
            }
        } catch (IOException e) { throw e; }
        catch (Exception e) { throw new IOException(message(e), e); }
    }

    /** Lit toute l'archive et vérifie chaque morceau, sans rien garder. Renvoie le nombre de fichiers. */
    static int verifier(InputStream brut, char[] mdp, Progression p, long total) throws IOException {
        Compteur cpt = new Compteur(brut);
        Dechiffreur d = new Dechiffreur(cpt, mdp);
        int n = 0;
        try (ZipInputStream z = new ZipInputStream(d)) {
            ZipEntry e; byte[] buf = new byte[65536];
            while ((e = z.getNextEntry()) != null) {
                while (z.read(buf) > 0) { if (p != null) p.avancer((int) Math.min(49, cpt.lus * 50 / total), "Vérification de la sauvegarde"); }
                if (!e.isDirectory() && cheminSur(e.getName())) n++;
            }
            // lire jusqu'au bout : le morceau marqué « dernier » doit être là (sinon archive tronquée)
            while (d.read(buf, 0, buf.length) > 0) { }
            if (!d.complet()) throw new IOException("Sauvegarde incomplète (fichier tronqué).");
        }
        return n;
    }

    /** Déchiffre et remet les fichiers dans dest. Renvoie le nombre de fichiers remis. */
    static int extraire(InputStream brut, char[] mdp, Source dest, Progression p, long total) throws IOException {
        Compteur cpt = new Compteur(brut);
        int ok = 0;
        try (ZipInputStream z = new ZipInputStream(new Dechiffreur(cpt, mdp))) {
            ZipEntry e; byte[] buf = new byte[65536];
            while ((e = z.getNextEntry()) != null) {
                String n = e.getName();
                ByteArrayOutputStream o = new ByteArrayOutputStream(); int r;
                while ((r = z.read(buf)) > 0) o.write(buf, 0, r);
                if (e.isDirectory() || !cheminSur(n)) continue;
                if (dest.ecrire(n, o.toByteArray())) ok++;
                if (p != null) p.avancer(50 + (int) Math.min(49, cpt.lus * 50 / total), n);
            }
        }
        if (p != null) p.avancer(100, "Terminé");
        return ok;
    }

    /** Un chemin relatif propre : pas de « .. », pas de chemin absolu, pas de fichier caché. */
    static boolean cheminSur(String n) {
        if (n == null || n.isEmpty() || n.startsWith("/") || n.startsWith("\\") || n.contains("\\") || n.contains(":")) return false;
        for (String seg : n.split("/")) if (seg.isEmpty() || seg.equals("..") || seg.equals(".") || seg.startsWith(".")) return false;
        return true;
    }

    /**
     * Lecture d'un fichier du NAS par blocs, sans jamais demander au-delà de la fin :
     * certains serveurs répondent mal à une lecture après la fin et coupent la connexion.
     */
    private static final class Lecture extends InputStream {
        private final File f; private final long taille; private final byte[] tampon; private long pos = 0; private int lu = 0, plein = 0;
        Lecture(File f, long taille, int bloc) { this.f = f; this.taille = taille; this.tampon = new byte[bloc]; }
        private boolean remplir() {
            if (pos >= taille) return false;
            int n = (int) Math.min(tampon.length, taille - pos);
            int r = f.read(tampon, pos, 0, n);
            if (r <= 0) return false;
            pos += r; lu = 0; plein = r; return true;
        }
        @Override public int read() { if (lu >= plein && !remplir()) return -1; return tampon[lu++] & 0xff; }
        @Override public int read(byte[] b, int o, int l) {
            if (l == 0) return 0;
            if (lu >= plein && !remplir()) return -1;
            int m = Math.min(l, plein - lu); System.arraycopy(tampon, lu, b, o, m); lu += m; return m;
        }
    }

    private static final class Compteur extends java.io.FilterInputStream {
        long lus;
        Compteur(InputStream in) { super(in); }
        @Override public int read() throws IOException { int b = super.read(); if (b >= 0) lus++; return b; }
        @Override public int read(byte[] b, int o, int l) throws IOException { int n = super.read(b, o, l); if (n > 0) lus += n; return n; }
    }

    /* ---------- Chiffrement par morceaux ---------- */
    /**
     * PBKDF2-HMAC-SHA256, 32 octets (un seul bloc), écrit à la main : la fabrique
     * « PBKDF2WithHmacSHA256 » n'existe pas avant Android 8, HmacSHA256 existe partout.
     * Le mot de passe est pris en UTF-8.
     */
    static byte[] cle(char[] mdp, byte[] sel, int iter) throws IOException {
        java.nio.ByteBuffer bb = StandardCharsets.UTF_8.encode(java.nio.CharBuffer.wrap(mdp));
        byte[] m = new byte[bb.remaining()]; bb.get(m);
        if (bb.hasArray()) Arrays.fill(bb.array(), (byte) 0);
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(m, "HmacSHA256"));
            mac.update(sel); mac.update(new byte[]{0, 0, 0, 1});
            byte[] u = mac.doFinal(), t = u.clone();
            for (int i = 1; i < iter; i++) { u = mac.doFinal(u); for (int k = 0; k < t.length; k++) t[k] ^= u[k]; }
            return t;
        } catch (Exception e) { throw new IOException("Chiffrement indisponible : " + e.getMessage(), e); }
        finally { Arrays.fill(m, (byte) 0); }
    }

    static byte[] nonce(byte[] prefixe, int n) { return ByteBuffer.allocate(12).put(prefixe).putInt(n).array(); }
    static byte[] aad(int n, boolean dernier) { return ByteBuffer.allocate(5).putInt(n).put((byte) (dernier ? 1 : 0)).array(); }

    static final class Chiffreur extends OutputStream {
        private final OutputStream out; private final SecretKeySpec k; private final byte[] prefixe = new byte[8];
        private final byte[] tampon = new byte[MORCEAU]; private int plein = 0, n = 0; private boolean ferme = false;
        Chiffreur(OutputStream out, char[] mdp) throws IOException {
            this.out = out; SecureRandom r = new SecureRandom(); byte[] sel = new byte[16]; r.nextBytes(sel); r.nextBytes(prefixe);
            byte[] cle = cle(mdp, sel, ITERATIONS); k = new SecretKeySpec(cle, "AES"); Arrays.fill(cle, (byte) 0);
            out.write(MAGIQUE); out.write(sel); out.write(ByteBuffer.allocate(4).putInt(ITERATIONS).array()); out.write(prefixe);
        }
        private void vider(boolean dernier) throws IOException {
            try {
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.ENCRYPT_MODE, k, new GCMParameterSpec(128, nonce(prefixe, n)));
                c.updateAAD(aad(n, dernier));
                byte[] x = c.doFinal(tampon, 0, plein);
                out.write(ByteBuffer.allocate(4).putInt(x.length | (dernier ? 0x80000000 : 0)).array()); out.write(x);
                n++; plein = 0;
            } catch (IOException e) { throw e; } catch (Exception e) { throw new IOException(e); }
        }
        @Override public void write(int b) throws IOException { if (plein == tampon.length) vider(false); tampon[plein++] = (byte) b; }
        @Override public void write(byte[] b, int o, int l) throws IOException { while (l > 0) { if (plein == tampon.length) vider(false); int m = Math.min(l, tampon.length - plein); System.arraycopy(b, o, tampon, plein, m); plein += m; o += m; l -= m; } }
        @Override public void close() throws IOException { if (ferme) return; ferme = true; vider(true); Arrays.fill(tampon, (byte) 0); out.close(); }
    }

    static final class Dechiffreur extends InputStream {
        private final DataInputStream in; private final SecretKeySpec k; private final byte[] prefixe = new byte[8];
        private byte[] courant = new byte[0]; private int pos = 0, n = 0; private boolean fini = false;
        Dechiffreur(InputStream brut, char[] mdp) throws IOException {
            in = new DataInputStream(brut); byte[] m = new byte[8]; in.readFully(m);
            if (!Arrays.equals(m, MAGIQUE)) throw new IOException("Ce fichier n'est pas une sauvegarde reconnue.");
            byte[] sel = new byte[16]; in.readFully(sel); int iter = in.readInt(); in.readFully(prefixe);
            if (iter < 10000 || iter > 10000000) throw new IOException("Sauvegarde endommagée.");
            byte[] cle = cle(mdp, sel, iter); k = new SecretKeySpec(cle, "AES"); Arrays.fill(cle, (byte) 0);
        }
        private boolean suivant() throws IOException {
            if (fini) return false;
            int t; try { t = in.readInt(); } catch (EOFException e) { throw new IOException("Sauvegarde incomplète (fichier tronqué)."); }
            boolean dernier = (t & 0x80000000) != 0; t &= 0x7fffffff;
            if (t < 16 || t > MORCEAU + 16) throw new IOException("Sauvegarde endommagée.");
            byte[] x = new byte[t];
            try { in.readFully(x); } catch (EOFException e) { throw new IOException("Sauvegarde incomplète (fichier tronqué)."); }
            try {
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(128, nonce(prefixe, n)));
                c.updateAAD(aad(n, dernier));
                courant = c.doFinal(x); pos = 0; n++;
            } catch (javax.crypto.AEADBadTagException e) {
                throw new IOException(n == 0 ? "Mot de passe de sauvegarde incorrect." : "Sauvegarde endommagée ou modifiée.");
            } catch (Exception e) { throw new IOException("Sauvegarde illisible : " + e.getMessage(), e); }
            if (dernier) fini = true;
            return true;
        }
        boolean complet() { return fini && pos >= courant.length; }
        @Override public int read() throws IOException { while (pos >= courant.length) { if (!suivant()) return -1; } return courant[pos++] & 0xff; }
        @Override public int read(byte[] b, int o, int l) throws IOException {
            while (pos >= courant.length) { if (!suivant()) return -1; }
            int m = Math.min(l, courant.length - pos); System.arraycopy(courant, pos, b, o, m); pos += m; return m;
        }
    }
}
