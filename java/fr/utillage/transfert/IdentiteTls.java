package fr.utillage.transfert;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.net.Socket;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Principal;
import java.security.Signature;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;

import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.net.ssl.X509ExtendedTrustManager;

/**
 * L'identité de l'appareil pour LocalSend : une clé RSA-2048 et un certificat auto-signé,
 * générés une fois puis gardés dans un dossier, pour que l'empreinte reste la même d'un
 * lancement à l'autre (les autres appareils s'en souviennent).
 *
 * Le certificat est encodé à la main (DER) : Android n'offre aucune API publique pour en
 * fabriquer un, et le module ne doit dépendre d'aucune bibliothèque.
 */
public final class IdentiteTls {

    private final PrivateKey cle;
    private final X509Certificate certificat;
    private final String empreinte;

    private IdentiteTls(PrivateKey cle, X509Certificate certificat) throws Exception {
        this.cle = cle;
        this.certificat = certificat;
        this.empreinte = empreinte(certificat.getEncoded());
    }

    public String empreinte() { return empreinte; }
    public X509Certificate certificat() { return certificat; }

    /** SHA-256 du certificat DER, en hexadécimal majuscule : le format de LocalSend. */
    public static String empreinte(byte[] der) throws Exception {
        byte[] h = MessageDigest.getInstance("SHA-256").digest(der);
        StringBuilder s = new StringBuilder();
        for (byte b : h) s.append(String.format("%02X", b & 0xff));
        return s.toString();
    }

    // ---------- chargement ou création ----------

