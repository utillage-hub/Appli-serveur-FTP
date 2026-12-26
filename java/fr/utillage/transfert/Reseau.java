package fr.utillage.transfert;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.Locale;

/** Qui a le droit de se connecter : le réseau local seulement, jamais la 4G/5G ni un VPN. Sans classe Android. */
final class Reseau {
    private Reseau() { }

    /** Cartes par lesquelles on ne partage rien : téléphonie mobile, VPN, tunnels. */
    static boolean interdite(String carte) {
        String n = carte == null ? "" : carte.toLowerCase(Locale.US);
        for (String p : new String[]{"rmnet", "ccmni", "pdp", "ppp", "tun", "tap", "wwan", "v4-", "clat", "ipsec", "wg", "dummy", "seth", "ccinet"}) if (n.startsWith(p)) return true;
        return false;
    }

    static boolean locale(InetAddress a) {
        if (a == null) return false;
        if (a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress()) return true;
        byte[] b = a.getAddress();
        return b.length == 16 && (b[0] & 0xfe) == 0xfc;     // IPv6 local (fc00::/7)
    }

    /** L'autre bout est sur le réseau local, et la connexion est arrivée par une carte permise. */
    static boolean permise(Socket s) {
        try {
            if (!locale(s.getInetAddress())) return false;
            NetworkInterface n = NetworkInterface.getByInetAddress(s.getLocalAddress());
            return n == null || !interdite(n.getName());
        } catch (Exception e) { return false; }
    }

    /** L'en-tête Host doit être une adresse, pas un nom de site : un site piégé ne peut pas se faire passer pour nous. */
    static boolean hoteCorrect(String h) {
        if (h == null || h.isEmpty()) return true;
        String x = h.trim().toLowerCase(Locale.US);
        if (x.startsWith("[")) return x.matches("\\[[0-9a-f:.%a-z]*\\](:\\d+)?");
        return x.matches("\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?") || x.matches("localhost(:\\d+)?") || x.matches("[a-z0-9-]+\\.local\\.?(:\\d+)?");
    }
}
