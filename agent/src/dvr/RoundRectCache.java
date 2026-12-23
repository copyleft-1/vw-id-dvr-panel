package dvr35;

import de.vw.mib.graphics.drawable.DrawableManager;
import de.vw.mib.graphics.drawable.image.ImageDrawable;
import de.vw.mib.graphics.image.BufferImage;
import de.vw.mib.graphics.image.ImageFormat;
import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 圆角矩形纹理缓存：每个形状只发一次 ImageDrawable.draw()，角部按解析覆盖率做 1px 抗锯齿，
 * 既保留车机原生那种细腻小圆角，又不把 draw call 拉高到几百条。
 */
final class RoundRectCache {
    private static final int MAX_ENTRIES = 256;
    private static final AtomicInteger IDS = new AtomicInteger(
            100_000_000 + (int) ((System.nanoTime() ^ (long) (Math.random() * 1_000_000_000L)) % 800_000_000L));
    // 原地刷新会不断产生新的进度条宽度键：用 LRU 限制缓存，淘汰时释放旧纹理，避免纹理无限增长
    private final Map<String, ImageDrawable> cache = new LinkedHashMap<String, ImageDrawable>(MAX_ENTRIES, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, ImageDrawable> eldest) {
            if (size() <= MAX_ENTRIES) return false;
            try { if (eldest.getValue() != null) eldest.getValue().dispose(); } catch (Throwable ignored) {}
            return true;
        }
    };
    private DrawableManager manager;

    void draw(DrawableManager dm, int x, int y, int w, int h, int radius, int cr, int cg, int cb) throws Exception {
        if (w <= 0 || h <= 0) return;
        if (manager != dm) {
            clear();
            manager = dm;
        }
        int rad = Math.max(0, Math.min(radius, Math.min(w, h) / 2));
        String key = w + "x" + h + "r" + rad + "c" + cr + "_" + cg + "_" + cb;
        ImageDrawable image = cache.get(key);
        if (image == null) {
            byte[] px = new byte[w * h * 4];
            double hw = w / 2.0, hh = h / 2.0;
            int p = 0;
            for (int yy = 0; yy < h; yy++) {
                double py = yy + 0.5;
                for (int xx = 0; xx < w; xx++, p += 4) {
                    double qx = Math.abs(xx + 0.5 - hw) - (hw - rad);
                    double qy = Math.abs(py - hh) - (hh - rad);
                    double outside = Math.sqrt(Math.max(qx, 0) * Math.max(qx, 0) + Math.max(qy, 0) * Math.max(qy, 0));
                    double d = Math.min(Math.max(qx, qy), 0) + outside - rad;
                    double cov = 0.5 - d;
                    int a = cov <= 0 ? 0 : (cov >= 1 ? 255 : (int) Math.round(cov * 255));
                    px[p] = (byte) cr;
                    px[p + 1] = (byte) cg;
                    px[p + 2] = (byte) cb;
                    px[p + 3] = (byte) a;
                }
            }
            image = dm.createImageDrawable();
            if (image == null) return;
            BufferImage bi = new BufferImage(IDS.getAndIncrement(), ByteBuffer.wrap(px), ImageFormat.COLOR_RGBA8, w, h);
            image.setImage(bi);
            image.setSourceX(0);
            image.setSourceY(0);
            image.setSourceWidth(w);
            image.setSourceHeight(h);
            cache.put(key, image);
        }
        image.setDestinationX(x);
        image.setDestinationY(y);
        image.setDestinationWidth(w);
        image.setDestinationHeight(h);
        image.draw();
    }

    /** 经典电源符号：整枚符号先合成一张带透明通道的位图再绘制，避免多个色块叠加在车机 GL 上出现串色。 */
    void drawPower(DrawableManager dm, int x, int y, int w, int h, int radius, int cr, int cg, int cb) throws Exception {
        if (w <= 0 || h <= 0) return;
        if (manager != dm) {
            clear();
            manager = dm;
        }
        String key = "pw" + w + "x" + h + "r" + radius + "c" + cr + "_" + cg + "_" + cb;
        ImageDrawable image = cache.get(key);
        if (image == null) {
            byte[] px = new byte[w * h * 4];
            double cx = w / 2.0, cy = h / 2.0;
            double rOut = radius, rIn = radius - 5.0;
            double barTop = -radius - 4, barBottom = 2.0;
            double barHalf = 3.0, barRad = 3.0;
            int ss = 4;
            int p = 0;
            for (int yy = 0; yy < h; yy++) {
                for (int xx = 0; xx < w; xx++, p += 4) {
                    int hit = 0;
                    for (int sy = 0; sy < ss; sy++) {
                        for (int sx = 0; sx < ss; sx++) {
                            double qx = xx + (sx + 0.5) / ss - cx;
                            double qy = yy + (sy + 0.5) / ss - cy;
                            boolean on = false;
                            double d2 = qx * qx + qy * qy;
                            if (d2 <= rOut * rOut && d2 >= rIn * rIn) {
                                if (!(qy < 0 && Math.abs(qx) < 0.46 * (-qy))) on = true;
                            }
                            if (qy >= barTop && qy <= barBottom) {
                                double bh = (barBottom - barTop) / 2.0;
                                double by = qy - (barTop + barBottom) / 2.0;
                                double ex = Math.max(Math.abs(qx) - (barHalf - barRad), 0);
                                double ey = Math.max(Math.abs(by) - (bh - barRad), 0);
                                if (Math.sqrt(ex * ex + ey * ey) <= barRad) on = true;
                            }
                            if (on) hit++;
                        }
                    }
                    px[p] = (byte) cr;
                    px[p + 1] = (byte) cg;
                    px[p + 2] = (byte) cb;
                    px[p + 3] = (byte) (hit * 255 / (ss * ss));
                }
            }
            image = dm.createImageDrawable();
            if (image == null) return;
            BufferImage bi = new BufferImage(IDS.getAndIncrement(), ByteBuffer.wrap(px), ImageFormat.COLOR_RGBA8, w, h);
            image.setImage(bi);
            image.setSourceX(0);
            image.setSourceY(0);
            image.setSourceWidth(w);
            image.setSourceHeight(h);
            cache.put(key, image);
        }
        image.setDestinationX(x);
        image.setDestinationY(y);
        image.setDestinationWidth(w);
        image.setDestinationHeight(h);
        image.draw();
    }

    void clear() {
        for (ImageDrawable d : cache.values()) {
            try { d.dispose(); } catch (Throwable ignored) {}
        }
        cache.clear();
    }
}
