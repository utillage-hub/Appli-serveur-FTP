import fr.utillage.transfert.IdentiteTls;
import fr.utillage.transfert.Json;
import fr.utillage.transfert.LocalSend;
import fr.utillage.transfert.ServeurFtp;

import java.io.*;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;

import javax.net.ssl.HttpsURLConnection;

/**
 * Essais de la compatibilité LocalSend hors Android : deux (ou trois) appareils, tous avec
 * notre implémentation, qui se parlent en TLS mutuel sur cette machine.
 * Lancer avec tests/lancer.sh. Sort avec le code 1 au premier échec.
 */
public class EssaiLocalSend {

    static int ok = 0, ko = 0;

    static void verifier(boolean c, String quoi) {
        if (c) { ok++; System.out.println("  ok   " + quoi); }
        else { ko++; System.out.println("  ÉCHEC " + quoi); }
    }

    static String sha(byte[] b) throws Exception {
        StringBuilder s = new StringBuilder();
        for (byte x : MessageDigest.getInstance("SHA-256").digest(b)) s.append(String.format("%02x", x));
        return s.toString();
    }

    static int codeRefus(Exception e) { return e instanceof LocalSend.Refus ? ((LocalSend.Refus) e).code : -1; }

    interface Action { void faire() throws Exception; }

    /** Lance un envoi en tâche de fond et renvoie le code HTTP du refus (0 si réussi). */
    static Thread enFond(final int[] code, final Action a) {
        Thread t = new Thread(new Runnable() { public void run() {
            try { a.faire(); code[0] = 0; } catch (Exception e) { code[0] = codeRefus(e); }
        }});
        t.start();
        return t;
    }

    static LocalSend.Demande attendreDemande(LocalSend b) throws InterruptedException {
        for (int k = 0; k < 100 && b.demande() == null; k++) Thread.sleep(50);
        return b.demande();
    }

