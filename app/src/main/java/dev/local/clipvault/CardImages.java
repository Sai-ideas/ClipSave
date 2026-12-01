package dev.local.clipvault;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.util.LruCache;
import android.widget.ImageView;

import java.util.ArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

final class CardImages {
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();

    private record Target(String id, ImageView view) {}

    private final MainActivity activity;
    private final ArrayList<Target> cards = new ArrayList<>();
    private final LruCache<String, Bitmap> cache = new LruCache<>(6 * 1024 * 1024) {
        @Override protected int sizeOf(String id, Bitmap image) { return image.getAllocationByteCount(); }
    };
    private final java.util.HashSet<String> unavailable = new java.util.HashSet<>();
    private Future<?> pending;
    private int generation;

    CardImages(MainActivity activity) {
        this.activity = activity;
    }

    static ImageView view(MainActivity activity, String description, Bitmap thumbnail) {
        ImageView image = new ImageView(activity);
        image.setAdjustViewBounds(true);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setContentDescription(description);
        if (thumbnail != null) image.setImageBitmap(thumbnail);
        return image;
    }

    ImageView bind(Vault.Entry entry) {
        ImageView image = view(activity, "剪輯圖片縮圖", cache.get(entry.id()));
        image.setMinimumHeight(activity.dp(64));
        image.setMaxHeight(activity.dp(160));
        cards.add(new Target(entry.id(), image));
        return image;
    }

    void reset() {
        generation++;
        if (pending != null) pending.cancel(true);
        pending = null;
        cards.clear();
        unavailable.clear();
    }

    void removeDetached() {
        cards.removeIf(card -> !card.view().isAttachedToWindow());
    }

    void loadVisible() {
        if (!activity.canAct()) return;
        Rect visible = new Rect();
        for (Target card : cards) {
            ImageView view = card.view();
            if (!view.getGlobalVisibleRect(visible)) {
                if (view.getDrawable() != null) view.setImageDrawable(null);
                continue;
            }
            if (view.getDrawable() != null || unavailable.contains(card.id())) continue;
            Bitmap known = cache.get(card.id());
            if (known != null) view.setImageBitmap(known);
            else if (pending == null) request(card.id());
        }
    }

    private void request(String id) {
        int version = generation;
        pending = WORK.submit(() -> {
            Bitmap result;
            try {
                result = activity.loadCardImage(id);
            } catch (Exception ignored) {
                result = null;
            }
            Bitmap thumbnail = result;
            activity.runOnUiThread(() -> {
                if (generation != version || activity.isDestroyed()) return;
                pending = null;
                if (thumbnail == null) unavailable.add(id);
                else cache.put(id, thumbnail);
                loadVisible();
            });
        });
    }
}
