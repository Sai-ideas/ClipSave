package dev.local.clipvault;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Collections;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Locale;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class Vault {
    static final int MAX_TEXT = 20_000;
    static final int MAX_LINK = 20_000;
    static final int MAX_CLIP_TITLE = 80;
    static final int MAX_ATTACHMENT = 16 * 1024 * 1024;
    static final int MAX_AV_ATTACHMENT = 100 * 1024 * 1024;
    private static final int MAX_ENTRIES = 200;
    static final int MAX_TRASH_ENTRIES = 200;
    private static final int MAX_DRAFTS = 30;
    private static final int MAX_DRAFT_TEXT = 500_000;
    private static final long MAX_IMAGE_TOTAL = 96L * 1024 * 1024;
    private static final long MAX_AV_TOTAL = 512L * 1024 * 1024;
    private static final String KEY_ALIAS = "clipvault.v1";
    private static final String INDEX_PURPOSE = "index.v1";
    private static final long DAY = 86_400_000L;
    private static Vault instance;

    record ImageRef(String id, int bytes) {
        static Map<String, ImageRef> immutable(Map<String, ImageRef> images) {
            return images.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(new HashMap<>(images));
        }

        static Map<String, ImageRef> read(JSONObject json) throws Exception {
            if (json == null) return Collections.emptyMap();
            Map<String, ImageRef> images = new HashMap<>();
            var keys = json.keys();
            while (keys.hasNext()) {
                String path = keys.next();
                JSONObject item = json.getJSONObject(path);
                String id = UUID.fromString(item.getString("id")).toString();
                images.put(path, new ImageRef(id, item.getInt("bytes")));
            }
            return images;
        }

        static JSONObject write(Map<String, ImageRef> images) throws Exception {
            JSONObject result = new JSONObject();
            for (var image : images.entrySet()) {
                result.put(image.getKey(), new JSONObject().put("id", image.getValue().id())
                        .put("bytes", image.getValue().bytes()));
            }
            return result;
        }
    }

    record Entry(String id, String mime, String content, long savedAt, int bytes,
                 boolean pinned, boolean starred, boolean sensitive, String tag, String title,
                 String url, TextFormat format, Map<String, ImageRef> images, String attachmentId) {
        Entry {
            images = Vault.ImageRef.immutable(images);
        }

        Entry(String id, String mime, String content, long savedAt, int bytes, boolean pinned,
              boolean starred, boolean sensitive, String tag, String title, String url, TextFormat format) {
            this(id, mime, content, savedAt, bytes, pinned, starred, sensitive, tag, title, url, format, Collections.emptyMap());
        }

        Entry(String id, String mime, String content, long savedAt, int bytes, boolean pinned,
              boolean starred, boolean sensitive, String tag, String title, String url, TextFormat format,
              Map<String, ImageRef> images) {
            this(id, mime, content, savedAt, bytes, pinned, starred, sensitive, tag, title, url, format, images,
                    mime.equals("text/plain") ? "" : id);
        }

        boolean attachment() { return !mime.equals("text/plain"); }

        boolean image() { return mime.startsWith("image/"); }

        boolean media() { return audio() || mime.startsWith("video/"); }

        boolean audio() { return mime.startsWith("audio/"); }

        String type() {
            if (mime.equals("application/pdf")) return "PDF";
            if (image()) return "圖片";
            if (media()) return audio() ? "音訊" : "影片";
            if (format.listStyle() != null) return "清單";
            URI destination = Article.standaloneWebLink(content, format);
            if (destination != null) return Article.webCardLabel(destination);
            return format == TextFormat.URL ? "網址" : "Markdown";
        }

        boolean canAddToPinbao() { return !attachment() || supportsImport(mime); }

        boolean canEditUrl() { return (!attachment() || image()) && format.listStyle() == null; }

        String displayTitle() {
            if (!title.isEmpty()) return title;
            if (sensitive) return "****";
            return displayTitle(type());
        }

        String displayTitle(String type) {
            if (!title.isEmpty()) return title;
            if (sensitive) return "****";
            if ((image() || media()) && !content.isBlank()) return content;
            return type.equals("PDF") ? "附件" : type;
        }

        Entry withOptions(boolean pin, boolean star, String label, String description) {
            return new Entry(id, mime, content, savedAt, bytes, pin, star, sensitive, label, description, url, format, images, attachmentId);
        }

        Entry protect(String description) {
            return new Entry(id, mime, content, savedAt, bytes, pinned, starred, true, tag, description, url, format, images, attachmentId);
        }

        Entry restored(long now) {
            return new Entry(id, mime, content, now, bytes, pinned, starred, sensitive, tag, title, url, format, images, attachmentId);
        }

        Entry remapAttachments(Map<String, String> replacements) {
            return new Entry(id, mime, content, savedAt, bytes, pinned, starred, sensitive, tag, title, url, format,
                    remapImages(images, replacements), replacements.getOrDefault(attachmentId, attachmentId));
        }

        JSONObject toJson() throws Exception {
            return new JSONObject()
                    .put("id", id).put("mime", mime).put("content", content)
                    .put("savedAt", savedAt).put("bytes", bytes).put("pinned", pinned)
                    .put("starred", starred).put("sensitive", sensitive).put("tag", tag)
                    .put("title", title).put("url", url).put("format", format.name()).put("images", ImageRef.write(images)).put("attachmentId", attachmentId);
        }

        static Entry fromJson(JSONObject json) throws Exception {
            String mime = json.getString("mime");
            String content = json.getString("content");
            String url = json.optString("url", "");
            if (!json.has("url") && mime.equals("text/plain") && isWebLink(content)) {
                url = content.trim();
            }
            if (mime.equals("text/plain") && content.trim().isEmpty()) content = url;
            return new Entry(json.getString("id"), mime, content,
                    json.getLong("savedAt"), json.getInt("bytes"), json.getBoolean("pinned"),
                    json.getBoolean("starred"), json.getBoolean("sensitive"), json.getString("tag"),
                    json.optString("title", json.optString("privateDescription", "")), url,
                    TextFormat.stored(json.optString("format"), TextFormat.LEGACY), ImageRef.read(json.optJSONObject("images")),
                    json.optString("attachmentId", mime.equals("text/plain") ? "" : json.getString("id")));
        }
    }

    static boolean isWebLink(String value) {
        String trimmed = value.trim();
        if (!trimmed.regionMatches(true, 0, "https://", 0, 8)
                && !trimmed.regionMatches(true, 0, "http://", 0, 7)) return false;
        try {
            return URI.create(trimmed).getHost() != null;
        } catch (IllegalArgumentException error) {
            return false;
        }
    }

    static final class Limit extends IOException {
        Limit(String message) { super(message); }
    }

    static synchronized Vault get(Context context) {
        if (instance == null) instance = new Vault(context);
        return instance;
    }

    private final File folder;
    private final AtomicFile index;
    private SecretKey key;
    private ArrayList<Entry> entries;
    private List<Draft> drafts;
    private ClipBoard board;
    private Map<String, TrashMark> trash;

    private record TrashMark(String column, long removedAt) {}
    record Trashed(Entry entry, long removedAt) {}
    private Set<String> reading;
    private int retention;

    private Vault(Context context) {
        folder = new File(context.getNoBackupFilesDir(), "vault");
        index = new AtomicFile(new File(folder, "index.enc"));
    }

    synchronized List<Entry> list() throws Exception {
        load();
        prune();
        ArrayList<Entry> ordered = new ArrayList<>(entries);
        ordered.removeIf(entry -> trash.containsKey(entry.id()));
        ordered.sort(Comparator.comparing(Entry::pinned).reversed()
                .thenComparing(Comparator.comparingLong(Entry::savedAt).reversed()));
        return ordered;
    }

    synchronized int retentionDays() throws Exception {
        load();
        return retention;
    }

    synchronized void setRetention(int days) throws Exception {
        load();
        prune();
        ArrayList<Entry> next = unexpired(days);
        commit(next, days);
    }

    record CaptureResult(Entry entry, boolean duplicate) {}

    synchronized Entry addText(String text, boolean sensitive, String description) throws Exception {
        return addText(text, TextFormat.PLAIN, sensitive, description);
    }

    synchronized Entry addText(String text, TextFormat format, boolean sensitive, String description) throws Exception {
        return addText(text, format, sensitive, description, null);
    }

    synchronized Entry addText(String text, TextFormat format, boolean sensitive, String description, String column)
            throws Exception {
        String url = format == TextFormat.URL || (format == TextFormat.PLAIN && isWebLink(text)) ? text.trim() : "";
        return storeText(url.isEmpty() ? text : url, url, format, sensitive, description, column);
    }

    synchronized Entry addText(String text, String url, TextFormat format, boolean sensitive, String description)
            throws Exception {
        return storeText(text, url, format, sensitive, description, null);
    }

    private Entry storeText(String text, String url, TextFormat format, boolean sensitive, String description,
                            String column) throws Exception {
        url = normalizeUrl(url);
        if (format == TextFormat.URL && (url.isEmpty() || !url.equals(text.trim()))) {
            throw new Limit("請輸入有效的 HTTP 或 HTTPS 網址。");
        }
        String content = clipBody(text, url);
        load();
        prune();
        Entry entry = new Entry(UUID.randomUUID().toString(), "text/plain", content, System.currentTimeMillis(), 0,
                false, false, sensitive, "", normalizeTitle(description), url, format);
        insert(new ArrayList<>(entries), entry, column);
        return entry;
    }

    synchronized CaptureResult captureText(String text, boolean sensitive, String description, String column,
                                           boolean findDuplicate)
            throws Exception {
        String content = clipBody(text, "");
        String url = isWebLink(content) ? content.trim() : "";
        if (!url.isEmpty()) content = url;
        load();
        if (findDuplicate) {
            for (Entry entry : entries) {
                if (!captureCandidate(entry, sensitive) || entry.attachment() || !entry.images().isEmpty()) continue;
                Checklist.Style style = entry.format().listStyle();
                String copy = style == null ? entry.content() : Checklist.display(Checklist.items(entry.content()), style, true);
                // The clipboard carries card content, even when the card also has a separate primary URL.
                if (content.equals(copy)) return new CaptureResult(entry, true);
            }
        }
        return new CaptureResult(storeText(content, url, TextFormat.PLAIN, sensitive, description, column), false);
    }

    private boolean captureCandidate(Entry entry, boolean sensitive) {
        return entry.sensitive() == sensitive && !trash.containsKey(entry.id()) && !expired(entry, retention);
    }

    synchronized CaptureResult saveCopiedArticle(Article.Copied article, boolean sensitive, String description,
                                                 String column, boolean capture) throws Exception {
        String content = clipBody(article.body(), "");
        load();
        if (capture) {
            for (Entry entry : entries) {
                if (captureCandidate(entry, sensitive) && !entry.attachment() && entry.content().equals(content)
                        && (article.images().isEmpty() || entry.format() == TextFormat.MARKDOWN_CARD)
                        && sameImages(entry.images(), article.images())) {
                    return new CaptureResult(entry, true);
                }
            }
        }
        prune();
        Map<String, StoredAttachment> stored = storedAttachments(entries, drafts);
        for (ImageRef image : article.images().values()) {
            if (!new StoredAttachment(image.bytes(), false).equals(stored.get(image.id())) || !file(image.id()).exists()) {
                throw new Limit("文章圖片已無法讀取，請從拼報重新複製。");
            }
        }
        Entry entry = new Entry(UUID.randomUUID().toString(), "text/plain", content, System.currentTimeMillis(), 0,
                false, false, sensitive, "", normalizeTitle(description), "", TextFormat.MARKDOWN_CARD, article.images());
        insert(new ArrayList<>(entries), entry, column);
        return new CaptureResult(entry, false);
    }

    private boolean sameImages(Map<String, ImageRef> stored, Map<String, ImageRef> incoming) throws Exception {
        if (!stored.keySet().equals(incoming.keySet())) return false;
        for (var item : stored.entrySet()) {
            ImageRef old = item.getValue();
            ImageRef copy = incoming.get(item.getKey());
            if (old.bytes() != copy.bytes() || !file(old.id()).exists()) return false;
            if (old.equals(copy)) continue;
            byte[] left = inlineImage(old);
            try {
                byte[] right = inlineImage(copy);
                try {
                    if (!Arrays.equals(left, right)) return false;
                } finally {
                    Arrays.fill(right, (byte) 0);
                }
            } finally {
                Arrays.fill(left, (byte) 0);
            }
        }
        return true;
    }

    synchronized byte[] inlineImage(ImageRef image) throws Exception {
        return decrypt(new AtomicFile(file(image.id())).readFully(), image.id());
    }

    synchronized Entry entry(String id) throws Exception {
        load();
        for (Entry entry : entries) {
            if (entry.id().equals(id) && !trash.containsKey(id) && !expired(entry, retention)) return entry;
        }
        throw new Limit("這筆剪輯已不存在。");
    }

    synchronized void updateText(String id, String text, TextFormat format) throws Exception {
        Entry current = entry(id);
        if (current.attachment()) throw new Limit("只有文字剪輯可以編輯內文。");
        updateClip(current, clipBody(text, current.url()), current.url(), format);
    }

    synchronized void updateUrl(String id, String url) throws Exception {
        Entry current = entry(id);
        if (!current.canEditUrl()) throw new Limit("只有文字與圖片可以設定主要網址。");
        String link = normalizeUrl(url);
        if (current.format() == TextFormat.URL) {
            if (link.isEmpty()) throw new Limit("網址卡需要一個網址。");
            updateClip(current, link, link, current.format());
            return;
        }
        String content = current.attachment() ? current.content() : clipBody(current.content(), link);
        updateClip(current, content, link, current.format());
    }

    synchronized void updateList(Entry expected, String content, Checklist.Style style) throws Exception {
        Entry current = entry(expected.id());
        if (!current.equals(expected)) throw new Limit("這張清單已有變更，請重新開啟。");
        if (current.format().listStyle() == null) throw new Limit("這張卡片不是清單。");
        updateClip(current, clipBody(content, ""), "", style.format);
    }

    private void updateClip(Entry current, String content, String url, TextFormat format) throws Exception {
        Entry changed = new Entry(current.id(), current.mime(), content, current.savedAt(), current.bytes(),
                current.pinned(), current.starred(), current.sensitive(), current.tag(),
                current.title(), url, format, Article.keepImages(content, current.images()), current.attachmentId());
        if (!changed.equals(current)) update(changed);
    }

    private static String clipBody(String text, String url) throws Limit {
        String content = text.trim().isEmpty() ? url : text;
        if (content.isEmpty()) throw new Limit("請輸入內文或主要網址。");
        if (content.length() > MAX_TEXT) throw new Limit("文字超過 20,000 個字元。");
        return content;
    }

    private static String normalizeUrl(String url) throws Limit {
        String trimmed = url.trim();
        if (!trimmed.isEmpty() && (trimmed.length() > MAX_LINK || !isWebLink(trimmed))) {
            throw new Limit("請輸入有效的 HTTP 或 HTTPS 網址。");
        }
        return trimmed;
    }

    private static String normalizeTitle(String value) throws Limit {
        String singleLine = value.replaceAll("\\R", " ").replaceAll("^\\h+|\\h+$", "");
        if (singleLine.length() > MAX_CLIP_TITLE) throw new Limit("顯示標題最多 80 個字元。");
        return singleLine;
    }

    synchronized Entry addAttachment(String mime, String name, byte[] data, boolean sensitive, String description)
            throws Exception {
        return saveAttachment(mime, name, data, sensitive, description, null, false).entry();
    }

    synchronized CaptureResult saveAttachment(String mime, String name, byte[] data, boolean sensitive,
                                             String description, String column, boolean capture) throws Exception {
        if (!supportsAttachment(mime) || data.length == 0 || data.length > MAX_ATTACHMENT) {
            throw new Limit("請選擇 16 MiB 以內的圖片。");
        }
        load();
        prune();
        String shared = null;
        for (var item : storedAttachments(entries, drafts).entrySet()) {
            StoredAttachment file = item.getValue();
            if (file.media() || file.bytes() != data.length) continue;
            byte[] stored;
            try {
                stored = readAttachmentFile(item.getKey());
            } catch (Exception unavailable) {
                continue;
            }
            try {
                if (!Arrays.equals(stored, data)) continue;
                shared = item.getKey();
                Entry original = capture ? attachmentCandidate(shared, sensitive) : null;
                if (original != null) return new CaptureResult(original, true);
                break;
            } finally {
                Arrays.fill(stored, (byte) 0);
            }
        }
        String id = UUID.randomUUID().toString();
        String attachmentId = shared == null ? id : shared;
        Entry entry = new Entry(id, mime, name, System.currentTimeMillis(), data.length, false, false,
                sensitive, "", sensitive ? normalizeTitle(description) : "", "", TextFormat.PLAIN,
                Collections.emptyMap(), attachmentId);
        AtomicFile encrypted = new AtomicFile(file(attachmentId));
        if (shared == null) {
            if (attachmentBytes(false) + data.length > MAX_IMAGE_TOTAL) {
                throw new Limit("圖片及既有附件空間已滿（96 MiB）。");
            }
            write(encrypted, encrypt(data, attachmentId));
        }
        try {
            insert(new ArrayList<>(entries), entry, column);
        } catch (Exception error) {
            if (shared == null) encrypted.delete();
            throw error;
        }
        return new CaptureResult(entry, false);
    }

    private Entry attachmentCandidate(String attachmentId, boolean sensitive) {
        for (Entry entry : entries) {
            if (entry.attachmentId().equals(attachmentId) && captureCandidate(entry, sensitive)) return entry;
        }
        return null;
    }

    synchronized CaptureResult saveMedia(String mime, String name, InputStream input, boolean sensitive,
                                         String description, String column, boolean capture) throws Exception {
        if (!supportsMedia(mime)) throw new Limit("請選擇支援的音訊或影片檔案。");
        load();
        prune();
        String id = UUID.randomUUID().toString();
        File encrypted = file(id);
        boolean stored = false;
        try {
            SecretKey mediaKey = key();
            int size = EncryptedMedia.write(encrypted, input, mediaKey, id, MAX_AV_ATTACHMENT);
            String shared = null;
            try (EncryptedMedia.Reader incoming = new EncryptedMedia.Reader(encrypted, mediaKey, id, size)) {
                for (var item : storedAttachments(entries, drafts).entrySet()) {
                    StoredAttachment file = item.getValue();
                    if (!file.media() || file.bytes() != size || !file(item.getKey()).exists()) continue;
                    try (EncryptedMedia.Reader original = openMedia(item.getKey(), size)) {
                        if (EncryptedMedia.same(original, incoming)) {
                            shared = item.getKey();
                            break;
                        }
                    } catch (IOException unavailable) {
                        // An invalid or missing original cannot be reused.
                    }
                }
                Entry original = capture && shared != null ? attachmentCandidate(shared, sensitive) : null;
                if (original != null) return new CaptureResult(original, true);
                if (shared == null && attachmentBytes(true) + size > MAX_AV_TOTAL) {
                    throw new Limit("影音附件空間已滿（512 MiB，含垃圾桶）。");
                }
                EncryptedMedia.inspect(incoming, mime.startsWith("video/"));
            }
            Entry entry = new Entry(id, mime, name, System.currentTimeMillis(), size, false, false,
                    sensitive, "", sensitive ? normalizeTitle(description) : "", "", TextFormat.PLAIN,
                    Collections.emptyMap(), shared == null ? id : shared);
            insert(new ArrayList<>(entries), entry, column);
            stored = shared == null;
            return new CaptureResult(entry, false);
        } finally {
            if (!stored) encrypted.delete();
        }
    }

    private long attachmentBytes(boolean media) {
        return storedAttachments(entries, drafts).values().stream()
                .filter(file -> file.media() == media).mapToLong(StoredAttachment::bytes).sum();
    }

    synchronized EncryptedMedia.Reader mediaReader(String id) throws Exception {
        Entry entry = attachment(id);
        if (!entry.media()) throw new IOException("Media unavailable");
        return mediaReader(entry);
    }

    synchronized EncryptedMedia.Reader videoCoverSource(String id) throws Exception {
        Entry entry = attachment(id);
        if (entry.sensitive() || !entry.media() || entry.audio()) throw new IOException("Video cover unavailable");
        return mediaReader(entry);
    }

    private EncryptedMedia.Reader mediaReader(Entry entry) throws Exception {
        return openMedia(entry.attachmentId(), entry.bytes());
    }

    private EncryptedMedia.Reader openMedia(String id, int bytes) throws Exception {
        return new EncryptedMedia.Reader(file(id), key(), id, bytes);
    }

    synchronized void updateDetails(String id, String tag, String title) throws Exception {
        Entry current = entry(id);
        update(current.withOptions(current.pinned(), current.starred(), tag, normalizeTitle(title)));
    }

    synchronized void setPinned(String id, boolean pinned) throws Exception {
        Entry current = entry(id);
        update(current.withOptions(pinned, current.starred(), current.tag(), current.title()));
    }

    synchronized void protectEntry(String id, String description) throws Exception {
        Entry current = entry(id);
        if (!current.sensitive()) update(current.protect(normalizeTitle(description)));
    }

    private void update(Entry entry) throws Exception {
        prune();
        ArrayList<Entry> next = new ArrayList<>(entries);
        for (int i = 0; i < next.size(); i++) {
            if (next.get(i).id().equals(entry.id())) {
                next.set(i, entry);
                commit(next, retention);
                return;
            }
        }
        throw new Limit("這筆剪輯已不存在。");
    }

    synchronized void delete(String id) throws Exception {
        deleteClips(Collections.singleton(id));
    }

    synchronized void deleteClips(Set<String> ids) throws Exception {
        if (ids.isEmpty()) return;
        load();
        ArrayList<Entry> next = unexpired(retention);
        next.removeIf(entry -> ids.contains(entry.id()));
        commit(next, retention);
    }

    synchronized List<Trashed> trashed() throws Exception {
        load();
        List<Trashed> result = new ArrayList<>();
        for (Entry entry : entries) {
            TrashMark mark = trash.get(entry.id());
            if (mark != null) result.add(new Trashed(entry, mark.removedAt()));
        }
        result.sort(Comparator.comparingLong(Trashed::removedAt).reversed());
        return result;
    }

    synchronized void trashClips(Set<String> ids, boolean verified) throws Exception {
        if (ids.isEmpty()) return;
        load();
        if (ids.size() > MAX_TRASH_ENTRIES - trash.size()) {
            throw new Limit("垃圾桶最多可放 " + MAX_TRASH_ENTRIES + " 張剪輯。請先到「更多 → 垃圾桶」清出空間。");
        }
        Map<String, TrashMark> next = new HashMap<>(trash);
        long now = System.currentTimeMillis();
        for (String id : ids) {
            Entry current = entry(id);
            requireDeletionVerification(current.sensitive(), verified);
            next.put(id, new TrashMark(board.columnOf(id), now));
        }
        commit(unexpired(retention), retention, drafts, board, next);
    }

    synchronized Set<String> lastAttachments(Set<String> clips, Draft draft, Set<String> blocks) throws Exception {
        load();
        List<Entry> remainingEntries = entries.stream().filter(entry -> !clips.contains(entry.id()))
                .collect(java.util.stream.Collectors.toList());
        List<Draft> remainingDrafts = new ArrayList<>(drafts);
        if (draft != null) {
            Draft current = draft(draft.id());
            if (!current.equals(draft)) throw new Limit("拼報已有變更，請重新確認刪除。");
            remainingDrafts.remove(current);
            if (blocks != null) remainingDrafts.add(current.withContent(current.title(), current.blocks().stream()
                    .filter(block -> !blocks.contains(block.id())).collect(java.util.stream.Collectors.toList())));
        }
        var orphaned = new HashSet<>(storedAttachments(entries, drafts).keySet());
        orphaned.removeAll(storedAttachments(remainingEntries, remainingDrafts).keySet());
        return Set.copyOf(orphaned);
    }

    private static void checkRemoval(Set<String> confirmed, Set<String> current) throws Limit {
        if (!confirmed.containsAll(current)) throw new Limit("附件引用已變更，請重新確認刪除。");
    }

    synchronized void purgeClips(Set<String> ids, boolean verified, Set<String> confirmed) throws Exception {
        checkRemoval(confirmed, lastAttachments(ids, null, null));
        purgeClips(ids, verified);
    }

    synchronized void purgeClips(Set<String> ids, boolean verified) throws Exception {
        if (ids.isEmpty()) return;
        load();
        for (String id : ids) requireDeletionVerification(trashedEntry(id).sensitive(), verified);
        deleteClips(ids);
    }

    synchronized void restoreClips(Set<String> ids) throws Exception {
        if (ids.isEmpty()) return;
        load();
        Map<String, TrashMark> remaining = new HashMap<>(trash);
        ArrayList<Entry> restored = unexpired(retention);
        ClipBoard returned = board;
        long now = System.currentTimeMillis();
        if (restored.size() - trash.size() + ids.size() > MAX_ENTRIES) throw new Limit("剪輯已達 200 筆，請先移除幾筆。");
        for (String id : ids) {
            Entry current = trashedEntry(id);
            TrashMark mark = remaining.remove(id);
            String destination = board.index(mark.column()) >= 0 ? mark.column() : board.first().id();
            returned = returned.move(id, destination);
            restored.set(restored.indexOf(current), current.restored(now));
        }
        commit(restored, retention, drafts, returned, remaining);
    }

    private Entry trashedEntry(String id) throws Limit {
        if (trash.containsKey(id)) {
            for (Entry entry : entries) if (entry.id().equals(id)) return entry;
        }
        throw new Limit("這筆剪輯已不在垃圾桶。");
    }

    private static void requireDeletionVerification(boolean sensitive, boolean verified) throws Limit {
        if (sensitive && !verified) throw new Limit("請先驗證身分再移除私密卡片。");
    }

    synchronized ClipBoard board() throws Exception {
        load();
        return board;
    }

    synchronized void updateBoard(ClipBoard expected, ClipBoard changed) throws Exception {
        load();
        if (!board.equals(expected)) throw new Limit("狀態欄已有變更，請重新開啟。");
        commit(unexpired(retention), retention, drafts, changed);
    }

    synchronized void applyColumnManagement(ClipBoard expected, ClipBoard staged) throws Exception {
        load();
        if (!board.equals(expected)) throw new Limit("狀態欄已有變更，請重新開啟。");
        commit(unexpired(retention), retention, drafts, board.applyManagement(staged));
    }

    synchronized void moveClip(String clipId, String from, String to) throws Exception {
        entry(clipId);
        if (!board.columnOf(clipId).equals(from) || board.index(to) < 0) {
            throw new Limit("卡片或狀態欄已變更，請重試。");
        }
        if (from.equals(to)) return;
        commit(unexpired(retention), retention, drafts, board.move(clipId, to));
    }

    synchronized Entry attachment(String id) throws Exception {
        load();
        for (Entry entry : entries) {
            if (entry.id().equals(id) && entry.attachment() && !trash.containsKey(id) && !expired(entry, retention)) {
                return entry;
            }
        }
        throw new IOException("Attachment unavailable");
    }

    synchronized byte[] attachmentData(String id) throws Exception {
        Entry entry = attachment(id);
        if (entry.media()) throw new IOException("Use the streaming media reader");
        return readAttachmentFile(entry.attachmentId());
    }

    private byte[] readAttachmentFile(String id) throws Exception {
        return decrypt(new AtomicFile(file(id)).readFully(), id);
    }

    synchronized List<Draft> drafts() throws Exception {
        load();
        ArrayList<Draft> ordered = new ArrayList<>(drafts);
        ordered.sort(Comparator.comparingLong(Draft::updatedAt).reversed());
        return ordered;
    }

    synchronized Draft draft(String id) throws Exception {
        load();
        for (Draft draft : drafts) {
            if (draft.id().equals(id)) return draft;
        }
        throw new Limit("這份拼報已不存在。");
    }

    synchronized Draft createDraft(String title) throws Exception {
        load();
        if (drafts.size() >= MAX_DRAFTS) throw new Limit("拼報已達 30 篇。");
        Draft draft = Draft.create(title);
        ArrayList<Draft> next = new ArrayList<>(drafts);
        next.add(draft);
        commit(entries, retention, next);
        return draft;
    }

    synchronized Draft updateDraft(Draft original, Draft changed) throws Exception {
        Draft current = draft(original.id());
        if (!current.equals(original)) throw new Limit("拼報已有變更，請重新開啟。");
        if (changed.blocks().size() > Draft.MAX_BLOCKS) throw new Limit("每份拼報最多 50 個區塊。");
        int size = changed.blocks().stream().mapToInt(block -> block.content().length()).sum();
        for (Draft draft : drafts) {
            if (!draft.id().equals(current.id())) {
                size += draft.blocks().stream().mapToInt(block -> block.content().length()).sum();
            }
        }
        if (size > MAX_DRAFT_TEXT) throw new Limit("拼報總文字量已達上限。");
        ArrayList<Draft> next = new ArrayList<>(drafts);
        next.set(next.indexOf(current), changed);
        commit(entries, retention, next);
        return draft(current.id());
    }

    synchronized Draft saveDraftMarkdown(String draftId, boolean wasSensitive, Draft.Block original,
                                         Draft.Block replacement, boolean inserting, boolean atStart) throws Exception {
        Draft current = draft(draftId);
        if (current.sensitive() && !wasSensitive) {
            throw new Limit("拼報已改為私密。請先複製內文，再重新開啟拼報。");
        }
        List<Draft.Block> blocks = current.blocks();
        String conflict = "區塊已變更或移除。請先複製內文，再重新開啟拼報。";
        for (int index = 0; index < blocks.size(); index++) {
            Draft.Block block = blocks.get(index);
            if (!block.id().equals(original.id())) continue;
            if (block.equals(replacement)) return current;
            if (inserting || !block.equals(original)) throw new Limit(conflict);
            ArrayList<Draft.Block> next = new ArrayList<>(blocks);
            next.set(index, replacement);
            return updateDraft(current, current.withContent(current.title(), next));
        }
        if (!inserting) throw new Limit(conflict);
        return updateDraft(current, current.withInsertedBlocks(List.of(replacement), atStart));
    }

    synchronized Draft removeDraftBlocks(Draft draft, Set<String> blocks, boolean verified, Set<String> confirmed)
            throws Exception {
        checkRemoval(confirmed, lastAttachments(Set.of(), draft, blocks));
        return removeDraftBlocks(draft, blocks, verified);
    }

    synchronized Draft removeDraftBlocks(Draft expected, Set<String> ids, boolean verified) throws Exception {
        Draft current = draft(expected.id());
        if (!current.equals(expected)) throw new Limit("拼報已有變更，請重新開啟。");
        requireDeletionVerification(current.manualLock(), verified);
        for (Draft.Block block : current.blocks()) {
            if (ids.contains(block.id())) requireDeletionVerification(block.sensitive(), verified);
        }
        List<Draft.Block> remaining = new ArrayList<>(current.blocks());
        remaining.removeIf(block -> ids.contains(block.id()));
        return updateDraft(current, current.withContent(current.title(), remaining));
    }

    synchronized Draft addDraftClips(String draftId, List<String> entryIds, boolean authenticated) throws Exception {
        return addDraftClips(draftId, entryIds, authenticated, false);
    }

    synchronized Draft addDraftClips(String draftId, List<String> entryIds, boolean authenticated, boolean atStart)
            throws Exception {
        Draft current = draft(draftId);
        if (entryIds.isEmpty()) return current;
        if (entryIds.size() > Draft.MAX_BLOCKS - current.blocks().size()) {
            throw new Limit("每份拼報最多 " + Draft.MAX_BLOCKS + " 個區塊。");
        }
        ArrayList<Entry> sources = new ArrayList<>(entryIds.size());
        boolean sensitive = current.sensitive();
        for (String id : entryIds) {
            Entry source = entry(id);
            if (!source.canAddToPinbao()) {
                throw new Limit("拼報支援文字、網址、圖片、音訊與影片。");
            }
            sources.add(source);
            sensitive |= source.sensitive();
        }
        if (sensitive && !authenticated) {
            throw new Limit("請先驗證私密內容。");
        }
        ArrayList<Draft.Block> blocks = new ArrayList<>(sources.size());
        for (Entry source : sources) {
            if (source.attachment()) {
                try {
                    if (source.media()) {
                        try (var media = mediaReader(source)) {
                            media.readAt(0, new byte[1], 0, 1);
                        }
                    } else {
                        Arrays.fill(attachmentData(source.id()), (byte) 0);
                    }
                } catch (Exception error) {
                    throw new Limit("有選取的附件無法讀取，拼報保持原樣。");
                }
            }
            blocks.add(Draft.Block.fromClip(source));
        }
        return updateDraft(current, current.withInsertedBlocks(blocks, atStart));
    }

    record SourceChange(String content, TextFormat format, boolean requiresVerification) {}

    synchronized Set<String> draftSourceDifferences(Draft original) throws Exception {
        Draft current = draft(original.id());
        if (!current.equals(original)) throw new Limit("拼報已有變更，請重新開啟。");
        HashMap<String, Entry> sources = new HashMap<>();
        for (Entry source : entries) {
            if (!source.attachment() && !trash.containsKey(source.id()) && !expired(source, retention)) sources.put(source.id(), source);
        }
        Set<String> differences = new HashSet<>();
        for (Draft.Block block : current.blocks()) {
            if (sourceDiffers(block, sources.get(block.sourceId()))) differences.add(block.id());
        }
        return differences;
    }

    private static boolean sourceDiffers(Draft.Block block, Entry source) {
        return !block.attachment() && source != null && !source.attachment()
                && (!source.content().equals(block.content())
                || ((source.format().explicitCard() || block.format().explicitCard()) && source.format() != block.format())
                || source.format().markdown(source.content()) != block.format().markdown(block.content()));
    }

    synchronized SourceChange draftSource(Draft original, int index, boolean authenticated) throws Exception {
        Draft current = draft(original.id());
        if (!current.equals(original)) throw new Limit("拼報已有變更，請重新開啟。");
        Draft.Block block = current.blocks().get(index);
        if (block.sourceId().isEmpty() || block.attachment()) return null;
        Entry source;
        try {
            source = entry(block.sourceId());
        } catch (Limit missing) {
            return null;
        }
        if (!sourceDiffers(block, source)) return null;
        boolean secure = current.sensitive() || source.sensitive();
        if (secure && !authenticated) return new SourceChange(null, null, true);
        return new SourceChange(source.content(), source.format(), secure);
    }

    synchronized Draft refreshDraftSource(Draft original, int index, SourceChange expected,
                                          boolean authenticated) throws Exception {
        SourceChange latest = draftSource(original, index, authenticated);
        if (latest != null && latest.requiresVerification() && !authenticated) {
            throw new Limit("請先驗證私密內容。");
        }
        if (latest == null || !latest.equals(expected)) throw new Limit("來源有變更，請重新比較。");
        ArrayList<Draft.Block> blocks = new ArrayList<>(original.blocks());
        blocks.set(index, blocks.get(index).withText(latest.content(), latest.format()));
        return updateDraft(original, original.withContent(original.title(), blocks));
    }

    synchronized void deleteDraft(Draft draft, Set<String> confirmed) throws Exception {
        checkRemoval(confirmed, lastAttachments(Set.of(), draft, null));
        deleteDraft(draft);
    }

    synchronized void deleteDraft(Draft confirmed) throws Exception {
        Draft current = draft(confirmed.id());
        if (!current.equals(confirmed)) throw new Limit("拼報已有變更，請重新確認刪除。");
        ArrayList<Draft> next = new ArrayList<>(drafts);
        next.remove(current);
        commit(entries, retention, next);
    }

    synchronized byte[] draftImage(Draft draft, Draft.Block block) throws Exception {
        if (!draft(draft.id()).equals(draft) || !block.image() || !draft.blocks().contains(block)) {
            throw new Limit("拼報圖片已變更，請重新開啟。");
        }
        return readAttachmentFile(block.attachmentId());
    }

    synchronized EncryptedMedia.Reader draftMedia(Draft draft, Draft.Block block) throws Exception {
        if (!draft(draft.id()).equals(draft) || !block.media() || !draft.blocks().contains(block)) {
            throw new Limit("拼報影音已變更，請重新開啟。");
        }
        return openMedia(block.attachmentId(), block.bytes());
    }

    static boolean supportsAttachment(String mime) {
        return mime != null && mime.matches("image/[a-z0-9.+_-]+");
    }

    static boolean supportsMedia(String mime) {
        return mime != null && mime.matches("(?:audio|video)/[a-z0-9.+_-]+");
    }

    static boolean supportsImport(String mime) {
        return supportsAttachment(mime) || supportsMedia(mime);
    }

    private void insert(ArrayList<Entry> next, Entry entry, String column) throws Exception {
        if (next.size() - trash.size() >= MAX_ENTRIES) throw new Limit("剪輯已達 200 筆，請先移除幾筆。");
        next.add(entry);
        String destination = board.index(column) >= 0 ? column : board.first().id();
        commit(next, retention, drafts, board.move(entry.id(), destination));
    }

    private void load() throws Exception {
        if (entries != null) return;
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Vault unavailable");
        byte[] encrypted = null;
        try {
            encrypted = index.readFully();
        } catch (FileNotFoundException error) {
            if (index.getBaseFile().exists()) throw error;
        }
        Snapshot loaded = new Snapshot(new ArrayList<>(), List.of(), ClipBoard.initial(), Map.of(), Set.of(), 30, true);
        if (encrypted != null) {
            byte[] plain = decrypt(encrypted, INDEX_PURPOSE);
            try {
                loaded = decodeSnapshot(plain);
            } finally {
                Arrays.fill(plain, (byte) 0);
            }
        }
        entries = loaded.entries();
        drafts = loaded.drafts();
        reading = loaded.reading();
        board = loaded.board().withEntries(entries);
        trash = loaded.trash();
        retention = loaded.days();
        if (!loaded.sharedAttachments()) consolidateAttachments();
        else removeOrphanFiles();
    }

    private record Snapshot(ArrayList<Entry> entries, List<Draft> drafts, ClipBoard board,
                            Map<String, TrashMark> trash, Set<String> reading, int days, boolean sharedAttachments) {}

    private static Snapshot decodeSnapshot(byte[] plain) throws Exception {
        JSONObject state = new JSONObject(new String(plain, StandardCharsets.UTF_8));
        ArrayList<Entry> entries = new ArrayList<>();
        JSONArray data = state.getJSONArray("entries");
        for (int i = 0; i < data.length(); i++) entries.add(Entry.fromJson(data.getJSONObject(i)));
        Map<String, TrashMark> trash = new HashMap<>();
        JSONObject trashData = state.optJSONObject("trash");
        if (trashData != null) {
            var ids = trashData.keys();
            while (ids.hasNext()) {
                String id = ids.next();
                JSONObject mark = trashData.getJSONObject(id);
                trash.put(id, new TrashMark(mark.getString("column"), mark.getLong("removedAt")));
            }
        }
        Set<String> reading = new HashSet<>();
        JSONArray readingData = state.optJSONArray("reading");
        if (readingData != null) {
            for (int i = 0; i < readingData.length(); i++) reading.add(readingData.getString(i));
        }
        List<Draft> drafts = new ArrayList<>();
        JSONArray draftData = state.optJSONArray("drafts");
        if (draftData != null) {
            for (int i = 0; i < draftData.length(); i++) drafts.add(Draft.fromJson(draftData.getJSONObject(i)));
        }
        return new Snapshot(entries, drafts, ClipBoard.fromJson(state.optJSONObject("clipBoard")), trash, reading,
                state.getInt("retention"), state.optBoolean("sharedAttachments"));
    }

    private static byte[] encodeSnapshot(Snapshot snapshot) throws Exception {
        JSONArray entries = new JSONArray();
        for (Entry entry : snapshot.entries()) entries.put(entry.toJson());
        JSONArray drafts = new JSONArray();
        for (Draft draft : snapshot.drafts()) drafts.put(draft.toJson());
        JSONObject trash = new JSONObject();
        for (var entry : snapshot.trash().entrySet()) {
            TrashMark mark = entry.getValue();
            trash.put(entry.getKey(), new JSONObject().put("column", mark.column()).put("removedAt", mark.removedAt()));
        }
        return new JSONObject().put("entries", entries).put("retention", snapshot.days()).put("drafts", drafts)
                .put("reading", new JSONArray(snapshot.reading())).put("clipBoard", snapshot.board().toJson())
                .put("trash", trash).put("sharedAttachments", true).toString().getBytes(StandardCharsets.UTF_8);
    }

    private void consolidateAttachments() throws Exception {
        Map<StoredAttachment, Integer> counts = new HashMap<>();
        Map<String, StoredAttachment> stored = storedAttachments(entries, drafts);
        for (StoredAttachment metadata : stored.values()) counts.merge(metadata, 1, Integer::sum);
        Map<FileFingerprint, String> candidates = new HashMap<>();
        Map<String, String> replacements = new HashMap<>();
        for (var item : stored.entrySet()) {
            String id = item.getKey();
            StoredAttachment metadata = item.getValue();
            if (counts.get(metadata) < 2 || !file(id).exists()) continue;
            try {
                var fingerprint = new FileFingerprint(metadata, fingerprint(id, metadata));
                String candidate = candidates.putIfAbsent(fingerprint, id);
                if (candidate != null && sameAttachment(id, candidate, metadata)) replacements.put(id, candidate);
            } catch (IOException | java.security.GeneralSecurityException unavailable) {
                // A damaged record stays referenced so the upgrade never discards it.
            }
        }
        ArrayList<Entry> updated = new ArrayList<>(entries.size());
        for (Entry entry : entries) updated.add(entry.remapAttachments(replacements));
        ArrayList<Draft> articles = new ArrayList<>(drafts.size());
        for (Draft draft : drafts) articles.add(draft.remapAttachments(replacements));
        commit(updated, retention, articles);
    }

    private record FileFingerprint(StoredAttachment metadata, String digest) {}

    private String fingerprint(String id, StoredAttachment metadata) throws Exception {
        java.security.MessageDigest hash = java.security.MessageDigest.getInstance("SHA-256");
        if (metadata.media()) {
            byte[] buffer = new byte[64 * 1024];
            try (var reader = openMedia(id, metadata.bytes())) {
                long offset = 0;
                for (int count; (count = reader.readAt(offset, buffer, 0, buffer.length)) != -1;) {
                    hash.update(buffer, 0, count);
                    offset += count;
                }
            } finally {
                Arrays.fill(buffer, (byte) 0);
            }
        } else {
            byte[] plain = readAttachmentFile(id);
            try {
                hash.update(plain);
            } finally {
                Arrays.fill(plain, (byte) 0);
            }
        }
        return android.util.Base64.encodeToString(hash.digest(), android.util.Base64.NO_WRAP);
    }

    private boolean sameAttachment(String left, String right, StoredAttachment metadata) throws Exception {
        if (metadata.media()) {
            try (var a = openMedia(left, metadata.bytes()); var b = openMedia(right, metadata.bytes())) {
                return EncryptedMedia.same(a, b);
            }
        }
        byte[] a = readAttachmentFile(left);
        try {
            byte[] b = readAttachmentFile(right);
            try {
                return Arrays.equals(a, b);
            } finally {
                Arrays.fill(b, (byte) 0);
            }
        } finally {
            Arrays.fill(a, (byte) 0);
        }
    }

    static Map<String, ImageRef> remapImages(Map<String, ImageRef> images, Map<String, String> replacements) {
        if (images.isEmpty() || replacements.isEmpty()) return images;
        Map<String, ImageRef> updated = new HashMap<>();
        for (var item : images.entrySet()) {
            ImageRef image = item.getValue();
            updated.put(item.getKey(), new ImageRef(replacements.getOrDefault(image.id(), image.id()), image.bytes()));
        }
        return updated;
    }

    private boolean expired(Entry entry, int days) {
        return days > 0 && !trash.containsKey(entry.id()) && !entry.pinned() && !reading.contains(entry.id())
                && entry.savedAt() <= System.currentTimeMillis() - days * DAY;
    }

    private ArrayList<Entry> unexpired(int days) {
        ArrayList<Entry> next = new ArrayList<>(entries);
        next.removeIf(entry -> expired(entry, days));
        return next;
    }

    private void prune() throws Exception {
        ArrayList<Entry> next = unexpired(retention);
        if (next.size() != entries.size()) commit(next, retention);
    }

    private void commit(ArrayList<Entry> next, int days) throws Exception {
        commit(next, days, drafts);
    }

    private void commit(ArrayList<Entry> next, int days, List<Draft> nextDrafts) throws Exception {
        commit(next, days, nextDrafts, board);
    }

    private void commit(ArrayList<Entry> next, int days, List<Draft> nextDrafts, ClipBoard nextBoard) throws Exception {
        commit(next, days, nextDrafts, nextBoard, trash);
    }

    private void commit(ArrayList<Entry> next, int days, List<Draft> nextDrafts, ClipBoard nextBoard,
                        Map<String, TrashMark> nextTrash) throws Exception {
        saveSnapshot(new Snapshot(next, nextDrafts, nextBoard, nextTrash, reading, days, true));
    }

    private void saveSnapshot(Snapshot next) throws Exception {
        ClipBoard savedBoard = next.board().withEntries(next.entries());
        Map<String, TrashMark> keptTrash = new HashMap<>();
        Set<String> keptReading = new HashSet<>();
        Set<String> sensitiveIds = new HashSet<>();
        for (Entry entry : next.entries()) {
            TrashMark mark = next.trash().get(entry.id());
            if (mark != null) keptTrash.put(entry.id(), mark);
            if (entry.sensitive()) sensitiveIds.add(entry.id());
            if (next.reading().contains(entry.id())) keptReading.add(entry.id());
        }
        List<Draft> protectedDrafts = new ArrayList<>(next.drafts().size());
        for (Draft draft : next.drafts()) protectedDrafts.add(draft.protectSources(sensitiveIds));
        byte[] plain = encodeSnapshot(new Snapshot(next.entries(), protectedDrafts, savedBoard, keptTrash, keptReading,
                next.days(), true));
        try {
            write(index, encrypt(plain, INDEX_PURPOSE));
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
        entries = next.entries();
        drafts = protectedDrafts;
        reading = keptReading;
        retention = next.days();
        board = savedBoard;
        trash = keptTrash;
        removeOrphanFiles();
    }

    synchronized boolean backupHasPrivateContent() throws Exception {
        load();
        return entries.stream().anyMatch(Entry::sensitive) || drafts.stream().anyMatch(Draft::sensitive);
    }

    synchronized void requireEmptyRestoreTarget() throws Exception {
        load();
        if (!entries.isEmpty() || !drafts.isEmpty() || !board.equals(ClipBoard.initial())) {
            throw new Limit("請在沒有剪輯、垃圾桶項目、拼報或自訂欄位的裝置上還原。");
        }
    }

    synchronized void exportBackup(OutputStream output, char[] password, boolean verified,
                                   PortableBackup.Transfer transfer) throws Exception {
        load();
        if (!verified && backupHasPrivateContent()) throw new Limit("資料含私密內容，請重新驗證後再匯出。");
        PortableBackup.Writer writer = new PortableBackup.Writer(output, password, transfer);
        Snapshot current = new Snapshot(entries, drafts, board, trash, reading, retention, true);
        byte[] plain = encodeSnapshot(current);
        try {
            writer.index(plain);
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
        for (var item : backupAttachments(current).entrySet()) {
            String id = item.getKey();
            StoredAttachment attachment = item.getValue();
            if (attachment.media()) {
                try (var media = openMedia(id, attachment.bytes())) {
                    byte[] buffer = new byte[PortableBackup.CHUNK];
                    try {
                        for (int position = 0; position < attachment.bytes(); position += buffer.length) {
                            int count = Math.min(buffer.length, attachment.bytes() - position);
                            if (media.readAt(position, buffer, 0, count) != count) throw new IOException("Incomplete media");
                            writer.frame(buffer, 0, count);
                        }
                    } finally {
                        Arrays.fill(buffer, (byte) 0);
                    }
                }
            } else {
                byte[] data = readAttachmentFile(id);
                try {
                    if (data.length != attachment.bytes()) throw new IOException("Incomplete attachment");
                    writer.bytes(data);
                } finally {
                    Arrays.fill(data, (byte) 0);
                }
            }
        }
        writer.finish();
    }

    synchronized void restoreBackup(InputStream input, char[] password, PortableBackup.Transfer transfer) throws Exception {
        requireEmptyRestoreTarget();
        List<String> staged = new ArrayList<>();
        boolean committed = false;
        try {
            PortableBackup.Reader reader = new PortableBackup.Reader(input, password, transfer);
            byte[] plain = reader.index();
            Snapshot restored;
            try {
                restored = decodeSnapshot(plain);
            } finally {
                Arrays.fill(plain, (byte) 0);
            }
            validateBackupSnapshot(restored);
            for (var item : backupAttachments(restored).entrySet()) {
                String id = item.getKey();
                StoredAttachment attachment = item.getValue();
                staged.add(id);
                if (attachment.media()) {
                    try (InputStream media = reader.attachment(attachment.bytes())) {
                        int length = EncryptedMedia.write(file(id), media, key(), id, attachment.bytes());
                        if (length != attachment.bytes()) throw new IOException("Incomplete media");
                    }
                } else {
                    byte[] data = reader.bytes(attachment.bytes());
                    try {
                        write(new AtomicFile(file(id)), encrypt(data, id));
                    } finally {
                        Arrays.fill(data, (byte) 0);
                    }
                }
            }
            reader.finish();
            saveSnapshot(restored);
            committed = true;
        } catch (Limit error) {
            throw error;
        } catch (Exception error) {
            throw new Limit("無法還原。請確認備份密碼、檔案是否完整，以及裝置剩餘空間。");
        } finally {
            if (!committed) {
                for (String id : staged) new AtomicFile(file(id)).delete();
            }
        }
    }

    private static void validateBackupSnapshot(Snapshot state) throws IOException {
        Set<String> clipIds = new HashSet<>();
        for (Entry entry : state.entries()) {
            if (!clipIds.add(entry.id()) || (entry.attachment()
                    && !entry.mime().equals("application/pdf") && !supportsImport(entry.mime()))) {
                throw new IOException("Invalid backup clip");
            }
        }
        Set<String> draftIds = new HashSet<>();
        long draftText = 0;
        for (Draft draft : state.drafts()) {
            if (!draftIds.add(draft.id()) || draft.blocks().size() > Draft.MAX_BLOCKS) {
                throw new IOException("Invalid backup draft");
            }
            for (Draft.Block block : draft.blocks()) draftText += block.content().length();
        }
        if (!state.sharedAttachments() || !clipIds.containsAll(state.trash().keySet())
                || !clipIds.containsAll(state.reading()) || state.trash().size() > MAX_TRASH_ENTRIES
                || clipIds.size() - state.trash().size() > MAX_ENTRIES || draftIds.size() > MAX_DRAFTS
                || draftText > MAX_DRAFT_TEXT
                || (state.days() != 0 && state.days() != 7 && state.days() != 30 && state.days() != 90)) {
            throw new IOException("Invalid backup index");
        }
    }

    private static Map<String, StoredAttachment> backupAttachments(Snapshot snapshot) throws IOException {
        // Sorted identifiers make the payload order independent of JSON map ordering.
        Map<String, StoredAttachment> files = new java.util.TreeMap<>();
        for (Entry entry : snapshot.entries()) {
            if (entry.attachment()) addBackupAttachment(files, entry.attachmentId(), entry.bytes(), entry.media());
            for (ImageRef image : entry.images().values()) addBackupAttachment(files, image.id(), image.bytes(), false);
        }
        for (Draft draft : snapshot.drafts()) {
            for (Draft.Block block : draft.blocks()) {
                if (block.attachment()) addBackupAttachment(files, block.attachmentId(), block.bytes(), block.media());
                for (ImageRef image : block.images().values()) addBackupAttachment(files, image.id(), image.bytes(), false);
            }
        }
        long mediaTotal = 0;
        long otherTotal = 0;
        for (StoredAttachment attachment : files.values()) {
            if (attachment.media()) mediaTotal += attachment.bytes();
            else otherTotal += attachment.bytes();
        }
        if (mediaTotal > MAX_AV_TOTAL || otherTotal > MAX_IMAGE_TOTAL) throw new IOException("Backup attachments exceed limits");
        return files;
    }

    private static void addBackupAttachment(Map<String, StoredAttachment> files, String id, int bytes, boolean media)
            throws IOException {
        if (!UUID.fromString(id).toString().equals(id) || bytes <= 0
                || bytes > (media ? MAX_AV_ATTACHMENT : MAX_ATTACHMENT)) throw new IOException("Invalid backup attachment");
        StoredAttachment attachment = new StoredAttachment(bytes, media);
        StoredAttachment previous = files.putIfAbsent(id, attachment);
        if (previous != null && !previous.equals(attachment)) throw new IOException("Conflicting backup attachment");
    }

    private record StoredAttachment(int bytes, boolean media) {}

    private static Map<String, StoredAttachment> storedAttachments(List<Entry> entries, List<Draft> drafts) {
        Map<String, StoredAttachment> retained = new java.util.LinkedHashMap<>();
        for (Entry entry : entries) {
            if (entry.attachment()) {
                retained.put(entry.attachmentId(), new StoredAttachment(entry.bytes(), entry.media()));
            }
            retainImages(retained, entry.images());
        }
        for (Draft draft : drafts) {
            for (Draft.Block block : draft.blocks()) {
                if (block.attachment()) {
                    retained.put(block.attachmentId(), new StoredAttachment(block.bytes(), block.media()));
                }
                retainImages(retained, block.images());
            }
        }
        return retained;
    }

    private static void retainImages(Map<String, StoredAttachment> retained, Map<String, ImageRef> images) {
        for (ImageRef image : images.values()) retained.put(image.id(), new StoredAttachment(image.bytes(), false));
    }

    private void removeOrphanFiles() {
        File[] blobs = folder.listFiles((dir, name) -> name.endsWith(".blob")
                || name.endsWith(".blob.new") || name.endsWith(".blob.bak"));
        if (blobs == null || blobs.length == 0) return;
        var retained = storedAttachments(entries, drafts);
        for (File blob : blobs) {
            String id = blob.getName().substring(0, blob.getName().indexOf('.'));
            if (!retained.containsKey(id)) blob.delete();
        }
    }

    private File file(String id) {
        return new File(folder, id + ".blob");
    }

    private SecretKey key() throws Exception {
        if (key != null) return key;
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        key = (SecretKey) store.getKey(KEY_ALIAS, null);
        if (key == null) {
            if (index.getBaseFile().exists()) throw new IOException("Vault encryption key unavailable");
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build());
            key = generator.generateKey();
        }
        return key;
    }

    private byte[] encrypt(byte[] plain, String purpose) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        cipher.updateAAD(purpose.getBytes(StandardCharsets.UTF_8));
        byte[] nonce = cipher.getIV();
        if (nonce.length != 12) throw new IOException("Unexpected encryption nonce length");
        byte[] encrypted = cipher.doFinal(plain);
        byte[] combined = Arrays.copyOf(nonce, nonce.length + encrypted.length);
        System.arraycopy(encrypted, 0, combined, nonce.length, encrypted.length);
        return combined;
    }

    private byte[] decrypt(byte[] combined, String purpose) throws Exception {
        if (combined.length < 28) throw new IOException("Invalid encrypted data");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, combined, 0, 12));
        cipher.updateAAD(purpose.getBytes(StandardCharsets.UTF_8));
        return cipher.doFinal(combined, 12, combined.length - 12);
    }

    private static void write(AtomicFile target, byte[] bytes) throws IOException {
        FileOutputStream output = target.startWrite();
        try {
            output.write(bytes);
            output.getFD().sync();
            target.finishWrite(output);
        } catch (IOException error) {
            target.failWrite(output);
            throw error;
        }
    }
}
