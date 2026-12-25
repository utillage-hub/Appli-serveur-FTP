import fr.utillage.transfert.ClientFtp;
import fr.utillage.transfert.ServeurFtp;
import fr.utillage.transfert.ServeurWeb;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.Socket;
import java.net.URL;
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
        ServeurWeb web = new ServeurWeb(partage, 0, true, muet);
        web.demarrer();
        System.out.println("FTP sur " + ftp.port() + ", web sur " + web.port() + ", dossier " + partage);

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
        c2.fermer(); lecture.arreter();

        // --- Web : page, dépôt multipart 4 Mo, téléchargement ---
        System.out.println("Web");
        String racine = "http://127.0.0.1:" + web.port();
        HttpURLConnection h = (HttpURLConnection) new URL(racine + "/").openConnection();
        String page = new String(h.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        verifier(h.getResponseCode() == 200 && page.contains("multipart/form-data"), "page de partage servie avec le formulaire de dépôt");

        verifier(web.connectes() == 1, "l'ordinateur qui a la page ouverte est compté");
        Files.write(new File(partage, "ajoute \"plus tard\".txt").toPath(), "z".getBytes()); Files.write(new File(partage, ".cache.txt.partiel").toPath(), "z".getBytes());
        h = (HttpURLConnection) new URL(racine + "/liste.json").openConnection();
        String lj = new String(h.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        verifier(lj.contains("ajoute \\\"plus tard\\\".txt") && !lj.contains("partiel"), "liste.json : fichier ajouté après coup visible, copie en cours cachée");

        byte[] quatre = hasard(4 * 1024 * 1024, 2);
        long t0 = System.currentTimeMillis();
        int code = deposer(racine, new String[]{"photo chantier é.jpg", "../../sortie.txt"}, new byte[][]{quatre, "x".getBytes()});
        long ms = System.currentTimeMillis() - t0;
        verifier(code == 200, "POST /envoi de 2 fichiers (4 Mo) en " + ms + " ms");
        File photo = new File(partage, "photo chantier é.jpg");
        verifier(photo.isFile() && empreinte(Files.readAllBytes(photo.toPath())).equals(empreinte(quatre)), "4 Mo reçus intacts, nom accentué conservé");
        verifier(new File(partage, "sortie.txt").isFile() && !new File(base, "sortie.txt").exists(), "nom ../../sortie.txt ramené dans le dossier");

        h = (HttpURLConnection) new URL(racine + "/f/" + java.net.URLEncoder.encode(photo.getName(), "UTF-8").replace("+", "%20")).openConnection();
        byte[] dl = h.getInputStream().readAllBytes();
        verifier(empreinte(dl).equals(empreinte(quatre)), "téléchargement GET /f/… intact");

        h = (HttpURLConnection) new URL(racine + "/f/..%2F..%2Fetc%2Fpasswd").openConnection();
        verifier(h.getResponseCode() == 404, "GET /f/../../etc/passwd refusé");

        ServeurWeb webLecture = new ServeurWeb(partage, 0, false, muet);
        webLecture.demarrer();
        verifier(deposer("http://127.0.0.1:" + webLecture.port(), new String[]{"non.txt"}, new byte[][]{"n".getBytes()}) == 403
                && !new File(partage, "non.txt").exists(), "lecture seule : dépôt web refusé (403)");
        webLecture.arreter();

        // --- Arrêt propre : les ports se libèrent ---
        int pf = ftp.port(), pw = web.port();
        ftp.arreter(); web.arreter();
        Thread.sleep(200);
        boolean libre = true;
        for (int p : new int[]{pf, pw}) {
            try { new Socket("127.0.0.1", p).close(); libre = false; } catch (IOException e) { }
        }
        verifier(libre, "après arrêt, plus rien n'écoute");

        System.out.println(ok + " réussis, " + ko + " échoués");
        System.exit(ko == 0 ? 0 : 1);
    }

    static int deposer(String racine, String[] noms, byte[][] contenus) throws Exception {
        String sep = "----essai" + System.nanoTime();
        HttpURLConnection h = (HttpURLConnection) new URL(racine + "/envoi").openConnection();
        h.setDoOutput(true);
        h.setRequestMethod("POST");
        h.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + sep);
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int k = 0; k < noms.length; k++) {
            b.write(("--" + sep + "\r\nContent-Disposition: form-data; name=\"f\"; filename=\"" + noms[k]
                    + "\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            b.write(contenus[k]);
            b.write("\r\n".getBytes());
        }
        b.write(("--" + sep + "--\r\n").getBytes());
        h.setFixedLengthStreamingMode(b.size());
        h.getOutputStream().write(b.toByteArray());
        int code = h.getResponseCode();
        try { (code < 400 ? h.getInputStream() : h.getErrorStream()).readAllBytes(); } catch (Exception ignore) { }
        return code;
    }
}
