package fr.utillage.transfert;

import java.util.Arrays;

/**
 * « secretbox » de NaCl (XSalsa20 et Poly1305), compatible octet pour octet avec tweetnacl dans la page.
 * Repris d'Appli-ecran-distant (même auteur), avec le déchiffrement en plus. Vérifié contre tweetnacl par tests/securite.js.
 */
final class Boite {
    private Boite() { }

    private static int lire(byte[] b, int i) { return (b[i] & 255) | (b[i + 1] & 255) << 8 | (b[i + 2] & 255) << 16 | (b[i + 3] & 255) << 24; }
    private static void ecrire(byte[] b, int i, int v) { b[i] = (byte) v; b[i + 1] = (byte) (v >>> 8); b[i + 2] = (byte) (v >>> 16); b[i + 3] = (byte) (v >>> 24); }

    /** Le cœur de Salsa20 : 20 tours sur x (16 mots). */
    private static void tours(int[] x) {
        int x0 = x[0], x1 = x[1], x2 = x[2], x3 = x[3], x4 = x[4], x5 = x[5], x6 = x[6], x7 = x[7], x8 = x[8], x9 = x[9], x10 = x[10], x11 = x[11], x12 = x[12], x13 = x[13], x14 = x[14], x15 = x[15];
        for (int i = 0; i < 10; i++) {
            x4 ^= Integer.rotateLeft(x0 + x12, 7); x8 ^= Integer.rotateLeft(x4 + x0, 9); x12 ^= Integer.rotateLeft(x8 + x4, 13); x0 ^= Integer.rotateLeft(x12 + x8, 18);
            x9 ^= Integer.rotateLeft(x5 + x1, 7); x13 ^= Integer.rotateLeft(x9 + x5, 9); x1 ^= Integer.rotateLeft(x13 + x9, 13); x5 ^= Integer.rotateLeft(x1 + x13, 18);
            x14 ^= Integer.rotateLeft(x10 + x6, 7); x2 ^= Integer.rotateLeft(x14 + x10, 9); x6 ^= Integer.rotateLeft(x2 + x14, 13); x10 ^= Integer.rotateLeft(x6 + x2, 18);
            x3 ^= Integer.rotateLeft(x15 + x11, 7); x7 ^= Integer.rotateLeft(x3 + x15, 9); x11 ^= Integer.rotateLeft(x7 + x3, 13); x15 ^= Integer.rotateLeft(x11 + x7, 18);
            x1 ^= Integer.rotateLeft(x0 + x3, 7); x2 ^= Integer.rotateLeft(x1 + x0, 9); x3 ^= Integer.rotateLeft(x2 + x1, 13); x0 ^= Integer.rotateLeft(x3 + x2, 18);
            x6 ^= Integer.rotateLeft(x5 + x4, 7); x7 ^= Integer.rotateLeft(x6 + x5, 9); x4 ^= Integer.rotateLeft(x7 + x6, 13); x5 ^= Integer.rotateLeft(x4 + x7, 18);
            x11 ^= Integer.rotateLeft(x10 + x9, 7); x8 ^= Integer.rotateLeft(x11 + x10, 9); x9 ^= Integer.rotateLeft(x8 + x11, 13); x10 ^= Integer.rotateLeft(x9 + x8, 18);
            x12 ^= Integer.rotateLeft(x15 + x14, 7); x13 ^= Integer.rotateLeft(x12 + x15, 9); x14 ^= Integer.rotateLeft(x13 + x12, 13); x15 ^= Integer.rotateLeft(x14 + x13, 18);
        }
        x[0] = x0; x[1] = x1; x[2] = x2; x[3] = x3; x[4] = x4; x[5] = x5; x[6] = x6; x[7] = x7; x[8] = x8; x[9] = x9; x[10] = x10; x[11] = x11; x[12] = x12; x[13] = x13; x[14] = x14; x[15] = x15;
    }

    private static final int[] SIGMA = {0x61707865, 0x3320646e, 0x79622d32, 0x6b206574};

    /** Chiffre m[0..n[ et l'écrit dans sortie à partir de « a » : 16 octets de contrôle puis le contenu. */
    static void fermer(byte[] m, int n, byte[] nonce, byte[] cle, byte[] sortie, int a) { flux(m, n, nonce, cle, sortie, a, null); }

