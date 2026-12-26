package fr.utillage.transfert;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Qui peut entrer dans le partage, et ce qu'il peut faire. Sans classe Android.
 *
 * Trois portes :
 *  - « q » : l'appareil a scanné le code QR du téléphone, qui contient un secret de 32 octets tiré à chaque partage ;
 *  - « c » : il a tapé le code à 6 chiffres affiché sur le téléphone (jamais en protection renforcée) ;
 *  - « e » : le téléphone a lu le code QR affiché par l'ordinateur, qui contient une clé tirée par sa page.
 * Le secret passe par l'œil d'un appareil photo, jamais par le réseau. Chaque appareil en tire sa propre clé, et
 * signe chacune de ses demandes avec un compteur : une demande copiée sur le réseau ne resservira pas.
 *
 * Protection renforcée : tout est chiffré, et les deux écrans montrent 6 chiffres que l'utilisateur compare avant
 * d'accepter. Le code QR ne sert alors qu'une fois.
 */
public final class Acces {
    public static final String ATTENTE = "attente", OK = "ok", REFUS = "refus", BLOQUE = "bloque", SCAN = "scan", CODE = "code";
    private static final String BASE = "caisse-partage-1|";
    private static final int ESSAIS = 5, ESSAIS_TOUS = 30;
    private static final long PAUSE_MS = 10 * 60000L;

    public static final class Appareil {
        public final String id, ip;
        public volatile String nom, etat, chiffres;
        public final long depuis = System.currentTimeMillis();
        public volatile long vu = depuis;
        byte[] signe, boite;             // clés propres à cet appareil
        private long haut;               // plus grand compteur vu
        private final Set<Long> faits = new HashSet<Long>();
        private final Map<Long, long[]> liens = new HashMap<Long, long[]>();
        Appareil(String id, String ip, String nom) { this.id = id; this.ip = ip; this.nom = nom; }
        void oublier() { if (signe != null) Arrays.fill(signe, (byte) 0); if (boite != null) Arrays.fill(boite, (byte) 0); }
    }

    private final SecureRandom hasard = new SecureRandom();
    private final boolean renforce, accord;
    private byte[] secret = new byte[32];
    private String code;
    private final Map<String, Appareil> appareils = new LinkedHashMap<String, Appareil>();
    private final Map<String, byte[]> ecrans = new HashMap<String, byte[]>();      // clés lues sur l'écran d'un ordinateur
    private final Set<String> bannis = new HashSet<String>();
    private final Map<String, long[]> essais = new HashMap<String, long[]>();      // ip → {nombre, fin du blocage}
    private int essaisTous;

    public Acces(boolean renforce, boolean accord) { this.renforce = renforce; this.accord = accord || renforce; nouveauSecret(); nouveauCode(); }

    public boolean renforce() { return renforce; }
    public synchronized String code() { return renforce ? "" : code; }
    /** Ce qui va dans le code QR, après le # : le navigateur ne l'envoie jamais sur le réseau. */
    public synchronized String secret() { return b64(secret); }
    private void nouveauSecret() { hasard.nextBytes(secret); }
    private void nouveauCode() { StringBuilder b = new StringBuilder(); for (int i = 0; i < 6; i++) b.append(hasard.nextInt(10)); code = b.toString(); essaisTous = 0; }

    // ---------- calculs ----------

