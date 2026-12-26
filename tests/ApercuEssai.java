import fr.utillage.transfert.Apercu;
import java.awt.*; import java.awt.image.BufferedImage; import java.io.*; import javax.imageio.ImageIO;
/** Dessine des aperçus sur un poste : même contrat que ApercuAndroid. Un « PDF » d'essai a 5 pages ; « protege.pdf » est illisible. */
public class ApercuEssai extends Apercu {
    protected int pages(File f) throws Exception { if (f.getName().startsWith("protege")) throw new SecurityException(); return 5; }
    protected byte[] dessiner(File f, String g, int page, int max) throws Exception {
        if (g.equals("pdf") && page >= pages(f)) return null; BufferedImage i;
        if (g.equals("image")) { BufferedImage s = ImageIO.read(f); if (s == null) return null; double k = Math.min(1, max / (double) Math.max(s.getWidth(), s.getHeight())); int l = (int) (s.getWidth() * k), h = (int) (s.getHeight() * k); i = new BufferedImage(l, h, 1); i.createGraphics().drawImage(s, 0, 0, l, h, null); }
        else { i = new BufferedImage(max * 7 / 10, max, 1); Graphics2D q = i.createGraphics(); q.setColor(Color.WHITE); q.fillRect(0, 0, max, max); q.setColor(Color.BLACK); q.setFont(new Font("Dialog", 0, max / 12)); q.drawString("Page " + (page + 1), max / 12, max / 6); }
        ByteArrayOutputStream o = new ByteArrayOutputStream(); ImageIO.write(i, "jpg", o); return o.toByteArray();
    }
}
