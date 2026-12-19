package dev.local.clipvault;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Run on an unlocked test device with 剪存's optional app lock disabled. */
public final class PinbaoRegression extends Instrumentation {
    private record Point(float x, float y) {}
    private boolean contentOnly;
    private boolean linksOnly;
    private boolean cardsOnly;
    private boolean markdownMediaOnly;
    private boolean articleImagesOnly;
    private boolean managementOnly;
    private boolean interfaceOnly;
    private boolean attachmentsOnly;
    private boolean attachmentLimitOnly;
    private boolean webExportOnly;
    private boolean markdownSaveOnly;
    private boolean backupOnly;
    private String reportTrashTimings = "";

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        contentOnly = arguments != null && "content".equals(arguments.getString("scope"));
        linksOnly = arguments != null && "links".equals(arguments.getString("scope"));
        cardsOnly = arguments != null && "cards".equals(arguments.getString("scope"));
        markdownMediaOnly = arguments != null && "markdown-media".equals(arguments.getString("scope"));
        articleImagesOnly = arguments != null && "article-images".equals(arguments.getString("scope"));
        managementOnly = arguments != null && "management".equals(arguments.getString("scope"));
        interfaceOnly = arguments != null && "interface".equals(arguments.getString("scope"));
        attachmentsOnly = arguments != null && "attachments".equals(arguments.getString("scope"));
        attachmentLimitOnly = arguments != null && "attachment-limit".equals(arguments.getString("scope"));
        webExportOnly = arguments != null && "web-export".equals(arguments.getString("scope"));
        markdownSaveOnly = arguments != null && "markdown-save".equals(arguments.getString("scope"));
        backupOnly = arguments != null && "backup".equals(arguments.getString("scope"));
        start();
    }

    @Override public void onStart() {
        Bundle report = new Bundle();
        try {
            Vault vault = Vault.get(getTargetContext());
            if (backupOnly) {
                portableBackup();
                backupPicker(vault, UUID.randomUUID().toString());
            } else if (markdownSaveOnly) {
                markdownSave(vault, UUID.randomUUID().toString());
            } else if (webExportOnly) {
                webExport(vault, UUID.randomUUID().toString());
            } else if (attachmentLimitOnly) {
                mediaSizeLimit(vault, UUID.randomUUID().toString());
            } else if (attachmentsOnly) {
                localAttachments(vault, UUID.randomUUID().toString());
            } else if (interfaceOnly) {
                cardInterface(vault, UUID.randomUUID().toString());
            } else if (managementOnly) {
                cardManagement(vault, UUID.randomUUID().toString());
                cardManagementProtection(vault, UUID.randomUUID().toString());
                trashCapacity();
            } else {
                if (!contentOnly && !linksOnly && !cardsOnly && !markdownMediaOnly && !articleImagesOnly) {
                    checklist();
                    arrangement();
                    privacy(vault, UUID.randomUUID().toString());
                    sourceUpdates(vault, UUID.randomUUID().toString());
                    reorder(vault, UUID.randomUUID().toString());
                    workspace(vault, UUID.randomUUID().toString());
                }
                if (!articleImagesOnly) {
                    if (!linksOnly && !cardsOnly && !markdownMediaOnly) contentEditing(vault, UUID.randomUUID().toString());
                    if (!cardsOnly && !markdownMediaOnly) linkPreviews(vault, UUID.randomUUID().toString());
                    if (!linksOnly && !markdownMediaOnly) sharedCards(vault, UUID.randomUUID().toString());
                    if (!linksOnly && !cardsOnly) markdownMedia(vault, UUID.randomUUID().toString());
                }
                if (!linksOnly && !cardsOnly && !markdownMediaOnly) articleImages(vault, UUID.randomUUID().toString());
            }
            var config = getTargetContext().getResources().getConfiguration();
            int dpi = getTargetContext().getResources().getDisplayMetrics().densityDpi;
            String suite = backupOnly ? "portable backup" : markdownSaveOnly ? "Pinbao Markdown saving" : webExportOnly ? "offline web ZIP" : attachmentLimitOnly ? "100 MiB attachment limit" : attachmentsOnly ? "local attachments" : interfaceOnly ? "card interface" : managementOnly ? "card management" : articleImagesOnly ? "article image round trip" : markdownMediaOnly ? "Markdown media"
                    : cardsOnly ? "shared cards" : linksOnly ? "URL and video preview"
                    : (contentOnly ? "" : "Pinbao, ") + "content editing, previews, and shared cards";
            report.putString("stream", "PASS " + suite + " at " + config.screenWidthDp
                    + "dp, font scale " + config.fontScale + ", density " + dpi + "dpi\n" + reportTrashTimings);
            finish(Activity.RESULT_OK, report);
        } catch (Throwable error) {
            report.putString("stream", android.util.Log.getStackTraceString(error));
            finish(Activity.RESULT_CANCELED, report);
        }
    }

    private void portableBackup() throws Exception {
        var directory = java.nio.file.Files.createTempDirectory(getTargetContext().getCacheDir().toPath(), "backup-");
        char[] password = "test vault backup passphrase".toCharArray();
        char[] wrong = "test wrong backup passphrase".toCharArray();
        try {
            var originalFolder = java.nio.file.Files.createDirectory(directory.resolve("original"));
            var destinationFolder = java.nio.file.Files.createDirectory(directory.resolve("destination"));
            Vault original = isolatedBackupVault(originalFolder);
            Vault destination = isolatedBackupVault(destinationFolder);
            // Give the source a different local key from the destination.
            var keyField = Vault.class.getDeclaredField("key");
            keyField.setAccessible(true);
            var keyGenerator = javax.crypto.KeyGenerator.getInstance("AES");
            keyGenerator.init(256);
            keyField.set(original, keyGenerator.generateKey());

            ClipBoard board = original.board();
            ClipBoard configured = board.add("待整理");
            original.updateBoard(board, configured);
            Vault.Entry privateNote = original.addText("私密備份測試", "https://example.com/", TextFormat.MARKDOWN_CARD, true, "私密標題");
            original.updateDetails(privateNote.id(), "驗收", "私密標題");
            original.setPinned(privateNote.id(), true);
            original.moveClip(privateNote.id(), board.first().id(), configured.columns().get(1).id());
            byte[] pdf;
            var document = new android.graphics.pdf.PdfDocument();
            try {
                var page = document.startPage(new android.graphics.pdf.PdfDocument.PageInfo.Builder(20, 20, 1).create());
                document.finishPage(page);
                var bytes = new java.io.ByteArrayOutputStream();
                document.writeTo(bytes);
                pdf = bytes.toByteArray();
            } finally {
                document.close();
            }
            String pdfId = UUID.randomUUID().toString();
            var encrypt = Vault.class.getDeclaredMethod("encrypt", byte[].class, String.class);
            encrypt.setAccessible(true);
            java.nio.file.Files.write(originalFolder.resolve("vault").resolve(pdfId + ".blob"),
                    (byte[]) encrypt.invoke(original, pdf, pdfId));
            var rows = new ArrayList<>(original.list());
            rows.add(new Vault.Entry(pdfId, "application/pdf", "舊附件.pdf", System.currentTimeMillis(), pdf.length,
                    false, false, false, "", "", "", TextFormat.PLAIN));
            var commit = Vault.class.getDeclaredMethod("commit", ArrayList.class, int.class);
            commit.setAccessible(true);
            commit.invoke(original, rows, original.retentionDays());
            Vault.Entry removed = original.addText("在垃圾桶", false, "");
            original.trashClips(Set.of(removed.id()), false);

            int mediaSize = 27 * 1024 * 1024;
            Vault.Entry audio;
            try (var stream = silentWave(mediaSize)) {
                audio = original.saveMedia("audio/wav", "測試.wav", stream, false, "", null, false).entry();
            }
            byte[] image = {1, 2, 3, 4};
            Vault.Entry picture = original.addAttachment("image/png", "共有.png", image, false, "");
            var inline = new Vault.ImageRef(picture.attachmentId(), picture.bytes());
            var copied = new Article.Copied("![同一張圖片](images/image.png)", java.util.Map.of("images/image.png", inline));
            Vault.Entry markdown = original.saveCopiedArticle(copied, false, "", null, false).entry();
            Draft first = original.createDraft("含私密內容的拼報");
            Draft article = original.addDraftClips(first.id(), List.of(privateNote.id(), picture.id(), audio.id(), audio.id(), markdown.id()), true);
            original.updateDraft(article, article.group(Set.of(article.blocks().get(0).id(),
                    article.blocks().get(1).id()), "串聯", 1));
            Draft other = original.createDraft("共用附件的拼報");
            original.addDraftClips(other.id(), List.of(audio.id(), picture.id()), false);

            try {
                original.exportBackup(new java.io.ByteArrayOutputStream(), password, false, new PortableBackup.Transfer());
                throw new AssertionError("Unverified export must not include private data");
            } catch (Vault.Limit expected) {
                check(expected.getMessage().contains("驗證"), "private archive needs verification");
            }
            var backup = directory.resolve("data.clipsave");
            try (var output = java.nio.file.Files.newOutputStream(backup)) {
                original.exportBackup(output, password, true, new PortableBackup.Transfer());
            }
            long size = java.nio.file.Files.size(backup);
            check(size > mediaSize && size < mediaSize * 2L, "27 MiB media is written once despite three Pinbao references");

            expectBackupFailure(destination, backup, wrong, new PortableBackup.Transfer());
            var interrupted = new PortableBackup.Transfer();
            try (var stream = new java.io.FilterInputStream(java.nio.file.Files.newInputStream(backup)) {
                private int received;
                @Override public int read(byte[] data, int offset, int count) throws java.io.IOException {
                    int read = super.read(data, offset, count);
                    if (read > 0 && (received += read) > 1024 * 1024) interrupted.cancel();
                    return read;
                }
            }) {
                try {
                    destination.restoreBackup(stream, password, interrupted);
                    throw new AssertionError("Mid-transfer cancellation must be reported");
                } catch (Vault.Limit expected) {
                    check(expected.getMessage().contains("取消"), "restore remains cancellable while streaming");
                }
            }
            var truncated = directory.resolve("truncated.clipsave");
            try (var source = java.nio.file.Files.newInputStream(backup);
                 var output = java.nio.file.Files.newOutputStream(truncated)) {
                byte[] buffer = new byte[64 * 1024];
                long remaining = size - 1;
                while (remaining > 0) {
                    int read = source.read(buffer, 0, (int) Math.min(remaining, buffer.length));
                    if (read < 0) throw new java.io.EOFException();
                    output.write(buffer, 0, read);
                    remaining -= read;
                }
            }
            expectBackupFailure(destination, truncated, password, new PortableBackup.Transfer());
            destination.requireEmptyRestoreTarget();
            try (var files = java.nio.file.Files.list(destinationFolder.resolve("vault"))) {
                check(files.findAny().isEmpty(), "failed and cancelled restores leave no committed index or orphan file");
            }

            try (var input = java.nio.file.Files.newInputStream(backup)) {
                destination.restoreBackup(input, password, new PortableBackup.Transfer());
            }
            Vault reopened = isolatedBackupVault(destinationFolder);
            check(reopened.list().equals(original.list()) && reopened.board().equals(original.board())
                    && reopened.trashed().equals(original.trashed()), "clips, columns, privacy, and trash restore after reopening");
            check(reopened.drafts().equals(original.drafts()) && reopened.draft(first.id()).sensitive(),
                    "ordered Pinbao blocks, groups, and privacy survive restore");
            check(Arrays.equals(reopened.attachmentData(picture.id()), image)
                    && Arrays.equals(reopened.inlineImage(reopened.entry(markdown.id()).images().get("images/image.png")), image),
                    "the same image remains readable as an attachment and inside Markdown");
            check(Arrays.equals(reopened.attachmentData(pdfId), pdf), "legacy PDF bytes remain readable");
            try (var reader = reopened.mediaReader(audio.id())) {
                byte[] tail = new byte[8];
                check(reader.getSize() == mediaSize && reader.readAt(mediaSize - tail.length, tail, 0, tail.length) == tail.length,
                        "the destination can seek to the end of locally encrypted media");
            }
            try (var files = java.nio.file.Files.list(destinationFolder.resolve("vault"))) {
                check(files.filter(file -> file.toString().endsWith(".blob")).count() == 3,
                        "restored media, image, and PDF each occupy a single vault file");
            }
            expectBackupFailure(reopened, backup, password, new PortableBackup.Transfer());
            check(reopened.list().equals(original.list()), "restore into an occupied vault leaves the data unchanged");
        } finally {
            Arrays.fill(password, '\0');
            Arrays.fill(wrong, '\0');
            try (var files = java.nio.file.Files.walk(directory)) {
                for (var path : files.sorted(java.util.Comparator.reverseOrder()).toArray(java.nio.file.Path[]::new)) {
                    java.nio.file.Files.delete(path);
                }
            }
        }
    }

    private Vault isolatedBackupVault(java.nio.file.Path directory) throws Exception {
        var context = new android.content.ContextWrapper(getTargetContext()) {
            @Override public java.io.File getNoBackupFilesDir() { return directory.toFile(); }
        };
        var constructor = Vault.class.getDeclaredConstructor(android.content.Context.class);
        constructor.setAccessible(true);
        return constructor.newInstance(context);
    }

    private static void expectBackupFailure(Vault vault, java.nio.file.Path file, char[] password,
                                            PortableBackup.Transfer transfer) throws Exception {
        try (var input = java.nio.file.Files.newInputStream(file)) {
            vault.restoreBackup(input, password, transfer);
            throw new AssertionError("Invalid or disallowed backup must fail");
        } catch (Vault.Limit expected) {
            // The caller verifies the original vault and staging directory are intact.
        }
    }

    private void backupPicker(Vault vault, String marker) throws Exception {
        var resolver = getTargetContext().getContentResolver();
        var values = new android.content.ContentValues();
        values.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "backup-" + marker + ".clipsave");
        values.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream");
        var destination = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        check(destination != null, "backup document destination");
        Vault.Entry clip = vault.addText("備份選檔 " + marker, false, "");
        MainActivity ui = (MainActivity) startActivitySync(new Intent(getTargetContext(), MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            await(() -> onMain(() -> ui.canAct() && action(ui, "剪輯更多") != null), "backup settings fixture ready");
            onMain(() -> action(ui, "剪輯更多").performClick());
            onMain(() -> choose(dialog(ui).getListView(), "隱私設定"));
            onMain(() -> choose(dialog(ui).getListView(), "匯出加密備份"));
            await(() -> onMain(() -> dialog(ui) != null && named(dialogRoot(ui), "匯出加密備份") != null),
                    "backup confirmation shown");
            var filter = new android.content.IntentFilter(Intent.ACTION_CREATE_DOCUMENT);
            filter.addDataType("application/octet-stream");
            filter.addCategory(Intent.CATEGORY_OPENABLE);
            ActivityMonitor monitor = addMonitor(filter, new ActivityResult(Activity.RESULT_OK, new Intent().setData(destination)), true);
            try {
                onMain(() -> dialog(ui).getButton(AlertDialog.BUTTON_POSITIVE).performClick());
                await(() -> onMain(() -> dialog(ui) != null && named(dialogRoot(ui), "設定備份密碼") != null),
                        "password is entered after the document picker returns");
                runOnMainSync(() -> {
                    var alert = dialog(ui);
                    var fields = (ViewGroup) editInput(ui).getParent();
                    ((EditText) fields.getChildAt(0)).setText("test backup picker password");
                    ((EditText) fields.getChildAt(1)).setText("different backup password");
                    alert.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                    check(dialog(ui) == alert, "mismatched confirmation cannot export");
                    ((EditText) fields.getChildAt(1)).setText("test backup picker password");
                    alert.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                });
                await(() -> onMain(() -> ui.canAct() && dialog(ui) == null), "export worker completes");
                var directory = java.nio.file.Files.createTempDirectory(getTargetContext().getCacheDir().toPath(), "backup-picker-");
                char[] password = "test backup picker password".toCharArray();
                try (var input = resolver.openInputStream(destination)) {
                    Vault restored = isolatedBackupVault(directory);
                    restored.restoreBackup(input, password, new PortableBackup.Transfer());
                    check(restored.entry(clip.id()).equals(clip), "the picker export can be restored with its password");
                } finally {
                    Arrays.fill(password, '\0');
                    try (var files = java.nio.file.Files.walk(directory)) {
                        for (var path : files.sorted(java.util.Comparator.reverseOrder()).toArray(java.nio.file.Path[]::new)) {
                            java.nio.file.Files.delete(path);
                        }
                    }
                }
            } finally {
                removeMonitor(monitor);
            }
        } finally {
            runOnMainSync(ui::finish);
            vault.delete(clip.id());
            resolver.delete(destination, null, null);
        }
    }

    private void markdownSave(Vault vault, String marker) throws Exception {
        Draft created = vault.createDraft("儲存測試 " + marker);
        MainActivity ui = (MainActivity) startActivitySync(new Intent(getTargetContext(), MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        String longText = "長文 " + marker + "\n\n" + "舊內容 ".repeat(960);
        try {
            await(() -> onMain(() -> ui.canAct() && action(ui, "拼報") != null), "Markdown fixture is ready");
            onMain(() -> action(ui, "拼報").performClick());
            await(() -> onMain(() -> ui.canAct() && named(root(ui), created.title()) != null), "Pinbao shelf");
            onMain(() -> button((View) named(root(ui), created.title()).getParent(), "開啟").performClick());
            await(() -> onMain(() -> ui.canAct() && action(ui, "新增區塊") != null), "Pinbao editor");
            onMain(() -> action(ui, "新增區塊").performClick());
            selectPickerRow(ui, "Markdown");
            runOnMainSync(() -> {
                editInput(ui).setText(longText);
                ui.onPause();
            });
            await(() -> draftContains(vault, created.id(), longText), "autosave writes the new block before resume");
            runOnMainSync(ui::onResume);
            await(() -> onMain(() -> ui.canAct() && dialog(ui) == null && named(root(ui), longText) != null),
                    "resume applies the successful autosave and closes the editor");
            Draft autosaved = vault.draft(created.id());
            check(autosaved.blocks().size() == 1, "one insertion after background autosave");

            onMain(() -> cardAction(ui, longText, "卡片選項").performClick());
            onMain(() -> choose(dialog(ui).getListView(), "編輯"));
            String updated = "返回儲存 " + marker;
            runOnMainSync(() -> editInput(ui).setText(updated));
            Draft renamed = vault.updateDraft(autosaved, autosaved.withContent("更名 " + marker, autosaved.blocks()));
            runOnMainSync(() -> {
                var editor = dialog(ui);
                editor.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN,
                        android.view.KeyEvent.KEYCODE_BACK));
                editor.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP,
                        android.view.KeyEvent.KEYCODE_BACK));
            });
            await(() -> onMain(() -> ui.canAct() && dialog(ui) == null && named(root(ui), updated) != null),
                    "Back saves even when the draft title has changed");
            Draft saved = vault.draft(created.id());
            check(saved.title().equals(renamed.title()) && saved.blocks().size() == 1
                    && saved.blocks().get(0).id().equals(autosaved.blocks().get(0).id()),
                    "editing keeps the current title and the original block identity");

            onMain(() -> cardAction(ui, updated, "卡片選項").performClick());
            onMain(() -> choose(dialog(ui).getListView(), "編輯"));
            String conflicting = "另一處的內容 " + marker;
            Draft revised = vault.updateDraft(saved, saved.withContent(saved.title(),
                    List.of(saved.blocks().get(0).withContent(conflicting))));
            String unsaved = "保留這段輸入 " + marker;
            runOnMainSync(() -> {
                editInput(ui).setText(unsaved);
                dialog(ui).getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            });
            await(() -> onMain(() -> ui.canAct() && dialog(ui) != null && editInput(ui).isEnabled()
                    && editInput(ui).getText().toString().equals(unsaved)), "a conflicting save keeps the editable input");
            check(vault.draft(created.id()).equals(revised), "a conflicting save preserves the stored version");
            onMain(() -> dialog(ui).getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
            await(() -> onMain(() -> dialogField(ui, "overlay") != null), "discard warning for unsaved changes");
        } finally {
            runOnMainSync(ui::finish);
            vault.deleteDraft(vault.draft(created.id()));
        }
    }

    private static boolean draftContains(Vault vault, String draftId, String body) {
        try {
            return vault.draft(draftId).blocks().stream().anyMatch(block -> block.content().equals(body));
        } catch (Exception error) {
            throw new AssertionError(error);
        }
    }

    private void webExport(Vault vault, String marker) throws Exception {
        var resolver = getTargetContext().getContentResolver();
        String filename = "驗收網頁-" + marker + ".zip";
        var values = new android.content.ContentValues();
        values.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, filename);
        values.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/zip");
        var destination = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        check(destination != null, "web export destination");
        Draft created = vault.createDraft("網頁輸出 " + marker);
        MainActivity screen = null;
        ArrayList<String> fixtures = new ArrayList<>();
        try {
            var image = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888);
            image.eraseColor(Color.BLUE);
            var png = new java.io.ByteArrayOutputStream();
            image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, png);
            image.recycle();
            Vault.Entry picture = vault.addAttachment("image/png", "封面.png", png.toByteArray(), false, "");
            fixtures.add(picture.id());
            Vault.Entry video;
            try (var input = getContext().getAssets().open("local-media/blue.mp4")) {
                video = vault.saveMedia("video/mp4", "影片 & 範例.mp4", input, false, "", null, false).entry();
            }
            fixtures.add(video.id());
            Vault.Entry audio;
            try (var input = getContext().getAssets().open("local-media/tone.mp3")) {
                audio = vault.saveMedia("audio/mpeg", "音訊.mp3", input, false, "", null, false).entry();
            }
            fixtures.add(audio.id());
            String markdown = "## 從剪輯到文章\n\n- [x] 排好順序\n\n"
                    + "[資料來源](https://example.com/)\n\n![遠端圖](https://example.com/track.png)\n\n"
                    + "<script>alert(1)</script>\n\n[危險網址](javascript:alert%281%29)";
            Draft withText = vault.updateDraft(created, created.withContent(created.title(),
                    List.of(Draft.Block.text(Draft.Block.Kind.TEXT.mime, markdown, TextFormat.MARKDOWN_CARD))));
            Draft article = vault.addDraftClips(withText.id(), List.of(picture.id(), audio.id(), video.id(), video.id()), false);

            var raw = new java.io.ByteArrayOutputStream();
            Article.writeZip(vault, article, raw);
            try (var zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(raw.toByteArray()))) {
                check(zip.getNextEntry().getName().equals("article.md")
                        && new String(readBytes(zip), StandardCharsets.UTF_8).contains("下載影片"), "Markdown ZIP remains portable");
            }

            var webBytes = new java.io.ByteArrayOutputStream();
            Article.writeZip(vault, article, webBytes, Article.ZipFormat.WEB);
            try (var zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(webBytes.toByteArray()))) {
                check(zip.getNextEntry().getName().equals("index.html"), "web archive is valid before picker integration");
            }

            screen = (MainActivity) startActivitySync(new Intent(getTargetContext(), MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            MainActivity ui = screen;
            await(() -> onMain(() -> ui.canAct() && action(ui, "拼報") != null), "export fixture ready");
            onMain(() -> action(ui, "拼報").performClick());
            await(() -> onMain(() -> ui.canAct() && named(root(ui), article.title()) != null), "web export draft on shelf");
            onMain(() -> button((View) named(root(ui), article.title()).getParent(), "開啟").performClick());
            await(() -> onMain(() -> ui.canAct() && action(ui, "匯出 ZIP") != null), "export toolbar");
            onMain(() -> action(ui, "匯出 ZIP").performClick());
            onMain(() -> choose(dialog(ui).getListView(), "網頁 ZIP"));
            await(() -> onMain(() -> dialog(ui) != null && named(dialogRoot(ui), "匯出網頁 ZIP") != null),
                    "web export confirmation explains how to open it");

            var filter = new android.content.IntentFilter(Intent.ACTION_CREATE_DOCUMENT);
            filter.addDataType("application/zip");
            filter.addCategory(Intent.CATEGORY_OPENABLE);
            ActivityMonitor monitor = addMonitor(filter, new ActivityResult(Activity.RESULT_OK,
                    new Intent().setData(destination)), true);
            try {
                onMain(() -> dialog(ui).getButton(AlertDialog.BUTTON_POSITIVE).performClick());
                await(() -> monitor.getHits() == 1, "create-document result delivered");
                java.util.Map<String, byte[]> entries = new java.util.HashMap<>();
                await(() -> {
                    try (var input = resolver.openInputStream(destination);
                         var zip = new java.util.zip.ZipInputStream(input)) {
                        entries.clear();
                        for (java.util.zip.ZipEntry file; (file = zip.getNextEntry()) != null;) {
                            entries.put(file.getName(), readBytes(zip));
                        }
                        return entries.size() == 4;
                    } catch (java.io.IOException pending) {
                        return false;
                    }
                }, "web ZIP contains one HTML page and three unique files");
                check(monitor.getHits() == 1, "web export opens the ZIP picker once");
                String html = new String(entries.get("index.html"), StandardCharsets.UTF_8);
                var page = org.jsoup.Jsoup.parse(html);
                check(page.title().equals(article.title()) && page.selectFirst("h2").text().equals("從剪輯到文章")
                        && page.select("input[checked][disabled]").size() == 1, "body and tasks render as HTML");
                check(page.select("audio[controls]").size() == 1 && page.select("video[controls]").size() == 2
                        && page.select("video").get(0).attr("src").equals(page.select("video").get(1).attr("src")),
                        "browser players share repeated video payloads");
                for (var asset : page.select("img[src], audio[src], video[src]")) {
                    check(entries.containsKey(asset.attr("src")), "embedded media refers to a bundled relative path");
                }
                check(page.select("img[src]").size() == 1 && page.select("a[href=https://example.com/]").size() == 1
                        && page.select("script, a[href^=javascript:]").isEmpty()
                        && page.select("meta[http-equiv=Content-Security-Policy]").size() == 1,
                        "offline page packages local images, retains links, and escapes active markup");
            } finally {
                removeMonitor(monitor);
            }
        } finally {
            if (screen != null) runOnMainSync(screen::finish);
            vault.deleteDraft(vault.draft(created.id()));
            vault.deleteClips(Set.copyOf(fixtures));
            resolver.delete(destination, null, null);
        }
    }

    private void mediaSizeLimit(Vault vault, String marker) throws Exception {
        int limit = 100 * 1024 * 1024;
        Vault.Entry exact;
        try (var input = silentWave(limit)) {
            exact = vault.saveMedia("audio/wav", marker + ".wav", input, false, "", null, false).entry();
        }
        try {
            check(exact.bytes() == limit, "exactly 100 MiB imports");
            try (var source = vault.mediaReader(exact.id())) {
                check(source.getSize() == limit && source.readAt(limit - 8L, new byte[8], 0, 8) == 8,
                        "seek to the end of the encrypted 100 MiB file");
            }
            java.io.File folder = new java.io.File(getTargetContext().getNoBackupFilesDir(), "vault");
            Set<String> before = Set.of(folder.list());
            try (var input = silentWave(limit + 2)) {
                vault.saveMedia("audio/wav", marker + "-oversize.wav", input, false, "", null, false);
                throw new AssertionError("a file over 100 MiB must be rejected");
            } catch (Vault.Limit expected) {
                check(expected.getMessage().contains("100 MiB") && before.equals(Set.of(folder.list())),
                        "oversized import leaves no staged file");
            }
        } finally {
            vault.deleteClips(Set.of(exact.id()));
        }
    }

    private static java.io.InputStream silentWave(int length) {
        var header = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        header.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(length - 8)
                .put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(44_100).putInt(88_200).putShort((short) 2).putShort((short) 16)
                .put("data".getBytes(StandardCharsets.US_ASCII)).putInt(length - 44);
        return new java.io.InputStream() {
            private int position;
            @Override public int read() {
                if (position == length) return -1;
                int value = position < header.capacity() ? header.get(position) & 0xff : 0;
                position++;
                return value;
            }

            @Override public int read(byte[] data, int offset, int count) {
                if (count == 0) return 0;
                if (position == length) return -1;
                int size = Math.min(count, length - position);
                int copied = Math.max(0, Math.min(size, header.capacity() - position));
                if (copied > 0) System.arraycopy(header.array(), position, data, offset, copied);
                Arrays.fill(data, offset + copied, offset + size, (byte) 0);
                position += size;
                return size;
            }
        };
    }

    private void localAttachments(Vault vault, String marker) throws Exception {
        attachmentPreflight();
        encryptedMediaRecords();
        consolidateLegacyFiles();
        sharedPinbaoFiles(vault, marker);
        var resolver = getTargetContext().getContentResolver();
        String audioName = "播放驗收-" + marker + ".mp3";
        var values = new android.content.ContentValues();
        values.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, audioName);
        values.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "audio/mpeg");
        var audioFile = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        check(audioFile != null, "local audio picker fixture");
        MainActivity screen = null;
        ArrayList<String> fixtures = new ArrayList<>();
        String publicVideo = "影片-" + marker + ".mp4";
        String privateName = "私密-" + marker + ".m4a";
        try {
            try (var output = resolver.openOutputStream(audioFile);
                 var input = getContext().getAssets().open("local-media/tone.mp3")) {
                byte[] buffer = new byte[4096];
                for (int count; (count = input.read(buffer)) != -1;) output.write(buffer, 0, count);
            }
            Vault.Entry video;
            try (var input = getContext().getAssets().open("local-media/blue.mp4")) {
                video = vault.saveMedia("video/mp4", publicVideo, input, false, "", null, false).entry();
            }
            fixtures.add(video.id());
            Vault.Entry fallback;
            try (var input = getContext().getAssets().open("local-media/black-midpoint.mp4")) {
                fallback = vault.saveMedia("video/mp4", marker + "-fallback.mp4", input, false, "", null, false).entry();
            }
            try {
                var cover = VideoCover.load(vault, fallback.id());
                check(cover != null, "a black midpoint falls back to another frame");
                int pixel = cover.getPixel(cover.getWidth() / 2, cover.getHeight() / 2);
                cover.recycle();
                check(Color.green(pixel) > 180 && Color.red(pixel) < 60 && Color.blue(pixel) < 60,
                        "the 25% frame is chosen before the 75% frame");
            } finally {
                vault.deleteClips(Set.of(fallback.id()));
            }
            Vault.Entry secret;
            try (var input = getContext().getAssets().open("local-media/tone.m4a")) {
                secret = vault.saveMedia("audio/mp4", privateName, input, true, "", null, false).entry();
            }
            fixtures.add(secret.id());
            check(video.canAddToPinbao() && secret.canAddToPinbao(), "local media is available to Pinbao");
            screen = (MainActivity) startActivitySync(new Intent(getTargetContext(), MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            MainActivity ui = screen;
            await(() -> onMain(() -> ui.canAct() && action(ui, "匯入附件") != null
                    && root(ui).findViewWithTag(video.id()) != null), "attachments ready");

            var picker = new android.content.IntentFilter(Intent.ACTION_OPEN_DOCUMENT);
            picker.addDataType("*/*");
            picker.addCategory(Intent.CATEGORY_OPENABLE);
            ActivityMonitor monitor = addMonitor(picker, new ActivityResult(Activity.RESULT_OK,
                    new Intent().setData(audioFile)), true);
            try {
                onMain(() -> action(ui, "匯入附件").performClick());
                await(() -> onMain(() -> dialog(ui) != null
                        && named(dialogRoot(ui), "收錄剪輯") != null), "document picker opens capture confirmation");
                onMain(() -> dialog(ui).getButton(AlertDialog.BUTTON_POSITIVE).performClick());
                await(() -> onMain(() -> ui.canAct() && named(root(ui), audioName) != null),
                        "selected MP3 imported from the document URI");
                check(monitor.getHits() == 1, "picker launched once");
            } finally {
                removeMonitor(monitor);
            }

            Vault.Entry audio = vault.list().stream().filter(entry -> entry.content().equals(audioName))
                    .findFirst().orElseThrow();
            fixtures.add(audio.id());
            check(audio.media() && audio.audio() && audio.bytes() > 0, "audio metadata persisted");
            try (var input = resolver.openInputStream(AttachmentProvider.uri(ui, audio.id()));
                 var expected = getContext().getAssets().open("local-media/tone.mp3")) {
                check(Arrays.equals(readBytes(input), readBytes(expected)), "clipboard provider streams original audio");
            }

            onMain(() -> button(root(ui), "連結").performClick());
            check(onMain(() -> root(ui).findViewWithTag(video.id()) == null
                    && root(ui).findViewWithTag(audio.id()) == null), "local media is excluded from URL filters");
            onMain(() -> button(root(ui), "私密").performClick());
            check(onMain(() -> {
                View card = root(ui).findViewWithTag(secret.id());
                return card != null && described(card, "私密剪輯，查看需要驗證") != null
                        && named(card, privateName) == null && action(ui, "暫停播放") == null;
            }), "private media hides the filename and player");
            onMain(() -> action(ui, "篩選 附件").performClick());
            check(onMain(() -> root(ui).findViewWithTag(audio.id()) != null
                    && root(ui).findViewWithTag(video.id()) != null && root(ui).findViewWithTag(secret.id()) == null),
                    "attachments filter keeps public audio and video");

            runOnMainSync(() -> {
                View cover = described(root(ui).findViewWithTag(video.id()), "影片縮圖");
                cover.requestRectangleOnScreen(new android.graphics.Rect(0, 0, cover.getWidth(), cover.getHeight()), true);
            });
            await(() -> onMain(() -> described(root(ui).findViewWithTag(video.id()), "影片縮圖")
                    instanceof android.widget.ImageView cover && cover.getDrawable() != null),
                    "visible video shows an offline thumbnail");
            playLocal(ui, audio.id(), "播放本機音訊");
            await(() -> onMain(() -> action(ui, "暫停播放") != null), "MP3 starts inline");
            onMain(() -> action(ui, "暫停播放").performClick());
            check(onMain(() -> action(ui, "繼續播放") != null), "pause exposes resume");
            dragMediaProgress(ui);
            await(() -> onMain(() -> action(ui, "播放進度") instanceof android.widget.SeekBar seek
                    && seek.getProgress() >= seek.getMax() / 2 && action(ui, "繼續播放") != null),
                    "dragging the seek bar advances playback without swiping the card");
            onMain(() -> action(ui, "繼續播放").performClick());
            playLocal(ui, video.id(), "播放本機影片");
            await(() -> onMain(() -> {
                View card = root(ui).findViewWithTag(video.id());
                return described(card, "暫停播放") != null && find(card, v -> v instanceof android.view.TextureView) != null;
            }), "MP4 plays into an inline surface");
            check(onMain(() -> described(root(ui).findViewWithTag(audio.id()), "停止播放") == null),
                    "starting the second player releases the first");
            runOnMainSync(() -> ui.onBackPressed());
            check(onMain(() -> action(ui, "停止播放") == null), "back stops playback before leaving");
            playLocal(ui, audio.id(), "播放本機音訊");
            await(() -> onMain(() -> action(ui, "暫停播放") != null), "play again");
            Draft created = vault.createDraft("附件播放器 " + marker);
            try {
                vault.addDraftClips(created.id(), List.of(video.id()), false);
                onMain(() -> action(ui, "拼報").performClick());
                check(onMain(() -> action(ui, "停止播放") == null), "leaving the clip screen releases the player");
                await(() -> onMain(() -> ui.canAct() && named(root(ui), created.title()) != null), "media draft on shelf");
                onMain(() -> button((View) named(root(ui), created.title()).getParent(), "開啟").performClick());
                await(() -> onMain(() -> ui.canAct() && action(ui, "播放本機影片") != null), "Pinbao video playback entry");
                onMain(() -> action(ui, "播放本機影片").performClick());
                await(() -> onMain(() -> action(ui, "暫停播放") != null), "local film plays inside Pinbao");
                onMain(() -> action(ui, "停止播放").performClick());
            } finally {
                vault.deleteDraft(vault.draft(created.id()));
            }

            vault.trashClips(Set.of(audio.id()), false);
            try {
                vault.mediaReader(audio.id()).close();
                throw new AssertionError("trashed files cannot be opened for playback");
            } catch (java.io.IOException expected) {
                vault.restoreClips(Set.of(audio.id()));
            }
            try (var restored = vault.mediaReader(audio.id())) {
                check(restored.getSize() == audio.bytes(), "restoring preserves the encrypted media bytes");
            }
            vault.trashClips(Set.of(audio.id()), false);
            vault.purgeClips(Set.of(audio.id()), false);
            fixtures.remove(audio.id());
            var vaultDir = new java.io.File(getTargetContext().getNoBackupFilesDir(), "vault");
            check(!new java.io.File(vaultDir, audio.id() + ".blob").exists(), "purge deletes the encrypted media file");
        } finally {
            if (screen != null) runOnMainSync(screen::finish);
            if (!fixtures.isEmpty()) vault.deleteClips(Set.copyOf(fixtures));
            resolver.delete(audioFile, null, null);
        }
    }

    private void consolidateLegacyFiles() throws Exception {
        var dir = java.nio.file.Files.createTempDirectory(getTargetContext().getCacheDir().toPath(), "legacy-files-");
        try {
            var context = new android.content.ContextWrapper(getTargetContext()) {
                @Override public java.io.File getNoBackupFilesDir() { return dir.toFile(); }
            };
            var constructor = Vault.class.getDeclaredConstructor(android.content.Context.class);
            constructor.setAccessible(true);
            Vault old = constructor.newInstance(context);
            var encrypt = Vault.class.getDeclaredMethod("encrypt", byte[].class, String.class);
            encrypt.setAccessible(true);
            var folder = java.nio.file.Files.createDirectory(dir.resolve("vault"));
            byte[] image = {1, 2, 3, 4};
            String firstId = UUID.randomUUID().toString();
            String secondId = UUID.randomUUID().toString();
            var first = new Vault.Entry(firstId, "image/png", "first.png", 1, image.length, false, false,
                    false, "", "", "", TextFormat.PLAIN);
            var second = new Vault.Entry(secondId, "image/png", "second.png", 2, image.length, false, false,
                    true, "", "", "", TextFormat.PLAIN);
            for (String id : List.of(firstId, secondId)) {
                java.nio.file.Files.write(folder.resolve(id + ".blob"), (byte[]) encrypt.invoke(old, image, id));
            }
            var firstRow = first.toJson();
            var secondRow = second.toJson();
            firstRow.remove("attachmentId");
            secondRow.remove("attachmentId");
            Draft draft = new Draft(UUID.randomUUID().toString(), "舊圖片", List.of(Draft.Block.fromClip(second)),
                    3, false, List.of());
            JSONObject legacyDraft = draft.toJson();
            legacyDraft.getJSONArray("blocks").getJSONObject(0).remove("attachmentId");
            byte[] index = new JSONObject().put("retention", 0)
                    .put("entries", new JSONArray().put(firstRow).put(secondRow))
                    .put("drafts", new JSONArray().put(legacyDraft)).toString().getBytes(StandardCharsets.UTF_8);
            java.nio.file.Files.write(folder.resolve("index.enc"), (byte[]) encrypt.invoke(old, index, "index.v1"));

            Vault migrated = constructor.newInstance(context);
            check(firstId.equals(migrated.entry(secondId).attachmentId())
                            && java.nio.file.Files.notExists(folder.resolve(secondId + ".blob")),
                    "legacy copies consolidate before the redundant file is removed");
            Draft updated = migrated.draft(draft.id());
            check(updated.sensitive() && updated.blocks().get(0).sourceId().equals(secondId)
                            && Arrays.equals(migrated.draftImage(updated, updated.blocks().get(0)), image),
                    "migration preserves source identity, privacy and readable content");
            Vault reopened = constructor.newInstance(context);
            check(Arrays.equals(reopened.attachmentData(secondId), image), "migrated reference survives restarting");
        } finally {
            try (var files = java.nio.file.Files.walk(dir)) {
                for (var path : files.sorted(java.util.Comparator.reverseOrder()).toArray(java.nio.file.Path[]::new)) {
                    java.nio.file.Files.delete(path);
                }
            }
        }
    }

    private void sharedPinbaoFiles(Vault vault, String marker) throws Exception {
        byte[] payload;
        try (var input = getContext().getAssets().open("local-media/blue.mp4")) {
            byte[] video = readBytes(input);
            byte[] identity = marker.getBytes(StandardCharsets.US_ASCII);
            payload = java.nio.ByteBuffer.allocate(video.length + 8 + identity.length)
                    .put(video).putInt(8 + identity.length).putInt(0x66726565).put(identity).array();
        }
        Vault.Entry original = vault.saveMedia("video/mp4", "source.mp4",
                new java.io.ByteArrayInputStream(payload), false, "", null, false).entry();
        Vault.Entry copy = vault.saveMedia("video/mp4", "different-name.mp4",
                new java.io.ByteArrayInputStream(payload), true, "", null, true).entry();
        String firstId = vault.createDraft("附件甲 " + marker).id();
        String secondId = vault.createDraft("附件乙 " + marker).id();
        var mediaFile = new java.io.File(getTargetContext().getNoBackupFilesDir(),
                "vault/" + original.attachmentId() + ".blob");
        try {
            check(!original.id().equals(copy.id()) && original.attachmentId().equals(copy.attachmentId())
                    && copy.sensitive() && !original.sensitive(), "card identity and privacy are independent of the file");
            check(Vault.Entry.fromJson(copy.toJson()).equals(copy), "shared references survive storage");
            Draft first = vault.addDraftClips(firstId, List.of(original.id(), original.id()), false);
            Draft second = vault.addDraftClips(secondId, List.of(copy.id()), true);
            check(first.blocks().size() == 2 && first.blocks().get(0).attachmentId().equals(copy.attachmentId())
                    && !first.sensitive() && second.sensitive(), "both drafts share one file and preserve their privacy");
            vault.trashClips(Set.of(original.id(), copy.id()), true);
            check(vault.lastAttachments(Set.of(original.id(), copy.id()), null, null).isEmpty(),
                    "purging sources leaves both draft references");
            vault.purgeClips(Set.of(original.id(), copy.id()), true, Set.of());
            try (var reader = vault.draftMedia(first, first.blocks().get(0))) {
                check(reader.getSize() == original.bytes(), "original remains readable from a draft after purge");
            }
            var archive = new java.io.ByteArrayOutputStream();
            Article.writeZip(vault, first, archive);
            try (var zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(archive.toByteArray()))) {
                check(zip.getNextEntry().getName().equals("article.md"), "archive includes the Markdown article");
                String markdown = new String(readBytes(zip), StandardCharsets.UTF_8);
                String path = zip.getNextEntry().getName();
                check(path.startsWith("attachments/") && markdown.indexOf(path) != markdown.lastIndexOf(path),
                        "both relative links refer to a single archive entry");
                check(Arrays.equals(readBytes(zip), payload) && zip.getNextEntry() == null,
                        "the ZIP contains one exact media payload");
            }
            check(vault.lastAttachments(Set.of(), first, null).isEmpty(), "second article still owns the media");
            vault.deleteDraft(first, Set.of());
            check(vault.lastAttachments(Set.of(), second, null).equals(Set.of(copy.attachmentId())),
                    "last reference requires file deletion confirmation");
            try {
                vault.deleteDraft(second, Set.of());
                throw new AssertionError("file would be lost without confirmation");
            } catch (Vault.Limit expected) {
                check(mediaFile.exists() && vault.draft(secondId).equals(second), "unconfirmed deletion keeps both");
            }
            vault.deleteDraft(second, Set.of(copy.attachmentId()));
            check(!mediaFile.exists(), "confirmed last-reference deletion frees the encrypted file");
        } finally {
            vault.deleteClips(Set.of(original.id(), copy.id()));
            for (Draft draft : vault.drafts()) {
                if (draft.id().equals(firstId) || draft.id().equals(secondId)) vault.deleteDraft(draft);
            }
        }
    }

    private static void attachmentPreflight() throws Exception {
        long[] reportedSize = {Vault.MAX_AV_ATTACHMENT + 1L};
        var provider = new android.content.ContentProvider() {
            @Override public boolean onCreate() { return true; }

            @Override public String getType(android.net.Uri uri) { return "video/mp4"; }

            @Override public android.database.Cursor query(android.net.Uri uri, String[] columns, String selection,
                                                            String[] args, String order) {
                var cursor = new android.database.MatrixCursor(columns);
                cursor.addRow(new Object[]{"選取的影片.mp4", reportedSize[0] < 0 ? null : reportedSize[0]});
                return cursor;
            }

            @Override public android.os.ParcelFileDescriptor openFile(android.net.Uri uri, String mode) {
                throw new AssertionError("preflight must never open the content stream");
            }

            @Override public android.net.Uri insert(android.net.Uri uri, android.content.ContentValues values) {
                throw new UnsupportedOperationException();
            }

            @Override public int delete(android.net.Uri uri, String selection, String[] args) {
                throw new UnsupportedOperationException();
            }

            @Override public int update(android.net.Uri uri, android.content.ContentValues values,
                                        String selection, String[] args) {
                throw new UnsupportedOperationException();
            }
        };
        var resolver = android.content.ContentResolver.wrap(provider);
        var file = android.net.Uri.parse("content://test.attachments/video");
        try {
            MainActivity.attachmentInfo(resolver, file, null);
            throw new AssertionError("known oversized files must fail at metadata preflight");
        } catch (Vault.Limit error) {
            check(error.getMessage().contains("100 MiB"), "preflight reports the size limit");
        }
        reportedSize[0] = Vault.MAX_AV_ATTACHMENT;
        check(MainActivity.attachmentInfo(resolver, file, null).name().equals("選取的影片.mp4"),
                "a file exactly at the limit can proceed");
        reportedSize[0] = -1;
        check(MainActivity.attachmentInfo(resolver, file, null).mime().equals("video/mp4"),
                "a file with unknown size can proceed to the streaming limit");
    }

    private void dragMediaProgress(MainActivity ui) throws Exception {
        runOnMainSync(() -> {
            View seek = action(ui, "播放進度");
            seek.requestRectangleOnScreen(new android.graphics.Rect(0, 0, seek.getWidth(), seek.getHeight()), true);
        });
        await(() -> onMain(() -> {
            View seek = action(ui, "播放進度");
            android.graphics.Rect visible = new android.graphics.Rect();
            return seek != null && seek.getGlobalVisibleRect(visible) && visible.height() == seek.getHeight();
        }), "whole seek bar is visible");
        Point[] points = onMain(() -> {
            View seek = action(ui, "播放進度");
            Point middle = center(seek);
            float move = seek.getWidth() * .28f;
            return new Point[]{new Point(middle.x() - move, middle.y()), new Point(middle.x() + move, middle.y())};
        });
        long down = SystemClock.uptimeMillis();
        dragEvent(down, MotionEvent.ACTION_DOWN, points[0]);
        for (int step = 1; step <= 4; step++) {
            SystemClock.sleep(45);
            float x = points[0].x() + (points[1].x() - points[0].x()) * step / 4f;
            dragEvent(down, MotionEvent.ACTION_MOVE, new Point(x, points[0].y()));
        }
        dragEvent(down, MotionEvent.ACTION_UP, points[1]);
    }

    private static byte[] readBytes(java.io.InputStream input) throws java.io.IOException {
        var bytes = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        for (int count; (count = input.read(buffer)) != -1;) bytes.write(buffer, 0, count);
        return bytes.toByteArray();
    }

    private void playLocal(MainActivity ui, String id, String action) {
        runOnMainSync(() -> {
            View control = described(root(ui).findViewWithTag(id), action);
            control.requestRectangleOnScreen(new android.graphics.Rect(0, 0, control.getWidth(), control.getHeight()), true);
            control.performClick();
        });
    }

    private void encryptedMediaRecords() throws Exception {
        var key = new javax.crypto.spec.SecretKeySpec(new byte[32], "AES");
        String id = UUID.randomUUID().toString();
        var file = java.io.File.createTempFile("media-regression", ".enc", getTargetContext().getCacheDir());
        byte[] plain = new byte[512 * 1024 + 17];
        new java.util.Random(123).nextBytes(plain);
        try {
            int bytes = EncryptedMedia.write(file, new java.io.ByteArrayInputStream(plain), key, id, plain.length);
            check(bytes == plain.length && file.length() > bytes, "size limit accepts its exact boundary");
            try (var input = new EncryptedMedia.Reader(file, key, id, bytes)) {
                byte[] across = new byte[20];
                int start = 256 * 1024 - 10;
                check(input.readAt(start, across, 0, across.length) == across.length
                        && Arrays.equals(across, Arrays.copyOfRange(plain, start, start + across.length)),
                        "a seek spans authenticated records without changing bytes");
                check(input.readAt(bytes - 5, across, 0, across.length) == 5
                        && input.readAt(bytes, across, 0, across.length) == -1, "last partial record and EOF");
            }
            try (var damaged = new java.io.RandomAccessFile(file, "rw")) {
                int first = damaged.read();
                damaged.seek(0);
                damaged.write(first ^ 1);
            }
            try (var input = new EncryptedMedia.Reader(file, key, id, bytes)) {
                try {
                    input.readAt(0, new byte[1], 0, 1);
                    throw new AssertionError("tampered record must fail authentication");
                } catch (java.io.IOException expected) {
                    check(expected.getCause() instanceof java.security.GeneralSecurityException,
                            "no unauthenticated bytes are returned");
                }
            }
            try {
                EncryptedMedia.write(file, new java.io.ByteArrayInputStream(plain), key, id, plain.length - 1);
                throw new AssertionError("stream larger than its limit must be rejected");
            } catch (Vault.Limit expected) {
                check(expected.getMessage().contains("100 MiB"), "clear error for oversized media");
            }
        } finally {
            file.delete();
        }
    }

    private void cardInterface(Vault vault, String marker) throws Exception {
        var preferences = getTargetContext().getSharedPreferences("pinbao", android.content.Context.MODE_PRIVATE);
        boolean savedPlacement = preferences.getBoolean("insert_at_start", false);
        boolean hadPlacement = preferences.contains("insert_at_start");
        preferences.edit().remove("insert_at_start").commit();
        ClipBoard original = vault.board();
        ClipBoard configured = original.add("驗收 " + marker.substring(0, 8));
        String first = configured.first().id();
        String second = configured.columns().get(configured.columns().size() - 1).id();
        vault.updateBoard(original, configured);

        String firstTask = "第一項 " + marker;
        String fourthTask = "折疊時隱藏這一項";
        String checklist = "- [x] " + firstTask + "\n- [ ] 第二項\n- [ ] 第三項\n- [x] " + fourthTask;
        Vault.Entry tasks = vault.addText(checklist, TextFormat.LIST_TASKS, false, "", first);

        byte[] png = android.util.Base64.decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jD18AAAAASUVORK5CYII=", 0);
        var portrait = android.graphics.Bitmap.createBitmap(600, 1200, android.graphics.Bitmap.Config.ARGB_8888);
        portrait.eraseColor(Color.BLUE);
        var portraitBytes = new java.io.ByteArrayOutputStream();
        portrait.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, portraitBytes);
        portrait.recycle();
        Vault.Entry image = vault.saveAttachment("image/png", "圖檔-" + marker + ".png",
                portraitBytes.toByteArray(), false, "", first, false).entry();
        Vault.Entry titled = vault.saveAttachment("image/png", "原始-" + marker + ".png", png, false, "", second, false).entry();
        Vault.Entry secret = vault.saveAttachment("image/png", "隱藏-" + marker + ".png", png, true, "", first, false).entry();
        String custom = "自訂圖片標題";
        vault.updateDetails(titled.id(), "", custom);

        String title = "版面測試 " + String.join("", java.util.Collections.nCopies(6, "這是一個長標題"));
        Draft draft = vault.createDraft(title);
        Draft other = vault.createDraft("另一份 " + marker);
        Draft.Block list = Draft.Block.text(Draft.Block.Kind.CHECKLIST.mime, checklist, TextFormat.LIST_TASKS);
        Draft.Block quote = Draft.Block.text(Draft.Block.Kind.QUOTE.mime, "保留的舊引用");
        Vault.Entry source = vault.addText("來源 " + marker, false, "");
        Draft.Block sourceBlock = Draft.Block.fromClip(source);
        vault.updateDraft(draft, draft.withContent(title, List.of(list, quote, sourceBlock)));
        String updatedSource = source.content() + " 更新";
        vault.updateText(source.id(), updatedSource, TextFormat.PLAIN);
        MainActivity screen = (MainActivity) startActivitySync(new Intent(getTargetContext(), MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            await(() -> onMain(() -> screen.canAct() && named(root(screen), firstTask) != null), "interface home");
            check(onMain(() -> {
                View card = root(screen).findViewWithTag(image.id());
                View privateCard = root(screen).findViewWithTag(secret.id());
                return labeledCount(card, image.content()) == 1 && described(card, "剪輯圖片縮圖") != null
                        && named(privateCard, secret.content()) == null && named(privateCard, "****") != null;
            }), "image filename appears once in the title, and a private filename stays masked");
            onMain(() -> button(root(screen).findViewWithTag(image.id()), "更多").performClick());
            onMain(() -> choose(dialog(screen).getListView(), "移至欄位"));
            check(onMain(() -> named(dialogRoot(screen), "移至欄位") != null), "move picker uses the new column label");
            onMain(() -> dialog(screen).getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
            check(onMain(() -> named(root(screen), "已完成 2／4") != null && named(root(screen), fourthTask) == null),
                    "progress includes items hidden by the preview limit");
            onMain(() -> named(root(screen), firstTask).performClick());
            check(onMain(() -> dialog(screen) != null && editInput(screen) != null), "tapping task text edits the list");
            onMain(() -> dialog(screen).getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
            onMain(() -> described(root(screen), firstTask).performClick());
            await(() -> onMain(() -> screen.canAct() && named(root(screen), "已完成 1／4") != null && dialog(screen) == null),
                    "checkbox toggles progress without opening the editor");
            check(!Checklist.items(vault.entry(tasks.id()).content()).get(0).checked(), "checkbox persists the updated state");

            onMain(() -> action(screen, "拼報").performClick());
            await(() -> onMain(() -> screen.canAct() && named(root(screen), title) != null), "interface draft shelf");
            onMain(() -> button((View) named(root(screen), title).getParent(), "開啟").performClick());
            await(() -> onMain(() -> screen.canAct() && action(screen, "返回拼報清單").getWidth() > 0
                    && named(root(screen), firstTask) != null), "editor toolbar laid out");
            var originalHeader = onMain(() -> editorHeader(screen, title));
            check(originalHeader.get(0).left < originalHeader.get(1).left
                            && originalHeader.get(1).right <= originalHeader.get(2).left,
                    "title is on the left with list and settings on the right");
            onMain(() -> action(screen, "切換為精簡模式").performClick());
            await(() -> onMain(() -> action(screen, "切換為詳細模式").getWidth() > 0), "compact mode laid out");
            check(onMain(() -> editorHeader(screen, title).equals(originalHeader)), "compact mode keeps header and content bounds");
            check(onMain(() -> named(root(screen), fourthTask) != null), "compact mode expands the whole list");
            check(!vault.draft(draft.id()).blocks().get(0).expanded(), "compact mode preserves the saved fold");
            onMain(() -> action(screen, "返回拼報清單").performClick());
            await(() -> onMain(() -> screen.canAct() && named(root(screen), other.title()) != null), "back to shelf");
            onMain(() -> button((View) named(root(screen), other.title()).getParent(), "開啟").performClick());
            await(() -> onMain(() -> screen.canAct() && action(screen, "切換為精簡模式") != null),
                    "another draft still defaults to detail");
            onMain(() -> action(screen, "返回拼報清單").performClick());
            await(() -> onMain(() -> screen.canAct() && named(root(screen), title) != null), "back from the other draft");
            onMain(() -> button((View) named(root(screen), title).getParent(), "開啟").performClick());
            await(() -> onMain(() -> screen.canAct() && action(screen, "切換為詳細模式") != null
                    && named(root(screen), fourthTask) != null), "reopened draft remembers compact mode");
            onMain(() -> action(screen, "切換為詳細模式").performClick());
            await(() -> onMain(() -> action(screen, "切換為精簡模式").getWidth() > 0), "details laid out");
            check(onMain(() -> named(root(screen), fourthTask) == null), "returning to detail restores the folded list");
            onMain(() -> named(root(screen), firstTask).performClick());
            check(onMain(() -> dialog(screen) == null), "Pinbao item text does not open an editor");
            onMain(() -> described(root(screen), firstTask).performClick());
            await(() -> onMain(() -> screen.canAct() && named(root(screen), "已完成 1／4") != null && dialog(screen) == null),
                    "Pinbao checkbox toggles and updates progress");
            onMain(() -> action(screen, "卡片選項").performClick());
            onMain(() -> choose(dialog(screen).getListView(), "編輯"));
            check(onMain(() -> editInput(screen) instanceof ChecklistInput input
                    && input.getText().toString().equals(firstTask + "\n第二項\n第三項\n" + fourthTask)
                    && input.items().get(3).checked()), "Pinbao edits plain labels and keeps existing checks");
            onMain(() -> dialog(screen).getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
            longPress(clipPoint(screen, firstTask));
            await(() -> onMain(() -> action(screen, "退出多選") != null && action(screen, "退出多選").getWidth() > 0),
                    "long pressing list text enters selection");
            check(onMain(() -> editorHeader(screen, title).equals(originalHeader)), "selection keeps header and content bounds");
            check(onMain(() -> !action(screen, "與來源不同").isEnabled()), "the source menu is inactive during multi-select");
            onMain(() -> action(screen, "選取卡片").performClick());
            check(onMain(() -> named(root(screen), "已選 2 張") != null), "unselected status selects a card");
            onMain(() -> action(screen, "取消選取卡片").performClick());
            check(onMain(() -> named(root(screen), "已選 1 張") != null), "selected status deselects a card");
            onMain(() -> action(screen, "退出多選").performClick());

            onMain(() -> cardAction(screen, source.content(), "卡片選項").performClick());
            check(onMain(() -> dialog(screen).getListView().getCount() == 2), "card options contain edit and delete");
            onMain(() -> dialog(screen).getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
            onMain(() -> action(screen, "與來源不同").performClick());
            await(() -> onMain(() -> dialog(screen) != null && dialog(screen).getListView() != null), "source indicator opens its menu");
            onMain(() -> choose(dialog(screen).getListView(), "從剪輯更新"));
            await(() -> onMain(() -> dialog(screen) != null && button(dialogRoot(screen), "更新卡片") != null),
                    "source menu reaches the comparison");
            check(onMain(() -> named(dialogRoot(screen), updatedSource) != null), "comparison contains the new source");
            onMain(() -> dialog(screen).getButton(AlertDialog.BUTTON_POSITIVE).performClick());
            await(() -> onMain(() -> screen.canAct() && action(screen, "與來源不同") == null), "source applied");
            check(vault.draft(draft.id()).blocks().get(2).content().equals(updatedSource), "source updated in place");

            onMain(() -> action(screen, "新增區塊").performClick());
            check(onMain(() -> {
                ListView options = (ListView) find(dialogRoot(screen), v -> v instanceof ListView);
                return options.getCount() == 3 && options.getItemAtPosition(0).equals("Markdown")
                        && options.getItemAtPosition(1).equals("清單") && options.getItemAtPosition(2).equals("網址");
            }), "new block picker is limited to Markdown, list, and URL");
            selectPickerRow(screen, "Markdown");
            String appended = "預設放在末尾";
            saveNewBlock(screen, appended);
            await(() -> onMain(() -> screen.canAct() && named(root(screen), appended) != null), "new block appended");
            check(vault.draft(draft.id()).blocks().get(3).content().equals(appended), "default assignment appends next block");

            onMain(() -> action(screen, "拼報設定").performClick());
            onMain(() -> choose(dialog(screen).getListView(), "插入／新增位置 · 最後面"));
            onMain(() -> choose(dialog(screen).getListView(), "最前面"));
            check(preferences.getBoolean("insert_at_start", false), "placement setting uses persistent shared preferences");
            onMain(() -> action(screen, "插入剪輯").performClick());
            await(() -> onMain(() -> dialog(screen) != null
                    && described(dialogRoot(screen), "插入剪輯欄位") != null), "column filter available");
            var filter = onMain(() -> (android.widget.Spinner) described(dialogRoot(screen), "插入剪輯欄位"));
            check(onMain(() -> filter.getSelectedItem().equals("全部欄位")), "insert picker starts with all columns");
            runOnMainSync(() -> filter.setSelection(configured.index(second) + 1));
            await(() -> onMain(() -> pickerHasTitle(screen, custom) && !pickerHasTitle(screen, image.content())),
                    "second column shows the custom title");
            selectPickerRow(screen, custom);
            runOnMainSync(() -> filter.setSelection(configured.index(first) + 1));
            await(() -> onMain(() -> pickerHasTitle(screen, image.content()) && pickerHasTitle(screen, "私密 · ****")
                    && !pickerHasTitle(screen, secret.content())), "first column shows the fallback title and private mask");
            selectPickerRow(screen, image.content());
            onMain(() -> button(dialogRoot(screen), "插入 2 筆").performClick());
            await(() -> onMain(() -> screen.canAct() && dialog(screen) == null), "filtered selection inserted");
            Draft stored = vault.draft(draft.id());
            check(stored.blocks().get(0).sourceId().equals(titled.id()) && stored.blocks().get(1).sourceId().equals(image.id())
                            && stored.blocks().get(2).id().equals(list.id()),
                    "beginning insertion retains cross-column order and existing cards");
            check(Article.exportMarkdown(stored).contains("> " + quote.content()), "legacy quote still exports");
            onMain(() -> action(screen, "新增區塊").performClick());
            selectPickerRow(screen, "Markdown");
            String prepended = "新區塊放在開頭";
            saveNewBlock(screen, prepended);
            await(() -> onMain(() -> screen.canAct() && named(root(screen), prepended) != null), "new block prepended");
            check(vault.draft(draft.id()).blocks().get(0).content().equals(prepended), "new block follows preferred position");

            scrollToPortrait(screen);
            await(() -> onMain(() -> draftPortraitHeight(screen) == screen.dp(120)), "collapsed portrait decodes to 120dp at device density");
            onMain(() -> action(screen, "切換為精簡模式").performClick());
            scrollToPortrait(screen);
            await(() -> onMain(() -> draftPortraitHeight(screen) > screen.dp(120)),
                    "compact portrait decodes a larger bitmap for the expanded viewport");
            check(!vault.draft(draft.id()).blocks().get(2).expanded(), "compact image expansion preserves the saved fold");
        } finally {
            runOnMainSync(screen::finish);
            vault.deleteDraft(vault.draft(draft.id()));
            vault.deleteDraft(vault.draft(other.id()));
            preferences.edit().remove("compact_" + draft.id()).apply();
            vault.deleteClips(Set.of(tasks.id(), image.id(), titled.id(), secret.id(), source.id()));
            if (hadPlacement) preferences.edit().putBoolean("insert_at_start", savedPlacement).commit();
            else preferences.edit().remove("insert_at_start").commit();
            vault.updateBoard(vault.board(), original);
        }
    }

    private static android.widget.ImageView draftPortrait(MainActivity screen) {
        int[] remaining = {2};
        return (android.widget.ImageView) find(root(screen), view ->
                view instanceof android.widget.ImageView && ("拼報圖片".equals(view.getContentDescription())
                        || "圖片無法顯示".equals(view.getContentDescription())) && --remaining[0] == 0);
    }

    private static int draftPortraitHeight(MainActivity screen) {
        var image = draftPortrait(screen);
        return image != null && image.getDrawable() instanceof android.graphics.drawable.BitmapDrawable bitmap
                ? bitmap.getBitmap().getHeight() : 0;
    }

    private void scrollToPortrait(MainActivity screen) throws Exception {
        await(() -> onMain(() -> draftPortrait(screen) != null && draftPortrait(screen).getHeight() > 0),
                "portrait card laid out");
        runOnMainSync(() -> {
            var view = draftPortrait(screen);
            view.requestRectangleOnScreen(new android.graphics.Rect(0, 0, view.getWidth(), screen.dp(64)), true);
        });
    }

    private void saveNewBlock(MainActivity screen, String value) {
        runOnMainSync(() -> {
            editInput(screen).setText(value);
            dialog(screen).getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        });
    }

    private static int labeledCount(View root, String label) {
        int count = hasLabel(root, label) ? 1 : 0;
        if (root instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) count += labeledCount(group.getChildAt(i), label);
        }
        return count;
    }

    private static List<android.graphics.Rect> editorHeader(MainActivity screen, String title) {
        return List.of(bounds(named(root(screen), title)), bounds(action(screen, "返回拼報清單")),
                bounds(action(screen, "拼報設定")), bounds(find(root(screen), v -> v instanceof ScrollView)));
    }

    private static android.graphics.Rect bounds(View view) {
        int[] location = new int[2];
        view.getLocationOnScreen(location);
        return new android.graphics.Rect(location[0], location[1],
                location[0] + view.getWidth(), location[1] + view.getHeight());
    }

    private static ListView pickerList(MainActivity screen) {
        return (ListView) find(dialogRoot(screen), v -> v instanceof ListView);
    }

    private static boolean pickerHasTitle(MainActivity screen, String title) {
        ListView picker = pickerList(screen);
        for (int i = 0; i < picker.getCount(); i++) if (title.equals(picker.getItemAtPosition(i))) return true;
        return false;
    }

    private void selectPickerRow(MainActivity screen, String title) {
        onMain(() -> {
            ListView picker = pickerList(screen);
            for (int i = 0; i < picker.getCount(); i++) {
                if (title.equals(picker.getItemAtPosition(i))) {
                    return picker.performItemClick(picker.getAdapter().getView(i, null, picker), i, i);
                }
            }
            throw new AssertionError("Missing picker item " + title);
        });
    }

    private void cardManagement(Vault vault, String marker) throws Exception {
        ClipBoard original = vault.board();
        check(original.columns().size() == 1, "management fixture starts in a one-column board");
        String first = original.first().id();
        String query = "整理 " + marker;
        Vault.Entry a = vault.addText(query + " A", false, "");
        Vault.Entry b = vault.addText(query + " B", false, "");
        Vault.Entry outside = vault.addText(query + " 其他欄", false, "");
        Vault.Entry keep = vault.addText("保留 " + marker, false, "");
        Draft draft = vault.createDraft("卡片管理 " + marker);
        Draft imported = vault.addDraftClips(draft.id(), List.of(keep.id(), a.id()), false);
        vault.updateDraft(imported, imported.group(Set.of(imported.blocks().get(0).id(),
                imported.blocks().get(1).id()), "管理串聯", 0));
        MainActivity ui = (MainActivity) startActivitySync(new Intent(getTargetContext(), MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            await(() -> onMain(() -> ui.canAct() && named(root(ui), a.content()) != null), "existing cards in the first column");
            swipeClip(ui, a.content(), -1, 60);
            check(vault.entry(a.id()) != null, "a short swipe keeps the card");
            for (int direction : new int[]{-1, 1}) {
                swipeClip(ui, a.content(), direction);
                await(() -> onMain(() -> action(ui, "復原移到垃圾桶") != null)
                        && inTrash(vault, a.id()), "one-column swipe moves to trash immediately");
                onMain(() -> action(ui, "復原移到垃圾桶").performClick());
                await(() -> onMain(() -> ui.canAct() && named(root(ui), a.content()) != null),
                        "undo restores the original column");
            }

            onMain(() -> action(ui, "管理狀態欄").performClick());
            addColumn(ui, "進行中");
            addColumn(ui, "完成");
            onMain(() -> dialog(ui).getButton(AlertDialog.BUTTON_POSITIVE).performClick());
            await(() -> onMain(() -> ui.canAct() && dialog(ui) == null), "new columns confirmed together");
            ClipBoard board = vault.board();
            String middle = board.columns().get(1).id();
            String last = board.columns().get(2).id();
            check(ClipBoard.fromJson(board.toJson()).equals(board), "column order and assignments survive JSON round trip");
            ClipBoard full = board.add("欄位四").add("欄位五");
            try {
                full.add("欄位六");
                throw new AssertionError("a sixth column was accepted");
            } catch (Vault.Limit expected) {}
            columnOrderEditor(ui, vault, board);
            captureAndLocate(ui, vault, vault.entry(a.id()), board, marker);
            swipeClip(ui, a.content(), 1);
            await(() -> inColumn(vault, a.id(), middle) && onMain(ui::canAct), "right swipe moves to the adjacent column");
            var constructor = Vault.class.getDeclaredConstructor(android.content.Context.class);
            constructor.setAccessible(true);
            Vault reopened = constructor.newInstance(getTargetContext());
            check(inColumn(reopened, a.id(), middle), "an independent vault reads the moved card from encrypted storage");
            check(onMain(() -> named(root(ui), a.content()) == null), "move stays in the original column view");
            onMain(() -> action(ui, "狀態欄 進行中").performClick());
            swipeClip(ui, a.content(), -1);
            await(() -> inColumn(vault, a.id(), first) && onMain(ui::canAct), "left swipe moves to the preceding column");
            onMain(() -> action(ui, "狀態欄 " + original.first().name()).performClick());
            swipeClip(ui, outside.content(), 1);
            await(() -> inColumn(vault, outside.id(), middle) && onMain(ui::canAct), "another card moves outside the result set");

            runOnMainSync(() -> ((EditText) find(root(ui), view -> view instanceof EditText)).setText(query));
            longPress(clipPoint(ui, a.content()));
            await(() -> onMain(() -> action(ui, "全選目前結果") != null), "clip long press enters selection");
            onMain(() -> action(ui, "全選目前結果").performClick());
            check(onMain(() -> named(root(ui), "已選 2 張") != null), "select all only selects the filtered current column");
            swipeClip(ui, a.content(), 1);
            check(inColumn(vault, a.id(), first) && onMain(() -> dialog(ui) == null), "selection suppresses swipes");
            onMain(() -> action(ui, "取消全選").performClick());
            check(onMain(() -> named(root(ui), "已選 0 張") != null && !action(ui, "刪除選取卡片").isEnabled()),
                    "clear all keeps selection mode with deletion disabled");
            onMain(() -> action(ui, "全選目前結果").performClick());
            onMain(() -> action(ui, "刪除選取卡片").performClick());
            await(() -> onMain(() -> dialog(ui) != null), "bulk deletion asks for confirmation");
            onMain(() -> dialog(ui).getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
            check(onMain(() -> named(root(ui), "已選 2 張") != null), "cancel preserves selection");
            onMain(() -> action(ui, "刪除選取卡片").performClick());
            onMain(() -> dialog(ui).getButton(AlertDialog.BUTTON_POSITIVE).performClick());
            await(() -> onMain(() -> ui.canAct() && action(ui, "退出多選") == null), "confirmed deletion exits selection mode");
            check(vault.list().stream().noneMatch(entry -> entry.id().equals(a.id()) || entry.id().equals(b.id()))
                    && inColumn(vault, outside.id(), middle) && vault.entry(keep.id()) != null,
                    "deletion keeps excluded cards and cards in other columns");
            runOnMainSync(() -> ((EditText) find(root(ui), view -> view instanceof EditText)).setText(""));

            onMain(() -> action(ui, "管理狀態欄").performClick());
            onMain(() -> described(dialogRoot(ui), "欄位選項 進行中").performClick());
            onMain(() -> choose(dialogField(ui, "overlay").getListView(), "移除欄位"));
            onMain(() -> choose(dialogField(ui, "overlay").getListView(), "完成"));
            check(inColumn(vault, outside.id(), middle), "staged removal does not move clips before confirmation");
            onMain(() -> dialog(ui).getButton(AlertDialog.BUTTON_POSITIVE).performClick());
            await(() -> inColumn(vault, outside.id(), last) && onMain(() -> ui.canAct() && dialog(ui) == null),
                    "confirming column removal moves its cards");
            onMain(() -> action(ui, "狀態欄 完成").performClick());
            swipeClip(ui, outside.content(), 1);
            await(() -> inTrash(vault, outside.id()) && onMain(ui::canAct), "rightmost boundary sends to trash");
            onMain(() -> action(ui, "剪輯更多").performClick());
            onMain(() -> choose(dialog(ui).getListView(), "垃圾桶"));
            await(() -> onMain(() -> dialog(ui) != null && named(dialogRoot(ui), outside.content()) != null),
                    "trash shows the removed card");
            onMain(() -> {
                View card = (View) named(dialogRoot(ui), outside.content()).getParent();
                return described(card, "還原剪輯").performClick();
            });
            await(() -> inColumn(vault, outside.id(), last) && onMain(() -> ui.canAct() && dialog(ui) != null),
                    "trash restores the original status");
            onMain(() -> dialog(ui).getButton(AlertDialog.BUTTON_NEGATIVE).performClick());

            onMain(() -> action(ui, "拼報").performClick());
            await(() -> onMain(() -> ui.canAct() && named(root(ui), draft.title()) != null), "management draft shelf");
            onMain(() -> button((View) named(root(ui), draft.title()).getParent(), "開啟").performClick());
            await(() -> onMain(() -> ui.canAct() && named(root(ui), keep.content()) != null), "management draft opened");
            check(onMain(() -> action(ui, "管理串聯，未選，選取整組") == null),
                    "the group cannot start selection mode");
            Point text = clipPoint(ui, keep.content());
            longPress(onMain(() -> {
                View value = named(root(ui), keep.content());
                return new Point(text.x() - value.getWidth() / 2f + ui.dp(5), text.y());
            }));
            await(() -> onMain(() -> action(ui, "全選目前結果") != null), "Pinbao shares the selection tools");
            onMain(() -> action(ui, "管理串聯，部分選取，選取整組").performClick());
            check(onMain(() -> named(root(ui), "已選 2 張") != null), "group selection includes all members");
            onMain(() -> action(ui, "管理串聯，全選，取消整組選取").performClick());
            check(onMain(() -> named(root(ui), "已選 0 張") != null), "group deselection clears all members");
            onMain(() -> action(ui, "管理串聯，未選，選取整組").performClick());
            onMain(() -> action(ui, "刪除選取卡片").performClick());
            await(() -> onMain(() -> dialog(ui) != null), "Pinbao batch deletion confirmation");
            onMain(() -> dialog(ui).getButton(AlertDialog.BUTTON_POSITIVE).performClick());
            await(() -> onMain(() -> ui.canAct() && action(ui, "退出多選") == null), "Pinbao batch deletion finishes");
            check(vault.draft(draft.id()).blocks().isEmpty() && vault.entry(keep.id()) != null,
                    "Pinbao deletes draft blocks and keeps the source clip");
        } finally {
            runOnMainSync(ui::finish);
            vault.deleteDraft(vault.draft(draft.id()));
            vault.deleteClips(Set.of(a.id(), b.id(), outside.id(), keep.id()));
            vault.updateBoard(vault.board(), original);
        }
    }

    private void columnOrderEditor(MainActivity ui, Vault vault, ClipBoard original) throws Exception {
        String first = original.columns().get(0).name();
        onMain(() -> action(ui, "管理狀態欄").performClick());
        AlertDialog editor = onMain(() -> dialog(ui));
        dragColumn(ui, first, "完成");
        dragColumn(ui, "進行中", first);
        check(vault.board().equals(original), "consecutive drops do not save the column order");
        check(onMain(() -> dialog(ui) == editor
                        && center(columnHandle(ui, "完成")).y() < center(columnHandle(ui, first)).y()
                        && center(columnHandle(ui, first)).y() < center(columnHandle(ui, "進行中")).y()),
                "consecutive drops change the rows in the same dialog");
        Point outside = new Point(ui.dp(26), ui.dp(60));
        long down = SystemClock.uptimeMillis();
        dragEvent(down, MotionEvent.ACTION_DOWN, outside);
        dragEvent(down, MotionEvent.ACTION_UP, outside);
        check(onMain(() -> editor.isShowing()), "outside tap does not dismiss the editor");
        sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
        await(() -> onMain(() -> dialogField(ui, "overlay") != null), "Back asks before discarding the order");
        onMain(() -> dialogField(ui, "overlay").getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
        chooseColumnOption(ui, "完成", "重新命名");
        editColumnName(ui, "會取消");
        onMain(() -> editor.getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
        check(vault.board().equals(original), "Cancel discards local settings and order");

        onMain(() -> action(ui, "管理狀態欄").performClick());
        dragColumn(ui, first, "進行中");
        chooseColumnOption(ui, "進行中", "重新命名");
        editColumnName(ui, "複習中");
        chooseColumnOption(ui, "複習中", "卡片排序");
        onMain(() -> choose(dialogField(ui, "overlay").getListView(), "移入時間・舊到新"));
        check(vault.board().equals(original), "rename and sorting also stay staged after reordering");
        onMain(() -> dialog(ui).getButton(AlertDialog.BUTTON_POSITIVE).performClick());
        ClipBoard renamed = original.rename(original.columns().get(1), "複習中").reorderTo(0, 1);
        ClipBoard moved = renamed.sortBy(renamed.first(), ClipBoard.Sort.ARRIVAL_OLD);
        await(() -> onMain(() -> ui.canAct() && dialog(ui) == null), "confirm closes the editor after saving");
        check(vault.board().columns().equals(moved.columns())
                        && vault.board().assignments().equals(original.assignments()),
                "Confirm saves the full column edit without changing card assignments");
        check(onMain(() -> center(action(ui, "狀態欄 複習中")).x() < center(action(ui, "狀態欄 " + first)).x()),
                "confirm updates the main tab order");
        onMain(() -> action(ui, "管理狀態欄").performClick());
        dragColumn(ui, "複習中", first);
        chooseColumnOption(ui, "複習中", "重新命名");
        editColumnName(ui, "進行中");
        chooseColumnOption(ui, "進行中", "卡片排序");
        onMain(() -> choose(dialogField(ui, "overlay").getListView(), "建立時間・新到舊"));
        onMain(() -> dialog(ui).getButton(AlertDialog.BUTTON_POSITIVE).performClick());
        await(() -> onMain(() -> ui.canAct() && dialog(ui) == null), "restore fixture order");
        check(vault.board().equals(original), "reopening starts from the most recently saved order");
    }

    private void chooseColumnOption(MainActivity ui, String column, String option) {
        onMain(() -> described(dialogRoot(ui), "欄位選項 " + column).performClick());
        onMain(() -> choose(dialogField(ui, "overlay").getListView(), option));
    }

    private void editColumnName(MainActivity ui, String name) {
        runOnMainSync(() -> {
            AlertDialog field = dialogField(ui, "overlay");
            ((EditText) find(field.getWindow().getDecorView(), v -> v instanceof EditText)).setText(name);
            field.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        });
    }

    private void captureAndLocate(MainActivity ui, Vault vault, Vault.Entry source, ClipBoard board, String marker)
            throws Exception {
        var clipboard = ui.getSystemService(android.content.ClipboardManager.class);
        List<String> created = new ArrayList<>();
        try {
            clipPoint(ui, source.content());
            onMain(() -> clipAction(ui, source.content(), "複製").performClick());
            onMain(() -> action(ui, "狀態欄 進行中").performClick());
            runOnMainSync(() -> ((EditText) find(root(ui), view -> view instanceof EditText)).setText("hide target"));
            for (int attempt = 0; attempt < 3; attempt++) {
                if (attempt == 1) {
                    onMain(() -> clipAction(ui, source.content(), "複製").performClick());
                    onMain(() -> action(ui, "篩選 附件").performClick());
                }
                captureFromClipboard(ui);
                await(() -> onMain(() -> {
                    View card = root(ui).findViewWithTag(source.id());
                    return ui.canAct() && card != null && card.getGlobalVisibleRect(new android.graphics.Rect());
                }), "duplicate capture reveals the original card, even across columns and searches");
                check(vault.entry(source.id()).equals(source)
                                && vault.list().stream().filter(e -> e.content().equals(source.content())).count() == 1,
                        "duplicate capture preserves existing content and timestamps");
            }

            onMain(() -> action(ui, "狀態欄 進行中").performClick());
            String body = "New capture " + marker;
            runOnMainSync(() -> clipboard.setPrimaryClip(android.content.ClipData.newPlainText("fixture", body)));
            captureFromClipboard(ui);
            await(() -> onMain(() -> ui.canAct() && named(root(ui), body) != null), "new capture stays in the current column");
            Vault.Entry fresh = vault.list().stream().filter(e -> e.content().equals(body)).findFirst().get();
            created.add(fresh.id());
            check(inColumn(vault, fresh.id(), board.columns().get(1).id()), "new clipboard save is stored in current column");
            onMain(() -> action(ui, "新增文字").performClick());
            onMain(() -> choose(dialog(ui).getListView(), "Markdown"));
            String manual = "Manual entry " + marker;
            runOnMainSync(() -> {
                editInput(ui).setText(manual);
                dialog(ui).getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            });
            await(() -> onMain(() -> ui.canAct() && dialog(ui) == null && named(root(ui), manual) != null),
                    "manual creation stays in the current column");
            Vault.Entry written = vault.list().stream().filter(e -> e.content().equals(manual)).findFirst().get();
            created.add(written.id());
            check(inColumn(vault, written.id(), board.columns().get(1).id()), "manual card is stored in current column");
            captureVariants(vault, board, marker, created);
        } finally {
            vault.deleteClips(Set.copyOf(created));
            onMain(() -> { ui.openClips(); return null; });
            await(() -> onMain(ui::canAct), "capture fixtures cleaned");
            onMain(() -> action(ui, "狀態欄 " + board.first().name()).performClick());
        }
    }

    private void captureVariants(Vault vault, ClipBoard board, String marker, List<String> created) throws Exception {
        String first = board.first().id();
        String next = board.columns().get(1).id();
        String url = "https://example.org/" + marker;
        Vault.Entry link = vault.addText(url, TextFormat.URL, false, "", next);
        created.add(link.id());
        Vault.CaptureResult duplicate = vault.captureText(url, false, "", first, true);
        check(duplicate.duplicate() && duplicate.entry().equals(link), "captured URL locates explicitly created URL");

        Vault.Entry privateCard = vault.addText(marker, TextFormat.PLAIN, true, "private", first);
        created.add(privateCard.id());
        Vault.CaptureResult publicCopy = vault.captureText(marker, false, "", next, true);
        created.add(publicCopy.entry().id());
        check(!publicCopy.duplicate() && !publicCopy.entry().sensitive() && vault.entry(privateCard.id()).equals(privateCard),
                "public capture does not disclose or change matching private cards");

        Vault.CaptureResult unverified = vault.captureText(marker, true, "", next, false);
        created.add(unverified.entry().id());
        check(!unverified.duplicate() && inColumn(vault, unverified.entry().id(), next),
                "an unverified private capture cannot infer another private card from duplicate feedback");

        byte[] png = android.util.Base64.decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jD18AAAAASUVORK5CYII=", 0);
        Vault.CaptureResult image = vault.saveAttachment("image/png", marker + ".png", png, false, "", next, true);
        created.add(image.entry().id());
        check(!image.duplicate() && inColumn(vault, image.entry().id(), next), "an imported image uses the chosen column");
        Vault.CaptureResult samePhoto = vault.saveAttachment("image/png", "different.png", png, false, "", first, true);
        check(samePhoto.duplicate() && samePhoto.entry().equals(image.entry()), "image dedup compares bytes, not filename");

        String path = "images/01.png";
        var ref = new Vault.ImageRef(image.entry().id(), png.length);
        var article = new Article.Copied("![測試](" + path + ")", java.util.Map.of(path, ref));
        Vault.CaptureResult articleClip = vault.saveCopiedArticle(article, false, "", next, true);
        created.add(articleClip.entry().id());
        check(!articleClip.duplicate() && inColumn(vault, articleClip.entry().id(), next), "article uses the chosen column");
        Vault.CaptureResult sameArticle = vault.saveCopiedArticle(article, false, "", first, true);
        check(sameArticle.duplicate() && sameArticle.entry().equals(articleClip.entry()),
                "the same article and embedded attachment locate the existing card");
    }

    private void captureFromClipboard(MainActivity ui) {
        await(() -> onMain(ui::hasWindowFocus), "screen can read clipboard");
        onMain(() -> action(ui, "儲存目前剪貼簿").performClick());
        await(() -> onMain(() -> dialog(ui) != null), "capture prompt appears");
        onMain(() -> dialog(ui).getButton(AlertDialog.BUTTON_POSITIVE).performClick());
    }

    private static View columnHandle(MainActivity ui, String name) {
        return described(dialogRoot(ui), "拖曳排序 " + name);
    }

    private void dragColumn(MainActivity ui, String from, String after) {
        await(() -> onMain(() -> dialog(ui).getWindow().getDecorView().hasWindowFocus()), "editor focused");
        Point handle = onMain(() -> center(columnHandle(ui, from)));
        Point target = onMain(() -> lowerPart((View) columnHandle(ui, after).getParent(), handle.x()));
        long drag = startDrag(handle, target);
        dragEvent(drag, MotionEvent.ACTION_UP, target);
        await(() -> onMain(() -> dialog(ui).getButton(AlertDialog.BUTTON_POSITIVE).isEnabled()
                        && center(columnHandle(ui, after)).y() < center(columnHandle(ui, from)).y()),
                "drag changes only the displayed column order");
    }

    private void cardManagementProtection(Vault vault, String marker) throws Exception {
        ClipBoard original = vault.board();
        ClipBoard configured = original.add("複習 " + marker.substring(0, 8));
        ClipBoard.Column review = configured.columns().get(1);
        configured = configured.withDefault(review).sortBy(review, ClipBoard.Sort.ARRIVAL_OLD);
        vault.updateBoard(original, configured);
        Vault.Entry first = vault.addText(marker + " public", TextFormat.PLAIN, false, "", review.id());
        SystemClock.sleep(4);
        Vault.Entry secure = vault.addText(marker + " private", TextFormat.PLAIN, true, "私密標題", review.id());
        Set<String> both = Set.of(first.id(), secure.id());
        Draft draft = vault.createDraft("私密管理 " + marker);
        try {
            ClipBoard board = vault.board();
            check(board.columnOf(first.id()).equals(review.id()) && board.columnOf(secure.id()).equals(review.id()),
                    "new clips use the specified column");
            String inbox = original.first().id();
            long created = board.times().get(first.id()).created();
            vault.moveClip(first.id(), review.id(), inbox);
            SystemClock.sleep(4);
            vault.moveClip(first.id(), inbox, review.id());
            board = vault.board();
            List<Vault.Entry> sorted = new ArrayList<>(List.of(first, secure));
            board.sortEntries(sorted, review.id());
            check(sorted.get(0).equals(secure) && board.times().get(first.id()).created() == created,
                    "reentry updates arrival order and preserves creation time");
            board.sortBy(review, ClipBoard.Sort.CREATED_OLD).sortEntries(sorted, review.id());
            check(sorted.get(0).equals(first), "creation order stays independent of arrival");

            Draft privateDraft = vault.addDraftClips(draft.id(), List.of(first.id(), secure.id()), true);
            Set<String> blocks = Set.of(privateDraft.blocks().get(0).id(), privateDraft.blocks().get(1).id());
            try {
                vault.removeDraftBlocks(privateDraft, blocks, false);
                throw new AssertionError("removing a private Pinbao block skipped device verification");
            } catch (Vault.Limit expected) {}
            check(vault.draft(draft.id()).equals(privateDraft), "unverified removal preserves all Pinbao blocks");

            try {
                vault.trashClips(both, false);
                throw new AssertionError("trashing private cards skipped device verification");
            } catch (Vault.Limit expected) {}
            check(inColumn(vault, first.id(), review.id()) && inColumn(vault, secure.id(), review.id()),
                    "unverified removal leaves the entire batch active");
            vault.trashClips(both, true);
            try {
                vault.purgeClips(both, false);
                throw new AssertionError("purging private cards skipped device verification");
            } catch (Vault.Limit expected) {}
            check(inTrash(vault, secure.id()) && inTrash(vault, first.id()), "unverified purge leaves the batch in trash");
            vault.purgeClips(Set.of(secure.id()), true);
            check(!inTrash(vault, secure.id()) && vault.draft(draft.id()).equals(privateDraft),
                    "purge keeps existing Pinbao blocks");

            board = vault.board();
            vault.updateBoard(board, board.remove(board.defaultColumn(), board.first()));
            vault.restoreClips(Set.of(first.id()));
            check(inColumn(vault, first.id(), inbox), "restoring after column removal uses the current default");
        } finally {
            vault.deleteDraft(vault.draft(draft.id()));
            vault.deleteClips(both);
            vault.updateBoard(vault.board(), original);
        }
    }

    private void trashCapacity() throws Exception {
        var directory = java.nio.file.Files.createTempDirectory(getTargetContext().getCacheDir().toPath(), "trash-cap-");
        var context = new android.content.ContextWrapper(getTargetContext()) {
            @Override public java.io.File getNoBackupFilesDir() { return directory.toFile(); }
        };
        var constructor = Vault.class.getDeclaredConstructor(android.content.Context.class);
        constructor.setAccessible(true);
        Vault vault = constructor.newInstance(context);
        try {
            ClipBoard original = vault.board();
            ClipBoard configured = original.add("待處理二");
            vault.updateBoard(original, configured);

            // Seed representative long clips in a single write. Exercise the public storage operations below.
            var commit = Vault.class.getDeclaredMethod("commit", ArrayList.class, int.class);
            commit.setAccessible(true);
            ArrayList<Vault.Entry> fixture = new ArrayList<>();
            Set<String> firstBatch = new java.util.LinkedHashSet<>();
            char[] chars = new char[Vault.MAX_TEXT - 4];
            Arrays.fill(chars, 'a');
            String body = new String(chars);
            long now = System.currentTimeMillis();
            for (int i = 0; i < Vault.MAX_TRASH_ENTRIES - 1; i++) {
                String id = UUID.randomUUID().toString();
                fixture.add(new Vault.Entry(id, "text/plain", body + i, now, 0,
                        false, false, false, "", "", "", TextFormat.PLAIN));
                firstBatch.add(id);
            }
            commit.invoke(vault, fixture, 0);
            long started = SystemClock.elapsedRealtime();
            vault.trashClips(firstBatch, false);
            long batchMs = SystemClock.elapsedRealtime() - started;
            Vault.Entry secure = vault.addText("private fixture", true, "私密標題");
            Vault.Entry general = vault.addText("public fixture", false, "");
            Set<String> mixed = Set.of(secure.id(), general.id());
            expectTrashLimit(vault, mixed);
            check(vault.list().containsAll(List.of(secure, general)) && vault.trashed().size() == fixture.size(),
                    "a two-card batch with one free slot preserves every card");

            byte[] png = android.util.Base64.decode(
                    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jD18AAAAASUVORK5CYII=", 0);
            Vault.Entry image = vault.addAttachment("image/png", "fixture.png", png, false, "");
            Draft draft = vault.createDraft("容量測試");
            draft = vault.addDraftClips(draft.id(), List.of(image.id()), false);
            vault.trashClips(Set.of(image.id()), false);
            expectTrashLimit(vault, Set.of(general.id()));
            check(vault.entry(general.id()).equals(general), "a single card still exists after exceeding capacity");

            Vault reopened = constructor.newInstance(context);
            started = SystemClock.elapsedRealtime();
            check(reopened.list().containsAll(List.of(secure, general)), "active clips persist after reopening a full trash");
            long coldMs = SystemClock.elapsedRealtime() - started;
            check(reopened.trashed().size() == Vault.MAX_TRASH_ENTRIES, "full trash persists independently of active clips");
            started = SystemClock.elapsedRealtime();
            reopened.moveClip(general.id(), original.first().id(), configured.columns().get(1).id());
            long moveMs = SystemClock.elapsedRealtime() - started;
            reopened.purgeClips(Set.of(image.id()), false);
            check(Arrays.equals(reopened.draftImage(draft, draft.blocks().get(0)), png),
                    "purging a clip keeps attachments referenced by Pinbao");

            try {
                reopened.trashClips(Set.of(secure.id()), false);
                throw new AssertionError("private card was trashed without verification");
            } catch (Vault.Limit expected) {
                check(expected.getMessage().contains("驗證"), "an available slot still requires verification");
            }
            reopened.trashClips(Set.of(secure.id()), true);
            String firstId = fixture.get(0).id();
            reopened.restoreClips(Set.of(firstId));
            check(reopened.entry(firstId).id().equals(firstId), "restoring clears one slot");
            reopened.trashClips(Set.of(general.id()), false);
            check(reopened.trashed().size() == Vault.MAX_TRASH_ENTRIES, "clearing one slot allows another clip to enter");
            legacyOverfullTrash(reopened, constructor, context, firstId);
            reportTrashTimings = "Trash timings at 199 × ~20,000 characters (ms): batch " + batchMs
                    + ", cold read " + coldMs + ", move " + moveMs + "\n";
        } finally {
            try (var files = java.nio.file.Files.walk(directory)) {
                for (var path : files.sorted(java.util.Comparator.reverseOrder()).toArray(java.nio.file.Path[]::new)) {
                    java.nio.file.Files.delete(path);
                }
            }
        }
    }

    private static void legacyOverfullTrash(Vault vault, java.lang.reflect.Constructor<Vault> constructor,
                                            android.content.Context context, String extraId) throws Exception {
        Vault.Entry active = vault.addText("still active after loading legacy trash", false, "");
        // Write an old-format state that could only have been produced before the limit existed.
        var entriesField = Vault.class.getDeclaredField("entries");
        var trashField = Vault.class.getDeclaredField("trash");
        entriesField.setAccessible(true);
        trashField.setAccessible(true);
        var marks = (java.util.Map<?, ?>) trashField.get(vault);
        var markConstructor = Class.forName(Vault.class.getName() + "$TrashMark").getDeclaredConstructor(String.class, long.class);
        markConstructor.setAccessible(true);
        ClipBoard board = vault.board();
        var legacyMarks = new java.util.HashMap<Object, Object>(marks);
        legacyMarks.put(extraId, markConstructor.newInstance(board.columnOf(extraId), System.currentTimeMillis()));
        var write = Vault.class.getDeclaredMethod("commit", ArrayList.class, int.class, List.class, ClipBoard.class, java.util.Map.class);
        write.setAccessible(true);
        write.invoke(vault, entriesField.get(vault), 0, vault.drafts(), board, legacyMarks);

        Vault reopened = constructor.newInstance(context);
        check(reopened.trashed().size() == Vault.MAX_TRASH_ENTRIES + 1, "legacy overfull trash is preserved");
        expectTrashLimit(reopened, Set.of(active.id()));
        reopened.restoreClips(Set.of(extraId));
        check(reopened.entry(extraId).id().equals(extraId), "overfull trash still allows restoration");
        expectTrashLimit(reopened, Set.of(active.id()));
        String remove = reopened.trashed().stream().filter(item -> !item.entry().sensitive())
                .findFirst().orElseThrow().entry().id();
        reopened.purgeClips(Set.of(remove), false);
        reopened.trashClips(Set.of(active.id()), false);
        check(reopened.trashed().size() == Vault.MAX_TRASH_ENTRIES, "normal operation resumes after legacy trash is cleared");
    }

    private static void expectTrashLimit(Vault vault, Set<String> ids) throws Exception {
        try {
            vault.trashClips(ids, true);
            throw new AssertionError("trash exceeded its capacity");
        } catch (Vault.Limit expected) {
            check(expected.getMessage().contains("垃圾桶最多"), "over-capacity action explains how to free space");
        }
    }

    private void addColumn(MainActivity ui, String name) {
        await(() -> onMain(() -> dialog(ui) != null && ui.canAct()), "status editor ready");
        onMain(() -> dialog(ui).getButton(AlertDialog.BUTTON_NEUTRAL).performClick());
        editColumnName(ui, name);
        await(() -> onMain(() -> described(dialogRoot(ui), "欄位選項 " + name) != null
                && action(ui, "狀態欄 " + name) == null), "new column stays staged");
    }

    private static boolean inColumn(Vault vault, String clip, String column) {
        try {
            return vault.list().stream().anyMatch(entry -> entry.id().equals(clip))
                    && column.equals(vault.board().columnOf(clip));
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }

    private static boolean inTrash(Vault vault, String clip) {
        try {
            return vault.trashed().stream().anyMatch(item -> item.entry().id().equals(clip));
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }

    private Point clipPoint(MainActivity ui, String content) {
        View view = onMain(() -> named(root(ui), content));
        runOnMainSync(() -> view.requestRectangleOnScreen(new android.graphics.Rect(0, 0, view.getWidth(), view.getHeight()), true));
        return onMain(() -> center(view));
    }

    private void swipeClip(MainActivity ui, String content, int direction) {
        swipeClip(ui, content, direction, 150);
    }

    private void swipeClip(MainActivity ui, String content, int direction, int distanceDp) {
        await(() -> onMain(ui::hasWindowFocus), "clip screen ready for a swipe");
        Point from = clipPoint(ui, content);
        long down = SystemClock.uptimeMillis();
        dragEvent(down, MotionEvent.ACTION_DOWN, from);
        float distance = ui.dp(distanceDp) * direction;
        for (int index = 1; index <= 6; index++) {
            dragEvent(down, MotionEvent.ACTION_MOVE, new Point(from.x() + distance * index / 6, from.y()));
            SystemClock.sleep(16);
        }
        dragEvent(down, MotionEvent.ACTION_UP, new Point(from.x() + distance, from.y()));
    }

    private void articleImages(Vault vault, String marker) throws Exception {
        var bitmap = android.graphics.Bitmap.createBitmap(20, 16, android.graphics.Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(Color.BLUE);
        var bytes = new java.io.ByteArrayOutputStream();
        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bytes);
        bitmap.recycle();
        Vault.Entry image = vault.addAttachment("image/png", marker + ".png", bytes.toByteArray(), false, "");
        String remote = "https://127.0.0.1/image.png";
        Vault.Entry source = vault.addText("- [ ] " + marker + "\n\n![外部圖](" + remote + ")",
                TextFormat.MARKDOWN_CARD, false, "");
        Draft draft = vault.createDraft("圖片往返 " + marker.replace("-", ""));
        vault.addDraftClips(draft.id(), List.of(source.id(), image.id()), false);
        Draft reinserted = vault.createDraft("再次插入 " + marker);
        MainActivity activity = (MainActivity) startActivitySync(new Intent(getTargetContext(), MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            await(() -> onMain(() -> activity.canAct() && action(activity, "拼報") != null), "article clip screen");
            onMain(() -> action(activity, "拼報").performClick());
            await(() -> onMain(() -> activity.canAct() && named(root(activity), draft.title()) != null), "article shelf");
            onMain(() -> button((View) named(root(activity), draft.title()).getParent(), "開啟").performClick());
            await(() -> onMain(() -> activity.canAct() && action(activity, "複製全文") != null), "article workspace");
            onMain(() -> action(activity, "複製全文").performClick());
            var clipboard = activity.getSystemService(android.content.ClipboardManager.class);
            await(() -> onMain(() -> {
                var clip = clipboard.getPrimaryClip();
                return activity.canAct() && clip != null && clip.getItemAt(0).getText() != null
                        && clip.getItemAt(0).getText().toString().startsWith("# " + draft.title());
            }), "article Markdown copied to the clipboard");
            String body = onMain(() -> clipboard.getPrimaryClip().getItemAt(0).getText().toString());
            onMain(() -> action(activity, "剪輯").performClick());
            await(() -> onMain(() -> activity.canAct() && activity.hasWindowFocus()
                    && action(activity, "儲存目前剪貼簿") != null), "ready to capture the copied article");
            onMain(() -> action(activity, "儲存目前剪貼簿").performClick());
            await(() -> onMain(() -> dialog(activity) != null && named(dialogRoot(activity),
                    "將 Markdown 文章與圖片保存到本機加密資料庫。") != null), "capture recognizes the copied article and image");
            onMain(() -> dialog(activity).getButton(AlertDialog.BUTTON_POSITIVE).performClick());
            await(() -> onMain(() -> activity.canAct() && named(root(activity), body) != null), "stored article card visible");
            Vault.Entry saved = vault.list().stream().filter(entry -> entry.content().equals(body)).findFirst().orElseThrow();
            check(saved.format() == TextFormat.MARKDOWN_CARD && saved.images().size() == 1
                    && Vault.Entry.fromJson(saved.toJson()).equals(saved), "copied Markdown and attachments persist together");
            vault.delete(image.id());
            vault.deleteDraft(vault.draft(draft.id()));
            check(java.util.Arrays.equals(bytes.toByteArray(), vault.inlineImage(saved.images().values().iterator().next())),
                    "recaptured image survives deleting the original card and the source draft");
            onMain(() -> named(root(activity), body).performClick());
            await(() -> onMain(() -> activity.markdownPreview != null), "saved Markdown reader");
            MarkdownPreview viewer = onMain(() -> activity.markdownPreview);
            await(() -> previewHas(viewer, "Array.from(document.images).some(i => i.naturalWidth === 20"
                    + " && i.src.startsWith('data:image/webp;')) && document.querySelector('.media-image a:last-child').href === '"
                    + remote + "' && mediaCards[0].state === 'failed'"),
                    "retained image displays, while a blocked remote host leaves an external image link");
            Draft inserted = vault.addDraftClips(reinserted.id(), List.of(saved.id()), false);
            var zipped = new java.io.ByteArrayOutputStream();
            Article.writeZip(vault, inserted, zipped);
            try (var zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(zipped.toByteArray()))) {
                check(zip.getNextEntry().getName().equals("article.md"), "ZIP starts with Markdown source");
                check(zip.getNextEntry().getName().equals(saved.images().keySet().iterator().next()),
                        "ZIP contains the named image");
                var extracted = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[256];
                for (int length; (length = zip.read(buffer)) != -1;) extracted.write(buffer, 0, length);
                check(java.util.Arrays.equals(extracted.toByteArray(), bytes.toByteArray()), "ZIP includes its inline image");
            }

            onMain(() -> dialog(activity).getButton(AlertDialog.BUTTON_POSITIVE).performClick());
            await(() -> onMain(activity::hasWindowFocus), "clip list focused after closing the article");
            runOnMainSync(() -> activity.copyArticle("私密拼報", new Article.Copied(body, saved.images()), true));
            onMain(() -> action(activity, "新增文字").performClick());
            onMain(() -> choose(dialog(activity).getListView(), "Markdown"));
            runOnMainSync(() -> {
                editInput(activity).setText(body);
                described(dialogRoot(activity), "預覽").performClick();
            });
            await(() -> onMain(() -> activity.markdownPreview != null), "manually pasted article opens its reader");
            MarkdownPreview pasted = onMain(() -> activity.markdownPreview);
            await(() -> previewHas(pasted, "Array.from(document.images).some(i => i.naturalWidth === 20)"
                    + " && mediaCards[0].manual === '1' && mediaCards[0].state === 'new' && !mediaCards[0].load.hidden"),
                    "manually pasted private article keeps local images and waits for consent before loading remote images");
            runOnMainSync(() -> {
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("fixture", "replacement"));
                dialog(activity).getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            });
            await(() -> onMain(() -> activity.canAct() && dialog(activity) == null), "pasted private article saves");
            check(vault.list().stream().anyMatch(entry -> entry.sensitive() && entry.content().equals(body)
                    && entry.images().equals(saved.images())), "verified pasted content keeps its privacy and images after clipboard changes");
        } finally {
            runOnMainSync(activity::finish);
            for (Draft stored : vault.drafts()) {
                if (stored.id().equals(draft.id()) || stored.id().equals(reinserted.id())) vault.deleteDraft(stored);
            }
            for (Vault.Entry entry : vault.list()) {
                if (entry.id().equals(image.id()) || entry.id().equals(source.id())
                        || entry.content().startsWith("# " + draft.title())) vault.delete(entry.id());
            }
        }
    }

    private void markdownMedia(Vault vault, String marker) throws Exception {
        String webUrl = "https://127.0.0.1/" + marker;
        String videoUrl = "https://youtu.be/M7lc1UVf-VE";
        String body = "# " + marker + "\n\n[網站] (" + webUrl + ")\n\n[查看網站](" + webUrl + ")\n\n"
                + ("本文內的 [連結](" + webUrl + ") 照常顯示。\n\n").repeat(22)
                + "```\n" + videoUrl + "\n```\n\n" + videoUrl;
        Vault.Entry note = vault.addText(body, "", TextFormat.MARKDOWN_CARD, false, "");
        Vault.Entry website = vault.addText("[網站](" + webUrl + ")", "", TextFormat.MARKDOWN_CARD, false, "");
        Vault.Entry video = vault.addText(videoUrl, videoUrl, TextFormat.URL, false, "");
        Draft draft = vault.createDraft("Markdown 媒體 " + marker);
        vault.addDraftClips(draft.id(), List.of(note.id(), website.id(), video.id()), false);
        MainActivity activity = (MainActivity) startActivitySync(new Intent(getTargetContext(), MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            await(() -> onMain(() -> activity.canAct() && named(root(activity), body) != null), "Markdown clip is visible");
            check(note.type().equals("Markdown") && website.type().equals("網址") && video.type().equals("影片"),
                    "only standalone links determine the card label");
            check(onMain(() -> named(root(activity), "網址") != null && named(root(activity), "影片") != null),
                    "both labels are visible in the clip list");
            onMain(() -> named(root(activity), body).performClick());
            await(() -> onMain(() -> activity.markdownPreview != null), "clip opens its Markdown reader");
            MarkdownPreview reader = onMain(() -> activity.markdownPreview);
            await(() -> previewHas(reader, "mediaCards.length === 2 && mediaCards[0].state === 'failed'"
                    + " && mediaCards[1].state === 'new'"), "only the visible website preview loads automatically");
            await(() -> previewHas(reader, "mediaCards[0].box.previousElementSibling.querySelector('a').href === '" + webUrl
                    + "' && document.querySelector('pre').textContent.includes('" + videoUrl + "')"),
                    "original link is usable after failure and code stays literal");

            String play = "mediaCards[1].toggle";
            await(() -> onMain(reader::hasWindowFocus), "Markdown reader accepts touch");
            Point position = webPoint(reader, play);
            await(() -> previewHas(reader, "(() => { const b = " + play + ".getBoundingClientRect(); return "
                    + "document.elementFromPoint(b.left + b.width/2, b.top + b.height/2) === " + play + "; })()"),
                    "play link is in the visible Markdown viewport");
            runOnMainSync(() -> reader.evaluateJavascript("document.addEventListener('click', event => "
                    + "{ document.body.dataset.mediaTap = String(event.target === " + play + "); }, {once:true})", null));
            long down = SystemClock.uptimeMillis();
            dragEvent(down, MotionEvent.ACTION_DOWN, position);
            SystemClock.sleep(60);
            dragEvent(down, MotionEvent.ACTION_UP, position);
            await(() -> previewHas(reader, "document.body.dataset.mediaTap === 'true'"), "touch reaches the play link");
            await(() -> onMain(() -> {
                View player = described(reader.container(), "YouTube 內嵌播放器");
                return player != null && player.isShown() && player.getWidth() > 0 && player.getHeight() > 0;
            }), "inline Markdown player is visible in the article");
            android.webkit.WebView player = onMain(() ->
                    (android.webkit.WebView) described(reader.container(), "YouTube 內嵌播放器"));
            await(() -> previewHas(player, "((document.querySelector('iframe') || {}).src || '')"
                    + ".includes('/embed/M7lc1UVf-VE')") || onMain(() -> !player.isAttachedToWindow()),
                    "the visible player embeds the selected video or reports a connection failure");
            if (!onMain(player::isAttachedToWindow)) {
                await(() -> previewHas(reader, "mediaCards[1].player.hidden"
                        + " && mediaCards[1].box.previousElementSibling.querySelector('a').href === '" + videoUrl + "'"),
                        "failed playback preserves its original link");
            }
            onMain(() -> described(dialogRoot(activity), "編輯").performClick());
            await(() -> onMain(() -> !player.isAttachedToWindow() && body.contentEquals(editInput(activity).getText())),
                    "return to editing destroys player and preserves original source");
            onMain(() -> dialog(activity).getButton(AlertDialog.BUTTON_POSITIVE).performClick());
            onMain(() -> action(activity, "拼報").performClick());
            await(() -> onMain(() -> activity.canAct() && named(root(activity), draft.title()) != null), "media Pinbao shelf");
            onMain(() -> button((View) named(root(activity), draft.title()).getParent(), "開啟").performClick());
            await(() -> onMain(() -> activity.canAct() && action(activity, "預覽全文") != null), "media Pinbao workspace");
            check(onMain(() -> named(root(activity), "網址") != null && named(root(activity), "影片") != null),
                    "both labels are visible in Pinbao");
            onMain(() -> action(activity, "預覽全文").performClick());
            await(() -> onMain(() -> activity.markdownPreview != null), "Pinbao opens its Markdown reader");
            MarkdownPreview article = onMain(() -> activity.markdownPreview);
            await(() -> previewHas(article, "mediaCards.length === 4 && mediaCards[0].state === 'failed'"),
                    "Pinbao uses the same rule for standalone links");
        } finally {
            runOnMainSync(activity::finish);
            vault.deleteDraft(vault.draft(draft.id()));
            vault.delete(note.id());
            vault.delete(website.id());
            vault.delete(video.id());
        }
    }

    private void linkPreviews(Vault vault, String marker) throws Exception {
        String id = "M7lc1UVf-VE";
        URI cover = URI.create("https://i.ytimg.com/vi/" + id + "/hqdefault.jpg");
        for (String url : List.of("https://www.youtube.com/watch?t=8&v=" + id,
                "https://youtu.be/" + id, "https://m.youtube.com/shorts/" + id,
                "https://www.youtube.com/live/" + id, "https://www.youtube-nocookie.com/embed/" + id)) {
            check(LinkPreview.youtubeId(URI.create(url)).equals(id), "recognize YouTube URL");
            check(cover.equals(LinkPreview.youtubeThumbnailUrl(URI.create(url))), "same cover for each YouTube URL");
        }
        for (String url : List.of("https://example.com/watch?v=" + id,
                "https://youtu.be.example.com/" + id, "https://youtube.com/playlist?list=" + id,
                "https://www.youtube.com/watch?v=short")) {
            check(LinkPreview.youtubeId(URI.create(url)).isEmpty(), "reject unsupported video URL");
            check(LinkPreview.youtubeThumbnailUrl(URI.create(url)) == null, "unsupported URLs use page metadata");
        }
        URI base = URI.create("https://example.com/folder/page");
        String html = "<meta content='/og.png' property='og:image'><meta PROPERTY='og:title' content='T &amp; C'>"
                + "<meta name=twitter:title content='Alternative'><title>Title</title>";
        LinkPreview.Metadata metadata = LinkPreview.metadata(html.getBytes(StandardCharsets.UTF_8), "text/html", base);
        check(metadata.title().equals("T & C") && metadata.image().equals(base.resolve("/og.png")),
                "decode and resolve HTML metadata");
        String fallback = "<title>標題</title><meta property=og:image content='http://example.com/unsafe.png'>";
        check(LinkPreview.metadata(fallback.getBytes(StandardCharsets.UTF_8), "text/html; charset=utf-8", base)
                .equals(new LinkPreview.Metadata("標題", null)), "HTML title and HTTPS image policy");

        String unreachable = "http://127.0.0.1/" + marker;
        String primary = "https://property.invalid/" + marker;
        String videoUrl = "https://youtu.be/" + id;
        check(Article.firstWebLink("`https://code.invalid/` [影片](" + videoUrl + ") "
                + "https://second.invalid/", TextFormat.MARKDOWN).equals(URI.create(videoUrl)),
                "use the first visible Markdown link and skip code");
        check(Article.firstWebLink("![圖片](https://image.invalid/photo.png)\n\n~~~\n"
                + "https://code.invalid/\n~~~", TextFormat.MARKDOWN) == null,
                "image sources and fenced code do not trigger a preview");
        Vault.Entry hidden = vault.addText("Hidden " + marker + "\nhttps://secret.invalid/" + marker,
                "https://secret-property.invalid/", TextFormat.PLAIN, true, marker);
        Vault.Entry attributeOnly = vault.addText("Property only " + marker,
                "https://property-only.invalid/", TextFormat.PLAIN, false, "");
        Vault.Entry video = vault.addText("Video " + marker + "\n[影片](" + videoUrl + ")",
                "", TextFormat.MARKDOWN, false, "");
        Vault.Entry page = vault.addText("Page " + marker + "\n" + unreachable,
                primary, TextFormat.PLAIN, false, "");
        Draft mediaDraft = vault.createDraft("影音 " + marker);
        vault.addDraftClips(mediaDraft.id(), List.of(video.id()), false);
        MainActivity screen = null;
        try {
            screen = (MainActivity) startActivitySync(new Intent(getTargetContext(), MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            MainActivity ui = screen;
            await(() -> onMain(() -> ui.canAct() && named(root(ui), video.content()) != null), "link fixtures visible");
            check(onMain(() -> named(root(ui), "secret.invalid") == null
                    && named(root(ui), hidden.content()) == null), "private preview details stay hidden");
            check(onMain(() -> named(root(ui), "property.invalid") == null
                    && named(root(ui), "property-only.invalid") == null), "attributes do not generate preview cards");
            View pageCard = onMain(() -> (View) named(root(ui), page.content()).getParent());
            await(() -> onMain(() -> button(pageCard, "重試") != null
                    && named(pageCard, "127.0.0.1") != null), "body preview automatically loads and handles failure");
            check(onMain(() -> button(pageCard, "開啟內文連結") != null), "body link fallback remains available");
            View videoCard = onMain(() -> (View) named(root(ui), video.content()).getParent());
            check(onMain(() -> !described(videoCard, "開啟連結").isEnabled()
                    && find(videoCard, view -> view instanceof android.webkit.WebView) == null),
                    "body video is available with no main URL, but the player waits for a tap");
            View play = onMain(() -> described(videoCard, "播放 YouTube"));
            runOnMainSync(() -> {
                ScrollView scroll = (ScrollView) find(root(ui), view -> view instanceof ScrollView);
                scroll.scrollTo(0, ((View) videoCard.getParent()).getTop() + videoCard.getTop());
            });
            await(() -> onMain(() -> ui.canAct() && play.getGlobalVisibleRect(new android.graphics.Rect())),
                    "inline play is visible after scrolling to its card");
            Point playPosition = onMain(() -> center(play));
            long down = SystemClock.uptimeMillis();
            dragEvent(down, MotionEvent.ACTION_DOWN, playPosition);
            dragEvent(down, MotionEvent.ACTION_UP, playPosition);
            await(() -> onMain(() -> find(videoCard, view -> view instanceof android.webkit.WebView) != null
                    && dialog(ui) == null), "video loads directly inside the original card");
            android.webkit.WebView player = onMain(() -> (android.webkit.WebView) find(videoCard,
                    view -> view instanceof android.webkit.WebView));
            await(() -> previewHas(player, "(document.querySelector('iframe') || {}).src === "
                            + "'https://www.youtube-nocookie.com/embed/" + id + "?autoplay=1&playsinline=1&fs=0'"),
                    "official embed is created for the selected video");
            check(onMain(() -> button(videoCard, "在 YouTube 開啟") != null), "YouTube fallback is visible in the card");
            onMain(() -> button(videoCard, "停止").performClick());
            await(() -> onMain(() -> find(videoCard, view -> view instanceof android.webkit.WebView) == null
                    && described(videoCard, "播放 YouTube").isShown()), "stopping restores the same card");

            onMain(() -> action(ui, "拼報").performClick());
            await(() -> onMain(() -> ui.canAct() && named(root(ui), mediaDraft.title()) != null), "video Pinbao shelf");
            onMain(() -> button((View) named(root(ui), mediaDraft.title()).getParent(), "開啟").performClick());
            await(() -> onMain(() -> ui.canAct() && described(root(ui), "播放 YouTube") != null), "Pinbao inline video");
            onMain(() -> described(root(ui), "播放 YouTube").performClick());
            await(() -> onMain(() -> button(root(ui), "停止") != null
                    && find(root(ui), view -> view instanceof android.webkit.WebView) != null), "Pinbao inline player starts");
            View pinbaoPlayer = onMain(() -> find(root(ui), view -> view instanceof android.webkit.WebView));
            onMain(() -> action(ui, "剪輯").performClick());
            await(() -> onMain(() -> !pinbaoPlayer.isAttachedToWindow()
                    && ui.canAct() && action(ui, "新增文字") != null), "leaving Pinbao detaches its player");

            AtomicReference<String> opened = new AtomicReference<>();
            ActivityMonitor browser = new ActivityMonitor() {
                @Override public ActivityResult onStartActivity(Intent intent) {
                    if (!Intent.ACTION_VIEW.equals(intent.getAction())) return null;
                    opened.set(intent.getDataString());
                    return new ActivityResult(Activity.RESULT_OK, null);
                }
            };
            addMonitor(browser);
            try {
                onMain(() -> described((View) named(root(ui), page.content()).getParent(), "開啟連結").performClick());
                await(() -> primary.equals(opened.get()), "toolbar opens the separately stored URL");
                View refreshedPage = onMain(() -> (View) named(root(ui), page.content()).getParent());
                runOnMainSync(() -> refreshedPage.requestRectangleOnScreen(new android.graphics.Rect(
                        0, 0, refreshedPage.getWidth(), refreshedPage.getHeight()), true));
                await(() -> onMain(() -> button(refreshedPage, "開啟內文連結") != null), "body preview is restored");
                onMain(() -> button((View) named(root(ui), page.content()).getParent(), "開啟內文連結").performClick());
                await(() -> unreachable.equals(opened.get()), "preview opens the URL from the body");
            } finally {
                removeMonitor(browser);
            }

        } finally {
            if (screen != null) {
                MainActivity ui = screen;
                runOnMainSync(ui::finish);
            }
            vault.deleteDraft(vault.draft(mediaDraft.id()));
            vault.delete(page.id());
            vault.delete(video.id());
            vault.delete(attributeOnly.id());
            vault.delete(hidden.id());
        }
    }

    private void sharedCards(Vault vault, String marker) throws Exception {
        String item = "買牛奶 " + marker;
        String checked = "- [x] " + item + "\n- [ ] 第二項";
        var ordered = Checklist.Style.ORDERED;
        var bullets = Checklist.Style.BULLETS;
        var tasks = Checklist.Style.TASKS;
        check(Checklist.display(Checklist.items(checked), ordered, true).equals("1. " + item + "\n2. 第二項"),
                "ordered output uses its own style");
        check(Checklist.display(Checklist.items(checked), bullets, true).equals("- " + item + "\n- 第二項"),
                "bullet output uses its own style");
        check(Checklist.display(Checklist.items(checked), tasks, true).equals(checked),
                "task output includes its checked state");
        var old = Draft.Block.text(Draft.Block.Kind.NUMBERED.mime, item + "\n[X] literal");
        check(old.listStyle() == ordered && !old.listItems().get(1).checked()
                && old.listItems().get(1).text().equals("[X] literal"), "old numbered blocks keep literal content");

        String orderedItem = "有序篩選 " + marker;
        String bulletItem = "無序篩選 " + marker;
        String privateItem = "私密篩選 " + marker;
        String privateTitle = "私密清單 " + marker;
        String markdownBody = "- [ ] Markdown 篩選 " + marker;
        String website = "https://example.invalid/" + marker;
        String video = "https://youtu.be/M7lc1UVf-VE?fixture=" + marker;
        var filterFixtures = List.of(
                vault.addText("- [ ] " + orderedItem, ordered.format, false, ""),
                vault.addText("- [ ] " + bulletItem, bullets.format, false, ""),
                vault.addText("- [ ] " + privateItem, tasks.format, true, privateTitle),
                vault.addText(markdownBody, website, TextFormat.MARKDOWN_CARD, false, ""),
                vault.addText(website, "", TextFormat.MARKDOWN_CARD, false, ""),
                vault.addText(video, TextFormat.URL, false, ""));

        MainActivity screen = (MainActivity) startActivitySync(new Intent(getTargetContext(), MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Vault.Entry created = null;
        Draft draft = null;
        try {
            await(() -> onMain(() -> screen.canAct() && action(screen, "新增文字") != null), "shared cards home");
            onMain(() -> action(screen, "新增文字").performClick());
            onMain(() -> choose(dialog(screen).getListView(), "清單"));
            runOnMainSync(() -> {
                editInput(screen).setText(item + "\n第二項");
                dialog(screen).getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            });
            await(() -> onMain(() -> screen.canAct() && described(root(screen), item) != null),
                    "new task list renders on the clip card");
            onMain(() -> described(root(screen), item).performClick());
            await(() -> onMain(() -> screen.canAct() && named(root(screen), "已完成 1／2") != null),
                    "first task checked");
            created = vault.list().stream().filter(entry -> entry.content().equals(checked)).findFirst().orElseThrow();
            onMain(() -> named(root(screen), item).performClick());
            runOnMainSync(() -> {
                ChecklistInput input = (ChecklistInput) editInput(screen);
                check(input.getText().toString().equals(item + "\n第二項"), "gutter markers stay out of editable text");
                input.getText().insert(0, "[x] 字面文字\n");
                input.getText().insert(input.length(), "\n貼上第一行\n貼上第二行");
                var pasted = input.items();
                check(pasted.size() == 5 && pasted.get(0).text().equals("[x] 字面文字")
                        && !pasted.get(0).checked() && pasted.get(1).checked()
                        && !pasted.get(3).checked(), "paste preserves existing checks and literal markers");
                input.getText().delete(input.getText().toString().indexOf("\n貼上第一行"), input.length());
                input.getText().delete(0, "[x] 字面文字\n".length());
                named(dialogRoot(screen), "有序").performClick();
                dialog(screen).getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            });
            await(() -> onMain(() -> screen.canAct() && named(root(screen), "1. " + item) != null),
                    "ordered style renders on the clip card");
            created = vault.entry(created.id());
            check(created.format() == TextFormat.LIST_ORDERED, "clip style is stored beside canonical checked data");
            check(Vault.Entry.fromJson(created.toJson()).equals(created), "typed clip survives JSON round trip");

            draft = vault.createDraft("清單 " + marker);
            Draft target = draft;
            String clipId = created.id();
            onMain(() -> described(root(screen).findViewWithTag(clipId), "加入拼報").performClick());
            await(() -> onMain(() -> dialog(screen) != null && dialog(screen).getListView() != null), "list Pinbao picker");
            onMain(() -> choose(dialog(screen).getListView(), target.title()));
            await(() -> onMain(() -> screen.canAct() && dialog(screen) == null), "list added to Pinbao");
            Draft copied = vault.draft(draft.id());
            check(copied.blocks().get(0).listStyle() == ordered && copied.blocks().get(0).listItems().get(0).checked(),
                    "Pinbao copies the saved style and hidden check state");
            check(Article.exportMarkdown(copied).contains("1. " + item)
                    && !Article.exportMarkdown(copied).contains("[x]"), "export follows the active style");
            var taskBlock = copied.blocks().get(0).withText(checked, TextFormat.LIST_TASKS);
            Draft taskDraft = vault.updateDraft(copied, copied.withContent(copied.title(), List.of(taskBlock)));
            var article = Article.preview(taskDraft);
            int task = article.source().indexOf("[x]");
            Draft changed = article.toggle(taskDraft, task, false);
            check(!changed.blocks().get(0).listItems().get(0).checked()
                    && Checklist.items(vault.entry(created.id()).content()).get(0).checked(),
                    "full-preview toggle updates the Pinbao copy only");

            onMain(() -> named(root(screen), "1. " + item).performClick());
            runOnMainSync(() -> {
                named(dialogRoot(screen), "待辦").performClick();
                dialog(screen).getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            });
            await(() -> onMain(() -> described(root(screen), item) instanceof android.widget.CheckBox box
                    && box.isChecked()), "switching back to tasks recalls the checked state");
            onMain(() -> described(root(screen), item).performClick());
            await(() -> onMain(() -> described(root(screen), item) instanceof android.widget.CheckBox box
                    && !box.isChecked() && screen.canAct()), "the native checkbox changes the saved clip");
            check(!Checklist.items(vault.entry(created.id()).content()).get(0).checked(),
                    "native checkbox is persisted");
            await(() -> onMain(() -> button(root(screen), "全部").getWidth() > 0), "filter buttons laid out");
            runOnMainSync(() -> checkFilterLayout(screen));
            check(onMain(() -> named(root(screen), markdownBody) != null && named(root(screen), privateTitle) != null
                    && named(root(screen), privateItem) == null), "All shows both Markdown and the masked private card");
            onMain(() -> button(root(screen), "文字").performClick());
            check(onMain(() -> named(root(screen), markdownBody) != null && named(root(screen), item) == null
                    && named(root(screen), website) == null && named(root(screen), video) == null
                    && named(root(screen), privateTitle) == null), "Text shows only public text and Markdown cards");
            onMain(() -> button(root(screen), "連結").performClick());
            check(onMain(() -> named(root(screen), website) != null && named(root(screen), video) != null
                    && named(root(screen), markdownBody) == null && named(root(screen), privateTitle) == null),
                    "Links shows website and video cards rather than cards with only a primary link attribute");
            onMain(() -> button(root(screen), "私密").performClick());
            check(onMain(() -> named(root(screen), privateTitle) != null && named(root(screen), privateItem) == null
                    && named(root(screen), markdownBody) == null && named(root(screen), item) == null),
                    "Private shows only masked private cards");
            onMain(() -> button(root(screen), "清單").performClick());
            check(onMain(() -> named(root(screen), "1. " + orderedItem) != null
                    && named(root(screen), "• " + bulletItem) != null && named(root(screen), item) != null
                    && named(root(screen), markdownBody) == null && named(root(screen), privateTitle) == null),
                    "List includes all public list styles and leaves private lists out");
            runOnMainSync(() -> ((EditText) find(root(screen), view -> view instanceof EditText)).setText("有序篩選"));
            check(onMain(() -> named(root(screen), "1. " + orderedItem) != null
                    && named(root(screen), "• " + bulletItem) == null && named(root(screen), item) == null),
                    "search narrows the List filter");
        } finally {
            runOnMainSync(screen::finish);
            for (Vault.Entry fixture : filterFixtures) vault.delete(fixture.id());
            if (draft != null) vault.deleteDraft(vault.draft(draft.id()));
            if (created != null) vault.delete(created.id());
        }
    }

    private static void checkFilterLayout(MainActivity screen) {
        View first = button(root(screen), "全部");
        ViewGroup row = (ViewGroup) first.getParent();
        View viewport = (View) row.getParent();
        check(row.getChildCount() == 6, "six classification buttons");
        for (int index = 0; index < row.getChildCount(); index++) {
            View chip = row.getChildAt(index);
            check(chip.getWidth() >= screen.dp(48) && chip.getHeight() >= screen.dp(48)
                    && Math.abs(chip.getWidth() - first.getWidth()) <= 1, "equal buttons with 48 dp touch targets");
        }
        var config = screen.getResources().getConfiguration();
        if (config.fontScale == 1f && config.screenWidthDp >= 360) {
            check(row.getWidth() == viewport.getWidth(), "all six buttons fill the viewport without scrolling");
        }
    }

    private static void checklist() {
        String input = "  \\[x]  \r\n  \\- [ ] 原文 * _ ` 🧩  \r\n\r\n- [X] 完成\n[x]ylophone\n\t";
        List<Checklist.Item> expected = List.of(new Checklist.Item("[x]", false),
                new Checklist.Item("- [ ] 原文 * _ ` 🧩", false), new Checklist.Item("完成", true),
                new Checklist.Item("[x]ylophone", false));
        check(Checklist.items(input).equals(expected), "literal markers, Unicode, CRLF and blank lines");
        String normalized = Checklist.normalize(input);
        check(Checklist.items(normalized).equals(expected), "checked and literal text round-trip");
        check(normalized.equals(Checklist.normalize(normalized)), "saved representation is stable");
        check(Checklist.render(expected, false).contains("☑ 完成"), "plain text state");
    }

    private static void privacy(Vault vault, String marker) throws Exception {
        List<String> clips = new ArrayList<>();
        Draft draft = vault.createDraft("Privacy " + marker);
        try {
            Vault.Entry text = vault.addText(marker, false, "");
            clips.add(text.id());
            Vault.Entry image = vault.addAttachment("image/png", marker + ".png",
                    marker.getBytes(StandardCharsets.UTF_8), false, "");
            clips.add(image.id());
            Vault.Entry link = vault.addText("https://example.com/" + marker, true, "連結提示");
            clips.add(link.id());
            check(link.displayTitle().equals("連結提示"), "description set on new capture");

            check(!vault.addDraftClips(draft.id(), List.of(text.id(), image.id()), false).sensitive(), "public copies");
            vault.protectEntry(text.id(), "  工作帳號\n副本  ");
            vault.protectEntry(image.id(), "");
            check(vault.entry(text.id()).displayTitle().equals("工作帳號 副本"), "conversion description");
            check(vault.entry(image.id()).displayTitle().equals("****"), "blank description falls back to mask");
            check(vault.captureText(marker, true, "new capture", null, true).entry().displayTitle().equals("工作帳號 副本"),
                    "duplicate capture preserves the existing description");
            vault.updateText(text.id(), marker + " edited", TextFormat.PLAIN);
            check(vault.entry(text.id()).displayTitle().equals("工作帳號 副本"), "content edits preserve description");
            vault.setPinned(text.id(), true);
            vault.updateDetails(text.id(), "fixture", "已編輯標題");
            Vault.Entry renamed = vault.entry(text.id());
            check(Vault.Entry.fromJson(renamed.toJson()).displayTitle().equals("已編輯標題"),
                    "edited description survives serialization");
            JSONObject legacyEntry = renamed.toJson();
            legacyEntry.remove("title");
            legacyEntry.put("privateDescription", "舊版描述");
            check(Vault.Entry.fromJson(legacyEntry).displayTitle().equals("舊版描述"), "legacy title kept");
            legacyEntry.remove("privateDescription");
            check(Vault.Entry.fromJson(legacyEntry).displayTitle().equals("****"), "legacy entry fallback");
            vault.updateDetails(text.id(), "fixture", "　 ");
            check(vault.entry(text.id()).displayTitle().equals("****"), "clear description");
            check(vault.entry(text.id()).sensitive() && vault.entry(text.id()).pinned(), "options keep privacy");
            try {
                vault.addDraftClips(draft.id(), List.of(link.id()), false);
                throw new AssertionError("private insert accepted without verification");
            } catch (Vault.Limit expected) {}
            Draft stored = vault.addDraftClips(draft.id(), List.of(link.id()), true);
            check(stored.blocks().stream().allMatch(Draft.Block::sensitive), "all three copies protected");
            vault.delete(text.id());
            vault.delete(image.id());
            Draft.Block imageCopy = stored.blocks().get(1);
            check(Arrays.equals(vault.draftImage(stored, imageCopy), marker.getBytes(StandardCharsets.UTF_8)),
                    "image copy retained after source deletion");
            Draft.Block editedText = stored.blocks().get(0).withContent("Edited fixture");
            stored = vault.updateDraft(stored, stored.withContent(stored.title(), List.of(editedText, imageCopy)));
            check(editedText.sensitive() && Draft.fromJson(stored.toJson()).sensitive(), "editing and serialization");
            stored = vault.updateDraft(stored, stored.withContent(stored.title(), List.of(imageCopy)));
            check(stored.sensitive(), "another protected copy remains");
            Draft plain = vault.updateDraft(stored, stored.withContent(stored.title(),
                    List.of(Draft.Block.text(Draft.Block.PARAGRAPH, "Public paragraph"))));
            check(!plain.sensitive(), "last private copy removed");
            JSONObject legacy = stored.toJson();
            JSONArray blocks = legacy.getJSONArray("blocks");
            blocks.getJSONObject(0).remove("sensitive");
            check(Draft.fromJson(legacy).blocks().get(0).sensitive(), "legacy copy with unknown source stays private");
        } finally {
            vault.deleteDraft(vault.draft(draft.id()));
            for (String id : clips) vault.delete(id);
        }
    }

    private static void arrangement() throws Exception {
        Draft first = Draft.create("Arrangement");
        Draft.Block a = Draft.Block.text(Draft.Block.PARAGRAPH, "A");
        Draft.Block b = Draft.Block.text(Draft.Block.PARAGRAPH, "B");
        Draft.Block c = Draft.Block.text(Draft.Block.PARAGRAPH, "C");
        Draft.Block d = Draft.Block.text(Draft.Block.PARAGRAPH, "D");
        Draft source = first.withContent(first.title(), List.of(a, b, c, d));
        Draft grouped = source.group(Set.of(c.id(), a.id()), "Hidden heading", 1);
        check(grouped.blocks().equals(List.of(a, c, b, d)), "group keeps original relative order");
        check(!grouped.canGroup(Set.of(a.id(), b.id())), "cannot nest grouped cards");
        check(Draft.fromJson(grouped.toJson()).equals(grouped), "group and color round-trip");
        Draft folded = grouped.toggleBlock(0).toggleGroup(grouped.groups().get(0));
        Draft roundTrip = Draft.fromJson(folded.toJson());
        check(roundTrip.blocks().get(0).expanded() && roundTrip.groups().get(0).collapsed(),
                "card and group state restored");
        check(roundTrip.updatedAt() == grouped.updatedAt(), "folding does not change content timestamp");
        check(Article.render(grouped).equals(Article.render(source.withContent(source.title(),
                List.of(a, c, b, d)))), "output ignores group metadata");
        Draft moved = grouped.moveSection(0, 2);
        check(moved.blocks().equals(List.of(b, d, a, c)), "entire group moves");
        Draft reordered = moved.moveInside(moved.sections().get(2), 1, 0);
        check(reordered.blocks().equals(List.of(b, d, c, a)), "group members reorder in place");
        Draft dissolved = reordered.ungroup(reordered.groups().get(0));
        check(dissolved.groups().isEmpty() && dissolved.blocks().equals(reordered.blocks()), "ungroup retains order");
        check(grouped.withContent(grouped.title(), List.of(b, d)).groups().isEmpty(), "empty group removed");

        Draft manual = source.withManualLock(true);
        check(manual.sensitive() && !manual.containsPrivateBlocks(), "manual lock alone");
        check(Draft.fromJson(manual.toJson()).equals(manual), "manual lock round-trip");
        Draft privateOnly = manual.withContent(manual.title(), List.of(a.protect(), b)).withManualLock(false);
        check(privateOnly.sensitive() && !privateOnly.manualLock(), "private block overrides manual toggle");
        check(!privateOnly.withContent(privateOnly.title(), List.of(b)).sensitive(), "remove final private block");
        check(manual.withContent(manual.title(), List.of(b)).sensitive(), "manual lock survives block removal");
        JSONObject legacy = source.toJson();
        legacy.remove("manualLock");
        legacy.remove("groups");
        check(Draft.fromJson(legacy).equals(source), "legacy ungrouped draft opens unchanged");
    }

    private static void sourceUpdates(Vault vault, String marker) throws Exception {
        Vault.Entry entry = vault.addText(marker, false, "");
        Draft draft = vault.createDraft("來源 " + marker);
        try {
            Draft current = vault.addDraftClips(draft.id(), List.of(entry.id()), false);
            check(vault.draftSource(current, 0, false) == null, "equal source has no update");
            check(vault.draftSourceDifferences(current).isEmpty(), "equal source has no indicator");
            vault.updateText(entry.id(), marker + " updated", TextFormat.PLAIN);
            Vault.SourceChange change = vault.draftSource(current, 0, false);
            check(change.content().endsWith(" updated"), "source difference");
            Draft.Block original = current.blocks().get(0);
            check(vault.draftSourceDifferences(current).equals(Set.of(original.id())), "changed source marks its card");
            current = vault.refreshDraftSource(current, 0, change, false);
            check(current.blocks().get(0).id().equals(original.id())
                    && current.blocks().get(0).content().equals(change.content()), "update keeps block identity");
            check(vault.draftSourceDifferences(current).isEmpty(), "update clears indicator");
            Draft locallyEdited = vault.updateDraft(current, current.withContent(current.title(),
                    List.of(current.blocks().get(0).withContent(marker + " local"))));
            check(vault.draftSourceDifferences(locallyEdited).equals(Set.of(original.id())), "local edit marks its card");
            current = vault.refreshDraftSource(locallyEdited, 0, vault.draftSource(locallyEdited, 0, false), false);
            vault.updateText(entry.id(), marker + " again", TextFormat.PLAIN);
            try {
                vault.refreshDraftSource(current, 0, change, false);
                throw new AssertionError("stale source accepted");
            } catch (Vault.Limit expected) {}
            vault.protectEntry(entry.id(), "");
            current = vault.draft(draft.id());
            check(vault.draftSourceDifferences(current).equals(Set.of(original.id())), "private status contains only card ID");
            check(vault.draftSource(current, 0, false).content() == null, "private preview gated");
            try {
                vault.refreshDraftSource(current, 0, vault.draftSource(current, 0, false), false);
                throw new AssertionError("private update accepted without verification");
            } catch (Vault.Limit expected) {}
            check(vault.draftSource(current, 0, true).content().endsWith(" again"), "authorized source preview");
            vault.delete(entry.id());
            check(vault.draftSource(current, 0, true) == null
                    && vault.draftSourceDifferences(current).isEmpty()
                    && vault.draft(draft.id()).blocks().get(0).content().equals(change.content()), "missing source keeps copy");
        } finally {
            vault.deleteDraft(vault.draft(draft.id()));
            vault.delete(entry.id());
        }
    }

    private void workspace(Vault vault, String marker) throws Exception {
        String name = "串聯驗收 " + marker.substring(0, 8);
        String longText = "第一行\n第二行\n第三行\n第四行\n第五行";
        String wrappedText = String.join(" ", java.util.Collections.nCopies(80, "自動換行"));
        Draft draft = vault.createDraft(name);
        Vault.Entry source = vault.addText("插入驗收 " + marker, false, "");
        MainActivity ui = null;
        try {
            vault.setPinned(source.id(), true);
            ArrayList<Draft.Block> blocks = new ArrayList<>();
            for (int index = 0; index < 10; index++) {
                blocks.add(Draft.Block.text(Draft.Block.PARAGRAPH, "排序項目 " + index));
            }
            blocks.add(Draft.Block.text(Draft.Block.PARAGRAPH, longText));
            blocks.add(Draft.Block.text(Draft.Block.PARAGRAPH, wrappedText));
            blocks.add(Draft.Block.text(Draft.Block.Kind.DIVIDER.mime, ""));
            vault.updateDraft(draft, draft.withContent(name, blocks));
            ui = (MainActivity) startActivitySync(new Intent(getTargetContext(), MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            MainActivity activity = ui;
            await(() -> onMain(() -> activity.canAct() && button(root(activity), "拼報") != null), "home");
            onMain(() -> button(root(activity), "拼報").performClick());
            await(() -> onMain(() -> activity.canAct() && named(root(activity), name) != null), "workspace shelf");
            onMain(() -> button((View) named(root(activity), name).getParent(), "開啟").performClick());
            await(() -> onMain(() -> activity.canAct() && named(root(activity), "排序項目 2") != null), "workspace editor");
            onMain(() -> action(activity, "新增區塊").performClick());
            runOnMainSync(() -> {
                AlertDialog shown = dialog(activity);
                ListView choices = (ListView) find(shown.getWindow().getDecorView(), v -> v instanceof ListView);
                check(choices != null && choices.getCount() == 3, "card block picker");
                shown.dismiss();
            });
            onMain(() -> action(activity, "插入剪輯").performClick());
            await(() -> onMain(() -> {
                AlertDialog shown = dialog(activity);
                if (shown == null) return false;
                ListView list = (ListView) find(shown.getWindow().getDecorView(), v -> v instanceof ListView);
                return list != null && list.getChildCount() > 0;
            }), "card clip picker");
            runOnMainSync(() -> {
                View dialogRoot = dialog(activity).getWindow().getDecorView();
                ListView choices = (ListView) find(dialogRoot, v -> v instanceof ListView);
                View first = choices.getChildAt(0);
                check(first != null && named(first, source.content()) != null, "preview on clip card");
                choices.performItemClick(first, 0, 0);
                button(dialogRoot, "插入 1 筆").performClick();
            });
            await(() -> onMain(() -> activity.canAct() && named(root(activity), source.content()) != null), "insert card");
            check(onMain(() -> named(root(activity), "與來源不同") == null), "new copy is unmarked");
            onMain(() -> action(activity, "剪輯").performClick());
            await(() -> onMain(() -> activity.canAct() && named(root(activity), source.content()) != null
                    && action(activity, "新增文字") != null), "clip list ready");
            onMain(() -> named(root(activity), source.content()).performClick());
            runOnMainSync(() -> {
                described(dialogRoot(activity), "編輯").performClick();
                AlertDialog shown = dialog(activity);
                EditText input = (EditText) find(shown.getWindow().getDecorView(), v -> v instanceof EditText);
                input.setText(source.content() + " 已更新");
                shown.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            });
            await(() -> onMain(() -> activity.canAct()
                    && named(root(activity), source.content() + " 已更新") != null), "source edited in clip list");
            onMain(() -> action(activity, "拼報").performClick());
            await(() -> onMain(() -> activity.canAct() && named(root(activity), "與來源不同") != null),
                    "switching back shows source difference");
            check(onMain(() -> {
                View changed = (View) body(activity, source.content()).getParent();
                TextView hint = (TextView) named(changed, "與來源不同");
                return hint != null && hint.getCompoundDrawablesRelative()[0] != null
                        && named(card(activity, 0), "與來源不同") == null;
            }), "only the changed card has text and icon");
            onMain(() -> action(activity, "切換為精簡模式").performClick());
            check(onMain(() -> named(root(activity), "與來源不同") != null), "compact mode keeps indicator");
            onMain(() -> action(activity, "切換為詳細模式").performClick());
            onMain(() -> cardAction(activity, source.content(), "卡片選項").performClick());
            await(() -> onMain(() -> dialog(activity) != null), "source menu ready");
            check(onMain(() -> dialog(activity).getListView().getCount() == 2), "edit menu excludes source update");
            onMain(() -> dialog(activity).getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
            onMain(() -> action(activity, "與來源不同").performClick());
            await(() -> onMain(() -> dialog(activity) != null && dialog(activity).getListView() != null), "source options ready");
            onMain(() -> choose(dialog(activity).getListView(), "從剪輯更新"));
            await(() -> onMain(() -> {
                AlertDialog shown = dialog(activity);
                Button confirm = shown == null ? null : shown.getButton(AlertDialog.BUTTON_POSITIVE);
                return confirm != null && confirm.getText().equals("更新卡片");
            }), "source comparison ready");
            runOnMainSync(() -> {
                AlertDialog shown = dialog(activity);
                View layout = shown.getWindow().getDecorView();
                check(named(layout, source.content()) != null && named(layout, source.content() + " 已更新") != null,
                        "source comparison displays both values");
                shown.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            });
            await(() -> onMain(() -> activity.canAct()
                    && named(root(activity), source.content() + " 已更新") != null), "source update rendered");
            check(onMain(() -> named(root(activity), "與來源不同") == null), "visual indicator clears after update");
            View editorRoot = onMain(() -> (View) root(activity).findViewById(android.R.id.content));
            ScrollView content = onMain(() -> (ScrollView) find(root(activity), v -> v instanceof ScrollView));
            Point export = onMain(() -> center(action(activity, "匯出 ZIP")));
            runOnMainSync(() -> content.scrollTo(0, 200));
            check(onMain(() -> content.getScrollY() > 0 && export.equals(center(action(activity, "匯出 ZIP")))),
                    "export stays in sticky toolbar");
            runOnMainSync(() -> content.scrollTo(0, 0));

            await(() -> onMain(() -> cardAction(activity, longText, "展開內文").isShown()
                    && cardAction(activity, wrappedText, "展開內文").isShown()), "triangle for hard and soft wrapping");
            check(onMain(() -> ((Button) cardAction(activity, longText, "展開內文")).getText().equals("▸")),
                    "collapsed triangle points right");
            onMain(() -> cardAction(activity, longText, "展開內文").performClick());
            await(() -> onMain(() -> activity.canAct() && ((Button) cardAction(activity, longText,
                    "摺疊內文")).getText().equals("▾")), "expanded triangle points down");
            onMain(() -> cardAction(activity, longText, "摺疊內文").performClick());
            await(() -> onMain(() -> activity.canAct() && cardAction(activity, longText, "展開內文").isShown()),
                    "collapse with triangle");
            check(onMain(() -> content == find(root(activity), v -> v instanceof ScrollView)
                    && editorRoot == root(activity).findViewById(android.R.id.content)), "fold retains editor surface");

            List<Point> toolbarPositions = onMain(() -> toolbarPositions(activity, "切換為精簡模式"));
            onMain(() -> action(activity, "切換為精簡模式").performClick());
            await(() -> onMain(() -> action(activity, "切換為詳細模式") != null && activity.canAct()), "compact mode");
            check(onMain(() -> named(root(activity), "排序項目 2") != null && card(activity, 2).getBackground() != null
                    && action(activity, "卡片選項") == null && action(activity, "預覽全文") != null),
                    "compact mode retains card surface, hides card headers and preserves output actions");
            await(() -> onMain(() -> toolbarPositions.equals(toolbarPositions(activity, "切換為詳細模式"))),
                    "every main toolbar control keeps its position");
            await(() -> onMain(() -> action(activity, "分隔線").getHeight() > 0), "divider laid out");
            check(onMain(() -> action(activity, "分隔線").getHeight() <= activity.dp(2)), "divider is a thin line");
            check(onMain(() -> ((TextView) named(root(activity), longText)).getMaxLines() > 3),
                    "compact mode shows the full card without a tap");

            ScrollView readingScroll = onMain(() -> (ScrollView) find(root(activity), v -> v instanceof ScrollView));
            runOnMainSync(() -> readingScroll.scrollTo(0, 150));
            int offset = onMain(readingScroll::getScrollY);
            Point navigation = onMain(() -> center(action(activity, "剪輯")));
            onMain(() -> action(activity, "剪輯").performClick());
            await(() -> onMain(() -> activity.canAct() && action(activity, "新增文字") != null), "clips");
            check(onMain(() -> navigation.equals(center(action(activity, "剪輯")))), "fixed bottom location");
            onMain(() -> action(activity, "拼報").performClick());
            await(() -> onMain(() -> action(activity, "切換為詳細模式") != null && activity.canAct()
                    && ((ScrollView) find(root(activity), v -> v instanceof ScrollView)).getScrollY() == offset),
                    "return to draft and restore reading position");
            onMain(() -> action(activity, "切換為詳細模式").performClick());
            await(() -> onMain(() -> dragHandle(activity, 0) != null), "detail restored");
            runOnMainSync(() -> ((ScrollView) find(root(activity), v -> v instanceof ScrollView)).scrollTo(0, 0));

            onMain(() -> cardAction(activity, "排序項目 0", "卡片選項").performClick());
            runOnMainSync(() -> {
                AlertDialog options = dialog(activity);
                check("編輯".equals(options.getListView().getItemAtPosition(0))
                        && "刪除".equals(options.getListView().getItemAtPosition(1)), "card menu");
                options.dismiss();
            });
            ScrollView beforeSelection = onMain(() -> (ScrollView) find(root(activity), v -> v instanceof ScrollView));
            longPress(onMain(() -> center(body(activity, "排序項目 0"))));
            check(onMain(() -> beforeSelection == find(root(activity), v -> v instanceof ScrollView)),
                    "selection retains scroll container");
            onMain(() -> body(activity, "排序項目 2").performClick());
            check(onMain(() -> named(root(activity), "已選 2 張") != null), "selection count");
            onMain(() -> action(activity, "串聯選取卡片").performClick());
            runOnMainSync(() -> {
                AlertDialog dialog = dialog(activity);
                EditText input = (EditText) find(dialog.getWindow().getDecorView(), v -> v instanceof EditText);
                input.setText("驗收串聯");
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            });
            await(() -> storedOrder(vault, draft.id(), blocks.get(0), blocks.get(2))
                    && onMain(() -> activity.canAct()
                    && action(activity, "串聯選項 驗收串聯") != null), "group created");
            onMain(() -> action(activity, "串聯選項 驗收串聯").performClick());
            runOnMainSync(() -> {
                ListView settings = dialog(activity).getListView();
                settings.performItemClick(settings.getChildAt(1), 1, 1);
            });
            runOnMainSync(() -> {
                View palette = dialog(activity).getWindow().getDecorView();
                check(button(palette, "自訂顏色") != null, "advanced color sliders expandable");
                button(palette, "玫瑰").performClick();
                check(button(palette, "✓ 玫瑰") != null, "new preset selected");
                button(palette, "套用").performClick();
            });
            await(() -> onMain(activity::canAct) && storedColor(vault, draft.id()) == 4, "preset persisted");
            onMain(() -> action(activity, "串聯選項 驗收串聯").performClick());
            runOnMainSync(() -> {
                ListView settings = dialog(activity).getListView();
                settings.performItemClick(settings.getChildAt(1), 1, 1);
            });
            runOnMainSync(() -> {
                View palette = dialog(activity).getWindow().getDecorView();
                button(palette, "自訂顏色").performClick();
                View hue = find(palette, v -> "色相".equals(v.getContentDescription()));
                Bundle progress = new Bundle();
                progress.putFloat(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 179);
                check(hue.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo
                        .AccessibilityAction.ACTION_SET_PROGRESS.getId(), progress), "custom hue slider");
                button(palette, "套用").performClick();
            });
            await(() -> onMain(activity::canAct) && storedColor(vault, draft.id()) < 0, "custom color persisted");
            onMain(() -> action(activity, "摺疊串聯 驗收串聯").performClick());
            await(() -> onMain(() -> activity.canAct() && named(root(activity), "排序項目 2") == null), "group folded");
            Point heading = onMain(() -> center(action(activity, "排序串聯 驗收串聯，拖曳可移動整組")));
            Point after = onMain(() -> lowerPart(card(activity, 1), heading.x()));
            long drag = startDrag(heading, after);
            dragEvent(drag, MotionEvent.ACTION_UP, after);
            await(() -> storedOrder(vault, draft.id(), blocks.get(1), blocks.get(0)) && onMain(activity::canAct),
                    "move whole group past outside card");
            onMain(() -> action(activity, "切換為精簡模式").performClick());
            await(() -> onMain(() -> activity.canAct() && named(root(activity), "排序項目 2") != null
                    && named(root(activity), "驗收串聯") == null
                    && action(activity, "串聯選項 驗收串聯") == null), "compact mode expands a folded group");
            onMain(() -> action(activity, "切換為詳細模式").performClick());
            await(() -> onMain(() -> action(activity, "展開串聯 驗收串聯") != null
                    && named(root(activity), "排序項目 2") == null), "detail restores the folded group");
            onMain(() -> action(activity, "展開串聯 驗收串聯").performClick());
            await(() -> onMain(() -> activity.canAct() && named(root(activity), "排序項目 2") != null),
                    "group is open for reorder");

            Point inner = onMain(() -> center(dragHandle(activity, 2)));
            Point before = onMain(() -> {
                View card = card(activity, 0);
                return new Point(inner.x(), center(card).y() - card.getHeight() / 4f);
            });
            drag = startDrag(inner, before);
            dragEvent(drag, MotionEvent.ACTION_UP, before);
            await(() -> storedOrder(vault, draft.id(), blocks.get(1), blocks.get(2)) && onMain(activity::canAct),
                    "member moves inside group");

            Point inside = onMain(() -> center(dragHandle(activity, 0)));
            Point outside = onMain(() -> lowerPart(card(activity, 1), inside.x()));
            drag = startDrag(inside, outside);
            dragEvent(drag, MotionEvent.ACTION_UP, outside);
            await(() -> onMain(() -> card(activity, 0).getAlpha() == 1f), "outside group drop finishes");
            check(storedOrder(vault, draft.id(), blocks.get(1), blocks.get(2)), "member cannot leave group");

            onMain(() -> body(activity, "排序項目 0").performLongClick());
            onMain(() -> body(activity, "排序項目 1").performClick());
            onMain(() -> action(activity, "刪除選取卡片").performClick());
            await(() -> onMain(() -> dialog(activity) != null), "Pinbao deletion confirmation");
            runOnMainSync(() -> dialog(activity).getButton(AlertDialog.BUTTON_POSITIVE).performClick());
            await(() -> storedOrder(vault, draft.id(), blocks.get(2), blocks.get(3)) && onMain(activity::canAct),
                    "batch delete removes only selected cards");
        } finally {
            if (ui != null) {
                MainActivity activity = ui;
                runOnMainSync(activity::finish);
            }
            vault.deleteDraft(vault.draft(draft.id()));
            vault.delete(source.id());
        }
    }

    private void contentEditing(Vault vault, String marker) throws Exception {
        String mixedLists = """
                # 標題一級

                - [ ] 待辦事項
                - [ ] 問
                - [ ] 開

                - 項目
                - 消滅
                - 影音

                ---
                - [ ] 待辦事項
                - [ ] 麥爾
                - [ ] 麥穗
                - [ ] 嗎四\s\s

                ===

                版面會壞掉\s\s
                444\s\s


                ---



                1. 項目
                2. 試試\s\s

                中文字幕
                """.trim();
        String original = "# " + marker + "\n\n> **粗體**\n\n- [x] 完成\n\n<script>文字</script>"
                + "\n\n" + mixedLists
                + "\n\n- [x] 母項  \n  續行\n  - [ ] 子項";
        int secondTask = original.lastIndexOf("[ ] 待辦事項");
        String checkedClip = original.substring(0, secondTask + 1) + "x" + original.substring(secondTask + 2);
        String rendered = MarkdownPreview.renderMarkup(original);
        check(rendered.contains("<h1>") && rendered.contains("<blockquote>")
                && rendered.contains("<strong>粗體</strong>") && rendered.contains("type=\"checkbox\"")
                && rendered.contains("&lt;script&gt;"), "CommonMark, task list, and escaped HTML");

        String url = "https://example.com/" + marker;
        Vault.Entry entry = vault.addText(original, url, TextFormat.MARKDOWN, false, "");
        Vault.Entry legacy = vault.addText("https://example.org/" + marker, false, "");
        JSONObject legacyData = legacy.toJson().put("content", legacy.url());
        legacyData.remove("url");
        legacyData.remove("format");
        Vault.Entry restored = Vault.Entry.fromJson(legacyData);
        check(restored.content().equals(legacy.url()) && restored.url().equals(legacy.url()),
                "legacy URL remains both content and primary URL");
        Vault.Entry linkOnly = Vault.Entry.fromJson(legacy.toJson().put("content", ""));
        check(linkOnly.content().equals(legacy.url()), "primary URL fills a previously empty body");
        check(TextFormat.LEGACY.markdown(original) && !TextFormat.LEGACY.markdown("2 * 3"), "legacy format fallback");
        check(MarkdownPreview.renderMarkup(Article.textMarkdown("**文字**\n下一行", TextFormat.PLAIN))
                .contains("**文字**<br"), "literal punctuation and newlines");
        android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(900, 1200,
                android.graphics.Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(Color.BLUE);
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bytes);
        bitmap.recycle();
        Vault.Entry image = vault.addAttachment("image/png", marker + ".png", bytes.toByteArray(), false, "");
        Draft draft = vault.createDraft("Markdown preview " + marker);
        MainActivity activity = null;
        try {
            activity = (MainActivity) startActivitySync(new Intent(getTargetContext(), MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            MainActivity screen = activity;
            await(() -> onMain(() -> screen.canAct() && named(root(screen), original) != null), "clip actions");
            check(onMain(() -> clipAction(screen, original, "開啟").isEnabled()
                    && !button(root(screen).findViewWithTag(image.id()), "開啟").isEnabled()
                    && clipAction(screen, original, "編輯") == null), "consistent card controls");
            onMain(() -> clipAction(screen, original, "置頂").performClick());
            await(() -> onMain(() -> screen.canAct() && clipAction(screen, original, "置頂").isSelected()),
                    "pin highlights");
            check(vault.entry(entry.id()).pinned(), "pin persisted");
            check(onMain(() -> action(screen, "新增文字") != null
                    && button(root(screen), "PDF") == null && button(root(screen), "收藏") == null
                    && button(root(screen), "待讀") == null), "only current filters and actions are visible");
            onMain(() -> button(root(screen).findViewWithTag(image.id()), "更多").performClick());
            onMain(() -> choose(dialog(screen).getListView(), "編輯網址"));
            String imageUrl = "https://example.net/image/" + marker;
            runOnMainSync(() -> {
                editInput(screen).setText(imageUrl);
                dialog(screen).getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            });
            await(() -> onMain(() -> screen.canAct() && dialog(screen) == null
                    && button(root(screen).findViewWithTag(image.id()), "開啟").isEnabled()), "image has primary URL");
            check(vault.entry(image.id()).url().equals(imageUrl), "image URL persisted");
            inspectClipImage(screen, image);

            onMain(() -> named(root(screen), original).performClick());
            await(() -> onMain(() -> dialogRoot(screen).getHeight() >= root(screen).getHeight() * 0.85),
                    "fullscreen text reader");
            await(() -> onMain(() -> {
                MarkdownPreview preview = (MarkdownPreview) find(dialogRoot(screen), v -> v instanceof MarkdownPreview);
                return preview != null && preview.getHeight() > 100;
            }), "Markdown occupies reader body");
            MarkdownPreview clip = onMain(() ->
                    (MarkdownPreview) find(dialogRoot(screen), v -> v instanceof MarkdownPreview));
            inspectClipPreview(clip, "粗體");
            check(onMain(() -> hasOnlyPreviewSave(dialog(screen))), "clean preview has only Save");
            check(onMain(() -> isEditorModeButton(screen, "編輯")), "preview has a distinct edit icon");
            String duplicate = taskCheckbox("待辦事項", 1);
            togglePreviewCheckbox(clip, duplicate, true);
            check(previewHas(clip, "!(" + taskCheckbox("待辦事項", 0) + ").checked"),
                    "first duplicate remains unchecked");
            check(vault.entry(entry.id()).content().equals(original), "clip changes wait for the editor save");
            onMain(() -> described(dialogRoot(screen), "編輯").performClick());
            check(onMain(() -> checkedClip.contentEquals(editInput(screen).getText())),
                    "only the second task marker changed in the editor");
            check(onMain(() -> isEditorModeButton(screen, "預覽")), "editor has a distinct preview icon");
            check(onMain(() -> find(dialogRoot(screen), v -> v instanceof EditText) == editInput(screen)
                    && named(dialogRoot(screen), "Markdown 格式") == null
                    && find(dialogRoot(screen), v -> v instanceof EditText t
                    && t.getHint() != null && t.getHint().toString().contains("主要網址")) == null),
                    "content editor has no mode checkbox or URL field");
            await(() -> onMain(() -> editInput(screen) != null && editInput(screen).getHeight() > 150),
                    "reader to full-height editor");
            runOnMainSync(() -> {
                editInput(screen).append("\n\n新增段落");
                dialog(screen).getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
                check(dialogField(screen, "overlay") != null, "dirty cancel asks before discarding");
                dialogField(screen, "overlay").getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
                check(editInput(screen).getText().toString().endsWith("新增段落"), "continue keeps the edit");
                AlertDialog session = dialog(screen);
                described(dialogRoot(screen), "預覽").performClick();
                check(dialog(screen) == session && hasOnlyPreviewSave(session),
                        "preview with edits also has only Save");
                described(dialogRoot(screen), "編輯").performClick();
                check(editInput(screen).getText().toString().endsWith("新增段落"), "tab retains input");
            });
            sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
            await(() -> onMain(() -> screen.canAct() && dialog(screen) == null), "editor saved");
            String edited = checkedClip + "\n\n新增段落";
            onMain(() -> action(screen, "新增文字").performClick());
            onMain(() -> choose(dialog(screen).getListView(), "Markdown"));
            runOnMainSync(() -> {
                View editorRoot = dialogRoot(screen);
                check(named(editorRoot, "標為私密") == null, "new editor omits private option");
                check(described(editorRoot, "標題") != null && described(editorRoot, "預覽") != null,
                        "Markdown toolbar uses accessible icons");
                EditText field = editInput(screen);
                field.setText("  7. 第一項");
                field.append("\n");
                check(field.getText().toString().equals("  7. 第一項\n  8. "), "Enter continues ordered list");
                field.append("\n");
                check(field.getText().toString().equals("  7. 第一項\n"), "Enter exits empty list item");
                field.setText("- [x] 完成");
                field.append("\n");
                check(field.getText().toString().endsWith("\n- [ ] "), "task continuation resets the check");
                dialog(screen).getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
                check(dialogField(screen, "overlay") != null, "new text also asks before discarding");
                dialogField(screen, "overlay").getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            });
            check(vault.list().stream().noneMatch(item -> item.content().equals("- [x] 完成\n- [ ] ")),
                    "cancel does not create a new card");
            check(vault.entry(entry.id()).content().equals(edited) && vault.entry(entry.id()).url().equals(url),
                    "exact source stored with independent URL");
            onMain(() -> clipAction(screen, edited, "複製").performClick());
            check(onMain(() -> {
                var manager = screen.getSystemService(android.content.ClipboardManager.class);
                var clipData = manager.getPrimaryClip();
                return edited.contentEquals(clipData.getItemAt(0).getText()) && !isSensitiveClipboard(clipData);
            }), "copies only text and keeps it public");
            await(() -> onMain(screen::hasWindowFocus), "clip screen focused after editing");
            onMain(() -> action(screen, "儲存目前剪貼簿").performClick());
            await(() -> onMain(() -> dialog(screen) != null), "recapture prompt");
            check(onMain(() -> {
                var mask = (android.widget.CheckBox) named(dialogRoot(screen), "標為私密");
                return mask.isEnabled() && !mask.isChecked();
            }), "copied public text can be captured as public");
            onMain(() -> dialog(screen).getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
            View search = onMain(() -> find(root(screen), v -> v instanceof EditText));
            runOnMainSync(() -> {
                ScrollView list = (ScrollView) find(root(screen), v -> v instanceof ScrollView);
                check(search != null && find(list, v -> v == search) == null, "search stays above list");
            });
            onMain(() -> described((View) named(root(screen), edited).getParent(), "加入拼報").performClick());
            await(() -> onMain(() -> dialog(screen) != null && dialog(screen).getListView() != null), "Pinbao picker");
            onMain(() -> choose(dialog(screen).getListView(), draft.title()));
            await(() -> onMain(() -> screen.canAct() && dialog(screen) == null), "added from clip list");
            check(onMain(() -> action(screen, "新增文字") != null && action(screen, "預覽全文") == null),
                    "adding to Pinbao leaves clip list active");
            check(vault.draft(draft.id()).blocks().size() == 1, "clip added from its toolbar");
            Draft withClips = vault.addDraftClips(draft.id(), List.of(image.id(), legacy.id()), false);
            ArrayList<Draft.Block> blocks = new ArrayList<>(withClips.blocks());
            blocks.add(Draft.Block.text(Draft.Block.Kind.CHECKLIST.mime, "- [ ] 拼報獨立待辦"));
            Draft inserted = vault.updateDraft(withClips, withClips.withContent(withClips.title(), blocks));
            check(inserted.blocks().get(0).content().equals(edited)
                    && inserted.blocks().get(2).content().equals(legacy.url()), "Pinbao copies only actual content");
            JSONObject priorBlock = inserted.blocks().get(0).toJson().put("url", url);
            check(Draft.Block.fromJson(priorBlock, false).content().equals(edited)
                    && !Draft.Block.fromJson(priorBlock, false).toJson().has("url"), "legacy metadata stays out of Pinbao");
            priorBlock.put("content", "");
            check(Draft.Block.fromJson(priorBlock, false).content().equals(url), "legacy link-only block keeps text");

            String revisedUrl = "https://example.net/" + marker;
            vault.updateUrl(entry.id(), revisedUrl);
            vault.updateUrl(image.id(), "");
            check(vault.entry(image.id()).url().isEmpty() && vault.entry(image.id()).content().equals(image.content()),
                    "clearing image URL preserves image");
            check(vault.draftSourceDifferences(inserted).isEmpty(), "URL-only edits do not change Pinbao");
            String markdown = Article.exportMarkdown(inserted);
            check(markdown.contains(edited) && markdown.contains("<" + legacy.url() + ">")
                    && !markdown.contains(url) && !markdown.contains(revisedUrl) && !markdown.contains(imageUrl),
                    "output contains body links only");
            vault.updateText(legacy.id(), "  ", TextFormat.MARKDOWN);
            check(vault.entry(legacy.id()).content().equals(legacy.url()), "blank body falls back to primary URL");

            String prose = "https://example.com\n\n`https://example.org`\n\n```\nhttps://example.net\n```";
            check(Article.linkProse(prose).equals("<https://example.com>" + prose.substring("https://example.com".length())),
                    "Markdown export wraps only bare prose URLs");
            String links = MarkdownPreview.renderMarkup(prose);
            check(links.contains("href=\"https://example.com\">") && !links.contains("href=\"https://example.org")
                    && !links.contains("href=\"https://example.net"), "only prose URLs are clickable");
            onMain(() -> action(screen, "拼報").performClick());
            await(() -> onMain(() -> screen.canAct() && named(root(screen), draft.title()) != null), "Pinbao shelf");
            onMain(() -> button((View) named(root(screen), draft.title()).getParent(), "開啟").performClick());
            await(() -> onMain(() -> screen.canAct() && action(screen, "預覽全文") != null), "Pinbao ready");
            onMain(() -> action(screen, "預覽全文").performClick());
            await(() -> onMain(() -> dialog(screen) != null
                    && find(dialogRoot(screen), v -> v instanceof MarkdownPreview) != null), "Pinbao Markdown preview");
            MarkdownPreview web = onMain(() -> (MarkdownPreview) find(dialogRoot(screen), v -> v instanceof MarkdownPreview));
            inspectPreview(web, legacy.url());
            togglePreviewCheckbox(web, duplicate, false);
            togglePreviewCheckbox(web, taskCheckbox("子項", 0), true);
            togglePreviewCheckbox(web, taskCheckbox("拼報獨立待辦", 0), true);
            String revisedBlock = original.replace("- [ ] 子項", "- [x] 子項") + "\n\n新增段落";
            Draft stored = vault.draft(draft.id());
            check(stored.blocks().get(0).content().equals(revisedBlock)
                    && stored.blocks().get(3).content().equals("- [x] 拼報獨立待辦")
                    && vault.entry(entry.id()).content().equals(edited), "Pinbao toggles only its own content");
            String checkedArticle = Article.exportMarkdown(stored);
            check(checkedArticle.contains(revisedBlock) && checkedArticle.contains("- [x] 拼報獨立待辦"),
                    "Markdown output includes saved task states");
            java.io.ByteArrayOutputStream exported = new java.io.ByteArrayOutputStream();
            Article.writeZip(vault, stored, exported);
            try (var zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(exported.toByteArray()))) {
                check(zip.getNextEntry().getName().equals("article.md"), "article Markdown is first in ZIP");
                java.io.ByteArrayOutputStream markdownFile = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                for (int count; (count = zip.read(buffer)) != -1;) markdownFile.write(buffer, 0, count);
                check(new String(markdownFile.toByteArray(), StandardCharsets.UTF_8).equals(checkedArticle),
                        "ZIP includes the saved task states");
            }
            onMain(() -> dialog(screen).getButton(AlertDialog.BUTTON_POSITIVE).performClick());
            onMain(() -> action(screen, "預覽全文").performClick());
            await(() -> onMain(() -> dialog(screen) != null
                    && find(dialogRoot(screen), v -> v instanceof MarkdownPreview) != null), "reopen Pinbao preview");
            MarkdownPreview reopened = onMain(() ->
                    (MarkdownPreview) find(dialogRoot(screen), v -> v instanceof MarkdownPreview));
            await(() -> previewHas(reopened, "(" + taskCheckbox("拼報獨立待辦", 0) + ").checked"),
                    "reopened Pinbao retains checked tasks");
            onMain(() -> dialog(screen).getButton(AlertDialog.BUTTON_POSITIVE).performClick());
            onMain(() -> action(screen, "複製全文").performClick());
            await(() -> onMain(() -> {
                var clipData = screen.getSystemService(android.content.ClipboardManager.class).getPrimaryClip();
                return screen.canAct() && clipData != null && checkedArticle.contentEquals(clipData.getItemAt(0).getText())
                        && !isSensitiveClipboard(clipData);
            }), "public Pinbao copy keeps body links and public clipboard status");
            onMain(() -> action(screen, "剪輯").performClick());
            await(() -> onMain(() -> screen.canAct() && screen.hasWindowFocus()), "return to clips");
            verifyPrivateCopy(vault, screen, marker);
        } finally {
            if (activity != null) {
                MainActivity screen = activity;
                runOnMainSync(screen::finish);
            }
            vault.deleteDraft(vault.draft(draft.id()));
            vault.delete(entry.id());
            vault.delete(image.id());
            vault.delete(legacy.id());
        }
    }

    private void inspectClipImage(MainActivity screen, Vault.Entry image) {
        onMain(() -> {
            View thumbnail = described(root(screen).findViewWithTag(image.id()), "剪輯圖片縮圖");
            return thumbnail.requestRectangleOnScreen(new android.graphics.Rect(
                    0, 0, thumbnail.getWidth(), thumbnail.getHeight()), true);
        });
        await(() -> onMain(() -> {
            View thumbnail = described(root(screen).findViewWithTag(image.id()), "剪輯圖片縮圖");
            return thumbnail instanceof android.widget.ImageView view && view.getDrawable() != null;
        }), "public clip decodes an inline thumbnail");
        onMain(() -> described(root(screen).findViewWithTag(image.id()), "剪輯圖片縮圖").performClick());
        await(() -> onMain(() -> dialog(screen) != null
                && find(dialogRoot(screen), view -> view instanceof ZoomImage) != null), "fullscreen image");
        await(() -> onMain(() -> {
            View photo = find(dialogRoot(screen), view -> view instanceof ZoomImage);
            return photo.getHeight() >= root(screen).getHeight() * 0.65;
        }), "image fills viewer body");
        ZoomImage photo = onMain(() -> (ZoomImage) find(dialogRoot(screen), view -> view instanceof ZoomImage));
        float base = onMain(() -> scale(photo));
        runOnMainSync(() -> {
            long now = SystemClock.uptimeMillis();
            for (int tap = 0; tap < 2; tap++) {
                tap(photo, now + tap * 90, MotionEvent.ACTION_DOWN);
                tap(photo, now + tap * 90 + 40, MotionEvent.ACTION_UP);
            }
        });
        check(onMain(() -> scale(photo) > base), "double tap zooms");
        onMain(() -> dialog(screen).getButton(AlertDialog.BUTTON_NEUTRAL).performClick());
        check(onMain(() -> scale(photo) == base), "reset zoom");
        onMain(() -> dialog(screen).getButton(AlertDialog.BUTTON_POSITIVE).performClick());
        await(() -> onMain(screen::hasWindowFocus), "image viewer returns focus to the clip list");
    }

    private void inspectClipPreview(MarkdownPreview web, String expected) {
        await(() -> previewHas(web,
                "(document.querySelector('blockquote strong') || {}).textContent === '" + expected + "'"
                        + " && " + mixedListsAreAligned()),
                "clip preview renders formatted text and aligns the mixed lists");
    }

    private static String mixedListsAreAligned() {
        return """
                (function () {
                    var tasks = document.querySelectorAll('li.vault-task');
                    var task = Array.from(tasks).find(i => i.textContent.trim() === '待辦事項');
                    var sibling = task && task.nextElementSibling;
                    var plain = task && Array.from(task.parentElement.children)
                        .find(i => i.textContent.trim() === '項目');
                    var firstLine = task && task.querySelector('p');
                    var box = firstLine && firstLine.querySelector('input[type=checkbox]');
                    var parent = Array.from(tasks).find(i => i.textContent.includes('母項'));
                    var child = parent && parent.querySelector('li.vault-task');
                    if (!box || !plain || !sibling || !child) return false;
                    function textBounds(node) {
                        var range = document.createRange();
                        range.setStart(node, node.textContent.search(/\\S/));
                        range.setEnd(node, node.textContent.length);
                        return range.getBoundingClientRect();
                    }
                    var text = textBounds(firstLine.lastChild);
                    var check = box.getBoundingClientRect();
                    var plainText = textBounds(plain.querySelector('p').firstChild);
                    var continuation = parent.querySelector('br');
                    var parentText = continuation && textBounds(continuation.previousSibling);
                    var nextLine = continuation && textBounds(continuation.nextSibling);
                    var ordered = Array.from(document.querySelectorAll('ol')).find(
                        i => Array.from(i.children).map(c => c.textContent.trim()).join('|') === '項目|試試');
                    return Math.max(text.top, check.top) < Math.min(text.bottom, check.bottom)
                        && check.right <= text.left && Math.abs(text.left - plainText.left) < 1
                        && sibling.offsetTop - task.offsetTop - task.offsetHeight <= 5
                        && getComputedStyle(task).listStyleType === 'none'
                        && getComputedStyle(plain).listStyleType === 'disc' && !!ordered
                        && document.querySelectorAll('hr').length >= 2
                        && Array.from(document.querySelectorAll('p')).some(
                            p => p.textContent.includes('版面會壞掉') && p.querySelector('br'))
                        && parent.querySelector('input:checked')
                        && nextLine && Math.abs(parentText.left - nextLine.left) < 1
                        && child.getBoundingClientRect().left > parent.getBoundingClientRect().left;
                })()
                """;
    }

    private boolean isEditorModeButton(MainActivity activity, String label) {
        View view = described(dialogRoot(activity), label);
        return view instanceof android.widget.ImageButton icon
                && icon.getWidth() >= activity.dp(48) && icon.getHeight() >= activity.dp(48)
                && icon.getBackground() instanceof android.graphics.drawable.InsetDrawable
                && icon.getImageTintList().getDefaultColor() == activity.getColor(R.color.vault_on_accent);
    }

    private static boolean hasOnlyPreviewSave(AlertDialog dialog) {
        return "存檔".contentEquals(dialog.getButton(AlertDialog.BUTTON_POSITIVE).getText())
                && dialog.getButton(AlertDialog.BUTTON_NEGATIVE).getVisibility() == View.GONE;
    }

    private boolean previewHas(android.webkit.WebView web, String condition) {
        AtomicReference<String> result = new AtomicReference<>();
        runOnMainSync(() -> web.evaluateJavascript("Boolean(" + condition + ")", result::set));
        long deadline = SystemClock.uptimeMillis() + 1000;
        while (result.get() == null && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(25);
        return "true".equals(result.get());
    }

    private static String taskCheckbox(String label, int index) {
        return "Array.from(document.querySelectorAll('li.vault-task'))"
                + ".filter(item => item.textContent.trim() === '" + label + "')[" + index
                + "].querySelector('input')";
    }

    private void togglePreviewCheckbox(MarkdownPreview web, String selector, boolean checked) throws Exception {
        await(() -> previewHas(web, "(" + selector + ").hasAttribute('data-task')"), "task is interactive");
        Point box = webPoint(web, selector);
        long onset = SystemClock.uptimeMillis();
        dragEvent(onset, MotionEvent.ACTION_DOWN, box);
        SystemClock.sleep(60);
        dragEvent(onset, MotionEvent.ACTION_UP, box);
        await(() -> previewHas(web, "pending === null && (" + selector + ").checked === " + checked),
                "task click changes and acknowledges the check state");
    }

    private Point webPoint(MarkdownPreview web, String element) throws Exception {
        java.util.concurrent.atomic.AtomicBoolean painted = new java.util.concurrent.atomic.AtomicBoolean();
        runOnMainSync(() -> web.evaluateJavascript("(" + element + ").scrollIntoView({block:'center'})",
                ignored -> web.postVisualStateCallback(1L, new android.webkit.WebView.VisualStateCallback() {
                    @Override public void onComplete(long requestId) { painted.set(true); }
                })));
        await(painted::get, "preview scroll painted");
        AtomicReference<String> coordinates = new AtomicReference<>();
        runOnMainSync(() -> web.evaluateJavascript(
                "(function(){var r=(" + element + ").getClientRects()[0];"
                        + "return [(r.left+r.right)/2,(r.top+r.bottom)/2]})()", coordinates::set));
        await(() -> coordinates.get() != null, "element coordinates");
        JSONArray rect = new JSONArray(coordinates.get());
        int[] location = onMain(() -> {
            int[] xy = new int[2];
            web.getLocationOnScreen(xy);
            return xy;
        });
        float density = web.getResources().getDisplayMetrics().density;
        return new Point(location[0] + density * (float) rect.getDouble(0),
                location[1] + density * (float) rect.getDouble(1));
    }

    private void inspectPreview(MarkdownPreview web, String expectedUrl) throws Exception {
        await(() -> previewHas(web,
                "Array.from(document.images).some(i => i.naturalWidth > 0 && i.src.startsWith('data:image/webp;'))"
                        + " && document.querySelector('blockquote')"
                        + " && Array.from(document.links).some(a => a.href === '" + expectedUrl + "')"
                        + " && " + mixedListsAreAligned()),
                "preview shows local picture, formatted quote, and updated clickable link");
        Point link = webPoint(web, "Array.from(document.links).find(a=>a.href==='" + expectedUrl + "')");
        AtomicReference<String> launched = new AtomicReference<>();
        ActivityMonitor browser = new ActivityMonitor() {
            @Override public ActivityResult onStartActivity(Intent intent) {
                if (!Intent.ACTION_VIEW.equals(intent.getAction())) return null;
                launched.set(intent.getDataString());
                return new ActivityResult(Activity.RESULT_OK, null);
            }
        };
        addMonitor(browser);
        try {
            long onset = SystemClock.uptimeMillis();
            dragEvent(onset, MotionEvent.ACTION_DOWN, link);
            dragEvent(onset, MotionEvent.ACTION_UP, link);
            await(() -> expectedUrl.equals(launched.get()), "click hands URL to Android");
        } finally {
            removeMonitor(browser);
        }
    }

    private void verifyPrivateCopy(Vault vault, MainActivity screen, String marker) throws Exception {
        String value = "私密副本 " + marker;
        Vault.Entry original = vault.addText(value, false, "");
        try {
            onMain(() -> {
                screen.openClips();
                return null;
            });
            await(() -> onMain(() -> screen.canAct() && named(root(screen), value) != null), "new card visible");
            onMain(() -> clipAction(screen, value, "更多").performClick());
            onMain(() -> choose(dialog(screen).getListView(), "標題與標籤"));
            runOnMainSync(() -> {
                editInput(screen).setText("可辨認的自訂標題");
                dialog(screen).getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            });
            await(() -> onMain(() -> screen.canAct() && named(root(screen), "可辨認的自訂標題") != null),
                    "public title is visible");
            onMain(() -> described((View) named(root(screen), value).getParent(), "設為私密").performClick());
            runOnMainSync(() -> {
                check("可辨認的自訂標題".contentEquals(editInput(screen).getText()), "protect dialog carries title");
                editInput(screen).setText("");
                dialog(screen).getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            });
            await(() -> onMain(() -> screen.canAct() && named(root(screen), "****") != null
                    && named(root(screen), value) == null), "private title masked and body hidden");
            check(vault.entry(original.id()).sensitive() && vault.entry(original.id()).title().isEmpty(),
                    "protecting can clear exposed title");
            await(() -> onMain(screen::hasWindowFocus), "private clip screen focused");
            runOnMainSync(() -> screen.copyArticle("私密拼報", new Article.Copied(value, java.util.Collections.emptyMap()), true));
            android.content.ClipboardManager manager = screen.getSystemService(android.content.ClipboardManager.class);
            check(onMain(() -> isSensitiveClipboard(manager.getPrimaryClip())), "system clip stays sensitive");
            onMain(() -> action(screen, "儲存目前剪貼簿").performClick());
            await(() -> onMain(() -> dialog(screen) != null), "verified recapture prompt");
            runOnMainSync(() -> {
                var mask = (android.widget.CheckBox) named(dialogRoot(screen), "標為私密");
                check(mask.isEnabled() && mask.isChecked(), "verified copy defaults to private and can opt out");
                mask.setChecked(false);
                dialog(screen).getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            });
            await(() -> onMain(() -> screen.canAct() && dialog(screen) == null), "general copy saved");
            check(vault.entry(original.id()).sensitive() && vault.list().stream()
                    .anyMatch(e -> !e.sensitive() && e.content().equals(value)), "separate general copy");

            SystemClock.sleep(25);
            runOnMainSync(() -> manager.setPrimaryClip(manager.getPrimaryClip()));
            onMain(() -> action(screen, "儲存目前剪貼簿").performClick());
            await(() -> onMain(() -> dialog(screen) != null), "replacement recapture prompt");
            check(onMain(() -> {
                var mask = (android.widget.CheckBox) named(dialogRoot(screen), "標為私密");
                return mask.isChecked() && !mask.isEnabled();
            }), "a new clipboard write cannot reuse an earlier verified receipt");
            onMain(() -> dialog(screen).getButton(AlertDialog.BUTTON_NEGATIVE).performClick());
        } finally {
            for (Vault.Entry entry : vault.list()) {
                if (entry.content().equals(value)) vault.delete(entry.id());
            }
        }
    }

    private static View described(View root, String label) {
        return find(root, v -> label.contentEquals(v.getContentDescription() == null ? "" : v.getContentDescription()));
    }

    private static boolean isSensitiveClipboard(android.content.ClipData clip) {
        var extras = clip.getDescription().getExtras();
        return extras != null && extras.getBoolean("android.content.extra.IS_SENSITIVE");
    }

    private static boolean choose(ListView list, String label) {
        for (int index = 0; index < list.getCount(); index++) {
            if (label.equals(list.getItemAtPosition(index))) {
                return list.performItemClick(null, index, list.getItemIdAtPosition(index));
            }
        }
        throw new AssertionError("Missing menu option " + label);
    }

    private static View clipAction(MainActivity activity, String content, String label) {
        return button((View) named(root(activity), content).getParent(), label);
    }

    private static View dialogRoot(MainActivity activity) {
        return dialog(activity).getWindow().getDecorView();
    }

    private static EditText editInput(MainActivity activity) {
        return (EditText) find(dialogRoot(activity), view -> view instanceof EditText);
    }

    private static float scale(ZoomImage image) {
        float[] values = new float[9];
        image.getImageMatrix().getValues(values);
        return values[android.graphics.Matrix.MSCALE_X];
    }

    private static void tap(View view, long time, int action) {
        MotionEvent event = MotionEvent.obtain(time, time, action, view.getWidth() / 2f, view.getHeight() / 2f, 0);
        view.onTouchEvent(event);
        event.recycle();
    }

    private static int storedColor(Vault vault, String id) {
        try {
            return vault.draft(id).groups().get(0).color();
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }

    private static AlertDialog dialog(MainActivity activity) {
        return dialogField(activity, "dialog");
    }

    private static AlertDialog dialogField(MainActivity activity, String name) {
        try {
            java.lang.reflect.Field field = MainActivity.class.getDeclaredField(name);
            field.setAccessible(true);
            return (AlertDialog) field.get(activity);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static Point lowerPart(View card, float x) {
        return new Point(x, center(card).y() + card.getHeight() / 4f);
    }

    private static View cardAction(Activity activity, String content, String description) {
        return find((View) body(activity, content).getParent(),
                view -> description.equals(view.getContentDescription()));
    }

    private static View action(Activity activity, String description) {
        return find(root(activity), view -> view.getContentDescription() != null
                && description.contentEquals(view.getContentDescription()));
    }

    private void reorder(Vault vault, String marker) throws Exception {
        String title = "排序測試 " + marker.substring(0, 8);
        Draft draft = vault.createDraft(title);
        MainActivity ui = null;
        try {
            ArrayList<Draft.Block> blocks = new ArrayList<>();
            for (int index = 0; index < 20; index++) {
                blocks.add(Draft.Block.text(Draft.Block.PARAGRAPH, "排序項目 " + index));
            }
            vault.updateDraft(draft, draft.withContent(title, blocks));
            ui = (MainActivity) startActivitySync(new Intent(getTargetContext(), MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            MainActivity activity = ui;
            await(() -> onMain(() -> activity.canAct() && button(root(activity), "拼報") != null), "home");
            onMain(() -> button(root(activity), "拼報").performClick());
            await(() -> onMain(() -> activity.canAct() && named(root(activity), title) != null), "shelf");
            onMain(() -> button((View) named(root(activity), title).getParent(), "開啟").performClick());
            await(() -> onMain(() -> activity.canAct() && named(root(activity), "排序項目 1") != null), "editor");
            Point quickStart = onMain(() -> center(dragHandle(activity, 1)));
            long swipe = SystemClock.uptimeMillis();
            dragEvent(swipe, MotionEvent.ACTION_DOWN, quickStart);
            Point swipeEnd = new Point(quickStart.x(), quickStart.y() - 100);
            for (int step = 1; step <= 5; step++) {
                dragEvent(swipe, MotionEvent.ACTION_MOVE, new Point(quickStart.x(), quickStart.y() - 20 * step));
                SystemClock.sleep(28);
            }
            SystemClock.sleep(150);
            dragEvent(swipe, MotionEvent.ACTION_UP, swipeEnd);
            ScrollView editorScroll = onMain(() -> (ScrollView) find(root(activity), v -> v instanceof ScrollView));
            check(onMain(editorScroll::getScrollY) > 0, "quick swipe on header scrolls");
            check(storedOrder(vault, draft.id(), blocks.get(0), blocks.get(1)), "quick swipe does not reorder");
            runOnMainSync(() -> editorScroll.scrollTo(0, 0));
            Point press = onMain(() -> center(dragHandle(activity, 0)));
            long hold = SystemClock.uptimeMillis();
            dragEvent(hold, MotionEvent.ACTION_DOWN, press);
            await(() -> onMain(() -> ((Button) dragHandle(activity, 0)).getCurrentTextColor() == Color.WHITE),
                    "white ready cue");
            dragEvent(hold, MotionEvent.ACTION_UP, press);
            await(() -> onMain(() -> ((Button) dragHandle(activity, 0)).getCurrentTextColor() != Color.WHITE),
                    "cue clears when released");
            Point handle = onMain(() -> center(dragHandle(activity, 0)));
            Point afterSecond = onMain(() -> {
                View second = card(activity, 1);
                Point center = center(second);
                return new Point(handle.x(), center.y() + second.getHeight() / 4f);
            });
            long drag = startDrag(handle, afterSecond);
            dragEvent(drag, MotionEvent.ACTION_UP, afterSecond);
            await(() -> storedOrder(vault, draft.id(), blocks.get(1), blocks.get(0)) && onMain(activity::canAct),
                    "insert after second card");

            Point cancelHandle = onMain(() -> center(dragHandle(activity, 1)));
            Point outside = onMain(() -> new Point(cancelHandle.x(), center(named(root(activity), title)).y()));
            drag = startDrag(cancelHandle, outside);
            dragEvent(drag, MotionEvent.ACTION_UP, outside);
            await(() -> onMain(() -> card(activity, 1).getAlpha() == 1f), "outside drop restores opacity");
            check(storedOrder(vault, draft.id(), blocks.get(1), blocks.get(0)), "outside drop retains order");

            Point edgeHandle = onMain(() -> center(dragHandle(activity, 1)));
            ScrollView scroll = onMain(() -> (ScrollView) find(root(activity), v -> v instanceof ScrollView));
            Point edge = onMain(() -> new Point(edgeHandle.x(), center(scroll).y() + scroll.getHeight() / 2f - 10));
            drag = startDrag(edgeHandle, edge);
            await(() -> onMain(scroll::getScrollY) > 150, "edge scrolling");
            Point visibleDestination = onMain(() -> {
                float scrollMiddle = center(scroll).y();
                for (int index = 3; index < blocks.size(); index++) {
                    Point slot = center(card(activity, index));
                    if (Math.abs(slot.y() - scrollMiddle) < scroll.getHeight() / 3f) {
                        return new Point(edgeHandle.x(), slot.y());
                    }
                }
                throw new AssertionError("no later card in view");
            });
            dragEvent(drag, MotionEvent.ACTION_MOVE, visibleDestination);
            dragEvent(drag, MotionEvent.ACTION_UP, visibleDestination);
            await(() -> storedOrder(vault, draft.id(), blocks.get(0), blocks.get(2)) && onMain(activity::canAct),
                    "drop after scrolling");
        } finally {
            if (ui != null) {
                MainActivity activity = ui;
                runOnMainSync(activity::finish);
            }
            vault.deleteDraft(vault.draft(draft.id()));
        }
    }

    private long startDrag(Point start, Point end) {
        long down = SystemClock.uptimeMillis();
        dragEvent(down, MotionEvent.ACTION_DOWN, start);
        SystemClock.sleep(ViewConfiguration.getLongPressTimeout() + 140);
        for (int index = 1; index <= 8; index++) {
            float fraction = index / 8f;
            dragEvent(down, MotionEvent.ACTION_MOVE, new Point(start.x() + (end.x() - start.x()) * fraction,
                    start.y() + (end.y() - start.y()) * fraction));
            SystemClock.sleep(26);
        }
        return down;
    }

    private void dragEvent(long started, int action, Point position) {
        MotionEvent event = MotionEvent.obtain(started, SystemClock.uptimeMillis(), action,
                position.x(), position.y(), 0);
        try {
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            check(getUiAutomation().injectInputEvent(event, true), "inject drag event");
        } finally {
            event.recycle();
        }
    }

    private static boolean storedOrder(Vault vault, String id, Draft.Block first, Draft.Block second) {
        try {
            List<Draft.Block> order = vault.draft(id).blocks();
            return first.equals(order.get(0)) && second.equals(order.get(1));
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }

    private static View root(Activity activity) {
        return activity.getWindow().getDecorView();
    }

    private static Point center(View view) {
        int[] location = new int[2];
        view.getLocationOnScreen(location);
        return new Point(location[0] + view.getWidth() / 2f, location[1] + view.getHeight() / 2f);
    }

    private static View card(Activity activity, int index) {
        return (View) body(activity, "排序項目 " + index).getParent();
    }

    private static View body(Activity activity, String content) {
        return (View) named(root(activity), content).getParent();
    }

    private static View dragHandle(Activity activity, int index) {
        return cardAction(activity, "排序項目 " + index, "排序卡片，一般段落，可拖曳或點按排序");
    }

    private static List<Point> toolbarPositions(Activity activity, String mode) {
        return List.of(center(action(activity, "插入剪輯")), center(action(activity, "新增區塊")),
                center(action(activity, mode)), center(action(activity, "預覽全文")),
                center(action(activity, "複製全文")), center(action(activity, "匯出 ZIP")));
    }

    private void longPress(Point point) {
        long down = SystemClock.uptimeMillis();
        dragEvent(down, MotionEvent.ACTION_DOWN, point);
        SystemClock.sleep(ViewConfiguration.getLongPressTimeout() + 140);
        dragEvent(down, MotionEvent.ACTION_UP, point);
    }

    private static boolean hasLabel(View view, String label) {
        return view instanceof TextView text && label.contentEquals(text.getText());
    }

    private static View named(View root, String label) {
        return find(root, child -> hasLabel(child, label));
    }

    private static View button(View root, String label) {
        return find(root, child -> child instanceof Button && hasLabel(child, label));
    }

    private static View find(View view, Predicate<View> match) {
        if (match.test(view)) return view;
        if (view instanceof ViewGroup group) {
            for (int index = 0; index < group.getChildCount(); index++) {
                View found = find(group.getChildAt(index), match);
                if (found != null) return found;
            }
        }
        return null;
    }

    private <T> T onMain(Supplier<T> operation) {
        AtomicReference<T> result = new AtomicReference<>();
        runOnMainSync(() -> result.set(operation.get()));
        return result.get();
    }

    private static void await(BooleanSupplier condition, String step) {
        long deadline = SystemClock.uptimeMillis() + 40_000;
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition.getAsBoolean()) return;
            SystemClock.sleep(150);
        }
        throw new AssertionError("Timed out: " + step);
    }

    private static void check(boolean condition, String step) {
        if (!condition) throw new AssertionError(step);
    }
}
