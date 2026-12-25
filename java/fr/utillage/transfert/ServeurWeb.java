package fr.utillage.transfert;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Petit serveur web de dépannage, à côté du serveur FTP : il sert une page unique où
 * l'on dépose et récupère des fichiers depuis n'importe quel navigateur. C'est ce qui
 * rend le code QR utile — en face, il n'y a rien à installer.
 *
 * Écrit sans dépendance Android pour pouvoir être essayé sur un poste de travail
 * (voir la méthode main en fin de fichier).
 */
public class ServeurWeb {

    private static final Charset UTF8 = Charset.forName("UTF-8");

    private final File racine;
    private final int port;
    private final boolean ecriture;
    private final ServeurFtp.Journal journal;

    private ServerSocket ecoute;
    private volatile boolean tourne;
    private volatile int recus, envoyes;

    public ServeurWeb(File racine, int port, boolean ecriture, ServeurFtp.Journal journal) {
        this.racine = racine;
        this.port = port;
        this.ecriture = ecriture;
        this.journal = journal;
    }

    public boolean tourne() { return tourne; }
    public int port() { return ecoute != null ? ecoute.getLocalPort() : port; }
    public int recus() { return recus; }
    public int envoyes() { return envoyes; }

    private final java.util.Map<String, Long> vus = new java.util.HashMap<String, Long>();
    private void vu(Socket s) { synchronized (vus) { vus.put(s.getInetAddress().getHostAddress(), System.currentTimeMillis()); } }
    /** Appareils qui ont la page ouverte : ils relisent la liste toutes les 2 s (10 s si l'onglet est caché). */
    public int connectes() {
        int n = 0; long t = System.currentTimeMillis();
        synchronized (vus) { for (Long v : vus.values()) if (t - v < 15000) n++; }
        return n;
    }

    private void note(String t) {
        if (journal != null) { try { journal.ligne(t); } catch (Exception ignore) { } }
    }

    public synchronized void demarrer() throws IOException {
        if (tourne) return;
        if (!racine.exists() && !racine.mkdirs()) throw new IOException("Dossier inaccessible");
        ecoute = new ServerSocket();
        ecoute.setReuseAddress(true);
        ecoute.bind(new InetSocketAddress((InetAddress) null, port), 16);
        tourne = true;
        Thread t = new Thread(new Runnable() { public void run() { boucle(); } }, "web-ecoute");
        t.setDaemon(true);
        t.start();
    }

    public synchronized void arreter() {
        tourne = false;
        try { if (ecoute != null) ecoute.close(); } catch (Exception ignore) { }
    }

    private void boucle() {
        while (tourne) {
            try {
                final Socket s = ecoute.accept();
                s.setSoTimeout(600000);
                Thread t = new Thread(new Runnable() { public void run() { servir(s); } }, "web-client");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (tourne) note("Web : connexion refusée.");
            }
        }
    }

    // ---------- une requête ----------

    private void servir(Socket s) {
        try {
            BufferedInputStream in = new BufferedInputStream(s.getInputStream(), 32768);
            OutputStream out = new BufferedOutputStream(s.getOutputStream(), 32768);
            String ligne = lireLigne(in);
            if (ligne == null) return;
            String[] m = ligne.split(" ");
            if (m.length < 2) return;
            String methode = m[0], chemin = m[1];
            long taille = 0;
            String typeContenu = "";
            String h;
            while ((h = lireLigne(in)) != null && !h.isEmpty()) {
                String b = h.toLowerCase(Locale.US);
                if (b.startsWith("content-length:")) {
                    try { taille = Long.parseLong(h.substring(15).trim()); } catch (Exception ignore) { }
                } else if (b.startsWith("content-type:")) {
                    typeContenu = h.substring(13).trim();
                }
            }

            if ("GET".equals(methode) && (chemin.equals("/") || chemin.startsWith("/?"))) {
                byte[] page = page().getBytes(UTF8);
                vu(s);
                entete(out, "200 OK", "text/html; charset=utf-8", page.length, null);
                out.write(page);
            } else if ("GET".equals(methode) && chemin.startsWith("/liste.json")) {
                vu(s);
                byte[] l = liste().getBytes(UTF8);
                entete(out, "200 OK", "application/json; charset=utf-8", l.length, null);
                out.write(l);
            } else if ("GET".equals(methode) && chemin.startsWith("/f/")) {
                File f = new File(racine, nomSur(decoder(chemin.substring(3))));
                if (!f.isFile()) { erreur(out, "404 Not Found", "Fichier introuvable."); }
                else {
                    entete(out, "200 OK", "application/octet-stream", f.length(),
                            "attachment; filename*=UTF-8''" + encoder(f.getName()));
                    InputStream fi = new FileInputStream(f);
                    byte[] buf = new byte[32768];
                    int n;
                    while ((n = fi.read(buf)) > 0) out.write(buf, 0, n);
                    fi.close();
                    envoyes++;
                    note("Web : " + f.getName() + " téléchargé.");
                }
            } else if ("POST".equals(methode) && chemin.startsWith("/envoi")) {
                if (!ecriture) { erreur(out, "403 Forbidden", "Le partage est en lecture seule."); }
                else {
                    int k = recevoir(in, typeContenu, taille);
                    byte[] page = ("<!doctype html><meta charset=utf-8><meta http-equiv=refresh content='1;url=/'>"
                            + "<body style=\"font:16px system-ui;padding:24px\">" + k + " fichier(s) reçu(s). Retour…</body>").getBytes(UTF8);
                    entete(out, "200 OK", "text/html; charset=utf-8", page.length, null);
                    out.write(page);
                }
            } else {
                erreur(out, "404 Not Found", "Page inconnue.");
            }
            out.flush();
        } catch (Exception e) {
            // connexion coupée en cours de route : rien à faire
        } finally {
            try { s.close(); } catch (Exception ignore) { }
        }
    }

