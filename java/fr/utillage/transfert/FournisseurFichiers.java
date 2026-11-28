package fr.utillage.transfert;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.Locale;

/**
 * Donne aux autres applications (visionneuse, feuille de partage) un accès en lecture seule
 * aux fichiers du dossier partagé, sans dépendre d'androidx.core.FileProvider.
 *
 * À déclarer dans le manifeste de l'hôte :
 * <provider android:name="fr.utillage.transfert.FournisseurFichiers"
 *           android:authorities="${applicationId}.transfert"
 *           android:exported="false" android:grantUriPermissions="true"/>
 */
public class FournisseurFichiers extends ContentProvider {

    private static volatile File racine;

    static void racine(File d) { racine = d; }

    static String autorite(Context c) { return c.getPackageName() + ".transfert"; }

    static Uri uri(Context c, File f) {
        return new Uri.Builder().scheme("content").authority(autorite(c)).appendPath(f.getName()).build();
    }

    static String type(String nom) {
        int p = nom.lastIndexOf('.');
        String ext = p >= 0 ? nom.substring(p + 1).toLowerCase(Locale.US) : "";
        String t = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return t != null ? t : "application/octet-stream";
    }

    private File fichier(Uri u) throws FileNotFoundException {
        File d = racine;
        String nom = u.getLastPathSegment();
        if (d == null || nom == null) throw new FileNotFoundException();
        File f = new File(d, nom);
        try {
            if (!f.getCanonicalFile().getParentFile().equals(d.getCanonicalFile())) throw new FileNotFoundException();
        } catch (IOException e) { throw new FileNotFoundException(); }
        if (!f.isFile()) throw new FileNotFoundException(nom);
        return f;
    }

    @Override public boolean onCreate() { return true; }

    @Override
    public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        if (mode != null && mode.contains("w")) throw new SecurityException("Lecture seule");
        return ParcelFileDescriptor.open(fichier(u), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri u, String[] colonnes, String s, String[] a, String tri) {
        File f;
        try { f = fichier(u); } catch (FileNotFoundException e) { return null; }
        if (colonnes == null) colonnes = new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor c = new MatrixCursor(colonnes, 1);
        Object[] ligne = new Object[colonnes.length];
        for (int k = 0; k < colonnes.length; k++) {
            if (OpenableColumns.DISPLAY_NAME.equals(colonnes[k])) ligne[k] = f.getName();
            else if (OpenableColumns.SIZE.equals(colonnes[k])) ligne[k] = f.length();
        }
        c.addRow(ligne);
        return c;
    }

    @Override public String getType(Uri u) { String n = u.getLastPathSegment(); return n == null ? null : type(n); }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
