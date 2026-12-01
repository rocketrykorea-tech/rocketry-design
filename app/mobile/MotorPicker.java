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
 * Motor chooser dialog, after the desktop ThrustCurveMotorSelectionPanel: filters (manufacturer,
 * impulse class, diameter, "limit to mount", search), the motor list, the chosen motor's data and
 * thrust curve, and its ejection delay. Labels are the desktop's translated texts.
 */
final class MotorPicker {
    static final int LIMIT = 80;
    private final Activity activity;
    private final double mountDiameter;
    private final BiConsumer<String, Double> onChoose;
    final Spinner manufacturer, impulse, diameter, delay;
    final CompoundButton fitMount;
    final EditText search;
    final TextView count, details;
    final LinearLayout rows;
    final Button use;
    final PlotView curve;
    private final LinearLayout data, chosenBox;
    private final List<String> manufacturers;
    private List<MotorChooser.Row> shown = List.of();
    private MotorChooser.Detail chosen;
    private List<Double> delays = List.of();
    final Dialog dialog;
    private final ScrollView scroll;

    /** {@code room}: {@code mountDiameter} is the space for a motor tube that is made to fit the motor. */
    MotorPicker(Activity activity, double mountDiameter, boolean room, String currentDigest, double currentDelay,
                BiConsumer<String, Double> onChoose) {
        this.activity = activity;
        this.mountDiameter = mountDiameter;
        this.onChoose = onChoose;
        dialog = Ui.fullScreen(activity);
        var content = Ui.screen(dialog, label("TCMotorSelPan.lbl.Selrocketmotor"), dialog::dismiss);
        var box = Ui.column(activity);
        box.setPadding(dp(20), dp(4), dp(20), dp(20));
        box.setBackgroundColor(Ui.SURFACE);
        scroll = new ScrollView(activity);
        scroll.addView(box);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        // The chosen motor (data, thrust curve, delay, use) stays on top; the filters and list follow.
        details = Ui.text(box, tr("Tap a motor in the list below.", "아래 목록에서 모터를 누르세요."), 15, Ui.DIM);
        chosenBox = Ui.column(activity);
        chosenBox.setVisibility(View.GONE);
        box.addView(chosenBox);
        curve = new PlotView(activity);
        chosenBox.addView(curve, new LinearLayout.LayoutParams(-1, dp(170)));
        data = Ui.column(activity);
        chosenBox.addView(data);
        delay = Ui.spinner(chosenBox, label("TCMotorSelPan.lbl.Ejectionchargedelay"));
        delay.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int i, long id) { title(); }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
        use = Ui.button(chosenBox, tr("Use this motor", "이 모터 사용"), null, Ui.FILLED, () -> { });
        use.setEnabled(false);
        use.setOnClickListener(v -> {
            if (chosen == null || delay.getSelectedItemPosition() < 0) return;
            double seconds = delays.get(delay.getSelectedItemPosition());
            onChoose.accept(chosen.row().digest(), seconds);
            dialog.dismiss();
        });
        var space = new android.widget.Space(activity);
        box.addView(space, new LinearLayout.LayoutParams(-1, dp(16)));

