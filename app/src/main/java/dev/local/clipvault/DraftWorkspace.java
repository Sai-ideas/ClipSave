package dev.local.clipvault;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.StaticLayout;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

final class DraftWorkspace {
    static final int EXPORT_REQUEST = 14;
    private static final int BLOCK_SPACING = 10;
    private static final String INSERT_AT_START = "insert_at_start";

    private final MainActivity activity;
    private final Vault vault;
    private final SharedPreferences preferences;
    private final int ink, muted, accent, surfaceSoft, danger;
    private boolean active;
    private boolean reloadShelf;
    private Draft current;
    private Export export;
    private Opened savedMarkdown;
    private LinearLayout page;
    private LinearLayout editorBar;
    private final CardSelection selection = new CardSelection();
    private boolean reading;
    private final CardImages draftImages;
    private Set<String> sourceDifferences = Collections.emptySet();
    private Position remembered;
    private record Position(String draftId, int scrollY) {}
    private record Opened(Draft draft, Set<String> sourceDifferences) {}
    private record Export(String id, long updatedAt, boolean sensitive, Article.ZipFormat format, Uri location) {}
    private record DeleteTarget(Draft draft, List<Draft> shelf, Set<String> files) {}

    DraftWorkspace(MainActivity activity, Vault vault) {
        this.activity = activity;
        this.vault = vault;
        draftImages = new CardImages(activity);
        preferences = activity.getSharedPreferences("pinbao", android.content.Context.MODE_PRIVATE);
        ink = activity.getColor(R.color.vault_text);
        muted = activity.getColor(R.color.vault_secondary_text);
        accent = activity.getColor(R.color.vault_accent);
        surfaceSoft = activity.getColor(R.color.vault_surface_soft);
        danger = activity.getColor(R.color.vault_danger);
    }

    boolean active() { return active; }

    void deactivate() {
        active = false;
        current = null;
        page = null;
        editorBar = null;
        reloadShelf = false;
        resetEditorMode();
    }

    void hidePrivateDraft() {
        if (current == null || !current.sensitive()) return;
        current = null;
        renderShelf(Collections.emptyList(), "讀取中…");
        reloadShelf = true;
    }

    void resumeShelf() {
        if (active && reloadShelf && activity.canAct()) openShelf();
    }

    void resumeMarkdownSave() {
        if (savedMarkdown == null || !activity.canAct()) return;
        Opened saved = savedMarkdown;
        savedMarkdown = null;
        if (current != null && current.id().equals(saved.draft().id())) renderDraft(saved);
    }

    boolean goBack() {
        if (!active) return false;
        if (current != null && selection.active()) {
            if (activity.canAct()) {
                selection.exit();
                renderDraft(current);
            }
        } else if (current != null) openShelf();
        else activity.openClips();
        return true;
    }

    void switchToClips() {
        remembered = current == null ? null : new Position(current.id(),
                ((ScrollView) page.getParent()).getScrollY());
        activity.openClips();
    }

    void switchToPinbao() {
        Position position = remembered;
        if (position == null) {
            openShelf();
            return;
        }
        activity.runForeground(() -> {
            for (Draft draft : vault.drafts()) {
                if (draft.id().equals(position.draftId())) return draft;
            }
            return null;
        }, draft -> {
            if (draft == null) openShelf();
            else open(draft, position);
        });
    }

    void openShelf() {
        if (!activity.canAct()) return;
        remembered = null;
        reloadShelf = false;
        renderShelf(Collections.emptyList(), "讀取中…");
        activity.run(vault::drafts, drafts -> renderShelf(drafts, "還沒有拼報。"),
                () -> renderShelf(Collections.emptyList(), "無法讀取拼報，請返回後重試。"));
    }

    private void renderShelf(List<Draft> drafts, String empty) {
        current = null;
        editorBar = null;
        resetEditorMode();
        active = true;
        page = activity.newPage(null, true);
        TextView heading = activity.text("拼報", 26, ink, true);
        heading.setAccessibilityHeading(true);
        page.addView(heading);
        add(largeButton("新增拼報", () -> editText("新增拼報", "輸入拼報標題", "", Draft.MAX_TITLE,
                false, title -> activity.runForeground(() -> vault.createDraft(title), this::renderDraft))), 12);
        if (drafts.isEmpty()) {
            add(activity.text(empty, 15, muted, false), 16);
            return;
        }
        for (Draft draft : drafts) {
            LinearLayout item = panel();
            item.addView(activity.text(draft.title(), 18, ink, true));
            item.addView(activity.text(draft.sensitive() ? "私密 · 驗證後開啟" : draft.blocks().size() + " 個區塊",
                    13, muted, false));
            LinearLayout actions = activity.row();
            addAction(actions, "開啟", () -> open(draft));
            addDeleteAction(actions, draft);
            item.addView(actions, activity.margins(-1, -2, 5, 0));
            add(item, 10);
        }
    }

    private void open(Draft draft) {
        open(draft, null);
    }

    private void open(Draft draft, Position position) {
        activity.authorize(draft.sensitive(), "開啟私密拼報",
                () -> activity.runForeground(() -> {
                    Draft stored = vault.draft(draft.id());
                    if (stored.sensitive() && !draft.sensitive()) throw new Vault.Limit("請重新開啟私密拼報。");
                    return editorData(stored);
                }, opened -> renderDraft(opened, position)));
    }

    void pickDraft(Vault.Entry entry) {
        if (!activity.canAct()) return;
        activity.runForeground(vault::drafts, drafts -> {
            if (drafts.isEmpty()) {
                activity.confirm("還沒有拼報", "先建立一份拼報，再插入這張卡片。", "前往拼報", this::openShelf);
                return;
            }
            activity.show(new AlertDialog.Builder(activity).setTitle("加入拼報")
                    .setItems(drafts.stream().map(DraftWorkspace::displayName).toArray(String[]::new),
                            (dialog, which) -> insert(drafts.get(which), Collections.singletonList(entry), true))
                    .setNegativeButton("取消", null));
        });
    }

    private record ClipChoices(List<Vault.Entry> entries, ClipBoard board) {}

    private void pickClip(Draft draft) {
        int remaining = Draft.MAX_BLOCKS - draft.blocks().size();
        if (remaining <= 0) {
            activity.toast("每份拼報最多 " + Draft.MAX_BLOCKS + " 個區塊。");
            return;
        }
        activity.runForeground(() -> {
            ArrayList<Vault.Entry> entries = new ArrayList<>();
            for (Vault.Entry entry : vault.list()) if (entry.canAddToPinbao()) entries.add(entry);
            return new ClipChoices(entries, vault.board());
        }, choices -> {
            if (choices.entries().isEmpty()) {
                activity.toast("先收錄文字、網址或圖片，再插入拼報。");
                return;
            }
            showClipSelection(draft, choices, remaining);
        });
    }

