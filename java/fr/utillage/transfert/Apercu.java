package fr.utillage.transfert;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Voir un fichier sans le télécharger : le téléphone qui partage en fabrique une petite image (page d'un PDF, photo réduite,
 * image d'une vidéo) ou en lit le début (texte). L'autre appareil ne reçoit que ça. Le dessin des images est propre à Android
 * (ApercuAndroid) ; ici, seulement ce qui s'essaie sur un poste.
 */
public abstract class Apercu {
    public static final String IMAGE = "image", PDF = "pdf", VIDEO = "video", TEXTE = "texte", AUCUN = "aucun";
    private static final int TEXTE_MAX = 24000;

    /** JPEG d'une page (la première vaut 0), max pixels de côté. null si le fichier ne se dessine pas. */
    protected abstract byte[] dessiner(File f, String genre, int page, int max) throws Exception;
    /** Nombre de pages d'un PDF ; 0 s'il est illisible ou protégé. */
    protected abstract int pages(File f) throws Exception;

    private final Map<String, byte[]> petites = new LinkedHashMap<String, byte[]>(16, .75f, true) { @Override protected boolean removeEldestEntry(Map.Entry<String, byte[]> e) { return size() > 60; } };

    static String genre(String nom) {
        String e = nom.substring(nom.lastIndexOf('.') + 1).toLowerCase(Locale.US);
        if (e.matches("jpe?g|png|webp|gif|bmp|heic|heif")) return IMAGE; if (e.equals("pdf")) return PDF; if (e.matches("mp4|m4v|3gp|webm|mkv|mov")) return VIDEO;
        return e.matches("txt|csv|md|log|json|xml|ini|cfg|yml|yaml|nc|cnc|gcode|tap|mpf|spf|iso|vcf|ics|dxf|srt|js|css|java|py|html?") ? TEXTE : AUCUN;
    }

    /** genre, pages et, pour un texte, son début. */
    public Map<String, Object> fiche(File f) {
        Map<String, Object> m = new LinkedHashMap<String, Object>(); String g = genre(f.getName());
        try {
            if (g.equals(TEXTE)) { String t = debut(f); if (t == null) g = AUCUN; else { m.put("texte", t); m.put("suite", f.length() > TEXTE_MAX); } }
            if (g.equals(PDF)) { int n; synchronized (this) { n = pages(f); } if (n < 1) g = AUCUN; else m.put("pages", n); }
        } catch (Throwable e) { g = AUCUN; }
        m.put("genre", g); return m;
    }

    /** Une seule image à la fois : décoder une grande photo prend de la mémoire. */
    public synchronized byte[] image(File f, int page, int max) {
        String g = genre(f.getName()); if (g.equals(TEXTE) || g.equals(AUCUN) || page < 0) return null; max = Math.max(64, Math.min(1800, max));
        String cle = f.getName() + "|" + f.length() + "|" + f.lastModified() + "|" + page + "|" + max; byte[] b = max <= 240 ? petites.get(cle) : null; if (b != null) return b;
        try { b = dessiner(f, g, page, max); } catch (Throwable e) { b = null; }     // fichier abîmé, PDF protégé, mémoire courte
        if (b != null && max <= 240) petites.put(cle, b); return b;
    }

    private static String debut(File f) throws IOException {
        byte[] b = new byte[(int) Math.min(TEXTE_MAX, f.length())]; int n = 0; FileInputStream in = new FileInputStream(f);
        try { while (n < b.length) { int x = in.read(b, n, b.length - n); if (x < 0) break; n += x; } } finally { in.close(); }
        for (int i = 0; i < n; i++) if (b[i] == 0) return null;     // un fichier binaire mal nommé
        for (int k = 0; k < 4 && n - k >= 0; k++) try { return Charset.forName("UTF-8").newDecoder().decode(ByteBuffer.wrap(b, 0, n - k)).toString(); } catch (CharacterCodingException e) { if (n < TEXTE_MAX) break; }
        return new String(b, 0, n, "windows-1252");
    }
}
