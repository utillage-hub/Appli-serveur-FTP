package fr.utillage.transfert;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;

/**
 * Compatibilité avec LocalSend (protocole v2, https://github.com/localsend/protocol),
 * réécrite ici sans aucune dépendance : nos applis voient les appareils qui ont LocalSend,
 * leur envoient des fichiers et en reçoivent, sans code QR.
 *
 * Ce que le protocole publié ne dit pas, et que l'appli officielle exige (relevé dans son
 * code) : TLS mutuel (le client présente aussi son certificat), empreinte = SHA-256 du
 * certificat en hexadécimal majuscule, et l'empreinte annoncée doit être celle du
 * certificat présenté.
 *
 * Aucune classe Android ici : tout s'essaie sur un poste (tests/EssaiLocalSend.java).
 */
public class LocalSend {

    public static final int PORT = 53317;
    public static final String GROUPE = "224.0.0.167";
    public static final String VERSION = "2.2";
    private static final String API = "/api/localsend/v2/";

    /** Un appareil LocalSend vu sur le réseau. */
    public static final class Appareil {
        public String alias, ip, protocole, empreinte, modele, type;
        public int port;
        public long vu;
    }

    /** Une demande d'envoi reçue, en attente de l'accord de l'utilisateur. */
    public static final class Demande {
        public final String session, alias, ip;
        public final List<Map<String, Object>> fichiers = new ArrayList<Map<String, Object>>();
        public long total;
        volatile Boolean accord;     // null tant que l'utilisateur n'a rien dit
        Demande(String session, String alias, String ip) { this.session = session; this.alias = alias; this.ip = ip; }
    }

    /** Avancement d'un envoi. */
    public interface Progres { void fichier(String nom, int fait, int total); }

    /** Refus, PIN, occupation : l'envoi n'a pas eu lieu, et on sait pourquoi. */
    public static final class Refus extends IOException {
        public final int code;
        public Refus(int code, String message) { super(message); this.code = code; }
    }

    private final File dossier;
    private final IdentiteTls identite;
    private final ServeurFtp.Journal journal;
    private String alias, modele = null, type = "mobile";
    private int port = PORT;
    private boolean multicast = true;
    private volatile String pin;
    private volatile boolean accordAuto;
    private volatile boolean ecriture = true;
    private long attenteAccordMs = 120000;

    private volatile boolean tourne;
    private ServerSocket serveur;
    private MulticastSocket udp;
    private ExecutorService taches;
    private final Map<String, Appareil> appareils = Collections.synchronizedMap(new LinkedHashMap<String, Appareil>());
    private final Object verrou = new Object();
    private Session session;            // une seule réception à la fois, comme l'appli officielle
    private Demande demande;
    private final Map<String, Integer> essaisPin = new HashMap<String, Integer>();
    private volatile int recus, envoyes;

    public LocalSend(File dossier, IdentiteTls identite, String alias, ServeurFtp.Journal journal) {
        this.dossier = dossier;
        this.identite = identite;
        this.alias = alias;
        this.journal = journal;
    }

    // ---------- réglages ----------

    public LocalSend port(int p) { port = p; return this; }
    public LocalSend multicast(boolean m) { multicast = m; return this; }
    public LocalSend modele(String m) { modele = m; return this; }
    public LocalSend type(String t) { type = t; return this; }
    public LocalSend pin(String p) { pin = p == null || p.isEmpty() ? null : p; return this; }
    public LocalSend accordAuto(boolean a) { accordAuto = a; return this; }
    public LocalSend ecriture(boolean e) { ecriture = e; return this; }
    LocalSend attenteAccord(long ms) { attenteAccordMs = ms; return this; }

    public String alias() { return alias; }
    public String empreinte() { return identite.empreinte(); }
    public int port() { return serveur != null ? serveur.getLocalPort() : port; }
    public boolean tourne() { return tourne; }
    public int recus() { return recus; }
    public int envoyes() { return envoyes; }

    private void noter(String t) { if (journal != null) journal.ligne("LocalSend : " + t); }

    // ---------- démarrage ----------

    public synchronized void demarrer() throws Exception {
        if (tourne) return;
        SSLServerSocket s = (SSLServerSocket) identite.contexteServeur().getServerSocketFactory().createServerSocket();
        s.setReuseAddress(true);
        s.setWantClientAuth(true);      // demander le certificat du client, sans l'exiger
        s.bind(new InetSocketAddress(port), 32);
        serveur = s;
        taches = Executors.newCachedThreadPool();
        tourne = true;
        Thread t = new Thread(new Runnable() { public void run() { accepter(); } }, "localsend-serveur");
        t.setDaemon(true);
        t.start();
        if (multicast) {
            try {
                ouvrirMulticast();
            } catch (IOException e) {
                noter("découverte automatique indisponible (" + e.getMessage() + "). Utilise « Rechercher ».");
            }
        }
        noter("prêt sous le nom « " + alias + " », port " + port());
        annoncer();
    }

