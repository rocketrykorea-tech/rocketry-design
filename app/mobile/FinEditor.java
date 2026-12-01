// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.offline;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Edits the outline of freeform fins on a full screen: drag a point or type its position, add and
 * delete points. Nothing changes until "Apply", which is one undo step. The first point is fixed
 * and the last one stays on the body, as the engine requires.
 */
final class FinEditor {
    private static final double SNAP = 0.5;

    private final Activity activity;
    private final boolean flat;
    private final double[][] original;
    private final double lowest;
    final List<double[]> points = new ArrayList<>();
    int selected = 1;
    final Dialog dialog;
    final Outline view;
    final EditText back, height;
    final Button add, delete, apply;
    private final TextView which, note;
    private boolean binding, typo;

    FinEditor(Activity activity, FinShape fin, Consumer<double[][]> onApply) {
        this.activity = activity;
        flat = fin.flat();
        original = fin.points();
        double low = 0;
        for (double[] p : original) {
            points.add(p.clone());
            low = Math.min(low, p[1]);
        }
        lowest = flat ? low : Double.NEGATIVE_INFINITY;

        dialog = Ui.fullScreen(activity);
        var content = Ui.screen(dialog, tr("Fin shape", "날개 모양"), this::close);
        content.setBackgroundColor(Ui.SURFACE);
        var body = Ui.column(activity);
        content.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        view = new Outline(activity);
        body.addView(view);
        var scroll = new ScrollView(activity);
        body.addView(scroll);
        var controls = Ui.column(activity);
        controls.setPadding(dp(16), dp(8), dp(16), dp(12));
        scroll.addView(controls);

        note = Ui.note(controls);
        which = Ui.text(controls, "", 14, Ui.INK);
        Ui.bold(which);
        Ui.text(controls, tr("Drag a point to change the shape, or type its position.", "점을 끌어 모양을 바꾸거나 위치를 입력하세요."), 13, Ui.DIM)
                .setPadding(0, 0, 0, dp(8));
        var position = Ui.row(controls);
        back = number(position, tr("From the front", "앞에서부터"), 0);
        height = number(position, tr("Height", "높이"), 1);
        var tools = Ui.row(controls);
        add = Ui.button(tools, tr("Add point", "점 추가"), "ic_add", Ui.TONAL, this::addPoint);
        delete = Ui.button(tools, tr("Delete point", "점 삭제"), "ic_delete", Ui.TONAL, this::deletePoint);
        controls.addView(new android.widget.Space(activity), new LinearLayout.LayoutParams(-1, dp(8)));
        apply = Ui.button(controls, tr("Apply", "적용"), "ic_check", Ui.FILLED, () -> {
            onApply.accept(points.toArray(new double[0][]));
            dialog.dismiss();
        });

        // Controls below the drawing, or beside it in landscape (also after turning the phone).
        Runnable arrange = () -> {
            boolean wide = activity.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
            if (view.getLayoutParams().width == 0 == wide && body.getTag() != null) return;
            body.setTag(wide);
            body.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            view.setLayoutParams(wide ? new LinearLayout.LayoutParams(0, -1, 1) : new LinearLayout.LayoutParams(-1, 0, 1));
            scroll.setLayoutParams(wide ? new LinearLayout.LayoutParams(dp(320), -1) : new LinearLayout.LayoutParams(-1, -2));
        };
        arrange.run();
        body.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> { if (r - l != or - ol) body.post(arrange); });
        refresh();
    }

    void show() {
        dialog.show();
        // Registered after the dialog's own callback, so this one runs first.
        dialog.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::close);
    }

    private static String tr(String en, String ko) { return Lang.tr(en, ko); }

    private int dp(float n) { return Ui.dp(activity, n); }

    private boolean changed() { return typo || !java.util.Arrays.deepEquals(original, points.toArray(new double[0][])); }

    void close() {
        if (!changed()) {
            dialog.dismiss();
            return;
        }
        Ui.show(new AlertDialog.Builder(activity)
                .setTitle(tr("Close without applying the new shape?", "바꾼 모양을 적용하지 않고 닫을까요?"))
                .setPositiveButton(tr("Discard", "버리기"), (d, i) -> dialog.dismiss())
                .setNegativeButton(android.R.string.cancel, null).create());
    }

    private boolean last(int index) { return index == points.size() - 1; }

    private EditText number(LinearLayout row, String label, int axis) {
        var input = Ui.input(row, label, "mm");
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                if (binding) return;
                try {
                    double value = Double.parseDouble(s.toString().trim().replace(',', '.'));
                    if (axis == 1 && value < lowest) throw new NumberFormatException();
                    points.get(selected)[axis] = value;
                    typo = false;
                    input.setError(null);
                } catch (NumberFormatException e) {
                    typo = true;
                    input.setError(tr("Enter a number", "숫자를 입력하세요"));
                }
                view.fit();
                state();
            }
        });
        return input;
    }

    private void addPoint() {
        int at = last(selected) ? selected : selected + 1;
        double[] a = points.get(at - 1), b = points.get(at);
        points.add(at, new double[]{(a[0] + b[0]) / 2, (a[1] + b[1]) / 2});
        select(at);
        view.fit();
    }

    private void deletePoint() {
        if (selected == 0 || last(selected) || points.size() <= 3) return;
        points.remove(selected);
        select(Math.min(selected, points.size() - 2));
        view.fit();
    }

    private void select(int index) {
        selected = index;
        refresh();
    }

    /** Shows the selected point, replacing anything typed that was not a number. */
    private void refresh() {
        binding = true;
        typo = false;
        double[] p = points.get(selected);
        back.setError(null);
        height.setError(null);
        back.setText(ComponentFields.format(p[0]));
        height.setText(ComponentFields.format(p[1]));
        back.setEnabled(selected != 0);
        height.setEnabled(selected != 0 && !last(selected));
        which.setText(String.format(Locale.ROOT, tr("Point %d of %d", "점 %d / %d"), selected + 1, points.size())
                + (selected == 0 ? "  ·  " + tr("fixed", "고정") : last(selected) ? "  ·  " + tr("moves along the body", "동체를 따라 이동") : ""));
        binding = false;
        state();
    }

    private void state() {
        String problem = FinShape.problem(points.toArray(new double[0][]));
        note.setText(message(problem));
        note.setVisibility(problem == null ? View.GONE : View.VISIBLE);
        delete.setEnabled(selected != 0 && !last(selected) && points.size() > 3);
        apply.setEnabled(problem == null && !typo && changed());
        view.invalidate();
    }

    static String message(String problem) {
        return problem == null ? "" : switch (problem) {
            case "cross" -> tr("The lines must not cross or touch each other.", "선이 서로 교차하거나 닿으면 안 됩니다.");
            case "order" -> tr("The last point must be behind the first one.", "마지막 점은 첫 번째 점보다 뒤에 있어야 합니다.");
            default -> tr("The points are too close together or too far apart.", "점 사이가 너무 가깝거나 너무 멉니다.");
        };
    }

    /** The fin in mm, front to the left, with its points as handles. */
    final class Outline extends View {
        private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float d = getResources().getDisplayMetrics().density;
        private float scale, originX, originY, grabX, grabY;
        private boolean dragging;

        Outline(Context context) {
            super(context);
            setContentDescription(tr("Fin shape", "날개 모양"));
        }

        float px(double x) { return (float) (originX + x * scale); }

        float py(double y) { return (float) (originY - y * scale); }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) { fit(); }

        /** Fits the whole outline; not while dragging, or the point would run away from the finger. */
        void fit() {
            if (dragging || getWidth() == 0 || getHeight() == 0) return;
            double left = 0, right = 1, low = 0, high = 1;
            for (double[] p : points) {
                left = Math.min(left, p[0]);
                right = Math.max(right, p[0]);
                low = Math.min(low, p[1]);
                high = Math.max(high, p[1]);
            }
            float side = 44 * d, top = 36 * d, bottom = 56 * d;
            scale = (float) Math.min(Math.max(1, getWidth() - 2 * side) / (right - left), Math.max(1, getHeight() - top - bottom) / (high - low));
            originX = (float) (getWidth() / 2f - (left + right) / 2 * scale);
            originY = (float) (top + (getHeight() - top - bottom) / 2f + (low + high) / 2 * scale);
            invalidate();
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            float x = event.getX(), y = event.getY();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    int nearest = -1;
                    double best = 36 * d;
                    for (int i = 0; i < points.size(); i++) {
                        double distance = Math.hypot(px(points.get(i)[0]) - x, py(points.get(i)[1]) - y);
                        if (distance < best) {
                            best = distance;
                            nearest = i;
                        }
                    }
                    if (nearest < 0) return true;
                    back.clearFocus();
                    height.clearFocus();
                    select(nearest);
                    dragging = nearest != 0;
                    grabX = px(points.get(nearest)[0]) - x;
                    grabY = py(points.get(nearest)[1]) - y;
                }
                case MotionEvent.ACTION_MOVE -> {
                    if (!dragging || Math.hypot(px(points.get(selected)[0]) - x - grabX, py(points.get(selected)[1]) - y - grabY) < d) return true;
                    double[] p = points.get(selected);
                    float inX = Math.max(8 * d, Math.min(getWidth() - 8 * d, x + grabX));
                    float inY = Math.max(8 * d, Math.min(getHeight() - 8 * d, y + grabY));
                    p[0] = snap((inX - originX) / scale);
                    if (last(selected)) p[0] = Math.max(1, p[0]);
                    else p[1] = Math.max(lowest, snap((originY - inY) / scale));
                    refresh();
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragging = false;
                    fit();
                    if (event.getActionMasked() == MotionEvent.ACTION_UP) performClick();
                }
                default -> { }
            }
            return true;
        }

        private double snap(double value) { return Math.round(value / SNAP) * SNAP; }

        @Override public boolean performClick() { return super.performClick(); }

        @Override protected void onDraw(Canvas canvas) {
            if (!(scale > 0)) return;
            float w = getWidth(), h = getHeight();
            canvas.drawColor(Ui.SHEET);
            pen.setStyle(Paint.Style.FILL);
            pen.setTextSize(Ui.sp(getContext(), 11));
            if (flat) {
                pen.setColor(Ui.TONE);
                canvas.drawRect(0, originY, w, h, pen);
            }
            double step = Ui.step(w / scale, w / (56 * d));
            pen.setStrokeWidth(d);
            pen.setTextAlign(Paint.Align.CENTER);
            for (double x = Math.ceil(-originX / scale / step) * step; px(x) < w; x += step) {
                pen.setColor(Ui.LINE);
                canvas.drawLine(px(x), 0, px(x), h, pen);
                pen.setColor(Ui.DIM);
                if (px(x) > 20 * d && px(x) < w - 20 * d) canvas.drawText(Ui.tick(x, step), px(x), h - 6 * d, pen);
            }
            pen.setTextAlign(Paint.Align.LEFT);
            for (double y = Math.ceil((originY - h) / scale / step) * step; py(y) > 0; y += step) {
                pen.setColor(Math.abs(y) < step / 1000 ? Ui.DIM : Ui.LINE);
                canvas.drawLine(0, py(y), w, py(y), pen);
                pen.setColor(Ui.DIM);
                if (py(y) > 16 * d && py(y) < h - 24 * d) canvas.drawText(Ui.tick(y, step), 4 * d, py(y) - 3 * d, pen);
            }
            pen.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText("mm", w - 6 * d, 14 * d, pen);
            if (flat) {
                pen.setTextAlign(Paint.Align.CENTER);
                pen.setColor(Ui.ON_TONE);
                canvas.drawText(tr("Body tube", "동체"), w / 2, Math.min(h - 22 * d, originY + 30 * d), pen);
            }

            boolean wrong = FinShape.problem(points.toArray(new double[0][])) != null;
            var path = new Path();
            for (int i = 0; i < points.size(); i++) {
                double[] p = points.get(i);
                if (i == 0) path.moveTo(px(p[0]), py(p[1])); else path.lineTo(px(p[0]), py(p[1]));
            }
            path.close();
            pen.setColor(Ui.alpha(wrong ? Ui.ERROR : Ui.PRIMARY, 0x30));
            canvas.drawPath(path, pen);
            pen.setStyle(Paint.Style.STROKE);
            pen.setStrokeWidth(2.5f * d);
            pen.setStrokeJoin(Paint.Join.ROUND);
            pen.setColor(wrong ? Ui.ERROR : Ui.PRIMARY);
            canvas.drawPath(path, pen);
            pen.setStyle(Paint.Style.FILL);
            for (int i = 0; i < points.size(); i++) {
                float x = px(points.get(i)[0]), y = py(points.get(i)[1]);
                float size = (i == selected ? 11 : 8) * d;
                pen.setColor(Ui.SHEET);
                canvas.drawCircle(x, y, size + 2 * d, pen);
                pen.setColor(i == selected ? Ui.ORANGE : i == 0 ? Ui.OFF : Ui.PRIMARY);
                canvas.drawCircle(x, y, size, pen);
            }
        }
    }
}
