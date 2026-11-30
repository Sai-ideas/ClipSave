package dev.local.clipvault;

import android.graphics.Bitmap;
import android.net.Uri;
import android.util.Base64;
import android.webkit.WebView;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Keeps remote thumbnails and the player out of the Markdown document's offline WebView. */
final class MarkdownMedia {
    static final String SCHEME = "clipsave-media";
    private static final int MAX_REQUESTS = 2;
    private static final ExecutorService FETCH = Executors.newFixedThreadPool(MAX_REQUESTS);
    record Target(URI url, boolean image) {}
    static final String STYLE = """
            .media{padding:.75em;margin:.5em 0 1em;border-radius:.75em;background:var(--panel)}
            .media img{display:block;width:100%;height:12em;object-fit:contain;margin:.25em auto .5em}
            .media strong,.media a{display:block}
            .media strong{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
            .media a{padding:.45em 0}
            .media [hidden]{display:none}
            .media-image{display:block}
            .media-player{margin:.5em 0;padding-top:56.25%;background:#000;border-radius:.4em}
            """;
    static final String SCRIPT = """
            const mediaCards = Array.from(document.querySelectorAll('[data-media]'), link => {
                const [token, id, video, manual] = link.dataset.media.split('/');
                const remoteImage = link.dataset.remoteImage;
                const box = document.createElement(remoteImage ? 'span' : 'section');
                box.className = 'media';
                if (remoteImage) box.classList.add('media-image');
                const title = document.createElement('strong');
                title.textContent = remoteImage ? (link.alt || '圖片') : video ? 'YouTube 影片' : '網站預覽';
                const status = document.createElement('small');
                const cover = document.createElement('img');
                cover.alt = remoteImage ? title.textContent : '縮圖';
                cover.hidden = true;
                const load = document.createElement('a');
                load.href = 'clipsave-media://load/' + token + '/' + id;
                load.textContent = '載入預覽';
                load.hidden = !manual;
                const toggle = document.createElement('a');
                toggle.href = 'clipsave-media://play/' + token + '/' + id;
                toggle.textContent = '播放 YouTube';
                toggle.hidden = !video;
                const player = document.createElement('div');
                player.className = 'media-player';
                player.hidden = true;
                box.append(title, toggle, player, cover, status, load);
                if (video) cover.addEventListener('click', () => { location.href = toggle.href; });
                if (remoteImage) {
                    const original = document.createElement('a');
                    original.href = remoteImage;
                    original.textContent = '開啟原圖';
                    box.append(original);
                    link.replaceWith(box);
                } else {
                    link.after(box);
                }
                return {box, title, status, cover, load, toggle, player, video, manual, state: 'new'};
            });
            const mediaCovers = [];
            function visibleMedia(limit) {
                const visible = [];
                mediaCards.some((card, id) => {
                    if (card.manual || card.state !== 'new') return false;
                    const bounds = card.box.getBoundingClientRect();
                    if (bounds.top < innerHeight && bounds.bottom > 0) visible.push(id);
                    return visible.length >= limit;
                });
                return visible;
            }
            function showMedia(id, state, title, cover) {
                const card = mediaCards[id];
                if (!card) return;
                card.state = state;
                card.status.textContent = state === 'loading' ? '載入中…'
                    : state === 'failed' ? '暫時無法取得預覽，可開啟原連結。' : '';
                card.load.hidden = state !== 'failed' && !(state === 'new' && card.manual);
                card.load.textContent = state === 'failed' ? '重試' : '載入預覽';
                if (title) card.title.textContent = title;
                if (cover) {
                    card.cover.src = cover;
                    card.cover.hidden = !card.player.hidden;
                    mediaCovers.push(card);
                    if (mediaCovers.length > 16) {
                        const old = mediaCovers.shift();
                        old.cover.removeAttribute('src');
                        old.cover.hidden = true;
                        old.state = 'new';
                        old.load.hidden = !old.manual;
                    }
                }
            }
            function setMediaPlayer(id, playing) {
                const card = mediaCards[id];
                card.player.hidden = !playing;
                card.cover.hidden = playing || !card.cover.hasAttribute('src');
                card.toggle.textContent = playing ? '停止播放' : '播放 YouTube';
                if (playing) card.player.scrollIntoView({block:'nearest'});
            }
            function mediaPlayerBounds(id) {
                const rect = mediaCards[id].player.getBoundingClientRect();
                return [rect.left, rect.top, rect.width, rect.height];
            }
            """;

    private final MainActivity activity;
    private final MarkdownPreview document;
    private final FrameLayout container;
    private static final class Request {
        Future<?> future;
    }

    private final Map<Integer, Request> pending = new HashMap<>();
    private final Runnable checkVisibility = this::checkVisibility;
    private boolean sensitive;
    private boolean active;
    private boolean scheduled;
    private String token;
    private List<Target> links = List.of();
    private WebView player;
    private int playing = -1;

