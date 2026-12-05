package fr.utillage.transfert;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Les mots de passe de la sauvegarde réseau (celui du NAS, celui du chiffrement), rangés
 * chiffrés par une clé du coffre Android (AndroidKeyStore) : la clé ne sort jamais du
 * téléphone, et une copie des préférences ailleurs ne donne rien.
 */
public final class CoffreSauvegarde {
    private static final String ALIAS = "fr.utillage.transfert.sauvegarde";
    private final SharedPreferences prefs;

    public CoffreSauvegarde(Context c) {
        prefs = c.getSharedPreferences("transfert_sauvegarde_coffre", Context.MODE_PRIVATE);
    }

    private static SecretKey cle() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        KeyStore.Entry e = ks.getEntry(ALIAS, null);
        if (e instanceof KeyStore.SecretKeyEntry) return ((KeyStore.SecretKeyEntry) e).getSecretKey();
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return g.generateKey();
    }

    /** Range un secret (null ou vide : l'efface). Vrai si c'est fait. */
    public boolean ranger(String nom, char[] valeur) {
        if (valeur == null || valeur.length == 0) { prefs.edit().remove(nom).apply(); return true; }
        ByteBuffer bb = StandardCharsets.UTF_8.encode(CharBuffer.wrap(valeur));
        byte[] clair = new byte[bb.remaining()]; bb.get(clair);
        if (bb.hasArray()) Arrays.fill(bb.array(), (byte) 0);
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, cle());
            byte[] iv = c.getIV(), x = c.doFinal(clair);
            byte[] tout = new byte[1 + iv.length + x.length];
            tout[0] = (byte) iv.length;
            System.arraycopy(iv, 0, tout, 1, iv.length);
            System.arraycopy(x, 0, tout, 1 + iv.length, x.length);
            prefs.edit().putString(nom, Base64.encodeToString(tout, Base64.NO_WRAP)).apply();
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            Arrays.fill(clair, (byte) 0);
        }
    }

    /** Le secret, ou null. À remettre à zéro (Arrays.fill) dès qu'il a servi. */
    public char[] lire(String nom) {
        String s = prefs.getString(nom, null);
        if (s == null) return null;
        byte[] clair = null;
        try {
            byte[] tout = Base64.decode(s, Base64.NO_WRAP);
            int n = tout[0];
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, cle(), new GCMParameterSpec(128, tout, 1, n));
            clair = c.doFinal(tout, 1 + n, tout.length - 1 - n);
            CharBuffer cb = StandardCharsets.UTF_8.decode(ByteBuffer.wrap(clair));
            char[] r = new char[cb.remaining()]; cb.get(r);
            if (cb.hasArray()) Arrays.fill(cb.array(), '\0');
            return r;
        } catch (Exception e) {
            return null;     // clé du coffre perdue (réinitialisation du verrouillage) : il faudra le ressaisir
        } finally {
            if (clair != null) Arrays.fill(clair, (byte) 0);
        }
    }

    public boolean a(String nom) { return prefs.contains(nom); }

    /** Efface tous les secrets et la clé du coffre. */
    public void toutEffacer() {
        prefs.edit().clear().apply();
        try { KeyStore ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null); ks.deleteEntry(ALIAS); } catch (Exception ignored) { }
    }
}
