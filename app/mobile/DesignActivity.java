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
    private static final int DESIGN = 0, LAUNCH = 1, COMPANY = 2;
    private static final List<String> SCREENS = List.of("design", "launch", "company");
    /** Building order, as people build in OpenRocket. */
    private static final List<String> STEPS = List.of("nose", "body", "fins", "motor", "recovery");

    private final ScrollView[] pages = new ScrollView[3];
    private final LinearLayout[] pageBoxes = new LinearLayout[3];
    private final Button[] tabs = new Button[3];
    private int tab = DESIGN;
    private boolean keyboard, backRegistered;
    private final android.window.OnBackInvokedCallback goBack = this::goBack;
    private TextView heading, status;
    private final Runnable hideStatus = () -> status.setVisibility(View.GONE);
    private android.widget.ProgressBar progress;
    private LinearLayout header, footer, bottom;
    private View save, menu, undo, redo;

    /** The design being edited; touched only on the engine thread. */
    private DesignSession session;
    /** What the UI shows of {@link #session}. */
    private DesignSession.Snapshot snapshot;
    /** {@code stale}: the results are older than the design; {@code dirty}: changes not saved to a file. */
    private boolean busy, ready, stale, dirty, binding;
    /** Changes sent to the engine that have not come back yet. */
    private int pendingEdits;
    /** Message of a refused value among the edits queued before a calculation or save. */
    private volatile String refused;
    private Uri pendingOpen;

    // Design: the drawing, then the parts list or one part's settings
    private LinearLayout figureHost, figureBox;
    private RocketView rocketView;
    private Button stability;
    private TextView lengthText, massText, warnings;
    private View expand;
    private Dialog bigDialog;
    RocketView bigSide, bigBack;
    private LinearLayout listBox, tree, nextBox;
    private View nextStep;
    private Button addPart;
    /** OpenRocket's examples on the first screen, until the design has more than a nose cone. */
    private LinearLayout examplesCard, exampleRow;
    private final Map<String, RocketView> exampleTiles = new LinkedHashMap<>();
    private boolean tilesStarted;
    private final Map<String, View> dialogTiles = new LinkedHashMap<>(), partRows = new LinkedHashMap<>(), menuRows = new LinkedHashMap<>();
    private Dialog tileDialog, menuDialog, stabilityDialog;
    private ExamplesScreen examples;

    /** One part's settings are shown instead of the list. */
    private boolean detail;
    /** Stability (calibers) when that part was opened: the chip shows the change since then. */
    private double openedStability = Double.NaN;
    private LinearLayout partBar, detailBox, motorBox;
    private TextView detailName, detailMass, motorText, motorNote;
    private View previousPart, nextPart;
    private Button addHere, deletePart, moveUp, moveDown, motorChoose, motorRemove;
    private FieldPanel settingsPanel, conditionsPanel;
    MotorPicker motorPicker;
    private View finBox;
    FinEditor finEditor;

    // Launch
    private LinearLayout motorRows, resultsBox, variableBox, conditionsBox, conditionsHost;
    private TextView missing, staleNote, flightWarnings, previousNote, noVariables;
    private Button calculate, enlarge;
    private View conditionsRow;
    private boolean conditionsOpen;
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
        root.setBackgroundColor(Ui.SURFACE);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            var area = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            boolean typing = insets.isVisible(WindowInsets.Type.ime());
            // The footer reaches the screen edge; while typing it is hidden and the page ends at the keyboard.
            view.setPadding(area.left, area.top, area.right, typing ? area.bottom : 0);
            footer.setPadding(dp(8), dp(4), dp(8), dp(2) + (typing ? 0 : area.bottom));
            if (typing != keyboard) {
                keyboard = typing;
                view.post(this::layoutFigure);
            }
            return insets;
        });
        setContentView(root);
        addHeader(root);
        addFigure(root);
        addPartBar(root);

        var content = new android.widget.FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        for (int i = 0; i < pages.length; i++) {
            pages[i] = new ScrollView(this);
            pageBoxes[i] = Ui.column(this);
            pageBoxes[i].setPadding(dp(12), dp(2), dp(12), dp(16));
            pages[i].addView(pageBoxes[i]);
            content.addView(pages[i], new android.widget.FrameLayout.LayoutParams(-1, -1));
        }
        pages[COMPANY].setBackgroundColor(Ui.PAGE);
        addDesignPage(pageBoxes[DESIGN]);
        addPartPage(pageBoxes[DESIGN]);
        addLaunchPage(pageBoxes[LAUNCH]);
        company = new CompanyPage(this, pageBoxes[COMPANY], this::openOutside);
        Ui.button(pageBoxes[COMPANY], tr("Engine & license", "엔진 및 라이선스"), null, Ui.PLAIN, this::license);
        Ui.button(pageBoxes[COMPANY], tr("Privacy", "개인정보 안내"), null, Ui.PLAIN, this::privacy);

        // Messages lie over the page, so nothing moves when one appears.
        status = new TextView(this);
        status.setTextSize(14);
        status.setPadding(dp(16), dp(11), dp(16), dp(11));
        status.setMaxLines(4);
        status.setElevation(dp(4));
        status.setBackground(Ui.rounded(this, Ui.INK, 14));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setVisibility(View.GONE);
        status.setOnClickListener(v -> hideStatus.run());
        var place = new android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        place.setMargins(dp(12), 0, dp(12), dp(8));
        content.addView(status, place);

        // The page's main action stays in reach.
        bottom = Ui.column(this);
        bottom.setPadding(dp(16), dp(6), dp(16), dp(6));
        root.addView(bottom);
        addPart = Ui.button(bottom, tr("Add a part", "부품 추가"), "ic_add", Ui.TONAL, this::chooseAnyPart);
        calculate = Ui.button(bottom, tr("Run simulation", "시뮬레이션 실행"), "ic_play", Ui.FILLED, this::calculateFlight);

        footer = new LinearLayout(this);
        footer.setPadding(dp(8), dp(4), dp(8), dp(2));
        footer.setBackgroundColor(Ui.FIELD);
        root.addView(footer);
        String[] names = {tr("Design", "설계"), tr("Launch", "발사"), tr("ROCKETRY", "로켓트리")};
        String[] icons = {"ic_design", "ic_launchpad", "ic_brand"};
        for (int i = 0; i < tabs.length; i++) {
            int index = i;
            tabs[i] = Ui.tool(footer, names[i], icons[i], true, 0, () -> {
                // The design tab itself always leads to the list.
                if (index == DESIGN) detail = false;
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
    /** A message over the page: gone after a moment, unless work is going on. */
    private void say(String message) { message(message, Ui.SURFACE); }
    private void message(String message, int color) {
        status.setTextColor(color);
        status.setText(message);
        status.setVisibility(View.VISIBLE);
        status.removeCallbacks(hideStatus);
        if (!busy) status.postDelayed(hideStatus, color == Ui.SURFACE ? 3500 : 8000);
    }
    private int errorColor() { return Ui.dark ? 0xffb3261e : 0xffffb4ab; } // on the message's dark (light) back
    private void refuse(String message) { message(message, errorColor()); }
    private void fail(Throwable e) {
        refuse(tr("Could not complete. ", "완료하지 못했습니다. ")
                + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
    }

    // ---- Layout

    /** One line: the design's name, undo, redo, save, and everything else in a menu. */
    private void addHeader(LinearLayout root) {
        header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(14), dp(2), dp(4), 0);
        root.addView(header);
        Ui.image(header, Ui.icon(this, "ic_brand", Ui.PRIMARY, 26, 26), 26, 26);
        heading = Ui.text(header, "Rocketry Design", 17, Ui.INK);
        heading.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        heading.setPadding(dp(10), dp(8), dp(4), dp(8));
        heading.setSingleLine();
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heading.setAccessibilityHeading(true);
        heading.setOnClickListener(v -> { if (snapshot != null) openPart(snapshot.rows().get(0).id()); }); // the rocket's own name
        Ui.bold(heading);
        undo = Ui.iconButton(header, "ic_undo", tr("Undo", "실행 취소"), () -> edit(DesignSession::undo));
        redo = Ui.iconButton(header, "ic_redo", tr("Redo", "다시 실행"), () -> edit(DesignSession::redo));
        save = Ui.iconButton(header, "ic_save", tr("Save ORK", "ORK 저장"), () -> choose(SAVE));
        menu = Ui.iconButton(header, "ic_more", tr("Menu", "메뉴"), this::showMenu);
        progress = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setVisibility(View.INVISIBLE);
        root.addView(progress, new LinearLayout.LayoutParams(-1, dp(3)));
    }

    private void showMenu() {
        if (busy) return;
        var box = sheetBox(null);
        menuRows.clear();
        menuRow(box, "new", "ic_new", tr("New design", "새 설계"), () -> confirmDiscard(this::newDesign));
        menuRow(box, "open", "ic_open", tr("Open a file (ORK)", "파일 열기 (ORK)"), () -> confirmDiscard(() -> choose(OPEN)));
        menuRow(box, "examples", "ic_design", tr("Example rockets", "예시 로켓"), () -> showExamples(null));
        menuRow(box, "language", "ic_language", tr("Language", "언어") + ": " + Lang.current().name(), this::chooseLanguage);
        menuDialog = Ui.sheet(this, box);
    }
    private void menuRow(LinearLayout box, String key, String icon, String title, Runnable action) {
        menuRows.put(key, Ui.item(box, icon, title, "", "", null, () -> {
            menuDialog.dismiss();
            action.run();
        }));
    }
    private LinearLayout sheetBox(String title) {
        var box = Ui.column(this);
        box.setPadding(dp(18), dp(18), dp(18), dp(18));
        if (title != null) Ui.section(box, title, null).setTextSize(18);
        return box;
    }

    /** The rocket with its main numbers; it stays above the parts list and a part's settings. */
    private void addFigure(LinearLayout root) {
        figureHost = Ui.column(this);
        root.addView(figureHost);
        figureBox = Ui.column(this);
        figureHost.addView(figureBox);
        rocketView = new RocketView(this);
        rocketView.setSheet(false);
        rocketView.setOnPick(id -> { if (id != null) openPart(id); });
        figureBox.addView(rocketView, new LinearLayout.LayoutParams(-1, dp(138)));
        var facts = new LinearLayout(this);
        facts.setGravity(Gravity.CENTER_VERTICAL);
        facts.setPadding(dp(14), 0, dp(4), 0);
        figureBox.addView(facts, new LinearLayout.LayoutParams(-1, dp(44)));
        stability = Ui.chip(facts, "", this::showStability);
        ((LinearLayout.LayoutParams) stability.getLayoutParams()).height = dp(36);
        stability.setMinHeight(dp(36));
        stability.setMinimumHeight(dp(36));
        lengthText = Ui.text(facts, "", 14, Ui.DIM);
        massText = Ui.text(facts, "", 14, Ui.DIM);
        for (var view : List.of(lengthText, massText)) {
            view.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            view.setGravity(Gravity.CENTER);
            view.setSingleLine();
        }
        expand = Ui.iconButton(facts, "ic_expand", tr("Larger drawing", "그림 크게 보기"), this::showBig);
        var line = new View(this);
        line.setBackgroundColor(Ui.LINE);
        figureBox.addView(line, new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))));
    }

    /** Side view with the nose at the top, and the view from behind. Tapping a part opens its settings. */
    private void showBig() {
        if (snapshot == null) return;
        bigDialog = Ui.fullScreen(this);
        var content = Ui.screen(bigDialog, snapshot.figure().summary.name(), bigDialog::dismiss);
        content.setBackgroundColor(Ui.SURFACE);
        Ui.text(content, tr("Pinch to zoom, tap a part to open its settings.", "두 손가락으로 확대하고, 부품을 누르면 설정이 열립니다."), 13, Ui.DIM)
                .setPadding(dp(18), 0, dp(18), dp(6));
        var row = new LinearLayout(this);
        row.setPadding(dp(12), 0, dp(12), dp(12));
        content.addView(row, new LinearLayout.LayoutParams(-1, 0, 1));
        bigSide = new RocketView(this);
        bigSide.setUpright(true);
        bigBack = new RocketView(this);
        bigBack.setView(RocketFigureData.View.BACK);
        row.addView(bigSide, new LinearLayout.LayoutParams(0, -1, 3));
        var right = Ui.column(this);
        right.setPadding(dp(10), 0, 0, 0);
        row.addView(right, new LinearLayout.LayoutParams(0, -1, 2));
        Ui.text(right, tr("Back", "후면도"), 13, Ui.DIM);
        right.addView(bigBack, new LinearLayout.LayoutParams(-1, dp(170)));
        var s = snapshot.figure().summary;
        Ui.text(right, "CG " + millimeters(s.cgX()), 14, Ui.CG).setPadding(0, dp(12), 0, 0);
        if (judged(snapshot)) Ui.text(right, "CP " + millimeters(s.cpX()), 14, Ui.CP);
        Ui.text(right, tr("from the nose tip", "노즈콘 끝에서 잰 거리"), 12, Ui.DIM);
        for (var view : List.of(bigSide, bigBack)) {
            view.setData(snapshot.figure());
            view.setShowCp(judged(snapshot));
            view.setOnPick(id -> {
                if (id == null) return;
                bigDialog.dismiss();
                openPart(id);
            });
        }
        bigDialog.show();
    }

    private void showStability() {
        if (snapshot == null) return;
        var s = snapshot.figure().summary;
        boolean judged = judged(snapshot);
        var box = sheetBox(tr("What is stability?", "안정성이란?"));
        Ui.text(box, tr("A rocket flies straight when its center of gravity (CG) is ahead of its center of pressure (CP). The distance between them, divided by the body diameter, is the stability in calibers (cal).",
                "무게중심(CG)이 압력중심(CP)보다 앞에 있어야 로켓이 똑바로 납니다. 그 거리를 동체 지름으로 나눈 값이 안정성(cal)입니다."), 15, Ui.INK);
        var bar = new Ui.StabilityBar(this);
        bar.set(judged ? s.stabilityCalibers() : Double.NaN);
        var size = new LinearLayout.LayoutParams(-1, Math.round(dp(26) + Ui.sp(this, 12)));
        size.topMargin = dp(12);
        box.addView(bar, size);
        Ui.text(box, !judged ? tr("Shown once there are fins and a motor.", "날개와 모터를 추가하면 표시됩니다.")
                : s.stabilityCalibers() < 1 ? tr("Margin is below 1 caliber: consider larger fins or more nose weight.",
                "안정성이 1 cal보다 낮습니다. 날개를 키우거나 노즈콘 쪽을 더 무겁게 해 보세요.")
                : tr("1 cal or more is the usual rule for a stable flight.", "보통 1 cal 이상이면 안정적으로 난다고 봅니다."), 14, Ui.DIM);
        if (judged) {
            Ui.text(box, String.format(Locale.ROOT, tr("%.1f %% of length  ·  at Mach %.2f", "길이의 %.1f %%  ·  Mach %.2f 기준"),
                    s.stabilityPercent(), s.mach()), 13, Ui.DIM);
        }
        String[][] values = {{tr("CG from tip", "무게중심 CG"), millimeters(s.cgX())}, {tr("CP from tip", "압력중심 CP"), judged ? millimeters(s.cpX()) : "–"},
                {tr("Max diameter", "최대 지름"), millimeters(s.maxDiameterMeters())},
                {tr("Mass with motor", "무게 (모터 포함)"), String.format(Locale.ROOT, "%.1f g", s.massWithMotorsKg() * 1000)},
                {tr("Mass without motor", "무게 (모터 제외)"), String.format(Locale.ROOT, "%.1f g", s.massWithoutMotorsKg() * 1000)}};
        for (var pair : values) Ui.pair(box, pair[0], pair[1]);
        stabilityDialog = Ui.sheet(this, box);
    }

    private void addDesignPage(LinearLayout page) {
        listBox = Ui.column(this);
        page.addView(listBox);
        warnings = Ui.note(listBox);
        tree = Ui.column(this);
        listBox.addView(tree);
        nextBox = Ui.column(this);
        listBox.addView(nextBox);
        addExamples(listBox);
    }

    private static List<Builder.Example> bundledExamples() {
        return Builder.EXAMPLES.stream().filter(e -> e.file() != null).toList();
    }

    /** A strip to swipe through; a tile opens that rocket's page. Its drawings follow one by one. */
    private void addExamples(LinearLayout page) {
        examplesCard = Ui.column(this);
        examplesCard.setPadding(0, dp(14), 0, 0);
        page.addView(examplesCard);
        var bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), 0, 0, dp(2));
        examplesCard.addView(bar);
        var title = Ui.section(bar, tr("Start from an example rocket", "예시 로켓으로 시작"), null);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        title.setPadding(0, 0, 0, 0);
        Ui.button(bar, tr("See all", "모두 보기"), null, Ui.PLAIN, () -> showExamples(null))
                .setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        var strip = new android.widget.HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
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

    /** Under the drawing while a part is open: back to the list, its name and mass, and its neighbours. */
    private void addPartBar(LinearLayout root) {
        partBar = new LinearLayout(this);
        partBar.setGravity(Gravity.CENTER_VERTICAL);
        partBar.setPadding(dp(4), 0, dp(4), 0);
        root.addView(partBar);
        Ui.iconButton(partBar, "ic_back", tr("Parts list", "부품 목록"), this::showPartsList);
        detailName = Ui.text(partBar, "", 18, Ui.INK);
        detailName.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        detailName.setPadding(dp(2), 0, dp(6), 0);
        detailName.setMaxLines(2);
        detailName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        detailName.setAccessibilityHeading(true);
        Ui.bold(detailName);
        detailMass = Ui.text(partBar, "", 14, Ui.DIM);
        detailMass.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        previousPart = Ui.iconButton(partBar, "ic_previous", tr("Previous part", "이전 부품"), () -> step(-1));
        nextPart = Ui.iconButton(partBar, "ic_next", tr("Next part", "다음 부품"), () -> step(1));
        partBar.setVisibility(View.GONE);
    }

    private void addPartPage(LinearLayout page) {
        detailBox = Ui.column(this);
        detailBox.setPadding(dp(6), 0, dp(6), 0);
        page.addView(detailBox);
        var shape = Ui.column(this);
        shape.setPadding(0, dp(4), 0, dp(8));
        detailBox.addView(shape);
        Ui.button(shape, tr("Edit the points", "점을 옮겨 모양 바꾸기"), "ic_design", Ui.TONAL, this::editFin);
        finBox = shape;
        motorBox = Ui.column(this);
        motorBox.setPadding(dp(14), dp(10), dp(14), dp(12));
        motorBox.setBackground(Ui.rounded(this, Ui.FIELD, 16));
        detailBox.addView(motorBox);
        Ui.text(motorBox, tr("Motor", "모터"), 13, Ui.DIM);
        motorText = Ui.text(motorBox, "", 17, Ui.INK);
        Ui.bold(motorText);
        motorNote = Ui.text(motorBox, "", 13, Ui.DIM);
        motorNote.setPadding(0, 0, 0, dp(8));
        var motorRow = Ui.row(motorBox);
        motorChoose = Ui.button(motorRow, tr("Choose motor", "모터 선택"), null, Ui.TONAL,
                () -> { if (snapshot != null) chooseMotor(snapshot.selectedId(), snapshot.motor()); });
        motorRemove = Ui.button(motorRow, tr("Remove", "모터 제거"), null, Ui.PLAIN, () -> edit(DesignSession::removeMotor));
        settingsPanel = new FieldPanel(detailBox, (key, value, more) -> edit(s -> s.set(key, value, more)));
        addHere = Ui.button(settingsPanel.extras, tr("Add a part inside", "이 부품 안에 추가"), "ic_add", Ui.TONAL, this::chooseComponent);
        ((LinearLayout.LayoutParams) addHere.getLayoutParams()).topMargin = dp(8);
        var order = Ui.row(settingsPanel.extras);
        order.setPadding(0, dp(8), 0, 0);
        moveUp = Ui.button(order, tr("Up", "위로"), "ic_up", Ui.TONAL, () -> edit(DesignSession::moveUp));
        moveDown = Ui.button(order, tr("Down", "아래로"), "ic_down", Ui.TONAL, () -> edit(DesignSession::moveDown));
        deletePart = Ui.button(detailBox, tr("Delete this part", "이 부품 삭제"), null, Ui.PLAIN, () -> {
            detail = false;
            edit(DesignSession::delete);
        });
        deletePart.setTextColor(Ui.ERROR);
        ((LinearLayout.LayoutParams) deletePart.getLayoutParams()).topMargin = dp(20);
        detailBox.setVisibility(View.GONE);
    }

    private void addLaunchPage(LinearLayout page) {
        motorRows = Ui.column(this);
        page.addView(motorRows);
        conditionsHost = Ui.column(this);
        page.addView(conditionsHost);
        // Rarely needed, so closed at first: the rod, wind, site and atmosphere.
        conditionsBox = Ui.column(this);
        conditionsBox.setPadding(dp(14), dp(4), dp(14), dp(10));
        conditionsBox.setBackground(Ui.rounded(this, Ui.FIELD, 16));
        page.addView(conditionsBox);
        conditionsPanel = new FieldPanel(conditionsBox, (key, value, more) -> edit(s -> s.setCondition(key, value)));
        conditionsBox.setVisibility(View.GONE);
        missing = Ui.note(page);

        resultsBox = Ui.column(this);
        resultsBox.setPadding(dp(6), dp(8), dp(6), 0);
        page.addView(resultsBox);
        staleNote = Ui.note(resultsBox);
        staleNote.setText(tr("The design or conditions have changed. Run the simulation again to update these results.",
                "설계나 발사 조건이 바뀌었습니다. 아래는 바뀌기 전 결과이니 다시 실행하세요."));
        flightWarnings = Ui.note(resultsBox);
        headline[0] = Ui.Metric.hero(resultsBox, tr("Apogee", "최고 고도"));
        variableBox = Ui.chips(resultsBox);
        noVariables = Ui.text(resultsBox, tr("Tick at least one item.", "하나 이상 선택하세요."), 14, Ui.DIM);
        plot = new PlotView(this);
        resultsBox.addView(plot, new LinearLayout.LayoutParams(-1, dp(260)));
        previousNote = Ui.text(resultsBox, tr("Gray: previous run", "회색: 이전 계산"), 12, Ui.DIM);
        Ui.text(resultsBox, tr("Pinch to zoom, drag to move, tap to read values.", "두 손가락으로 확대하고, 끌어서 이동하고, 누르면 값이 나옵니다."),
                12, Ui.DIM).setPadding(0, dp(2), 0, dp(6));
        enlarge = Ui.button(resultsBox, tr("Full-screen plot", "그래프 크게 보기"), "ic_expand", Ui.TONAL, this::showFullPlot);
        ((LinearLayout.LayoutParams) enlarge.getLayoutParams()).bottomMargin = dp(8);
        String[] names = {tr("Peak speed", "최대 속도"), tr("Landing speed", "착지 속도"), tr("Flight time", "비행 시간"),
                tr("Speed leaving the rod", "발사봉 이탈 속도"), tr("Best delay", "권장 지연 시간")};
        for (int i = 0; i < names.length; i++) headline[i + 1] = Ui.Metric.line(resultsBox, names[i]);
        resultsBox.setVisibility(View.GONE);
    }

    private void openConditions(boolean open) {
        commitPendingSetting();
        conditionsOpen = open;
        conditionsBox.setVisibility(open ? View.VISIBLE : View.GONE);
        if (snapshot != null) bindConditions(snapshot);
    }
    /** The launch conditions in one line; tapping it opens them below. */
    private void bindConditions(DesignSession.Snapshot next) {
        var values = new java.util.HashMap<String, String>();
        for (var field : next.conditions()) values.put(field.key(), field.kind() == ComponentFields.Kind.CHOICE ? "" + field.choice() : field.value());
        String wind = !"0".equals(values.getOrDefault("WindModelType", "0")) ? tr("Wind by altitude", "고도별 바람")
                : "0".equals(values.get("Average")) ? tr("No wind", "바람 없음") : tr("Wind", "바람") + " " + values.get("Average") + "\u00a0m/s";
        String text = wind + "  ·  " + tr("Rod", "발사봉") + "\u00a0" + values.get("LaunchRodLength") + "\u00a0m, " + values.get("LaunchRodAngle") + "°";
        conditionsHost.removeAllViews();
        conditionsRow = Ui.item(conditionsHost, "ic_launchpad", text, tr("Change launch conditions", "발사 조건 바꾸기"), "",
                "ic_chevron", () -> openConditions(!conditionsOpen));
        var row = (LinearLayout) conditionsRow;
        row.getChildAt(row.getChildCount() - 1).setRotation(conditionsOpen ? 180 : 0);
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
        state.setProperty("screen", SCREENS.get(kept.tab()));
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
            return new Kept(design, Boolean.parseBoolean(state.getProperty("dirty")), screen(state));
        } catch (Exception e) {
            Log.e(TAG, "Design not restored", e);
            return null;
        }
    }

    /** Up to 2.4.2 the tab was a number, with the parts list as a tab of its own. */
    private static int screen(java.util.Properties state) {
        int now = SCREENS.indexOf(state.getProperty("screen", ""));
        return now >= 0 ? now : switch (state.getProperty("tab", "")) {
            case "2" -> LAUNCH;
            case "3" -> COMPANY;
            default -> DESIGN;
        };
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
            refuse(tr("No app can open this: ", "열 수 있는 앱이 없습니다: ")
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
    }
    /** A part's page leads back to the list, every tab to the design, and the design out of the app. */
    private void goBack() {
        if (tab == DESIGN) showPartsList(); else showTab(DESIGN);
    }
    private boolean partOpen() { return detail && snapshot != null && snapshot.selectedRow() >= 0; }
    /**
     * The drawing stays above the design page. On short windows (landscape, split screen) it
     * scrolls with the page instead. While typing, only the drawing and the page are left.
     */
    private void layoutFigure() {
        boolean pinned = getResources().getConfiguration().screenHeightDp >= 600, open = partOpen();
        LinearLayout target = pinned ? figureHost : pageBoxes[DESIGN];
        if (figureBox.getParent() != target) {
            ((android.view.ViewGroup) figureBox.getParent()).removeView(figureBox);
            target.addView(figureBox, 0);
        }
        // There, the main action also stands beside the tabs instead of above them.
        var root = (LinearLayout) footer.getParent();
        LinearLayout place = pinned ? root : footer;
        if (bottom.getParent() != place) {
            ((android.view.ViewGroup) bottom.getParent()).removeView(bottom);
            if (pinned) root.addView(bottom, root.indexOfChild(footer), new LinearLayout.LayoutParams(-1, -2));
            else footer.addView(bottom, new LinearLayout.LayoutParams(0, -2, 1.5f));
        }
        figureBox.setVisibility(snapshot != null && tab == DESIGN ? View.VISIBLE : View.GONE);
        partBar.setVisibility(tab == DESIGN && open ? View.VISIBLE : View.GONE);
        listBox.setVisibility(open ? View.GONE : View.VISIBLE);
        detailBox.setVisibility(open ? View.VISIBLE : View.GONE);
        rocketView.setSelectedId(open ? snapshot.selectedId() : null);
        header.setVisibility(keyboard ? View.GONE : View.VISIBLE);
        footer.setVisibility(keyboard ? View.GONE : View.VISIBLE);
        addPart.setVisibility(tab == DESIGN ? View.VISIBLE : View.GONE);
        calculate.setVisibility(tab == LAUNCH ? View.VISIBLE : View.GONE);
        bottom.setVisibility(keyboard || tab == COMPANY || tab == DESIGN && open ? View.GONE : View.VISIBLE);
        boolean inside = tab != DESIGN || open;
        if (inside && !backRegistered) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, goBack);
        } else if (!inside && backRegistered) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(goBack);
        }
        backRegistered = inside;
    }
    private void showPartsList() {
        commitPendingSetting();
        detail = false;
        openedStability = Double.NaN;
        if (snapshot != null) bindSummary(snapshot);
        layoutFigure();
        pages[DESIGN].scrollTo(0, 0);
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
                .setTitle(tr("Discard unsaved changes?", "저장하지 않은 변경 사항을 버릴까요?"))
                .setMessage(tr("The current design has changes that are not saved to an ORK file.",
                        "현재 설계에 ORK 파일로 저장하지 않은 변경 사항이 있습니다."))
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
        pendingEdits++;
        engine.execute(() -> {
            try {
                boolean done = action.apply(session);
                var next = session.snapshot();
                if (next.fieldError() != null) refused = next.fieldError();
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    pendingEdits--;
                    if (done) designChanged();
                    applySnapshot(next);
                    if (!done && next.fieldError() != null && next.fieldError().startsWith("FinPoints: ")) {
                        refuse(FinEditor.message(next.fieldError().substring(11)));
                    }
                    if (done && changed != null) changed.run();
                });
            } catch (Exception | LinkageError e) {
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    pendingEdits--;
                    fail(e);
                });
            }
        });
    }

    // ---- Building

    /** Adds a part where it belongs (see {@link Builder}) and opens its settings. */
    private void build(String key) {
        if (snapshot == null || busy) return;
        for (var option : snapshot.add()) {
            if (!option.key().equals(key)) continue;
            if (option.place() == null) {
                refuse(tr("Add a body tube first.", "먼저 동체를 추가하세요."));
                return;
            }
            edit(s -> s.build(key), () -> {
                added();
                openPart(snapshot.selectedId());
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
            refuse(tr("There is no room for a motor tube in the body tube.", "동체 안에 모터 튜브가 들어갈 공간이 없습니다."));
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

    /** Adds what is missing for a building step. */
    private void doStep(String step) {
        if (snapshot == null || busy) return;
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

    /** What to add next, and what follows; nothing once the rocket is complete. */
    private void bindSteps(DesignSession.Snapshot next) {
        nextBox.removeAllViews();
        nextStep = null;
        Map<String, String[]> texts = Map.of(
                "nose", new String[]{tr("Nose cone", "노즈콘"), tr("The front of the rocket", "로켓의 맨 앞부분"), "part_nosecone"},
                "body", new String[]{tr("Body tube", "동체"), tr("Holds all the other parts", "다른 부품이 들어가는 부분"), "part_bodytube"},
                "fins", new String[]{tr("Fins", "날개"), tr("Keep the rocket flying straight", "로켓이 똑바로 날게 함"), "part_trapezoidfin"},
                "motor", new String[]{tr("Motor", "모터"), tr("Choose one (default: Estes A3-4T)", "모터 고르기 (기본: Estes A3-4T)"), "ic_motor"},
                "recovery", new String[]{tr("Recovery", "회수 장치"), tr("Parachute or streamer", "낙하산 또는 스트리머"), "part_parachute"});
        var left = STEPS.stream().filter(step -> !next.built().containsKey(step)).toList();
        if (left.isEmpty()) return;
        String step = left.get(0);
        var row = Ui.item(nextBox, texts.get(step)[2], String.format(Locale.ROOT, tr("Add: %s", "%s 추가"), texts.get(step)[0]),
                texts.get(step)[1], "", "ic_add", () -> doStep(step));
        row.setBackground(Ui.ripple(this, Ui.rounded(this, Ui.TONE, 16), 16));
        row.setMinimumHeight(dp(66));
        ((LinearLayout.LayoutParams) row.getLayoutParams()).topMargin = dp(8);
        nextStep = row;
        if (left.size() > 1) {
            Ui.text(nextBox, tr("Then: ", "그다음: ") + String.join(" → ", left.stream().skip(1).map(s -> texts.get(s)[0]).toList()), 13, Ui.DIM)
                    .setPadding(dp(10), dp(8), dp(10), 0);
        }
    }

    /** Component tiles in groups (without headings when {@code grouped} is false); {@code faded} ones have no place yet. */
    private void addTiles(LinearLayout box, List<DesignSession.AddOption> options, boolean grouped, boolean placed,
                          java.util.function.Consumer<String> action) {
        dialogTiles.clear();
        String group = null;
        LinearLayout row = null;
        var rows = new ArrayList<LinearLayout>();
        for (var option : options) {
            if (grouped && !option.group().equals(group)) {
                group = option.group();
                row = null;
                Ui.text(box, group, 13, Ui.DIM).setPadding(0, dp(6), 0, dp(6));
            }
            if (row == null || row.getChildCount() == 3) {
                row = Ui.row(box);
                row.setPadding(0, 0, 0, dp(8));
                rows.add(row);
            }
            var tile = Ui.column(this);
            tile.setGravity(Gravity.CENTER);
            tile.setPadding(dp(4), dp(8), dp(4), dp(6));
            tile.setBackground(Ui.ripple(this, Ui.rounded(this, Ui.FIELD, 14), 14));
            tile.setContentDescription(option.label());
            Ui.image(tile, Ui.icon(this, "part_" + option.icon(), Ui.PRIMARY, 50, 40), 50, 40);
            Ui.text(tile, option.label(), 13, Ui.INK).setGravity(Gravity.CENTER);
            if (placed && option.place() == null) tile.setAlpha(0.38f);
            tile.setOnClickListener(v -> action.accept(option.key()));
            dialogTiles.put(option.key(), tile);
            row.addView(tile, new LinearLayout.LayoutParams(0, -1, 1));
        }
        // Short rows keep the tile width of full ones.
        for (var tilesRow : rows) {
            while (tilesRow.getChildCount() < 3) tilesRow.addView(new android.widget.Space(this), new LinearLayout.LayoutParams(0, -1, 1));
        }
    }
    private void showTiles(String title, List<DesignSession.AddOption> options, boolean grouped, boolean placed, java.util.function.Consumer<String> action) {
        var box = sheetBox(title);
        addTiles(box, options, grouped, placed, key -> {
            tileDialog.dismiss();
            action.accept(key);
        });
        tileDialog = Ui.sheet(this, box);
    }
    private void chooseAnyPart() {
        if (snapshot != null && !busy) showTiles(tr("Add a part", "부품 추가"), snapshot.add(), true, true, this::build);
    }
    private void chooseKind(String title, List<String> keys) {
        showTiles(title, snapshot.add().stream().filter(o -> keys.contains(o.key())).toList(), false, true, this::build);
    }
    /** Exact placement, with the desktop's rules: only what fits inside (or right after) the open part. */
    private void chooseComponent() {
        if (snapshot == null || busy) return;
        showTiles(tr("Add a part inside", "이 부품 안에 추가"), snapshot.add().stream().filter(DesignSession.AddOption::enabled).toList(), true, false,
                key -> edit(s -> s.add(key), () -> {
                    added();
                    openPart(snapshot.selectedId());
                }));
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

    private void applySnapshot(DesignSession.Snapshot next) {
        snapshot = next;
        var chosen = next.selectedRow() < 0 ? null : next.rows().get(next.selectedRow());
        rocketView.setData(next.figure());
        boolean fresh = next.built().keySet().equals(java.util.Set.of("nose")) && next.rows().size() == 3;
        examplesCard.setVisibility(fresh ? View.VISIBLE : View.GONE);
        if (fresh && !tilesStarted) {
            tilesStarted = true;
            loadTile(0);
        }
        bindSummary(next);
        if (chosen != null) {
            detailName.setText(chosen.name());
            detailMass.setText(chosen.mass());
        }
        bindList(next);
        bindSteps(next);
        settingsPanel.bind(next.selectedId(), next.fields(), next.fieldError());
        conditionsPanel.bind("conditions", next.conditions(), next.fieldError());
        finBox.setVisibility(next.fin() == null ? View.GONE : View.VISIBLE);
        bindMotor(next.motor());
        bindLaunch(next);
        layoutFigure();
        controls();
    }

    /** The parts, without the rocket itself and its only stage; every motor follows its mount. */
    private List<DesignSession.Row> listed() {
        long stages = snapshot.rows().stream().filter(r -> r.depth() == 1).count();
        return snapshot.rows().stream().filter(r -> r.depth() > (stages > 1 ? 0 : 1)).toList();
    }
    private void bindList(DesignSession.Snapshot next) {
        tree.removeAllViews();
        partRows.clear();
        var rows = listed();
        int top = rows.isEmpty() ? 0 : rows.get(0).depth();
        for (var row : rows) {
            String more = row.name().equals(row.type()) ? row.size() : row.type() + (row.size().isEmpty() ? "" : "  ·  " + row.size());
            partRows.put(row.id(), indent(Ui.item(tree, "part_" + row.icon(), row.name(), more, row.mass(), "ic_next", () -> openPart(row.id())), row.depth() - top));
            for (var mount : next.mounts()) {
                if (!mount.id().equals(row.id())) continue;
                boolean empty = mount.motor().digest() == null;
                partRows.put("motor " + row.id(), indent(Ui.item(tree, "ic_motor", empty ? tr("No motor yet.", "아직 모터가 없습니다.") : motorName(mount.motor()),
                        empty ? tr("Choose motor", "모터 선택") : tr("Motor", "모터"), mount.motor().mass(), "ic_next",
                        () -> chooseMotor(mount.id(), mount.motor())), row.depth() - top + 1));
            }
        }
    }
    private View indent(View row, int depth) {
        row.setPadding(row.getPaddingLeft() + dp(14 * Math.min(4, depth)), row.getPaddingTop(), row.getPaddingRight(), row.getPaddingBottom());
        return row;
    }
    /** Shows a part's settings below the drawing. */
    private void openPart(String id) {
        if (busy || snapshot == null || id == null) return;
        boolean same = partOpen() && id.equals(snapshot.selectedId());
        edit(s -> { // also applies a value typed for the previous part
            s.select(id);
            return false;
        });
        if (!same) {
            var s = snapshot.figure().summary;
            openedStability = judged(snapshot) ? s.stabilityCalibers() : Double.NaN;
            pages[DESIGN].scrollTo(0, 0);
        }
        detail = true;
        showTab(DESIGN);
    }
    private void step(int by) {
        if (snapshot == null) return;
        var rows = listed();
        int index = listIndex() + by;
        if (listIndex() >= 0 && index >= 0 && index < rows.size()) openPart(rows.get(index).id());
    }
    private int listIndex() {
        var rows = listed();
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).id().equals(snapshot.selectedId())) return i;
        return -1;
    }

    /** Stability means little before there are fins and a motor. */
    private static boolean judged(DesignSession.Snapshot next) {
        return next.figure().summary.hasStability() && next.built().containsKey("fins") && next.built().containsKey("motor");
    }
    /** Same quantities as the desktop design-view text (RocketInfo), in mm and g. */
    private void bindSummary(DesignSession.Snapshot next) {
        var s = next.figure().summary;
        heading.setText(s.name());
        boolean judged = judged(next), low = judged && s.stabilityCalibers() < 1;
        rocketView.setShowCp(judged);
        double change = s.stabilityCalibers() - openedStability;
        String value = (judged ? String.format(Locale.ROOT, "%.2f cal", s.stabilityCalibers()) : "–")
                + (judged && Math.abs(change) >= 0.005 ? String.format(Locale.ROOT, " (%+.2f)", change) : "");
        String full = (low ? tr("Low stability", "안정성 낮음") : tr("Stability", "안정성")) + " " + value;
        // Long words must not push the length and mass aside: then without "low", then without any.
        float room = dp(getResources().getConfiguration().screenWidthDp) * 0.46f - dp(28);
        String text = full;
        for (String shorter : new String[]{tr("Stability", "안정성") + " " + value, value}) {
            if (stability.getPaint().measureText(text) > room) text = shorter;
        }
        stability.setText(text);
        stability.setContentDescription(full);
        int color = low ? Ui.WARN : judged ? Ui.GOOD : Ui.DIM;
        stability.setCompoundDrawablePadding(dp(6));
        stability.setCompoundDrawablesRelative(low && !text.equals(full) ? Ui.icon(this, "ic_warning", color, 16, 16) : null, null, null, null);
        stability.setTextColor(color);
        stability.setBackground(Ui.ripple(this, Ui.rounded(this, low ? Ui.WARN_BACK : judged ? Ui.alpha(Ui.GOOD, 0x22) : Ui.FIELD, 18), 18));
        lengthText.setText(String.format(Locale.ROOT, "%.0f mm", s.lengthMeters() * 1000));
        massText.setText(String.format(Locale.ROOT, "%.1f g", s.massWithMotorsKg() * 1000));
        lengthText.setContentDescription(tr("Length", "길이") + " " + lengthText.getText());
        massText.setContentDescription(tr("Mass with motor", "무게 (모터 포함)") + " " + massText.getText());
        note(warnings, String.join("\n", s.warnings()));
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
        motorBox.setVisibility(motor == null || !motor.mount() ? View.GONE : View.VISIBLE);
        if (motor == null) return;
        motorText.setText(motorName(motor));
        motorNote.setText((motor.digest() == null ? ""
                : tr("Delay ", "지연 ") + MotorChooser.delay(motor.delay()) + (Double.isFinite(motor.delay()) ? " s  ·  " : "  ·  "))
                + String.format(Locale.ROOT, "%s %.1f × %.1f mm", DesignSession.text("TCMotorSelPan.MotorMountDimensions"),
                motor.mountDiameter() * 1000, motor.mountLength() * 1000));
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
            boolean empty = mount.motor().digest() == null;
            Ui.item(motorRows, "ic_motor", empty ? tr("No motor yet.", "아직 모터가 없습니다.") : motorName(mount.motor()),
                    (empty ? tr("Choose motor", "모터 선택") : tr("Change the motor", "모터 바꾸기")) + (next.mounts().size() > 1 ? "  ·  " + mount.name() : ""),
                    "", "ic_next", () -> chooseMotor(mount.id(), mount.motor()));
        }
        if (next.mounts().isEmpty()) {
            Ui.item(motorRows, "ic_motor", tr("No motor yet.", "아직 모터가 없습니다."), tr("Choose motor", "모터 선택"), "", "ic_add", () -> doStep("motor"));
        }
        bindConditions(next);
        var absent = new ArrayList<String>();
        if (!next.built().containsKey("body")) absent.add(tr("Body tube", "동체"));
        if (!next.built().containsKey("fins")) absent.add(tr("Fins", "날개"));
        if (!next.built().containsKey("motor")) absent.add(tr("Motor", "모터"));
        if (!next.built().containsKey("recovery")) absent.add(tr("Recovery", "회수 장치"));
        note(missing, absent.isEmpty() ? "" : tr("Still missing: ", "아직 없는 부품: ") + String.join(", ", absent));
    }

    private interface Apply {
        /** {@code more}: goes with the previous change (a button that is held down). */
        void set(String key, String value, boolean more);
    }

    /**
     * Desktop-dialog style fields (component settings, launch conditions), one per line: the usual
     * ones, then a switch for all others. Rebuilt only when another owner or another set of fields
     * is shown; otherwise refreshed in place so the field being typed in keeps focus.
     */
    private final class FieldPanel {
        final LinearLayout box, more, extras;
        final java.util.Map<String, View> views = new java.util.HashMap<>();
        private final Apply apply;
        private String owner;
        private List<String> keys = List.of();
        private List<ComponentFields.Field> all = List.of();
        final CompoundButton advanced;

        FieldPanel(LinearLayout parent, Apply apply) {
            this.apply = apply;
            box = Ui.column(DesignActivity.this);
            parent.addView(box, 0);
            advanced = Ui.toggle(parent, tr("Advanced settings", "고급 설정"));
            more = Ui.column(DesignActivity.this);
            parent.addView(more);
            extras = Ui.column(DesignActivity.this);
            extras.setVisibility(View.GONE);
            parent.addView(extras);
            advanced.setOnCheckedChangeListener((v, checked) -> {
                commitPendingSetting();
                extras.setVisibility(checked ? View.VISIBLE : View.GONE);
                bind(owner, all, null);
                enable(!busy);
            });
        }

        void bind(String newOwner, List<ComponentFields.Field> every, String error) {
            all = every;
            var basic = ComponentFields.basic(every);
            var others = advanced.isChecked() ? ComponentFields.advanced(every) : List.<ComponentFields.Field>of();
            advanced.setVisibility(ComponentFields.advanced(every).isEmpty() ? View.GONE : View.VISIBLE);
            var fields = new ArrayList<>(basic);
            fields.addAll(others);
            var newKeys = fields.stream().map(ComponentFields.Field::key).toList();
            binding = true;
            try {
                if (!java.util.Objects.equals(owner, newOwner) || !newKeys.equals(keys)) {
                    box.removeAllViews();
                    more.removeAllViews();
                    views.clear();
                    for (var field : basic) views.put(field.key(), view(box, field));
                    for (var field : others) views.put(field.key(), view(more, field));
                    owner = newOwner;
                    keys = newKeys;
                } else {
                    for (var field : fields) refresh(field, views.get(field.key()));
                }
            } finally {
                binding = false;
            }
            if (error != null && views.containsKey(error.split(":", 2)[0])) {
                String message = tr("Not applied: ", "적용되지 않았습니다: ") + fieldMessage(error);
                if (views.get(error.split(":", 2)[0]) instanceof EditText input) {
                    input.setError(message);
                    input.requestFocus();
                }
                refuse(message);
            }
        }

        private View view(LinearLayout card, ComponentFields.Field field) {
            String label = field.label();
            switch (field.kind()) {
                case HEADER -> {
                    var title = Ui.section(card, label, null);
                    title.setPadding(0, dp(12), 0, dp(2));
                    return title;
                }
                case INFO -> { return Ui.pair(card, label, (field.value() + " " + field.unit()).trim()); }
                case TOGGLE -> {
                    var check = Ui.toggle(card, label);
                    check.setChecked(field.choice() == 1);
                    check.setOnCheckedChangeListener((v, checked) -> {
                        if (!binding) apply.set(field.key(), String.valueOf(checked), false);
                    });
                    return check;
                }
                case CHOICE -> {
                    var spinner = Ui.choice(card, label);
                    spinner.setAdapter(Ui.choices(DesignActivity.this, field.choices()));
                    spinner.setSelection(field.choice(), false);
                    spinner.setTag(field);
                    spinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
                        @Override public void onItemSelected(android.widget.AdapterView<?> p, View v, int i, long id) {
                            if (!binding && i != ((ComponentFields.Field) spinner.getTag()).choice()) apply.set(field.key(), String.valueOf(i), false);
                        }
                        @Override public void onNothingSelected(android.widget.AdapterView<?> p) {}
                    });
                    return spinner;
                }
                default -> {
                    var box = new EditText[1];
                    var input = field.kind() == ComponentFields.Kind.TEXT ? Ui.entry(card, label)
                            : Ui.stepper(card, label, field.unit(), (direction, more) -> press(field, box[0], direction, more));
                    box[0] = input;
                    if (field.kind() == ComponentFields.Kind.NUMBER) {
                        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
                    } else if (field.kind() == ComponentFields.Kind.INTEGER) {
                        input.setInputType(InputType.TYPE_CLASS_NUMBER);
                    }
                    input.setText(field.value());
                    input.setTag(field.value());
                    Runnable commit = () -> {
                        String text = input.getText().toString().trim();
                        if (!binding && !text.equals(input.getTag())) apply.set(field.key(), text, false);
                    };
                    input.setOnEditorActionListener((v, action, event) -> { commit.run(); return false; });
                    input.setOnFocusChangeListener((v, focused) -> { if (!focused) commit.run(); });
                    return input;
                }
            }
        }

        /** The minus and plus buttons. While one is held, each change waits for the one before it. */
        private boolean press(ComponentFields.Field field, EditText input, int direction, boolean more) {
            if (binding || busy || more && pendingEdits > 0) return false;
            double value;
            try {
                value = Double.parseDouble(input.getText().toString().trim().replace(',', '.'));
            } catch (NumberFormatException e) {
                return false;
            }
            double next = Math.round((value + direction * ComponentFields.step(field.key(), field.unit(), value)) * 1e4) / 1e4;
            if (value > 0 && next < 0) next = 0;
            if (next == value) return false;
            String text = ComponentFields.format(next);
            input.setText(text);
            input.setTag(text);
            apply.set(field.key(), text, more);
            return true;
        }

        private void refresh(ComponentFields.Field field, View view) {
            if (view instanceof CompoundButton check) {
                check.setChecked(field.choice() == 1);
            } else if (view instanceof Spinner spinner) {
                // A typed density adds a material of its own to the list, or changes it.
                if (!((ComponentFields.Field) spinner.getTag()).choices().equals(field.choices())) {
                    spinner.setAdapter(Ui.choices(DesignActivity.this, field.choices()));
                }
                spinner.setTag(field);
                spinner.setSelection(field.choice(), false);
            } else if (view instanceof EditText input) {
                if (pendingEdits > 0) return; // a newer value is on its way
                input.setTag(field.value());
                input.setError(null);
                if (!input.hasFocus() || !input.getText().toString().trim().equals(field.value())) input.setText(field.value());
            } else if (field.kind() == ComponentFields.Kind.INFO) {
                ((TextView) view).setText((field.value() + " " + field.unit()).trim());
            }
        }

        void enable(boolean enabled) {
            Ui.enable(box, enabled);
            Ui.enable(more, enabled);
        }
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
        pages[LAUNCH].post(() -> pages[LAUNCH].smoothScrollTo(0, conditionsOpen ? resultsBox.getTop() : 0));
    }

    /**
     * Only the variables that help to judge a model rocket's flight; height and speed at first.
     * Speed and acceleration are the vertical ones, whose sign shows the direction (up or down).
     */
    private void addVariables() {
        var types = List.of(FlightDataType.TYPE_ALTITUDE, FlightDataType.TYPE_VELOCITY_Z, FlightDataType.TYPE_ACCELERATION_Z,
                FlightDataType.TYPE_THRUST_FORCE, FlightDataType.TYPE_DRAG_FORCE, FlightDataType.TYPE_STABILITY);
        for (int i = 0; i < types.size(); i++) {
            var box = Ui.checkChip(variableBox, types.get(i).getName(), i < 2);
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
        menu.setEnabled(idle && ready);
        save.setEnabled(idle);
        undo.setEnabled(idle && s.canUndo());
        redo.setEnabled(idle && s.canRedo());
        for (int i = 0; i < tabs.length; i++) tabs[i].setEnabled(i != LAUNCH || s != null);
        calculate.setEnabled(idle && s.built().containsKey("body") && s.built().containsKey("motor"));
        progress.setVisibility(busy ? View.VISIBLE : View.INVISIBLE);
        // Typing during a calculation would be lost.
        settingsPanel.enable(!busy);
        conditionsPanel.enable(!busy);
        addPart.setEnabled(idle);
        stability.setEnabled(s != null);
        expand.setEnabled(s != null);
        int row = s == null ? -1 : listIndex();
        previousPart.setEnabled(idle && row > 0);
        nextPart.setEnabled(idle && row >= 0 && row < listed().size() - 1);
        addHere.setEnabled(idle && s.add().stream().anyMatch(DesignSession.AddOption::enabled));
        deletePart.setVisibility(s != null && s.canDelete() ? View.VISIBLE : View.GONE);
        deletePart.setEnabled(idle);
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
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    busy = false;
                    done.accept(result);
                    if (message.contentEquals(status.getText())) hideStatus.run();
                    controls();
                });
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
    /** Taps a drawing at a model point (metres). */
    private void touch(RocketView view, double x, double y) {
        float[] at = view.toPixels(x, y);
        long t = android.os.SystemClock.uptimeMillis();
        for (int action : new int[]{android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP}) {
            var event = android.view.MotionEvent.obtain(t, t, action, at[0], at[1], 0);
            view.dispatchTouchEvent(event);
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
            check(ui(() -> examplesCard.getVisibility() == View.VISIBLE && nextStep != null && !partOpen()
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
            ui(() -> { doStep("fins"); return null; });
            check(ui(() -> snapshot.rows().size() == 3 && tileDialog == null && status.getCurrentTextColor() == errorColor()), "Fins without a body");
            ui(() -> nextStep.performClick());
            awaitTree("add body", s -> s.built().containsKey("body") && dirty && examplesCard.getVisibility() == View.GONE
                    && partOpen() && detailBox.getVisibility() == View.VISIBLE && s.built().get("body").equals(s.selectedId()));
            ui(() -> tabs[DESIGN].performClick());
            check(ui(() -> listBox.getVisibility() == View.VISIBLE && detailBox.getVisibility() == View.GONE), "List from the design tab");
            ui(() -> nextStep.performClick());
            check(ui(() -> tileDialog.isShowing() && dialogTiles.size() == 4), "Fin shapes not offered");
            ui(() -> dialogTiles.get("Trapezoidal").performClick());
            awaitTree("add fins", s -> s.built().containsKey("fins") && partOpen());
            ui(() -> tabs[DESIGN].performClick());
            ui(() -> nextStep.performClick());
            // The motor is chosen first (the default one is on top and preselected); closing adds nothing.
            int withoutMotor = ui(() -> snapshot.rows().size());
            check(ui(() -> motorPicker.dialog.isShowing() && motorPicker.shown().get(0).digest().equals(Builder.MOTOR)
                    && motorPicker.chosen().row().digest().equals(Builder.MOTOR) && motorPicker.use.getText().toString().contains("Estes A3-4T")
                    && motorPicker.shown().stream().anyMatch(r -> r.diameter() > 0.017)
                    && motorPicker.shown().stream().allMatch(r -> r.diameter() < 0.0185)), "Motor choice");
            ui(() -> { motorPicker.dialog.dismiss(); return null; });
            check(ui(() -> snapshot.rows().size() == withoutMotor && snapshot.mounts().isEmpty()), "Motor added without a choice");
            ui(() -> nextStep.performClick());
            ui(() -> motorPicker.use.performClick());
            awaitTree("add motor", s -> s.mounts().size() == 1 && Builder.MOTOR.equals(s.mounts().get(0).motor().digest()));
            check(ui(() -> snapshot.mounts().get(0).motor().designation()).equals("A3-4T"), "Default motor name");
            check(ui(() -> partRows.keySet().stream().filter(k -> k.startsWith("motor ")).count()) == 1, "Motor row in the parts list");
            ui(() -> nextStep.performClick());
            ui(() -> dialogTiles.get("Parachute").performClick());
            awaitTree("add parachute", s -> s.built().size() == 5 && calculate.isEnabled() && missing.getVisibility() == View.GONE);
            ui(() -> { goBack(); return null; });
            check(ui(() -> tab == DESIGN && !partOpen() && nextStep == null && stability.getText().toString().contains("cal")
                    && tree.getChildCount() == snapshot.rows().size() - 2 + 1), "Design page after building");
            ui(() -> stability.performClick());
            check(ui(() -> stabilityDialog.isShowing()), "Stability explained");
            ui(() -> { stabilityDialog.dismiss(); return null; });

            // 2. Tabs, both views, pinch zoom, and every part by touch, which opens its settings.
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
            for (var view : RocketFigureData.View.values()) {
                check(ui(() -> drawnPixels(snapshot.figure(), view)) > 300, view + " view is empty");
            }
            ui(() -> { spread(rocketView); return null; });
            check(ui(() -> rocketView.zoom()) > 1.3f, "Pinch zoom");
            ui(() -> { rocketView.setView(RocketFigureData.View.SIDE); return null; });
            check(ui(() -> rocketView.zoom()) == 1, "Zoom not reset");
            record Touch(double x, double y, String icon, String setting) {}
            for (var touch : List.of(new Touch(0.200, 0.0, "bodytube", "OuterRadius"), new Touch(0.295, 0.028, "trapezoidfin", "RootChord"),
                    new Touch(0.272, 0.002, "innertube", "OuterRadius"), new Touch(0.106, 0.0, "parachute", "Diameter"),
                    new Touch(0.030, 0.0, "nosecone", "Length"))) {
                ui(() -> { touch(rocketView, touch.x(), touch.y()); return null; });
                awaitTree("touch " + touch.icon(), s -> partOpen() && s.rows().get(s.selectedRow()).icon().equals(touch.icon())
                        && s.rows().get(s.selectedRow()).name().contentEquals(detailName.getText())
                        && detailBox.getVisibility() == View.VISIBLE && listBox.getVisibility() == View.GONE
                        && settingsPanel.views.containsKey(touch.setting()));
                ui(() -> { goBack(); return null; });
                check(ui(() -> tab == DESIGN && listBox.getVisibility() == View.VISIBLE), "Back to the parts list");
            }

            // The large drawing stands upright; a tap in it opens the part, too.
            ui(() -> expand.performClick());
            long drawn = System.currentTimeMillis() + 10_000;
            while (!ui(() -> {
                float[] tip = bigSide.toPixels(0, 0), end = bigSide.toPixels(0.3, 0), side = bigSide.toPixels(0.3, 0.02);
                return tip != null && end[1] > tip[1] + 100 && Math.abs(end[0] - tip[0]) < 1 && side[0] > end[0] && bigBack.data() != null;
            })) {
                check(System.currentTimeMillis() < drawn, "Large drawing not upright");
                Thread.sleep(50);
            }
            Thread.sleep(300);
            ui(() -> { touch(bigSide, 0.295, 0.028); return null; });
            awaitTree("fins from the large drawing", s -> partOpen() && s.built().get("fins").equals(s.selectedId()) && !bigDialog.isShowing());
            ui(() -> { openPart(snapshot.built().get("nose")); return null; });
            awaitTree("nose again", s -> s.built().get("nose").equals(s.selectedId()));
            ui(() -> { goBack(); return null; });

            // 3. "Add a part" adds to the body even with the nose selected; undo and redo.
            int parts = ui(() -> snapshot.rows().size());
            ui(() -> addPart.performClick());
            check(ui(() -> tileDialog.isShowing() && dialogTiles.size() == 18), "All parts offered");
            ui(() -> dialogTiles.get("Launchlug").performClick());
            awaitTree("palette lug", s -> s.rows().size() == parts + 1 && s.rows().get(s.selectedRow()).icon().equals("launchlug")
                    && s.rows().get(s.selectedRow()).depth() == 3);
            ui(() -> undo.performClick());
            awaitTree("undo", s -> s.rows().size() == parts);
            ui(() -> redo.performClick());
            awaitTree("redo", s -> s.rows().size() == parts + 1);
            ui(() -> undo.performClick());
            awaitTree("undo again", s -> s.rows().size() == parts);

            // Freeform fins open their editor: drag, typed position, new point, crossing lines, apply, undo.
            ui(() -> addPart.performClick());
            ui(() -> dialogTiles.get("Freeform").performClick());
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
            ui(() -> undo.performClick());
            awaitTree("undo fin shape", s -> s.fin() != null && s.fin().points().length == 4);
            ui(() -> tabs[DESIGN].performClick());
            ui(() -> undo.performClick());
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
            ui(() -> tabs[DESIGN].performClick());
            ui(() -> partRows.get(snapshot.rows().get(3).id()).performClick());
            awaitTree("body page", s -> partOpen() && s.rows().get(3).id().equals(s.selectedId()) && settingsPanel.views.get("Length") instanceof EditText);
            var length = (EditText) ui(() -> settingsPanel.views.get("Length"));
            check(ui(() -> length.getText().toString()).equals("240"), "Body length " + length.getText());
            double whole = ui(() -> snapshot.figure().summary.lengthMeters());
            type(length, "260", true);
            awaitTree("length 260 mm", s -> Math.abs(s.figure().summary.lengthMeters() - whole - 0.020) < 1e-9);
            check(ui(() -> stale && staleNote.getVisibility() == View.VISIBLE), "Old results not marked");
            check(ui(() -> stability.getText().toString()).matches("(?s).*\\([+-]\\d.*\\)"), "Change of the stability");
            // The plus button once, then held down: that is a single undo step.
            var plus = ui(() -> ((android.view.ViewGroup) length.getParent().getParent()).getChildAt(2));
            ui(() -> plus.performClick());
            awaitTree("plus", s -> Math.abs(s.figure().summary.lengthMeters() - whole - 0.025) < 1e-9);
            ui(() -> { plus.setPressed(true); plus.performLongClick(); return null; });
            awaitTree("plus held", s -> s.figure().summary.lengthMeters() - whole > 0.039);
            ui(() -> { plus.setPressed(false); return null; });
            awaitTree("plus released", s -> pendingEdits == 0);
            ui(() -> undo.performClick());
            awaitTree("undo held plus", s -> Math.abs(s.figure().summary.lengthMeters() - whole - 0.025) < 1e-9);
            ui(() -> undo.performClick());
            awaitTree("undo plus", s -> Math.abs(s.figure().summary.lengthMeters() - whole - 0.020) < 1e-9);
            type(length, "-5", true);
            long until = System.currentTimeMillis() + 30_000;
            while (ui(() -> length.getError() == null)) {
                check(System.currentTimeMillis() < until, "Negative length not flagged");
                Thread.sleep(50);
            }
            ui(() -> { length.requestFocus(); length.setText("-7"); calculate.performClick(); return null; });
            idle("Refused value");
            check(ui(() -> current == flight && stale), "Flew with a refused value");
            ui(() -> undo.performClick());
            awaitTree("undo length", s -> Math.abs(s.figure().summary.lengthMeters() - whole) < 1e-9);
            var material = (Spinner) ui(() -> settingsPanel.views.get("Material"));
            double structure = ui(() -> snapshot.figure().summary.massWithoutMotorsKg());
            ui(() -> { material.setSelection(material.getSelectedItemPosition() == 0 ? 1 : 0); return null; });
            awaitTree("material", s -> s.figure().summary.massWithoutMotorsKg() != structure);
            ui(() -> undo.performClick());
            awaitTree("undo material", s -> Math.abs(s.figure().summary.massWithoutMotorsKg() - structure) < 1e-12);
            // A typed density changes the mass; a typed mass replaces the calculated one.
            var density = (EditText) ui(() -> settingsPanel.views.get("MaterialDensity"));
            double old = Double.parseDouble(ui(() -> density.getText().toString()));
            String before = ui(() -> detailMass.getText().toString());
            type(density, String.valueOf(old * 2), true);
            awaitTree("density", s -> s.figure().summary.massWithoutMotorsKg() > structure + 0.001 && !before.contentEquals(detailMass.getText()));
            ui(() -> undo.performClick());
            awaitTree("undo density", s -> Math.abs(s.figure().summary.massWithoutMotorsKg() - structure) < 1e-12);
            check(ui(() -> settingsPanel.views.get("CalculatedMass") instanceof TextView mass && mass.getText().toString().endsWith(" g")
                    && !settingsPanel.views.containsKey("OverrideMass")), "Density and mass");
            ui(() -> ((CompoundButton) settingsPanel.views.get("MassOverridden")).performClick());
            awaitTree("typed mass", s -> settingsPanel.views.get("OverrideMass") instanceof EditText
                    && Math.abs(s.figure().summary.massWithoutMotorsKg() - structure) < 1e-9);
            double tube = Double.parseDouble(ui(() -> ((EditText) settingsPanel.views.get("OverrideMass")).getText().toString())) / 1000;
            type((EditText) ui(() -> settingsPanel.views.get("OverrideMass")), "12", true);
            awaitTree("12 g", s -> Math.abs(s.figure().summary.massWithoutMotorsKg() - structure + tube - 0.012) < 1e-6
                    && s.rows().get(3).mass().equals("12 g"));
            ui(() -> undo.performClick());
            ui(() -> undo.performClick());
            awaitTree("undo mass", s -> Math.abs(s.figure().summary.massWithoutMotorsKg() - structure) < 1e-12
                    && !settingsPanel.views.containsKey("OverrideMass"));
            check(ui(() -> !settingsPanel.views.containsKey("Filled")), "Advanced setting shown as basic");
            ui(() -> settingsPanel.advanced.performClick());
            check(ui(() -> settingsPanel.views.get("Filled") instanceof CompoundButton), "Advanced settings not shown");
            ui(() -> nextPart.performClick());
            awaitTree("next part", s -> s.rows().get(4).id().equals(s.selectedId()) && detailBox.getVisibility() == View.VISIBLE);
            // Exact placement by the desktop's rules, then delete: back to the list.
            ui(() -> tabs[DESIGN].performClick());
            ui(() -> partRows.get(snapshot.rows().get(3).id()).performClick());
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
            ui(() -> motorRows.getChildAt(0).performClick());
            var picker = ui(() -> motorPicker);
            check(ui(() -> picker.dialog.isShowing() && picker.chosen() != null && picker.fitMount.isChecked()
                    && picker.chosen().row().digest().equals(Builder.MOTOR) && picker.shown().size() > 1), "Motor screen");
            var another = ui(() -> picker.shown().stream().filter(r -> !r.digest().equals(Builder.MOTOR)).findFirst().orElseThrow());
            int at = ui(() -> picker.shown().indexOf(another));
            ui(() -> picker.rows.getChildAt(at).performClick());
            check(ui(() -> picker.chosen().row().digest().equals(another.digest()) && picker.curve.lines().size() == 1
                    && !picker.delayChips.isEmpty()), "Motor row");
            ui(() -> picker.use.performClick());
            awaitTree("other motor", s -> another.digest().equals(s.mounts().get(0).motor().digest())
                    && java.util.Objects.equals(selected, s.selectedId()) && !motorPicker.dialog.isShowing());
            ui(() -> { openPart(mount.id()); return null; });
            awaitTree("mount page", s -> motorBox.getVisibility() == View.VISIBLE && s.motor() != null);
            ui(() -> motorRemove.performClick());
            awaitTree("remove motor", s -> !s.built().containsKey("motor") && !calculate.isEnabled() && missing.getVisibility() == View.VISIBLE);
            ui(() -> undo.performClick());
            awaitTree("undo remove", s -> another.digest().equals(s.motor().digest()));
            ui(() -> undo.performClick());
            awaitTree("undo motor", s -> Builder.MOTOR.equals(s.motor().digest()));

            // 7. Launch conditions are closed at first; wind changes the next run, shown with the previous one.
            ui(() -> tabs[LAUNCH].performClick());
            ui(() -> conditionsRow.performClick());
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
            ui(() -> menu.performClick());
            ui(() -> menuRows.get("examples").performClick());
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
            var older = new java.util.Properties();
            older.setProperty("tab", "2");
            check(screen(older) == LAUNCH, "Tab of an older version");
            Files.write(keptState().toPath(), "title=old\ndirty=true\ntab=0\n".getBytes());
            check(engine.submit(this::stored).get() == null && !keptState().exists(), "Old state file not dropped");

            // 11. Shared engine checks (same as the PC run).
            report = "PASS: ui ok (company links and mail, nose cone start, building steps, parts list, every part by touch, large drawing, plus and minus, density, "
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
                for (var dialog : new Dialog[]{tileDialog, plotDialog, bigDialog, stabilityDialog, menuDialog, examples == null ? null : examples.dialog,
                        motorPicker == null ? null : motorPicker.dialog, finEditor == null ? null : finEditor.dialog}) {
                    if (dialog != null) dialog.dismiss();
                }
                openConditions(false);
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
        runOnUiThread(() -> say(shown));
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
