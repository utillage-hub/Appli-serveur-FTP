package fr.utillage.transfert;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

/**
 * Ce qui est passé par ce téléphone : reçu ou envoyé, à qui, quand, et où en est ce qui passe en ce moment.
 * Une seule liste pour la page de partage, le FTP, LocalSend et l'envoi vers un serveur.
 * Gardée sur le téléphone, hors du dossier partagé : l'autre appareil ne la voit jamais. Aucune classe Android.
 */
public final class Historique {
    private Historique() { }
    public static final String RECU = "recu", ENVOYE = "envoye";
    private static final int MAX = 200;
    private static final LinkedList<Ligne> lignes = new LinkedList<Ligne>();   // la plus récente en premier
    private static File garde;
    private static long suivant = System.currentTimeMillis();

    /** Un fichier qui passe. Se termine par fini(), sinon clore() le marque « interrompu ». */
    public static final class Ligne {
        final String id, sens, qui; String nom, etat = "cours", raison = ""; final long quand; long fin, taille; private long fait, vu = System.currentTimeMillis();
        private Ligne(String id, String sens, String nom, long taille, String qui, long quand) { this.id = id; this.sens = sens; this.nom = nom; this.taille = taille; this.qui = qui; this.quand = quand; }
        public void avance(long n) { synchronized (lignes) { fait += n; vu = System.currentTimeMillis(); } }
        public void fini(String nomFinal) { finir("fini", nomFinal, ""); }
        public void clore(String pourquoi) { finir("echec", null, pourquoi); }
        private void finir(String e, String nomFinal, String r) {
            synchronized (lignes) {
                if (!etat.equals("cours")) return;
                etat = e; raison = r; fin = System.currentTimeMillis(); if (nomFinal != null) nom = nomFinal;
                if (e.equals("fini")) { if (taille < 0 || fait > taille) taille = fait; else fait = taille; }
                ecrire();
            }
        }
        /** L'autre appareil est parti sans rien dire : plus un octet depuis une minute. */
        private boolean muet() { return etat.equals("cours") && System.currentTimeMillis() - vu > 60000; }
        private Map<String, Object> enMap() {
            boolean m0 = muet();
            Map<String, Object> m = new LinkedHashMap<String, Object>(); m.put("id", id); m.put("sens", sens); m.put("nom", nom); m.put("taille", taille); m.put("fait", fait); m.put("qui", qui); m.put("quand", etat.equals("cours") ? quand : fin); m.put("etat", m0 ? "echec" : etat); m.put("raison", m0 ? "Interrompu" : raison); return m;
        }
    }

    public static Ligne debut(String sens, String nom, long taille, String qui) {
        synchronized (lignes) {
            Ligne l = new Ligne(Long.toString(suivant++, 36), sens, nom, taille, qui, System.currentTimeMillis());
            lignes.addFirst(l); couper(); return l;
        }
    }

    public static List<Object> liste() { synchronized (lignes) { List<Object> r = new ArrayList<Object>(); for (Ligne l : lignes) r.add(l.enMap()); return r; } }

    /** Oublie une ligne, ou tout ce qui est terminé (id null). Les fichiers, eux, ne bougent pas. */
    public static void oublier(String id) {
        synchronized (lignes) { for (Iterator<Ligne> i = lignes.iterator(); i.hasNext(); ) { Ligne l = i.next(); if ((!l.etat.equals("cours") || l.muet()) && (id == null || id.equals(l.id))) i.remove(); } ecrire(); }
    }

    /** Où garder la liste, dans un dossier privé de l'application. À appeler une fois au démarrage. */
    public static void garder(File f) {
        synchronized (lignes) {
            if (f.equals(garde)) return; garde = f; if (!f.isFile() || f.length() > 1 << 20) return;
            try {
                byte[] b = new byte[(int) f.length()]; int n = 0; FileInputStream in = new FileInputStream(f);
                try { while (n < b.length) { int x = in.read(b, n, b.length - n); if (x < 0) break; n += x; } } finally { in.close(); }
                Object o = Json.objet(new String(b, 0, n, "UTF-8")).get("lignes"); if (!(o instanceof List)) return;
                for (Object x : (List<?>) o) {
                    @SuppressWarnings("unchecked") Map<String, Object> m = (Map<String, Object>) x; long q = Json.nombre(m, "quand", 0);
                    Ligne l = new Ligne(Json.texte(m, "id", ""), Json.texte(m, "sens", RECU), Json.texte(m, "nom", "?"), Json.nombre(m, "taille", 0), Json.texte(m, "qui", ""), q);
                    l.fait = Json.nombre(m, "fait", 0); l.fin = q; l.etat = Json.texte(m, "etat", "fini"); l.raison = Json.texte(m, "raison", ""); lignes.addLast(l);
                }
                couper();
            } catch (Exception abime) { /* illisible : on repart d'une liste vide */ }
        }
    }

    private static void couper() { while (lignes.size() > MAX) { if (lignes.getLast().etat.equals("cours")) return; lignes.removeLast(); } }

    private static void ecrire() {
        if (garde == null) return; File t = new File(garde.getPath() + ".neuf");
        List<Object> l = new ArrayList<Object>(); for (Ligne x : lignes) if (!x.etat.equals("cours")) l.add(x.enMap());
        Map<String, Object> m = new LinkedHashMap<String, Object>(); m.put("lignes", l);
        try { FileOutputStream o = new FileOutputStream(t); try { o.write(Json.ecrire(m).getBytes("UTF-8")); } finally { o.close(); } if (!t.renameTo(garde)) t.delete(); } catch (IOException e) { t.delete(); }
    }
}