    static byte[] hmac(byte[] cle, String quoi) {
        try { Mac m = Mac.getInstance("HmacSHA512"); m.init(new SecretKeySpec(cle, "HmacSHA512")); return m.doFinal(quoi.getBytes("UTF-8")); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
    static String b64(byte[] b) { return b64(b, b.length); }
    static String b64(byte[] b, int n) {
        String A = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"; StringBuilder s = new StringBuilder();
        for (int i = 0; i < n; i += 3) { int r = n - i, v = (b[i] & 255) << 16 | (r > 1 ? (b[i + 1] & 255) << 8 : 0) | (r > 2 ? b[i + 2] & 255 : 0);
            s.append(A.charAt(v >> 18)).append(A.charAt(v >> 12 & 63)); if (r > 1) s.append(A.charAt(v >> 6 & 63)); if (r > 2) s.append(A.charAt(v & 63)); }
        return s.toString();
    }
    static byte[] deB64(String s) {
        if (s == null || !s.matches("[A-Za-z0-9_-]*") || s.length() % 4 == 1) return null;
        byte[] r = new byte[s.length() * 3 / 4]; int v = 0, n = 0, k = 0;
        for (char c : s.toCharArray()) { int x = c >= 'A' && c <= 'Z' ? c - 'A' : c >= 'a' && c <= 'z' ? c - 'a' + 26 : c >= '0' && c <= '9' ? c - '0' + 52 : c == '-' ? 62 : 63; v = v << 6 | x; n += 6; if (n >= 8) { n -= 8; r[k++] = (byte) (v >> n); } }
        return r;
    }
    /** Comparaison à durée constante : le temps de réponse ne renseigne pas sur la bonne valeur. */
    static boolean egal(String a, String b) {
        if (a == null || b == null) return false;
        int e = a.length() ^ b.length(); for (int i = 0; i < a.length(); i++) e |= a.charAt(i) ^ b.charAt(b.length() == 0 ? 0 : i % b.length());
        return e == 0;
    }
    static String chiffres(byte[] boite) { byte[] h = hmac(boite, BASE + "chiffres"); long v = 0; for (int i = 0; i < 6; i++) v = v << 8 | (h[i] & 255); return String.format(java.util.Locale.ROOT, "%06d", v % 1000000L); }

    // ---------- entrer ----------

    /** Le téléphone a lu le code QR affiché par un ordinateur : « CP1.identifiant.clé ». Faux si ce n'en est pas un. */
    public synchronized boolean associer(String texte) {
        String[] p = texte == null ? new String[0] : texte.trim().split("\\.");
        if (p.length != 3 || !"CP1".equals(p[0]) || !p[1].matches("[A-Za-z0-9_-]{16}")) return false;
        byte[] k = deB64(p[2]); if (k == null || k.length != 32) return false;
        if (ecrans.size() > 8) ecrans.clear();
        ecrans.put(p[1], k); return true;
    }

    public synchronized boolean banni(String ip) { return bannis.contains("ip:" + ip); }

    private boolean bloque(String ip) { long[] e = essais.get(ip); return e != null && e[1] > System.currentTimeMillis(); }
    private void rate(String ip) {
        long[] e = essais.get(ip); if (e == null || (e[1] > 0 && e[1] < System.currentTimeMillis())) essais.put(ip, e = new long[2]);
        if (++e[0] >= ESSAIS) e[1] = System.currentTimeMillis() + PAUSE_MS;
        if (++essaisTous >= ESSAIS_TOUS) nouveauCode();      // trop d'essais venus de partout : le code change
    }

    /** Rend l'état : ok, attente, code (faux), scan (il faut passer par un code QR), bloque, refus. */
    public synchronized String entrer(String id, String porte, String preuve, String nom, String ip) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{16}")) return REFUS;
        if (banni(ip) || bannis.contains(id)) return REFUS;
        if (bloque(ip)) return BLOQUE;
        if ("r".equals(porte)) {                               // page rechargée : l'appareil est déjà connu
            Appareil deja = appareils.get(id); if (deja != null && deja.ip.equals(ip) && egal(preuve, b64(hmac(deja.signe, "retour"), 32))) return deja.etat;
            return SCAN;
        }
        byte[] s;
        if ("q".equals(porte)) s = secret;
        else if ("e".equals(porte)) { s = ecrans.get(id); if (s == null) return SCAN; }          // le téléphone ne l'a pas encore lu
        else if (renforce) return SCAN;
        else s = ("code:" + code).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (!egal(preuve, b64(hmac(s, BASE + "entrer|" + id), 32))) {
            rate(ip); return "c".equals(porte) ? CODE : REFUS;
        }
        Appareil a = appareils.get(id);
        if (a != null) return a.etat;
        if (appareils.size() >= 12) return REFUS;
        a = new Appareil(id, ip, propre(nom));
        a.signe = Arrays.copyOf(hmac(s, BASE + "signe|" + id), 32); a.boite = Arrays.copyOf(hmac(s, BASE + "boite|" + id), 32);
        a.chiffres = chiffres(a.boite); a.etat = accord ? ATTENTE : OK;
        appareils.put(id, a); essais.remove(ip);
        if ("e".equals(porte)) ecrans.remove(id);
        else if (renforce) nouveauSecret();                   // ce code QR ne resservira pas
        return a.etat;
    }

    static String propre(String n) { String x = n == null ? "" : n.replaceAll("[^\\p{L}\\p{N} .,()'-]", "").trim(); return x.isEmpty() ? "Appareil" : x.length() > 40 ? x.substring(0, 40) : x; }

    // ---------- demandes signées ----------

    /** L'appareil qui a signé cette demande, ou null. n doit être nouveau. */
    public synchronized Appareil verifier(String id, String n, String signature, String methode, String chemin, String ip) {
        Appareil a = id == null ? null : appareils.get(id); if (a == null || !a.ip.equals(ip)) return null;
        long c; try { c = Long.parseLong(n); } catch (Exception e) { return null; }
        if (!egal(signature, b64(hmac(a.signe, methode + "\n" + chemin + "\n" + c), 32))) return null;
        if (c <= a.haut - 500 || !a.faits.add(c)) return null;
        if (c > a.haut) { a.haut = c; if (a.faits.size() > 1200) { final long bas = c - 500; java.util.Iterator<Long> i = a.faits.iterator(); while (i.hasNext()) if (i.next() <= bas) i.remove(); } }
        a.vu = System.currentTimeMillis(); return a;
    }

    /** Lien de téléchargement signé : il vaut 10 minutes, pour le même fichier et le même appareil (le navigateur le redemande parfois). */
    public synchronized Appareil lien(String id, String n, String signature, String ref, String ip) {
        Appareil a = id == null ? null : appareils.get(id); if (a == null || !a.ip.equals(ip) || !OK.equals(a.etat)) return null;
        long c; try { c = Long.parseLong(n); } catch (Exception e) { return null; }
        if (!egal(signature, b64(hmac(a.signe, "LIEN\n" + ref + "\n" + c), 32))) return null;
        long t = System.currentTimeMillis(); long[] d = a.liens.get(c);
        if (d == null) { if (a.liens.size() > 500) a.liens.clear(); a.liens.put(c, new long[]{t}); } else if (t - d[0] > PAUSE_MS) return null;
        a.vu = t; return a;
    }

    // ---------- ce que décide l'utilisateur ----------

    public synchronized void repondre(String id, boolean oui) { Appareil a = appareils.get(id); if (a == null) return; if (oui) a.etat = OK; else retirer(id); }
    public synchronized void deconnecter(String id) { retirer(id); }
    /** Banni jusqu'à la fermeture du partage : ni cet appareil, ni son adresse. Le code et le QR changent aussi. */
    public synchronized String bannir(String id) {
        Appareil a = appareils.get(id); if (a == null) return null;
        bannis.add(id); bannis.add("ip:" + a.ip); retirer(id); nouveauSecret(); nouveauCode(); return a.ip;
    }
    private void retirer(String id) { Appareil a = appareils.remove(id); if (a != null) a.oublier(); }
    public synchronized boolean present(String id) { return appareils.containsKey(id); }
    public synchronized List<Appareil> appareils() { return new ArrayList<Appareil>(appareils.values()); }

    public synchronized void fermer() {
        for (Appareil a : appareils.values()) a.oublier();
        appareils.clear(); for (byte[] k : ecrans.values()) Arrays.fill(k, (byte) 0); ecrans.clear(); Arrays.fill(secret, (byte) 0); code = "";
    }
}
