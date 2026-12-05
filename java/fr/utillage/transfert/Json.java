package fr.utillage.transfert;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lecture et écriture JSON minimales, sans dépendance (org.json n'existe pas hors Android).
 * Objets → LinkedHashMap, tableaux → ArrayList, nombres → Long ou Double, booléens, null.
 */
public final class Json {

    private Json() { }

    // ---------- écriture ----------

    public static String ecrire(Object o) {
        StringBuilder s = new StringBuilder();
        ecrire(s, o);
        return s.toString();
    }

    @SuppressWarnings("unchecked")
    private static void ecrire(StringBuilder s, Object o) {
        if (o == null) s.append("null");
        else if (o instanceof String) chaine(s, (String) o);
        else if (o instanceof Boolean || o instanceof Integer || o instanceof Long) s.append(o);
        else if (o instanceof Number) {
            double d = ((Number) o).doubleValue();
            if (d == Math.rint(d) && Math.abs(d) < 1e15) s.append((long) d); else s.append(d);
        } else if (o instanceof Map) {
            s.append('{');
            boolean premier = true;
            for (Map.Entry<String, Object> e : ((Map<String, Object>) o).entrySet()) {
                if (!premier) s.append(',');
                premier = false;
                chaine(s, e.getKey());
                s.append(':');
                ecrire(s, e.getValue());
            }
            s.append('}');
        } else if (o instanceof List) {
            s.append('[');
            boolean premier = true;
            for (Object x : (List<Object>) o) {
                if (!premier) s.append(',');
                premier = false;
                ecrire(s, x);
            }
            s.append(']');
        } else chaine(s, o.toString());
    }

    private static void chaine(StringBuilder s, String t) {
        s.append('"');
        for (int k = 0; k < t.length(); k++) {
            char c = t.charAt(k);
            switch (c) {
                case '"': s.append("\\\""); break;
                case '\\': s.append("\\\\"); break;
                case '\n': s.append("\\n"); break;
                case '\r': s.append("\\r"); break;
                case '\t': s.append("\\t"); break;
                default:
                    if (c < 0x20) s.append(String.format("\\u%04x", (int) c)); else s.append(c);
            }
        }
        s.append('"');
    }

    // ---------- lecture ----------

    public static Object lire(String t) {
        Lecteur l = new Lecteur(t);
        l.blancs();
        Object o = l.valeur();
        l.blancs();
        if (l.p != t.length()) throw new IllegalArgumentException("JSON : caractères en trop à la position " + l.p);
        return o;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> objet(String t) {
        Object o = lire(t);
        if (!(o instanceof Map)) throw new IllegalArgumentException("JSON : objet attendu");
        return (Map<String, Object>) o;
    }

    // accès tolérants
    public static String texte(Map<String, Object> m, String k, String defaut) {
        Object o = m == null ? null : m.get(k);
        return o == null ? defaut : o.toString();
    }

    public static long nombre(Map<String, Object> m, String k, long defaut) {
        Object o = m == null ? null : m.get(k);
        return o instanceof Number ? ((Number) o).longValue() : defaut;
    }

    public static boolean vrai(Map<String, Object> m, String k, boolean defaut) {
        Object o = m == null ? null : m.get(k);
        return o instanceof Boolean ? (Boolean) o : defaut;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> sous(Map<String, Object> m, String k) {
        Object o = m == null ? null : m.get(k);
        return o instanceof Map ? (Map<String, Object>) o : null;
    }

    private static final class Lecteur {
        final String t;
        int p;

        Lecteur(String t) { this.t = t; }

        void blancs() { while (p < t.length() && Character.isWhitespace(t.charAt(p))) p++; }

        IllegalArgumentException erreur(String m) { return new IllegalArgumentException("JSON : " + m + " à la position " + p); }

        Object valeur() {
            if (p >= t.length()) throw erreur("fin inattendue");
            char c = t.charAt(p);
            if (c == '{') return objet();
            if (c == '[') return tableau();
            if (c == '"') return chaine();
            if (t.startsWith("true", p)) { p += 4; return Boolean.TRUE; }
            if (t.startsWith("false", p)) { p += 5; return Boolean.FALSE; }
            if (t.startsWith("null", p)) { p += 4; return null; }
            return nombre();
        }

        Map<String, Object> objet() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            p++;
            blancs();
            if (p < t.length() && t.charAt(p) == '}') { p++; return m; }
            while (true) {
                blancs();
                if (p >= t.length() || t.charAt(p) != '"') throw erreur("clé attendue");
                String k = chaine();
                blancs();
                if (p >= t.length() || t.charAt(p) != ':') throw erreur("« : » attendu");
                p++;
                blancs();
                m.put(k, valeur());
                blancs();
                if (p >= t.length()) throw erreur("fin inattendue");
                char c = t.charAt(p++);
                if (c == '}') return m;
                if (c != ',') throw erreur("« , » ou « } » attendu");
            }
        }

        List<Object> tableau() {
            List<Object> l = new ArrayList<Object>();
            p++;
            blancs();
            if (p < t.length() && t.charAt(p) == ']') { p++; return l; }
            while (true) {
                blancs();
                l.add(valeur());
                blancs();
                if (p >= t.length()) throw erreur("fin inattendue");
                char c = t.charAt(p++);
                if (c == ']') return l;
                if (c != ',') throw erreur("« , » ou « ] » attendu");
            }
        }

        String chaine() {
            StringBuilder s = new StringBuilder();
            p++;
            while (true) {
                if (p >= t.length()) throw erreur("chaîne non fermée");
                char c = t.charAt(p++);
                if (c == '"') return s.toString();
                if (c != '\\') { s.append(c); continue; }
                if (p >= t.length()) throw erreur("échappement incomplet");
                char e = t.charAt(p++);
                switch (e) {
                    case 'n': s.append('\n'); break;
                    case 'r': s.append('\r'); break;
                    case 't': s.append('\t'); break;
                    case 'b': s.append('\b'); break;
                    case 'f': s.append('\f'); break;
                    case 'u':
                        if (p + 4 > t.length()) throw erreur("\\u incomplet");
                        s.append((char) Integer.parseInt(t.substring(p, p + 4), 16));
                        p += 4;
                        break;
                    default: s.append(e);
                }
            }
        }

        Object nombre() {
            int d = p;
            while (p < t.length() && "+-0123456789.eE".indexOf(t.charAt(p)) >= 0) p++;
            String n = t.substring(d, p);
            if (n.isEmpty()) throw erreur("valeur attendue");
            if (n.indexOf('.') < 0 && n.indexOf('e') < 0 && n.indexOf('E') < 0) {
                try { return Long.parseLong(n); } catch (NumberFormatException ignore) { }
            }
            return Double.parseDouble(n);
        }
    }
}
