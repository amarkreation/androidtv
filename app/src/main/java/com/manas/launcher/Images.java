package com.manas.launcher;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URL;
import java.net.URLConnection;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Small image loader with a memory cache and a fade-in. */
class Images {
    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> CACHE =
            new LruCache<String, Bitmap>((int) (Runtime.getRuntime().maxMemory() / 8)) {
                @Override protected int sizeOf(String key, Bitmap b) { return b.getByteCount(); }
            };

    static void into(final ImageView view, final String url) {
        view.setTag(url);
        Bitmap ready = CACHE.get(url);
        if (ready != null) {
            view.setImageBitmap(ready);
            return;
        }
        view.setImageDrawable(null);
        POOL.execute(() -> {
            try {
                URLConnection c = new URL(url).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(20000);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                try (InputStream in = c.getInputStream()) {
                    byte[] chunk = new byte[8192];
                    for (int n; (n = in.read(chunk)) > 0; ) out.write(chunk, 0, n);
                }
                byte[] data = out.toByteArray();
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(data, 0, data.length, o);
                o.inSampleSize = 1;
                while (o.outWidth / o.inSampleSize > 1280) o.inSampleSize *= 2;
                o.inJustDecodeBounds = false;
                o.inPreferredConfig = Bitmap.Config.RGB_565;
                final Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length, o);
                if (b == null) return;
                CACHE.put(url, b);
                MAIN.post(() -> {
                    if (!url.equals(view.getTag())) return;
                    view.setImageBitmap(b);
                    view.setAlpha(0f);
                    view.animate().alpha(1f).setDuration(500).start();
                });
            } catch (Exception ignored) { }
        });
    }
}