    private void entete(OutputStream o, String etat, String type, long taille, String disposition) throws IOException {
        StringBuilder b = new StringBuilder();
        b.append("HTTP/1.1 ").append(etat).append("\r\n");
        b.append("Content-Type: ").append(type).append("\r\n");
        if (taille >= 0) b.append("Content-Length: ").append(taille).append("\r\n");
        if (disposition != null) b.append("Content-Disposition: ").append(disposition).append("\r\n");
        b.append("Cache-Control: no-store\r\nConnection: close\r\n\r\n");
        o.write(b.toString().getBytes(UTF8));
    }

    private void erreur(OutputStream o, String etat, String texte) throws IOException {
        byte[] c = ("<!doctype html><meta charset=utf-8><body style=\"font:16px system-ui;padding:24px\">" + texte + "</body>").getBytes(UTF8);
        entete(o, etat, "text/html; charset=utf-8", c.length, null);
        o.write(c);
    }

    /** Lit une ligne terminée par CRLF, sans tampon de caractères (les octets suivants restent intacts). */
    private static String lireLigne(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') b.write(c);
            if (b.size() > 8192) break;
        }
        if (c == -1 && b.size() == 0) return null;
        return new String(b.toByteArray(), UTF8);
    }

    // ---------- réception multipart ----------

    private int recevoir(InputStream in, String typeContenu, long taille) throws IOException {
        int p = typeContenu.toLowerCase(Locale.US).indexOf("boundary=");
        if (p < 0) return 0;
        String sep = typeContenu.substring(p + 9).trim();
        if (sep.startsWith("\"")) sep = sep.substring(1, sep.length() - 1);
        byte[] marque = ("\r\n--" + sep).getBytes(UTF8);
        // la première frontière n'est pas précédée d'un saut de ligne : on la consomme à la main
        lireLigne(in);
        int k = 0;
        while (true) {
            String nom = null;
            String h;
            while ((h = lireLigne(in)) != null && !h.isEmpty()) {
                String b = h.toLowerCase(Locale.US);
                if (b.startsWith("content-disposition:")) {
                    int a = b.indexOf("filename=\"");
                    if (a >= 0) {
                        int f = h.indexOf('"', a + 10);
                        if (f > 0) nom = h.substring(a + 10, f);
                    }
                }
            }
            if (h == null) break;
            File cible = nom == null || nom.trim().isEmpty() ? null : libre(nomSur(nom));
            File tmp = cible == null ? null : new File(racine, "." + cible.getName() + ".partiel");
            OutputStream o = tmp == null ? null : new BufferedOutputStream(new FileOutputStream(tmp), 32768);
            boolean[] c = {false};
            boolean fin = finDePartie(in, marque, o, c);
            if (o != null) { o.close(); if (c[0]) { tmp.delete(); note("Web : envoi de " + cible.getName() + " interrompu, rien gardé."); break; } if (!tmp.renameTo(cible)) break; k++; recus++; note("Web : " + cible.getName() + " reçu (" + cible.length() + " octets)."); }
            if (fin) break;
        }
        return k;
    }

    /**
     * Recopie le corps d'une partie jusqu'à la frontière suivante, en flux.
     * Renvoie true si c'était la dernière partie.
     */
    private boolean finDePartie(InputStream in, byte[] marque, OutputStream o, boolean[] coupe) throws IOException {
        byte[] fenetre = new byte[marque.length];
        int rempli = 0;
        while (true) {
            int c = in.read();
            if (c == -1) { coupe[0] = true; return true; }
            if (rempli < marque.length) {
                fenetre[rempli++] = (byte) c;
            } else {
                if (o != null) o.write(fenetre[0]);
                System.arraycopy(fenetre, 1, fenetre, 0, marque.length - 1);
                fenetre[marque.length - 1] = (byte) c;
            }
            if (rempli == marque.length && Arrays.equals(fenetre, marque)) {
                int a = in.read(), b = in.read();      // « -- » pour la dernière, CRLF sinon
                return a == '-' && b == '-';
            }
        }
    }

    private File libre(String nom) {
        File f = new File(racine, nom);
        int p = nom.lastIndexOf('.');
        for (int k = 1; f.exists() && k < 500; k++)
            f = new File(racine, p > 0 ? nom.substring(0, p) + " (" + k + ")" + nom.substring(p) : nom + " (" + k + ")");
        return f;
    }

    /** Ne garde que le nom du fichier, jamais un chemin : on ne sort pas du dossier partagé. */
    static String nomSur(String nom) {
        String n = nom.replace('\\', '/');
        int b = n.lastIndexOf('/');
        if (b >= 0) n = n.substring(b + 1);
        n = n.replaceAll("[\\x00-\\x1f:*?\"<>|]", "_").trim();
        if (n.isEmpty() || ".".equals(n) || "..".equals(n)) n = "fichier-" + System.currentTimeMillis();
        return n;
    }

    static String decoder(String s) {
        StringBuilder b = new StringBuilder();
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) {
                try { o.write(Integer.parseInt(s.substring(i + 1, i + 3), 16)); i += 2; continue; }
                catch (Exception ignore) { }
            }
            if (c == '+') { o.write(' '); continue; }
            byte[] u = String.valueOf(c).getBytes(UTF8);
            o.write(u, 0, u.length);
        }
        b.append(new String(o.toByteArray(), UTF8));
        return b.toString();
    }

    static String encoder(String s) {
        StringBuilder b = new StringBuilder();
        byte[] u = s.getBytes(UTF8);
        for (byte x : u) {
            int v = x & 255;
            if ((v >= 'a' && v <= 'z') || (v >= 'A' && v <= 'Z') || (v >= '0' && v <= '9') || v == '.' || v == '-' || v == '_') b.append((char) v);
            else b.append('%').append(String.format("%02X", v));
        }
        return b.toString();
    }

    private static String echapper(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String taille(long o) {
        if (o < 1024) return o + " o";
        if (o < 1048576) return String.format(Locale.FRANCE, "%.1f ko", o / 1024.0);
        if (o < 1073741824) return String.format(Locale.FRANCE, "%.1f Mo", o / 1048576.0);
        return String.format(Locale.FRANCE, "%.2f Go", o / 1073741824.0);
    }

    // ---------- la page ----------

    /** Fichiers complets, le plus récent en premier. Les copies en cours (nom en « . ») ne se voient pas. */
    private List<File> fichiers() {
        File[] l = racine.listFiles();
        List<File> r = new ArrayList<File>();
        if (l != null) for (File f : l) if (f.isFile() && !f.getName().startsWith(".")) r.add(f);
        java.util.Collections.sort(r, new java.util.Comparator<File>() {
            public int compare(File a, File b) { return Long.compare(b.lastModified(), a.lastModified()); }
        });
        return r;
    }

    /** La liste, relue toutes les 2 s par la page : rien à actualiser à la main. */
    private String liste() {
        StringBuilder b = new StringBuilder("{\"ecriture\":").append(ecriture).append(",\"fichiers\":[");
        boolean un = true;
        for (File f : fichiers()) {
            if (!un) b.append(',');
            un = false;
            b.append("{\"nom\":\"").append(json(f.getName())).append("\",\"taille\":").append(f.length())
             .append(",\"date\":").append(f.lastModified()).append('}');
        }
        return b.append("]}").toString();
    }

    private static String json(String t) {
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < t.length(); k++) {
            char c = t.charAt(k);
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 32) b.append(String.format(Locale.US, "\\u%04x", (int) c));
            else b.append(c);
        }
        return b.toString();
    }

    private String page() {
        StringBuilder l = new StringBuilder();
        for (File f : fichiers())
            l.append("<li><a href=\"/f/").append(encoder(f.getName())).append("\" download>")
             .append(echapper(f.getName())).append("</a><span>").append(taille(f.length())).append("</span></li>");
        return PAGE.replace("%LISTE%", l.toString()).replace("%FERME%", ecriture ? "" : " hidden");
    }

    // Marche sans JavaScript (formulaire et liste simples) ; avec, tout se met à jour seul.
    private static final String PAGE =
            "<!doctype html><html lang=fr><head><meta charset=utf-8><meta name=viewport content=\"width=device-width,initial-scale=1\"><title>Fichiers du téléphone</title><style>\n"
            + ":root{color-scheme:light dark;--f:#fff0f1;--c:#fff;--t:#2b0d22;--d:#5f4557;--l:#d9ced5;--a:#cf0f3c;--o:#a40c30}\n"
            + "@media (prefers-color-scheme:dark){:root{--f:#1f0a19;--c:#33152a;--t:#fff1ec;--d:#dcc3cf;--l:#6d4a60;--o:#ff9db0}}\n"
            + "*{box-sizing:border-box}[hidden]{display:none!important}body{margin:0;background:var(--f);color:var(--t);font:17px/1.5 system-ui,-apple-system,Segoe UI,Roboto,sans-serif}\n"
            + "main{max-width:880px;margin:0 auto;padding:40px 24px}h1{font-size:34px;line-height:1.1;letter-spacing:-.02em;margin:0}\n"
            + "#e{color:var(--d);margin:8px 0 32px}#e::before{content:\"\";display:inline-block;width:10px;height:10px;border-radius:5px;background:#2f9d5a;margin-right:8px}#e.non::before{background:#b8322b}\n"
            + ".z{display:block;border:2px dashed var(--l);border-radius:24px;background:var(--c);padding:32px 24px;text-align:center;cursor:pointer;margin-bottom:32px;transition:border-color .2s,transform .2s}\n"
            + ".z.sur{border-color:var(--a);transform:scale(1.01)}.z b{display:block;font-size:20px;margin-bottom:4px}.z span{color:var(--d)}\n"
            + ".z input{margin:16px auto 0;display:block;max-width:100%}.js .z input{position:absolute;opacity:0;width:1px;height:1px}.js .z:focus-within{outline:3px solid var(--a);outline-offset:3px}\n"
            + "button,.bt{display:inline-block;min-height:48px;border:0;border-radius:14px;background:var(--a);color:#fff;font:600 17px/48px system-ui,sans-serif;padding:0 24px;cursor:pointer;margin-top:16px}.js button{display:none}form .bt{display:none}.js .bt{display:table;margin:16px auto 0}\n"
            + "#p{list-style:none;padding:0;margin:0 0 24px}#p li{padding:8px 0}#p i{display:block;height:6px;border-radius:3px;background:var(--l);overflow:hidden;margin-top:4px}#p i::after{content:\"\";display:block;height:100%;width:var(--p,0%);background:var(--a)}\n"
            + "h2{font-size:22px;margin:0 0 8px}ul{list-style:none;margin:0;padding:0}#l li{display:flex;align-items:center;border-top:1px solid var(--l);min-height:56px}\n"
            + "#l a{flex:1;min-width:0;padding:14px 0;color:var(--t);font-weight:600;text-decoration:none;overflow-wrap:anywhere}#l a:hover{color:var(--o);text-decoration:underline}#l span{color:var(--d);margin-left:16px;white-space:nowrap}\n"
            + "#l .n a::after{content:\"nouveau\";font-size:13px;background:#ffb384;color:#2b0d22;border-radius:10px;padding:2px 8px;margin-left:8px}#v{color:var(--d)}\n"
            + "@media (prefers-reduced-motion:reduce){*{transition:none!important}}\n"
            + "</style></head><body><main><h1>Fichiers du téléphone</h1><p id=e>Connecté au téléphone</p>\n"
            + "<form method=post action=/envoi enctype=multipart/form-data%FERME%><label class=z id=z><b>Dépose tes fichiers ici</b><span>Ils arrivent directement sur le téléphone.</span><input type=file name=f id=f multiple required><span class=bt style=\"color:#fff\">Choisir des fichiers</span><button>Envoyer</button></label></form>\n"
            + "<ul id=p aria-live=polite></ul><h2>À récupérer</h2><ul id=l>%LISTE%</ul><p id=v>Aucun fichier pour l'instant. Ce que tu ajoutes sur le téléphone apparaît ici tout seul.</p></main><script>\n"
            + "(function(){var d=document,$=function(i){return d.getElementById(i)},vus=null,avant='';d.documentElement.className='js';\n"
            + "function t(n){return n<1024?n+' o':n<1048576?Math.round(n/1024)+' Ko':n<1073741824?(n/1048576).toFixed(1).replace('.',',')+' Mo':(n/1073741824).toFixed(2).replace('.',',')+' Go'}\n"
            + "function etat(ok){$('e').className=ok?'':'non';$('e').textContent=ok?'Connecté au téléphone':'Partage arrêté sur le téléphone. La page reprendra toute seule.'}\n"
            + "function liste(j){var s=JSON.stringify(j.fichiers);if(s===avant)return;avant=s;var u=$('l'),n={};u.textContent='';j.fichiers.forEach(function(f){var k=f.nom+f.date,li=d.createElement('li'),a=d.createElement('a'),o=d.createElement('span');n[k]=1;if(vus&&!vus[k])li.className='n';a.href='/f/'+encodeURIComponent(f.nom);a.download=f.nom;a.textContent=f.nom;o.textContent=t(f.taille);li.appendChild(a);li.appendChild(o);u.appendChild(li)});vus=vus||n;$('v').hidden=j.fichiers.length>0}\n"
            + "function lire(){var x=new XMLHttpRequest();x.open('GET','/liste.json');x.timeout=5000;x.onload=function(){try{liste(JSON.parse(x.responseText));etat(true)}catch(e){etat(false)}suite()};x.onerror=x.ontimeout=function(){etat(false);suite()};x.send()}\n"
            + "var m;function suite(){clearTimeout(m);m=setTimeout(lire,d.hidden?10000:2000)}d.addEventListener('visibilitychange',function(){if(!d.hidden){clearTimeout(m);lire()}});\n"
            + "var file=[],occupe=false;function envoyer(L){[].forEach.call(L,function(f){var li=d.createElement('li'),b=d.createElement('i'),s=d.createElement('span');s.textContent=f.name+' : en attente';li.appendChild(s);li.appendChild(b);$('p').appendChild(li);file.push([f,li,s,b])});un()}\n"
            + "function un(){if(occupe||!file.length)return;occupe=true;var q=file.shift(),f=q[0],x=new XMLHttpRequest(),F=new FormData();F.append('f',f,f.name);x.open('POST','/envoi');x.upload.onprogress=function(e){var p=Math.round(e.loaded/e.total*100);q[3].style.setProperty('--p',p+'%');q[2].textContent=f.name+' : '+p+' %'};\n"
            + "function fin(ok){occupe=false;q[2].textContent=f.name+(ok?' : arrivé sur le téléphone':\" : l'envoi n'a pas abouti, recommence\");if(ok)setTimeout(function(){q[1].remove()},4000);clearTimeout(m);lire();un()}x.onload=function(){fin(x.status===200)};x.onerror=function(){fin(false)};x.send(F)}\n"
            + "$('f').onchange=function(){envoyer(this.files);this.value=''};var z=$('z');['dragenter','dragover'].forEach(function(n){d.addEventListener(n,function(e){e.preventDefault();z.className='z sur'})});['dragleave','drop'].forEach(function(n){d.addEventListener(n,function(e){e.preventDefault();if(n==='drop'||!e.relatedTarget)z.className='z'})});d.addEventListener('drop',function(e){if(e.dataTransfer.files.length&&!z.parentNode.hidden)envoyer(e.dataTransfer.files)});lire()})();\n"
            + "</script></body></html>\n";

    // ---------- essai depuis un poste de travail ----------

    /** java fr.utillage.transfert.ServeurWeb &lt;dossier&gt; [port] */
    public static void main(String[] args) throws Exception {
        File d = new File(args.length > 0 ? args[0] : ".");
        int p = args.length > 1 ? Integer.parseInt(args[1]) : 8080;
        ServeurWeb s = new ServeurWeb(d, p, true, new ServeurFtp.Journal() {
            public void ligne(String t) { System.out.println("[web] " + t); }
        });
        s.demarrer();
        System.out.println("Pret sur " + s.port() + ", dossier " + d.getAbsolutePath());
        Thread.sleep(Long.MAX_VALUE);
    }
}