    public synchronized void arreter() {
        tourne = false;
        try { if (serveur != null) serveur.close(); } catch (IOException ignore) { }
        if (udp != null) udp.close();
        if (taches != null) taches.shutdownNow();
        serveur = null; udp = null; taches = null;
        synchronized (verrou) {
            if (demande != null) { demande.accord = Boolean.FALSE; verrou.notifyAll(); }
            finirSession();
        }
    }

    // ---------- appareils ----------

    public List<Appareil> appareils() {
        synchronized (appareils) { return new ArrayList<Appareil>(appareils.values()); }
    }

    public Appareil appareil(String empreinte) { return appareils.get(empreinte); }

    public void oublierAppareils() { appareils.clear(); }

    private void voir(String ip, Map<String, Object> m, String empreinteReelle) {
        String e = empreinteReelle != null ? empreinteReelle : Json.texte(m, "fingerprint", null);
        if (e == null || e.equalsIgnoreCase(identite.empreinte())) return;
        Appareil a = new Appareil();
        a.empreinte = e.toUpperCase(Locale.ROOT);
        a.alias = Json.texte(m, "alias", "?");
        a.modele = Json.texte(m, "deviceModel", null);
        a.type = Json.texte(m, "deviceType", null);
        a.ip = ip;
        a.port = (int) Json.nombre(m, "port", PORT);
        a.protocole = Json.texte(m, "protocol", "https");
        a.vu = System.currentTimeMillis();
        boolean nouveau = !appareils.containsKey(a.empreinte);
        Appareil ancien = appareils.get(a.empreinte);
        if (ancien != null && !m.containsKey("port")) { a.port = ancien.port; a.protocole = ancien.protocole; }
        appareils.put(a.empreinte, a);
        if (nouveau) noter("appareil trouvé : " + a.alias + " (" + ip + ")");
    }