        search = Ui.input(box, label("TCMotorSelPan.lbl.Search"), "");
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { refresh(); }
        });
        manufacturers = MotorChooser.manufacturers();
        var manufacturerNames = new ArrayList<String>();
        manufacturerNames.add(tr("All", "전체"));
        manufacturerNames.addAll(manufacturers);
        manufacturer = spinner(box, label("TCurveMotorCol.MANUFACTURER"), manufacturerNames);
        var pair = Ui.row(box);
        var classes = new ArrayList<String>();
        classes.add(tr("All", "전체"));
        classes.addAll(List.of(MotorChooser.CLASSES));
        impulse = spinner(pair, label("TCurveMotorCol.TOTAL_IMPULSE"), classes);
        var diameters = new ArrayList<String>();
        diameters.add(tr("All", "전체"));
        for (double d : MotorChooser.DIAMETERS) diameters.add(String.format(Locale.ROOT, "%.0f mm", d * 1000));
        diameter = spinner(pair, label("TCurveMotorCol.DIAMETER"), diameters);
        fitMount = Ui.toggle(box, label("TCMotorSelPan.checkbox.limitdiameter")
                + String.format(Locale.ROOT, " (%.1f mm)", mountDiameter * 1000));
        fitMount.setChecked(true);
        if (room) fitMount.setVisibility(View.GONE); // nothing larger can be built
        fitMount.setOnCheckedChangeListener((v, checked) -> refresh());
        count = Ui.text(box, "", 13, Ui.DIM);
        rows = Ui.column(activity);
        box.addView(rows);

        refresh();
        // An empty mount starts with the default motor when it fits.
        if (currentDigest != null) choose(currentDigest, currentDelay);
        else if (mountDiameter > 0.0125) choose(Builder.MOTOR, Builder.MOTOR_DELAY);
    }

    void show() { dialog.show(); }

    private static String tr(String en, String ko) { return Lang.tr(en, ko); }

    private int dp(int n) { return Ui.dp(activity, n); }

    private static String label(String key) {
        String text = DesignSession.text(key);
        return text.endsWith(":") ? text.substring(0, text.length() - 1).trim() : text;
    }

    private Spinner spinner(LinearLayout box, String title, List<String> items) {
        var spinner = Ui.spinner(box, title);
        spinner.setAdapter(Ui.choices(activity, items));
        spinner.setSelection(0, false);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int i, long id) { refresh(); }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        });
        return spinner;
    }

    List<MotorChooser.Row> shown() { return shown; }

    MotorChooser.Detail chosen() { return chosen; }

    /** Re-runs the filter (desktop MotorRowFilter) and lists up to {@link #LIMIT} motors. */
    void refresh() {
        int m = manufacturer.getSelectedItemPosition(), c = impulse.getSelectedItemPosition(), d = diameter.getSelectedItemPosition();
        shown = MotorChooser.list(new MotorChooser.Filter(m <= 0 ? null : manufacturers.get(m - 1),
                c <= 0 ? null : MotorChooser.CLASSES[c - 1], d - 1, fitMount.isChecked() ? mountDiameter : null,
                search.getText().toString()));
        count.setText(label("TCMotorSelPan.lbl.nrOfMotors") + " " + shown.size()
                + (shown.size() > LIMIT ? "  ·  " + String.format(Locale.ROOT,
                tr("First %d shown, narrow the filters", "처음 %d개만 표시, 필터를 좁히세요"), LIMIT) : ""));
        rows.removeAllViews();
        for (int i = 0; i < Math.min(LIMIT, shown.size()); i++) addRow(shown.get(i));
    }

    /** The chosen motor as printed on it, with the chosen delay. */
    private void title() {
        int at = delay.getSelectedItemPosition();
        if (chosen == null || at < 0 || at >= delays.size()) return;
        details.setText(chosen.row().manufacturer() + " "
                + rocketry.figure.RocketFigureData.motorName(MotorChooser.motor(chosen.row().digest()), delays.get(at)));
    }

    /** Impulse class in a badge, then the name over its size and total impulse. */
    private void addRow(MotorChooser.Row row) {
        boolean selected = chosen != null && chosen.row().digest().equals(row.digest());
        var view = new LinearLayout(activity);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setPadding(dp(8), dp(8), dp(8), dp(8));
        view.setBackground(Ui.ripple(activity, Ui.rounded(activity, selected ? Ui.TONE : 0, 14), 14));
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
        if (standard) Ui.bold(Ui.text(names, tr("Default motor", "기본 모터"), 13, Ui.ORANGE));
        Ui.text(names, String.format(Locale.ROOT, "%.0f × %.0f mm  ·  %.1f N·s", row.diameter() * 1000,
                row.length() * 1000, row.totalImpulse()), 13, selected ? Ui.ON_TONE : Ui.DIM);
        view.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        view.setSelected(selected);
        view.setOnClickListener(v -> choose(row.digest(), Double.NaN));
        rows.addView(view, new LinearLayout.LayoutParams(-1, -2));
    }

    /** Shows the motor's data (desktop MotorInformationPanel), thrust curve and delays. */
    void choose(String digest, double preferredDelay) {
        chosen = MotorChooser.detail(digest);
        if (chosen == null) return;
        var r = chosen.row();
        details.setTextSize(20);
        details.setTextColor(Ui.INK);
        Ui.bold(details);
        chosenBox.setVisibility(View.VISIBLE);
        curve.set(chosen.time(), new double[0], List.of(new PlotView.Line(tr("Thrust", "추력"), "N", chosen.thrust(), new double[0], 3)), List.of());
        data.removeAllViews();
        fact("TCMotorSelPan.lbl.Totalimpulse", "%.2f N·s (" + r.impulseClass() + ")", r.totalImpulse());
        fact("TCMotorSelPan.lbl.Avgthrust", "%.2f N", chosen.averageThrust());
        fact("TCMotorSelPan.lbl.Maxthrust", "%.2f N", chosen.maxThrust());
        fact("TCMotorSelPan.lbl.Burntime", "%.2f s", chosen.burnTime());
        fact("TCMotorSelPan.lbl.Launchmass", "%.1f g", chosen.launchMass() * 1000);
        fact("TCMotorSelPan.lbl.Emptymass", "%.1f g", chosen.burnoutMass() * 1000);
        Ui.pair(data, label("TCMotorSelPan.lbl.Motortype"), chosen.type());
        if (!chosen.propellant().isEmpty()) Ui.pair(data, label("TCMotorSelPan.lbl.Propinfo"), chosen.propellant());
        delays = new ArrayList<>(chosen.delays());
        if (delays.isEmpty()) delays.add(info.openrocket.core.motor.Motor.PLUGGED_DELAY);
        int pick = 0;
        var names = new ArrayList<String>();
        for (int i = 0; i < delays.size(); i++) {
            names.add(MotorChooser.delay(delays.get(i)) + (Double.isFinite(delays.get(i)) ? " s" : ""));
            if (delays.get(i).equals(preferredDelay)) pick = i;
        }
        delay.setAdapter(Ui.choices(activity, names));
        delay.setSelection(pick, false);
        title();
        use.setEnabled(true);
        refresh();
        scroll.post(() -> scroll.smoothScrollTo(0, 0));
    }

    private void fact(String key, String format, double value) {
        Ui.pair(data, label(key), String.format(Locale.ROOT, format, value));
    }
}