    MarkdownMedia(MainActivity activity, MarkdownPreview document) {
        this.activity = activity;
        this.document = document;
        container = new FrameLayout(activity);
        container.addView(document, new FrameLayout.LayoutParams(-1, -1));
        container.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) schedule();
        });
    }

    FrameLayout container() { return container; }

    void setPage(String token, List<Target> links, boolean sensitive) {
        this.token = token;
        this.links = links;
        this.sensitive = sensitive;
    }

    void resume() {
        active = true;
        schedule();
    }

    void pause() {
        active = false;
        if (scheduled) document.removeCallbacks(checkVisibility);
        scheduled = false;
        for (Map.Entry<Integer, Request> request : pending.entrySet()) {
            request.getValue().future.cancel(true);
            show(request.getKey(), "new", "", "");
        }
        pending.clear();
        stopPlayer();
    }

    void navigate(Uri target) {
        List<String> segments = target.getPathSegments();
        if (!active || !activity.canAct() || segments.size() != 2 || !segments.get(0).equals(token)) return;
        int id;
        try {
            id = Integer.parseInt(segments.get(1));
        } catch (NumberFormatException invalid) {
            return;
        }
        if (id < 0 || id >= links.size()) return;
        if ("load".equals(target.getHost())) request(id);
        else if ("play".equals(target.getHost())) togglePlayer(id);
    }

    void schedule() {
        if (!active || scheduled || links.isEmpty()) return;
        scheduled = true;
        document.postDelayed(checkVisibility, 40);
    }

    private void checkVisibility() {
        scheduled = false;
        if (!active || !document.isShown()) return;
        positionPlayer();
        int available = MAX_REQUESTS - pending.size();
        if (sensitive || available <= 0) return;
        document.evaluateJavascript("typeof visibleMedia === 'function' ? visibleMedia(" + available + ") : []", value -> {
            if (!active) return;
            try {
                JSONArray visible = new JSONArray(value);
                for (int i = 0; i < visible.length(); i++) request(visible.getInt(i));
            } catch (JSONException ignored) {}
        });
    }

    private void request(int id) {
        if (!active || id < 0 || id >= links.size() || pending.size() >= MAX_REQUESTS || pending.containsKey(id)) return;
        Target target = links.get(id);
        show(id, "loading", "", "");
        Request request = new Request();
        pending.put(id, request);
        request.future = FETCH.submit(() -> {
            String title = "";
            String image = "";
            String state = "failed";
            try {
                LinkPreview.Result result = target.image()
                        ? new LinkPreview.Result("", LinkPreview.loadInlineImage(target.url()))
                        : LinkPreview.load(target.url());
                title = result.title();
                Bitmap bitmap = result.thumbnail();
                if (bitmap != null) {
                    ByteArrayOutputStream encoded = new ByteArrayOutputStream();
                    try {
                        Bitmap.CompressFormat format = android.os.Build.VERSION.SDK_INT >= 30
                                ? Bitmap.CompressFormat.WEBP_LOSSY : Bitmap.CompressFormat.WEBP;
                        if (bitmap.compress(format, 82, encoded)) {
                            image = "data:image/webp;base64," + Base64.encodeToString(encoded.toByteArray(), Base64.NO_WRAP);
                        }
                    } finally {
                        bitmap.recycle();
                    }
                }
                if (!title.isEmpty() || !image.isEmpty()) state = "ready";
            } catch (IOException | SecurityException ignored) {}
            String status = state;
            String heading = title;
            String cover = image;
            activity.runOnUiThread(() -> {
                if (!active || !pending.remove(id, request)) return;
                show(id, status, heading, cover);
                schedule();
            });
        });
    }

    private void show(int id, String state, String title, String cover) {
        script("showMedia(" + id + "," + JSONObject.quote(state) + "," + JSONObject.quote(title)
                + "," + JSONObject.quote(cover) + ")");
    }

    private void togglePlayer(int id) {
        boolean opening = id != playing;
        stopPlayer();
        Target target = links.get(id);
        if (target.image()) return;
        String video = LinkPreview.youtubeId(target.url());
        if (!opening || video.isEmpty()) return;
        activity.linkPreviews.stopPlaying();
        playing = id;
        player = YouTubePlayer.create(activity, video, () -> {
            if (playing != id || player == null) return;
            stopPlayer();
            show(id, "failed", "", "");
        });
        player.setVisibility(WebView.INVISIBLE);
        container.addView(player, new FrameLayout.LayoutParams(0, 0));
        document.evaluateJavascript("setMediaPlayer(" + id + ",true)", ignored -> positionPlayer());
    }

    private void positionPlayer() {
        if (player == null) return;
        WebView current = player;
        document.evaluateJavascript("mediaPlayerBounds(" + playing + ")", value -> {
            if (player != current || !active) return;
            try {
                JSONArray bounds = new JSONArray(value);
                float density = document.getResources().getDisplayMetrics().density;
                int left = Math.round((float) bounds.getDouble(0) * density);
                int top = Math.round((float) bounds.getDouble(1) * density);
                int width = Math.round((float) bounds.getDouble(2) * density);
                int height = Math.round((float) bounds.getDouble(3) * density);
                FrameLayout.LayoutParams layout = (FrameLayout.LayoutParams) current.getLayoutParams();
                if (layout.width != width || layout.height != height || layout.leftMargin != left || layout.topMargin != top) {
                    layout.width = width;
                    layout.height = height;
                    layout.leftMargin = left;
                    layout.topMargin = top;
                    current.setLayoutParams(layout);
                }
                current.setVisibility(top + height > 0 && top < container.getHeight() ? WebView.VISIBLE : WebView.INVISIBLE);
            } catch (JSONException ignored) {}
        });
    }

    private void stopPlayer() {
        if (player == null) return;
        script("setMediaPlayer(" + playing + ",false)");
        container.removeView(player);
        player.stopLoading();
        player.destroy();
        player = null;
        playing = -1;
    }

    private void script(String command) {
        document.evaluateJavascript(command, null);
    }
}
