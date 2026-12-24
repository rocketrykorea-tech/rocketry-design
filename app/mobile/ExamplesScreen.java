// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.offline;

import android.app.Activity;
import android.app.Dialog;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import rocketry.figure.RocketFigureData;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;

/**
 * Full-screen gallery of example rockets: a card with drawing, size, motor and calculated height
 * for each; tapping one shows a large drawing, its numbers and parts, and opens it as a design.
 * With {@code only}, it is just that rocket's page, and going back leads to the app.
 */
final class ExamplesScreen {
    /** {@code flight} is null until it has been calculated. */
    private static final class Item {
        final Builder.Example example;
        byte[] ork;
        DesignSession.Snapshot snapshot;
        OfflineFlight.Result flight;
        TextView result;
        /** Keeps the gallery's order, whatever is loaded first. */
        LinearLayout holder;

        Item(Builder.Example example) { this.example = example; }
    }

    private final Activity activity;
    private final Consumer<byte[]> onOpen;
    final Dialog dialog;
    private final ScrollView list, page;
    private final LinearLayout listBox, pageBox;
    private final android.window.OnBackInvokedCallback back = this::showList;
    private Item shown;
    /** Cards by example key, the open example's button and drawing (tests). */
    final Map<String, View> cards = new LinkedHashMap<>();
    Button open;
    RocketView drawing;
    private final Map<String, Item> items = new LinkedHashMap<>();

    private final boolean single;

    ExamplesScreen(Activity activity, ExecutorService engine, Builder.Example only, Consumer<byte[]> onOpen) {
        single = only != null;
        this.activity = activity;
        this.onOpen = onOpen;
        dialog = Ui.fullScreen(activity);
        var content = Ui.screen(dialog, tr("Example rockets", "예시 로켓"), this::close);
        var frame = new android.widget.FrameLayout(activity);
        content.addView(frame, new LinearLayout.LayoutParams(-1, 0, 1));
        list = new ScrollView(activity);
        page = new ScrollView(activity);
        listBox = Ui.column(activity);
        pageBox = Ui.column(activity);
        for (var scroll : List.of(list, page)) {
            var box = scroll == list ? listBox : pageBox;
            box.setPadding(dp(12), dp(4), dp(12), dp(20));
            scroll.addView(box);
            frame.addView(scroll);
        }
        page.setVisibility(View.GONE);
        var loading = Ui.text(listBox, tr("Loading the examples…", "예시를 불러오는 중…"), 14, Ui.DIM);
        dialog.show();
        Boolean bundled = null;
        for (var example : single ? List.of(only) : Builder.EXAMPLES) {
            var item = new Item(example);
            items.put(example.key(), item);
            if (single) continue;
            boolean file = example.file() != null;
            if (bundled == null || bundled != file) {
                bundled = file;
                var title = Ui.section(listBox, file ? tr("OpenRocket example designs", "OpenRocket 예시 설계")
                        : tr("Rockets for the Estes A3-4T", "Estes A3-4T 로켓"), null);
                title.setPadding(dp(8), dp(8), dp(8), dp(8));
            }
            item.holder = Ui.column(activity);
            listBox.addView(item.holder);
        }
        // Drawings first, so the gallery fills quickly; the flights follow one by one.
        for (var item : items.values()) {
            engine.execute(() -> {
                if (!dialog.isShowing()) return;
                try {
                    item.ork = Builder.example(item.example);
                    item.snapshot = DesignSession.open(item.ork).snapshot();
                    activity.runOnUiThread(() -> {
                        loading.setVisibility(View.GONE);
                        if (!dialog.isShowing()) return;
                        if (single) showItem(item); else addCard(item);
                    });
                } catch (Exception | LinkageError e) {
                    Log.e(DesignActivity.TAG, "Example " + item.example.key(), e);
                    if (single) activity.runOnUiThread(() -> loading.setText(tr("Could not complete. ", "완료하지 못했습니다. ") + e.getMessage()));
                }
            });
        }
        for (var item : items.values()) {
            engine.execute(() -> {
                if (!dialog.isShowing() || item.ork == null) return;
                try {
                    var flight = OfflineFlight.simulate(item.ork, 42, null);
                    activity.runOnUiThread(() -> {
                        item.flight = flight;
                        if (item.result != null) item.result.setText(result(item));
                        if (shown == item && dialog.isShowing()) showItem(item);
                    });
                } catch (Exception | LinkageError e) {
                    Log.e(DesignActivity.TAG, "Example flight " + item.example.key(), e);
                }
            });
        }
    }

    private static String tr(String en, String ko) { return Lang.tr(en, ko); }

    private int dp(float n) { return Ui.dp(activity, n); }

    /** True when this example's flight has been calculated. */
    boolean flown(String key) { return items.get(key).flight != null; }

    private static String size(RocketFigureData.Summary s) {
        return String.format(Locale.ROOT, "Ø %.0f × %.0f mm  ·  %.0f g  ·  %s", s.maxDiameterMeters() * 1000,
                s.lengthMeters() * 1000, s.massWithMotorsKg() * 1000, s.motors());
    }

    private static String result(Item item) {
        String stability = String.format(Locale.ROOT, "%s %.2f cal", tr("Stability", "안정성"),
                item.snapshot.figure().summary.stabilityCalibers());
        return stability + "  ·  " + (item.flight == null ? tr("Calculating…", "계산 중…")
                : String.format(Locale.ROOT, "%s %.0f m", tr("Apogee", "최고 고도"), item.flight.apogeeMeters()));
    }

