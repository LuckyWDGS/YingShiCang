package com.fongmi.android.tv.utils;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Build;
import android.util.Log;

import androidx.annotation.NonNull;

import com.bumptech.glide.Glide;
import com.bumptech.glide.GlideBuilder;
import com.bumptech.glide.Registry;
import com.bumptech.glide.annotation.GlideModule;
import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPoolAdapter;
import com.bumptech.glide.load.engine.cache.InternalCacheDiskCacheFactory;
import com.bumptech.glide.integration.okhttp3.OkHttpUrlLoader;
import com.bumptech.glide.load.model.GlideUrl;
import com.bumptech.glide.module.AppGlideModule;
import com.github.catvod.net.OkHttp;

import java.io.InputStream;

@GlideModule
public class OkGlideModule extends AppGlideModule {

    // Glide's default is 250 MB; posters are cached at display size (ImgUtil), so 100 MB holds thousands.
    public static final long IMAGE_CACHE_BYTES = 100L * 1024 * 1024;

    @Override
    public void applyOptions(@NonNull Context context, @NonNull GlideBuilder builder) {
        builder.setLogLevel(Log.ERROR);
        // Same directory as Glide's default, so the existing cache is kept and trimmed to the new limit.
        builder.setDiskCache(new InternalCacheDiskCacheFactory(context, IMAGE_CACHE_BYTES));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) builder.setBitmapPool(new CollectedBitmaps());
    }

    /**
     * Bitmaps Glide no longer needs are left to the garbage collector: never recycled, never handed out again.
     * A ZTE phone (Android 13, 3.7.4) ended three times in a minute on the search page, Glide putting a
     * just-decoded poster into its memory cache and finding it already recycled (LruResourceCache.put,
     * "Cannot obtain size for recycled Bitmap"). Only Glide's bitmap pool recycles Glide's bitmaps (the app
     * recycles none of them), so a poster was in the pool while still in use; which race put it there is not
     * known. From Android 8 bitmap memory is freed by the collector and Glide's own pool there is sized for a
     * single screen (none at all on low-memory devices, where its stand-in recycles at once), so little reuse
     * is given up. Older versions keep Glide's pool: their bitmaps live in the Java heap.
     */
    static final class CollectedBitmaps extends BitmapPoolAdapter {

        @Override
        public void put(Bitmap bitmap) {
        }
    }

    @Override
    public void registerComponents(@NonNull Context context, @NonNull Glide glide, Registry registry) {
        registry.replace(GlideUrl.class, InputStream.class, new OkHttpUrlLoader.Factory(OkHttp.client()));
    }
}