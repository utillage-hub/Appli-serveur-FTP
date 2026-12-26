import fr.utillage.transfert.ClientFtp;
import fr.utillage.transfert.Historique;
import fr.utillage.transfert.ServeurFtp;

import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Random;

/**
 * Essais du module hors Android : serveur FTP, client FTP, page de partage HTTP.
 * Lancer avec tests/lancer.sh. Sort avec le code 1 au premier échec.
 */
public class EssaiTransfert {

    static int ok = 0, ko = 0;

    static void verifier(boolean c, String quoi) {
        if (c) { ok++; System.out.println("  ok   " + quoi); }
        else { ko++; System.out.println("  ÉCHEC " + quoi); }
    }

    static byte[] hasard(int n, long graine) { byte[] b = new byte[n]; new Random(graine).nextBytes(b); return b; }

    static String empreinte(byte[] b) throws Exception {
        StringBuilder s = new StringBuilder();
        for (byte x : MessageDigest.getInstance("SHA-256").digest(b)) s.append(String.format("%02x", x));
        return s.toString();
    }

    public static void main(String[] a) throws Exception {
        File base = Files.createTempDirectory("essai-transfert").toFile();
        File partage = new File(base, "partage"); partage.mkdirs();
        File local = new File(base, "local"); local.mkdirs();
        ServeurFtp.Journal muet = new ServeurFtp.Journal() { public void ligne(String t) { } };

        ServeurFtp ftp = new ServeurFtp(partage, 0, "caisse", "outils", true, muet);
        ftp.demarrer();
        System.out.println("FTP sur " + ftp.port() + ", dossier " + partage);

        // --- FTP : aller-retour de 3 Mo, nom accentué ---
        System.out.println("FTP");
        byte[] trois = hasard(3 * 1024 * 1024, 1);
        File src = new File(local, "relevé été.bin");
        Files.write(src.toPath(), trois);
        ClientFtp c = new ClientFtp();
        c.connecter("127.0.0.1", ftp.port(), "caisse", "outils");
        long n = c.envoyerFichier(src, src.getName());
        verifier(n == trois.length, "STOR 3 Mo (" + n + " octets)");
        File arrive = new File(partage, src.getName());
        verifier(arrive.isFile() && empreinte(Files.readAllBytes(arrive.toPath())).equals(empreinte(trois)), "fichier arrivé intact, nom accentué conservé");
        boolean liste = false;
        for (ClientFtp.Entree e : c.lister()) if (e.nom.equals(src.getName()) && e.taille == trois.length) liste = true;
        verifier(liste, "LIST/MLSD le montre avec sa taille");
        File retour = new File(local, "retour.bin");
        c.recevoirFichier(src.getName(), retour);
        verifier(empreinte(Files.readAllBytes(retour.toPath())).equals(empreinte(trois)), "RETR : retour intact");

        // --- Historique : reçu puis envoyé, avec la taille, et relu après fermeture ---
        java.util.List<Object> H = Historique.liste(); java.util.Map<?, ?> h0 = (java.util.Map<?, ?>) H.get(0), h1 = (java.util.Map<?, ?>) H.get(1);
        verifier("envoye".equals(h0.get("sens")) && "recu".equals(h1.get("sens")) && src.getName().equals(h1.get("nom")) && "fini".equals(h1.get("etat")) && ((Long) h1.get("taille")) == trois.length, "historique : reçu puis envoyé, taille exacte");
        File garde = new File(base, "transferts.json"); Historique.garder(garde); Historique.Ligne coupee = Historique.debut(Historique.RECU, "coupé.pdf", 100, "PC"); coupee.avance(40); coupee.clore("Interrompu"); coupee.fini("trop tard");
        String gardee = new String(Files.readAllBytes(garde.toPath()), "UTF-8");
        verifier(gardee.contains("coupé.pdf") && gardee.contains("\"echec\"") && !gardee.contains("trop tard"), "historique : un fichier coupé reste marqué interrompu, gardé sur le disque");
        String idc = (String) ((java.util.Map<?, ?>) Historique.liste().get(0)).get("id"); Historique.oublier(idc); int reste = Historique.liste().size(); Historique.oublier(null);
        verifier(reste == H.size() && Historique.liste().isEmpty() && arrive.isFile(), "historique : effacer une ligne, puis tout, sans toucher aux fichiers");

        // --- FTP : on ne sort pas du dossier partagé ---
        boolean refuse;
        try { c.envoyerFichier(src, "../evade.bin"); refuse = !new File(base, "evade.bin").exists(); }
        catch (IOException e) { refuse = !new File(base, "evade.bin").exists(); }
        verifier(refuse, "STOR ../evade.bin n'écrit pas hors du dossier");
        try { c.aller("/../.."); } catch (IOException ignore) { }
        verifier(c.dossier().equals("/"), "CWD /../.. reste à la racine du partage");
        c.fermer();

        ClientFtp mauvais = new ClientFtp();
        boolean rejete = false;
        try { mauvais.connecter("127.0.0.1", ftp.port(), "caisse", "faux"); } catch (IOException e) { rejete = true; }
        mauvais.fermer();
        verifier(rejete, "mauvais mot de passe refusé");

        // --- Lecture seule ---
        ServeurFtp lecture = new ServeurFtp(partage, 0, "", "", false, muet);
        lecture.demarrer();
        ClientFtp c2 = new ClientFtp();
        c2.connecter("127.0.0.1", lecture.port(), "", "");
        boolean interdit = false;
        try { c2.envoyerFichier(src, "interdit.bin"); } catch (IOException e) { interdit = true; }
        verifier(interdit && !new File(partage, "interdit.bin").exists(), "lecture seule : STOR refusé");
        // --- Sécurité ---
        System.out.println("Sécurité");
        Files.write(new File(partage, "a.txt").toPath(), "A".getBytes()); Files.write(new File(partage, "b.txt").toPath(), "B".getBytes());
        verifier(dire(lecture.port(), "USER x", "RNFR a.txt", "RNTO b.txt").startsWith("550") && new File(partage, "a.txt").exists(), "lecture seule : renommer refusé");
        c2.fermer(); lecture.arreter();
        verifier(dire(ftp.port(), "USER caisse", "PASS outils", "RNFR a.txt", "RNTO b.txt").startsWith("553") && new String(Files.readAllBytes(new File(partage, "b.txt").toPath())).equals("B"), "renommer n'écrase pas un autre fichier");
        ClientFtp c3 = new ClientFtp(); c3.connecter("127.0.0.1", ftp.port(), "caisse", "outils"); c3.envoyerFichier(new File(partage, "a.txt"), "b.txt");
        verifier(new File(partage, "b (1).txt").exists() && new String(Files.readAllBytes(new File(partage, "b.txt").toPath())).equals("B"), "déposer n'écrase pas un autre fichier");
        boolean piege = false; try { c3.aller("x\r\nDELE a.txt"); } catch (IOException e) { piege = new File(partage, "a.txt").exists(); }
        verifier(piege, "client : nom avec saut de ligne refusé"); c3.fermer();
        fr.utillage.transfert.IdentiteTls id = fr.utillage.transfert.IdentiteTls.chargerOuCreer(new File(base, "cle"));
        ServeurFtp sur = new ServeurFtp(partage, 0, "caisse", "secret", true, muet).tls(id.contexteServeur().getSocketFactory(), true); sur.demarrer();
        verifier(dire(sur.port(), "USER caisse").startsWith("530"), "TLS exigé : le client en clair est refusé");
        ProcessBuilder pb = new ProcessBuilder("curl", "-s", "-k", "--ssl-reqd", "--user", "caisse:secret", "ftp://127.0.0.1:" + sur.port() + "/a.txt", "--noproxy", "*"); pb.redirectErrorStream(true); Process pr = pb.start();
        verifier(new String(pr.getInputStream().readAllBytes()).equals("A") && pr.waitFor() == 0, "TLS : curl récupère un fichier, tout chiffré");
        pb = new ProcessBuilder("curl", "-s", "-k", "--ssl-reqd", "--user", "caisse:secret", "-T", src.getPath(), "ftp://127.0.0.1:" + sur.port() + "/tls.bin", "--noproxy", "*"); pr = pb.start(); pr.waitFor(); File tb = new File(partage, "tls.bin");
        verifier(tb.isFile() && empreinte(Files.readAllBytes(tb.toPath())).equals(empreinte(trois)), "TLS : curl dépose 3 Mo intacts"); sur.arreter();
        for (int k = 0; k < 5; k++) dire(ftp.port(), "USER caisse", "PASS faux" + k);
        verifier(dire(ftp.port(), "USER caisse", "PASS outils").isEmpty(), "après 5 mots de passe faux, l'adresse est bloquée, même avec le bon");
        Socket ouvert = new Socket("127.0.0.1", ftp.port());
        int pf = ftp.port(); ftp.arreter(); Thread.sleep(200);
        boolean libre = true; try { new Socket("127.0.0.1", pf).close(); libre = false; } catch (IOException e) { }
        verifier(libre, "après arrêt, plus rien n'écoute"); ouvert.close();

        System.out.println(ok + " réussis, " + ko + " échoués");
        System.exit(ko == 0 ? 0 : 1);
    }

    /** Envoie des commandes et rend la dernière réponse, vide si la connexion est refusée ou coupée. */
    static String dire(int port, String... c) {
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(4000); BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8)); String l = r.readLine(); if (l == null) return "";
            for (String x : c) { s.getOutputStream().write((x + "\r\n").getBytes(StandardCharsets.UTF_8)); l = r.readLine(); if (l == null) return ""; }
            return l;
        } catch (IOException e) { return ""; }
    }
}