    private void showClipSelection(Draft draft, ClipChoices choices, int remaining) {
        DraftSheet sheet = new DraftSheet(activity, "插入剪輯", "插入 0 筆", draft.sensitive());
        Map<String, Vault.Entry> selection = new LinkedHashMap<>();
        List<Vault.Entry> visible = new ArrayList<>(choices.entries());
        List<ClipBoard.Column> columns = choices.board().columns();
        List<String> labels = new ArrayList<>(List.of("全部欄位"));
        for (ClipBoard.Column column : columns) labels.add(column.name());
        Spinner filter = new Spinner(activity, Spinner.MODE_DROPDOWN);
        filter.setContentDescription("插入剪輯欄位");
        filter.setMinimumHeight(activity.dp(48));
        ArrayAdapter<String> filters = new ArrayAdapter<>(activity, android.R.layout.simple_spinner_item, labels);
        filters.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        filter.setAdapter(filters);
        sheet.body.addView(filter, activity.margins(-1, -2, 0, 6));

        TextView empty = activity.text("這個欄位沒有可插入的剪輯。", 15, muted, false);
        empty.setVisibility(View.GONE);
        sheet.body.addView(empty, activity.margins(-1, -2, 8, 0));
        IntFunction<String> heading = index -> {
            Vault.Entry entry = visible.get(index);
            String title = entry.sensitive() ? "私密 · " + entry.displayTitle() : entry.displayTitle();
            int order = 1;
            for (String id : selection.keySet()) {
                if (id.equals(entry.id())) return order + " · " + title;
                order++;
            }
            return title;
        };
        ListView list = pickerCards(visible::size, heading, index -> {
            Vault.Entry entry = visible.get(index);
            return entry.sensitive() || entry.image() || entry.content().equals(entry.displayTitle()) ? null : entry.content();
        }, index -> selection.containsKey(visible.get(index).id()));
        sheet.body.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        filter.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int index, long id) {
                visible.clear();
                for (Vault.Entry entry : choices.entries()) {
                    if (index == 0 || choices.board().columnOf(entry.id()).equals(columns.get(index - 1).id())) {
                        visible.add(entry);
                    }
                }
                ((BaseAdapter) list.getAdapter()).notifyDataSetChanged();
                list.setSelection(0);
                empty.setVisibility(visible.isEmpty() ? View.VISIBLE : View.GONE);
            }

            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });

        Button insert = sheet.apply;
        insert.setEnabled(false);
        list.setOnItemClickListener((parent, row, index, id) -> {
            Vault.Entry entry = visible.get(index);
            if (selection.remove(entry.id()) == null) selection.put(entry.id(), entry);
            ((BaseAdapter) list.getAdapter()).notifyDataSetChanged();
            int count = selection.size();
            insert.setText(count > remaining ? "最多可插入 " + remaining + " 筆" : "插入 " + count + " 筆");
            insert.setEnabled(count > 0 && count <= remaining);
        });
        insert.setOnClickListener(view -> {
            if (!activity.canAct() || !insert.isEnabled()) return;
            sheet.dismiss();
            insert(draft, new ArrayList<>(selection.values()), false);
        });
    }

    private record PickerRow(LinearLayout frame, LinearLayout card, TextView title, TextView subtitle) {}

    private ListView pickerCards(IntSupplier count, IntFunction<String> titles, IntFunction<String> subtitles,
                                 java.util.function.IntPredicate selected) {
        ListView list = new ListView(activity);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return count.getAsInt(); }
            @Override public Object getItem(int index) { return titles.apply(index); }
            @Override public long getItemId(int index) { return index; }

            @Override public View getView(int index, View recycled, ViewGroup parent) {
                PickerRow row;
                if (recycled == null) {
                    LinearLayout frame = activity.column();
                    frame.setPadding(0, 0, 0, activity.dp(6));
                    LinearLayout card = panel();
                    card.setMinimumHeight(activity.dp(48));
                    TextView title = activity.text("", 15, ink, true);
                    title.setMaxLines(1);
                    title.setEllipsize(TextUtils.TruncateAt.END);
                    TextView subtitle = activity.text("", 15, muted, false);
                    subtitle.setMaxLines(3);
                    subtitle.setEllipsize(TextUtils.TruncateAt.END);
                    card.addView(title);
                    card.addView(subtitle, activity.margins(-1, -2, 4, 0));
                    frame.addView(card);
                    row = new PickerRow(frame, card, title, subtitle);
                    frame.setTag(row);
                } else row = (PickerRow) recycled.getTag();
                boolean checked = selected.test(index);
                row.title().setText(titles.apply(index));
                String subtitle = subtitles.apply(index);
                row.subtitle().setText(subtitle);
                row.subtitle().setVisibility(subtitle == null ? View.GONE : View.VISIBLE);
                GradientDrawable surface = activity.panel(17);
                if (checked) {
                    surface.setColor(surfaceSoft);
                    surface.setStroke(activity.dp(1), accent);
                }
                row.card().setBackground(surface);
                row.frame().setSelected(checked);
                return row.frame();
            }
        });
        return list;
    }

    private void insert(Draft draft, List<Vault.Entry> selected, boolean fromClips) {
        boolean sensitive = draft.sensitive() || selected.stream().anyMatch(Vault.Entry::sensitive);
        ArrayList<String> ids = new ArrayList<>(selected.size());
        for (Vault.Entry entry : selected) ids.add(entry.id());
        boolean atStart = insertAtStart();
        activity.authorize(sensitive, "插入私密剪輯", () -> {
            if (fromClips) {
                activity.runForeground(() -> vault.addDraftClips(draft.id(), ids, sensitive, atStart),
                        saved -> activity.toast("已加入拼報"));
                return;
            }
            activity.runForeground(() ->
                    editorData(vault.addDraftClips(draft.id(), ids, sensitive, atStart)), this::renderDraft);
        });
    }

    private Opened editorData(Draft draft) throws Exception {
        return new Opened(draft, vault.draftSourceDifferences(draft));
    }

    private void renderDraft(Opened opened) {
        renderDraft(opened, null);
    }

    private void renderDraft(Opened opened, Position position) {
        renderDraft(opened.draft(), position, opened.sourceDifferences(), false);
    }

    private void renderDraft(Draft draft) {
        renderDraft(draft, null, null, false);
    }

    private void renderDraft(Draft draft, Position position, Set<String> differences,
                             boolean keepPreview) {
        savedMarkdown = null;
        activity.localMedia.stop();
        boolean sameDraft = active && current != null && current.id().equals(draft.id()) && page != null;
        int offset = position != null ? position.scrollY()
                : sameDraft ? ((ScrollView) page.getParent()).getScrollY() : 0;
        if (!sameDraft) {
            resetEditorMode();
            reading = preferences.getBoolean(modeKey(draft), false);
        } else {
            draftImages.reset();
        }
        if (differences != null) sourceDifferences = differences;
        active = true;
        reloadShelf = false;
        current = draft;
        if (sameDraft) {
            activity.linkPreviews.clearCards();
            if (!keepPreview) activity.dismissDialog();
            editorBar.removeAllViews();
            page.removeAllViews();
        } else {
            editorBar = activity.toolbarContainer();
            page = activity.newPage(editorBar, true);
        }
        bindEditorToolbar(draft);
        ScrollView scroll = (ScrollView) page.getParent();
        scroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> loadVisiblePreviews());
        if (draft.blocks().isEmpty()) {
            add(activity.text("插入素材或寫一段文字開始。", 15, muted, false), 16);
        } else {
            renderCards(draft, scroll);
        }
        scroll.post(() -> {
            if (offset > 0) scroll.scrollTo(0, offset);
            loadVisiblePreviews();
        });
    }

    private void bindEditorToolbar(Draft draft) {
        LinearLayout header = activity.row();
        header.setMinimumHeight(activity.dp(48));
        LinearLayout identity = activity.column();
        TextView title = activity.text(draft.title(), 20, ink, true);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setAccessibilityHeading(true);
        identity.addView(title);
        if (draft.sensitive()) {
            String detail = draft.containsPrivateBlocks() ? "受私密卡片保護" : "已開啟手動保護";
            TextView privacy = activity.text(detail, 12, muted, false);
            privacy.setMaxLines(1);
            privacy.setEllipsize(TextUtils.TruncateAt.END);
            identity.addView(privacy);
        }
        LinearLayout.LayoutParams identityLayout = new LinearLayout.LayoutParams(0, -2, 1);
        identityLayout.setMarginStart(activity.dp(8));
        header.addView(identity, identityLayout);
        Button back = activity.toolbarControl("清單", "返回拼報清單", this::goBack);
        back.setSingleLine(true);
        header.addView(back);
        Button options = activity.toolbarControl("設定", "拼報設定", () -> editorOptions(draft));
        options.setSingleLine(true);
        options.setEnabled(!selection.active());
        header.addView(options);
        editorBar.addView(header);

        LinearLayout actions = activity.row();
        if (!selection.active()) {
            activity.addToolbarAction(actions, "插入", "插入剪輯", 1, () -> pickClip(draft));
            activity.addToolbarAction(actions, "新增", "新增區塊", 1, () -> chooseBlockKind(draft));
            String label = reading ? "詳細" : "精簡";
            Button mode = activity.addToolbarAction(actions, label, "切換為" + label + "模式", 1,
                    () -> toggleReading(draft));
            mode.setSelected(reading);
            if (reading) mode.setTextColor(accent);
            activity.addToolbarAction(actions, "預覽", "預覽全文", 1, () -> preview(draft));
            activity.addToolbarAction(actions, "複製", "複製全文", 1, () -> copy(draft));
            activity.addToolbarAction(actions, "匯出", "匯出 ZIP", 1, () -> export(draft));
        } else {
            Button group = activity.toolbarControl("串聯", "串聯選取卡片", () -> createGroup(draft));
            group.setEnabled(draft.canGroup(selection.snapshot()));
            List<String> available = new ArrayList<>();
            for (Draft.Block block : draft.blocks()) available.add(block.id());
            actions = activity.selectionToolbar(selection, available, () -> renderDraft(draft),
                    () -> deleteSelected(draft), group);
        }
        addEditorActions(actions);
    }

    private void addEditorActions(LinearLayout actions) {
        // Let labels retain their font size on narrow screens and keep the row height stable between modes.
        float totalWeight = 0;
        float widthPerWeight = 0;
        for (int i = 0; i < actions.getChildCount(); i++) {
            TextView control = (TextView) actions.getChildAt(i);
            control.setSingleLine(true);
            float weight = ((LinearLayout.LayoutParams) control.getLayoutParams()).weight;
            float labelWidth = control.getPaint().measureText(control.getText().toString())
                    + control.getPaddingLeft() + control.getPaddingRight() + activity.dp(control instanceof Button ? 2 : 8);
            float minimum = control instanceof Button ? activity.dp(48) : 0;
            widthPerWeight = Math.max(widthPerWeight, Math.max(minimum, labelWidth) / weight);
            totalWeight += weight;
        }
        actions.setMinimumWidth((int) Math.ceil(widthPerWeight * totalWeight));
        var font = activity.text("", 14, ink, true).getPaint().getFontMetrics();
        int height = Math.max(activity.dp(48), (int) Math.ceil(font.bottom - font.top) + activity.dp(12));
        HorizontalScrollView strip = new HorizontalScrollView(activity);
        strip.setFillViewport(true);
        strip.setHorizontalScrollBarEnabled(false);
        strip.addView(actions, new HorizontalScrollView.LayoutParams(-2, -1));
        editorBar.addView(strip, new LinearLayout.LayoutParams(-1, height));
    }

    private void editorOptions(Draft draft) {
        String lock = draft.manualLock() ? "關閉手動保護" : "開啟手動保護";
        String status = draft.containsPrivateBlocks() ? "私密卡片會維持保護"
                : draft.manualLock() ? "開啟拼報時需要驗證" : "目前可直接開啟";
        String placement = insertAtStart() ? "最前面" : "最後面";
        activity.show(new AlertDialog.Builder(activity).setTitle("拼報設定 · " + status)
                .setItems(new String[]{lock, "重新命名", "插入／新增位置 · " + placement, "刪除拼報"},
                        (dialog, which) -> {
                            switch (which) {
                                case 0 -> toggleManualLock(draft);
                                case 1 -> editText("重新命名", "輸入拼報標題", draft.title(), Draft.MAX_TITLE,
                                        false, title -> update(draft, title, draft.blocks()));
                                case 2 -> chooseInsertionPosition();
                                case 3 -> requestDelete(draft);
                                default -> {}
                            }
                        }).setNegativeButton("取消", null));
    }

    private boolean insertAtStart() {
        return preferences.getBoolean(INSERT_AT_START, false);
    }

    private void chooseInsertionPosition() {
        activity.show(new AlertDialog.Builder(activity).setTitle("插入／新增位置")
                .setSingleChoiceItems(new String[]{"最前面", "最後面"}, insertAtStart() ? 0 : 1, (dialog, which) -> {
                    preferences.edit().putBoolean(INSERT_AT_START, which == 0).apply();
                    dialog.dismiss();
                }).setNegativeButton("取消", null));
    }

    private void toggleManualLock(Draft draft) {
        boolean enable = !draft.manualLock();
        String label = enable ? "開啟手動保護" : "關閉手動保護";
        activity.authorize(true, label, () -> saveDraft(draft, draft.withManualLock(enable)));
    }

    private static String modeKey(Draft draft) {
        return "compact_" + draft.id();
    }

    private void toggleReading(Draft draft) {
        reading = !reading;
        preferences.edit().putBoolean(modeKey(draft), reading).apply();
        renderDraft(draft);
    }

    void loadVisiblePreviews() {
        activity.localMedia.checkVisibility();
        if (current != null) draftImages.loadVisible();
        activity.linkPreviews.loadVisible();
    }

    private void resetEditorMode() {
        savedMarkdown = null;
        reading = false;
        draftImages.clear();
        sourceDifferences = Collections.emptySet();
        selection.exit();
    }

    private void renderCards(Draft draft, ScrollView scroll) {
        List<Draft.Section> sections = draft.sections();
        DraftReorder.routeEvents(scroll);
        BiConsumer<Integer, Integer> move =
                (from, to) -> saveDraft(draft, draft.moveSection(from, to));
        DraftReorder reorder = new DraftReorder(scroll, page, activity::canAct, move,
                activity.dp(BLOCK_SPACING), accent);
        for (int index = 0; index < sections.size(); index++) {
            int position = index;
            Draft.Section section = sections.get(index);
            Runnable order = () -> showOrder(position, sections.size(), to -> move.accept(position, to));
            View item = section.group() == null
                    ? blockCard(draft, section.start(), reorder, order)
                    : groupCard(draft, section, scroll, reorder, order);
            add(item, BLOCK_SPACING);
        }
    }

    private View groupCard(Draft draft, Draft.Section section, ScrollView scroll,
                           DraftReorder outer, Runnable order) {
        Draft.Group group = section.group();
        LinearLayout container = activity.column();
        container.setBackground(GroupColors.frame(activity, group.color()));
        container.setPadding(activity.dp(8), activity.dp(6), activity.dp(8), activity.dp(8));

        boolean editing = !reading && !selection.active();
        Runnable toggleFold = () -> saveDraft(draft, draft.toggleGroup(group));
        Runnable toggleGroup = () -> {
            if (!activity.canAct()) return;
            selection.toggleGroup(group.members());
            renderDraft(draft);
        };
        int selected = selection.count(group.members());
        boolean allSelected = selected == group.members().size();
        String groupStatus = allSelected ? "全選" : selected == 0 ? "未選" : "部分選取";
        Button groupSelection = activity.toolbarControl(groupStatus,
                group.title() + "，" + groupStatus + "，" + (allSelected ? "取消整組選取" : "選取整組"), toggleGroup);
        groupSelection.setSelected(allSelected);
        if (!reading) {
            LinearLayout header = activity.row();
            Button title = dragTitle(group.title(), "排序串聯 " + group.title() + "，拖曳可移動整組", order);
            title.setEnabled(editing);
            header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            if (editing) {
                outer.addCard(container, title);
                header.addView(foldButton(!group.collapsed(), "串聯 " + group.title(), toggleFold));
                header.addView(activity.toolbarControl("選項", "串聯選項 " + group.title(), () -> groupOptions(draft, group)));
            }
            if (selection.active()) header.addView(groupSelection);
            container.addView(header);
        } else if (selection.active()) {
            container.addView(groupSelection);
        }
        if (!reading && group.collapsed()) {
            if (selection.active()) {
                container.addView(activity.text("已選 " + selected + "／" + group.members().size() + " 張", 13, accent, true));
            }
            return container;
        }

        LinearLayout items = activity.column();
        items.setPadding(0, 0, 0, activity.dp(BLOCK_SPACING));
        DraftReorder inner = new DraftReorder(scroll, items, activity::canAct,
                (from, to) -> saveDraft(draft, draft.moveInside(section, from, to)),
                activity.dp(BLOCK_SPACING), accent);
        int count = section.end() - section.start();
        for (int index = 0; index < count; index++) {
            int from = index;
            View item = blockCard(draft, section.start() + index, inner, () ->
                    showOrder(from, count, to -> saveDraft(draft, draft.moveInside(section, from, to))));
            items.addView(item, activity.margins(-1, -2, BLOCK_SPACING, 0));
        }
        container.addView(items);
        return container;
    }

    private void toggleSelected(Draft draft, String id) {
        if (!activity.canAct()) return;
        selection.toggle(id);
        renderDraft(draft);
    }

    private void deleteSelected(Draft draft) {
        removeBlocks(draft, selection.snapshot());
    }

    private void removeBlocks(Draft draft, Set<String> selected) {
        if (selected.isEmpty()) return;
        boolean secure = draft.manualLock() || draft.blocks().stream()
                .anyMatch(block -> selected.contains(block.id()) && block.sensitive());
        activity.runForeground(() -> vault.lastAttachments(Set.of(), draft, selected), files ->
                activity.confirmCardDeletion(selected.size(), "所選卡片會從這份拼報移除，來源剪輯會保留。"
                                + MainActivity.attachmentDeletionNotice(files), () ->
                        activity.authorize(secure, "驗證後刪除私密卡片", () -> activity.runForeground(
                                () -> editorData(vault.removeDraftBlocks(draft, selected, secure, files)), stored -> {
                                    selection.exit();
                                    if (current != null && current.id().equals(draft.id())) renderDraft(stored);
                                    else if (active) openShelf();
                                })), draft.sensitive()));
    }

    private void createGroup(Draft draft) {
        Set<String> selected = selection.snapshot();
        if (!draft.canGroup(selected)) return;
        editText("建立串聯", "串聯標題", "串聯", Draft.MAX_TITLE, false,
                title -> saveSelectionChange(draft, draft.group(selected, title, 0)));
    }

    private void saveSelectionChange(Draft original, Draft changed) {
        activity.runForeground(() -> editorData(vault.updateDraft(original, changed)), stored -> {
            selection.exit();
            renderDraft(stored);
        });
    }

    private void groupOptions(Draft draft, Draft.Group group) {
        activity.show(new AlertDialog.Builder(activity).setTitle(group.title())
                .setItems(new String[]{"修改標題", "更改顏色", "解除串聯"}, (dialog, which) -> {
                    if (which == 0) {
                        editText("修改串聯標題", "串聯標題", group.title(), Draft.MAX_TITLE, false,
                                title -> saveDraft(draft, draft.updateGroup(group, title, group.color())));
                    } else if (which == 1) {
                        GroupColors.show(activity, group, draft.sensitive(),
                                color -> saveDraft(draft, draft.updateGroup(group, group.title(), color)));
                    } else {
                        saveDraft(draft, draft.ungroup(group));
                    }
                }).setNegativeButton("取消", null));
    }

    private LinearLayout blockCard(Draft draft, int index, DraftReorder reorder, Runnable order) {
        Draft.Block block = draft.blocks().get(index);
        LinearLayout item = panel();
        boolean selecting = selection.active();
        boolean expanded = reading || block.expanded();
        boolean editing = !reading && !selecting;
        boolean selected = selection.contains(block.id());
        item.setSelected(selected);
        Runnable toggleFold = () -> saveDraft(draft, draft.toggleBlock(index));

        Draft.Block.Kind kind = block.kind();
        java.net.URI standalone = kind == Draft.Block.Kind.TEXT || kind == Draft.Block.Kind.WEB
                ? Article.standaloneWebLink(block.content(), block.format()) : null;
        Button fold = null;
        if (!reading || selecting) {
            String type = block.image() ? "圖片" : block.media() ? (block.audio() ? "音訊" : "影片") : block.listStyle() != null ? "清單" : kind.label;
            if (block.format() == TextFormat.MARKDOWN_CARD) type = "Markdown";
            if (standalone != null) type = Article.webCardLabel(standalone);
            LinearLayout header = activity.row();
            Button handle = dragTitle(type, "排序卡片，" + type + "，可拖曳或點按排序", order);
            if (type.equals("影片") || type.equals("網址")) {
                Drawable icon = activity.getDrawable(type.equals("影片") ? R.drawable.ic_video : R.drawable.ic_link).mutate();
                int size = activity.dp(16);
                icon.setBounds(0, 0, size, size);
                icon.setTint(muted);
                handle.setCompoundDrawablesRelative(handle.getCompoundDrawablesRelative()[0], null, icon, null);
            }
            handle.setEnabled(editing);
            header.addView(handle, new LinearLayout.LayoutParams(0, -2, 1));
            if (editing) {
                reorder.addCard(item, handle);
                if (kind != Draft.Block.Kind.DIVIDER) {
                    fold = foldButton(block.expanded(), "內文", toggleFold);
                    header.addView(fold);
                }
                header.addView(activity.toolbarControl("選項", "卡片選項", () -> cardOptions(draft, index)));
            } else {
                Button status = activity.toolbarControl(selected ? "✓ 已選取" : "未選取",
                        selected ? "取消選取卡片" : "選取卡片", () -> toggleSelected(draft, block.id()));
                status.setTextColor(accent);
                status.setSelected(selected);
                header.addView(status);
            }
            item.addView(header);
        }

        if (sourceDifferences.contains(block.id())) {
            Button hint = activity.toolbarControl("與來源不同", "與來源不同",
                    () -> showSourceOptions(draft, index));
            hint.setEnabled(!selecting);
            hint.setTextSize(12);
            hint.setTextColor(accent);
            if (selecting) hint.setAlpha(.6f);
            Drawable icon = activity.getDrawable(R.drawable.ic_source_difference).mutate();
            int size = activity.dp(16);
            icon.setBounds(0, 0, size, size);
            icon.setTint(accent);
            hint.setCompoundDrawablesRelative(icon, null, null, null);
            hint.setCompoundDrawablePadding(activity.dp(4));
            item.addView(hint, activity.margins(-2, -2, 0, 5));
        }

        LinearLayout body = activity.column();
        body.setMinimumHeight(activity.dp(24));
        body.setOnLongClickListener(view -> {
            toggleSelected(draft, block.id());
            return true;
        });
        if (selecting) body.setOnClickListener(view -> toggleSelected(draft, block.id()));

        View content = block.listStyle() == null ? previewBlock(draft, block, expanded)
                : ListCards.preview(activity, block.listItems(), block.listStyle(), expanded, editing,
                        null, selecting ? body::performClick : null,
                        () -> toggleSelected(draft, block.id()),
                        (value, failure) -> replaceBlock(draft, index, value, block.listStyle().format, failure));
        if (content instanceof TextView || content instanceof ImageView) {
            content.setOnLongClickListener(view -> {
                toggleSelected(draft, block.id());
                return true;
            });
            if (selecting) content.setOnClickListener(view -> toggleSelected(draft, block.id()));
        }
        if (!expanded) {
            if (content instanceof TextView text) {
                text.setMaxLines(3);
                text.setEllipsize(TextUtils.TruncateAt.END);
            }
        }
        body.addView(content, activity.margins(-1, -2, 0, 0));
        item.addView(body, activity.margins(-1, -2, reading ? 0 : 4, 0));
        if (!selecting && (kind == Draft.Block.Kind.TEXT || kind == Draft.Block.Kind.WEB)
                && !block.attachment() && LinkPreviewCards.previewUrl(block.content(), block.format()) != null) {
            android.widget.FrameLayout slot = new android.widget.FrameLayout(activity);
            slot.setVisibility(View.GONE);
            item.addView(slot, activity.margins(-1, -2, 6, 0));
            if (draft.sensitive()) {
                item.addView(activity.toolbarControl("預覽內文連結", "預覽私密內文連結", () ->
                        activity.linkPreviews.revealPrivate(slot, block.content(), block.format())));
            } else {
                activity.linkPreviews.bind(slot, block.content(), block.format());
            }
        }
        if (kind != Draft.Block.Kind.DIVIDER && editing) {
            bindFoldAction(content, block, fold);
        }
        return item;
    }

    private Button dragTitle(String title, String description, Runnable action) {
        Button control = activity.toolbarControl(title, description, action);
        control.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        control.setTextSize(15);
        control.setMaxLines(2);
        control.setEllipsize(TextUtils.TruncateAt.END);
        control.setAccessibilityHeading(true);
        Drawable grip = activity.getDrawable(R.drawable.ic_reorder).mutate();
        int size = activity.dp(16);
        grip.setBounds(0, 0, size, size);
        grip.setTint(muted);
        control.setCompoundDrawablesRelative(grip, null, null, null);
        control.setCompoundDrawablePadding(activity.dp(6));
        return control;
    }

    private Button foldButton(boolean expanded, String target, Runnable action) {
        Button control = activity.toolbarControl(expanded ? "▾" : "▸",
                (expanded ? "摺疊" : "展開") + target, action);
        control.setTextSize(20);
        return control;
    }

    private void cardOptions(Draft draft, int index) {
        Draft.Block block = draft.blocks().get(index);
        boolean editable = !block.attachment() && block.kind() != Draft.Block.Kind.DIVIDER;
        String[] labels = editable ? new String[]{"編輯", "刪除"} : new String[]{"刪除"};
        activity.show(new AlertDialog.Builder(activity).setTitle("卡片選項")
                .setItems(labels, (dialog, which) -> {
                    if (editable && which == 0) editBlock(draft, index);
                    else removeBlock(draft, index);
                }).setNegativeButton("取消", null));
    }

    private void showSourceOptions(Draft draft, int index) {
        activity.runForeground(() -> vault.draftSource(draft, index, false), source -> {
            if (source == null) {
                activity.toast("來源剪輯目前無法更新。");
                return;
            }
            activity.show(new AlertDialog.Builder(activity).setTitle("與來源不同")
                    .setItems(new String[]{"從剪輯更新"}, (dialog, which) ->
                            compareSource(draft, index, source.requiresVerification()))
                    .setNegativeButton("取消", null));
        });
    }

    private void compareSource(Draft draft, int index, boolean secure) {
        activity.authorize(secure, "比較來源剪輯",
                () -> activity.runForeground(() -> vault.draftSource(draft, index, secure), source -> {
                    if (source == null || source.content() == null) {
                        activity.toast("來源剪輯目前無法更新。");
                        return;
                    }
                    LinearLayout body = activity.dialogBody();
                    Draft.Block block = draft.blocks().get(index);
                    body.addView(sourceExcerpt("目前拼報", block.content(), block.format()));
                    body.addView(sourceExcerpt("來源剪輯", source.content(), source.format()),
                            activity.margins(-1, -2, 8, 0));
                    ScrollView scroll = new ScrollView(activity);
                    scroll.addView(body);
                    activity.show(new AlertDialog.Builder(activity).setTitle("從剪輯更新").setView(scroll)
                            .setNegativeButton("取消", null)
                            .setPositiveButton("更新卡片", (dialog, which) -> activity.runForeground(
                                    () -> editorData(vault.refreshDraftSource(draft, index, source, secure)),
                                    this::renderDraft)), secure);
                }));
    }

    private View sourceExcerpt(String label, String value, TextFormat format) {
        LinearLayout card = panel();
        card.addView(activity.text(label, 13, accent, true));
        if (!value.isEmpty()) card.addView(activity.text(value, 16, ink, false), activity.margins(-1, -2, 6, 0));
        card.addView(activity.text(format.markdown(value) ? "Markdown" : "純文字", 12, muted, false));
        return card;
    }

    private void bindFoldAction(View content, Draft.Block block, Button fold) {
        fold.setVisibility(View.INVISIBLE);
        content.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left == oldRight - oldLeft) return;
            boolean foldable = block.expanded() || content instanceof ImageView || (block.media() && !block.audio())
                    || (block.listStyle() != null && block.listItems().size() > 3)
                    || exceedsLineLimit(content);
            fold.setVisibility(foldable ? View.VISIBLE : View.INVISIBLE);
        });
    }

    private boolean exceedsLineLimit(View view) {
        if (view instanceof TextView text) {
            int max = text.getMaxLines();
            int width = text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight();
            if (max < 1 || max > 3 || width <= 0) return false;
            CharSequence content = text.getText();
            return StaticLayout.Builder.obtain(content, 0, content.length(), text.getPaint(), width)
                    .setBreakStrategy(text.getBreakStrategy())
                    .setHyphenationFrequency(text.getHyphenationFrequency())
                    .setMaxLines(max + 1).build().getLineCount() > max;
        }
        if (view instanceof LinearLayout list) {
            for (int index = 0; index < list.getChildCount(); index++) {
                if (exceedsLineLimit(list.getChildAt(index))) return true;
            }
        }
        return false;
    }

    private void chooseBlockKind(Draft draft) {
        Draft.Block.Kind[] kinds = {Draft.Block.Kind.TEXT, Draft.Block.Kind.CHECKLIST, Draft.Block.Kind.WEB};
        DraftSheet sheet = new DraftSheet(activity, "新增區塊", null, draft.sensitive());
        ListView list = pickerCards(() -> kinds.length,
                index -> switch (kinds[index]) {
                    case TEXT -> "Markdown";
                    case CHECKLIST -> "清單";
                    case WEB -> "網址";
                    default -> throw new IllegalStateException();
                },
                index -> null, index -> false);
        sheet.body.addView(list, new LinearLayout.LayoutParams(-1, -1));
        list.setOnItemClickListener((parent, row, index, id) -> {
            sheet.dismiss();
            addBlock(draft, kinds[index]);
        });
    }

    private void addBlock(Draft draft, Draft.Block.Kind kind) {
        boolean atStart = insertAtStart();
        BiConsumer<String, TextFormat> save = (text, format) -> saveDraft(draft, draft.withInsertedBlocks(
                List.of(Draft.Block.text(kind.mime, text, format)), atStart));
        switch (kind) {
            case CHECKLIST -> ListCards.edit(activity, "", Checklist.Style.TASKS, draft.sensitive(),
                    (text, style) -> save.accept(text, style.format));
            case WEB -> activity.editCardUrl("", draft.sensitive(), text -> save.accept(text, TextFormat.URL));
            case TEXT -> editMarkdown(draft, Draft.Block.text(kind.mime, "", TextFormat.MARKDOWN_CARD), true);
        }
    }

    private void editBlock(Draft draft, int index) {
        Draft.Block block = draft.blocks().get(index);
        Draft.Block.Kind kind = block.kind();
        BiConsumer<String, TextFormat> save = (text, format) -> replaceBlock(draft, index, text, format, null);
        if (block.listStyle() != null) {
            ListCards.edit(activity, Checklist.render(block.listItems(), true), block.listStyle(), draft.sensitive(),
                    (text, style) -> save.accept(text, style.format));
        } else if (kind == Draft.Block.Kind.WEB) {
            activity.editCardUrl(block.content(), draft.sensitive(), text -> save.accept(text, TextFormat.URL));
        } else if (kind == Draft.Block.Kind.TEXT) {
            editMarkdown(draft, block, false);
        } else {
            editText("編輯區塊", kind.hint, block.content(), Vault.MAX_TEXT, kind.multiline,
                    text -> save.accept(text, block.format()));
        }
    }

    private void editMarkdown(Draft draft, Draft.Block block, boolean inserting) {
        String original = block.content();
        TextFormat format = block.format();
        boolean atStart = inserting && insertAtStart();
        ContentEditor editor = new ContentEditor(activity, "輸入 Markdown 內文", original, Vault.MAX_TEXT, true);
        editor.inlineImages(block.images());
        TextFormat editedFormat = format == TextFormat.MARKDOWN_CARD ? format : TextFormat.MARKDOWN;
        editor.enableReading(() -> {
            String value = editor.input.getText().toString();
            return Article.textMarkdown(value, original.equals(value) ? format : editedFormat);
        }, false);
        editor.show("Markdown", true, draft::sensitive, text -> {
            Draft.Block replacement = block.withText(text, original.equals(text) ? format : editedFormat);
            editor.input.setEnabled(false);
            activity.run(() -> editorData(vault.saveDraftMarkdown(draft.id(), draft.sensitive(), block,
                            replacement, inserting, atStart)), saved -> {
                        if (current == null || !current.id().equals(draft.id())) return;
                        savedMarkdown = saved;
                        resumeMarkdownSave();
                    }, () -> editor.input.setEnabled(true));
        });
    }

    private void replaceBlock(Draft draft, int index, String content, TextFormat format, Runnable failure) {
        ArrayList<Draft.Block> blocks = new ArrayList<>(draft.blocks());
        blocks.set(index, blocks.get(index).withText(content, format));
        activity.runForeground(() -> editorData(vault.updateDraft(draft, draft.withContent(draft.title(), blocks))),
                this::renderDraft, failure);
    }

    private View textBlock(Draft.Block block) {
        Draft.Block.Kind kind = block.kind();
        if (kind == Draft.Block.Kind.DIVIDER) {
            LinearLayout divider = activity.column();
            View line = new View(activity);
            line.setBackgroundColor(muted);
            line.setContentDescription("分隔線");
            divider.addView(line, activity.margins(-1, activity.dp(1), 6, 6));
            return divider;
        }
        boolean heading = kind == Draft.Block.Kind.SUBHEADING || kind == Draft.Block.Kind.TITLE;
        TextView text = activity.text(Article.formatText(block, false),
                kind == Draft.Block.Kind.TITLE ? 22 : heading ? 19 : 16, ink, heading);
        if (kind == Draft.Block.Kind.CODE) text.setTypeface(Typeface.MONOSPACE);
        if (kind == Draft.Block.Kind.QUOTE || kind == Draft.Block.Kind.CODE) {
            text.setBackgroundColor(surfaceSoft);
            text.setPadding(activity.dp(9), activity.dp(6), activity.dp(9), activity.dp(6));
        }
        return text;
    }

    private void showOrder(int index, int count, IntConsumer move) {
        ArrayList<String> labels = new ArrayList<>();
        if (index > 0) labels.add("上移");
        if (index + 1 < count) labels.add("下移");
        if (labels.isEmpty()) return;
        activity.show(new AlertDialog.Builder(activity).setTitle("排序")
                .setItems(labels.toArray(new String[0]), (dialog, option) ->
                        move.accept(index + ("上移".equals(labels.get(option)) ? -1 : 1)))
                .setNegativeButton("取消", null));
    }

    private void removeBlock(Draft draft, int index) {
        removeBlocks(draft, Collections.singleton(draft.blocks().get(index).id()));
    }

    private void addDeleteAction(LinearLayout actions, Draft draft) {
        Button delete = addAction(actions, "刪除拼報", () -> requestDelete(draft));
        delete.setTextColor(danger);
        delete.setContentDescription("刪除拼報 " + displayName(draft));
    }

    private void requestDelete(Draft draft) {
        activity.authorize(draft.sensitive(), "驗證後刪除私密拼報", () -> activity.runForeground(() -> {
            Draft stored = vault.draft(draft.id());
            if (stored.sensitive() && !draft.sensitive()) {
                throw new Vault.Limit("拼報已改為私密，請重新開啟拼報清單。");
            }
            return new DeleteTarget(stored, vault.drafts(), vault.lastAttachments(Set.of(), stored, null));
        }, target -> {
            if (!active) renderShelf(target.shelf(), "還沒有拼報。");
            Draft stored = target.draft();
            activity.confirm("刪除拼報", "將永久刪除「" + stored.title() + "」和其中的區塊。來源剪輯會保留。"
                            + MainActivity.attachmentDeletionNotice(target.files()), "刪除拼報", () -> activity.run(() -> {
                        vault.deleteDraft(stored, target.files());
                        return vault.drafts();
                    }, drafts -> {
                        preferences.edit().remove(modeKey(stored)).apply();
                        renderShelf(drafts, "還沒有拼報。");
                        activity.toast("已刪除拼報。");
                    }, null), stored.sensitive());
        }));
    }

    private void update(Draft draft, String title, List<Draft.Block> blocks) {
        saveDraft(draft, draft.withContent(title, blocks));
    }

    private void saveDraft(Draft original, Draft changed) {
        activity.runForeground(() -> editorData(vault.updateDraft(original, changed)), this::renderDraft);
    }

    private Map<String, Bitmap> loadArticleThumbnails(Draft draft) throws Exception {
        Map<String, Bitmap> images = new HashMap<>();
        for (Draft.Block block : draft.blocks()) {
            if (!block.image() || images.containsKey(block.attachmentId())) continue;
            byte[] bytes;
            try {
                bytes = vault.draftImage(draft, block);
            } catch (IOException | GeneralSecurityException error) {
                continue;
            }
            try {
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
                options.inSampleSize = 1;
                while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 480) {
                    options.inSampleSize *= 2;
                }
                options.inJustDecodeBounds = false;
                images.put(block.attachmentId(), BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options));
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        }
        return images;
    }

    private View previewBlock(Draft draft, Draft.Block block, boolean expanded) {
        if (block.media()) {
            if (selection.active()) return activity.text(block.content(), 16, ink, false);
            ImageView cover = block.audio() || draft.sensitive() ? null : draftImages.bindVideo(draft, block, vault);
            LinearLayout content = activity.column();
            TextView name = activity.text(block.content(), 15, ink, false);
            name.setMaxLines(1);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setOnLongClickListener(view -> { toggleSelected(draft, block.id()); return true; });
            content.addView(name);
            content.addView(activity.localMedia.card(block.audio(), false, cover, expanded ? 144 : 96, slot ->
                    activity.localMedia.play(slot, block.id(), block.audio(), () -> vault.draftMedia(draft, block)),
                    () -> toggleSelected(draft, block.id())));
            return content;
        }
        if (!block.image()) return textBlock(block);
        ImageView view = draftImages.bind(draft, block, vault, expanded);
        if (!selection.active()) view.setOnClickListener(ignored ->
                activity.openImageViewer(draft.sensitive(), () -> activity.decodeViewImage(vault.draftImage(draft, block))));
        return view;
    }

    private void preview(Draft draft) {
        activity.runForeground(() -> new ArticlePreview(Article.preview(draft), articleImages(draft)),
                article -> {
            MarkdownPreview preview = new MarkdownPreview(activity, activity::openLink,
                    (position, checked, complete) -> togglePreviewTask(draft.id(), article.text(),
                            position, checked, complete));
            android.widget.FrameLayout content = ContentEditor.fillHeight(preview.container());
            content.setPadding(activity.dp(18), 0, activity.dp(18), 0);
            AlertDialog dialog = activity.show(new AlertDialog.Builder(activity).setTitle("文章預覽")
                    .setView(content).setPositiveButton("關閉", null), draft.sensitive(), () -> {
                        content.removeView(preview.container());
                        preview.destroy();
                    });
            ContentEditor.fullscreen(activity, dialog);
            if (!draft.sensitive()) activity.keepPreviewWhileBackgrounded();
            preview.render(article.text().source(), article::images, article.text()::canToggle, draft.sensitive());
        });
    }

    private record ArticlePreview(Article.Preview text, Map<String, byte[]> images) {}

    private void togglePreviewTask(String draftId, Article.Preview article, int position, boolean checked,
                                   Consumer<Boolean> complete) {
        Draft draft = current;
        if (!activity.canAct() || draft == null || !draft.id().equals(draftId)) {
            complete.accept(false);
            return;
        }
        Draft changed = article.toggle(draft, position, checked);
        if (changed == draft) {
            complete.accept(true);
            return;
        }
        activity.run(() -> editorData(vault.updateDraft(draft, changed)), saved -> {
            if (current == draft) {
                renderDraft(saved.draft(), null, saved.sourceDifferences(), true);
            }
            complete.accept(true);
        }, () -> complete.accept(false));
    }

    private Map<String, byte[]> articleImages(Draft draft) throws Exception {
        Map<String, Bitmap> bitmaps = loadArticleThumbnails(draft);
        Map<String, String> names = Article.imageNames(draft);
        Map<String, byte[]> result = activity.previewImages(Article.inlineImages(draft));
        for (Map.Entry<String, Bitmap> image : bitmaps.entrySet()) {
            if (image.getValue() == null) continue;
            ByteArrayOutputStream encoded = new ByteArrayOutputStream();
            Bitmap.CompressFormat format = android.os.Build.VERSION.SDK_INT >= 30
                    ? Bitmap.CompressFormat.WEBP_LOSSY : Bitmap.CompressFormat.WEBP;
            if (image.getValue().compress(format, 82, encoded)) {
                result.put(names.get(image.getKey()), encoded.toByteArray());
            }
        }
        return result;
    }

    private void copy(Draft draft) {
        Runnable copy = () -> activity.runForeground(() -> Article.copy(draft),
                article -> activity.copyArticle("剪存文章", article, draft.sensitive()));
        if (draft.sensitive()) {
            activity.confirm("複製私密拼報", "全文會寫入系統剪貼簿，可貼到其他 App。", "複製", copy);
        } else {
            copy.run();
        }
    }

    private void export(Draft draft) {
        Article.ZipFormat[] formats = Article.ZipFormat.values();
        String[] labels = java.util.Arrays.stream(formats).map(format -> format.label).toArray(String[]::new);
        activity.show(new AlertDialog.Builder(activity).setTitle("匯出格式")
                .setItems(labels, (dialog, which) -> export(draft, formats[which]))
                .setNegativeButton("取消", null), draft.sensitive());
    }

    private void export(Draft draft, Article.ZipFormat format) {
        String description = format == Article.ZipFormat.WEB
                ? "解壓後用瀏覽器開啟 index.html，即可閱讀文章及播放本機附件。"
                : "ZIP 內含 article.md 和附件，可解壓後編輯或交給發布平台。";
        if (draft.sensitive()) description += "\n\nZIP 內的私密文章和附件可直接讀取。";
        activity.confirm("匯出" + format.label, description, "選擇位置", () -> {
            if (!activity.canAct() || export != null) return;
            export = new Export(draft.id(), draft.updatedAt(), draft.sensitive(), format, null);
            Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/zip").putExtra(Intent.EXTRA_TITLE, format.filename);
            try {
                activity.startActivityForResult(picker, EXPORT_REQUEST);
            } catch (RuntimeException error) {
                cancelExport();
                activity.toast("無法開啟檔案選擇器。");
            }
        }, draft.sensitive());
    }

    void exportResult(Uri location) {
        if (export == null || location == null || !"content".equals(location.getScheme())) {
            cancelExport();
            return;
        }
        export = new Export(export.id(), export.updatedAt(), export.sensitive(), export.format(), location);
        resumeExport();
    }

    void cancelExport() { export = null; }

    void resumeExport() {
        if (export == null || export.location() == null || !activity.canAct()) return;
        Export selected = export;
        export = null;
        activity.run(() -> {
            Draft draft = vault.draft(selected.id());
            if (draft.updatedAt() != selected.updatedAt() || draft.sensitive() != selected.sensitive()) {
                throw new Vault.Limit("拼報已變更，請重新匯出。");
            }
            try (OutputStream output = activity.getContentResolver().openOutputStream(selected.location(), "wt")) {
                if (output == null) throw new Vault.Limit("無法寫入匯出位置。");
                Article.writeZip(vault, draft, output, selected.format());
            }
            return null;
        }, ignored -> activity.toast("文章已匯出。"), null);
    }

    private static String displayName(Draft draft) {
        return draft.sensitive() ? draft.title() + " · 私密" : draft.title();
    }

    private void editText(String title, String hint, String value, int limit, boolean multiline,
                          Consumer<String> done) {
        editText(title, hint, value, limit, multiline, Function.identity(), done);
    }

    private void editText(String title, String hint, String value, int limit, boolean multiline,
                          Function<String, String> prepare, Consumer<String> done) {
        if (!activity.canAct()) return;
        ContentEditor editor = new ContentEditor(activity, hint, value, limit, multiline);
        editor.show(title, multiline, () -> current != null && current.sensitive(), text -> {
            String prepared;
            try {
                prepared = prepare.apply(multiline ? text : text.trim());
            } catch (IllegalArgumentException error) {
                editor.input.setError(error.getMessage());
                return;
            }
            done.accept(prepared);
        });
    }

    private LinearLayout panel() {
        LinearLayout panel = activity.column();
        panel.setBackground(activity.panel(17));
        panel.setPadding(activity.dp(14), activity.dp(12), activity.dp(14), activity.dp(12));
        return panel;
    }

    private Button button(String label, Runnable task) {
        return activity.button(label, surfaceSoft, accent, () -> {
            if (activity.canAct()) task.run();
        });
    }

    private Button largeButton(String label, Runnable task) {
        return activity.button(label, accent, activity.getColor(R.color.vault_on_accent), () -> {
            if (activity.canAct()) task.run();
        });
    }

    private Button addAction(LinearLayout row, String label, Runnable task) {
        Button action = button(label, task);
        action.setPadding(activity.dp(3), 0, activity.dp(3), 0);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, activity.dp(48), 1);
        if (row.getChildCount() > 0) layout.setMarginStart(activity.dp(5));
        row.addView(action, layout);
        return action;
    }

    private void add(View view, int spacing) {
        page.addView(view, activity.margins(-1, -2, spacing, 0));
    }
}
