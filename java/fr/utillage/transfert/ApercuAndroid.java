package fr.utillage.transfert;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.media.ExifInterface;
import android.media.MediaMetadataRetriever;
import android.os.ParcelFileDescriptor;

import java.io.ByteArrayOutputStream;
import java.io.File;

/** Les aperçus, avec ce qu'Android sait déjà lire : aucune bibliothèque ajoutée. */
final class ApercuAndroid extends Apercu {
    static final ApercuAndroid UN = new ApercuAndroid();

    @Override protected int pages(File f) throws Exception {
        ParcelFileDescriptor d = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
        try { PdfRenderer r = new PdfRenderer(d); try { return r.getPageCount(); } finally { r.close(); } } finally { try { d.close(); } catch (Exception ignore) { } }
    }

    @Override protected byte[] dessiner(File f, String genre, int page, int max) throws Exception {
        Bitmap b = PDF.equals(genre) ? pdf(f, page, max) : VIDEO.equals(genre) ? video(f, max) : photo(f, max); if (b == null) return null;
        ByteArrayOutputStream o = new ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.JPEG, max <= 240 ? 70 : 84, o); b.recycle(); return o.toByteArray();
    }

    private static Bitmap photo(File f, int max) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true; BitmapFactory.decodeFile(f.getPath(), o); if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        int e = 1; while (Math.max(o.outWidth, o.outHeight) / (e * 2) >= max) e *= 2; BitmapFactory.Options p = new BitmapFactory.Options(); p.inSampleSize = e; p.inPreferredConfig = Bitmap.Config.RGB_565;
        Bitmap b = BitmapFactory.decodeFile(f.getPath(), p); if (b == null) return null; int tour = 0;
        try { int x = new ExifInterface(f.getPath()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1); tour = x == 6 ? 90 : x == 3 ? 180 : x == 8 ? 270 : 0; } catch (Exception ignore) { }
        return ajuster(b, max, tour);
    }

    private static Bitmap ajuster(Bitmap b, int max, int tour) {
        float k = Math.min(1f, max / (float) Math.max(b.getWidth(), b.getHeight())); if (k == 1f && tour == 0) return b;
        Matrix m = new Matrix(); m.postScale(k, k); m.postRotate(tour); Bitmap r = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true); if (r != b) b.recycle(); return r;
    }

    private static Bitmap pdf(File f, int page, int max) throws Exception {
        ParcelFileDescriptor d = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
        try { PdfRenderer r = new PdfRenderer(d);
            try { if (page >= r.getPageCount()) return null; PdfRenderer.Page p = r.openPage(page);
                try { float k = max / (float) Math.max(p.getWidth(), p.getHeight()); Bitmap b = Bitmap.createBitmap(Math.max(1, Math.round(p.getWidth() * k)), Math.max(1, Math.round(p.getHeight() * k)), Bitmap.Config.ARGB_8888); b.eraseColor(Color.WHITE); p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY); return b; } finally { p.close(); }
            } finally { r.close(); }
        } finally { try { d.close(); } catch (Exception ignore) { } }
    }

    private static Bitmap video(File f, int max) throws Exception {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try { r.setDataSource(f.getPath()); Bitmap b = r.getFrameAtTime(1000000); return b == null ? null : ajuster(b, max, 0); } finally { try { r.release(); } catch (Exception ignore) { } }
    }
}