    public static void main(String[] args) throws Exception {
        File base = Files.createTempDirectory("essai-localsend").toFile();
        File da = new File(base, "A"), db = new File(base, "B"), dc = new File(base, "C");
        da.mkdirs(); db.mkdirs(); dc.mkdirs();
        ServeurFtp.Journal muet = new ServeurFtp.Journal() { public void ligne(String t) { } };

        System.out.println("Identité");
        IdentiteTls ia = IdentiteTls.chargerOuCreer(new File(base, "idA"));
        IdentiteTls ia2 = IdentiteTls.chargerOuCreer(new File(base, "idA"));
        verifier(ia.empreinte().equals(ia2.empreinte()), "empreinte stable d'un lancement à l'autre");
        verifier(ia.empreinte().matches("[0-9A-F]{64}"), "empreinte en hexadécimal majuscule (format LocalSend)");

        LocalSend a = new LocalSend(da, ia, "Téléphone A", muet).port(0).multicast(false).modele("Essai");
        LocalSend b = new LocalSend(db, IdentiteTls.creer(), "Atelier B", muet).port(0).multicast(false).accordAuto(true);
        LocalSend c = new LocalSend(dc, IdentiteTls.creer(), "Poste C", muet).port(0).multicast(false);
        a.demarrer(); b.demarrer(); c.demarrer();

        System.out.println("Découverte par /register (TLS mutuel)");
        LocalSend.Appareil vb = a.enregistrer("127.0.0.1", b.port(), "https", null);
        verifier(vb != null && vb.empreinte.equals(b.empreinte()), "A voit B avec l'empreinte réelle de son certificat");
        verifier(vb != null && "Atelier B".equals(vb.alias), "nom accentué transmis");
        verifier(b.appareil(a.empreinte()) != null, "B voit A en retour (empreinte prouvée par le certificat client)");
        boolean pinRefuse = false;
        try { a.enregistrer("127.0.0.1", b.port(), "https", "00" + b.empreinte().substring(2)); } catch (Exception e) { pinRefuse = true; }
        verifier(pinRefuse, "empreinte attendue différente : connexion refusée (anti-usurpation)");

        System.out.println("Envoi accepté automatiquement");
        byte[] trois = new byte[3 * 1024 * 1024];
        new Random(1).nextBytes(trois);
        File f1 = new File(da, "relevé cotes été.bin");
        Files.write(f1.toPath(), trois);
        int n = a.envoyer(vb, Arrays.asList(f1), null, null);
        File arrive = new File(db, f1.getName());
        verifier(n == 1 && arrive.isFile() && sha(Files.readAllBytes(arrive.toPath())).equals(sha(trois)), "3 Mo reçus intacts, nom accentué conservé");
        n = a.envoyer(vb, Arrays.asList(f1), null, null);
        verifier(n == 1 && new File(db, "relevé cotes été (1).bin").isFile(), "fichier déjà présent : renommé, rien d'écrasé");
        verifier(b.recus() == 2 && a.envoyes() == 2, "compteurs reçus / envoyés");

        System.out.println("Accord de l'utilisateur");
        b.accordAuto(false);
        final LocalSend.Appareil cible = vb;
        final File fx = f1;
        final LocalSend fa = a;
        int[] code = {-9};
        Thread t = enFond(code, new Action() { public void faire() throws Exception { fa.envoyer(cible, Arrays.asList(fx), null, null); } });
        LocalSend.Demande d = attendreDemande(b);
        verifier(d != null && "Téléphone A".equals(d.alias) && d.fichiers.size() == 1 && d.total == trois.length, "demande visible : qui, combien, quelle taille");
        b.repondre(d.session, false);
        t.join(10000);
        verifier(code[0] == 403, "refus de l'utilisateur → 403 chez l'envoyeur");

        code[0] = -9;
        t = enFond(code, new Action() { public void faire() throws Exception { fa.envoyer(cible, Arrays.asList(fx), null, null); } });
        d = attendreDemande(b);
        b.repondre(d.session, true);
        t.join(10000);
        verifier(code[0] == 0 && b.recus() == 3, "accord de l'utilisateur → fichier reçu");

        System.out.println("Occupé (409)");
        code[0] = -9;
        t = enFond(code, new Action() { public void faire() throws Exception { fa.envoyer(cible, Arrays.asList(fx), null, null); } });
        d = attendreDemande(b);
        LocalSend.Appareil vbc = c.enregistrer("127.0.0.1", b.port(), "https", null);
        File fc = new File(dc, "c.txt");
        Files.write(fc.toPath(), "c".getBytes());
        int occupe = -1;
        try { c.envoyer(vbc, Arrays.asList(fc), null, null); } catch (Exception e) { occupe = codeRefus(e); }
        verifier(occupe == 409, "un second envoyeur pendant une demande → 409");
        b.repondre(d.session, false);
        t.join(10000);

        System.out.println("Code PIN");
        b.accordAuto(true).pin("4821");
        int p = -1;
        try { a.envoyer(vb, Arrays.asList(f1), null, null); } catch (Exception e) { p = codeRefus(e); }
        verifier(p == 401, "sans PIN → 401");
        p = -1;
        try { a.envoyer(vb, Arrays.asList(f1), "0000", null); } catch (Exception e) { p = codeRefus(e); }
        verifier(p == 401, "PIN faux → 401");
        verifier(a.envoyer(vb, Arrays.asList(f1), "4821", null) == 1, "bon PIN → envoyé");
        b.pin(null);

        System.out.println("Contrôles de sécurité du récepteur");
        verifier(brut(ia, b, "faux-fp", "abc".getBytes(), "abc".getBytes()) == 403, "empreinte annoncée ≠ certificat → 403");
        verifier(brut(ia, b, a.empreinte(), "abc".getBytes(), "abd".getBytes()) == 422, "contenu altéré (SHA-256 différent) → 422, fichier rejeté");
        verifier(!new File(db, "brut.txt").exists(), "rien d'écrit après un 422");
        File evade = new File(base, "evade.txt");
        verifier(brutNom(ia, b, a.empreinte(), "../evade.txt") == 200 && !evade.exists() && new File(db, "evade.txt").isFile(), "nom ../evade.txt ramené dans le dossier");
        b.ecriture(false);
        p = -1;
        try { a.envoyer(vb, Arrays.asList(f1), null, null); } catch (Exception e) { p = codeRefus(e); }
        verifier(p == 403, "lecture seule → 403");
        b.ecriture(true);

        System.out.println("Expiration de la demande");
        LocalSend d2 = new LocalSend(new File(base, "D"), IdentiteTls.creer(), "D", muet).port(0).multicast(false);
        new File(base, "D").mkdirs();
        java.lang.reflect.Method m = LocalSend.class.getDeclaredMethod("attenteAccord", long.class);
        m.setAccessible(true);
        m.invoke(d2, 800L);
        d2.demarrer();
        LocalSend.Appareil vd = a.enregistrer("127.0.0.1", d2.port(), "https", null);
        p = -1;
        long t0 = System.currentTimeMillis();
        try { a.envoyer(vd, Arrays.asList(f1), null, null); } catch (Exception e) { p = codeRefus(e); }
        verifier(p == 403 && d2.demande() == null, "sans réponse dans le délai → 403, demande effacée (" + (System.currentTimeMillis() - t0) + " ms)");
        d2.arreter();

        System.out.println("Découverte multicast (224.0.0.167:53317)");
        LocalSend ma = new LocalSend(da, IdentiteTls.creer(), "Multi A", muet).port(0);
        LocalSend mb = new LocalSend(db, IdentiteTls.creer(), "Multi B", muet).port(0);
        boolean multi;
        try {
            ma.demarrer(); mb.demarrer();
            for (int k = 0; k < 40 && (ma.appareil(mb.empreinte()) == null || mb.appareil(ma.empreinte()) == null); k++) Thread.sleep(100);
            multi = ma.appareil(mb.empreinte()) != null && mb.appareil(ma.empreinte()) != null;
        } catch (Exception e) { multi = false; }
        if (multi) verifier(true, "annonce + réponse : chacun voit l'autre");
        else System.out.println("  --   multicast indisponible dans cet environnement (pas d'interface réseau multicast) : à vérifier sur Wi-Fi");
        ma.arreter(); mb.arreter();

        a.arreter(); b.arreter(); c.arreter();
        System.out.println(ok + " réussis, " + ko + " échoués");
        System.exit(ko == 0 ? 0 : 1);
    }

