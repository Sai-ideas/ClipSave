package dev.local.clipvault;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.pdf.PdfRenderer;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.os.PersistableBundle;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashMap;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public final class MainActivity extends Activity {
    private static final int PICK_FILE = 10;
    private static final int UNLOCK = 11;
    private static final int ENABLE_LOCK = 12;
    private static final String SENSITIVE = "android.content.extra.IS_SENSITIVE";
    private static final String VERIFIED_COPY = "dev.local.clipvault.VERIFIED_COPY";
    private static final String[] FILTERS = {"全部", "文字", "連結", "附件", "清單", "私密"};
    private static final int[] RETENTION = {7, 30, 90, 0};
    private static final String[] RETENTION_NAMES = {"7 天", "30 天", "90 天", "永久保留"};
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();

    private final ArrayList<Button> filters = new ArrayList<>();
    private final CardSelection clipSelection = new CardSelection();
    private ClipBoard board = ClipBoard.initial();
    private String activeColumn = board.first().id();
    private LinearLayout statusTabs;
    private LinearLayout selectionBar;
    private List<ClipBoard.Column> shownColumns = Collections.emptyList();
    private Vault vault;
    private BackupSettings backups;
    private ClipboardManager clipboard;
    private ClipboardReceipt clipboardReceipt;
    private static ArticleClipboard copiedArticle;
    private SharedPreferences preferences;
    private LinearLayout root;
    private LinearLayout results;
    final LinkPreviewCards linkPreviews = new LinkPreviewCards(this);
    LocalMediaCards localMedia;
    private final CardImages cardImages = new CardImages(this);
    MarkdownPreview markdownPreview;
    private TextView listTitle;
    private TextView listCount;
    private List<Vault.Entry> entries = Collections.emptyList();
    private LinearLayout undoBar;
    private AlertDialog dialog;
    private AlertDialog overlay;
    private boolean locked;
    private boolean resumed;
    private boolean busy;
    private boolean loadFailed;
    private boolean loaded;
    private int filter;
    private int retentionDays = 30;
    private int screenVersion;
    private String search = "";
    private EditText searchInput;
    private Intent pendingShare;
    private Uri pendingFile;
    private String pendingFileColumn;
    private PrivateAction privateAction;
    private boolean privateDialog;
    private boolean editingDialog;
    private Runnable saveBeforeBackground;
    private boolean keepDialog;
    private DraftWorkspace workspace;
    private int nextPrivateRequest = 100;
    private int foregroundVersion;
    private int background, surface, surfaceSoft, outline, ink, muted, accent, onAccent, ripple;

    private record PrivateAction(Runnable task, CancellationSignal signal,
                                 int credentialRequest, boolean verified) {}

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        background = getColor(R.color.vault_background);
        surface = getColor(R.color.vault_surface);
        surfaceSoft = getColor(R.color.vault_surface_soft);
        outline = getColor(R.color.vault_outline);
        ink = getColor(R.color.vault_text);
        muted = getColor(R.color.vault_secondary_text);
        accent = getColor(R.color.vault_accent);
        onAccent = getColor(R.color.vault_on_accent);
        ripple = getColor(R.color.vault_ripple);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | (getResources().getBoolean(R.bool.vault_light_bars)
                    ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0));
        }
        vault = Vault.get(this);
        backups = new BackupSettings(this, vault);
        workspace = new DraftWorkspace(this, vault);
        localMedia = new LocalMediaCards(this);
        clipboard = getSystemService(ClipboardManager.class);
        preferences = getSharedPreferences("privacy", MODE_PRIVATE);
        locked = preferences.getBoolean("lock", false);
        if (state == null && isImportIntent(getIntent())) pendingShare = getIntent();
        if (locked) showLocked();
        else showHome();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (markdownPreview != null) markdownPreview.resumeMedia();
        if (!locked && !workspace.active()) refresh();
        workspace.resumeShelf();
        workspace.resumeMarkdownSave();
        if (root != null) root.post(workspace::loadVisiblePreviews);
        resumePrivateAction();
        workspace.resumeExport();
        backups.resume();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && workspace != null) {
            resumePrivateAction();
            workspace.resumeExport();
            backups.resume();
        }
    }

    @Override protected void onPause() {
        if (saveBeforeBackground != null) saveBeforeBackground.run();
        resumed = false;
        if (markdownPreview != null) markdownPreview.pauseMedia();
        foregroundVersion++;
        localMedia.stop();
        linkPreviews.background();
        cardImages.reset();
        if (privateDialog) dismissDialog();
        workspace.hidePrivateDraft();
        super.onPause();
    }

    @Override protected void onStop() {
        // The system credential activity can stop this activity before returning its result.
        if (privateAction != null && (privateAction.credentialRequest() == 0 || privateAction.verified())) {
            cancelPrivateAction();
        }
        if (preferences.getBoolean("lock", false) && !locked) {
            locked = true;
            entries = Collections.emptyList();
            loaded = false;
            search = "";
            showLocked();
        } else if (!editingDialog && !keepDialog) {
            dismissDialog();
        }
        super.onStop();
    }

    @Override protected void onDestroy() {
        backups.close();
        cancelPrivateAction();
        dismissDialog();
        super.onDestroy();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (isImportIntent(intent)) {
            cancelPrivateAction();
            workspace.cancelExport();
            pendingShare = intent;
            if (!locked && workspace.active() && !editingDialog && !keepDialog) openClips();
            else consumeImport();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (privateAction != null && privateAction.credentialRequest() == request) {
            if (result == RESULT_OK) verifyPrivateAction();
            else cancelPrivateAction();
            return;
        }
        if (request == BackupSettings.BACKUP_REQUEST || request == BackupSettings.RESTORE_REQUEST) {
            backups.result(request == BackupSettings.BACKUP_REQUEST,
                    result == RESULT_OK && data != null ? data.getData() : null);
            return;
        }
        if (request == DraftWorkspace.EXPORT_REQUEST) {
            workspace.exportResult(result == RESULT_OK && data != null ? data.getData() : null);
            return;
        }
        if (result != RESULT_OK) return;
        if (request == PICK_FILE && data != null && data.getData() != null) {
            pendingFile = data.getData();
            consumeImport();
        } else if (request == UNLOCK) {
            locked = false;
            showHome();
            if (resumed) refresh();
        } else if (request == ENABLE_LOCK) {
            preferences.edit().putBoolean("lock", true).apply();
            toast("已啟用離開 App 時上鎖。");
        }
    }

    void openClips() {
        if (busy || locked) return;
        showHome();
        refresh();
    }

    @Override public void onBackPressed() {
        if (!workspace.active() && clipSelection.active()) {
            clipSelection.exit();
            render();
            return;
        }
        if (localMedia.stop() || linkPreviews.goBack()) return;
        if (!workspace.goBack()) super.onBackPressed();
    }

    private void showHome() {
        workspace.deactivate();
        clipSelection.exit();
        LinearLayout toolbar = toolbarContainer();
        LinearLayout header = row();
        TextView title = text("剪輯", 20, ink, true);
        title.setAccessibilityHeading(true);
        LinearLayout.LayoutParams heading = new LinearLayout.LayoutParams(0, -2, 1);
        heading.setMarginStart(dp(8));
        header.addView(title, heading);
        header.addView(toolbarControl("欄位", "管理狀態欄", () -> new ClipBoardEditor(this, board).show()));
        header.addView(toolbarControl("更多", "剪輯更多", this::clipMenu));
        toolbar.addView(header);

        LinearLayout actions = row();
        addToolbarAction(actions, "收錄", "儲存目前剪貼簿", 1, this::captureClipboard);
        addToolbarAction(actions, "新增", "新增文字", 1, this::addText);
        addToolbarAction(actions, "附件", "匯入附件", 1, this::pickFile);
        toolbar.addView(actions);

        EditText input = new EditText(this);
        searchInput = input;
        input.setSingleLine(true);
        input.setTextSize(16);
        input.setTextColor(ink);
        input.setHintTextColor(muted);
        input.setHint("搜尋標題、內容、檔名或標籤");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        input.setPadding(dp(14), 0, dp(14), 0);
        input.setBackground(panel(15));
        input.setText(search);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                search = text.toString();
                render();
            }
            @Override public void afterTextChanged(Editable text) {}
        });
        toolbar.addView(input, margins(-1, dp(48), 0, 4));

        HorizontalScrollView strip = new HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
        strip.setFillViewport(true);
        LinearLayout chips = row();
        filters.clear();
        int chipWidth = dp(48);
        int chipHeight = dp(48);
        for (int i = 0; i < FILTERS.length; i++) {
            int selected = i;
            Button chip = button(FILTERS[i], surfaceSoft, accent, () -> {
                filter = selected;
                render();
            });
            chip.setContentDescription("篩選 " + FILTERS[i]);
            chip.setSingleLine(true);
            chip.setPadding(dp(6), 0, dp(6), 0);
            chipWidth = Math.max(chipWidth, (int) Math.ceil(chip.getPaint().measureText(FILTERS[i])) + dp(12));
            var font = chip.getPaint().getFontMetrics();
            chipHeight = Math.max(chipHeight, (int) Math.ceil(font.bottom - font.top) + dp(8));
            filters.add(chip);
        }
        for (int i = 0; i < filters.size(); i++) {
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(chipWidth, chipHeight, 1);
            if (i > 0) layout.setMarginStart(dp(3));
            chips.addView(filters.get(i), layout);
        }
        strip.addView(chips);
        toolbar.addView(strip, margins(-1, -2, 0, 2));
        HorizontalScrollView statuses = new HorizontalScrollView(this);
        statuses.setFillViewport(true);
        statuses.setHorizontalScrollBarEnabled(true);
        statusTabs = row();
        shownColumns = Collections.emptyList();
        statuses.addView(statusTabs);
        toolbar.addView(statuses, margins(-1, -2, 0, 2));
        selectionBar = column();
        toolbar.addView(selectionBar);
        LinearLayout page = newPage(toolbar, false);
        ((ScrollView) page.getParent()).setOnScrollChangeListener((view, x, y, oldX, oldY) ->
                loadCardPreviews());

        LinearLayout listHeader = row();
        listTitle = text("剪輯", 22, ink, true);
        listHeader.addView(listTitle, new LinearLayout.LayoutParams(0, -2, 1));
        listCount = text("", 14, muted, false);
        listHeader.addView(listCount);
        page.addView(listHeader, margins(-1, -2, 0, 8));
        results = column();
        results.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                loadCardPreviews());
        page.addView(results);
        page.setFocusableInTouchMode(true);
        page.requestFocus();
        render();
    }

    private void showLocked() {
        workspace.deactivate();
        clipSelection.exit();
        startScreen();
        results = null;
        LinearLayout gate = column();
        gate.setGravity(Gravity.CENTER);
        gate.setPadding(dp(24), dp(24), dp(24), dp(24));
        gate.addView(text("剪存已上鎖", 30, ink, true));
        gate.addView(text("使用手機的螢幕鎖定憑證解鎖。", 15, muted, false),
                margins(-2, -2, 8, 16));
        gate.addView(button("解鎖", accent, onAccent, () -> requestCredential(UNLOCK)),
                new LinearLayout.LayoutParams(-1, dp(48)));
        root.addView(gate, new LinearLayout.LayoutParams(-1, -1));
    }

    LinearLayout newPage(View toolbar, boolean pinbao) {
        startScreen();
        if (toolbar != null) root.addView(toolbar, new LinearLayout.LayoutParams(-1, -2));
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout page = column();
        page.setPadding(dp(20), dp(12), dp(20), dp(24));
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        root.addView(destinationBar(pinbao), new LinearLayout.LayoutParams(-1, -2));
        return page;
    }

    LinearLayout toolbarContainer() {
        LinearLayout bar = column();
        bar.setBackgroundColor(surface);
        bar.setPadding(dp(8), dp(4), dp(8), dp(4));
        return bar;
    }

    Button toolbarControl(String label, String description, Runnable action) {
        Button button = button(label, Color.TRANSPARENT, ink, () -> {
            if (canAct()) action.run();
        });
        button.setTextSize(13);
        button.setPadding(dp(3), dp(4), dp(3), dp(4));
        button.setMinWidth(dp(48));
        button.setMinimumWidth(dp(48));
        button.setContentDescription(description);
        return button;
    }

    Button addToolbarAction(LinearLayout row, String label, String description, float weight, Runnable action) {
        Button control = toolbarControl(label, description, action);
        row.addView(control, new LinearLayout.LayoutParams(0, -2, weight));
        return control;
    }

    LinearLayout selectionToolbar(CardSelection selection, List<String> available, Runnable redraw,
                                  Runnable delete, Button group) {
        LinearLayout bar = row();
        TextView count = text("已選 " + selection.size() + " 張", 14, ink, true);
        count.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        bar.addView(count, new LinearLayout.LayoutParams(0, -2, 1.3f));
        Button all = addToolbarAction(bar, "全選", "全選目前結果", 1, () -> {
            selection.selectAll(available);
            redraw.run();
        });
        all.setEnabled(selection.size() < available.size());
        Button clear = addToolbarAction(bar, "全不選", "取消全選", 1.2f, () -> {
            selection.clear();
            redraw.run();
        });
        clear.setEnabled(selection.size() != 0);
        addToolbarAction(bar, "退出", "退出多選", 1, () -> {
            selection.exit();
            redraw.run();
        });
        if (group != null) bar.addView(group, new LinearLayout.LayoutParams(0, -2, 1));
        Button remove = addToolbarAction(bar, "刪除", "刪除選取卡片", 1, delete);
        remove.setEnabled(selection.size() != 0);
        remove.setTextColor(getColor(R.color.vault_danger));
        for (Button button : new Button[]{all, clear, group, remove}) {
            if (button != null && !button.isEnabled()) button.setAlpha(.45f);
        }
        return bar;
    }

    void confirmCardDeletion(int count, String message, Runnable remove, boolean sensitive) {
        confirm("刪除 " + count + " 張卡片", message, "刪除", remove, sensitive);
    }

    private LinearLayout destinationBar(boolean pinbao) {
        LinearLayout bar = column();
        bar.setBackgroundColor(surface);
        View divider = new View(this);
        divider.setBackgroundColor(outline);
        bar.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
        LinearLayout destinations = row();
        destinations.setPadding(dp(12), dp(4), dp(12), dp(4));
        addDestination(destinations, "剪輯", !pinbao, workspace::switchToClips);
        addDestination(destinations, "拼報", pinbao, workspace::switchToPinbao);
        bar.addView(destinations);
        return bar;
    }

    private void addDestination(LinearLayout row, String label, boolean selected, Runnable navigate) {
        Button destination = button(label, selected ? surfaceSoft : Color.TRANSPARENT,
                selected ? accent : ink, () -> {
                    if (!selected && canAct()) navigate.run();
                });
        destination.setSelected(selected);
        destination.setContentDescription(label);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, -2, 1);
        if (row.getChildCount() > 0) layout.setMarginStart(dp(8));
        row.addView(destination, layout);
    }

    private void startScreen() {
        dismissUndo();
        dismissDialog();
        localMedia.stop();
        linkPreviews.background();
        linkPreviews.clearCards();
        cardImages.reset();
        screenVersion++;
        busy = false;
        root = column();
        root.setBackgroundColor(background);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets system;
            if (Build.VERSION.SDK_INT >= 30) {
                system = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            } else {
                system = android.graphics.Insets.of(insets.getSystemWindowInsetLeft(),
                        insets.getSystemWindowInsetTop(), insets.getSystemWindowInsetRight(),
                        insets.getSystemWindowInsetBottom());
            }
            view.setPadding(system.left, system.top, system.right, system.bottom);
            return insets;
        });
        setContentView(root);
    }

    private void render() {
        if (results == null) return;
        bindStatusTabs();
        for (int i = 0; i < filters.size(); i++) {
            Button chip = filters.get(i);
            chip.setTextColor(i == filter ? onAccent : ink);
            chip.setBackground(buttonBackground(i == filter ? accent : surfaceSoft, 18));
            chip.setSelected(i == filter);
        }
        listTitle.setText(FILTERS[filter]);
        localMedia.stop();
        linkPreviews.clearCards();
        cardImages.reset();
        results.removeAllViews();
        if (!loaded) {
            selectionBar.removeAllViews();
            listCount.setText("");
            if (loadFailed) {
                results.addView(text("無法開啟本機資料庫。", 15, muted, false));
                results.addView(button("重試", surfaceSoft, accent, this::refresh), margins(-2, -2, 8, 0));
            } else {
                results.addView(text("讀取中…", 15, muted, false));
            }
            return;
        }

        List<Vault.Entry> visible = visibleClips();
        List<String> ids = new ArrayList<>();
        for (Vault.Entry entry : visible) ids.add(entry.id());
        clipSelection.retain(ids);
        selectionBar.removeAllViews();
        if (clipSelection.active()) {
            selectionBar.addView(selectionToolbar(clipSelection, ids, this::render,
                    () -> deleteClips(clipSelection.snapshot()), null));
        }
        for (Vault.Entry entry : visible) results.addView(card(entry), margins(-1, -2, 0, 8));
        listCount.setText(visible.size() + " 筆");
        results.post(this::loadCardPreviews);
        if (visible.isEmpty()) {
            TextView message = text(entries.isEmpty() ? "你的剪輯會顯示在這裡。" : "這個篩選條件沒有結果。",
                    15, muted, false);
            message.setPadding(dp(16), dp(18), dp(16), dp(18));
            message.setBackground(panel(17));
            results.addView(message, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private List<Vault.Entry> visibleClips() {
        String query = search.trim().toLowerCase(Locale.ROOT);
        List<Vault.Entry> visible = new ArrayList<>();
        for (Vault.Entry entry : entries) {
            if (!board.columnOf(entry.id()).equals(activeColumn) || !matchesFilter(entry)) continue;
            if (!query.isEmpty() && (entry.sensitive()
                    || (!entry.content().toLowerCase(Locale.ROOT).contains(query)
                    && !entry.url().toLowerCase(Locale.ROOT).contains(query)
                    && !entry.title().toLowerCase(Locale.ROOT).contains(query)
                    && !entry.tag().toLowerCase(Locale.ROOT).contains(query)))) continue;
            visible.add(entry);
        }
        board.sortEntries(visible, activeColumn);
        return visible;
    }

    private void bindStatusTabs() {
        if (board.index(activeColumn) < 0) activeColumn = board.first().id();
        if (!shownColumns.equals(board.columns())) {
            shownColumns = board.columns();
            statusTabs.removeAllViews();
            for (ClipBoard.Column status : shownColumns) {
                Button chip = button(status.name(), surfaceSoft, ink, () -> {
                    if (!canAct()) return;
                    activeColumn = status.id();
                    render();
                });
                chip.setSingleLine(true);
                chip.setContentDescription("狀態欄 " + status.name());
                LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, dp(48), 1);
                layout.setMarginEnd(dp(3));
                statusTabs.addView(chip, layout);
            }
        }
        for (int index = 0; index < shownColumns.size(); index++) {
            Button chip = (Button) statusTabs.getChildAt(index);
            boolean chosen = shownColumns.get(index).id().equals(activeColumn);
            chip.setSelected(chosen);
            chip.setTextColor(chosen ? onAccent : ink);
            chip.setBackground(buttonBackground(chosen ? accent : surfaceSoft, 13));
        }
    }

    void reloadVisiblePreviews() {
        if (workspace.active()) workspace.loadVisiblePreviews();
        else loadCardPreviews();
    }

    void loadCardPreviews() {
        localMedia.checkVisibility();
        linkPreviews.loadVisible();
        cardImages.loadVisible();
    }

    private boolean matchesFilter(Vault.Entry entry) {
        String category = FILTERS[filter];
        if (category.equals("全部")) return true;
        if (category.equals("私密")) return entry.sensitive();
        if (entry.sensitive()) return false;
        String type = entry.type();
        return switch (category) {
            case "附件" -> entry.image() || entry.media();
            case "連結" -> !entry.attachment() && (type.equals("網址") || type.equals("影片"));
            case "文字" -> type.equals("Markdown");
            default -> category.equals(type);
        };
    }

    private LinearLayout card(Vault.Entry entry) {
        SwipeClipCard card = new SwipeClipCard(this,
                () -> canAct() && !clipSelection.active() && !localMedia.hasControls(entry.id()),
                direction -> {
                    ClipBoard.Column target = board.adjacent(board.columnOf(entry.id()), direction);
                    return target == null ? "移到垃圾桶" : "移至 " + target.name();
                }, (view, direction) -> swipeClip(entry, view, direction));
        card.setTag(entry.id());
        boolean selecting = clipSelection.active();
        Runnable toggle = () -> {
            if (!canAct()) return;
            clipSelection.toggle(entry.id());
            render();
        };
        if (selecting) card.setOnClickListener(view -> toggle.run());
        card.setBackground(panel(18));
        card.setPadding(dp(14), dp(12), dp(14), dp(8));
        String type = entry.sensitive() ? "" : entry.type();
        LinearLayout heading = row();
        heading.addView(iconBadge(entry.sensitive() ? R.drawable.ic_lock : switch (type) {
            case "圖片" -> R.drawable.ic_image;
            case "音訊" -> R.drawable.ic_audio;
            case "清單" -> R.drawable.ic_md_tasks;
            case "網址" -> R.drawable.ic_link;
            case "影片" -> R.drawable.ic_video;
            case "Markdown" -> R.drawable.ic_markdown;
            default -> R.drawable.ic_document;
        }, 34));

        LinearLayout details = column();
        String badge = entry.displayTitle(type);
        if (entry.pinned()) badge += "  ·  置頂";
        if (!entry.sensitive() && !entry.tag().isEmpty()) badge += "  ·  " + entry.tag();
        TextView cardTitle = text(badge, 13, accent, true);
        cardTitle.setMaxLines(1);
        cardTitle.setEllipsize(TextUtils.TruncateAt.END);
        details.addView(cardTitle);
        details.addView(text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(new Date(entry.savedAt())), 12, muted, false));
        LinearLayout.LayoutParams detailsLayout = new LinearLayout.LayoutParams(0, -2, 1);
        detailsLayout.setMarginStart(dp(10));
        heading.addView(details, detailsLayout);
        if (selecting) {
            boolean selected = clipSelection.contains(entry.id());
            card.setSelected(selected);
            heading.addView(text(selected ? "✓ 已選取" : "未選取", 13, accent, true));
        }
        card.addView(heading);

        Checklist.Style style = entry.format().listStyle();
        if (!entry.sensitive() && style != null) {
            View list = ListCards.preview(this, Checklist.items(entry.content()), style, false, !selecting,
                    selecting ? null : () -> editList(entry), selecting ? toggle : null, toggle,
                    (changed, failure) -> changeList(entry, changed, style, failure));
            card.addView(list, margins(-1, -2, 8, 4));
            card.swipeThrough(list);
        } else if (!selecting && entry.media()) {
            ImageView thumbnail = !entry.sensitive() && !entry.audio() ? cardImages.bindVideo(entry, vault) : null;
            LinearLayout player = localMedia.card(entry, thumbnail, () -> preview(entry), toggle);
            player.setTag("attachment-player");
            card.addView(player, margins(-1, -2, 8, 8));
            card.swipeThrough(player);
        } else if (!entry.sensitive() && entry.image()) {
            ImageView thumbnail = cardImages.bind(entry);
            thumbnail.setOnClickListener(view -> { if (selecting) toggle.run(); else preview(entry); });
            thumbnail.setOnLongClickListener(view -> { toggle.run(); return true; });
            card.addView(thumbnail, margins(-1, dp(128), 8, 8));
            card.swipeThrough(thumbnail);
        } else {
            TextView content = text(entry.sensitive() ? "內容已隱藏" : entry.media() ? type : entry.content(), 17,
                    entry.sensitive() ? muted : ink, !entry.sensitive());
            if (entry.sensitive()) content.setContentDescription("私密剪輯，查看需要驗證");
            content.setMinHeight(dp(48));
            content.setGravity(Gravity.CENTER_VERTICAL);
            content.setBackground(buttonBackground(Color.TRANSPARENT, 10));
            content.setFocusable(true);
            content.setOnClickListener(view -> { if (selecting) toggle.run(); else preview(entry); });
            content.setOnLongClickListener(view -> { toggle.run(); return true; });
            content.setMaxLines(3);
            content.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(content, margins(-1, -2, 10, 9));
            card.swipeThrough(content);
        }

        if (selecting) return card;

        android.widget.FrameLayout linkSlot = new android.widget.FrameLayout(this);
        linkSlot.setVisibility(View.GONE);
        card.addView(linkSlot, margins(-1, -2, 0, 8));
        linkPreviews.bind(linkSlot, entry);

        View divider = new View(this);
        divider.setBackgroundColor(outline);
        card.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));

        LinearLayout actions = row();
        actions.addView(actionButton("複製", R.drawable.ic_copy, () -> copy(entry)));
        Button open = actionButton("開啟", R.drawable.ic_link,
                () -> authorize(entry, "開啟私密網址", current -> openLink(current.url())));
        open.setContentDescription("開啟連結");
        if (entry.url().isEmpty()) {
            open.setEnabled(false);
            open.setTextColor(muted);
            for (Drawable icon : open.getCompoundDrawablesRelative()) {
                if (icon != null) icon.setTint(muted);
            }
            open.setAlpha(0.6f);
        }
        actions.addView(open);
        actions.addView(pinAction(entry));
        if (entry.canAddToPinbao()) {
            Button add = actionButton("加入", R.drawable.ic_add_pinbao, () -> workspace.pickDraft(entry));
            add.setContentDescription("加入拼報");
            actions.addView(add);
        }
        Button protect = actionButton("私密", entry.sensitive() ? R.drawable.ic_lock : R.drawable.ic_unlock, () -> protectEntry(entry));
        protect.setEnabled(!entry.sensitive());
        protect.setSelected(entry.sensitive());
        protect.setContentDescription(entry.sensitive() ? "已設為私密" : "設為私密");
        protect.setBackground(buttonBackground(entry.sensitive() ? surfaceSoft : surface, 13));
        actions.addView(protect);
        actions.addView(actionButton("更多", R.drawable.ic_more, () -> entryOptions(entry, linkSlot)));
        if (getResources().getConfiguration().screenWidthDp >= 360) {
            card.addView(actions, margins(-1, -2, 4, 0));
        } else {
            HorizontalScrollView overflow = new HorizontalScrollView(this);
            overflow.setFillViewport(true);
            overflow.addView(actions, new android.widget.FrameLayout.LayoutParams(-2, -2));
            card.addView(overflow, margins(-1, -2, 4, 0));
        }
        return card;
    }

    private void swipeClip(Vault.Entry entry, SwipeClipCard card, int direction) {
        localMedia.stop(entry.id());
        String source = board.columnOf(entry.id());
        ClipBoard.Column destination = board.adjacent(source, direction);
        Set<String> ids = Collections.singleton(entry.id());
        if (destination == null && entry.sensitive()) {
            card.reset();
            authorize(true, "驗證後移到垃圾桶", () -> trashClips(ids, true));
            return;
        }
        card.exit(() -> {
            if (!canAct()) {
                card.reset();
                return;
            }
            run(() -> {
                if (destination == null) vault.trashClips(ids, false);
                else vault.moveClip(entry.id(), source, destination.id());
                return snapshot();
            }, next -> {
                updateSnapshot(next);
                if (card.getParent() == results && !clipSelection.active()
                        && results.getChildCount() == visibleClips().size() + 1) {
                    results.removeView(card);
                    cardImages.removeDetached();
                    linkPreviews.removeDetached();
                    if (results.getChildCount() == 0) render();
                    else {
                        listCount.setText(results.getChildCount() + " 筆");
                        results.post(this::loadCardPreviews);
                    }
                } else render();
                if (destination == null) showUndo(ids);
            }, card::reset);
        });
    }

    private void moveClip(Vault.Entry entry, ClipBoard.Column destination) {
        String source = board.columnOf(entry.id());
        mutate(() -> {
            vault.moveClip(entry.id(), source, destination.id());
            return null;
        }, "已移至「" + destination.name() + "」");
    }

    private void pickClipColumn(Vault.Entry entry) {
        List<ClipBoard.Column> destinations = new ArrayList<>();
        for (ClipBoard.Column status : board.columns()) {
            if (!status.id().equals(board.columnOf(entry.id()))) destinations.add(status);
        }
        show(new AlertDialog.Builder(this).setTitle("移至欄位")
                .setItems(destinations.stream().map(ClipBoard.Column::name).toArray(String[]::new),
                        (dialog, index) -> moveClip(entry, destinations.get(index)))
                .setNegativeButton("取消", null), entry.sensitive());
    }

    private void deleteClips(Set<String> ids) {
        if (ids.isEmpty()) return;
        boolean secure = entries.stream().anyMatch(entry -> ids.contains(entry.id()) && entry.sensitive());
        confirm("移到垃圾桶", "將 " + ids.size() + " 張剪輯移到垃圾桶？已插入拼報的內容會保留。",
                "移到垃圾桶", () -> authorize(secure, "驗證後移到垃圾桶",
                        () -> trashClips(ids, secure)), secure);
    }

    private void trashClips(Set<String> ids, boolean verified) {
        run(() -> {
            vault.trashClips(ids, verified);
            return snapshot();
        }, next -> {
            clipSelection.exit();
            applySnapshot(next);
            showUndo(ids);
        }, this::render);
    }

    private void showUndo(Set<String> ids) {
        dismissUndo();
        LinearLayout notice = row();
        undoBar = notice;
        notice.setBackground(panel(14));
        TextView message = text("已將 " + ids.size() + " 張剪輯移到垃圾桶", 14, ink, false);
        message.setPadding(dp(12), 0, 0, 0);
        notice.addView(message, new LinearLayout.LayoutParams(0, -2, 1));
        notice.addView(toolbarControl("復原", "復原移到垃圾桶", () -> {
            if (!canAct()) return;
            dismissUndo();
            restoreClips(ids, () -> {});
        }));
        root.addView(notice, root.getChildCount() - 1, margins(-1, -2, 0, 0));
        notice.postDelayed(() -> {
            if (undoBar == notice) dismissUndo();
        }, 5000);
    }

    private void dismissUndo() {
        if (undoBar == null) return;
        root.removeView(undoBar);
        undoBar = null;
    }

    private void clipMenu() {
        if (!canAct()) return;
        show(new AlertDialog.Builder(this).setTitle("剪輯更多")
                .setItems(new String[]{"垃圾桶", "隱私設定"}, (dialog, which) -> {
                    if (which == 0) openTrash();
                    else settings();
                })
                .setNegativeButton("關閉", null));
    }

    private void openTrash() {
        dismissUndo();
        runForeground(vault::trashed, this::showTrash);
    }

    private void showTrash(List<Vault.Trashed> items) {
        LinearLayout body = dialogBody();
        if (items.isEmpty()) body.addView(text("垃圾桶目前是空的。", 15, muted, false));
        for (Vault.Trashed item : items) {
            Vault.Entry entry = item.entry();
            Set<String> ids = Collections.singleton(entry.id());
            LinearLayout card = column();
            card.setBackground(panel(14));
            card.setPadding(dp(12), dp(8), dp(12), dp(4));
            card.addView(text(entry.displayTitle(), 15, ink, true));
            if (!entry.sensitive() && !entry.attachment() && !entry.content().isBlank()) {
                TextView excerpt = text(entry.content(), 14, muted, false);
                excerpt.setMaxLines(2);
                excerpt.setEllipsize(android.text.TextUtils.TruncateAt.END);
                card.addView(excerpt);
            }
            LinearLayout actions = row();
            boolean secure = entry.sensitive();
            actions.addView(toolbarControl("還原", "還原剪輯", () -> authorize(secure, "驗證後還原私密剪輯",
                    () -> restoreClips(ids, this::openTrash))));
            actions.addView(toolbarControl("永久刪除", "永久刪除剪輯",
                    () -> confirmPurge(ids, secure)));
            card.addView(actions);
            body.addView(card, margins(-1, -2, 0, 8));
        }
        AlertDialog.Builder trash = new AlertDialog.Builder(this).setTitle("垃圾桶")
                .setView(dialogScroll(body)).setNegativeButton("關閉", null);
        if (!items.isEmpty()) {
            Set<String> ids = new java.util.LinkedHashSet<>();
            for (Vault.Trashed item : items) ids.add(item.entry().id());
            boolean secure = items.stream().anyMatch(item -> item.entry().sensitive());
            trash.setNeutralButton("清空垃圾桶", (dialog, which) -> confirmPurge(ids, secure));
        }
        show(trash);
    }

    private void restoreClips(Set<String> ids, Runnable done) {
        mutate(() -> {
            vault.restoreClips(ids);
            return null;
        }, "已還原剪輯", done);
    }

    private void confirmPurge(Set<String> ids, boolean secure) {
        runForeground(() -> vault.lastAttachments(ids, null, null), files ->
                confirm("永久刪除剪輯", "永久刪除這 " + ids.size() + " 張剪輯？刪除後無法還原。"
                                + attachmentDeletionNotice(files),
                        "永久刪除", () -> authorize(secure, "驗證後永久刪除私密剪輯",
                                () -> mutate(() -> {
                                    vault.purgeClips(ids, secure, files);
                                    return null;
                                }, "已永久刪除剪輯", this::openTrash)), secure));
    }

    static String attachmentDeletionNotice(Set<String> files) {
        return files.isEmpty() ? "" : "\n\n這是 " + files.size() + " 份附件的最後引用，確認後會一併永久刪除原檔。";
    }

    private Button pinAction(Vault.Entry entry) {
        boolean pinned = entry.pinned();
        Button action = actionButton("置頂", R.drawable.ic_pin,
                () -> authorize(entry, "整理私密剪輯", current -> {
                    boolean next = !current.pinned();
                    mutate(() -> {
                        vault.setPinned(current.id(), next);
                        return null;
                    }, next ? "已置頂" : "已取消置頂");
                }));
        action.setBackground(buttonBackground(pinned ? surfaceSoft : surface, 13));
        action.setSelected(pinned);
        action.setContentDescription(pinned ? "取消置頂" : "置頂");
        if (Build.VERSION.SDK_INT >= 30) action.setStateDescription(pinned ? "已置頂" : "未置頂");
        return action;
    }

    private void refresh() {
        if (busy || locked) return;
        run(this::snapshot, snapshot -> {
            applySnapshot(snapshot);
            resumePrivateAction();
            consumeImport();
        }, () -> {
            loadFailed = true;
            cancelPrivateAction();
            render();
        });
    }

    private record Snapshot(List<Vault.Entry> entries, int days, ClipBoard board) {}

    private Snapshot snapshot() throws Exception {
        return new Snapshot(vault.list(), vault.retentionDays(), vault.board());
    }

    private void applySnapshot(Snapshot snapshot) {
        updateSnapshot(snapshot);
        render();
    }

    private void updateSnapshot(Snapshot snapshot) {
        entries = snapshot.entries();
        retentionDays = snapshot.days();
        board = snapshot.board();
        loadFailed = false;
        loaded = true;
    }
    private record Capture(String text, Uri uri, String mime, boolean sensitive, boolean fromSelection,
                           boolean allowGeneralCopy, Article.Copied article) {
        Capture(String text, Uri uri, String mime, boolean sensitive) {
            this(text, uri, mime, sensitive, false, false, null);
        }
    }

    private record ArticleClipboard(ClipboardReceipt receipt, Article.Copied article, boolean sensitive) {}

    private record ClipboardReceipt(String token, long timestamp, String text, Uri uri) {
        boolean matches(ClipDescription description) {
            if (description == null || timestamp <= 0) return false;
            PersistableBundle extras = description.getExtras();
            return extras != null && timestamp == description.getTimestamp()
                    && token.equals(extras.getString(VERIFIED_COPY));
        }

        boolean matches(ClipData clip) {
            return clip.getItemCount() == 1 && matches(clip.getDescription())
                    && java.util.Objects.equals(text, clipboardText(clip.getItemAt(0)))
                    && java.util.Objects.equals(uri, clip.getItemAt(0).getUri());
        }
    }

    private static String clipboardText(ClipData.Item item) {
        CharSequence text = item.getText();
        return text == null ? null : text.toString();
    }

    private ArticleClipboard matchingArticle(String body) {
        ArticleClipboard article = copiedArticle;
        if (article == null || !article.article().body().equals(body)) return null;
        try {
            return article.receipt().matches(clipboard.getPrimaryClipDescription()) ? article : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static boolean isImportIntent(Intent intent) {
        return Intent.ACTION_SEND.equals(intent.getAction()) || Intent.ACTION_PROCESS_TEXT.equals(intent.getAction());
    }

    private void captureClipboard() {
        if (busy || !hasWindowFocus()) return;
        try {
            ClipData clip = clipboard.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                toast("目前沒有可讀取的剪貼簿內容。");
                return;
            }
            ClipData.Item item = clip.getItemAt(0);
            ClipDescription description = clip.getDescription();
            PersistableBundle extras = description.getExtras();
            boolean sensitive = extras != null && extras.getBoolean(SENSITIVE);
            ArticleClipboard article = copiedArticle;
            if (article != null && !article.receipt().matches(clip)) copiedArticle = article = null;
            sensitive |= article != null && article.sensitive();
            boolean allowGeneral = sensitive && (article != null
                    || (clipboardReceipt != null && clipboardReceipt.matches(clip)));
            if (!allowGeneral) clipboardReceipt = null;
            CharSequence value = item.getText();
            if (value != null && value.length() > 0) {
                offer(new Capture(value.toString(), null, null, sensitive, false, allowGeneral,
                        article == null ? null : article.article()));
            } else if (isContent(item.getUri())) {
                String mime = null;
                for (int i = 0; i < description.getMimeTypeCount(); i++) {
                    String candidate = description.getMimeType(i);
                    if (Vault.supportsImport(candidate)) {
                        mime = candidate;
                        break;
                    }
                }
                offer(new Capture(null, item.getUri(), mime, sensitive, false, allowGeneral, null));
            } else {
                toast("支援文字、網址、圖片、音訊及影片。");
            }
        } catch (RuntimeException error) {
            toast("無法讀取目前的剪貼簿。");
        }
    }

    private void addText() {
        if (!canAct()) return;
        String column = activeColumn;
        String[] types = {"Markdown", "清單", "網址"};
        show(new AlertDialog.Builder(this).setTitle("新增卡片").setItems(types, (dialog, index) -> {
            switch (index) {
                case 0 -> showTextEditor(null, column);
                case 1 -> ListCards.edit(this, "", Checklist.Style.TASKS, false, (content, style) ->
                        saveEditor(() -> { vault.addText(content, style.format, false, "", column); return null; }, "已儲存"));
                case 2 -> editCardUrl("", false, url -> saveEditor(
                        () -> { vault.addText(url, TextFormat.URL, false, "", column); return null; }, "已儲存"));
            }
        }).setNegativeButton("取消", null));
    }

    private void editList(Vault.Entry entry) {
        if (!canAct()) return;
        ListCards.edit(this, entry.content(), entry.format().listStyle(), entry.sensitive(), (content, style) ->
                saveEditor(() -> { vault.updateList(entry, content, style); return null; }, "已更新清單"));
    }

    private void changeList(Vault.Entry entry, String content, Checklist.Style style, Runnable failure) {
        run(() -> {
            vault.updateList(entry, content, style);
            return snapshot();
        }, this::applySnapshot, failure);
    }

    private void showTextEditor(Vault.Entry entry, String column) {
        if (busy) return;
        String original = entry == null ? "" : entry.content();
        String primary = entry == null ? "" : entry.url();
        TextFormat originalFormat = entry == null ? TextFormat.MARKDOWN_CARD : entry.format();
        TextFormat editedFormat = originalFormat == TextFormat.MARKDOWN_CARD ? originalFormat : TextFormat.MARKDOWN;
        ContentEditor editor = new ContentEditor(this, "輸入 Markdown 內文", original, Vault.MAX_TEXT, true);
        AtomicReference<ArticleClipboard> verifiedPaste = new AtomicReference<>();
        if (entry != null) {
            editor.inlineImages(entry.images());
        } else {
            editor.inlineImages(() -> {
                ArticleClipboard article = matchingArticle(editor.input.getText().toString());
                if (article != null) verifiedPaste.set(article);
                return article == null ? new ContentEditor.InlineImages(Collections.emptyMap(), false)
                        : new ContentEditor.InlineImages(article.article().images(), article.sensitive());
            });
        }
        editor.enableReading(() -> {
            String value = editor.input.getText().toString();
            String source = value.trim().isEmpty() ? primary : value;
            return Article.textMarkdown(source, original.equals(source) ? originalFormat : editedFormat);
        }, entry != null);
        editor.show(entry == null ? "新增文字" : "剪輯內容", true,
                () -> entry != null && entry.sensitive(), () -> !primary.isEmpty(), value -> {
                    String content = value.trim().isEmpty() ? primary : value;
                    TextFormat format = original.equals(content) ? originalFormat : editedFormat;
                    ArticleClipboard verified = verifiedPaste.get();
                    // Android may hide clipboard metadata by the time the background save runs.
                    ArticleClipboard article = verified != null && verified.article().body().equals(content)
                            ? verified : entry == null ? matchingArticle(content) : null;
                    saveEditor(() -> {
                        if (article != null) vault.saveCopiedArticle(article.article(), article.sensitive(), "", column, false);
                        else if (entry == null) vault.addText(content, format, false, "", column);
                        else vault.updateText(entry.id(), content, format);
                        return null;
                    }, entry == null ? "已儲存" : "已更新內容");
                });
    }

    private void saveEditor(Callable<Void> change, String message) {
        AlertDialog prompt = dialog;
        mutate(change, message, () -> {
            if (dialog == prompt) dismissDialog();
        });
    }

    private void pickFile() {
        if (busy) return;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "audio/*", "video/*"});
        try {
            pendingFileColumn = activeColumn;
            startActivityForResult(picker, PICK_FILE);
        } catch (RuntimeException error) {
            toast("裝置上沒有可用的檔案選擇器。");
        }
    }

    private void consumeImport() {
        if (locked || !resumed || busy || privateAction != null || privateDialog || editingDialog || keepDialog) return;
        if (workspace.active()) {
            if (pendingShare != null) openClips();
            return;
        }
        if (!loaded) return;
        if (pendingFile != null) {
            Uri uri = pendingFile;
            pendingFile = null;
            String column = pendingFileColumn;
            pendingFileColumn = null;
            if (isContent(uri)) offer(new Capture(null, uri, null, false), column);
            else toast("無法存取選取的檔案。");
            return;
        }
        if (pendingShare == null) return;
        Intent share = pendingShare;
        pendingShare = null;
        try {
            ClipData sharedClip = share.getClipData();
            PersistableBundle extras = sharedClip == null ? null : sharedClip.getDescription().getExtras();
            boolean sensitive = extras != null && extras.getBoolean(SENSITIVE);
            String mime = share.getType();
            if ("text/plain".equals(mime)) {
                boolean fromSelection = Intent.ACTION_PROCESS_TEXT.equals(share.getAction());
                CharSequence value = share.getCharSequenceExtra(
                        fromSelection ? Intent.EXTRA_PROCESS_TEXT : Intent.EXTRA_TEXT);
                if (value != null) {
                    offer(new Capture(value.toString(), null, null, sensitive, fromSelection, false, null));
                    return;
                }
            } else if (Vault.supportsImport(mime)) {
                Object stream = share.getParcelableExtra(Intent.EXTRA_STREAM);
                Uri uri = stream instanceof Uri ? (Uri) stream : null;
                if (uri == null && sharedClip != null && sharedClip.getItemCount() == 1) {
                    uri = sharedClip.getItemAt(0).getUri();
                }
                if (isContent(uri)) {
                    offer(new Capture(null, uri, mime, sensitive));
                    return;
                }
            }
        } catch (RuntimeException ignored) {
            // Malformed share extras are treated as an unsupported import.
        }
        toast("無法收錄分享內容。支援文字、網址、圖片、音訊及影片。");
    }

    private void offer(Capture capture) {
        offer(capture, activeColumn);
    }

    private void offer(Capture capture, String column) {
        if (capture.text() != null && capture.text().length() > Vault.MAX_TEXT) {
            toast("文字超過 20,000 個字元。");
            return;
        }
        if (capture.uri() != null) {
            runForeground(() -> attachmentInfo(getContentResolver(), capture.uri(), capture.mime()),
                    attachment -> confirmCapture(capture, column, attachment));
        } else {
            confirmCapture(capture, column, null);
        }
    }

    private void confirmCapture(Capture capture, String column, AttachmentInfo attachment) {
        LinearLayout body = dialogBody();
        String message = capture.article() != null && !capture.article().images().isEmpty()
                ? "將 Markdown 文章與圖片保存到本機加密資料庫。"
                : capture.uri() != null ? "將附件複製到本機加密資料庫。"
                : "將這段文字保存到本機加密資料庫。";
        body.addView(text(message, 16, ink, false));
        CheckBox mask = checkbox("標為私密", capture.sensitive());
        mask.setEnabled(!capture.sensitive() || capture.allowGeneralCopy());
        body.addView(mask);
        EditText description = addDisplayTitle(body, "", mask, true);
        show(new AlertDialog.Builder(this).setTitle("收錄剪輯").setView(dialogScroll(body))
                .setNegativeButton("取消", (d, which) -> {
                    if (capture.fromSelection()) finish();
                })
                .setPositiveButton("儲存", (d, which) -> save(capture, mask.isChecked(),
                        description.getText().toString(), column, attachment)));
    }

    private void save(Capture capture, boolean sensitive, String description, String column,
                      AttachmentInfo attachment) {
        // A private match reveals that a hidden card exists. Only a verified copy may look for it.
        boolean findDuplicate = !sensitive || capture.allowGeneralCopy();
        String title = sensitive ? description : "";
        run(() -> {
            Vault.CaptureResult saved;
            if (capture.uri() != null) {
                saved = importAttachment(capture.uri(), attachment, sensitive, title, column, findDuplicate);
            } else if (capture.article() != null) {
                saved = vault.saveCopiedArticle(capture.article(), sensitive, title, column, findDuplicate);
            } else {
                saved = vault.captureText(capture.text(), sensitive, title, column, findDuplicate);
            }
            return new Captured(saved, snapshot());
        }, result -> {
            updateSnapshot(result.snapshot());
            if (result.saved().duplicate()) {
                locateClip(result.saved().entry());
                toast("已收錄，已帶你到原卡片。");
            } else {
                render();
                toast("已儲存");
                if (capture.fromSelection()) {
                    finish();
                    return;
                }
            }
            consumeImport();
        }, null);
    }

    private record Captured(Vault.CaptureResult saved, Snapshot snapshot) {}

    private void locateClip(Vault.Entry entry) {
        activeColumn = board.columnOf(entry.id());
        clipSelection.exit();
        if (!matchesFilter(entry)) filter = 0;
        if (!search.isEmpty() && !visibleClips().contains(entry)) {
            searchInput.setText("");
        } else {
            render();
        }
        View target = results.findViewWithTag(entry.id());
        if (target == null) return;
        ScrollView list = (ScrollView) results.getParent().getParent();
        target.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View view, int left, int top, int right, int bottom,
                                                 int oldLeft, int oldTop, int oldRight, int oldBottom) {
                target.removeOnLayoutChangeListener(this);
                target.post(() -> revealDuplicate(list, target));
            }
        });
    }

    private void revealDuplicate(ScrollView list, View target) {
        if (!target.isAttachedToWindow()) return;
        android.graphics.Rect bounds = new android.graphics.Rect(0, 0, target.getWidth(), target.getHeight());
        list.offsetDescendantRectToMyCoords(target, bounds);
        list.smoothScrollTo(0, Math.max(0, bounds.top - dp(8)));
        GradientDrawable highlight = panel(18);
        highlight.setStroke(dp(2), accent);
        target.setBackground(highlight);
        target.postDelayed(() -> target.setBackground(panel(18)), 2200);
    }

    record AttachmentInfo(String mime, String name) {}

    static AttachmentInfo attachmentInfo(ContentResolver resolver, Uri uri, String hint) throws Vault.Limit {
        if (!isContent(uri)) throw new Vault.Limit("無法讀取此附件。");
        String mime = resolver.getType(uri);
        if (mime == null || mime.equals("application/octet-stream")) mime = hint;
        if (!Vault.supportsImport(mime)) throw new Vault.Limit("請選擇圖片、音訊或影片附件。");

        String name = Vault.supportsMedia(mime) ? mime.startsWith("audio/") ? "音訊" : "影片" : "圖片";
        long size = -1;
        try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) size = cursor.getLong(sizeColumn);
                int nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (nameColumn >= 0 && !cursor.isNull(nameColumn)) {
                    name = cursor.getString(nameColumn).replaceAll("[\\p{Cntrl}/\\\\]", "_").trim();
                    if (name.length() > 180) name = name.substring(0, 180);
                    if (name.isEmpty()) name = "附件";
                }
            }
        } catch (RuntimeException ignored) {
            // Some providers support streaming without exposing metadata.
        }
        if (Vault.supportsMedia(mime)) {
            if (size > Vault.MAX_AV_ATTACHMENT) throw new Vault.Limit("影音附件超過 100 MiB。");
        } else if (size > Vault.MAX_ATTACHMENT) {
            throw new Vault.Limit("附件超過 16 MiB。");
        }
        return new AttachmentInfo(mime, name);
    }

    private Vault.CaptureResult importAttachment(Uri uri, AttachmentInfo attachment, boolean sensitive,
                                                 String description, String column, boolean findDuplicate) throws Exception {
        String mime = attachment.mime();
        String name = attachment.name();
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("Attachment unavailable");
            if (Vault.supportsMedia(mime)) {
                return vault.saveMedia(mime, name, input, sensitive, description, column, findDuplicate);
            }
            byte[] data = readAttachment(input);
            try {
                return vault.saveAttachment(mime, name, data, sensitive, description, column, findDuplicate);
            } finally {
                Arrays.fill(data, (byte) 0);
            }
        }
    }

    private static byte[] readAttachment(InputStream input) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        for (int length; (length = input.read(buffer)) != -1;) {
            if ((long) bytes.size() + length > Vault.MAX_ATTACHMENT) {
                throw new Vault.Limit("附件超過 16 MiB。");
            }
            bytes.write(buffer, 0, length);
        }
        return bytes.toByteArray();
    }

    private static boolean isContent(Uri uri) {
        return uri != null && "content".equals(uri.getScheme()) && uri.getAuthority() != null;
    }

    private void copy(Vault.Entry entry) {
        authorize(entry, "複製私密剪輯", this::copyToClipboard);
    }

    private void copyToClipboard(Vault.Entry entry) {
        try {
            ClipData clip = entry.attachment()
                    ? new ClipData("剪存附件", new String[]{entry.mime()},
                            new ClipData.Item(AttachmentProvider.uri(this, entry.id())))
                    : ClipData.newPlainText("剪存", entry.format().listStyle() == null ? entry.content()
                            : Checklist.display(Checklist.items(entry.content()), entry.format().listStyle(), true));
            Article.Copied article = entry.images().isEmpty() ? null : new Article.Copied(entry.content(), entry.images());
            writeClipboard(clip, entry.sensitive(), article);
            if (Build.VERSION.SDK_INT < 33) toast("已複製到系統剪貼簿。");
        } catch (RuntimeException error) {
            toast("無法複製這筆剪輯。");
        }
    }

    private void preview(Vault.Entry entry) {
        localMedia.stop();
        authorize(entry, "查看私密剪輯", this::openPreview);
    }

    private void openPreview(Vault.Entry entry) {
        if (entry.media()) {
            View card = results == null ? null : results.findViewWithTag(entry.id());
            if (card != null && card.findViewWithTag("attachment-player") instanceof LinearLayout slot) {
                localMedia.play(slot, entry, vault);
            }
            return;
        }
        if (!entry.attachment()) {
            if (entry.format().listStyle() != null) editList(entry);
            else if (entry.format() == TextFormat.URL) editUrl(entry);
            else showTextEditor(entry, activeColumn);
            return;
        }
        if (!entry.mime().equals("application/pdf")) {
            openImageViewer(entry.sensitive(), () -> decodeViewImage(vault.attachmentData(entry.id())));
            return;
        }
        runForeground(() -> previewBitmap(entry), bitmap -> {
            LinearLayout body = dialogBody();
            ImageView image = new ImageView(this);
            image.setAdjustViewBounds(true);
            image.setImageBitmap(bitmap);
            image.setContentDescription("PDF 預覽");
            body.addView(image, new LinearLayout.LayoutParams(-1, -2));
            body.addView(text("第 1 頁", 13, muted, false));
            show(new AlertDialog.Builder(this).setTitle("PDF").setView(body)
                    .setPositiveButton("關閉", null), entry.sensitive());
        });
    }

    void openImageViewer(boolean sensitive, Callable<Bitmap> load) {
        if (!canAct()) return;
        runForeground(load, bitmap -> {
            ZoomImage image = new ZoomImage(this, bitmap);
            AlertDialog viewer = show(new AlertDialog.Builder(this).setTitle("圖片預覽")
                    .setView(ContentEditor.fillHeight(image)).setNeutralButton("重設縮放", null)
                    .setPositiveButton("關閉", null), sensitive);
            ContentEditor.fullscreen(this, viewer);
            viewer.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> image.reset());
        });
    }

    private Bitmap previewBitmap(Vault.Entry entry) throws Exception {
        byte[] bytes = vault.attachmentData(entry.id());
        try (ParcelFileDescriptor fd = AttachmentProvider.seekable(this, bytes);
                 PdfRenderer renderer = new PdfRenderer(fd);
                 PdfRenderer.Page page = renderer.openPage(0)) {
            double factor = 900.0 / Math.max(page.getWidth(), page.getHeight());
            int width = Math.max(1, (int) (page.getWidth() * factor));
            int height = Math.max(1, (int) (page.getHeight() * factor));
            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(Color.WHITE);
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            return bitmap;
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    Bitmap loadCardImage(String id) throws Exception {
        return decodeImage(vault.attachmentData(id), 480);
    }

    Map<String, byte[]> previewImages(Map<String, Vault.ImageRef> images) {
        var result = new HashMap<String, byte[]>();
        for (var item : images.entrySet()) {
            if (Thread.currentThread().isInterrupted()) break;
            try {
                Bitmap bitmap = decodeImage(vault.inlineImage(item.getValue()), 480);
                try {
                    var encoded = new java.io.ByteArrayOutputStream();
                    if (bitmap.compress(Build.VERSION.SDK_INT >= 30 ? Bitmap.CompressFormat.WEBP_LOSSY
                            : Bitmap.CompressFormat.WEBP, 82, encoded)) result.put(item.getKey(), encoded.toByteArray());
                } finally {
                    bitmap.recycle();
                }
            } catch (Exception ignored) {
                // A missing image leaves the Markdown's alternate text readable.
            }
        }
        return result;
    }

    Bitmap decodeViewImage(byte[] bytes) throws Vault.Limit {
        return decodeImage(bytes, 2400);
    }

    private Bitmap decodeImage(byte[] bytes, int limit) throws Vault.Limit {
        return decodeImage(bytes, limit, limit, (long) limit * limit);
    }

    Bitmap decodeCardThumbnail(byte[] bytes, int width, int height) throws Vault.Limit {
        return decodeImage(bytes, width, height, 1_250_000);
    }

    private Bitmap decodeImage(byte[] bytes, int width, int height, long maxPixels) throws Vault.Limit {
        try {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes)),
                    (decoder, info, source) -> {
                        android.util.Size size = info.getSize();
                        double ratio = Math.min((double) width / size.getWidth(), (double) height / size.getHeight());
                        ratio = Math.min(ratio, Math.sqrt((double) maxPixels / size.getWidth() / size.getHeight()));
                        if (ratio < 1) {
                            decoder.setTargetSize(Math.max(1, (int) (size.getWidth() * ratio)),
                                    Math.max(1, (int) (size.getHeight() * ratio)));
                        }
                        decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    });
        } catch (java.io.IOException error) {
            throw new Vault.Limit("無法預覽這個圖片格式。");
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    private void entryOptions(Vault.Entry entry, android.widget.FrameLayout linkSlot) {
        if (busy) return;
        ArrayList<String> options = new ArrayList<>(Arrays.asList("標題與標籤", "移到垃圾桶"));
        if (board.columns().size() > 1) options.add("移至欄位");
        if (entry.canEditUrl()) options.add("編輯網址");
        if (entry.sensitive() && !entry.attachment() && LinkPreviewCards.supports(entry.format())) {
            options.add("預覽內文連結");
        }
        show(new AlertDialog.Builder(this).setTitle("剪輯選項")
                .setItems(options.toArray(new String[0]), (d, which) -> {
                    switch (options.get(which)) {
                        case "移到垃圾桶" -> deleteClips(Collections.singleton(entry.id()));
                        case "移至欄位" -> pickClipColumn(entry);
                        case "編輯網址" -> authorize(entry, "編輯私密網址", this::editUrl);
                        case "預覽內文連結" -> authorize(entry, "預覽私密內文連結",
                                current -> linkPreviews.revealPrivate(linkSlot, current));
                        default -> authorize(entry, "編輯私密剪輯設定", this::editOptions);
                    }
                }));
    }

    void editCardUrl(String value, boolean sensitive, Consumer<String> save) {
        ContentEditor editor = new ContentEditor(this, "HTTP 或 HTTPS 網址", value, Vault.MAX_LINK, false);
        editor.input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_URI
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editor.show("網址", false, () -> sensitive, url -> {
            String trimmed = url.trim();
            if (!Vault.isWebLink(trimmed)) {
                editor.input.setError("請輸入有效的 HTTP 或 HTTPS 網址");
                return;
            }
            save.accept(trimmed);
        });
    }

    private void editUrl(Vault.Entry entry) {
        if (entry.format() == TextFormat.URL) {
            editCardUrl(entry.url(), entry.sensitive(), url -> saveEditor(
                    () -> { vault.updateUrl(entry.id(), url); return null; }, "已更新網址"));
            return;
        }
        ContentEditor editor = new ContentEditor(this, "主要網址（留空可清除）", entry.url(), Vault.MAX_LINK, false);
        editor.input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editor.show("編輯網址", false, entry::sensitive, () -> true, value -> {
            String url = value.trim();
            if (!url.isEmpty() && !Vault.isWebLink(url)) {
                editor.input.setError("請輸入有效的 HTTP 或 HTTPS 網址");
                return;
            }
            saveEditor(() -> {
                vault.updateUrl(entry.id(), url);
                return null;
            }, url.isEmpty() ? "已清除網址" : "已更新網址");
        });
    }

    private void protectEntry(Vault.Entry entry) {
        LinearLayout body = dialogBody();
        body.addView(text("此卡設為私密後無法解除。通過驗證後，可複製內容並重新收錄為一般副本。",
                16, ink, false));
        EditText title = addDisplayTitle(body, entry.title(), null, true);
        show(new AlertDialog.Builder(this).setTitle("設為私密").setView(dialogScroll(body))
                .setNegativeButton("取消", null).setPositiveButton("設為私密", (dialog, which) -> {
                    String value = title.getText().toString();
                    mutate(() -> {
                        if (entry.attachment()) {
                            revokeUriPermission(AttachmentProvider.uri(this, entry.id()),
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        }
                        vault.protectEntry(entry.id(), value);
                        return null;
                    }, "已設為私密");
                }));
    }

    void openLink(String value) {
        if (!Vault.isWebLink(value)) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(value.trim())));
        } catch (RuntimeException error) {
            toast("無法開啟網址。");
        }
    }

    private void editOptions(Vault.Entry entry) {
        LinearLayout body = dialogBody();
        EditText title = addDisplayTitle(body, entry.title(), null, entry.sensitive());
        EditText tag = edit("自訂標籤", 40, false);
        tag.setText(entry.tag());
        body.addView(tag);
        AlertDialog prompt = show(new AlertDialog.Builder(this).setTitle("標題與標籤").setView(dialogScroll(body))
                .setNegativeButton("取消", null).setPositiveButton("儲存", null), entry.sensitive());
        prompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (!canAct()) return;
            String label = tag.getText().toString().trim();
            String display = title.getText().toString();
            saveEditor(() -> {
                vault.updateDetails(entry.id(), label, display);
                return null;
            }, "已更新");
        });
    }

    private EditText addDisplayTitle(LinearLayout body, String value, CheckBox mask, boolean sensitive) {
        LinearLayout field = column();
        EditText input = edit("顯示標題（選填）", Vault.MAX_CLIP_TITLE, false);
        input.setText(value);
        field.addView(input);
        if (sensitive) field.addView(text("標題在解鎖前可見，留空顯示 ****", 13, muted, false));
        if (mask != null) {
            field.setVisibility(mask.isChecked() ? View.VISIBLE : View.GONE);
            mask.setOnCheckedChangeListener((button, checked) -> field.setVisibility(checked ? View.VISIBLE : View.GONE));
        }
        body.addView(field, margins(-1, -2, 8, 0));
        return input;
    }

    private ScrollView dialogScroll(LinearLayout body) {
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        return scroll;
    }

    private void settings() {
        if (busy) return;
        boolean enabled = preferences.getBoolean("lock", false);
        String days = retentionDays == 0 ? "永久保留" : retentionDays + " 天";
        show(new AlertDialog.Builder(this).setTitle("隱私設定")
                .setItems(new String[]{"保留期限 · " + days,
                        "離開時上鎖 · " + (enabled ? "開啟" : "關閉"),
                        "匯出加密備份", "從備份還原", "刪除所有剪輯"}, (d, which) -> {
                    if (which == 0) retention();
                    if (which == 1 && !enabled) requestCredential(ENABLE_LOCK);
                    if (which == 1 && enabled) confirm("關閉離開時上鎖",
                            "之後開啟剪存時會直接顯示資料庫。", "關閉", () -> {
                                preferences.edit().putBoolean("lock", false).apply();
                                toast("已關閉離開時上鎖。");
                            });
                    if (which == 2) backups.chooseExport();
                    if (which == 3) backups.chooseRestore();
                    if (which == 4) {
                        Set<String> ids = new java.util.LinkedHashSet<>();
                        for (Vault.Entry entry : entries) ids.add(entry.id());
                        deleteClips(ids);
                    }
                })
                .setNegativeButton("關閉", null));
    }

    private void retention() {
        int checked = 0;
        for (int i = 0; i < RETENTION.length; i++) if (RETENTION[i] == retentionDays) checked = i;
        show(new AlertDialog.Builder(this).setTitle("保留期限").setSingleChoiceItems(RETENTION_NAMES,
                checked, (dialog, which) -> {
                    dialog.dismiss();
                    int days = RETENTION[which];
                    if (days == retentionDays) return;
                    if (days > 0 && (retentionDays == 0 || days < retentionDays)) {
                        confirm("縮短保留期限", "超過期限的未置頂剪輯將立即刪除。", "套用",
                                () -> saveRetention(days));
                    } else {
                        saveRetention(days);
                    }
                }).setNegativeButton("取消", null));
    }

    private void saveRetention(int days) {
        mutate(() -> { vault.setRetention(days); return null; }, "已更新保留期限");
    }

    private void authorize(Vault.Entry entry, String title, Consumer<Vault.Entry> task) {
        authorize(entry.sensitive(), title, () -> {
            if (entry.sensitive()) runForeground(() -> vault.entry(entry.id()), task);
            else task.accept(entry);
        });
    }

    void authorize(boolean sensitive, String title, Runnable task) {
        if (busy || locked || !resumed || privateAction != null) return;
        if (!sensitive) {
            task.run();
            return;
        }
        dismissDialog();
        CancellationSignal signal = new CancellationSignal();
        privateAction = new PrivateAction(task, signal, 0, false);
        BiometricManager biometrics = getSystemService(BiometricManager.class);
        int strong = BiometricManager.Authenticators.BIOMETRIC_STRONG;
        boolean biometricReady = biometrics != null && (Build.VERSION.SDK_INT >= 30
                ? biometrics.canAuthenticate(strong) : biometrics.canAuthenticate())
                == BiometricManager.BIOMETRIC_SUCCESS;
        if (!biometricReady) {
            requestPrivateCredential(title);
            return;
        }
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        boolean hasCredential = keyguard != null && keyguard.isDeviceSecure();
        BiometricPrompt.Builder prompt = new BiometricPrompt.Builder(this)
                .setTitle(title)
                .setNegativeButton(hasCredential ? "使用螢幕鎖定" : "取消", getMainExecutor(),
                        (dialog, which) -> {
                            if (!isCurrentPrompt(signal)) return;
                            if (hasCredential) requestPrivateCredential(title);
                            else cancelPrivateAction();
                        });
        if (Build.VERSION.SDK_INT >= 30) prompt.setAllowedAuthenticators(strong);
        try {
            prompt.build().authenticate(signal, getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                    if (isCurrentPrompt(signal)) verifyPrivateAction();
                }

                @Override public void onAuthenticationError(int code, CharSequence message) {
                    if (!isCurrentPrompt(signal)) return;
                    if (hasCredential && (code == BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT
                            || code == BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT
                            || code == BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE)) {
                        requestPrivateCredential(title);
                    } else {
                        cancelPrivateAction();
                    }
                }
            });
        } catch (RuntimeException error) {
            requestPrivateCredential(title);
        }
    }

    private boolean isCurrentPrompt(CancellationSignal signal) {
        return privateAction != null && privateAction.signal() == signal && !privateAction.verified();
    }

    private void requestPrivateCredential(String title) {
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        Intent credential = keyguard == null ? null
                : keyguard.createConfirmDeviceCredentialIntent(title, "驗證後才能存取私密內容");
        if (credential == null) {
            cancelPrivateAction();
            toast("請先在 Android 設定中啟用螢幕鎖定。");
            return;
        }
        int request = nextPrivateRequest++;
        PrivateAction action = privateAction;
        privateAction = new PrivateAction(action.task(), null, request, false);
        try {
            startActivityForResult(credential, request);
        } catch (RuntimeException error) {
            cancelPrivateAction();
            toast("無法開啟裝置驗證。");
        }
    }

    private void verifyPrivateAction() {
        PrivateAction action = privateAction;
        privateAction = new PrivateAction(action.task(), null, 0, true);
        resumePrivateAction();
    }

    private void resumePrivateAction() {
        if (privateAction == null || !privateAction.verified() || busy || !resumed || !hasWindowFocus()) return;
        if (locked) {
            locked = false;
            showHome();
            refresh();
            return;
        }
        PrivateAction action = privateAction;
        privateAction = null;
        action.task().run();
    }

    private void cancelPrivateAction() {
        PrivateAction action = privateAction;
        privateAction = null;
        if (action != null && action.signal() != null) action.signal().cancel();
    }

    private void requestCredential(int request) {
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        Intent credential = keyguard.createConfirmDeviceCredentialIntent("剪存", "驗證裝置鎖定憑證");
        if (credential == null) {
            toast("請先在 Android 系統設定中啟用螢幕鎖定。");
            return;
        }
        startActivityForResult(credential, request);
    }

    private void mutate(Callable<Void> action, String success) {
        mutate(action, success, () -> {});
    }

    private void mutate(Callable<Void> action, String success, Runnable afterSave) {
        run(() -> {
            action.call();
            return snapshot();
        }, snapshot -> {
            applySnapshot(snapshot);
            toast(success);
            afterSave.run();
            resumePrivateAction();
            consumeImport();
        }, null);
    }

    void saveColumnManagement(ClipBoard expected, ClipBoard updated, Runnable done, Runnable failure) {
        run(() -> {
            vault.applyColumnManagement(expected, updated);
            return snapshot();
        }, next -> {
            applySnapshot(next);
            done.run();
        }, failure);
    }

    boolean canAct() {
        return resumed && !locked && !busy;
    }

    void copyArticle(String title, Article.Copied article, boolean sensitive) {
        try {
            ClipData clip = ClipData.newPlainText(title, article.body());
            writeClipboard(clip, sensitive, article);
            if (Build.VERSION.SDK_INT < 33) toast("已複製文章文字。");
        } catch (RuntimeException error) {
            toast("文章過長，請改用匯出。");
        }
    }

    private void writeClipboard(ClipData clip, boolean sensitive, Article.Copied article) {
        clipboardReceipt = null;
        copiedArticle = null;
        boolean track = sensitive || article != null;
        String token = track ? java.util.UUID.randomUUID().toString() : "";
        if (track) {
            PersistableBundle options = new PersistableBundle();
            if (sensitive) options.putBoolean(SENSITIVE, true);
            options.putString(VERIFIED_COPY, token);
            clip.getDescription().setExtras(options);
        }
        clipboard.setPrimaryClip(clip);
        if (!track) return;

        // A platform timestamp ties the receipt to this write even if an app reuses the extras.
        try {
            ClipDescription stored = clipboard.getPrimaryClipDescription();
            PersistableBundle extras = stored == null ? null : stored.getExtras();
            if (extras != null && token.equals(extras.getString(VERIFIED_COPY))) {
                ClipData.Item item = clip.getItemAt(0);
                ClipboardReceipt receipt = new ClipboardReceipt(token, stored.getTimestamp(), clipboardText(item), item.getUri());
                if (sensitive) clipboardReceipt = receipt;
                if (article != null) copiedArticle = new ArticleClipboard(receipt, article, sensitive);
            }
        } catch (RuntimeException ignored) {
            // The system already holds the sensitive clip; it can still be captured as private.
        }
    }

    <T> void runForeground(Callable<T> operation, Consumer<T> done) {
        runForeground(operation, done, null);
    }

    <T> void runForeground(Callable<T> operation, Consumer<T> done, Runnable failure) {
        int visibleVersion = foregroundVersion;
        run(operation, result -> {
            if (resumed && visibleVersion == foregroundVersion) done.accept(result);
        }, failure);
    }

    <T> void run(Callable<T> operation, Consumer<T> done, Runnable failure) {
        if (busy || locked) return;
        busy = true;
        int version = screenVersion;
        WORK.execute(() -> {
            try {
                T result = operation.call();
                runOnUiThread(() -> {
                    if (version != screenVersion || isDestroyed()) return;
                    busy = false;
                    done.accept(result);
                    resumePrivateAction();
                    workspace.resumeExport();
                    backups.resume();
                    if (pendingShare != null && workspace.active()) consumeImport();
                });
            } catch (Exception error) {
                String message = error instanceof Vault.Limit ? error.getMessage() : "操作失敗，請重試。";
                runOnUiThread(() -> {
                    if (version != screenVersion || isDestroyed()) return;
                    busy = false;
                    toast(message);
                    if (failure != null) failure.run();
                    resumePrivateAction();
                    workspace.resumeExport();
                    backups.resume();
                    if (pendingShare != null && workspace.active()) consumeImport();
                });
            }
        });
    }

    void confirm(String title, String message, String action, Runnable task) {
        confirm(title, message, action, task, false);
    }

    void confirm(String title, String message, String action, Runnable task, boolean sensitive) {
        show(new AlertDialog.Builder(this).setTitle(title).setMessage(message)
                .setNegativeButton("取消", null).setPositiveButton(action, (d, which) -> task.run()));
        privateDialog = sensitive;
    }

    AlertDialog show(AlertDialog.Builder builder) {
        return show(builder, false, () -> {});
    }

    AlertDialog show(AlertDialog.Builder builder, boolean sensitive, Runnable cleanup) {
        localMedia.stop();
        dismissDialog();
        AlertDialog shown = builder.create();
        shown.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog = shown;
        privateDialog = sensitive;
        shown.setOnDismissListener(ignored -> {
            cleanup.run();
            if (dialog == shown) {
                boolean wasEditing = editingDialog;
                dismissOverlay();
                dialog = null;
                privateDialog = false;
                boolean wasKept = keepDialog;
                editingDialog = false;
                saveBeforeBackground = null;
                keepDialog = false;
                if (wasEditing || wasKept) consumeImport();
            }
        });
        shown.show();
        return shown;
    }

    AlertDialog show(AlertDialog.Builder builder, boolean sensitive) {
        return show(builder, sensitive, () -> {});
    }

    void protectDialog(AlertDialog shown) {
        if (dialog == shown) privateDialog = true;
    }

    void keepPreviewWhileBackgrounded() {
        keepDialog = true;
    }

    void keepEditorWhileBackgrounded(Runnable save) {
        editingDialog = true;
        saveBeforeBackground = save;
    }

    void showAbove(AlertDialog confirmation) {
        dismissOverlay();
        overlay = confirmation;
        confirmation.setOnDismissListener(ignored -> {
            if (overlay == confirmation) overlay = null;
        });
        confirmation.show();
    }

    private void dismissOverlay() {
        if (overlay != null) overlay.dismiss();
        overlay = null;
    }

    void dismissDialog() {
        dismissOverlay();
        if (dialog != null) dialog.dismiss();
        dialog = null;
        privateDialog = false;
        editingDialog = false;
        saveBeforeBackground = null;
        keepDialog = false;
    }

    EditText edit(String hint, int limit, boolean multiline) {
        EditText input = new EditText(this);
        configureEdit(input, hint, limit, multiline);
        return input;
    }

    void configureEdit(EditText input, String hint, int limit, boolean multiline) {
        input.setHint(hint);
        input.setTextColor(ink);
        input.setHintTextColor(muted);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        if (multiline) {
            input.setMinLines(3);
            input.setMaxLines(6);
            input.setGravity(Gravity.TOP);
        }
    }

    CheckBox checkbox(String label, boolean checked) {
        CheckBox check = new CheckBox(this);
        check.setText(label);
        check.setChecked(checked);
        check.setMinHeight(dp(48));
        return check;
    }

    LinearLayout dialogBody() {
        LinearLayout body = column();
        body.setPadding(dp(22), dp(8), dp(22), dp(4));
        return body;
    }

    LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    LinearLayout row() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    Button button(String label, int background, int foreground, Runnable action) {
        Button view = new Button(this);
        view.setText(label);
        view.setAllCaps(false);
        view.setTextSize(14);
        view.setTextColor(foreground);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setMinHeight(dp(48));
        view.setMinimumHeight(dp(48));
        view.setMinWidth(0);
        view.setMinimumWidth(0);
        view.setPadding(dp(12), 0, dp(12), 0);
        view.setStateListAnimator(null);
        view.setBackground(buttonBackground(background, 13));
        view.setOnClickListener(ignored -> action.run());
        return view;
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    GradientDrawable panel(int radius) {
        GradientDrawable drawable = shape(surface, radius);
        drawable.setStroke(dp(1), outline);
        return drawable;
    }

    private ImageView iconBadge(int resource, int size) {
        ImageView icon = new ImageView(this);
        icon.setImageResource(resource);
        icon.setImageTintList(ColorStateList.valueOf(accent));
        icon.setBackground(shape(surfaceSoft, 10));
        int inset = dp((size - 22) / 2);
        icon.setPadding(inset, inset, inset, inset);
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return icon;
    }

    private Button actionButton(String label, int resource, Runnable action) {
        Button view = button(label, surface, ink, action);
        view.setTextSize(12);
        view.setMinimumWidth(dp(48));
        view.setMinWidth(dp(48));
        view.setPadding(0, dp(5), 0, dp(5));
        Drawable symbol = getDrawable(resource).mutate();
        symbol.setTint(accent);
        symbol.setBounds(0, 0, dp(19), dp(19));
        view.setCompoundDrawablesRelative(null, symbol, null, null);
        view.setCompoundDrawablePadding(dp(2));
        view.setLayoutParams(new LinearLayout.LayoutParams(0, dp(52), 1));
        return view;
    }

    ImageButton iconButton(int resource, String label, Runnable action) {
        ImageButton button = new ImageButton(this);
        button.setImageResource(resource);
        button.setImageTintList(ColorStateList.valueOf(accent));
        button.setBackground(buttonBackground(Color.TRANSPARENT, 12));
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        button.setContentDescription(label);
        button.setTooltipText(label);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    ImageButton filledIconButton(int resource, String label, Runnable action) {
        ImageButton button = iconButton(resource, label, action);
        button.setImageTintList(ColorStateList.valueOf(onAccent));
        button.setBackground(new android.graphics.drawable.InsetDrawable(buttonBackground(accent, 14), dp(4)));
        return button;
    }

    private RippleDrawable buttonBackground(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(color == accent ? 0x36000000 : ripple),
                shape(color, radius), color == Color.TRANSPARENT ? shape(Color.WHITE, radius) : null);
    }

    LinearLayout.LayoutParams margins(int width, int height, int top, int bottom) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(width, height);
        layout.topMargin = dp(top);
        layout.bottomMargin = dp(bottom);
        return layout;
    }

    void toast(String message) {
        if (resumed) Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