    /** Boîte complète : nonce (24) ‖ contrôle (16) ‖ contenu. */
    static byte[] fermer(byte[] clair, byte[] nonce, byte[] cle) {
        byte[] r = new byte[24 + 16 + clair.length];
        System.arraycopy(nonce, 0, r, 0, 24); fermer(clair, clair.length, nonce, cle, r, 24); return r;
    }

    /** Ouvre b[d..d+n[ (contrôle puis contenu). Null si le contenu a été touché ou si la clé n'est pas la bonne. */
    static byte[] ouvrir(byte[] b, int d, int n, byte[] nonce, byte[] cle) {
        if (n < 16) return null;
        byte[] poly = new byte[32], vide = new byte[16 + 32], tag = new byte[16];
        flux(new byte[32], 0, nonce, cle, vide, 0, poly);
        poly1305(b, d + 16, n - 16, poly, tag, 0);
        int ecart = 0; for (int i = 0; i < 16; i++) ecart |= tag[i] ^ b[d + i];
        Arrays.fill(poly, (byte) 0);
        if (ecart != 0) return null;
        byte[] c = new byte[n - 16], r = new byte[16 + n - 16]; System.arraycopy(b, d + 16, c, 0, n - 16);
        flux(c, c.length, nonce, cle, r, 0, new byte[32]);
        System.arraycopy(r, 16, c, 0, c.length); return c;
    }

    /** cache : si présent, reçoit la clé de contrôle et rien n'est signé (sert au déchiffrement). */
    private static void flux(byte[] m, int n, byte[] nonce, byte[] cle, byte[] sortie, int a, byte[] cache) {
        int[] e = new int[16], x = new int[16], k = new int[8];
        // sous-clé (HSalsa20 sur les 16 premiers octets du nonce)
        x[0] = SIGMA[0]; x[5] = SIGMA[1]; x[10] = SIGMA[2]; x[15] = SIGMA[3];
        for (int i = 0; i < 4; i++) { x[1 + i] = lire(cle, 4 * i); x[11 + i] = lire(cle, 16 + 4 * i); x[6 + i] = lire(nonce, 4 * i); }
        tours(x);
        k[0] = x[0]; k[1] = x[5]; k[2] = x[10]; k[3] = x[15]; k[4] = x[6]; k[5] = x[7]; k[6] = x[8]; k[7] = x[9];
        e[0] = SIGMA[0]; e[5] = SIGMA[1]; e[10] = SIGMA[2]; e[15] = SIGMA[3];
        for (int i = 0; i < 4; i++) { e[1 + i] = k[i]; e[11 + i] = k[4 + i]; }
        e[6] = lire(nonce, 16); e[7] = lire(nonce, 20); e[8] = 0; e[9] = 0;

        byte[] bloc = new byte[64], poly = new byte[32];
        int fait = 0, libre = 32;   // les 32 premiers octets du flux servent de clé à Poly1305
        long compteur = 0;
        while (fait < n || compteur == 0) {
            e[8] = (int) compteur; e[9] = (int) (compteur >>> 32); compteur++;
            System.arraycopy(e, 0, x, 0, 16); tours(x);
            for (int i = 0; i < 16; i++) ecrire(bloc, 4 * i, x[i] + e[i]);
            int d = 0;
            if (libre == 32) { System.arraycopy(bloc, 0, poly, 0, 32); d = 32; libre = 0; }
            int q = Math.min(64 - d, n - fait), o = a + 16 + fait;
            for (int i = 0; i < q; i++) sortie[o + i] = (byte) (m[fait + i] ^ bloc[d + i]);
            fait += q;
        }
        if (cache != null) System.arraycopy(poly, 0, cache, 0, 32); else poly1305(sortie, a + 16, n, poly, sortie, a);
        Arrays.fill(e, 0); Arrays.fill(x, 0); Arrays.fill(k, 0); Arrays.fill(bloc, (byte) 0); Arrays.fill(poly, (byte) 0);
    }