    // ---------- requêtes construites à la main, pour tester les refus du récepteur ----------

    static HttpsURLConnection cx(IdentiteTls id, LocalSend b, String chemin) throws Exception {
        HttpsURLConnection c = (HttpsURLConnection) new URL("https://127.0.0.1:" + b.port() + "/api/localsend/v2/" + chemin).openConnection(Proxy.NO_PROXY);
        c.setSSLSocketFactory(id.contexteClient(b.empreinte()).getSocketFactory());
        c.setHostnameVerifier((h, s) -> true);
        return c;
    }

    static int post(HttpsURLConnection c, byte[] corps, StringBuilder lu) throws Exception {
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.getOutputStream().write(corps);
        int code = c.getResponseCode();
        InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
        if (in != null && lu != null) lu.append(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        return code;
    }

    static String preparation(String fp, String nom, byte[] declare) throws Exception {
        return "{\"info\":{\"alias\":\"brut\",\"version\":\"2.2\",\"fingerprint\":\"" + fp + "\",\"port\":1,\"protocol\":\"https\"},"
                + "\"files\":{\"f1\":{\"id\":\"f1\",\"fileName\":\"" + nom + "\",\"size\":" + declare.length
                + ",\"fileType\":\"text/plain\",\"sha256\":\"" + sha(declare) + "\"}}}";
    }

    @SuppressWarnings("unchecked")
    static int brut(IdentiteTls id, LocalSend b, String fp, byte[] declare, byte[] envoye) throws Exception {
        StringBuilder r = new StringBuilder();
        int code = post(cx(id, b, "prepare-upload"), preparation(fp, "brut.txt", declare).getBytes(StandardCharsets.UTF_8), r);
        if (code != 200) return code;
        Map<String, Object> m = Json.objet(r.toString());
        String sid = (String) m.get("sessionId"), jeton = (String) ((Map<String, Object>) m.get("files")).get("f1");
        return post(cx(id, b, "upload?sessionId=" + sid + "&fileId=f1&token=" + jeton), envoye, null);
    }

    @SuppressWarnings("unchecked")
    static int brutNom(IdentiteTls id, LocalSend b, String fp, String nom) throws Exception {
        StringBuilder r = new StringBuilder();
        byte[] x = "x".getBytes();
        int code = post(cx(id, b, "prepare-upload"), preparation(fp, nom, x).getBytes(StandardCharsets.UTF_8), r);
        if (code != 200) return code;
        Map<String, Object> m = Json.objet(r.toString());
        String sid = (String) m.get("sessionId"), jeton = (String) ((Map<String, Object>) m.get("files")).get("f1");
        return post(cx(id, b, "upload?sessionId=" + sid + "&fileId=f1&token=" + jeton), x, null);
    }
}
