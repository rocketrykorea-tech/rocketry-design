// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.offline;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Canvas;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import info.openrocket.core.simulation.FlightDataType;
import info.openrocket.core.startup.Application;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

import rocketry.figure.RocketFigureData;

/**
 * The app's screens. Design: build the rocket step by step, starting from a nose cone. Parts: a
 * full-screen list, and one full-screen page per part. Launch: motor, simulation and plots.
 * ROCKETRY: the company. The design lives on the engine thread; this class shows its snapshots.
 */
public final class DesignActivity extends Activity {
    private static final int OPEN = 1, SAVE = 2, SEED = 42, LIMIT = 8 * 1024 * 1024;
    /** adb shell am start -n rocketry.design.mobile/rocketry.offline.DesignActivity --ez rocketry.selftest true */
    static final String SELF_TEST = "rocketry.selftest", TAG = "RocketryMobile";
    private static final ExecutorService engine = Executors.newSingleThreadExecutor();
    private static boolean initialized;
    private static final int DESIGN = 0, PARTS = 1, LAUNCH = 2, COMPANY = 3;
    /** Building order, as people build in OpenRocket. */
    private static final List<String> STEPS = List.of("nose", "body", "fins", "motor", "recovery");

    private final ScrollView[] pages = new ScrollView[4];
    private final LinearLayout[] pageBoxes = new LinearLayout[4];
    private final Button[] tabs = new Button[4];
    private int tab = DESIGN;
    private boolean keyboard, backRegistered;
    private final android.window.OnBackInvokedCallback goBack = this::goBack;
    private TextView heading, status;
    private android.widget.ProgressBar progress;
    private Button create, open, save, language;
    private LinearLayout footer;
    private final List<View> undoButtons = new ArrayList<>(), redoButtons = new ArrayList<>();

    /** The design being edited; touched only on the engine thread. */
    private DesignSession session;
    /** What the UI shows of {@link #session}. */
    private DesignSession.Snapshot snapshot;
    /** {@code stale}: the results are older than the design; {@code dirty}: changes not saved to a file. */
    private boolean busy, ready, stale, dirty, binding;
    /** Message of a refused value among the edits queued before a calculation or save. */
    private volatile String refused;
    private Uri pendingOpen;

    // Design
    private LinearLayout figureHost, figureBox, chosenCard, steps, palette;
    private RocketView rocketView;
    private Button sideView, backView;
    private TextView quickInfo, chosenName, chosenSize, stabilityText, stabilityNote, warnings;
    private Ui.StabilityBar stabilityBar;
    private Button chosenDetails, examplesButton;
    /** OpenRocket's examples on the first screen, until the design has more than a nose cone. */
    private LinearLayout examplesCard, exampleRow;
    private final Map<String, RocketView> exampleTiles = new LinkedHashMap<>();
    private boolean tilesStarted;
    private View chosenDelete;
    private final Ui.Metric[] facts = new Ui.Metric[6];
    private final Map<String, View> stepRows = new LinkedHashMap<>(), paletteTiles = new LinkedHashMap<>(),
            dialogTiles = new LinkedHashMap<>();
    private AlertDialog tileDialog;
    private ExamplesScreen examples;

    // Parts
    /** One part's page is shown instead of the list. */
    private boolean detail;
    private LinearLayout listBox, detailBox, tree, motorBox;
    private TextView detailName, detailSize, motorText, motorNote;
    private RocketView detailView;
    private View previousPart, nextPart;
    private Button addHere, deletePart, moveUp, moveDown, motorChoose, motorRemove;
    private FieldPanel settingsPanel, conditionsPanel;
    MotorPicker motorPicker;
    private View finBox;
    FinEditor finEditor;

    // Launch
    private LinearLayout motorRows, resultsBox, variableBox, conditionsBox;
    private TextView missing, staleNote, flightWarnings, previousNote, noVariables;
    private Button calculate, enlarge;
    private CompoundButton conditionsToggle;
    /** Apogee, peak speed, landing speed, flight time, speed off the rod, best delay. */
    private final Ui.Metric[] headline = new Ui.Metric[6];
    private final Map<String, CheckBox> variables = new LinkedHashMap<>();
    private PlotView plot, fullPlot;
    private Dialog plotDialog;
    private OfflineFlight.Result current, previousResult;

    // Company
    private CompanyPage company;
    /** Starts another app for a link; the self-test collects the intents instead. */
    private java.util.function.Consumer<Intent> outside = this::startActivity;
    /** Another app is in front: the design is on disk until we are back. */
    private boolean away;

    /** Language of this process: some engine names are translated only once, when they are loaded. */
    private static Lang.Language started;

    /** The design in progress, carried over a recreated or restarted activity (results and undo are not). */
    private record Kept(DesignSession session, boolean dirty, int tab) {}