    private Map<String, Object> info(boolean complet) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("alias", alias);
        m.put("version", VERSION);
        m.put("deviceModel", modele);
        m.put("deviceType", type);
        m.put("fingerprint", identite.empreinte());
        if (complet) { m.put("port", port()); m.put("protocol", "https"); }
        m.put("download", false);
        return m;
    }

    // ---------- découverte : multicast ----------

    private void ouvrirMulticast() throws IOException {
        MulticastSocket m = new MulticastSocket(null);
        m.setReuseAddress(true);
        m.bind(new InetSocketAddress(PORT));          // le multicast reste sur 53317, même si le serveur HTTPS est ailleurs
        m.setTimeToLive(1);
        InetAddress g = InetAddress.getByName(GROUPE);
        int rejoint = 0;
        for (NetworkInterface n : cartes()) {
            try { m.joinGroup(new InetSocketAddress(g, 0), n); rejoint++; } catch (IOException ignore) { }
        }
        if (rejoint == 0) m.joinGroup(g);
        udp = m;
        Thread t = new Thread(new Runnable() { public void run() { ecouterMulticast(); } }, "localsend-multicast");
        t.setDaemon(true);
        t.start();
    }

    private static List<NetworkInterface> cartes() {
        List<NetworkInterface> l = new ArrayList<NetworkInterface>();
        try {
            Enumeration<NetworkInterface> e = NetworkInterface.getNetworkInterfaces();
            while (e != null && e.hasMoreElements()) {
                NetworkInterface n = e.nextElement();
                if (!n.isUp() || n.isLoopback() || !n.supportsMulticast()) continue;
                for (Enumeration<InetAddress> a = n.getInetAddresses(); a.hasMoreElements();) {
                    if (a.nextElement() instanceof Inet4Address) { l.add(n); break; }
                }
            }
        } catch (Exception ignore) { }
        return l;
    }

    private void ecouterMulticast() {
        byte[] b = new byte[8192];
        while (tourne && udp != null) {
            try {
                DatagramPacket p = new DatagramPacket(b, b.length);
                udp.receive(p);
                final Map<String, Object> m = Json.objet(new String(p.getData(), 0, p.getLength(), "UTF-8"));
                if (identite.empreinte().equalsIgnoreCase(Json.texte(m, "fingerprint", ""))) continue;   // notre propre écho
                final String ip = p.getAddress().getHostAddress();
                voir(ip, m, null);
                if (Json.vrai(m, "announce", false) && taches != null) {
                    taches.execute(new Runnable() { public void run() { repondreAnnonce(ip, m); } });
                }
            } catch (IOException e) {
                if (!tourne) return;
            } catch (RuntimeException illisible) {
                // message d'un autre logiciel sur ce port : ignoré
            }
        }
    }

    /** Réponse à une annonce : POST /register chez l'annonceur, sinon un message UDP. */
    private void repondreAnnonce(String ip, Map<String, Object> m) {
        try {
            enregistrer(ip, (int) Json.nombre(m, "port", PORT), Json.texte(m, "protocol", "https"), Json.texte(m, "fingerprint", null));
        } catch (Exception e) {
            Map<String, Object> r = info(true);
            r.put("announce", false);
            envoyerUdp(r);
        }
    }

    /** Annonce notre présence : trois envois (100 ms, 500 ms, 2 s), comme l'appli officielle. */
    public void annoncer() {
        if (udp == null || taches == null) return;
        taches.execute(new Runnable() { public void run() {
            Map<String, Object> m = info(true);
            m.put("announce", true);
            long[] delais = {100, 400, 1500};
            for (long d : delais) {
                try { Thread.sleep(d); } catch (InterruptedException e) { return; }
                if (!tourne) return;
                envoyerUdp(m);
            }
        }});
    }

    private void envoyerUdp(Map<String, Object> m) {
        MulticastSocket s = udp;
        if (s == null) return;
        try {
            byte[] b = Json.ecrire(m).getBytes("UTF-8");
            DatagramPacket p = new DatagramPacket(b, b.length, InetAddress.getByName(GROUPE), PORT);
            List<NetworkInterface> l = cartes();
            if (l.isEmpty()) { s.send(p); return; }
            for (NetworkInterface n : l) {
                try { s.setNetworkInterface(n); s.send(p); } catch (IOException ignore) { }
            }
        } catch (IOException ignore) { }
    }

    // ---------- découverte : HTTP ----------

    /**
     * S'enregistre auprès d'un appareil (POST /register) et l'ajoute à la liste.
     * Sert à répondre aux annonces, à ajouter un appareil par son adresse, et au balayage.
     */
    public Appareil enregistrer(String ip, int port, String protocole, String empreinteAttendue) throws Exception {
        String[] empreinte = new String[1];
        String r = requete("POST", ip, port, protocole, empreinteAttendue, "register", null,
                Json.ecrire(info(true)).getBytes("UTF-8"), 3000, 5000, empreinte);
        Map<String, Object> m = Json.objet(r);
        m.put("port", (long) port);
        m.put("protocol", protocole);
        voir(ip, m, empreinte[0]);
        return appareils.get(empreinte[0] != null ? empreinte[0] : Json.texte(m, "fingerprint", "").toUpperCase(Locale.ROOT));
    }

    /**
     * Quand le multicast ne passe pas : on essaie toutes les adresses du sous-réseau /24.
     * Renvoie le nombre d'appareils trouvés.
     */
    public int balayer(List<String> mesAdresses) {
        ExecutorService e = Executors.newFixedThreadPool(48);
        final int[] trouves = {0};
        for (String moi : mesAdresses) {
            int p = moi.lastIndexOf('.');
            if (p < 0) continue;
            String base = moi.substring(0, p + 1);
            for (int k = 1; k < 255; k++) {
                final String ip = base + k;
                if (ip.equals(moi)) continue;
                e.execute(new Runnable() { public void run() {
                    try {
                        Socket s = new Socket();
                        try { s.connect(new InetSocketAddress(ip, PORT), 400); } finally { s.close(); }
                        if (enregistrer(ip, PORT, "https", null) != null) synchronized (trouves) { trouves[0]++; }
                    } catch (Exception absent) { }
                }});
            }
        }
        e.shutdown();
        try { e.awaitTermination(30, TimeUnit.SECONDS); } catch (InterruptedException ignore) { }
        return trouves[0];
    }

    // ---------- envoi ----------

    /**
     * Envoie des fichiers à un appareil. Bloque jusqu'à la fin (l'autre côté doit d'abord
     * accepter). Lève Refus avec le code HTTP si l'autre refuse, demande un PIN, est occupé…
     */
    public int envoyer(Appareil a, List<File> fichiers, String pinDistant, Progres progres) throws Exception {
        Map<String, Object> f = new LinkedHashMap<String, Object>();
        Map<String, File> parId = new HashMap<String, File>();
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);
        iso.setTimeZone(TimeZone.getTimeZone("UTC"));
        for (File x : fichiers) {
            String id = UUID.randomUUID().toString();
            Map<String, Object> d = new LinkedHashMap<String, Object>();
            d.put("id", id);
            d.put("fileName", x.getName());
            d.put("size", x.length());
            d.put("fileType", FournisseurType.type(x.getName()));
            d.put("sha256", x.length() <= 200L * 1024 * 1024 ? sha256(x) : null);
            d.put("preview", null);
            Map<String, Object> meta = new LinkedHashMap<String, Object>();
            meta.put("modified", iso.format(new Date(x.lastModified())));
            d.put("metadata", meta);
            f.put(id, d);
            parId.put(id, x);
        }
        Map<String, Object> corps = new LinkedHashMap<String, Object>();
        corps.put("info", info(true));
        corps.put("files", f);
        Map<String, String> q = new LinkedHashMap<String, String>();
        if (pinDistant != null && !pinDistant.isEmpty()) q.put("pin", pinDistant);
        noter("demande d'envoi à " + a.alias + " (" + fichiers.size() + " fichier(s)), en attente de son accord…");
        String r = requete("POST", a.ip, a.port, a.protocole, a.empreinte, "prepare-upload", q,
                Json.ecrire(corps).getBytes("UTF-8"), 5000, 0, null);
        if (r == null) { noter(a.alias + " n'a besoin d'aucun fichier."); return 0; }
        Map<String, Object> rep = Json.objet(r);
        String sid = Json.texte(rep, "sessionId", null);
        Map<String, Object> jetons = Json.sous(rep, "files");
        if (sid == null || jetons == null) throw new IOException("Réponse incomplète de " + a.alias);
        int fait = 0, total = jetons.size();
        try {
            for (Map.Entry<String, Object> j : jetons.entrySet()) {
                File x = parId.get(j.getKey());
                if (x == null) continue;
                if (progres != null) progres.fichier(x.getName(), fait, total);
                Map<String, String> uq = new LinkedHashMap<String, String>();
                uq.put("sessionId", sid);
                uq.put("fileId", j.getKey());
                uq.put("token", String.valueOf(j.getValue()));
                Historique.Ligne h = Historique.debut(Historique.ENVOYE, x.getName(), x.length(), a.alias);
                try { televerser(a, uq, x, h); h.fini(null); } finally { h.clore("Interrompu"); }
                fait++;
                envoyes++;
                noter("envoyé à " + a.alias + " : " + x.getName());
            }
        } catch (Exception e) {
            try {
                Map<String, String> cq = new LinkedHashMap<String, String>();
                cq.put("sessionId", sid);
                requete("POST", a.ip, a.port, a.protocole, a.empreinte, "cancel", cq, new byte[0], 3000, 3000, null);
            } catch (Exception ignore) { }
            throw e;
        }
        if (progres != null) progres.fichier(null, fait, total);
        return fait;
    }

    private void televerser(Appareil a, Map<String, String> q, File x, Historique.Ligne h) throws Exception {
        HttpURLConnection c = connexion(a.ip, a.port, a.protocole, a.empreinte, "upload", q, 5000, 0);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(x.length());
        c.setRequestProperty("Content-Type", "application/octet-stream");
        OutputStream o = c.getOutputStream();
        InputStream in = new FileInputStream(x);
        try {
            byte[] b = new byte[65536]; int n;
            while ((n = in.read(b)) > 0) { o.write(b, 0, n); h.avance(n); }
        } finally { in.close(); o.close(); }
        int code = c.getResponseCode();
        lireTout(code < 400 ? c.getInputStream() : c.getErrorStream());
        c.disconnect();
        if (code != 200 && code != 204) throw refus(code, a.alias);
    }

    // ---------- client HTTP(S) ----------

    private HttpURLConnection connexion(String ip, int port, String protocole, String empreinte, String chemin,
                                        Map<String, String> q, int connexionMs, int lectureMs) throws Exception {
        StringBuilder u = new StringBuilder();
        u.append("https".equals(protocole) ? "https" : "http").append("://").append(ip).append(':').append(port).append(API).append(chemin);
        if (q != null && !q.isEmpty()) {
            char sep = '?';
            for (Map.Entry<String, String> e : q.entrySet()) {
                u.append(sep).append(URLEncoder.encode(e.getKey(), "UTF-8")).append('=').append(URLEncoder.encode(e.getValue(), "UTF-8"));
                sep = '&';
            }
        }
        HttpURLConnection c = (HttpURLConnection) new URL(u.toString()).openConnection(Proxy.NO_PROXY);
        if (c instanceof HttpsURLConnection) {
            HttpsURLConnection h = (HttpsURLConnection) c;
            h.setSSLSocketFactory(identite.contexteClient(empreinte).getSocketFactory());
            h.setHostnameVerifier(new HostnameVerifier() { public boolean verify(String n, SSLSession s) { return true; } });
        }
        c.setConnectTimeout(connexionMs);
        c.setReadTimeout(lectureMs);
        c.setUseCaches(false);
        return c;
    }

    /** Renvoie le corps (null si 204). empreinteVue[0] reçoit l'empreinte réelle du serveur. */
    private String requete(String methode, String ip, int port, String protocole, String empreinte, String chemin,
                           Map<String, String> q, byte[] corps, int connexionMs, int lectureMs, String[] empreinteVue) throws Exception {
        HttpURLConnection c = connexion(ip, port, protocole, empreinte, chemin, q, connexionMs, lectureMs);
        c.setRequestMethod(methode);
        if (corps != null) {
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(corps.length);
            c.setRequestProperty("Content-Type", "application/json");
            OutputStream o = c.getOutputStream();
            o.write(corps);
            o.close();
        }
        int code = c.getResponseCode();
        if (empreinteVue != null && c instanceof HttpsURLConnection) {
            Certificate[] cs = ((HttpsURLConnection) c).getServerCertificates();
            if (cs.length > 0) empreinteVue[0] = IdentiteTls.empreinte(cs[0].getEncoded());
        }
        byte[] b = lireTout(code < 400 ? c.getInputStream() : c.getErrorStream());
        c.disconnect();
        if (code == 204) return null;
        if (code != 200) throw refus(code, ip);
        return new String(b, "UTF-8");
    }

    private static Refus refus(int code, String qui) {
        switch (code) {
            case 401: return new Refus(401, qui + " demande un code PIN (ou le PIN est faux).");
            case 403: return new Refus(403, qui + " a refusé l'envoi.");
            case 409: return new Refus(409, qui + " est déjà en train de recevoir autre chose.");
            case 422: return new Refus(422, "Fichier abîmé pendant le transfert (empreinte SHA-256 différente).");
            case 429: return new Refus(429, qui + " : trop de tentatives, réessaie plus tard.");
            default: return new Refus(code, qui + " a répondu " + code + ".");
        }
    }

    private static byte[] lireTout(InputStream in) throws IOException {
        if (in == null) return new byte[0];
        try {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[8192]; int n;
            while ((n = in.read(b)) > 0) o.write(b, 0, n);
            return o.toByteArray();
        } finally { in.close(); }
    }

    static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        InputStream in = new FileInputStream(f);
        try {
            byte[] b = new byte[65536]; int n;
            while ((n = in.read(b)) > 0) md.update(b, 0, n);
        } finally { in.close(); }
        return hex(md.digest());
    }

    private static String hex(byte[] h) {
        StringBuilder s = new StringBuilder();
        for (byte x : h) s.append(String.format("%02x", x & 0xff));
        return s.toString();
    }

    // ---------- réception ----------

    /** La demande en attente d'accord, ou null. */
    public Demande demande() { synchronized (verrou) { return demande; } }

    /** L'utilisateur accepte ou refuse la demande en attente. */
    public void repondre(String sessionId, boolean oui) {
        synchronized (verrou) {
            if (demande != null && demande.session.equals(sessionId)) {
                demande.accord = oui;
                verrou.notifyAll();
            }
        }
    }

    private static final class Session {
        final String id, ip, alias;
        final Map<String, Map<String, Object>> fichiers = new HashMap<String, Map<String, Object>>();
        final Map<String, String> jetons = new HashMap<String, String>();
        final Map<String, Boolean> finis = new HashMap<String, Boolean>();
        volatile long activite = System.currentTimeMillis();
        Session(String id, String ip, String alias) { this.id = id; this.ip = ip; this.alias = alias; }
    }

    private void finirSession() {
        session = null;
        demande = null;
    }

    private final java.util.Set<String> bannis = Collections.synchronizedSet(new java.util.HashSet<String>());
    public void bannir(String ip) { bannis.add(ip); }

    private void accepter() {
        while (tourne) {
            try {
                final Socket s = serveur.accept();
                if (!Reseau.permise(s) || bannis.contains(s.getInetAddress().getHostAddress())) { s.close(); continue; }
                taches.execute(new Runnable() { public void run() { servir(s); } });
            } catch (IOException e) {
                if (!tourne) return;
            } catch (RuntimeException e) {
                if (!tourne) return;    // pool arrêté pendant l'arrêt
            }
        }
    }

    private void servir(Socket s) {
        String empreinteClient = null;
        try {
            s.setSoTimeout(30000);
            if (s instanceof SSLSocket) {
                SSLSocket ss = (SSLSocket) s;
                ss.startHandshake();
                try {
                    Certificate[] c = ss.getSession().getPeerCertificates();
                    if (c.length > 0) empreinteClient = IdentiteTls.empreinte(c[0].getEncoded());
                } catch (SSLPeerUnverifiedException anonyme) { }
            }
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = new BufferedOutputStream(s.getOutputStream());
            String ip = s.getInetAddress().getHostAddress();
            while (tourne) {                       // connexions persistantes (keep-alive)
                Requete r = Requete.lire(in);
                if (r == null) break;
                traiter(r, in, out, ip, empreinteClient);
                out.flush();
                if (r.fermer) break;
            }
        } catch (SocketTimeoutException fini) {
        } catch (Exception e) {
            // client parti, poignée de main refusée… rien à faire
        } finally {
            try { s.close(); } catch (IOException ignore) { }
        }
    }

    private void traiter(Requete r, InputStream in, OutputStream out, String ip, String empreinteClient) throws Exception {
        String ch = r.chemin.startsWith(API) ? r.chemin.substring(API.length()) : null;
        if (ch == null) { r.ignorerCorps(in); repondre(out, 404, null); return; }
        if (ch.equals("info") && r.methode.equals("GET")) {
            r.ignorerCorps(in);
            repondre(out, 200, info(false));
        } else if (ch.equals("register") && r.methode.equals("POST")) {
            Map<String, Object> m = Json.objet(new String(r.corps(in, 65536), "UTF-8"));
            // comme l'appli officielle : on ne croit l'empreinte annoncée que si le certificat la prouve
            if (empreinteClient != null && empreinteClient.equalsIgnoreCase(Json.texte(m, "fingerprint", ""))) voir(ip, m, empreinteClient);
            repondre(out, 200, info(false));
        } else if (ch.equals("prepare-upload") && r.methode.equals("POST")) {
            preparer(r, in, out, ip, empreinteClient);
        } else if (ch.equals("upload") && r.methode.equals("POST")) {
            recevoir(r, in, out, ip);
        } else if (ch.equals("cancel") && r.methode.equals("POST")) {
            r.ignorerCorps(in);
            synchronized (verrou) {
                Session se = session;
                if (se != null && se.id.equals(r.q.get("sessionId")) && se.ip.equals(ip)) {
                    noter(se.alias + " a annulé l'envoi.");
                    finirSession();
                }
            }
            repondre(out, 200, null);
        } else {
            r.ignorerCorps(in);
            repondre(out, 404, null);
        }
    }

    private void preparer(Requete r, InputStream in, OutputStream out, String ip, String empreinteClient) throws Exception {
        byte[] b = r.corps(in, 4 * 1024 * 1024);
        String p = pin;
        if (p != null) {
            synchronized (essaisPin) {
                Integer n = essaisPin.get(ip);
                if (n != null && n >= 5) { repondre(out, 429, msg("Trop de codes PIN faux")); return; }
                if (!p.equals(r.q.get("pin"))) {
                    if (r.q.containsKey("pin")) essaisPin.put(ip, n == null ? 1 : n + 1);
                    repondre(out, 401, msg("PIN requis"));
                    return;
                }
                essaisPin.remove(ip);
            }
        }
        if (!ecriture) { repondre(out, 403, msg("Réception désactivée")); return; }
        Map<String, Object> m;
        try { m = Json.objet(new String(b, "UTF-8")); } catch (RuntimeException e) { repondre(out, 400, msg("Corps invalide")); return; }
        Map<String, Object> info = Json.sous(m, "info"), fichiers = Json.sous(m, "files");
        if (fichiers == null || fichiers.isEmpty()) { repondre(out, 400, msg("Aucun fichier")); return; }
        if (empreinteClient != null && !empreinteClient.equalsIgnoreCase(Json.texte(info, "fingerprint", ""))) {
            repondre(out, 403, msg("L'empreinte ne correspond pas au certificat"));
            return;
        }
        String alias = Json.texte(info, "alias", ip);
        Demande d;
        synchronized (verrou) {
            Session se = session;
            if (se != null && System.currentTimeMillis() - se.activite > 60000) { finirSession(); se = null; }   // envoyeur disparu
            if (se != null || demande != null) { repondre(out, 409, msg("Occupé par un autre envoi")); return; }
            d = new Demande(UUID.randomUUID().toString(), alias, ip);
            for (Object o : fichiers.values()) {
                if (!(o instanceof Map)) continue;
                @SuppressWarnings("unchecked") Map<String, Object> f = (Map<String, Object>) o;
                d.fichiers.add(f);
                d.total += Json.nombre(f, "size", 0);
            }
            if (d.total < 0 || dossier.getUsableSpace() - d.total < ServeurWeb.GARDE) { repondre(out, 500, msg("Plus assez de place")); return; }
            demande = d;
            if (accordAuto) d.accord = Boolean.TRUE;
            else noter(alias + " veut t'envoyer " + d.fichiers.size() + " fichier(s) : à accepter ou refuser.");
            long fin = System.currentTimeMillis() + attenteAccordMs;
            while (d.accord == null && tourne) {
                long reste = fin - System.currentTimeMillis();
                if (reste <= 0) break;
                verrou.wait(reste);
            }
            if (!Boolean.TRUE.equals(d.accord)) {
                demande = null;
                noter(d.accord == null ? "demande de " + alias + " expirée sans réponse." : "envoi de " + alias + " refusé.");
                repondre(out, 403, msg("Refusé"));
                return;
            }
            Session se2 = new Session(d.session, ip, alias);
            Map<String, Object> jetons = new LinkedHashMap<String, Object>();
            for (Map<String, Object> f : d.fichiers) {
                String id = Json.texte(f, "id", null);
                if (id == null) continue;
                String j = UUID.randomUUID().toString();
                se2.fichiers.put(id, f);
                se2.jetons.put(id, j);
                jetons.put(id, j);
            }
            demande = null;
            if (jetons.isEmpty()) { repondre(out, 204, null); return; }
            session = se2;
            Map<String, Object> rep = new LinkedHashMap<String, Object>();
            rep.put("sessionId", se2.id);
            rep.put("files", jetons);
            noter("réception acceptée depuis " + alias + ".");
            repondre(out, 200, rep);
        }
    }

    private void recevoir(Requete r, InputStream in, OutputStream out, String ip) throws Exception {
        String sid = r.q.get("sessionId"), fid = r.q.get("fileId"), jeton = r.q.get("token");
        if (sid == null || fid == null || jeton == null) { r.ignorerCorps(in); repondre(out, 400, msg("Paramètres manquants")); return; }
        Session se;
        Map<String, Object> f;
        synchronized (verrou) {
            se = session;
            if (se == null || !se.id.equals(sid)) { r.ignorerCorps(in); repondre(out, se == null ? 403 : 409, msg("Session inconnue")); return; }
            if (!se.ip.equals(ip) || !jeton.equals(se.jetons.get(fid))) { r.ignorerCorps(in); repondre(out, 403, msg("Jeton ou adresse invalide")); return; }
            f = se.fichiers.get(fid);
            se.activite = System.currentTimeMillis();
        }
        String nom = nomSur(Json.texte(f, "fileName", "fichier"));
        File partiel = new File(dossier, ".localsend-" + fid + ".partiel");
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        final Historique.Ligne h = Historique.debut(Historique.RECU, nom, Json.nombre(f, "size", -1), se.alias);
        OutputStream o = new BufferedOutputStream(new FileOutputStream(partiel), 65536) { public synchronized void write(byte[] b, int d, int k) throws IOException { super.write(b, d, k); h.avance(k); } };
        long n;
        try { n = r.copierCorps(in, o, md, se); } catch (IOException e) { h.clore("Interrompu"); o.close(); partiel.delete(); throw e; }
        o.close();
        String attendu = Json.texte(f, "sha256", null);
        if (attendu != null && !attendu.equalsIgnoreCase(hex(md.digest()))) {
            partiel.delete(); h.clore("Arrivé abîmé");
            noter(nom + " : arrivé abîmé (SHA-256 différent), rejeté.");
            terminerFichier(se, fid, false);
            repondre(out, 422, msg("Empreinte SHA-256 différente"));
            return;
        }
        File cible = unique(nom);
        if (!partiel.renameTo(cible)) { partiel.delete(); h.clore("Écriture impossible"); repondre(out, 500, msg("Écriture impossible")); return; }
        h.fini(cible.getName()); recus++;
        noter("reçu de " + se.alias + " : " + cible.getName() + " (" + n + " octets).");
        terminerFichier(se, fid, true);
        repondre(out, 200, null);
    }

    /** Un fichier est traité (reçu ou rejeté) : quand tous le sont, la session se libère. */
    private void terminerFichier(Session se, String fid, boolean reussi) {
        synchronized (verrou) {
            se.finis.put(fid, reussi);
            if (session == se && se.finis.size() >= se.jetons.size()) finirSession();
        }
    }

    private static String nomSur(String n) {
        n = n.replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1).trim();
        if (n.isEmpty() || n.equals(".") || n.equals("..")) n = "fichier";
        if (n.startsWith(".")) n = "_" + n.substring(1);
        return n;
    }

    private synchronized File unique(String nom) {
        File c = new File(dossier, nom);
        String base = nom, ext = "";
        int p = nom.lastIndexOf('.');
        if (p > 0) { base = nom.substring(0, p); ext = nom.substring(p); }
        for (int k = 1; c.exists(); k++) c = new File(dossier, base + " (" + k + ")" + ext);
        return c;
    }

    private static Map<String, Object> msg(String m) {
        Map<String, Object> r = new LinkedHashMap<String, Object>();
        r.put("message", m);
        return r;
    }

    private static void repondre(OutputStream out, int code, Map<String, Object> corps) throws IOException {
        byte[] b = corps == null ? new byte[0] : Json.ecrire(corps).getBytes("UTF-8");
        String texte;
        switch (code) {
            case 200: texte = "OK"; break;
            case 204: texte = "No Content"; break;
            case 400: texte = "Bad Request"; break;
            case 401: texte = "Unauthorized"; break;
            case 403: texte = "Forbidden"; break;
            case 404: texte = "Not Found"; break;
            case 409: texte = "Conflict"; break;
            case 422: texte = "Unprocessable Entity"; break;
            case 429: texte = "Too Many Requests"; break;
            default: texte = "Error";
        }
        StringBuilder h = new StringBuilder();
        h.append("HTTP/1.1 ").append(code).append(' ').append(texte).append("\r\n");
        if (code != 204) {
            if (corps != null) h.append("Content-Type: application/json\r\n");
            h.append("Content-Length: ").append(b.length).append("\r\n");
        }
        h.append("\r\n");
        out.write(h.toString().getBytes("UTF-8"));
        if (code != 204) out.write(b);
    }

    /** Une requête HTTP/1.1 : ligne, en-têtes, corps à longueur fixe ou découpé (chunked). */
    private static final class Requete {
        String methode, chemin;
        final Map<String, String> q = new HashMap<String, String>();
        long longueur = -1;
        boolean decoupe, fermer;

        static Requete lire(InputStream in) throws IOException {
            String l = ligne(in);
            while (l != null && l.isEmpty()) l = ligne(in);
            if (l == null) return null;
            String[] p = l.split(" ");
            if (p.length < 2) throw new IOException("Requête invalide");
            Requete r = new Requete();
            r.methode = p[0];
            String cible = p[1];
            int k = cible.indexOf('?');
            r.chemin = k < 0 ? cible : cible.substring(0, k);
            if (k >= 0) {
                for (String kv : cible.substring(k + 1).split("&")) {
                    if (kv.isEmpty()) continue;
                    int e = kv.indexOf('=');
                    r.q.put(URLDecoder.decode(e < 0 ? kv : kv.substring(0, e), "UTF-8"),
                            e < 0 ? "" : URLDecoder.decode(kv.substring(e + 1), "UTF-8"));
                }
            }
            r.fermer = p.length > 2 && p[2].equals("HTTP/1.0");
            String h;
            while ((h = ligne(in)) != null && !h.isEmpty()) {
                int c = h.indexOf(':');
                if (c < 0) continue;
                String nom = h.substring(0, c).trim().toLowerCase(Locale.ROOT), v = h.substring(c + 1).trim();
                if (nom.equals("content-length")) r.longueur = Long.parseLong(v);
                else if (nom.equals("transfer-encoding") && v.toLowerCase(Locale.ROOT).contains("chunked")) r.decoupe = true;
                else if (nom.equals("connection")) r.fermer = v.equalsIgnoreCase("close");
            }
            return r;
        }

        static String ligne(InputStream in) throws IOException {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            int c;
            while ((c = in.read()) >= 0) {
                if (c == '\n') break;
                if (c != '\r') b.write(c);
                if (b.size() > 16384) throw new IOException("Ligne trop longue");
            }
            if (c < 0 && b.size() == 0) return null;
            return b.toString("UTF-8");
        }

        byte[] corps(InputStream in, int max) throws IOException {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            copierCorps(in, o, null, null);
            if (o.size() > max) throw new IOException("Corps trop gros");
            return o.toByteArray();
        }

        void ignorerCorps(InputStream in) throws IOException {
            copierCorps(in, new OutputStream() { public void write(int b) { } public void write(byte[] b, int o, int n) { } }, null, null);
        }

        long copierCorps(InputStream in, OutputStream o, MessageDigest md, Session se) throws IOException {
            byte[] b = new byte[65536];
            long total = 0;
            if (decoupe) {
                while (true) {
                    String t = ligne(in);
                    if (t == null) throw new IOException("Coupé");
                    int sc = t.indexOf(';');
                    long n = Long.parseLong((sc < 0 ? t : t.substring(0, sc)).trim(), 16);
                    if (n == 0) { while ((t = ligne(in)) != null && !t.isEmpty()) { } break; }
                    total += copier(in, o, md, n, b, se);
                    ligne(in);
                }
            } else if (longueur > 0) {
                total = copier(in, o, md, longueur, b, se);
            }
            return total;
        }

        private static long copier(InputStream in, OutputStream o, MessageDigest md, long n, byte[] b, Session se) throws IOException {
            long reste = n;
            while (reste > 0) {
                int k = in.read(b, 0, (int) Math.min(b.length, reste));
                if (k < 0) throw new IOException("Coupé");
                o.write(b, 0, k);
                if (md != null) md.update(b, 0, k);
                reste -= k;
                if (se != null) se.activite = System.currentTimeMillis();
            }
            return n;
        }
    }

    /** Type MIME d'après l'extension, sans android.webkit.MimeTypeMap (essais hors Android). */
    static final class FournisseurType {
        static String type(String nom) {
            String n = nom.toLowerCase(Locale.ROOT);
            String[][] t = {
                {".jpg", "image/jpeg"}, {".jpeg", "image/jpeg"}, {".png", "image/png"}, {".gif", "image/gif"},
                {".webp", "image/webp"}, {".heic", "image/heic"}, {".mp4", "video/mp4"}, {".mov", "video/quicktime"},
                {".mp3", "audio/mpeg"}, {".m4a", "audio/mp4"}, {".pdf", "application/pdf"}, {".txt", "text/plain"},
                {".csv", "text/csv"}, {".zip", "application/zip"}, {".apk", "application/vnd.android.package-archive"},
                {".xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"},
                {".docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"},
                {".dxf", "image/vnd.dxf"}, {".step", "model/step"}, {".stp", "model/step"}
            };
            for (String[] x : t) if (n.endsWith(x[0])) return x[1];
            return "application/octet-stream";
        }
    }
}