    private void addCard(Item item) {
        var card = Ui.card(item.holder);
        card.setBackground(Ui.ripple(activity, card.getBackground(), 20));
        var view = new RocketView(activity);
        view.setSheet(false);
        view.setMarks(false);
        view.setData(item.snapshot.figure());
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.addView(view, new LinearLayout.LayoutParams(-1, dp(120)));
        Ui.bold(Ui.text(card, item.example.name(), 17, Ui.INK));
        Ui.text(card, size(item.snapshot.figure().summary), 13, Ui.DIM);
        item.result = Ui.text(card, result(item), 14, Ui.ON_TONE);
        card.setOnClickListener(v -> showItem(item));
        cards.put(item.example.key(), card);
    }

    private void showItem(Item item) {
        if (shown == null && !single) {
            dialog.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, back);
        }
        boolean refresh = shown == item;
        shown = item;
        pageBox.removeAllViews();
        var s = item.snapshot.figure().summary;
        var figure = Ui.card(pageBox);
        figure.setPadding(dp(10), dp(12), dp(10), dp(10));
        var title = Ui.text(figure, item.example.name(), 20, Ui.INK);
        title.setPadding(dp(6), 0, dp(6), dp(8));
        Ui.bold(title);
        var bar = new LinearLayout(activity);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, 0, 0, dp(8));
        figure.addView(bar);
        var views = Ui.segments(bar);
        drawing = new RocketView(activity);
        var part = Ui.text(bar, tr("Tap a part to see its name", "부품을 누르면 이름이 나옵니다"), 13, Ui.DIM);
        part.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        part.setGravity(Gravity.END);
        part.setPadding(dp(8), 0, dp(4), 0);
        Button[] sides = new Button[2];
        Runnable choose = () -> {
            sides[0].setSelected(drawing.view() == RocketFigureData.View.SIDE);
            sides[1].setSelected(drawing.view() == RocketFigureData.View.BACK);
        };
        sides[0] = Ui.segment(views, tr("Side", "측면도"), () -> { drawing.setView(RocketFigureData.View.SIDE); choose.run(); });
        sides[1] = Ui.segment(views, tr("Back", "후면도"), () -> { drawing.setView(RocketFigureData.View.BACK); choose.run(); });
        choose.run();
        drawing.setData(item.snapshot.figure());
        drawing.setOnPick(id -> {
            drawing.setSelectedId(id);
            for (var row : item.snapshot.rows()) {
                if (row.id().equals(id)) part.setText(row.name() + (row.size().isEmpty() ? "" : "\n" + row.size()));
            }
        });
        figure.addView(drawing, new LinearLayout.LayoutParams(-1, dp(260)));

        open = Ui.button(pageBox, tr("Open this rocket", "이 로켓 열기"), "ic_open", Ui.FILLED, () -> {
            if (!single) showList();
            dialog.dismiss();
            onOpen.accept(item.ork);
        });
        ((LinearLayout.LayoutParams) open.getLayoutParams()).bottomMargin = dp(12);

        var facts = Ui.card(pageBox);
        facts.setPadding(dp(16), dp(16), dp(16), dp(8));
        String wait = tr("Calculating…", "계산 중…");
        String[][] values = {
                {tr("Apogee", "최고 고도"), item.flight == null ? wait : String.format(Locale.ROOT, "%.1f m", item.flight.apogeeMeters())},
                {tr("Landing speed", "지면 도달 속력"), item.flight == null ? wait
                        : String.format(Locale.ROOT, "%.2f m/s", item.flight.landingSpeedMetersPerSecond())},
                {tr("Stability", "안정성"), String.format(Locale.ROOT, "%.2f cal", s.stabilityCalibers())},
                {tr("Motor", "모터"), s.motors()},
                {tr("Length", "길이"), String.format(Locale.ROOT, "%.0f mm", s.lengthMeters() * 1000)},
                {tr("Mass with motor", "무게 (모터 포함)"), String.format(Locale.ROOT, "%.1f g", s.massWithMotorsKg() * 1000)}};
        LinearLayout pair = null;
        for (int i = 0; i < values.length; i++) {
            if (i % 2 == 0) pair = Ui.row(facts);
            new Ui.Metric(pair, values[i][0], 17).set(values[i][1], null);
        }

        var parts = Ui.card(pageBox);
        Ui.section(parts, tr("Components", "로켓 구성"), null);
        for (var row : item.snapshot.rows()) {
            if (row.depth() < 2) continue; // the rocket and its stage
            var line = new LinearLayout(activity);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setMinimumHeight(dp(44));
            line.setPadding(dp(16 * (row.depth() - 2)), 0, 0, 0);
            Ui.image(line, Ui.icon(activity, "part_" + row.icon(), Ui.PRIMARY, 40, 32), 40, 32);
            var name = Ui.text(line, row.name(), 15, Ui.INK);
            name.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            name.setPadding(dp(10), 0, dp(8), 0);
            var size = Ui.text(line, row.size().isEmpty() ? row.mass() : row.size(), 13, Ui.DIM);
            size.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
            parts.addView(line);
        }
        list.setVisibility(View.GONE);
        page.setVisibility(View.VISIBLE);
        if (!refresh) page.scrollTo(0, 0);
    }

    private void showList() {
        if (shown != null) dialog.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(back);
        shown = null;
        page.setVisibility(View.GONE);
        list.setVisibility(View.VISIBLE);
    }

    /** The back arrow: from a rocket to the list, from the list back to the app. */
    private void close() {
        if (shown != null && !single) showList(); else dialog.dismiss();
    }
}
