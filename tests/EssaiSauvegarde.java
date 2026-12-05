import fr.utillage.transfert.SauvegardeReseau;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;

/**
 * Sauvegarde sur un partage réseau, hors Android.
 * 1) archive chiffrée : aller-retour, mauvais mot de passe, altération, troncature, morceaux échangés ;
 * 2) chemins refusés, exclusions, adresse du NAS ;
 * 3) si smbserver.py (impacket) est installé : un vrai partage SMB 2 local avec identifiant,
 *    essai de connexion, trois envois en n'en gardant que deux, restauration à l'identique.
 */
public class EssaiSauvegarde {
    static int ok = 0, ko = 0;
    static void verif(boolean c, String quoi) { if (c) { ok++; System.out.println("  ok   " + quoi); } else { ko++; System.out.println("  ÉCHEC " + quoi); } }

    static Object appel(String nom, Class<?>[] types, Object... args) throws Exception {
        Method m = SauvegardeReseau.class.getDeclaredMethod(nom, types); m.setAccessible(true);
        try { return m.invoke(null, args); } catch (java.lang.reflect.InvocationTargetException e) { throw (Exception) e.getCause(); }
    }
    static byte[] archive(SauvegardeReseau.Source src, List<String> f, char[] mdp) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        appel("ecrireArchive", new Class<?>[]{java.io.OutputStream.class, SauvegardeReseau.Source.class, List.class, char[].class, SauvegardeReseau.Progression.class}, o, src, f, mdp, null);
        return o.toByteArray();
    }
    static String verifierErr(byte[] a, char[] mdp) {
        try { appel("verifier", new Class<?>[]{java.io.InputStream.class, char[].class, SauvegardeReseau.Progression.class, long.class}, new ByteArrayInputStream(a), mdp, null, (long) a.length); return ""; }
        catch (Exception e) { return String.valueOf(e.getMessage()); }
    }
    static int extraire(byte[] a, char[] mdp, SauvegardeReseau.Source d) throws Exception {
        return (Integer) appel("extraire", new Class<?>[]{java.io.InputStream.class, char[].class, SauvegardeReseau.Source.class, SauvegardeReseau.Progression.class, long.class}, new ByteArrayInputStream(a), mdp, d, null, (long) a.length);
    }
    @SuppressWarnings("unchecked")
    static List<String> fichiers(SauvegardeReseau.Source s, List<String> r, List<String> e) throws Exception {
        return (List<String>) appel("fichiers", new Class<?>[]{SauvegardeReseau.Source.class, List.class, List.class}, s, r, e);
    }
    static boolean memes(File a, File b, String ch) throws IOException { return Arrays.equals(Files.readAllBytes(new File(a, ch).toPath()), Files.readAllBytes(new File(b, ch).toPath())); }

    public static void main(String[] args) throws Exception {
        File tmp = Files.createTempDirectory("essai-sauvegarde").toFile();
        File src = new File(tmp, "telephone"), dst = new File(tmp, "restauration");
        Random r = new Random(7);
        byte[] gros = new byte[3 * 1024 * 1024 + 12345]; r.nextBytes(gros);
        byte[] photo = new byte[400000]; r.nextBytes(photo);
        ecrire(src, "donnees/operations.json", "{\"operations\":[{\"id\":\"a1\",\"montant\":-12.5}]}".getBytes("UTF-8"));
        ecrire(src, "donnees/reglages.json", "{}".getBytes("UTF-8"));
        ecrire(src, "donnees/sauvegardes/operations_2026-12-01.json", "vieux".getBytes("UTF-8"));
        ecrire(src, "tickets/2026-11-30_12,50€_Café-Crème.jpg", photo);
        ecrire(src, "documents_biens/facture élec.pdf", gros);
        ecrire(src, "documents_biens/vide.txt", new byte[0]);
        SauvegardeReseau.Source S = SauvegardeReseau.dossier(src);
        char[] mdp = "cheval-batterie-agrafe".toCharArray();

        System.out.println("== Liste des fichiers");
        List<String> f = fichiers(S, Arrays.asList("donnees", "tickets", "documents_biens", "absent"), Collections.singletonList("donnees/sauvegardes/"));
        verif(f.size() == 5, "5 fichiers pris (" + f + ")");
        verif(!f.contains("donnees/sauvegardes/operations_2026-12-01.json"), "donnees/sauvegardes/ laissé de côté");

        System.out.println("== Archive chiffrée");
        byte[] a = archive(S, f, mdp);
        verif(a.length > gros.length + photo.length, "archive écrite (" + a.length + " octets)");
        String clair = new String(a, "ISO-8859-1");
        verif(!clair.contains("operations.json") && !clair.contains("montant"), "ni noms de fichiers ni contenu en clair");
        verif(verifierErr(a, mdp).isEmpty(), "vérification complète réussie");
        int n = extraire(a, mdp, SauvegardeReseau.dossier(dst));
        boolean tout = n == 5;
        for (String ch : f) tout &= memes(src, dst, ch);
        verif(tout, "restauration à l'identique (5 fichiers, accents, fichier vide, 3 Mo)");
        verif(verifierErr(a, "mauvais-mot-de-passe".toCharArray()).contains("Mot de passe de sauvegarde incorrect"), "mauvais mot de passe reconnu");
        byte[] b = a.clone(); b[b.length / 2] ^= 1;
        verif(verifierErr(b, mdp).contains("endommagée"), "un octet modifié est refusé");
        byte[] t = Arrays.copyOf(a, a.length - 100);
        verif(verifierErr(t, mdp).contains("incomplète") || verifierErr(t, mdp).contains("endommagée"), "archive tronquée refusée");
        // couper exactement après un morceau complet : sans le morceau « dernier », refus
        int premier = 8 + 16 + 4 + 8; int l1 = ((a[premier] & 0x7f) << 24) | ((a[premier + 1] & 0xff) << 16) | ((a[premier + 2] & 0xff) << 8) | (a[premier + 3] & 0xff);
        byte[] coupe = Arrays.copyOf(a, premier + 4 + l1);
        verif(verifierErr(coupe, mdp).contains("incomplète"), "coupée net entre deux morceaux : refusée");
        // échanger les deux premiers morceaux
        int deux = premier + 4 + l1; int l2 = ((a[deux] & 0x7f) << 24) | ((a[deux + 1] & 0xff) << 16) | ((a[deux + 2] & 0xff) << 8) | (a[deux + 3] & 0xff);
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        e.write(a, 0, premier); e.write(a, deux, 4 + l2); e.write(a, premier, 4 + l1); e.write(a, deux + 4 + l2, a.length - deux - 4 - l2);
        verif(!verifierErr(e.toByteArray(), mdp).isEmpty(), "morceaux échangés : refusés");
        byte[] m = a.clone(); m[0] = 'X';
        verif(verifierErr(m, mdp).contains("pas une sauvegarde"), "fichier étranger reconnu");
        byte[] a2 = archive(S, f, mdp);
        verif(!Arrays.equals(Arrays.copyOf(a, 36), Arrays.copyOf(a2, 36)), "sel et nonce neufs à chaque sauvegarde");

        System.out.println("== Chemins et adresse");
        Method sur = SauvegardeReseau.class.getDeclaredMethod("cheminSur", String.class); sur.setAccessible(true);
        boolean refus = true;
        for (String x : new String[]{"../x", "/etc/x", "a/../b", ".cache/x", "a//b", "C:/x", "a\\b"}) refus &= !(Boolean) sur.invoke(null, x);
        verif(refus, "chemins dangereux refusés à la restauration");
        verif((Boolean) sur.invoke(null, "tickets/2026-11-30_12,50€_Café.jpg"), "chemin normal accepté");
        SauvegardeReseau.Config c = new SauvegardeReseau.Config();
        c.hote = "\\\\NAS-MAISON\\sauvegardes\\Mes comptes"; c.normaliser();
        verif(c.hote.equals("NAS-MAISON") && c.partage.equals("sauvegardes") && c.dossier.equals("Mes comptes"), "adresse \\\\NAS\\partage\\dossier comprise");
        c = new SauvegardeReseau.Config(); c.hote = "smb://192.168.1.20/partage/a/b/"; c.normaliser();
        verif(c.hote.equals("192.168.1.20") && c.partage.equals("partage") && c.dossier.equals("a/b"), "adresse smb://… comprise");
        c = new SauvegardeReseau.Config(); c.hote = " nas.local "; c.partage = "/Sauv/"; c.dossier = "\\Mes comptes\\"; c.normaliser();
        verif(c.hote.equals("nas.local") && c.partage.equals("Sauv") && c.dossier.equals("Mes comptes"), "barres et espaces nettoyés");

        reseau(src, tmp, f, mdp);

        System.out.println();
        System.out.println(ko == 0 ? "Sauvegarde : " + ok + " essais réussis." : "Sauvegarde : " + ko + " ÉCHEC(S) sur " + (ok + ko) + ".");
        if (ko > 0) System.exit(1);
    }

    static void reseau(File src, File tmp, List<String> f, char[] mdp) throws Exception {
        System.out.println("== Partage SMB réel");
        String smb = System.getenv().getOrDefault("SMBSERVER", "smbserver.py");
        File partage = new File(tmp, "nas"); partage.mkdirs();
        int port; try (ServerSocket s = new ServerSocket(0)) { port = s.getLocalPort(); }
        Process nas;
        try {
            nas = new ProcessBuilder(smb, "-smb2support", "-port", String.valueOf(port), "-username", "camille", "-password", "Nas-2026!", "SAUV", partage.getAbsolutePath())
                .redirectErrorStream(true).redirectOutput(new File(tmp, "nas.log")).start();
        } catch (IOException e) { System.out.println("  (passé : " + smb + " introuvable, installer impacket)"); return; }
        try {
            Thread.sleep(2500);
            SauvegardeReseau.Config c = new SauvegardeReseau.Config();
            c.hote = "127.0.0.1:" + port; c.partage = "SAUV"; c.dossier = "Mes comptes/Téléphone"; c.utilisateur = "camille"; c.motDePasse = "Nas-2026!".toCharArray(); c.garder = 2; c.prefixe = "mescomptes";
            String t = SauvegardeReseau.tester(c);
            verif(t.isEmpty(), "« Tester la connexion » réussit" + (t.isEmpty() ? "" : " (" + t + ")"));
            SauvegardeReseau.Config faux = new SauvegardeReseau.Config();
            faux.hote = c.hote; faux.partage = "SAUV"; faux.utilisateur = "camille"; faux.motDePasse = "faux".toCharArray();
            String tf = SauvegardeReseau.tester(faux);
            verif(!tf.isEmpty(), "mauvais mot de passe du NAS refusé (" + tf + ")");
            faux.motDePasse = "Nas-2026!".toCharArray(); faux.partage = "ABSENT";
            String tp = SauvegardeReseau.tester(faux);
            verif(!tp.isEmpty(), "partage inconnu signalé (" + tp + ")");
            SauvegardeReseau.Source S = SauvegardeReseau.dossier(src);
            List<String> pcts = new ArrayList<>();
            SauvegardeReseau.Resultat r1 = SauvegardeReseau.envoyer(c, S, Arrays.asList("donnees", "tickets", "documents_biens"), Collections.singletonList("donnees/sauvegardes/"), mdp, (p, x) -> pcts.add(p + ""));
            verif(r1.fichiers == 5 && r1.taille > 3000000, "première sauvegarde envoyée (" + r1.nom + ", " + r1.taille + " octets, " + r1.duree + " ms)");
            verif(pcts.contains("100"), "progression jusqu'à 100 %");
            TimeUnit.MILLISECONDS.sleep(1100);
            SauvegardeReseau.envoyer(c, S, Arrays.asList("donnees", "tickets", "documents_biens"), Collections.singletonList("donnees/sauvegardes/"), mdp, null);
            TimeUnit.MILLISECONDS.sleep(1100);
            SauvegardeReseau.Resultat r3 = SauvegardeReseau.envoyer(c, S, Arrays.asList("donnees", "tickets", "documents_biens"), Collections.singletonList("donnees/sauvegardes/"), mdp, null);
            List<SauvegardeReseau.Info> L = SauvegardeReseau.lister(c);
            verif(L.size() == 2 && L.get(0).nom.equals(r3.nom) && r3.effacees == 1, "trois envois, les 2 plus récentes gardées");
            String[] surDisque = new File(partage, "Mes comptes/Téléphone").list();
            verif(surDisque != null && surDisque.length == 2, "sur le NAS : 2 fichiers, aucun .partiel");
            File dst = new File(tmp, "restauration-nas");
            int n = SauvegardeReseau.restaurer(c, L.get(0).nom, mdp, SauvegardeReseau.dossier(dst), null);
            boolean tout = n == 5;
            for (String ch : f) tout &= memes(src, dst, ch);
            verif(tout, "restauration depuis le NAS à l'identique");
            String err = "";
            try { SauvegardeReseau.restaurer(c, L.get(0).nom, "pas-le-bon-mdp".toCharArray(), SauvegardeReseau.dossier(new File(tmp, "x")), null); } catch (IOException e) { err = e.getMessage(); }
            verif(err.contains("Mot de passe de sauvegarde incorrect") && !new File(tmp, "x").exists(), "mauvais mot de passe : rien n'est écrit");
            try { SauvegardeReseau.restaurer(c, "../../etc/passwd", mdp, SauvegardeReseau.dossier(new File(tmp, "y")), null); err = ""; } catch (IOException e) { err = e.getMessage(); }
            verif(err.contains("invalide"), "nom de sauvegarde piégé refusé");
        } finally {
            nas.destroy(); nas.waitFor(3, TimeUnit.SECONDS); nas.destroyForcibly();
        }
    }

    static void ecrire(File racine, String ch, byte[] d) throws IOException { File x = new File(racine, ch); x.getParentFile().mkdirs(); Files.write(x.toPath(), d); }
}
