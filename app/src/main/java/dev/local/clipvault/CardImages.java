package dev.local.clipvault;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.util.LruCache;
import android.widget.ImageView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

final class CardImages {
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();

    @FunctionalInterface
    private interface Thumbnail {
        Bitmap load(int width, int height) throws Exception;
    }

    private record Target(String id, ImageView view, int heightLimit, Thumbnail thumbnail) {
        String cacheKey(int width) {
            return heightLimit == 0 ? id : id + ":" + width + ":" + heightLimit;
        }
    }

    private final MainActivity activity;
    private final ArrayList<Target> cards = new ArrayList<>();
    private final LruCache<String, Bitmap> cache = new LruCache<>(6 * 1024 * 1024) {
        @Override protected int sizeOf(String id, Bitmap image) { return image.getAllocationByteCount(); }
    };
    private final HashSet<String> unavailable = new HashSet<>();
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
        cards.add(new Target(entry.id(), image, 0, (width, height) -> activity.loadCardImage(entry.id())));
        return image;
    }

    ImageView bindVideo(Vault.Entry entry, Vault vault) {
        ImageView image = view(activity, "影片縮圖", cache.get(entry.id()));
        image.setImportantForAccessibility(ImageView.IMPORTANT_FOR_ACCESSIBILITY_NO);
        cards.add(new Target(entry.id(), image, 0, (width, height) -> VideoCover.load(vault, entry.id())));
        return image;
    }

    ImageView bindVideo(Draft draft, Draft.Block block, Vault vault) {
        ImageView image = view(activity, "影片縮圖", cache.get(block.attachmentId()));
        image.setImportantForAccessibility(ImageView.IMPORTANT_FOR_ACCESSIBILITY_NO);
        cards.add(new Target(block.attachmentId(), image, 0, (width, height) ->
                VideoCover.load(vault.draftMedia(draft, block))));
        return image;
    }

    ImageView bind(Draft draft, Draft.Block block, Vault vault, boolean expanded) {
        ImageView image = view(activity, "拼報圖片", null);
        int heightLimit = expanded ? Math.min(activity.dp(560), activity.getResources().getDisplayMetrics().heightPixels)
                : activity.dp(120);
        image.setMinimumHeight(activity.dp(80));
        image.setMaxHeight(heightLimit);
        cards.add(new Target(block.attachmentId(), image, heightLimit, (width, height) ->
                activity.decodeCardThumbnail(vault.draftImage(draft, block), width, height)));
        image.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left == oldRight - oldLeft) return;
            image.setMinimumHeight(activity.dp(80));
            image.setImageDrawable(null);
            image.post(this::loadVisible);
        });
        return image;
    }

    void clear() {
        reset();
        cache.evictAll();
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
                if (view.getDrawable() != null) {
                    if (card.heightLimit() > 0) view.setMinimumHeight(view.getHeight());
                    view.setImageDrawable(null);
                }
                continue;
            }
            int width = view.getWidth();
            String key = card.cacheKey(width);
            if (width == 0 || view.getDrawable() != null || unavailable.contains(key)) continue;
            Bitmap known = cache.get(key);
            if (known != null) view.setImageBitmap(known);
            else if (pending == null) request(card, width, key);
        }
    }

    private void request(Target card, int width, String key) {
        int version = generation;
        pending = WORK.submit(() -> {
            Bitmap result;
            try {
                result = card.thumbnail().load(width, card.heightLimit());
            } catch (Exception ignored) {
                result = null;
            }
            Bitmap thumbnail = result;
            activity.runOnUiThread(() -> {
                if (generation != version || activity.isDestroyed()) {
                    if (thumbnail != null) thumbnail.recycle();
                    return;
                }
                pending = null;
                if (thumbnail == null) {
                    unavailable.add(key);
                    if (card.heightLimit() > 0) card.view().setContentDescription("圖片無法顯示");
                } else {
                    cache.put(key, thumbnail);
                }
                loadVisible();
            });
        });
    }
}