    /** Poly1305 en cinq membres de 26 bits. */
    private static void poly1305(byte[] m, int d, int n, byte[] cle, byte[] tag, int t) {
        long r0 = lire(cle, 0) & 0x3ffffffL, r1 = (lire(cle, 3) >>> 2) & 0x3ffff03L, r2 = (lire(cle, 6) >>> 4) & 0x3ffc0ffL, r3 = (lire(cle, 9) >>> 6) & 0x3f03fffL, r4 = (lire(cle, 12) >>> 8) & 0x00fffffL;
        long s1 = r1 * 5, s2 = r2 * 5, s3 = r3 * 5, s4 = r4 * 5, h0 = 0, h1 = 0, h2 = 0, h3 = 0, h4 = 0;
        byte[] fin = new byte[17];
        while (n > 0) {
            byte[] b = m; int i = d; long haut = 1L << 24;
            if (n < 16) { Arrays.fill(fin, (byte) 0); System.arraycopy(m, d, fin, 0, n); fin[n] = 1; b = fin; i = 0; haut = 0; }
            h0 += lire(b, i) & 0x3ffffffL; h1 += (lire(b, i + 3) >>> 2) & 0x3ffffffL; h2 += (lire(b, i + 6) >>> 4) & 0x3ffffffL; h3 += (lire(b, i + 9) >>> 6) & 0x3ffffffL; h4 += ((lire(b, i + 12) >>> 8) & 0xffffffL) | haut;
            long d0 = h0 * r0 + h1 * s4 + h2 * s3 + h3 * s2 + h4 * s1, d1 = h0 * r1 + h1 * r0 + h2 * s4 + h3 * s3 + h4 * s2, d2 = h0 * r2 + h1 * r1 + h2 * r0 + h3 * s4 + h4 * s3, d3 = h0 * r3 + h1 * r2 + h2 * r1 + h3 * r0 + h4 * s4, d4 = h0 * r4 + h1 * r3 + h2 * r2 + h3 * r1 + h4 * r0, c;
            c = d0 >>> 26; h0 = d0 & 0x3ffffffL; d1 += c; c = d1 >>> 26; h1 = d1 & 0x3ffffffL; d2 += c; c = d2 >>> 26; h2 = d2 & 0x3ffffffL; d3 += c; c = d3 >>> 26; h3 = d3 & 0x3ffffffL; d4 += c; c = d4 >>> 26; h4 = d4 & 0x3ffffffL;
            h0 += c * 5; c = h0 >>> 26; h0 &= 0x3ffffffL; h1 += c;
            d += 16; n -= 16;
        }
        long c = h1 >>> 26; h1 &= 0x3ffffffL; h2 += c; c = h2 >>> 26; h2 &= 0x3ffffffL; h3 += c; c = h3 >>> 26; h3 &= 0x3ffffffL; h4 += c; c = h4 >>> 26; h4 &= 0x3ffffffL; h0 += c * 5; c = h0 >>> 26; h0 &= 0x3ffffffL; h1 += c;
        long g0 = h0 + 5; c = g0 >>> 26; g0 &= 0x3ffffffL; long g1 = h1 + c; c = g1 >>> 26; g1 &= 0x3ffffffL; long g2 = h2 + c; c = g2 >>> 26; g2 &= 0x3ffffffL; long g3 = h3 + c; c = g3 >>> 26; g3 &= 0x3ffffffL; long g4 = h4 + c - (1L << 26);
        long masque = (g4 >> 63);   // -1 si h < p : on garde h
        h0 = (h0 & masque) | (g0 & ~masque); h1 = (h1 & masque) | (g1 & ~masque); h2 = (h2 & masque) | (g2 & ~masque); h3 = (h3 & masque) | (g3 & ~masque); h4 = (h4 & masque) | (g4 & ~masque);
        long w0 = (h0 | h1 << 26) & 0xffffffffL, w1 = (h1 >>> 6 | h2 << 20) & 0xffffffffL, w2 = (h2 >>> 12 | h3 << 14) & 0xffffffffL, w3 = (h3 >>> 18 | h4 << 8) & 0xffffffffL;
        long f = w0 + (lire(cle, 16) & 0xffffffffL); ecrire(tag, t, (int) f); f = w1 + (lire(cle, 20) & 0xffffffffL) + (f >>> 32); ecrire(tag, t + 4, (int) f); f = w2 + (lire(cle, 24) & 0xffffffffL) + (f >>> 32); ecrire(tag, t + 8, (int) f); f = w3 + (lire(cle, 28) & 0xffffffffL) + (f >>> 32); ecrire(tag, t + 12, (int) f);
    }
}