    /** Relit l'identité gardée dans le dossier, ou en crée une nouvelle. */
    public static IdentiteTls chargerOuCreer(File dossier) throws Exception {
        File fc = new File(dossier, "localsend-cle.der"), fx = new File(dossier, "localsend-cert.der");
        if (fc.isFile() && fx.isFile()) {
            try {
                PrivateKey k = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(lireFichier(fc)));
                X509Certificate c = (X509Certificate) CertificateFactory.getInstance("X.509")
                        .generateCertificate(new java.io.ByteArrayInputStream(lireFichier(fx)));
                c.checkValidity();
                return new IdentiteTls(k, c);
            } catch (Exception illisible) {
                // fichiers abîmés ou certificat périmé : on en refait une
            }
        }
        IdentiteTls n = creer();
        dossier.mkdirs();
        ecrireFichier(fc, n.cle.getEncoded());
        ecrireFichier(fx, n.certificat.getEncoded());
        return n;
    }

    private static byte[] lireFichier(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[4096]; int n;
            while ((n = in.read(b)) > 0) o.write(b, 0, n);
            return o.toByteArray();
        } finally { in.close(); }
    }

    private static void ecrireFichier(File f, byte[] b) throws IOException {
        FileOutputStream o = new FileOutputStream(f);
        try { o.write(b); } finally { o.close(); }
    }

    /** Nouvelle identité en mémoire (essais). */
    public static IdentiteTls creer() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048, new SecureRandom());
        KeyPair kp = g.generateKeyPair();

        byte[] algo = seq(oid(1, 2, 840, 113549, 1, 1, 11), new byte[]{0x05, 0x00});   // sha256WithRSAEncryption
        byte[] nom = seq(set(seq(oid(2, 5, 4, 3), tlv(0x0C, "LocalSend User".getBytes("UTF-8")))));
        byte[] serie = new byte[16];
        new SecureRandom().nextBytes(serie);
        serie[0] &= 0x7f;                                                              // entier positif
        byte[] tbs = seq(
                tlv(0xA0, entier(BigInteger.valueOf(2))),                              // version 3
                entier(new BigInteger(1, serie)),
                algo,
                nom,
                seq(tlv(0x17, "200101000000Z".getBytes("US-ASCII")),                   // UTCTime
                    tlv(0x18, "20991231235959Z".getBytes("US-ASCII"))),                // GeneralizedTime
                nom,
                kp.getPublic().getEncoded());                                          // SubjectPublicKeyInfo
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(kp.getPrivate());
        s.update(tbs);
        byte[] sig = s.sign();
        byte[] bits = new byte[sig.length + 1];
        System.arraycopy(sig, 0, bits, 1, sig.length);                                 // 0 bit inutilisé
        byte[] der = seq(tbs, algo, tlv(0x03, bits));
        X509Certificate c = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new java.io.ByteArrayInputStream(der));
        c.verify(kp.getPublic());
        return new IdentiteTls(kp.getPrivate(), c);
    }

    // ---------- DER ----------

    private static byte[] tlv(int tag, byte[] v) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(tag);
        int n = v.length;
        if (n < 0x80) o.write(n);
        else if (n < 0x100) { o.write(0x81); o.write(n); }
        else if (n < 0x10000) { o.write(0x82); o.write(n >> 8); o.write(n & 0xff); }
        else { o.write(0x83); o.write(n >> 16); o.write((n >> 8) & 0xff); o.write(n & 0xff); }
        o.write(v, 0, v.length);
        return o.toByteArray();
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) o.write(p, 0, p.length);
        return o.toByteArray();
    }

    private static byte[] seq(byte[]... parts) { return tlv(0x30, concat(parts)); }
    private static byte[] set(byte[]... parts) { return tlv(0x31, concat(parts)); }
    private static byte[] entier(BigInteger b) { return tlv(0x02, b.toByteArray()); }

    private static byte[] oid(int... a) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(a[0] * 40 + a[1]);
        for (int k = 2; k < a.length; k++) {
            int v = a[k];
            byte[] tmp = new byte[5];
            int n = 0;
            do { tmp[n++] = (byte) (v & 0x7f); v >>>= 7; } while (v != 0);
            for (int j = n - 1; j >= 0; j--) o.write(tmp[j] | (j > 0 ? 0x80 : 0));
        }
        return tlv(0x06, o.toByteArray());
    }

    // ---------- contextes TLS ----------

    /** Contexte du serveur : présente notre certificat, demande (sans exiger) celui du client. */
    public SSLContext contexteServeur() throws Exception {
        return contexte(new Confiance(null));
    }

    /**
     * Contexte du client : présente notre certificat (l'appli officielle l'exige) et
     * n'accepte que le serveur dont l'empreinte est attendue, si elle est connue.
     */
    public SSLContext contexteClient(String empreinteAttendue) throws Exception {
        return contexte(new Confiance(empreinteAttendue));
    }

    private SSLContext contexte(TrustManager tm) throws Exception {
        SSLContext c = SSLContext.getInstance("TLS");
        c.init(new KeyManager[]{new Cles()}, new TrustManager[]{tm}, new SecureRandom());
        return c;
    }

    /** Présente toujours notre certificat, quelle que soit l'autorité suggérée par l'autre côté. */
    private final class Cles extends X509ExtendedKeyManager {
        private static final String NOM = "localsend";
        public String[] getClientAliases(String t, Principal[] i) { return new String[]{NOM}; }
        public String chooseClientAlias(String[] t, Principal[] i, Socket s) { return NOM; }
        public String chooseEngineClientAlias(String[] t, Principal[] i, SSLEngine e) { return NOM; }
        public String[] getServerAliases(String t, Principal[] i) { return new String[]{NOM}; }
        public String chooseServerAlias(String t, Principal[] i, Socket s) { return t != null && t.startsWith("RSA") ? NOM : null; }
        public String chooseEngineServerAlias(String t, Principal[] i, SSLEngine e) { return t != null && t.startsWith("RSA") ? NOM : null; }
        public X509Certificate[] getCertificateChain(String a) { return new X509Certificate[]{certificat}; }
        public PrivateKey getPrivateKey(String a) { return cle; }
    }

    /**
     * Pas d'autorité de certification en réseau local : chaque appareil est son propre
     * signataire. On vérifie que le certificat est bien signé par sa propre clé, qu'il est
     * en cours de validité, et, côté client, que son empreinte est celle annoncée.
     */
    static final class Confiance extends X509ExtendedTrustManager {
        private final String attendue;

        Confiance(String attendue) { this.attendue = attendue == null ? null : attendue.toUpperCase(java.util.Locale.ROOT); }

        private void verifier(X509Certificate[] chaine) throws CertificateException {
            if (chaine == null || chaine.length == 0) throw new CertificateException("Aucun certificat");
            X509Certificate c = chaine[0];
            c.checkValidity();
            try { c.verify(c.getPublicKey()); }
            catch (Exception e) { throw new CertificateException("Certificat non auto-signé : " + e.getMessage()); }
            if (attendue != null) {
                String e;
                try { e = empreinte(c.getEncoded()); } catch (Exception x) { throw new CertificateException(x); }
                if (!e.equals(attendue)) throw new CertificateException("Empreinte inattendue : " + e + " au lieu de " + attendue);
            }
        }

        public void checkClientTrusted(X509Certificate[] c, String a) throws CertificateException { verifier(c); }
        public void checkServerTrusted(X509Certificate[] c, String a) throws CertificateException { verifier(c); }
        public void checkClientTrusted(X509Certificate[] c, String a, Socket s) throws CertificateException { verifier(c); }
        public void checkServerTrusted(X509Certificate[] c, String a, Socket s) throws CertificateException { verifier(c); }
        public void checkClientTrusted(X509Certificate[] c, String a, SSLEngine e) throws CertificateException { verifier(c); }
        public void checkServerTrusted(X509Certificate[] c, String a, SSLEngine e) throws CertificateException { verifier(c); }
        public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    }
}
