// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.offline;

import android.app.Activity;
import android.app.Dialog;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;

/**
 * Motor chooser: search, manufacturer and class on top, then the list (filters of the desktop's
 * ThrustCurveMotorSelectionPanel). The tapped motor opens in its place in the list with its thrust
 * curve, data and ejection delays; the button that uses it stays at the bottom.
 */
final class MotorPicker {
    static final int LIMIT = 80;
    private final Activity activity;
    private final double mountDiameter;
    final Spinner manufacturer, diameter;
    final CompoundButton fitMount;
    final EditText search;
    final TextView count;
    final LinearLayout rows;
    final Button use;
    /** Of the open motor: its curve and delay chips. */
    PlotView curve;
    final List<Button> delayChips = new ArrayList<>();
    private final LinearLayout classChips;
    private final List<String> manufacturers;
    private String impulseClass;
    private List<MotorChooser.Row> shown = List.of();
    private MotorChooser.Detail chosen;
    private List<Double> delays = List.of();
    private int delayIndex;
    final Dialog dialog;
    private final ScrollView scroll;

    /** {@code room}: {@code mountDiameter} is the space for a motor tube that is made to fit the motor. */
    MotorPicker(Activity activity, double mountDiameter, boolean room, String currentDigest, double currentDelay,
                BiConsumer<String, Double> onChoose) {
        this.activity = activity;
        this.mountDiameter = mountDiameter;
        dialog = Ui.fullScreen(activity);
        var content = Ui.screen(dialog, tr("Choose motor", "모터 선택"), dialog::dismiss);
        content.setBackgroundColor(Ui.SURFACE);
        var top = Ui.column(activity);
        top.setPadding(dp(16), 0, dp(16), dp(4));
        content.addView(top);
        var line = Ui.row(top);
        search = new EditText(activity);
        search.setHint(tr("Search by name", "모터 이름 검색"));
        search.setHintTextColor(Ui.DIM);
        search.setTextColor(Ui.INK);
        search.setTextSize(16);
        search.setSingleLine();
        search.setBackground(Ui.rounded(activity, Ui.FIELD, 12));
        search.setPadding(dp(14), 0, dp(10), 0);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        line.addView(search, new LinearLayout.LayoutParams(0, dp(48), 1));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { refresh(); }
        });
        manufacturers = MotorChooser.manufacturers();
        var manufacturerNames = new ArrayList<String>();
        manufacturerNames.add(tr("All makers", "모든 제조사"));
        manufacturerNames.addAll(manufacturers);
        manufacturer = spinner(line, label("TCurveMotorCol.MANUFACTURER"), manufacturerNames);
        manufacturer.setLayoutParams(new LinearLayout.LayoutParams(dp(150), dp(48)));
        classChips = Ui.chips(top);

        // Off, larger motors are listed too, and then the diameter can be chosen.
        fitMount = Ui.toggle(top, label("TCMotorSelPan.checkbox.limitdiameter")
                + String.format(Locale.ROOT, " (%.1f mm)", mountDiameter * 1000));
        fitMount.setTextSize(14);
        fitMount.setChecked(true);
        if (room) fitMount.setVisibility(View.GONE); // nothing larger can be built
        var diameters = new ArrayList<String>();
        diameters.add(label("TCurveMotorCol.DIAMETER") + ": " + tr("All", "전체"));
        for (double d : MotorChooser.DIAMETERS) diameters.add(String.format(Locale.ROOT, "%.0f mm", d * 1000));
        diameter = spinner(top, label("TCurveMotorCol.DIAMETER"), diameters);
        diameter.setVisibility(View.GONE);
        fitMount.setOnCheckedChangeListener((v, checked) -> {
            diameter.setVisibility(checked ? View.GONE : View.VISIBLE);
            if (checked) diameter.setSelection(0, false);
            refresh();
        });
        count = Ui.text(top, "", 12, Ui.DIM);

        scroll = new ScrollView(activity);
        rows = Ui.column(activity);
        rows.setPadding(dp(8), 0, dp(8), dp(12));
        scroll.addView(rows);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        var bottom = Ui.column(activity);
        bottom.setPadding(dp(16), dp(8), dp(16), dp(10));
        content.addView(bottom);
        use = Ui.button(bottom, tr("Tap a motor in the list.", "목록에서 모터를 누르세요."), null, Ui.FILLED, () -> {
            if (chosen == null) return;
            onChoose.accept(chosen.row().digest(), delays.get(delayIndex));
            dialog.dismiss();
        });
        use.setEnabled(false);

        refresh();
        // An empty mount starts with the default motor when it fits.
        if (currentDigest != null) choose(currentDigest, currentDelay);
        else if (mountDiameter > 0.0125) choose(Builder.MOTOR, Builder.MOTOR_DELAY);
        scroll.post(() -> {
            for (int i = 0; i < rows.getChildCount(); i++) {
                if (rows.getChildAt(i).isSelected()) scroll.scrollTo(0, Math.max(0, rows.getChildAt(i).getTop() - dp(60)));
            }
        });
    }

    void show() { dialog.show(); }

    private static String tr(String en, String ko) { return Lang.tr(en, ko); }

    private int dp(int n) { return Ui.dp(activity, n); }

    private static String label(String key) {
        String text = DesignSession.text(key);
        return text.endsWith(":") ? text.substring(0, text.length() - 1).trim() : text;
    }

    private Spinner spinner(LinearLayout box, String title, List<String> items) {
        var spinner = Ui.spinner(box, null);
        spinner.setContentDescription(title);
        spinner.setAdapter(Ui.choices(activity, items));
        spinner.setSelection(0, false);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            private int last;
            @Override public void onItemSelected(AdapterView<?> p, View v, int i, long id) {
                if (i != last) refresh();
                last = i;
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
        return spinner;
    }

    List<MotorChooser.Row> shown() { return shown; }

    MotorChooser.Detail chosen() { return chosen; }

    /** The filters (desktop MotorRowFilter) with one impulse class, or with all. */
    private List<MotorChooser.Row> list(String impulse) {
        int m = manufacturer.getSelectedItemPosition();
        return MotorChooser.list(new MotorChooser.Filter(m <= 0 ? null : manufacturers.get(m - 1), impulse,
                diameter.getSelectedItemPosition() - 1, fitMount.isChecked() ? mountDiameter : null, search.getText().toString()));
    }

    /** Runs the filters again: only classes that have a motor are offered; at most {@link #LIMIT} rows. */
    void refresh() {
        var all = list(null);
        var classes = new java.util.TreeSet<String>();
        for (var row : all) classes.add(row.impulseClass());
        if (impulseClass != null && !classes.contains(impulseClass)) impulseClass = null;
        shown = impulseClass == null ? all : all.stream().filter(r -> r.impulseClass().equals(impulseClass)).toList();
        classChips.removeAllViews();
        Ui.chip(classChips, tr("All", "전체"), () -> only(null)).setSelected(impulseClass == null);
        for (String c : classes) Ui.chip(classChips, c, () -> only(c)).setSelected(c.equals(impulseClass));
        count.setText(label("TCMotorSelPan.lbl.nrOfMotors") + " " + shown.size()
                + (shown.size() > LIMIT ? "  ·  " + String.format(Locale.ROOT,
                tr("First %d shown, narrow the filters", "%d개까지만 표시합니다. 조건을 좁혀 보세요"), LIMIT) : ""));
        fill();
    }

    void only(String impulse) {
        impulseClass = impulse;
        refresh();
        scroll.scrollTo(0, 0);
    }

    private void fill() {
        rows.removeAllViews();
        curve = null;
        delayChips.clear();
        // The mount's present motor may stand further down in a long list.
        int at = -1;
        for (int i = LIMIT; chosen != null && i < shown.size(); i++) if (shown.get(i).digest().equals(chosen.row().digest())) at = i;
        if (at >= 0) addRow(shown.get(at));
        for (int i = 0; i < Math.min(LIMIT, shown.size()); i++) addRow(shown.get(i));
    }

    /** As printed on the motor, with the chosen delay. */
    private String name() {
        return chosen.row().manufacturer() + " "
                + rocketry.figure.RocketFigureData.motorName(MotorChooser.motor(chosen.row().digest()), delays.get(delayIndex));
    }

    /** Impulse class in a badge, then the name over its size and total impulse. */
    private void addRow(MotorChooser.Row row) {
        boolean selected = chosen != null && chosen.row().digest().equals(row.digest());
        var holder = Ui.column(activity);
        holder.setBackground(Ui.ripple(activity, Ui.rounded(activity, selected ? Ui.TONE : 0, 14), 14));
        holder.setPadding(dp(8), dp(8), dp(8), dp(8));
        var view = new LinearLayout(activity);
        view.setGravity(Gravity.CENTER_VERTICAL);
        holder.addView(view);
        var badge = new TextView(activity);
        badge.setText(row.impulseClass());
        badge.setTextSize(16);
        badge.setGravity(Gravity.CENTER);
        badge.setTextColor(selected ? Ui.ON_PRIMARY : Ui.ON_TONE);
        badge.setBackground(Ui.rounded(activity, selected ? Ui.PRIMARY : Ui.TONE, 10));
        Ui.bold(badge);
        view.addView(badge, new LinearLayout.LayoutParams(dp(40), dp(40)));
        var names = Ui.column(activity);
        names.setPadding(dp(12), 0, 0, 0);
        boolean standard = row.digest().equals(Builder.MOTOR);
        Ui.bold(Ui.text(names, standard ? "Estes A3-4T" : row.manufacturer() + " " + row.designation(), 15, selected ? Ui.ON_TONE : Ui.INK));
        Ui.text(names, String.format(Locale.ROOT, "%.0f × %.0f mm  ·  %.1f N·s", row.diameter() * 1000,
                row.length() * 1000, row.totalImpulse()), 13, selected ? Ui.ON_TONE : Ui.DIM);
        view.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        if (standard) {
            var mark = Ui.text(view, tr("Default motor", "기본 모터"), 13, Ui.ORANGE);
            mark.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
            Ui.bold(mark);
        }
        holder.setSelected(selected);
        if (selected) open(holder); else holder.setOnClickListener(v -> choose(row.digest(), Double.NaN));
        rows.addView(holder, new LinearLayout.LayoutParams(-1, -2));
    }

    /** The chosen motor's thrust curve, data (desktop MotorInformationPanel) and delays. */
    private void open(LinearLayout holder) {
        curve = new PlotView(activity);
        curve.setBackground(Ui.rounded(activity, Ui.SURFACE, 12));
        var params = new LinearLayout.LayoutParams(-1, dp(150));
        params.topMargin = dp(8);
        holder.addView(curve, params);
        curve.set(chosen.time(), new double[0], List.of(new PlotView.Line(tr("Thrust", "추력"), "N", chosen.thrust(), new double[0], 3)), List.of());
        var facts = Ui.row(holder);
        facts.setPadding(0, dp(8), 0, 0);
        fact(facts, "TCMotorSelPan.lbl.Avgthrust", "%.1f N", chosen.averageThrust());
        fact(facts, "TCMotorSelPan.lbl.Maxthrust", "%.1f N", chosen.maxThrust());
        fact(facts, "TCMotorSelPan.lbl.Burntime", "%.2f s", chosen.burnTime());
        var more = new ArrayList<String>();
        more.add(label("TCMotorSelPan.lbl.Launchmass") + String.format(Locale.ROOT, " %.1f g", chosen.launchMass() * 1000));
        more.add(label("TCMotorSelPan.lbl.Emptymass") + String.format(Locale.ROOT, " %.1f g", chosen.burnoutMass() * 1000));
        if (!chosen.type().isEmpty()) more.add(chosen.type());
        if (!chosen.propellant().isEmpty()) more.add(chosen.propellant());
        Ui.text(holder, String.join("  ·  ", more), 13, Ui.ON_TONE);
        Ui.text(holder, label("TCMotorSelPan.lbl.Ejectionchargedelay"), 13, Ui.ON_TONE).setPadding(0, dp(6), 0, 0);
        var chips = Ui.chips(holder);
        for (int i = 0; i < delays.size(); i++) {
            int index = i;
            var chip = Ui.chip(chips, MotorChooser.delay(delays.get(i)) + (Double.isFinite(delays.get(i)) ? " s" : ""), () -> {
                delayIndex = index;
                title();
            });
            var back = Ui.rounded(activity, Ui.SURFACE, 18);
            var on = Ui.rounded(activity, Ui.PRIMARY, 18);
            var states = new android.graphics.drawable.StateListDrawable();
            states.addState(new int[]{android.R.attr.state_selected}, on);
            states.addState(new int[0], back);
            chip.setBackground(Ui.ripple(activity, states, 18));
            chip.setTextColor(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_selected}, {}}, new int[]{Ui.ON_PRIMARY, Ui.INK}));
            delayChips.add(chip);
        }
        title();
    }

    private void fact(LinearLayout box, String key, String format, double value) {
        var column = Ui.column(activity);
        box.addView(column, new LinearLayout.LayoutParams(0, -2, 1));
        Ui.text(column, label(key), 12, Ui.ON_TONE).setPadding(0, 0, 0, 0);
        var number = Ui.text(column, String.format(Locale.ROOT, format, value), 16, Ui.INK);
        number.setPadding(0, 0, 0, 0);
        Ui.bold(number);
    }

    private void title() {
        for (int i = 0; i < delayChips.size(); i++) delayChips.get(i).setSelected(i == delayIndex);
        use.setText(String.format(Locale.ROOT, tr("Use %s", "%s 사용"), name()));
    }

    /** Opens a motor in the list; the rows above it stay where they are. */
    void choose(String digest, double preferredDelay) {
        var next = MotorChooser.detail(digest);
        if (next == null) return;
        chosen = next;
        delays = new ArrayList<>(chosen.delays());
        if (delays.isEmpty()) delays.add(info.openrocket.core.motor.Motor.PLUGGED_DELAY);
        delayIndex = Math.max(0, delays.indexOf(preferredDelay));
        use.setEnabled(true);
        fill();
        title();
        scroll.post(() -> { // the row before the opened one may have closed above it
            for (int i = 0; i < rows.getChildCount(); i++) {
                var row = rows.getChildAt(i);
                if (row.isSelected() && row.getTop() < scroll.getScrollY()) scroll.smoothScrollTo(0, row.getTop());
            }
        });
    }
}