    /** Colours are chosen once: keep light or dark for this run even if the system switches. */
    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(base);
        var night = new android.content.res.Configuration();
        night.uiMode = base.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        applyOverrideConfiguration(night);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Ui.init(this);
        var kept = (Kept) getLastNonConfigurationInstance();
        var wanted = Lang.of(getResources().getConfiguration().getLocales().get(0));
        if (started != null && started != wanted) {
            // Changed in the Android settings while the app was running.
            setContentView(new View(this));
            engine.execute(() -> {
                // Without a design here, one that is already stored and not shown yet stays.
                try { if (kept != null) store(kept); } catch (Exception e) { Log.e(TAG, "Design not kept", e); }
                runOnUiThread(this::restart);
            });
            return;
        }
        if (started == null) {
            try { Lang.use(wanted); } catch (IOException e) { throw new IllegalStateException(e); }
            started = wanted;
        }
        var root = Ui.column(this);
        root.setBackgroundColor(Ui.PAGE);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            var area = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            boolean typing = insets.isVisible(WindowInsets.Type.ime());
            // The footer reaches the screen edge; while typing it is hidden and the page ends at the keyboard.
            view.setPadding(area.left, area.top, area.right, typing ? area.bottom : 0);
            footer.setPadding(dp(8), dp(6), dp(8), dp(2) + (typing ? 0 : area.bottom));
            if (typing != keyboard) {
                keyboard = typing;
                view.post(this::layoutFigure);
            }
            return insets;
        });
        setContentView(root);
        addHeader(root);
        addFigure(root);

        var content = new android.widget.FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        for (int i = 0; i < pages.length; i++) {
            pages[i] = new ScrollView(this);
            pageBoxes[i] = Ui.column(this);
            pageBoxes[i].setPadding(dp(12), dp(2), dp(12), dp(16));
            pages[i].addView(pageBoxes[i]);
            content.addView(pages[i], new android.widget.FrameLayout.LayoutParams(-1, -1));
        }
        addDesignPage(pageBoxes[DESIGN]);
        addPartsPage(pageBoxes[PARTS]);
        addLaunchPage(pageBoxes[LAUNCH]);
        company = new CompanyPage(this, pageBoxes[COMPANY], this::openOutside);
        Ui.button(pageBoxes[COMPANY], tr("Engine & license", "엔진 및 라이선스"), null, Ui.PLAIN, this::license);
        Ui.button(pageBoxes[COMPANY], tr("Privacy", "개인정보 안내"), null, Ui.PLAIN, this::privacy);

        footer = new LinearLayout(this);
        footer.setPadding(dp(8), dp(6), dp(8), dp(2));
        footer.setBackgroundColor(Ui.SURFACE);
        root.addView(footer);
        String[] names = {tr("Design", "설계"), tr("Parts", "부품"), tr("Launch", "발사"), tr("ROCKETRY", "로켓트리")};
        String[] icons = {"ic_design", "ic_parts", "ic_launchpad", "ic_brand"};
        for (int i = 0; i < tabs.length; i++) {
            int index = i;
            tabs[i] = Ui.tool(footer, names[i], icons[i], true, 0, () -> {
                // The parts tab itself always leads to the list.
                if (index == PARTS) detail = false;
                showTab(index);
            });
            tabs[i].setTextSize(12);
            tabs[i].setAutoSizeTextTypeUniformWithConfiguration(9, 12, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        }
        showTab(DESIGN);
        job(tr("Loading motor data…", "모터 데이터 불러오는 중…"), () -> {
            if (!initialized) {
                Application.initialize(getAssets().open("thrustcurves.ser"));
                initialized = true;
            }
            var restored = kept != null ? kept : stored();
            session = restored != null ? restored.session() : DesignSession.blank(Builder.newName());
            return new Opened(session.snapshot(), restored);
        }, opened -> {
            ready = true;
            applySnapshot(opened.snapshot());
            engine.execute(this::forget); // only now that it is shown
            if (opened.kept() == null) {
                say(startHint());
            } else {
                dirty = opened.kept().dirty();
                showTab(opened.kept().tab());
                say(tr("Your design was restored.", "설계를 되살렸습니다."));
            }
            if (pendingOpen != null) {
                // A file picked before a recreation arrives while motor data is still loading.
                var uri = pendingOpen;
                pendingOpen = null;
                openUri(uri);
            } else if (BuildMode.SELF_TEST && getIntent().getBooleanExtra(SELF_TEST, false) && state == null) {
                new Thread(this::selfTest, "rocketry-selftest").start();
            }
        });
    }

    private record Opened(DesignSession.Snapshot snapshot, Kept kept) {}

    private static String startHint() {
        return tr("Start with the nose cone and add a body tube.", "노즈콘에서 시작합니다. 동체를 추가해 보세요.");
    }

    private static String tr(String en, String ko) { return Lang.tr(en, ko); }
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private void say(String message) {
        status.setTextColor(Ui.DIM);
        status.setText(message);
    }
    private void fail(Throwable e) {
        status.setTextColor(Ui.ERROR);
        status.setText(tr("Could not complete. ", "완료하지 못했습니다. ")
                + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
    }

    // ---- Layout

    private void addHeader(LinearLayout root) {
        var header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(18), dp(4), dp(8), 0);
        root.addView(header);
        var brand = Ui.column(this);
        header.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        var logo = Ui.image(brand, Ui.icon(this, "brand_logo"), 103, 24);
        logo.setContentDescription("ROCKETRY");
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        heading = Ui.text(brand, "Rocketry Design", 16, Ui.INK);
        heading.setSingleLine();
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heading.setAccessibilityHeading(true);
        Ui.bold(heading);
        create = Ui.tool(header, tr("New", "새 설계"), "ic_new", false, 52, () -> confirmDiscard(this::newDesign));
        open = Ui.tool(header, tr("Open", "열기"), "ic_open", false, 52, () -> confirmDiscard(() -> choose(OPEN)));
        save = Ui.tool(header, tr("Save", "저장"), "ic_save", false, 52, () -> choose(SAVE));
        language = Ui.tool(header, Lang.current().name(), "ic_language", false, 60, this::chooseLanguage);
        language.setContentDescription("Language: " + Lang.current().name());
        open.setContentDescription(tr("Open ORK", "ORK 열기"));
        save.setContentDescription(tr("Save ORK", "ORK 저장"));
        status = Ui.text(root, "", 13, Ui.DIM);
        status.setPadding(dp(18), 0, dp(18), dp(4));
        status.setMaxLines(3);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        progress = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setVisibility(View.INVISIBLE);
        root.addView(progress, new LinearLayout.LayoutParams(-1, dp(6)));
    }

    private void addFigure(LinearLayout root) {
        figureHost = Ui.column(this);
        figureHost.setPadding(dp(12), dp(2), dp(12), 0);
        root.addView(figureHost);
        figureBox = Ui.card(figureHost);
        figureBox.setPadding(dp(10), dp(10), dp(10), dp(10));
        var bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, 0, 0, dp(8));
        figureBox.addView(bar);
        var views = Ui.segments(bar);
        sideView = Ui.segment(views, tr("Side", "측면도"), () -> showView(RocketFigureData.View.SIDE));
        backView = Ui.segment(views, tr("Back", "후면도"), () -> showView(RocketFigureData.View.BACK));
        quickInfo = Ui.text(bar, "", 13, Ui.INK);
        quickInfo.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        quickInfo.setGravity(Gravity.END);
        quickInfo.setPadding(dp(8), 0, dp(4), 0);
        Ui.bold(quickInfo);
        rocketView = new RocketView(this);
        figureBox.addView(rocketView, new LinearLayout.LayoutParams(-1, dp(210)));
        rocketView.setOnPick(this::pick);
        showView(RocketFigureData.View.SIDE);
    }

    /** A card heading with undo and redo at its end. */
    private TextView headingWithUndo(LinearLayout card, String title) {
        var row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(row);
        var text = Ui.section(row, title, null);
        text.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        text.setPadding(0, 0, 0, 0);
        undoButtons.add(Ui.iconButton(row, "ic_undo", tr("Undo", "실행 취소"), () -> edit(DesignSession::undo)));
        redoButtons.add(Ui.iconButton(row, "ic_redo", tr("Redo", "다시 실행"), () -> edit(DesignSession::redo)));
        return text;
    }

    private void addDesignPage(LinearLayout page) {
        chosenCard = Ui.card(page);
        chosenCard.setPadding(dp(14), dp(8), dp(4), dp(8));
        chosenCard.setOrientation(LinearLayout.HORIZONTAL);
        chosenCard.setGravity(Gravity.CENTER_VERTICAL);
        var chosenTexts = Ui.column(this);
        chosenCard.addView(chosenTexts, new LinearLayout.LayoutParams(0, -2, 1));
        chosenName = Ui.section(chosenTexts, "", null);
        chosenName.setPadding(0, 0, 0, 0);
        chosenSize = Ui.text(chosenTexts, "", 13, Ui.DIM);
        chosenSize.setPadding(0, 0, 0, 0);
        chosenDetails = Ui.button(chosenCard, tr("Edit details", "세부 설정"), null, Ui.TONAL,
                () -> { if (snapshot != null) openPart(snapshot.selectedId()); });
        chosenDetails.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        chosenDelete = Ui.iconButton(chosenCard, "ic_delete", tr("Delete", "삭제"), () -> edit(DesignSession::delete));
        chosenCard.setVisibility(View.GONE);

        addExamples(page);
        examplesButton = Ui.button(page, tr("See example rockets", "예시 로켓 보기"), "ic_design", Ui.TONAL, () -> showExamples(null));
        ((LinearLayout.LayoutParams) examplesButton.getLayoutParams()).bottomMargin = dp(12);

        var order = Ui.card(page);
        order.setPadding(dp(16), dp(6), dp(8), dp(10));
        headingWithUndo(order, tr("Build your rocket", "로켓 조립 순서"));
        steps = Ui.column(this);
        order.addView(steps);

        var parts = Ui.card(page);
        Ui.section(parts, tr("Add a part", "부품 추가"), null).setPadding(0, 0, 0, 0);
        Ui.text(parts, tr("Each part goes where it belongs. Change its size on the Parts tab.",
                "부품은 알맞은 위치에 들어갑니다. 크기는 부품 탭에서 바꾸세요."), 13, Ui.DIM);
        palette = Ui.column(this);
        parts.addView(palette);

        warnings = Ui.note(page);
        var stability = Ui.card(page);
        Ui.text(stability, tr("Stability margin", "안정성 여유"), 13, Ui.DIM);
        stabilityText = Ui.text(stability, "", 28, Ui.INK);
        Ui.bold(stabilityText);
        stabilityBar = new Ui.StabilityBar(this);
        stability.addView(stabilityBar, new LinearLayout.LayoutParams(-1, Math.round(dp(26) + Ui.sp(this, 12))));
        stabilityNote = Ui.text(stability, "", 13, Ui.DIM);
        stabilityNote.setPadding(0, 0, 0, dp(10));
        String[] names = {tr("CG from tip", "무게중심 CG"), tr("CP from tip", "압력중심 CP"), tr("Length", "길이"),
                tr("Max diameter", "최대 지름"), tr("Mass with motor", "질량 (모터 포함)"), tr("Motor", "모터")};
        LinearLayout pair = null;
        for (int i = 0; i < facts.length; i++) {
            if (i % 2 == 0) pair = Ui.row(stability);
            facts[i] = new Ui.Metric(pair, names[i], 17);
        }
    }

    private static List<Builder.Example> bundledExamples() {
        return Builder.EXAMPLES.stream().filter(e -> e.file() != null).toList();
    }

    /** A strip to swipe through; a tile opens that rocket's page. Its drawings follow one by one. */
    private void addExamples(LinearLayout page) {
        examplesCard = Ui.card(page);
        examplesCard.setPadding(0, dp(6), 0, dp(14));
        var bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), 0, dp(4), dp(2));
        examplesCard.addView(bar);
        var title = Ui.section(bar, tr("OpenRocket example designs", "OpenRocket 예시 설계"), null);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        title.setPadding(0, 0, 0, 0);
        Ui.button(bar, tr("See all", "모두 보기"), null, Ui.PLAIN, () -> showExamples(null))
                .setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        var strip = new android.widget.HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
        strip.setClipToPadding(false);
        strip.setPadding(dp(16), 0, dp(16), 0);
        examplesCard.addView(strip, new LinearLayout.LayoutParams(-1, -2));
        exampleRow = new LinearLayout(this);
        exampleRow.setBaselineAligned(false);
        strip.addView(exampleRow);
        for (var example : bundledExamples()) {
            var tile = Ui.column(this);
            tile.setPadding(dp(10), dp(8), dp(10), dp(10));
            tile.setBackground(Ui.ripple(this, Ui.rounded(this, Ui.FIELD, 14), 14));
            tile.setContentDescription(example.name());
            var drawing = new RocketView(this);
            drawing.setSheet(false);
            drawing.setMarks(false);
            drawing.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            tile.addView(drawing, new LinearLayout.LayoutParams(-1, dp(72)));
            var name = Ui.text(tile, example.name(), 13, Ui.INK);
            name.setGravity(Gravity.CENTER);
            name.setMaxLines(2);
            Ui.bold(name);
            tile.setOnClickListener(v -> showExamples(example));
            var params = new LinearLayout.LayoutParams(dp(164), -1);
            if (exampleRow.getChildCount() > 0) params.setMarginStart(dp(8));
            exampleRow.addView(tile, params);
            exampleTiles.put(example.key(), drawing);
        }
    }

    /** Queues the next drawing only after this one, so changes to the design do not wait for all of them. */
    private void loadTile(int index) {
        var examples = bundledExamples();
        if (isDestroyed() || index >= examples.size()) return;
        var example = examples.get(index);
        engine.execute(() -> {
            RocketFigureData figure = null;
            try {
                figure = DesignSession.open(Builder.example(example)).snapshot().figure();
            } catch (Exception | LinkageError e) {
                Log.e(TAG, "Example " + example.key(), e);
            }
            var shown = figure;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (shown != null) exampleTiles.get(example.key()).setData(shown);
                loadTile(index + 1);
            });
        });
    }

    private void addPartsPage(LinearLayout page) {
        listBox = Ui.column(this);
        page.addView(listBox);
        var card = Ui.card(listBox);
        card.setPadding(dp(8), dp(6), dp(8), dp(8));
        headingWithUndo(card, tr("Parts list", "부품 목록")).setPadding(dp(8), 0, 0, 0);
        Ui.text(card, tr("Tap a part to open its settings.", "부품을 누르면 세부 설정이 열립니다."), 13, Ui.DIM)
                .setPadding(dp(8), 0, 0, dp(6));
        tree = Ui.column(this);
        card.addView(tree);

        detailBox = Ui.column(this);
        page.addView(detailBox);
        var top = Ui.card(detailBox);
        top.setPadding(dp(8), dp(4), dp(8), dp(8));
        var bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(bar);
        Ui.iconButton(bar, "ic_back", tr("Parts list", "부품 목록"), this::showPartsList);
        var label = Ui.text(bar, tr("Parts list", "부품 목록"), 15, Ui.PRIMARY);
        label.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        label.setOnClickListener(v -> showPartsList());
        previousPart = Ui.iconButton(bar, "ic_previous", tr("Previous part", "이전 부품"), () -> step(-1));
        nextPart = Ui.iconButton(bar, "ic_next", tr("Next part", "다음 부품"), () -> step(1));
        detailName = Ui.text(top, "", 22, Ui.INK);
        detailName.setGravity(Gravity.CENTER_VERTICAL);
        detailName.setPadding(dp(8), dp(4), dp(8), 0);
        detailName.setAccessibilityHeading(true);
        Ui.bold(detailName);
        detailSize = Ui.text(top, "", 14, Ui.DIM);
        detailSize.setPadding(dp(8), dp(2), dp(8), dp(8));
        detailView = new RocketView(this);
        detailView.setFocus(true);
        detailView.setOnPick(id -> { if (id != null) openPart(id); });
        top.addView(detailView, new LinearLayout.LayoutParams(-1, dp(230)));
        var tools = new LinearLayout(this);
        tools.setPadding(0, dp(6), 0, 0);
        top.addView(tools);
        addHere = Ui.tool(tools, tr("Add here", "안에 추가"), "ic_add", false, 0, this::chooseComponent);
        deletePart = Ui.tool(tools, tr("Delete", "삭제"), "ic_delete", false, 0, () -> {
            detail = false;
            edit(DesignSession::delete);
        });
        moveUp = Ui.tool(tools, tr("Up", "위로"), "ic_up", false, 0, () -> edit(DesignSession::moveUp));
        moveDown = Ui.tool(tools, tr("Down", "아래로"), "ic_down", false, 0, () -> edit(DesignSession::moveDown));
        undoButtons.add(Ui.tool(tools, tr("Undo", "실행 취소"), "ic_undo", false, 0, () -> edit(DesignSession::undo)));
        var shape = Ui.card(detailBox);
        Ui.section(shape, tr("Fin shape", "날개 모양"), "part_freeformfin");
        Ui.button(shape, tr("Edit the points", "점을 옮겨 모양 바꾸기"), null, Ui.FILLED, this::editFin);
        finBox = shape;
        motorBox = Ui.card(detailBox);
        Ui.section(motorBox, tr("Motor", "모터"), "ic_motor");
        motorText = Ui.text(motorBox, "", 18, Ui.INK);
        Ui.bold(motorText);
        motorNote = Ui.text(motorBox, "", 13, Ui.DIM);
        motorNote.setPadding(0, 0, 0, dp(10));
        var motorRow = Ui.row(motorBox);
        motorChoose = Ui.button(motorRow, tr("Choose motor", "모터 선택"), null, Ui.TONAL,
                () -> { if (snapshot != null) chooseMotor(snapshot.selectedId(), snapshot.motor()); });
        motorRemove = Ui.button(motorRow, tr("Remove", "모터 제거"), null, Ui.PLAIN, () -> edit(DesignSession::removeMotor));
        settingsPanel = new FieldPanel(detailBox, (key, value) -> edit(s -> s.set(key, value)));
        detailBox.setVisibility(View.GONE);
    }

    private void addLaunchPage(LinearLayout page) {
        var motor = Ui.card(page);
        Ui.section(motor, tr("Motor", "모터"), "ic_motor");
        motorRows = Ui.column(this);
        motor.addView(motorRows);
        missing = Ui.note(page);
        calculate = Ui.button(page, tr("Run simulation", "시뮬레이션 실행"), "ic_play", Ui.FILLED, this::calculateFlight);
        ((LinearLayout.LayoutParams) calculate.getLayoutParams()).bottomMargin = dp(12);

        resultsBox = Ui.column(this);
        page.addView(resultsBox);
        staleNote = Ui.note(resultsBox);
        staleNote.setText(tr("The design or conditions have changed. Run the simulation again to update these results.",
                "설계나 발사 조건이 바뀌었습니다. 아래는 바뀌기 전 결과이니 다시 실행하세요."));
        flightWarnings = Ui.note(resultsBox);
        var top = Ui.card(resultsBox);
        top.setPadding(dp(16), dp(16), dp(16), dp(8));
        headline[0] = new Ui.Metric(top, tr("Apogee", "최고 고도"), 34);
        String[] names = {tr("Peak speed", "최고 속력"), tr("Landing speed", "지면 도달 속력"), tr("Flight time", "비행 시간"),
                tr("Speed leaving the rod", "발사봉 이탈 속력"), tr("Best delay", "권장 지연 시간")};
        LinearLayout pair = null;
        for (int i = 0; i < names.length; i++) {
            if (i % 2 == 0) pair = Ui.row(top);
            headline[i + 1] = new Ui.Metric(pair, names[i], 18);
        }
        var card = Ui.card(resultsBox);
        Ui.section(card, tr("Plot", "그래프"), "ic_results").setPadding(0, 0, 0, 0);
        Ui.text(card, tr("Choose what to plot. Everything you tick is shown together.", "볼 데이터를 모두 선택하세요. 선택한 데이터가 한 번에 표시됩니다."),
                13, Ui.DIM);
        variableBox = Ui.column(this);
        card.addView(variableBox);
        previousNote = Ui.text(card, tr("Gray: previous run", "회색: 이전 계산"), 12, Ui.DIM);
        noVariables = Ui.text(card, tr("Tick at least one item.", "하나 이상 선택하세요."), 14, Ui.DIM);
        plot = new PlotView(this);
        card.addView(plot, new LinearLayout.LayoutParams(-1, dp(260)));
        Ui.text(card, tr("Pinch to zoom, drag to move, tap to read values.", "두 손가락으로 확대하고, 끌어서 이동하고, 누르면 값이 나옵니다."),
                12, Ui.DIM).setPadding(0, dp(4), 0, dp(8));
        enlarge = Ui.button(card, tr("Full-screen plot", "그래프 크게 보기"), "ic_expand", Ui.TONAL, this::showFullPlot);
        resultsBox.setVisibility(View.GONE);

        // Rarely needed, so closed at first: the rod, wind, site and atmosphere.
        var more = Ui.card(page);
        more.setPadding(dp(16), dp(4), dp(16), dp(4));
        conditionsToggle = Ui.toggle(more, tr("Change launch conditions (optional)", "발사 조건 바꾸기 (선택)"));
        conditionsBox = Ui.column(this);
        page.addView(conditionsBox);
        conditionsPanel = new FieldPanel(conditionsBox, (key, value) -> edit(s -> s.setCondition(key, value)));
        conditionsBox.setVisibility(View.GONE);
        conditionsToggle.setOnCheckedChangeListener((v, checked) -> {
            commitPendingSetting();
            conditionsBox.setVisibility(checked ? View.VISIBLE : View.GONE);
        });
    }

    // ---- Language, and the design kept while the app restarts for it

    private void chooseLanguage() {
        if (busy) return;
        var box = Ui.column(this);
        box.setPadding(dp(20), dp(20), dp(20), dp(4));
        Ui.section(box, tr("Language", "언어"), "ic_language");
        Ui.text(box, tr("The app restarts to change the language. Your design is kept; results and undo steps are cleared.",
                "언어를 바꾸면 앱을 다시 시작합니다. 설계는 유지되고, 계산 결과와 실행 취소 기록은 지워집니다."), 13, Ui.DIM)
                .setPadding(0, 0, 0, dp(8));
        var scroll = new ScrollView(this);
        scroll.addView(box);
        var dialog = new AlertDialog.Builder(this).setView(scroll).setNegativeButton(android.R.string.cancel, null).create();
        for (var option : Lang.ALL) {
            boolean chosen = option == Lang.current();
            var row = Ui.text(box, option.name(), 16, chosen ? Ui.ON_TONE : Ui.INK);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setMinHeight(dp(48));
            row.setPadding(dp(14), 0, dp(14), 0);
            row.setBackground(Ui.ripple(this, Ui.rounded(this, chosen ? Ui.TONE : 0, 12), 12));
            row.setTextLocale(option.locale());
            row.setSelected(chosen);
            if (chosen) Ui.bold(row);
            row.setOnClickListener(v -> {
                dialog.dismiss();
                if (!chosen) changeLanguage(option);
            });
        }
        Ui.show(dialog);
    }

    /** Android remembers the choice (it is also in the system's per-app language setting). */
    private void changeLanguage(Lang.Language option) {
        jobAfterEdits(tr("Changing the language…", "언어를 바꾸는 중…"), () -> {
            store(kept());
            return true;
        }, stored -> {
            getSystemService(android.app.LocaleManager.class)
                    .setApplicationLocales(android.os.LocaleList.forLanguageTags(option.tag()));
            restart();
        });
    }

    private void restart() {
        startActivity(Intent.makeRestartActivityTask(new android.content.ComponentName(this, DesignActivity.class)));
        Runtime.getRuntime().exit(0);
    }

    @Override public Object onRetainNonConfigurationInstance() { return kept(); }

    private Kept kept() { return snapshot == null || session == null ? null : new Kept(session, dirty, tab); }

    private File keptDesign() { return new File(getFilesDir(), "restart.ork"); }
    private File keptState() { return new File(getFilesDir(), "restart.properties"); }
    private void forget() {
        keptState().delete();
        keptDesign().delete();
    }

    /** Engine thread. The state file is written last: without it nothing is restored. */
    private void store(Kept kept) throws IOException {
        forget();
        if (kept == null) return;
        Files.write(keptDesign().toPath(), kept.session().export());
        var state = new java.util.Properties();
        state.setProperty("dirty", String.valueOf(kept.dirty()));
        state.setProperty("tab", String.valueOf(kept.tab()));
        state.setProperty("language", Lang.current().tag());
        try (var out = Files.newOutputStream(keptState().toPath())) { state.store(out, null); }
    }

    /**
     * Engine thread: the design stored before a restart, or null. The files stay until the design
     * is shown, so another restart in between does not lose it. Files of earlier versions (without a language) are dropped: they hold a size form that
     * no longer exists, possibly one left behind by the self-test.
     */
    private Kept stored() {
        if (!keptState().exists()) {
            forget();
            return null;
        }
        try {
            var state = new java.util.Properties();
            try (var in = Files.newInputStream(keptState().toPath())) { state.load(in); }
            if (state.getProperty("language") == null) {
                forget();
                return null;
            }
            byte[] ork = Files.readAllBytes(keptDesign().toPath());
            var design = DesignSession.open(ork);
            try {
                Builder.translateNames(design.rocket(), Lang.byTag(state.getProperty("language")));
            } catch (Exception e) {
                Log.e(TAG, "Names not translated", e);
                design = DesignSession.open(ork); // the design matters more than its names
            }
            int page = Integer.parseInt(state.getProperty("tab"));
            return new Kept(design, Boolean.parseBoolean(state.getProperty("dirty")), page >= 0 && page < tabs.length ? page : DESIGN);
        } catch (Exception e) {
            Log.e(TAG, "Design not restored", e);
            return null;
        }
    }

    // ---- Other apps: links and the file picker

    /**
     * Android may end the app while another one is in front, so the design is stored first; it is
     * only restored if that happened.
     */
    private void openOutside(Intent intent) {
        keepWhileAway();
        try {
            outside.accept(intent);
        } catch (android.content.ActivityNotFoundException | SecurityException e) {
            backFromOutside();
            status.setTextColor(Ui.ERROR);
            status.setText(tr("No app can open this: ", "열 수 있는 앱이 없습니다: ")
                    + intent.getDataString().replaceAll("^(tel|mailto):|[?]subject=.*", ""));
        }
    }
    private void keepWhileAway() {
        away = true;
        commitPendingSetting();
        var kept = kept();
        engine.execute(() -> {
            try { store(kept); } catch (Exception e) { Log.e(TAG, "Design not kept", e); }
        });
    }
    private void backFromOutside() {
        if (!away) return;
        away = false;
        engine.execute(this::forget);
    }
    @Override protected void onResume() {
        super.onResume();
        backFromOutside();
    }

    // ---- Tabs

    private void showTab(int index) {
        commitPendingSetting();
        if (index != tab) {
            View focus = getCurrentFocus();
            if (focus != null) {
                getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(focus.getWindowToken(), 0);
                focus.clearFocus();
            }
        }
        tab = index;
        for (int i = 0; i < pages.length; i++) pages[i].setVisibility(i == index ? View.VISIBLE : View.GONE);
        for (int i = 0; i < tabs.length; i++) tabs[i].setSelected(i == index);
        layoutFigure();
        layoutParts();
        boolean inside = index != DESIGN;
        if (inside && !backRegistered) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, goBack);
        } else if (!inside && backRegistered) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(goBack);
        }
        backRegistered = inside;
    }
    /** A part's page leads back to the list, every tab to the design, and the design out of the app. */
    private void goBack() {
        if (tab == PARTS && detail) showPartsList(); else showTab(DESIGN);
    }
    /**
     * The drawing stays above the design page. On short windows (landscape, split screen) it
     * scrolls with the page instead.
     */
    private void layoutFigure() {
        boolean pinned = getResources().getConfiguration().screenHeightDp >= 600;
        LinearLayout target = pinned ? figureHost : pageBoxes[DESIGN];
        if (figureBox.getParent() != target) {
            ((android.view.ViewGroup) figureBox.getParent()).removeView(figureBox);
            target.addView(figureBox, 0);
        }
        figureBox.setVisibility(snapshot != null && tab == DESIGN ? View.VISIBLE : View.GONE);
        footer.setVisibility(keyboard ? View.GONE : View.VISIBLE);
    }
    private void layoutParts() {
        boolean page = detail && snapshot != null && snapshot.selectedRow() >= 0;
        listBox.setVisibility(page ? View.GONE : View.VISIBLE);
        detailBox.setVisibility(page ? View.VISIBLE : View.GONE);
    }
    private void showPartsList() {
        commitPendingSetting();
        detail = false;
        layoutParts();
        pages[PARTS].scrollTo(0, 0);
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        layoutFigure();
    }

    // ---- Changes

    /** New/Open replace the design: ask first when it has changes that were not saved to a file. */
    private void confirmDiscard(Runnable action) {
        boolean pending = commitPendingSetting(); // its edit has not come back from the engine yet
        if (!dirty && !pending) { action.run(); return; }
        Ui.show(new AlertDialog.Builder(this)
                .setTitle(tr("Discard unsaved changes?", "저장하지 않은 변경을 버릴까요?"))
                .setMessage(tr("The current design has changes that are not saved to an ORK file.",
                        "현재 설계에 ORK 파일로 저장하지 않은 변경이 있습니다."))
                .setPositiveButton(tr("Discard", "버리기"), (dialog, which) -> action.run())
                .setNegativeButton(android.R.string.cancel, null).create());
    }
    private void designChanged() {
        dirty = true;
        markStale();
    }
    private void markStale() {
        if (current == null) return;
        stale = true;
        staleNote.setVisibility(View.VISIBLE);
    }
    private String fieldMessage(String error) {
        String reason = error.substring(error.indexOf(':') + 1).trim();
        if (reason.equals("not a number")) return tr("Enter a number", "숫자를 입력하세요");
        if (reason.equals("empty")) return tr("Enter a value", "내용을 입력하세요");
        return reason.replace("range ", tr("Allowed range: ", "입력 범위: "));
    }
    /** Like {@link #job}, after applying typed values; stops if one of them is refused. */
    private <T> void jobAfterEdits(String message, java.util.concurrent.Callable<T> task, java.util.function.Consumer<T> done) {
        refused = null;
        commitPendingSetting();
        job(message, () -> {
            if (refused != null) throw new IOException(fieldMessage(refused));
            return task.call();
        }, done);
    }
    private void newDesign() {
        adopt(tr("Starting a new design…", "새 설계를 시작하는 중…"), () -> DesignSession.blank(Builder.newName()), startHint());
    }
    /** Replaces the design with another one, which counts as unchanged. */
    private void adopt(String message, java.util.concurrent.Callable<DesignSession> source, String done) {
        job(message, () -> {
            var next = source.call();
            var shown = next.snapshot(); // a design that cannot be shown does not replace the current one
            session = next;
            return shown;
        }, next -> {
            current = previousResult = null;
            stale = dirty = detail = false;
            resultsBox.setVisibility(View.GONE);
            applySnapshot(next);
            showTab(DESIGN);
            pages[DESIGN].scrollTo(0, 0);
            say(done);
        });
    }

    /** Runs one change on the engine thread and shows the new design. */
    private void edit(java.util.function.Function<DesignSession, Boolean> action) { edit(action, null); }

    private void edit(java.util.function.Function<DesignSession, Boolean> action, Runnable changed) {
        if (busy || snapshot == null) return;
        commitPendingSetting();
        engine.execute(() -> {
            try {
                if (session == null) return;
                boolean done = action.apply(session);
                var next = session.snapshot();
                if (next.fieldError() != null) refused = next.fieldError();
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    if (done) designChanged();
                    applySnapshot(next);
                    if (!done && next.fieldError() != null && next.fieldError().startsWith("FinPoints: ")) {
                        say(FinEditor.message(next.fieldError().substring(11)));
                        status.setTextColor(Ui.ERROR);
                    }
                    if (done && changed != null) changed.run();
                });
            } catch (Exception | LinkageError e) {
                runOnUiThread(() -> { if (!isDestroyed()) fail(e); });
            }
        });
    }
    private void pick(String id) {
        edit(s -> {
            s.select(id);
            return false;
        });
    }

    // ---- Design: steps and palette

    /** Adds a part where it belongs (see {@link Builder}). */
    private void build(String key) {
        if (snapshot == null || busy) return;
        for (var option : snapshot.add()) {
            if (!option.key().equals(key)) continue;
            if (option.place() == null) {
                say(tr("Add a body tube first.", "먼저 동체를 추가하세요."));
                status.setTextColor(Ui.ERROR);
                return;
            }
            edit(s -> s.build(key), () -> {
                added();
                if (key.equals("Freeform")) editFin();
            });
        }
    }

    private void added() {
        int row = snapshot.selectedRow();
        if (row >= 0) say(tr("Added: ", "추가했습니다: ") + snapshot.rows().get(row).name());
    }

    /** Chooses the motor first; its tube is then made to fit. Nothing is added without a choice. */
    private void addMotor() {
        // Motor data is nominal: half a millimetre less keeps motors that only just exceed the space out.
        double room = snapshot.motorRoom() - 0.0005;
        if (room < 0.0055) {
            say(tr("There is no room for a motor tube in the body tube.", "동체 안에 모터 튜브가 들어갈 공간이 없습니다."));
            status.setTextColor(Ui.ERROR);
            return;
        }
        commitPendingSetting();
        motorPicker = new MotorPicker(this, room, true, null, Double.NaN,
                (digest, delay) -> edit(s -> s.buildMotor(digest, delay), this::added));
        motorPicker.show();
    }

    private void editFin() {
        if (busy || snapshot == null || snapshot.fin() == null) return;
        commitPendingSetting();
        String id = snapshot.fin().id();
        finEditor = new FinEditor(this, snapshot.fin(), points -> edit(s -> {
            s.select(id);
            return s.setFin(points);
        }));
        finEditor.show();
    }

    private void doStep(String step) {
        if (snapshot == null || busy) return;
        String part = snapshot.built().get(step);
        if (part != null) {
            openPart(part);
            return;
        }
        boolean body = snapshot.built().containsKey("body");
        switch (step) {
            case "nose" -> build("Nosecone");
            case "body" -> build("Bodytube");
            case "fins" -> {
                if (body) chooseKind(tr("Choose the fins", "날개 모양 선택"), List.of("Trapezoidal", "Elliptical", "Freeform", "Tubefin"));
                else build("Trapezoidal"); // says what is missing
            }
            case "motor" -> {
                if (!body) build("Innertube"); // says what is missing
                else if (snapshot.mounts().isEmpty()) addMotor();
                else chooseMotor(snapshot.mounts().get(0).id(), snapshot.mounts().get(0).motor());
            }
            default -> {
                if (body) chooseKind(tr("Choose the recovery device", "회수 장치 선택"), List.of("Parachute", "Streamer"));
                else build("Parachute");
            }
        }
    }

    private void bindSteps(DesignSession.Snapshot next) {
        steps.removeAllViews();
        stepRows.clear();
        Map<String, String[]> texts = Map.of(
                "nose", new String[]{tr("Nose cone", "노즈콘"), tr("The front of the rocket", "로켓의 맨 앞부분"), "part_nosecone"},
                "body", new String[]{tr("Body tube", "동체"), tr("Holds all the other parts", "다른 부품이 들어가는 몸통"), "part_bodytube"},
                "fins", new String[]{tr("Fins", "날개"), tr("Keep the rocket flying straight", "로켓이 똑바로 날게 함"), "part_trapezoidfin"},
                "motor", new String[]{tr("Motor", "모터"), tr("Choose one (default: Estes A3-4T)", "모터 고르기 (기본: Estes A3-4T)"), "part_innertube"},
                "recovery", new String[]{tr("Recovery", "회수 장치"), tr("Parachute or streamer", "낙하산 또는 스트리머"), "part_parachute"});
        boolean nextFound = false;
        for (int i = 0; i < STEPS.size(); i++) {
            String step = STEPS.get(i), part = next.built().get(step);
            boolean now = part == null && !nextFound;
            nextFound |= now;
            String detailText = texts.get(step)[1], icon = texts.get(step)[2];
            for (var row : next.rows()) if (row.id().equals(part)) {
                icon = "part_" + row.icon();
                boolean same = row.name().equals(texts.get(step)[0]);
                detailText = (same ? "" : row.name() + (row.size().isEmpty() ? "" : "  ·  ")) + row.size();
            }
            if (step.equals("motor")) {
                for (var mount : next.mounts()) {
                    if (mount.id().equals(part)) detailText = mount.motor().manufacturer() + " " + mount.motor().designation();
                }
            }
            var row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(60));
            row.setPadding(dp(8), dp(6), dp(8), dp(6));
            row.setBackground(Ui.ripple(this, Ui.rounded(this, now ? Ui.TONE : 0, 14), 14));
            var badge = new TextView(this);
            badge.setGravity(Gravity.CENTER);
            badge.setTextSize(14);
            badge.setBackground(Ui.rounded(this, part != null ? Ui.alpha(Ui.GOOD, 0x30) : now ? Ui.PRIMARY : Ui.FIELD, 14));
            badge.setTextColor(part != null ? Ui.GOOD : now ? Ui.ON_PRIMARY : Ui.DIM);
            badge.setText(part != null ? "✓" : String.valueOf(i + 1));
            Ui.bold(badge);
            row.addView(badge, new LinearLayout.LayoutParams(dp(28), dp(28)));
            var image = Ui.image(row, Ui.icon(this, icon, now ? Ui.ON_TONE : Ui.PRIMARY, 40, 32), 48, 32);
            image.setPadding(dp(8), 0, 0, 0);
            var names = Ui.column(this);
            names.setPadding(dp(12), 0, dp(8), 0);
            var name = Ui.text(names, texts.get(step)[0], 16, now ? Ui.ON_TONE : Ui.INK);
            name.setPadding(0, 0, 0, 0);
            Ui.bold(name);
            Ui.text(names, detailText, 13, now ? Ui.ON_TONE : Ui.DIM).setPadding(0, 0, 0, 0);
            row.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
            Ui.image(row, Ui.icon(this, part != null ? "ic_next" : "ic_add", now ? Ui.ON_TONE : Ui.DIM, 22, 22), 22, 22);
            row.setContentDescription(texts.get(step)[0] + ", " + (part != null ? tr("done", "완료") : tr("Add", "추가")) + ", " + detailText);
            row.setOnClickListener(v -> doStep(step));
            steps.addView(row, new LinearLayout.LayoutParams(-1, -2));
            stepRows.put(step, row);
        }
        if (!nextFound) {
            var done = Ui.button(steps, tr("Ready: go to Launch", "조립 완료! 발사 탭으로"), "ic_check", Ui.TONAL, () -> showTab(LAUNCH));
            ((LinearLayout.LayoutParams) done.getLayoutParams()).topMargin = dp(6);
        }
    }

    /** Component tiles in the desktop's groups (without headings when {@code grouped} is false). */
    private void addTiles(LinearLayout box, List<DesignSession.AddOption> options, boolean grouped, Map<String, View> tiles,
                          java.util.function.Consumer<String> action) {
        tiles.clear();
        String group = null;
        LinearLayout row = null;
        var rows = new ArrayList<LinearLayout>();
        for (var option : options) {
            if (grouped && !option.group().equals(group)) {
                group = option.group();
                row = null;
                Ui.text(box, group, 13, Ui.DIM).setPadding(0, dp(8), 0, dp(6));
            }
            if (row == null || row.getChildCount() == 3) {
                row = Ui.row(box);
                row.setPadding(0, 0, 0, dp(8));
                rows.add(row);
            }
            var tile = Ui.column(this);
            tile.setGravity(Gravity.CENTER);
            tile.setPadding(dp(4), dp(10), dp(4), dp(8));
            tile.setBackground(Ui.ripple(this, Ui.rounded(this, Ui.FIELD, 14), 14));
            tile.setContentDescription(option.label());
            Ui.image(tile, Ui.icon(this, "part_" + option.icon(), Ui.PRIMARY, 60, 48), 60, 48);
            Ui.text(tile, option.label(), 13, Ui.INK).setGravity(Gravity.CENTER);
            tile.setOnClickListener(v -> action.accept(option.key()));
            tiles.put(option.key(), tile);
            row.addView(tile, new LinearLayout.LayoutParams(0, -1, 1));
        }
        // Short rows keep the tile width of full ones.
        for (var tilesRow : rows) {
            while (tilesRow.getChildCount() < 3) tilesRow.addView(new android.widget.Space(this), new LinearLayout.LayoutParams(0, -1, 1));
        }
    }
    private void showTiles(String title, List<DesignSession.AddOption> options, boolean grouped, java.util.function.Consumer<String> action) {
        var box = Ui.column(this);
        box.setPadding(dp(16), dp(20), dp(16), dp(4));
        Ui.section(box, title, null);
        addTiles(box, options, grouped, dialogTiles, key -> {
            tileDialog.dismiss();
            action.accept(key);
        });
        var scroll = new ScrollView(this);
        scroll.addView(box);
        tileDialog = new AlertDialog.Builder(this).setView(scroll).setNegativeButton(android.R.string.cancel, null).create();
        Ui.show(tileDialog);
    }
    private void chooseKind(String title, List<String> keys) {
        showTiles(title, snapshot.add().stream().filter(o -> keys.contains(o.key())).toList(), false, this::build);
    }
    /** Exact placement, with the desktop's rules: only what fits inside (or right after) the open part. */
    private void chooseComponent() {
        if (snapshot == null || busy) return;
        showTiles(tr("Add here", "안에 추가"), snapshot.add().stream().filter(DesignSession.AddOption::enabled).toList(), true,
                key -> edit(s -> s.add(key)));
    }
    /** The gallery, or the page of one example. */
    private void showExamples(Builder.Example only) {
        if (busy || !ready) return;
        commitPendingSetting();
        examples = new ExamplesScreen(this, engine, only, ork -> confirmDiscard(() ->
                adopt(tr("Opening the example…", "예시를 여는 중…"), () -> DesignSession.open(ork),
                        tr("Example opened. Change anything you like.", "예시를 열었습니다. 자유롭게 바꿔 보세요."))));
    }

    // ---- Showing the design

    private void showView(RocketFigureData.View view) {
        rocketView.setView(view);
        sideView.setSelected(view == RocketFigureData.View.SIDE);
        backView.setSelected(view == RocketFigureData.View.BACK);
    }
    private void applySnapshot(DesignSession.Snapshot next) {
        boolean first = snapshot == null;
        snapshot = next;
        var chosen = next.selectedRow() < 0 ? null : next.rows().get(next.selectedRow());
        rocketView.setData(next.figure());
        rocketView.setSelectedId(next.selectedId());
        layoutFigure();
        boolean fresh = next.built().keySet().equals(java.util.Set.of("nose")) && next.rows().size() == 3;
        examplesCard.setVisibility(fresh ? View.VISIBLE : View.GONE);
        examplesButton.setVisibility(fresh ? View.GONE : View.VISIBLE);
        if (fresh && !tilesStarted) {
            tilesStarted = true;
            loadTile(0);
        }
        bindSummary(next);
        bindSteps(next);
        if (first) addTiles(palette, next.add(), true, paletteTiles, this::build);
        for (var option : next.add()) paletteTiles.get(option.key()).setAlpha(option.place() != null ? 1 : 0.38f);
        // On the first screen the steps come first; the nose cone's step opens the same page.
        chosenCard.setVisibility(chosen == null || fresh ? View.GONE : View.VISIBLE);
        if (chosen != null) {
            chosenName.setText(chosen.name());
            Ui.setIcon(chosenName, "part_" + chosen.icon());
            chosenSize.setText(described(chosen));
            detailName.setText(chosen.name());
            Ui.setIcon(detailName, "part_" + chosen.icon());
            detailSize.setText(described(chosen));
        }
        tree.removeAllViews();
        for (var row : next.rows()) addTreeRow(row);
        detailView.setData(next.figure());
        detailView.setSelectedId(next.selectedId());
        settingsPanel.bind(next.selectedId(), next.fields(), next.fieldError());
        conditionsPanel.bind("conditions", next.conditions(), next.fieldError());
        finBox.setVisibility(next.fin() == null ? View.GONE : View.VISIBLE);
        bindMotor(next.motor());
        bindLaunch(next);
        layoutParts();
        controls();
    }
    private static String described(DesignSession.Row row) {
        return (row.name().equals(row.type()) ? "" : row.type() + (row.size().isEmpty() ? "" : "  ·  ")) + row.size();
    }

    /** Large rows: icon, name, then type and main size. */
    private void addTreeRow(DesignSession.Row row) {
        var view = new LinearLayout(this);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setMinimumHeight(dp(64));
        view.setPadding(dp(8 + 14 * row.depth()), dp(6), dp(8), dp(6));
        view.setBackground(Ui.ripple(this, Ui.rounded(this, 0, 12), 12));
        Ui.image(view, Ui.icon(this, "part_" + row.icon(), Ui.PRIMARY, 50, 40), 50, 40);
        var names = Ui.column(this);
        names.setPadding(dp(12), 0, dp(8), 0);
        var name = Ui.text(names, row.name(), 17, Ui.INK);
        name.setPadding(0, 0, 0, 0);
        Ui.bold(name);
        String more = described(row);
        if (!more.isEmpty()) Ui.text(names, more, 14, Ui.DIM).setPadding(0, 0, 0, 0);
        view.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        Ui.image(view, Ui.icon(this, "ic_next", Ui.DIM, 22, 22), 22, 22);
        view.setContentDescription(more.isEmpty() ? row.name() : row.name() + ", " + more);
        view.setOnClickListener(v -> openPart(row.id()));
        tree.addView(view, new LinearLayout.LayoutParams(-1, -2));
    }
    /** Opens a part's own page on the parts tab. */
    private void openPart(String id) {
        if (busy || snapshot == null || id == null) return;
        boolean same = tab == PARTS && detail;
        pick(id); // also applies a value typed for the previous part
        detail = true;
        showTab(PARTS);
        if (!same) pages[PARTS].scrollTo(0, 0);
    }
    private void step(int by) {
        if (snapshot == null) return;
        int index = snapshot.selectedRow() + by;
        if (snapshot.selectedRow() >= 0 && index >= 0 && index < snapshot.rows().size()) openPart(snapshot.rows().get(index).id());
    }

    /** Same quantities as the desktop design-view text (RocketInfo), in mm and g. */
    private void bindSummary(DesignSession.Snapshot next) {
        var s = next.figure().summary;
        heading.setText(s.name());
        // Stability means little before there are fins and a motor.
        boolean judged = s.hasStability() && next.built().containsKey("fins") && next.built().containsKey("motor");
        boolean low = judged && s.stabilityCalibers() < 1;
        rocketView.setShowCp(judged);
        detailView.setShowCp(judged);
        String margin = judged ? String.format(Locale.ROOT, "%.2f cal", s.stabilityCalibers()) : "–";
        quickInfo.setTextColor(low ? Ui.WARN : judged ? Ui.GOOD : Ui.DIM);
        quickInfo.setText(tr("Stability", "안정성") + " " + margin);
        stabilityText.setTextColor(low ? Ui.WARN : Ui.INK);
        stabilityText.setText(margin);
        stabilityBar.set(judged ? s.stabilityCalibers() : Double.NaN);
        stabilityNote.setText(judged ? String.format(Locale.ROOT, tr("%.1f %% of length  ·  at Mach %.2f", "길이의 %.1f %%  ·  Mach %.2f 기준"),
                s.stabilityPercent(), s.mach()) : tr("Shown once there are fins and a motor.", "날개와 모터를 추가하면 표시됩니다."));
        String[] values = {millimeters(s.cgX()), judged ? millimeters(s.cpX()) : "–", millimeters(s.lengthMeters()),
                millimeters(s.maxDiameterMeters()), String.format(Locale.ROOT, "%.1f g", s.massWithMotorsKg() * 1000),
                s.motors().isEmpty() ? tr("None", "없음") : s.motors()};
        for (int i = 0; i < facts.length; i++) facts[i].set(values[i], null);
        var text = new StringBuilder();
        if (low) {
            text.append(tr("Margin is below 1 caliber: consider larger fins or more nose weight.",
                    "안정성 여유가 1 cal 미만입니다. 날개를 키우거나 노즈 쪽 무게를 늘리는 것을 검토하세요."));
        }
        for (var warning : s.warnings()) text.append(text.length() > 0 ? "\n" : "").append(warning);
        note(warnings, text.toString());
    }
    private static void note(TextView view, String text) {
        view.setText(text);
        view.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
    }
    private static String millimeters(double meters) {
        return Double.isFinite(meters) ? String.format(Locale.ROOT, "%.1f mm", meters * 1000) : "–";
    }

    /** Desktop motor configuration for the open mount, in the flown configuration. */
    private void bindMotor(DesignSession.MotorState motor) {
        motorBox.setVisibility(motor == null ? View.GONE : View.VISIBLE);
        if (motor == null) return;
        motorText.setText(motorName(motor));
        motorNote.setText((motor.digest() == null ? ""
                : tr("Delay ", "지연 ") + MotorChooser.delay(motor.delay()) + (Double.isFinite(motor.delay()) ? " s  ·  " : "  ·  "))
                + String.format(Locale.ROOT, "%s %.1f × %.1f mm", DesignSession.text("TCMotorSelPan.MotorMountDimensions"),
                motor.mountDiameter() * 1000, motor.mountLength() * 1000)
                + (motor.mount() ? "" : "\n" + tr("Not a motor mount yet: choosing a motor makes it one.",
                "아직 모터 마운트가 아닙니다. 모터를 고르면 마운트로 바뀝니다.")));
    }
    private static String motorName(DesignSession.MotorState motor) {
        return motor.digest() == null ? tr("None", "없음") : motor.manufacturer() + " " + motor.designation();
    }
    /** Chooses a motor for any mount; the part that is selected stays selected. */
    private void chooseMotor(String mount, DesignSession.MotorState motor) {
        if (busy || snapshot == null || motor == null) return;
        commitPendingSetting();
        motorPicker = new MotorPicker(this, motor.mountDiameter(), false, motor.digest(), motor.delay(), (digest, delay) -> edit(s -> {
            String selected = s.selected() == null ? null : s.selected().getID().toString();
            s.select(mount);
            boolean done = s.setMotor(digest, delay);
            s.select(selected);
            return done;
        }));
        motorPicker.show();
    }

    private void bindLaunch(DesignSession.Snapshot next) {
        motorRows.removeAllViews();
        for (var mount : next.mounts()) {
            var row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(2), 0, dp(2));
            motorRows.addView(row);
            var names = Ui.column(this);
            Ui.bold(Ui.text(names, motorName(mount.motor()), 18, Ui.INK));
            Ui.text(names, mount.name(), 13, Ui.DIM);
            row.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
            var change = Ui.button(row, mount.motor().digest() == null ? tr("Choose motor", "모터 선택") : tr("Change", "변경"), null, Ui.TONAL, () -> chooseMotor(mount.id(), mount.motor()));
            change.setLayoutParams(new LinearLayout.LayoutParams(dp(112), -2));
        }
        if (next.mounts().isEmpty()) {
            Ui.text(motorRows, tr("No motor yet.", "아직 모터가 없습니다."), 14, Ui.DIM).setPadding(0, 0, 0, dp(8));
            Ui.button(motorRows, tr("Choose motor", "모터 선택"), "ic_add", Ui.TONAL, () -> doStep("motor"));
        }
        var absent = new ArrayList<String>();
        if (!next.built().containsKey("body")) absent.add(tr("Body tube", "동체"));
        if (!next.built().containsKey("fins")) absent.add(tr("Fins", "날개"));
        if (!next.built().containsKey("motor")) absent.add(tr("Motor", "모터"));
        if (!next.built().containsKey("recovery")) absent.add(tr("Recovery", "회수 장치"));
        note(missing, absent.isEmpty() ? "" : tr("Still missing: ", "아직 없는 부품: ") + String.join(", ", absent));
    }

    /**
     * Desktop-dialog style fields (component settings, launch conditions). Rebuilt only when
     * another owner or another set of fields is shown; otherwise refreshed in place so the field
     * being typed in keeps focus.
     */
    private final class FieldPanel {
        final LinearLayout box;
        final java.util.Map<String, View> views = new java.util.HashMap<>();
        private final java.util.function.BiConsumer<String, String> apply;
        private String owner;
        private List<String> keys = List.of();
        private List<ComponentFields.Field> all = List.of();
        final CompoundButton advanced;
        /** The card and the half-filled row that new fields go into. */
        private LinearLayout card, half;

        FieldPanel(LinearLayout parent, java.util.function.BiConsumer<String, String> apply) {
            this.box = Ui.column(DesignActivity.this);
            this.apply = apply;
            advanced = Ui.toggle(parent, tr("Advanced settings", "고급 설정"));
            advanced.setPadding(dp(8), 0, dp(8), 0);
            advanced.setVisibility(View.GONE);
            advanced.setOnCheckedChangeListener((v, checked) -> {
                commitPendingSetting();
                bind(owner, all, null);
                enable(!busy);
            });
            parent.addView(box);
        }

        void bind(String newOwner, List<ComponentFields.Field> every, String error) {
            all = every;
            var basic = ComponentFields.basic(every);
            advanced.setVisibility(basic.size() < every.size() ? View.VISIBLE : View.GONE);
            var fields = advanced.isChecked() ? every : basic;
            var newKeys = fields.stream().map(ComponentFields.Field::key).toList();
            binding = true;
            try {
                if (!java.util.Objects.equals(owner, newOwner) || !newKeys.equals(keys)) {
                    box.removeAllViews();
                    card = half = null;
                    views.clear();
                    for (var field : fields) views.put(field.key(), view(field));
                    owner = newOwner;
                    keys = newKeys;
                } else {
                    for (var field : fields) refresh(field, views.get(field.key()));
                }
            } finally {
                binding = false;
            }
            if (error != null && views.containsKey(error.split(":", 2)[0])) {
                String message = tr("Not applied: ", "적용하지 않음: ") + fieldMessage(error);
                if (views.get(error.split(":", 2)[0]) instanceof EditText input) {
                    input.setError(message);
                    input.requestFocus();
                }
                say(message);
                status.setTextColor(Ui.ERROR);
            }
        }

        /** One card per desktop heading; short number fields share a row in pairs. */
        private View view(ComponentFields.Field field) {
            if (field.kind() == ComponentFields.Kind.HEADER) {
                card = Ui.card(box);
                half = null;
                return Ui.section(card, field.label(), null);
            }
            if (card == null) card = Ui.card(box);
            String label = field.label();
            switch (field.kind()) {
                case INFO -> {
                    half = null;
                    return Ui.pair(card, label, (field.value() + " " + field.unit()).trim());
                }
                case TOGGLE -> {
                    half = null;
                    var check = Ui.toggle(card, label);
                    check.setChecked(field.choice() == 1);
                    check.setOnCheckedChangeListener((v, checked) -> {
                        if (!binding) apply.accept(field.key(), String.valueOf(checked));
                    });
                    return check;
                }
                case CHOICE -> {
                    half = null;
                    var spinner = Ui.spinner(card, label);
                    spinner.setAdapter(Ui.choices(DesignActivity.this, field.choices()));
                    spinner.setSelection(field.choice(), false);
                    spinner.setTag(field.choice());
                    spinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
                        @Override public void onItemSelected(android.widget.AdapterView<?> p, View v, int i, long id) {
                            if (!binding && !Integer.valueOf(i).equals(spinner.getTag())) {
                                spinner.setTag(i);
                                apply.accept(field.key(), String.valueOf(i));
                            }
                        }
                        @Override public void onNothingSelected(android.widget.AdapterView<?> p) {}
                    });
                    return spinner;
                }
                default -> {
                    boolean number = field.kind() != ComponentFields.Kind.TEXT;
                    LinearLayout parent = card;
                    if (!number || label.length() > 16) {
                        half = null;
                    } else if (half != null) {
                        parent = half;
                        half = null;
                    } else {
                        parent = half = Ui.row(card);
                    }
                    var input = Ui.input(parent, label, field.unit());
                    if (field.kind() == ComponentFields.Kind.NUMBER) {
                        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
                    } else if (field.kind() == ComponentFields.Kind.INTEGER) {
                        input.setInputType(InputType.TYPE_CLASS_NUMBER);
                    }
                    input.setText(field.value());
                    input.setTag(field.value());
                    Runnable commit = () -> {
                        String text = input.getText().toString().trim();
                        if (!binding && !text.equals(input.getTag())) apply.accept(field.key(), text);
                    };
                    input.setOnEditorActionListener((v, action, event) -> { commit.run(); return false; });
                    input.setOnFocusChangeListener((v, focused) -> { if (!focused) commit.run(); });
                    return input;
                }
            }
        }

        private void refresh(ComponentFields.Field field, View view) {
            if (view instanceof CompoundButton check) {
                check.setChecked(field.choice() == 1);
            } else if (view instanceof Spinner spinner) {
                spinner.setTag(field.choice());
                spinner.setSelection(field.choice(), false);
            } else if (view instanceof EditText input) {
                input.setTag(field.value());
                input.setError(null);
                if (!input.hasFocus() || !input.getText().toString().trim().equals(field.value())) input.setText(field.value());
            } else if (field.kind() == ComponentFields.Kind.INFO) {
                ((TextView) view).setText((field.value() + " " + field.unit()).trim());
            }
        }

        void enable(boolean enabled) { Ui.enable(box, enabled); }
    }

    /**
     * A typed but not yet applied field is applied before anything else happens (another row,
     * a tree action, a calculation): taking focus away runs its commit, queued ahead of the action.
     */
    private boolean commitPendingSetting() {
        if (binding) return false;
        View focus = getCurrentFocus();
        if (focus instanceof EditText input
                && (settingsPanel.views.containsValue(input) || conditionsPanel.views.containsValue(input))
                && !input.getText().toString().trim().equals(input.getTag())) {
            input.clearFocus();
            return true;
        }
        return false;
    }

    // ---- Files

    private void choose(int operation) {
        var intent = new Intent(operation == OPEN ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(operation == OPEN ? "*/*" : "application/octet-stream");
        if (operation == OPEN) {
            keepWhileAway();
            startActivityForResult(intent, operation);
            return;
        }
        if (snapshot == null || busy) return;
        intent.putExtra(Intent.EXTRA_TITLE, "rocketry-design.ork");
        // The design as edited, with the flight data when it is current. Kept on disk so it
        // survives the activity being recreated while the picker is open.
        jobAfterEdits(tr("Preparing ORK…", "ORK 준비 중…"), () -> {
            Files.write(pendingExportFile().toPath(), exported());
            return true;
        }, written -> {
            keepWhileAway();
            startActivityForResult(intent, operation);
        });
    }
    private byte[] exported() throws Exception {
        var flown = current;
        // Edits queued before this one have already marked the results as old on the UI thread.
        var check = new java.util.concurrent.FutureTask<>(() -> flown != null && !stale);
        runOnUiThread(check);
        return check.get() ? flown.ork() : session.export();
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (status == null) { // restarting for another language
            if (request == SAVE) pendingExportFile().delete();
            return;
        }
        if (result != RESULT_OK || data == null || data.getData() == null) {
            if (request == SAVE) pendingExportFile().delete();
            return;
        }
        Uri uri = data.getData();
        if (request == OPEN) {
            if (busy || !ready) pendingOpen = uri; else openUri(uri);
        } else if (request == SAVE) {
            saveTo(uri);
        }
    }
    private File pendingExportFile() { return new File(getCacheDir(), "pending-export.ork"); }
    private void openUri(Uri uri) {
        adopt(tr("Opening the file…", "파일을 여는 중…"), () -> {
            try (var stream = getContentResolver().openInputStream(uri)) {
                if (stream == null) throw new IOException(tr("Cannot read the file.", "파일을 읽을 수 없습니다."));
                byte[] bytes = stream.readNBytes(LIMIT + 1);
                if (bytes.length > LIMIT) throw new IOException(tr("The ORK file is larger than 8 MB.", "ORK 파일이 8 MB보다 큽니다."));
                return DesignSession.open(bytes);
            }
        }, tr("File opened.", "파일을 열었습니다."));
    }
    private void saveTo(Uri uri) {
        var file = pendingExportFile();
        job(tr("Saving ORK…", "ORK 저장 중…"), () -> {
            if (!file.exists()) throw new IOException(tr("There is nothing to save.", "저장할 내용이 없습니다."));
            byte[] bytes = Files.readAllBytes(file.toPath());
            try (var stream = getContentResolver().openOutputStream(uri, "wt")) {
                if (stream == null) throw new IOException(tr("Cannot write the file.", "파일을 저장할 수 없습니다."));
                stream.write(bytes);
            }
            file.delete();
            return true;
        }, value -> { dirty = false; say(tr("ORK saved.", "ORK를 저장했습니다.")); });
    }

    // ---- Simulation and plots

    private void calculateFlight() {
        if (busy || snapshot == null) return;
        var before = current;
        jobAfterEdits(tr("Running the simulation…", "시뮬레이션 실행 중…"),
                () -> OfflineFlight.simulate(session.export(), SEED, null), result -> show(result, before));
    }
    private void show(OfflineFlight.Result result, OfflineFlight.Result before) {
        current = result;
        previousResult = before;
        stale = false;
        staleNote.setVisibility(View.GONE);
        note(flightWarnings, String.join("\n", result.warnings()));
        // Rows of the desktop simulation table that help most.
        int[] rows = {0, 1, 6, 5, 7, 9};
        for (int i = 0; i < rows.length; i++) {
            var now = result.stats().get(rows[i]);
            headline[i].set(number(now.value(), now.unit()),
                    before == null ? null : change(before.stats().get(rows[i]).value(), now.value(), now.unit()));
        }
        previousNote.setVisibility(before == null ? View.GONE : View.VISIBLE);
        if (variables.isEmpty()) addVariables();
        resultsBox.setVisibility(View.VISIBLE);
        updatePlot();
        say(tr("Simulation finished.", "시뮬레이션을 마쳤습니다."));
        pages[LAUNCH].post(() -> pages[LAUNCH].smoothScrollTo(0, resultsBox.getTop()));
    }

    /**
     * Only the variables that help to judge a model rocket's flight; height and speed at first.
     * Speed and acceleration are the vertical ones, whose sign shows the direction (up or down).
     */
    private void addVariables() {
        var types = List.of(FlightDataType.TYPE_ALTITUDE, FlightDataType.TYPE_VELOCITY_Z, FlightDataType.TYPE_ACCELERATION_Z,
                FlightDataType.TYPE_THRUST_FORCE, FlightDataType.TYPE_DRAG_FORCE, FlightDataType.TYPE_STABILITY);
        LinearLayout row = null;
        for (int i = 0; i < types.size(); i++) {
            if (i % 2 == 0) row = Ui.row(variableBox);
            var box = Ui.check(row, types.get(i).getName(), i < 2);
            box.setOnCheckedChangeListener((v, checked) -> updatePlot());
            variables.put(types.get(i).getName(), box);
        }
    }
    private List<PlotView.Line> plotted() {
        var lines = new ArrayList<PlotView.Line>();
        int color = -1;
        for (var entry : variables.entrySet()) {
            color++; // the variable's own colour, whatever else is ticked
            var series = current.series(entry.getKey());
            if (!entry.getValue().isChecked() || series == null) continue;
            var old = previousResult == null ? null : previousResult.series(entry.getKey());
            lines.add(new PlotView.Line(series.name(), series.unit(), series.values(), old == null ? new double[0] : old.values(), color));
        }
        return lines;
    }
    private void updatePlot() {
        if (current == null) return;
        var lines = plotted();
        boolean any = !lines.isEmpty();
        noVariables.setVisibility(any ? View.GONE : View.VISIBLE);
        plot.setVisibility(any ? View.VISIBLE : View.GONE);
        enlarge.setEnabled(any);
        plot.getLayoutParams().height = dp(PlotView.height(lines));
        plot.requestLayout();
        fill(plot, lines);
    }
    private void fill(PlotView view, List<PlotView.Line> lines) {
        view.set(current.time(), previousResult == null ? new double[0] : previousResult.time(), lines, current.events());
    }
    private void showFullPlot() {
        if (current == null) return;
        plotDialog = Ui.fullScreen(this);
        var content = Ui.screen(plotDialog, tr("Plot", "그래프"), plotDialog::dismiss);
        content.setBackgroundColor(Ui.SURFACE);
        fullPlot = new PlotView(this);
        var params = new LinearLayout.LayoutParams(-1, 0, 1);
        params.setMargins(dp(12), dp(4), dp(8), dp(8));
        content.addView(fullPlot, params);
        fill(fullPlot, plotted());
        plotDialog.show();
    }

    private static String number(double value, String unit) {
        return Double.isFinite(value) ? (String.format(Locale.ROOT, "%.2f ", value) + unit).trim() : "–";
    }
    private static String change(double before, double now, String unit) {
        return tr("Before ", "이전 ") + number(before, unit)
                + (Double.isFinite(before) && Double.isFinite(now) ? String.format(Locale.ROOT, "  (%+.2f)", now - before) : "");
    }

    private void controls() {
        boolean idle = !busy && snapshot != null;
        var s = snapshot;
        create.setEnabled(idle && ready);
        open.setEnabled(idle && ready);
        save.setEnabled(idle);
        language.setEnabled(!busy);
        for (int i = 0; i < tabs.length; i++) tabs[i].setEnabled(i == DESIGN || i == COMPANY || s != null);
        calculate.setEnabled(idle && s.built().containsKey("body") && s.built().containsKey("motor"));
        progress.setVisibility(busy ? View.VISIBLE : View.INVISIBLE);
        // Typing during a calculation would be lost.
        settingsPanel.enable(!busy);
        conditionsPanel.enable(!busy);
        Ui.enable(steps, idle);
        Ui.enable(palette, idle);
        Ui.enable(motorRows, idle);
        examplesButton.setEnabled(idle && ready);
        Ui.enable(examplesCard, idle && ready);
        for (var view : undoButtons) view.setEnabled(idle && s.canUndo());
        for (var view : redoButtons) view.setEnabled(idle && s.canRedo());
        chosenDetails.setEnabled(idle);
        chosenDelete.setEnabled(idle && s.canDelete());
        int row = s == null ? -1 : s.selectedRow();
        previousPart.setEnabled(idle && row > 0);
        nextPart.setEnabled(idle && row >= 0 && row < s.rows().size() - 1);
        addHere.setEnabled(idle && s.add().stream().anyMatch(DesignSession.AddOption::enabled));
        deletePart.setEnabled(idle && s.canDelete());
        moveUp.setEnabled(idle && s.canMoveUp());
        moveDown.setEnabled(idle && s.canMoveDown());
        motorChoose.setEnabled(idle && s.motor() != null);
        motorRemove.setEnabled(idle && s.motor() != null && s.motor().digest() != null);
    }
    private <T> void job(String message, java.util.concurrent.Callable<T> task, java.util.function.Consumer<T> done) {
        if (busy) return;
        busy = true;
        controls();
        say(message);
        engine.execute(() -> {
            try {
                T result = task.call();
                runOnUiThread(() -> { if (!isDestroyed()) { busy = false; done.accept(result); controls(); } });
            } catch (Exception | LinkageError e) {
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    busy = false;
                    fail(e);
                    controls();
                });
            }
        });
    }

    // ---- Self-test: drives the real buttons and fields, then reports PASS/FAIL to logcat (tag RocketryMobile).

    private <T> T ui(java.util.concurrent.Callable<T> action) throws Exception {
        var task = new java.util.concurrent.FutureTask<>(action);
        runOnUiThread(task);
        return task.get(30, java.util.concurrent.TimeUnit.SECONDS);
    }
    private OfflineFlight.Result awaitResult(String step) throws Exception {
        long end = System.currentTimeMillis() + 180_000;
        while (ui(() -> busy)) {
            if (System.currentTimeMillis() > end) throw new IllegalStateException(step + ": timed out");
            Thread.sleep(100);
        }
        var result = ui(() -> current);
        if (result == null) throw new IllegalStateException(step + ": " + ui(() -> status.getText().toString()));
        return result;
    }
    private static void near(String what, double actual, double expected) { SelfTest.near(what, actual, expected); }
    private void idle(String step) throws Exception {
        long end = System.currentTimeMillis() + 60_000;
        while (ui(() -> busy)) {
            if (System.currentTimeMillis() > end) throw new IllegalStateException(step + ": timed out");
            Thread.sleep(50);
        }
    }
    /** Waits until the shown tree satisfies {@code condition}. */
    private void awaitTree(String step, java.util.function.Predicate<DesignSession.Snapshot> condition) throws Exception {
        long end = System.currentTimeMillis() + 30_000;
        while (!ui(() -> !busy && snapshot != null && condition.test(snapshot))) {
            if (System.currentTimeMillis() > end) {
                throw new IllegalStateException("Component tree " + step + ": " + ui(() -> snapshot == null ? "no tree"
                        : snapshot.rows().size() + " rows, selected " + snapshot.selectedRow() + ", " + status.getText()));
            }
            Thread.sleep(100);
        }
    }
    /** Renders one view off screen and counts non-background pixels. */
    private int drawnPixels(rocketry.figure.RocketFigureData figure, rocketry.figure.RocketFigureData.View view) {
        var probe = new RocketView(this);
        probe.setData(figure);
        probe.setSheet(false);
        probe.setView(view);
        int w = dp(360), h = dp(200);
        probe.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        probe.layout(0, 0, w, h);
        var bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
        probe.draw(new Canvas(bitmap));
        int[] pixels = new int[w * h];
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
        bitmap.recycle();
        int count = 0;
        for (int p : pixels) if ((p >>> 24) > 0x40) count++;
        return count;
    }
    /** Taps the drawing at a model point (metres). */
    private void touch(double x, double y) {
        float[] at = rocketView.toPixels(x, y);
        long t = android.os.SystemClock.uptimeMillis();
        for (int action : new int[]{android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP}) {
            var event = android.view.MotionEvent.obtain(t, t, action, at[0], at[1], 0);
            rocketView.dispatchTouchEvent(event);
            event.recycle();
        }
    }
    /** Sends a real two-finger spread to the drawing. */
    private void spread(View target) {
        var ids = new android.view.MotionEvent.PointerProperties[2];
        for (int i = 0; i < 2; i++) {
            ids[i] = new android.view.MotionEvent.PointerProperties();
            ids[i].id = i;
            ids[i].toolType = android.view.MotionEvent.TOOL_TYPE_FINGER;
        }
        long start = android.os.SystemClock.uptimeMillis();
        int second = 1 << android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT;
        int steps = 12;
        for (int i = -2; i <= steps + 2; i++) {
            int action = i == -2 ? android.view.MotionEvent.ACTION_DOWN
                    : i == -1 ? android.view.MotionEvent.ACTION_POINTER_DOWN | second
                    : i == steps + 1 ? android.view.MotionEvent.ACTION_POINTER_UP | second
                    : i == steps + 2 ? android.view.MotionEvent.ACTION_UP : android.view.MotionEvent.ACTION_MOVE;
            int count = i == -2 || i == steps + 2 ? 1 : 2;
            float reach = dp(90 + 6 * Math.max(0, Math.min(steps, i))); // Android ignores spans under 27 mm
            var at = new android.view.MotionEvent.PointerCoords[2];
            for (int k = 0; k < 2; k++) {
                at[k] = new android.view.MotionEvent.PointerCoords();
                at[k].x = target.getWidth() / 2f + (k == 0 ? -reach : reach);
                at[k].y = target.getHeight() / 2f;
                at[k].pressure = at[k].size = 1;
            }
            var event = android.view.MotionEvent.obtain(start, start + 16L * (i + 2), action, count, ids, at, 0, 0, 1, 1, 0, 0,
                    android.view.InputDevice.SOURCE_TOUCHSCREEN, 0);
            target.dispatchTouchEvent(event);
            event.recycle();
        }
    }
    private static void check(boolean condition, String what) {
        if (!condition) throw new IllegalStateException(what);
    }
    private void type(EditText field, String value, boolean done) throws Exception {
        ui(() -> {
            field.requestFocus();
            field.setText(value);
            if (done) field.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
            return null;
        });
    }

    private void selfTest() {
        String report;
        try {
            // 0. Company links; the app starts with a nose cone only.
            checkCompany();
            String licenses = licenses();
            for (String part : List.of("GNU GENERAL PUBLIC LICENSE", "Additional permission", "frank asseg", "Eclipse Distribution License", "QOS.ch", "Apache License")) {
                check(licenses.contains(part), "License text missing: " + part);
            }
            check(ui(() -> snapshot.rows().size() == 3 && snapshot.built().keySet().equals(java.util.Set.of("nose"))
                    && figureBox.getVisibility() == View.VISIBLE && !calculate.isEnabled() && !dirty
                    && heading.getText().toString().equals(Builder.newName())), "Start is not a lone nose cone");

            // OpenRocket's examples are on the first screen, drawn one by one; a tile opens that rocket's page.
            check(ui(() -> examplesCard.getVisibility() == View.VISIBLE && examplesButton.getVisibility() == View.GONE && chosenCard.getVisibility() == View.GONE
                    && exampleTiles.size() == 9 && exampleRow.getChildCount() == 9), "Examples on the first screen");
            long tiles = System.currentTimeMillis() + 60_000;
            while (!ui(() -> exampleTiles.values().stream().allMatch(v -> v.data() != null))) {
                check(System.currentTimeMillis() < tiles, "Example tiles not drawn");
                Thread.sleep(100);
            }
            ui(() -> exampleRow.getChildAt(2).performClick());
            long opening = System.currentTimeMillis() + 30_000;
            while (!ui(() -> examples.open != null && examples.drawing.data() != null && examples.cards.isEmpty())) {
                check(System.currentTimeMillis() < opening, "Example page from its tile");
                Thread.sleep(100);
            }
            ui(() -> { examples.dialog.dismiss(); return null; });
            check(ui(() -> snapshot.rows().size() == 3 && !dirty), "Example opened without asking");

            // 1. Build in order with the steps; fins need a body first.
            ui(() -> stepRows.get("fins").performClick());
            check(ui(() -> snapshot.rows().size() == 3 && tileDialog == null && status.getCurrentTextColor() == Ui.ERROR), "Fins without a body");
            ui(() -> stepRows.get("body").performClick());
            awaitTree("add body", s -> s.built().containsKey("body") && dirty && chosenCard.getVisibility() == View.VISIBLE
                    && examplesCard.getVisibility() == View.GONE && examplesButton.getVisibility() == View.VISIBLE);
            ui(() -> stepRows.get("fins").performClick());
            check(ui(() -> tileDialog.isShowing() && dialogTiles.size() == 4), "Fin shapes not offered");
            ui(() -> dialogTiles.get("Trapezoidal").performClick());
            awaitTree("add fins", s -> s.built().containsKey("fins"));
            ui(() -> stepRows.get("motor").performClick());
            // The motor is chosen first (the default one is on top and preselected); closing adds nothing.
            int withoutMotor = ui(() -> snapshot.rows().size());
            check(ui(() -> motorPicker.dialog.isShowing() && motorPicker.shown().get(0).digest().equals(Builder.MOTOR)
                    && motorPicker.chosen().row().digest().equals(Builder.MOTOR) && motorPicker.details.getText().toString().equals("Estes A3-4T")
                    && motorPicker.shown().stream().anyMatch(r -> r.diameter() > 0.017)
                    && motorPicker.shown().stream().allMatch(r -> r.diameter() < 0.0185)), "Motor choice");
            ui(() -> { motorPicker.dialog.dismiss(); return null; });
            check(ui(() -> snapshot.rows().size() == withoutMotor && snapshot.mounts().isEmpty()), "Motor added without a choice");
            ui(() -> stepRows.get("motor").performClick());
            ui(() -> motorPicker.use.performClick());
            awaitTree("add motor", s -> s.mounts().size() == 1 && Builder.MOTOR.equals(s.mounts().get(0).motor().digest()));
            check(ui(() -> snapshot.mounts().get(0).motor().designation()).equals("A3-4T"), "Default motor name");
            ui(() -> stepRows.get("recovery").performClick());
            ui(() -> dialogTiles.get("Parachute").performClick());
            awaitTree("add parachute", s -> s.built().size() == 5 && calculate.isEnabled() && missing.getVisibility() == View.GONE);
            check(ui(() -> tab) == DESIGN && ui(() -> stabilityText.getText().toString()).contains("cal"), "Design page after building");

            // 2. Tabs, both views, pinch zoom, and every part by touch (selected here, edited on its page).
            for (int i = 0; i < tabs.length; i++) {
                int index = i;
                ui(() -> tabs[index].performClick());
                check(ui(() -> {
                    for (int k = 0; k < pages.length; k++) {
                        if ((pages[k].getVisibility() == View.VISIBLE) != (k == index)) return false;
                    }
                    return (figureBox.getVisibility() == View.VISIBLE) == (index == DESIGN) && listBox.getVisibility() == View.VISIBLE;
                }), "Tab " + index + " shows the wrong page");
            }
            ui(() -> tabs[DESIGN].performClick());
            ui(() -> backView.performClick());
            check(ui(() -> rocketView.view()) == RocketFigureData.View.BACK, "Back view button");
            ui(() -> sideView.performClick());
            for (var view : RocketFigureData.View.values()) {
                check(ui(() -> drawnPixels(snapshot.figure(), view)) > 300, view + " view is empty");
            }
            ui(() -> { spread(rocketView); return null; });
            check(ui(() -> rocketView.zoom()) > 1.3f, "Pinch zoom");
            ui(() -> sideView.performClick());
            check(ui(() -> rocketView.zoom()) == 1, "Zoom not reset");
            record Touch(double x, double y, String icon, String setting) {}
            for (var touch : List.of(new Touch(0.200, 0.0, "bodytube", "OuterRadius"), new Touch(0.295, 0.028, "trapezoidfin", "RootChord"),
                    new Touch(0.272, 0.002, "innertube", "OuterRadius"), new Touch(0.106, 0.0, "parachute", "Diameter"),
                    new Touch(0.030, 0.0, "nosecone", "Length"))) {
                ui(() -> { touch(touch.x(), touch.y()); return null; });
                awaitTree("touch " + touch.icon(), s -> tab == DESIGN && s.selectedRow() >= 0
                        && s.rows().get(s.selectedRow()).icon().equals(touch.icon())
                        && s.rows().get(s.selectedRow()).name().contentEquals(chosenName.getText()));
                ui(() -> chosenDetails.performClick());
                awaitTree("open " + touch.icon(), s -> tab == PARTS && detailBox.getVisibility() == View.VISIBLE
                        && listBox.getVisibility() == View.GONE && chosenName.getText().toString().contentEquals(detailName.getText())
                        && settingsPanel.views.containsKey(touch.setting()));
                ui(() -> { goBack(); return null; });
                check(ui(() -> tab == PARTS && listBox.getVisibility() == View.VISIBLE), "Back to the parts list");
                ui(() -> { goBack(); return null; });
                check(ui(() -> tab) == DESIGN, "Back to the design");
            }

            // A part's page shows the part larger than the design page does.
            ui(() -> { openPart(snapshot.built().get("fins")); return null; });
            awaitTree("fins page", s -> tab == PARTS && s.built().get("fins").equals(s.selectedId()));
            long drawn = System.currentTimeMillis() + 10_000;
            while (!ui(() -> {
                float[] a = detailView.toPixels(0, 0), b = detailView.toPixels(0.1, 0);
                return a != null && b[0] - a[0] > 1.5f * (rocketView.toPixels(0.1, 0)[0] - rocketView.toPixels(0, 0)[0]);
            })) {
                check(System.currentTimeMillis() < drawn, "Fins not enlarged on their page");
                Thread.sleep(50);
            }
            ui(() -> tabs[DESIGN].performClick());
            ui(() -> { pick(snapshot.built().get("nose")); return null; });
            awaitTree("nose again", s -> s.built().get("nose").equals(s.selectedId()));

            // 3. The palette adds to the body even with the nose selected; undo and redo.
            check(ui(() -> paletteTiles.size()) == 18, "Palette");
            int parts = ui(() -> snapshot.rows().size());
            ui(() -> paletteTiles.get("Launchlug").performClick());
            awaitTree("palette lug", s -> s.rows().size() == parts + 1 && s.rows().get(s.selectedRow()).icon().equals("launchlug")
                    && s.rows().get(s.selectedRow()).depth() == 3);
            ui(() -> undoButtons.get(0).performClick());
            awaitTree("undo", s -> s.rows().size() == parts);
            ui(() -> redoButtons.get(0).performClick());
            awaitTree("redo", s -> s.rows().size() == parts + 1);
            ui(() -> undoButtons.get(0).performClick());
            awaitTree("undo again", s -> s.rows().size() == parts);

            // Freeform fins open their editor: drag, typed position, new point, crossing lines, apply, undo.
            ui(() -> paletteTiles.get("Freeform").performClick());
            awaitTree("freeform fins", s -> s.fin() != null && finEditor != null && finEditor.dialog.isShowing());
            long shapeDrawn = System.currentTimeMillis() + 10_000;
            while (!ui(() -> finEditor.view.getWidth() > 0 && finEditor.view.px(10) > finEditor.view.px(0))) {
                check(System.currentTimeMillis() < shapeDrawn, "Fin editor not drawn");
                Thread.sleep(50);
            }
            double[] corner = ui(() -> finEditor.points.get(1).clone());
            check(ui(() -> !finEditor.apply.isEnabled()), "Unchanged shape can be applied");
            ui(() -> {
                var view = finEditor.view;
                float x = view.px(corner[0]), y = view.py(corner[1]), to = view.px(corner[0] + 6);
                long now = android.os.SystemClock.uptimeMillis();
                float[][] path = {{x, 0}, {(x + to) / 2, 2}, {to, 2}, {to, 1}};
                for (float[] step : path) {
                    var event = android.view.MotionEvent.obtain(now, now, (int) step[1], step[0], y, 0);
                    view.dispatchTouchEvent(event);
                    event.recycle();
                }
                return null;
            });
            check(ui(() -> finEditor.selected == 1 && Math.abs(finEditor.points.get(1)[0] - corner[0] - 6) < 0.6
                    && finEditor.apply.isEnabled()), "Fin point not dragged: " + ui(() -> finEditor.points.get(1)[0] - corner[0]));
            ui(() -> { finEditor.back.setText("20"); finEditor.height.setText("30"); return null; });
            ui(() -> finEditor.add.performClick());
            check(ui(() -> finEditor.points.size() == 5 && finEditor.selected == 2 && finEditor.points.get(1)[0] == 20), "Fin point not added");
            ui(() -> { finEditor.back.setText("-30"); finEditor.height.setText("10"); return null; });
            check(ui(() -> !finEditor.apply.isEnabled()), "Crossing fin lines accepted");
            ui(() -> { finEditor.back.setText("35"); finEditor.height.setText("40"); return null; });
            ui(() -> finEditor.apply.performClick());
            awaitTree("fin shape", s -> s.fin() != null && s.fin().points().length == 5 && Math.abs(s.fin().points()[2][1] - 40) < 1e-6);
            ui(() -> { openPart(snapshot.selectedId()); return null; });
            awaitTree("freeform page", s -> detailBox.getVisibility() == View.VISIBLE && finBox.getVisibility() == View.VISIBLE);
            ui(() -> undoButtons.get(0).performClick());
            awaitTree("undo fin shape", s -> s.fin() != null && s.fin().points().length == 4);
            ui(() -> tabs[DESIGN].performClick());
            ui(() -> undoButtons.get(0).performClick());
            awaitTree("undo freeform fins", s -> s.rows().size() == parts);

            // 4. Simulation on the launch tab: results, several variables in one plot, zoom, full screen.
            ui(() -> tabs[LAUNCH].performClick());
            check(ui(() -> conditionsBox.getVisibility() == View.GONE && resultsBox.getVisibility() == View.GONE), "Launch page");
            ui(() -> calculate.performClick());
            var flight = awaitResult("Simulation");
            near("Built rocket apogee", flight.apogeeMeters(), SelfTest.BUILT_APOGEE);
            near("Built rocket landing", flight.landingSpeedMetersPerSecond(), SelfTest.BUILT_LANDING);
            check(ui(() -> tab == LAUNCH && resultsBox.getVisibility() == View.VISIBLE && variables.size() == 6
                    && plot.lines().size() == 2 && plot.max(FlightDataType.TYPE_ALTITUDE.getName()) > 50), "Results");
            for (var type : List.of(FlightDataType.TYPE_THRUST_FORCE, FlightDataType.TYPE_DRAG_FORCE)) {
                ui(() -> variables.get(type.getName()).performClick());
            }
            check(ui(() -> plot.lines().size() == 4 && plot.lines().stream().map(PlotView.Line::unit).distinct().count() == 3), "Four variables");
            long laidOut = System.currentTimeMillis() + 10_000;
            while (ui(() -> plot.isLayoutRequested() || plot.getHeight() != dp(PlotView.height(plot.lines())))) {
                check(System.currentTimeMillis() < laidOut, "Plot did not grow");
                Thread.sleep(50);
            }
            Thread.sleep(300); // drawn once, so touches have axes
            ui(() -> { spread(plot); return null; });
            check(ui(() -> plot.zoom()) > 1.3, "Plot zoom " + ui(() -> plot.zoom()));
            ui(() -> variables.get(FlightDataType.TYPE_DRAG_FORCE.getName()).performClick());
            check(ui(() -> plot.zoom() > 1.3 && plot.lines().size() == 3), "Zoom lost with another choice");
            ui(() -> { plot.showAll(); return null; });
            check(ui(() -> plot.zoom()) == 1, "Plot not reset");
            // Signed values in separate plots; the time of every event below the time axis, without overlaps.
            check(ui(() -> plot.lines().get(1).name().equals(FlightDataType.TYPE_VELOCITY_Z.getName())
                    && java.util.Arrays.stream(plot.lines().get(1).values()).min().orElse(0) < -1 && plot.panels() == 3), "Signed speed");
            check(ui(() -> current.events().stream().filter(OfflineFlight.Event::ejection).count()) == 1, "Ejection " + flight.events());
            Thread.sleep(300); // drawn again without zoom
            check(ui(() -> {
                var marks = plot.marks();
                if (marks.size() != current.events().size() || marks.size() < 4) return false;
                for (int i = 0; i < marks.size(); i++) {
                    var mark = marks.get(i);
                    if (!mark.text().matches(".+ \\d+\\.\\d\\d s") || mark.area().left < 0 || mark.area().right > plot.getWidth()
                            || mark.area().bottom > plot.getHeight()) return false;
                    for (int k = 0; k < i; k++) if (android.graphics.RectF.intersects(mark.area(), marks.get(k).area())) return false;
                }
                return true;
            }), "Event times: " + ui(() -> plot.marks()));
            ui(() -> enlarge.performClick());
            check(ui(() -> plotDialog.isShowing() && fullPlot.lines().size() == 3), "Full-screen plot");
            check(ui(() -> fullPlot.panels() == 3), "Separate plots");
            ui(() -> { plotDialog.dismiss(); return null; });
            for (var box : ui(() -> List.copyOf(variables.values()))) ui(() -> { box.setChecked(false); return null; });
            check(ui(() -> noVariables.getVisibility() == View.VISIBLE && !enlarge.isEnabled()), "Nothing ticked");
            ui(() -> { variables.get(FlightDataType.TYPE_ALTITUDE.getName()).setChecked(true); return null; });

            // 5. A part's settings: number, old results marked, refused value, undo, material, advanced.
            ui(() -> tabs[PARTS].performClick());
            ui(() -> tree.getChildAt(3).performClick());
            awaitTree("body page", s -> detail && s.rows().get(3).id().equals(s.selectedId()) && settingsPanel.views.get("Length") instanceof EditText);
            var length = (EditText) ui(() -> settingsPanel.views.get("Length"));
            check(ui(() -> length.getText().toString()).equals("240"), "Body length " + length.getText());
            double whole = ui(() -> snapshot.figure().summary.lengthMeters());
            type(length, "260", true);
            awaitTree("length 260 mm", s -> Math.abs(s.figure().summary.lengthMeters() - whole - 0.020) < 1e-9);
            check(ui(() -> stale && staleNote.getVisibility() == View.VISIBLE), "Old results not marked");
            type(length, "-5", true);
            long until = System.currentTimeMillis() + 30_000;
            while (ui(() -> length.getError() == null)) {
                check(System.currentTimeMillis() < until, "Negative length not flagged");
                Thread.sleep(50);
            }
            ui(() -> { length.requestFocus(); length.setText("-7"); calculate.performClick(); return null; });
            idle("Refused value");
            check(ui(() -> current == flight && stale), "Flew with a refused value");
            ui(() -> undoButtons.get(0).performClick());
            awaitTree("undo length", s -> Math.abs(s.figure().summary.lengthMeters() - whole) < 1e-9);
            var material = (Spinner) ui(() -> settingsPanel.views.get("Material"));
            double structure = ui(() -> snapshot.figure().summary.massWithoutMotorsKg());
            ui(() -> { material.setSelection(material.getSelectedItemPosition() == 0 ? 1 : 0); return null; });
            awaitTree("material", s -> s.figure().summary.massWithoutMotorsKg() != structure);
            ui(() -> undoButtons.get(0).performClick());
            awaitTree("undo material", s -> Math.abs(s.figure().summary.massWithoutMotorsKg() - structure) < 1e-12);
            // Density and mass are shown; a typed mass replaces the calculated one.
            check(ui(() -> settingsPanel.views.get("MaterialDensity") instanceof TextView density && density.getText().toString().endsWith("g/cm³")
                    && settingsPanel.views.get("CalculatedMass") instanceof TextView mass && mass.getText().toString().endsWith(" g")
                    && !settingsPanel.views.containsKey("OverrideMass")), "Density and mass");
            ui(() -> ((CompoundButton) settingsPanel.views.get("MassOverridden")).performClick());
            awaitTree("typed mass", s -> settingsPanel.views.get("OverrideMass") instanceof EditText
                    && Math.abs(s.figure().summary.massWithoutMotorsKg() - structure) < 1e-9);
            double tube = Double.parseDouble(ui(() -> ((EditText) settingsPanel.views.get("OverrideMass")).getText().toString())) / 1000;
            type((EditText) ui(() -> settingsPanel.views.get("OverrideMass")), "12", true);
            awaitTree("12 g", s -> Math.abs(s.figure().summary.massWithoutMotorsKg() - structure + tube - 0.012) < 1e-6
                    && s.rows().get(3).size().endsWith("12 g"));
            ui(() -> undoButtons.get(0).performClick());
            ui(() -> undoButtons.get(0).performClick());
            awaitTree("undo mass", s -> Math.abs(s.figure().summary.massWithoutMotorsKg() - structure) < 1e-12
                    && !settingsPanel.views.containsKey("OverrideMass"));
            check(ui(() -> !settingsPanel.views.containsKey("Filled")), "Advanced setting shown as basic");
            ui(() -> settingsPanel.advanced.performClick());
            check(ui(() -> settingsPanel.views.get("Filled") instanceof CompoundButton), "Advanced settings not shown");
            ui(() -> nextPart.performClick());
            awaitTree("next part", s -> s.rows().get(4).id().equals(s.selectedId()) && detailBox.getVisibility() == View.VISIBLE);
            // Exact placement by the desktop's rules, then delete: back to the list.
            ui(() -> tabs[PARTS].performClick());
            ui(() -> tree.getChildAt(3).performClick());
            awaitTree("body page again", s -> s.rows().get(3).id().equals(s.selectedId()));
            ui(() -> addHere.performClick());
            ui(() -> dialogTiles.get("MassComponent").performClick());
            awaitTree("add here", s -> s.rows().size() == parts + 1 && s.rows().get(s.selectedRow()).icon().equals("mass"));
            ui(() -> deletePart.performClick());
            awaitTree("delete", s -> s.rows().size() == parts && listBox.getVisibility() == View.VISIBLE);

            // 6. Motor from the launch tab (the selected part stays selected), and from its mount's page.
            ui(() -> tabs[LAUNCH].performClick());
            var mount = ui(() -> snapshot.mounts().get(0));
            String selected = ui(() -> snapshot.selectedId());
            ui(() -> { chooseMotor(mount.id(), mount.motor()); return null; });
            var picker = ui(() -> motorPicker);
            check(ui(() -> picker.dialog.isShowing() && picker.chosen() != null && picker.fitMount.isChecked()
                    && picker.chosen().row().digest().equals(Builder.MOTOR) && picker.shown().size() > 1), "Motor screen");
            var another = ui(() -> picker.shown().stream().filter(r -> !r.digest().equals(Builder.MOTOR)).findFirst().orElseThrow());
            int at = ui(() -> picker.shown().indexOf(another));
            ui(() -> picker.rows.getChildAt(at).performClick());
            check(ui(() -> picker.chosen().row().digest().equals(another.digest()) && picker.curve.lines().size() == 1), "Motor row");
            ui(() -> picker.use.performClick());
            awaitTree("other motor", s -> another.digest().equals(s.mounts().get(0).motor().digest())
                    && java.util.Objects.equals(selected, s.selectedId()) && !motorPicker.dialog.isShowing());
            ui(() -> { openPart(mount.id()); return null; });
            awaitTree("mount page", s -> motorBox.getVisibility() == View.VISIBLE && s.motor() != null);
            ui(() -> motorRemove.performClick());
            awaitTree("remove motor", s -> !s.built().containsKey("motor") && !calculate.isEnabled() && missing.getVisibility() == View.VISIBLE);
            ui(() -> undoButtons.get(0).performClick());
            awaitTree("undo remove", s -> another.digest().equals(s.motor().digest()));
            ui(() -> undoButtons.get(0).performClick());
            awaitTree("undo motor", s -> Builder.MOTOR.equals(s.motor().digest()));

            // 7. Launch conditions are closed at first; wind changes the next run, shown with the previous one.
            ui(() -> tabs[LAUNCH].performClick());
            ui(() -> conditionsToggle.performClick());
            var wind = (EditText) ui(() -> conditionsPanel.views.get("Average"));
            check(wind != null && ui(() -> conditionsBox.getVisibility() == View.VISIBLE), "Launch conditions");
            type(wind, "3", false); // applied by the button, without the done key
            ui(() -> calculate.performClick());
            idle("Windy simulation");
            check(ui(() -> current != flight && !stale && previousNote.getVisibility() == View.VISIBLE
                    && headline[0].before.getVisibility() == View.VISIBLE), "Second run: " + ui(() -> status.getText().toString()));

            // 8. Save with the same writer as the picker, then open it zipped, as the desktop saves it.
            var file = new File(getCacheDir(), "selftest.ork");
            byte[] saved = engine.submit(this::exported).get();
            check(java.util.Arrays.equals(saved, ui(() -> current.ork())), "Current flight data not saved");
            Files.write(pendingExportFile().toPath(), saved);
            ui(() -> { saveTo(Uri.fromFile(file)); return null; });
            idle("Save");
            check(java.util.Arrays.equals(saved, Files.readAllBytes(file.toPath())) && ui(() -> !dirty), "ORK save");
            Files.write(file.toPath(), SelfTest.zipped(saved));
            ui(() -> { openUri(Uri.fromFile(file)); return null; });
            idle("Open");
            file.delete();
            check(ui(() -> snapshot.rows().size() == parts && snapshot.built().size() == 5 && current == null && !dirty && tab == DESIGN
                    && resultsBox.getVisibility() == View.GONE), "Zipped ORK: " + ui(() -> status.getText().toString()));

            // 9. Examples: all shown and flown; one opens as the design.
            ui(() -> examplesButton.performClick());
            long end = System.currentTimeMillis() + 120_000;
            while (!ui(() -> examples.cards.size() == Builder.EXAMPLES.size()
                    && Builder.EXAMPLES.stream().allMatch(e -> examples.flown(e.key())))) {
                check(System.currentTimeMillis() < end, "Examples: " + ui(() -> examples.cards.keySet().toString()));
                Thread.sleep(100);
            }
            ui(() -> examples.cards.get("elliptical").performClick());
            check(ui(() -> examples.open.isEnabled() && examples.drawing.data() != null), "Example page");
            ui(() -> examples.open.performClick());
            idle("Open example");
            check(ui(() -> !examples.dialog.isShowing() && heading.getText().toString().equals(Builder.EXAMPLES.stream().filter(e -> e.key().equals("elliptical")).findFirst().orElseThrow().name())
                    && snapshot.built().size() == 5 && !dirty), "Example not opened: " + ui(() -> heading.getText().toString()));

            // 10. A design survives a restart, but only while the app is away; older state files are dropped.
            var editedKept = ui(this::kept);
            int kept = ui(() -> snapshot.rows().size());
            engine.submit(() -> { store(editedKept); return null; }).get();
            var back = engine.submit(this::stored).get();
            check(back != null && back.session().snapshot().rows().size() == kept && keptState().exists(), "Design not kept for a restart");
            ui(() -> { keepWhileAway(); return null; });
            check(engine.submit(() -> keptState().exists()).get(), "Design not kept behind another app");
            ui(() -> { backFromOutside(); return null; });
            check(!engine.submit(() -> keptState().exists()).get(), "Kept design left after returning");
            Files.write(keptState().toPath(), "title=old\ndirty=true\ntab=0\n".getBytes());
            check(engine.submit(this::stored).get() == null && !keptState().exists(), "Old state file not dropped");

            // 11. Shared engine checks (same as the PC run).
            report = "PASS: ui ok (company links and mail, nose cone start, building steps, palette, every part by touch, part pages, "
                    + "undo, refused values, typed mass, freeform fin editor, motor choice, simulation, plots, zoom, event times, examples on the first screen, launch conditions, "
                    + "save, zipped ORK, examples, design kept), " + SelfTest.run();
        } catch (Throwable e) {
            Log.e(TAG, "Self-test failed", e);
            report = "FAIL: " + e;
        }
        // Nothing of the test stays in the app: a fresh design and no stored state.
        String result = report;
        try {
            ui(() -> {
                for (var dialog : new Dialog[]{tileDialog, plotDialog, examples == null ? null : examples.dialog,
                        motorPicker == null ? null : motorPicker.dialog, finEditor == null ? null : finEditor.dialog}) {
                    if (dialog != null) dialog.dismiss();
                }
                if (conditionsToggle.isChecked()) conditionsToggle.performClick();
                if (settingsPanel.advanced.isChecked()) settingsPanel.advanced.performClick();
                return null;
            });
            idle("Clean up");
            ui(() -> { newDesign(); return null; });
            idle("Clean up");
            engine.submit(this::forget).get();
            check(ui(() -> snapshot.rows().size() == 3 && !dirty && current == null
                    && heading.getText().toString().equals(Builder.newName())), "Test design left in the app");
        } catch (Throwable e) {
            Log.e(TAG, "Clean-up failed", e);
            result = "FAIL: clean-up " + e;
        }
        String shown = result;
        Log.i(TAG, shown);
        runOnUiThread(() -> status.setText(shown));
    }

    /** Presses every company link; nothing is opened, the requests are checked instead. */
    private void checkCompany() throws Exception {
        boolean korean = Lang.current().tag().equals("ko");
        var sent = new java.util.ArrayList<Intent>();
        ui(() -> { outside = sent::add; tabs[COMPANY].performClick(); return null; });
        try {
            var expected = new java.util.ArrayList<>(List.of(CompanyPage.PRODUCTS, CompanyPage.PROGRAMS, CompanyPage.ABOUT, "tel", "mail"));
            if (korean) expected.add(CompanyPage.KAKAO);
            expected.addAll(List.of(CompanyPage.INQUIRY, CompanyPage.SITE, CompanyPage.INSTAGRAM, CompanyPage.YOUTUBE, CompanyPage.BLOG));
            if (!List.copyOf(company.links.keySet()).equals(expected)) throw new IllegalStateException("Company links: " + company.links.keySet());
            for (String key : expected) {
                if (key.equals("mail")) continue;
                sent.clear();
                ui(() -> company.links.get(key).performClick());
                boolean call = key.equals("tel");
                String target = call ? (korean ? "tel:01028893950" : "tel:+821028893950") : key;
                if (sent.size() != 1 || !sent.get(0).getAction().equals(call ? Intent.ACTION_DIAL : Intent.ACTION_VIEW)
                        || !sent.get(0).getDataString().equals(target) || !call && !target.startsWith("https://")
                        || sent.get(0).getExtras() != null) {
                    throw new IllegalStateException("Company link " + key + ": " + sent);
                }
            }
            for (String topic : List.of("kit", "class", "partner", "app")) {
                sent.clear();
                ui(() -> company.links.get("mail").performClick());
                if (!ui(() -> company.dialog.isShowing() && company.topics.size() == 4)) throw new IllegalStateException("Mail topics not shown");
                ui(() -> company.topics.get(topic).performClick());
                String mail = sent.size() == 1 ? Uri.decode(sent.get(0).getDataString()) : "";
                boolean version = mail.contains("&body=") && mail.contains(getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
                if (!mail.startsWith("mailto:" + CompanyPage.EMAIL + "?subject=[Rocketry Design] ") || version != topic.equals("app")
                        || !version && mail.contains("body=") || !sent.get(0).getAction().equals(Intent.ACTION_SENDTO)
                        || sent.get(0).getExtras() != null || ui(() -> company.dialog.isShowing())) {
                    throw new IllegalStateException("Mail " + topic + ": " + mail);
                }
            }
            // Without a matching app the address is shown instead.
            ui(() -> { outside = i -> { throw new android.content.ActivityNotFoundException(); }; company.links.get("tel").performClick(); return null; });
            if (!ui(() -> status.getText().toString()).endsWith(korean ? "01028893950" : "+821028893950")) {
                throw new IllegalStateException("No phone app: " + ui(() -> status.getText().toString()));
            }
        } finally {
            ui(() -> { outside = this::startActivity; backFromOutside(); tabs[DESIGN].performClick(); return null; });
        }
    }

    private void license() {
        Ui.show(new AlertDialog.Builder(this)
                .setTitle(tr("Engine & license", "엔진 및 라이선스"))
                .setMessage("Rocketry Design\n\nSimulation engine, design drawing and component icons based on OpenRocket 24.12\n"
                        + "Copyright © Sampo Niskanen and contributors\nGPL-3.0-or-later\n"
                        + "https://github.com/openrocket/openrocket\n\n"
                        + tr("This is an independent app based on OpenRocket, not an official OpenRocket app.",
                             "OpenRocket을 기반으로 만든 별도의 앱이며, OpenRocket 공식 앱이 아닙니다.") + "\n\n"
                        + (CompanyPage.SOURCE.isEmpty() ? "" : tr("Source code", "소스 코드") + ": " + CompanyPage.SOURCE + "\n\n")
                        + tr("This program comes with no warranty. You may share and change it under the GPL.",
                             "이 프로그램은 어떠한 보증도 제공하지 않으며, GPL에 따라 공유하고 수정할 수 있습니다.") + "\n\n"
                        + tr("Predictions are estimates that depend on the design and launch conditions. They do not show that a launch is safe.",
                             "예측값은 설계와 발사 조건에 따라 달라지는 추정값이며, 발사가 안전하다는 뜻이 아닙니다."))
                .setNeutralButton(tr("Read the license", "라이선스 전문"), (dialog, which) -> licenseText())
                .setPositiveButton(android.R.string.ok, null).create());
    }

    /** The GPL (with OpenRocket's additional permission) and the libraries' licenses, always in English. */
    private static String licenses() throws IOException {
        var text = new StringBuilder();
        for (String name : List.of("LICENSE.TXT", "THIRD_PARTY.TXT")) {
            try (var stream = DesignActivity.class.getResourceAsStream("/" + name)) {
                if (stream == null) throw new IOException(name);
                text.append(new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)).append("\n\n\n");
            }
        }
        return text.toString();
    }

    private void licenseText() {
        String text;
        try {
            text = licenses();
        } catch (IOException e) {
            fail(e);
            return;
        }
        Ui.show(new AlertDialog.Builder(this).setTitle(tr("Read the license", "라이선스 전문")).setMessage(text)
                .setPositiveButton(android.R.string.ok, null).create());
    }

    private void privacy() {
        Ui.show(new AlertDialog.Builder(this)
                .setTitle(tr("Privacy", "개인정보 안내"))
                .setMessage(tr("This app does not collect or share personal data. It has no internet access, ads or analytics.",
                        "이 앱은 개인정보를 수집하거나 공유하지 않으며, 인터넷 연결·광고·사용 분석 기능이 없습니다.") + "\n\n"
                        + tr("Designs stay on your device unless you save them somewhere else. The app reads and saves files only where you choose.",
                        "설계는 다른 곳에 저장하지 않는 한 기기에만 보관됩니다. 파일은 직접 선택한 위치에서만 열고 저장합니다.") + "\n\n"
                        + tr("Links, calls and email open in other apps, which follow their own privacy policies. If you contact us, we receive what you send.",
                        "링크·전화·이메일은 다른 앱에서 열리며, 해당 앱과 서비스의 개인정보 처리방침이 적용됩니다. 문의하시면 보내신 내용이 로켓트리에 전달됩니다.")
                        + "\n\n" + CompanyPage.EMAIL + (CompanyPage.PRIVACY.isEmpty() ? "" : "\n" + CompanyPage.PRIVACY))
                .setNeutralButton(tr("Privacy policy", "개인정보처리방침"), (dialog, which) -> company.open(CompanyPage.PRIVACY))
                .setPositiveButton(android.R.string.ok, null).create());
    }

}
