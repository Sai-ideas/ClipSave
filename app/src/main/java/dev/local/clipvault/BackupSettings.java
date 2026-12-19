package dev.local.clipvault;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.text.InputType;
import android.text.TextUtils;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;

final class BackupSettings {
    static final int BACKUP_REQUEST = 15;
    static final int RESTORE_REQUEST = 16;
    private static final int MIN_PASSWORD = 12;
    private static final int MAX_PASSWORD = 128;
    private final MainActivity activity;
    private final Vault vault;
    private Selection pending;
    private PortableBackup.Transfer active;

    private record Selection(Uri uri, boolean export) {}

    BackupSettings(MainActivity activity, Vault vault) {
        this.activity = activity;
        this.vault = vault;
    }

    void chooseExport() {
        activity.confirm("匯出加密備份", "備份包含剪輯、拼報、垃圾桶與附件。請保存備份密碼，換機時需要這組密碼。",
                "選擇位置", () -> openPicker(true));
    }

    void chooseRestore() {
        activity.run(() -> {
            vault.requireEmptyRestoreTarget();
            return null;
        }, ignored -> openPicker(false), null);
    }

    private void openPicker(boolean export) {
        Intent picker = new Intent(export ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(export ? "application/octet-stream" : "*/*");
        if (export) {
            String date = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());
            picker.putExtra(Intent.EXTRA_TITLE, "ClipSave-" + date + ".clipsave");
        }
        try {
            activity.startActivityForResult(picker, export ? BACKUP_REQUEST : RESTORE_REQUEST);
        } catch (RuntimeException error) {
            activity.toast("無法開啟檔案選擇器。");
        }
    }

    void result(boolean export, Uri uri) {
        if (uri == null || !"content".equals(uri.getScheme())) return;
        pending = new Selection(uri, export);
        resume();
    }

    void resume() {
        if (pending == null || !activity.canAct() || !activity.hasWindowFocus()) return;
        Selection selection = pending;
        pending = null;
        if (!selection.export()) {
            password(selection, false);
            return;
        }
        activity.run(vault::backupHasPrivateContent,
                needsVerification -> activity.authorize(needsVerification, "匯出私密內容的備份",
                        () -> password(selection, needsVerification)), null);
    }

    private void password(Selection selection, boolean verified) {
        boolean export = selection.export();
        EditText input = passwordField(export ? "備份密碼（至少 12 個字元）" : "備份密碼");
        EditText repeat = export ? passwordField("再次輸入備份密碼") : null;
        LinearLayout body = activity.column();
        body.setPadding(activity.dp(20), activity.dp(8), activity.dp(20), 0);
        body.addView(input);
        if (repeat != null) body.addView(repeat);
        AlertDialog shown = activity.show(new AlertDialog.Builder(activity)
                .setTitle(export ? "設定備份密碼" : "從備份還原").setView(body)
                .setNegativeButton("取消", null).setPositiveButton(export ? "匯出" : "還原", null),
                true, () -> {
                    input.getText().clear();
                    if (repeat != null) repeat.getText().clear();
                });
        shown.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (!activity.canAct()) return;
            var value = input.getText();
            if (TextUtils.getTrimmedLength(value) == 0 || (export && value.length() < MIN_PASSWORD)) {
                input.setError(export ? "請輸入至少 12 個字元。" : "請輸入備份密碼。");
                return;
            }
            if (repeat != null && !TextUtils.equals(value, repeat.getText())) {
                repeat.setError("兩次密碼不同。");
                return;
            }
            char[] password = new char[value.length()];
            value.getChars(0, value.length(), password, 0);
            shown.dismiss();
            transfer(selection, password, verified);
        });
    }

    private EditText passwordField(String hint) {
        EditText input = activity.edit(hint, MAX_PASSWORD, false);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return input;
    }

    private void transfer(Selection selection, char[] password, boolean verified) {
        boolean export = selection.export();
        PortableBackup.Transfer operation = new PortableBackup.Transfer();
        active = operation;
        AlertDialog progress = activity.show(new AlertDialog.Builder(activity)
                .setTitle(export ? "正在匯出備份" : "正在還原備份")
                .setMessage(export ? "正在加密並寫入檔案。" : "正在驗證備份並寫入本機資料庫。")
                .setCancelable(false).setNegativeButton("取消", null));
        progress.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(view -> {
            operation.cancel();
            progress.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
        });
        activity.run(() -> {
            try {
                operation.check();
                var resolver = activity.getContentResolver();
                if (export) {
                    try (OutputStream destination = resolver.openOutputStream(selection.uri(), "wt")) {
                        if (destination == null) throw new Vault.Limit("無法寫入選擇的備份位置。");
                        vault.exportBackup(new BufferedOutputStream(destination), password, verified, operation);
                    }
                } else {
                    try (InputStream source = resolver.openInputStream(selection.uri())) {
                        if (source == null) throw new Vault.Limit("無法讀取選擇的備份檔案。");
                        vault.restoreBackup(new BufferedInputStream(source), password, operation);
                    }
                }
                return null;
            } finally {
                Arrays.fill(password, '\0');
            }
        }, ignored -> {
            active = null;
            progress.dismiss();
            activity.toast(export ? "已匯出加密備份。" : "已還原備份。");
            if (!export) activity.openClips();
        }, () -> {
            active = null;
            progress.dismiss();
        });
    }

    void close() {
        pending = null;
        if (active != null) active.cancel();
    }
}
