// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.offline;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

/**
 * Variables over time. Variables with the same unit share a panel, other units get their own panel
 * below, on the same time axis, so there are never two scales in one panel. Each variable always
 * has the same colour. Below the time axis, the flight's events are named with their times.
 * Pinch to zoom the time axis (each value axis follows what is visible), drag to move, tap to read every value at that time.
 */
final class PlotView extends View {
    private static final double MAX_ZOOM = 60;

    /** {@code before}: the previous run's values (empty when there is none). */
    record Line(String name, String unit, double[] values, double[] before, int color) {}

    /** Plot colours: every pair tested for colour-blind readers (light), or with the dashes below (dark). */
    private static final int[] LIGHT = {0xff5598e7, 0xffeda100, 0xffc2378f, 0xff008300, 0xff6250d6, 0xffe87ba4};
    private static final int[] DARK = {0xff3987e5, 0xffc98500, 0xffe66767, 0xff199e70, 0xff6c5ce0, 0xffd03b3b};
    /** Used when lines share a panel, so colour is not the only difference. */
    private static final float[][] DASHES = {null, null, null, {10, 4}, {3, 3}, {10, 3, 3, 3}};

    private static final class Panel {
        final List<Line> lines = new ArrayList<>();
        float top, bottom, title;
        double low, high, step;
    }

    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    private final ScaleGestureDetector pinch;
    private double[] t = new double[0], tBefore = new double[0];
    private List<Line> lines = List.of();
    private final List<Panel> panels = new ArrayList<>();
    private List<OfflineFlight.Event> events = List.of();
    private double tMax, from, to, cursor = Double.NaN;
    private float left, right, downX, downY, lastX;
    private boolean gesture;
    /** An event's name and time below the axis, as last drawn. */
    record Mark(OfflineFlight.Event event, String text, RectF area) {}
    private final List<Mark> marks = new ArrayList<>();
    private static final int MAX_ROWS = 5;
    private final RectF reset = new RectF();

    PlotView(Context context) {
        super(context);
        d = context.getResources().getDisplayMetrics().density;
        pinch = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector detector) {
                if (tMax <= 0 || right <= left) return false;
                double span = Math.max(tMax / MAX_ZOOM, Math.min(tMax, (to - from) / detector.getScaleFactor()));
                double part = Math.max(0, Math.min(1, (detector.getFocusX() - left) / (right - left)));
                window(from + (to - from) * part - span * part, span);
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false);
    }

    /** A comfortable height (dp) for these variables. */
    static int height(List<Line> lines) {
        long units = lines.stream().map(Line::unit).distinct().count();
        return units <= 1 ? 275 : (int) (80 + 165 * units);
    }

    void set(double[] t, double[] tBefore, List<Line> lines, List<OfflineFlight.Event> events) {
        boolean sameTime = this.t == t;
        this.t = t;
        this.tBefore = tBefore;
        this.lines = List.copyOf(lines);
        this.events = events.stream().sorted(java.util.Comparator.comparingDouble(OfflineFlight.Event::time)).toList();
        tMax = 0;
        for (double x : t) if (Double.isFinite(x)) tMax = Math.max(tMax, x);
        for (double x : tBefore) if (Double.isFinite(x)) tMax = Math.max(tMax, x);
        if (!sameTime) { // another choice of variables keeps the zoom
            from = 0;
            to = tMax;
            cursor = Double.NaN;
        }
        arrange();
        var text = new StringBuilder();
        for (var line : this.lines) {
            if (text.length() > 0) text.append(", ");
            text.append(line.name()).append(" max ").append(number(max(line.name()))).append(' ').append(line.unit());
        }
        setContentDescription(text);
        invalidate();
    }

    List<Line> lines() { return lines; }

    int panels() { return panels.size(); }

    List<Mark> marks() { return List.copyOf(marks); }

    private void arrange() {
        panels.clear();
        var byUnit = new LinkedHashMap<String, Panel>();
        for (var line : lines) byUnit.computeIfAbsent(line.unit(), unit -> new Panel()).lines.add(line);
        panels.addAll(byUnit.values());
    }

    /** Largest value of the current run, NaN when the variable is not shown. */
    double max(String name) {
        double max = Double.NaN;
        for (var line : lines) {
            if (line.name().equals(name)) for (double v : line.values()) if (Double.isFinite(v) && !(v <= max)) max = v;
        }
        return max;
    }

    /** 1 when the whole flight is visible. */
    double zoom() { return to > from ? tMax / (to - from) : 1; }

    void showAll() { window(0, tMax); }

    private void window(double start, double span) {
        from = Math.max(0, Math.min(tMax - span, start));
        to = from + span;
        invalidate();
    }

    private boolean zoomed() { return zoom() > 1.001; }

    private float x(double time) { return (float) (left + (right - left) * (time - from) / (to - from)); }

    private static float y(Panel p, double value) {
        return (float) (p.bottom - (p.bottom - p.top) * (value - p.low) / (p.high - p.low));
    }

    private static String number(double value) { return ComponentFields.format(Math.round(value * 100) / 100.0); }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (t.length < 2 || right <= left) return false;
        pinch.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                downX = lastX = event.getX();
                downY = event.getY();
                gesture = false;
            }
            case MotionEvent.ACTION_POINTER_DOWN -> {
                gesture = true;
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            case MotionEvent.ACTION_MOVE -> {
                // Sideways drags belong to the plot; vertical drags keep scrolling the page.
                if (!gesture && Math.abs(event.getX() - downX) > Math.max(8 * d, Math.abs(event.getY() - downY))) {
                    gesture = true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                if (gesture && event.getPointerCount() == 1) {
                    if (zoomed()) window(from - (event.getX() - lastX) / (right - left) * (to - from), to - from);
                    else read(event.getX());
                }
                lastX = event.getX();
            }
            case MotionEvent.ACTION_POINTER_UP -> lastX = event.getX(event.getActionIndex() == 0 ? 1 : 0);
            case MotionEvent.ACTION_UP -> {
                if (!gesture) {
                    performClick();
                    if (zoomed() && reset.contains(event.getX(), event.getY())) showAll();
                    else read(event.getX());
                }
            }
            default -> { }
        }
        return true;
    }

    @Override public boolean performClick() { return super.performClick(); }

    private void read(float px) {
        cursor = from + Math.max(0, Math.min(1, (px - left) / (right - left))) * (to - from);
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (t.length < 2 || panels.isEmpty() || !(to > from)) return;
        pen.setStyle(Paint.Style.FILL);
        pen.setPathEffect(null);
        pen.setTextSize(Ui.sp(getContext(), 11));
        float row = pen.getTextSize() + 4 * d;
        // One row per event is always enough, and zooming does not change the plot's height.
        float eventRows = Math.min(MAX_ROWS, events.size()) * row;
        float gap = 10 * d, axis = row + 4 * d, titles = 0;
        // The titles may need more than one line; the value axis is at most this wide.
        for (var panel : panels) titles += panel.title = titles(null, panel, 48 * d, 0, row) * row + 6 * d;
        float each = (getHeight() - eventRows - axis - titles - (panels.size() - 1) * gap) / panels.size();
        if (each < 20 * d) return;
        float y = 0, wide = 0;
        for (var panel : panels) {
            panel.top = y + panel.title;
            panel.bottom = panel.top + each;
            y = panel.bottom + gap;
            scale(panel, each);
            for (double v = panel.low; v <= panel.high + panel.step / 2; v += panel.step) {
                wide = Math.max(wide, pen.measureText(Ui.tick(v, panel.step)));
            }
        }
        left = wide + 8 * d;
        right = getWidth() - 10 * d;
        if (right <= left) return;

        double tStep = Ui.step(to - from, Math.min(7, (right - left) / (50 * d)));
        float bottom = panels.get(panels.size() - 1).bottom;
        for (double time = Math.ceil(from / tStep - 1e-6) * tStep; time <= to + tStep * 1e-6; time += tStep) {
            pen.setColor(Ui.alpha(Ui.LINE, 0xa0));
            pen.setStrokeWidth(d);
            for (var panel : panels) canvas.drawLine(x(time), panel.top, x(time), panel.bottom, pen);
        }
        drawEvents(canvas, row, bottom); // behind the titles, curves and numbers
        for (double time = Math.ceil(from / tStep - 1e-6) * tStep; time <= to + tStep * 1e-6; time += tStep) {
            boolean last = time + tStep > to + tStep * 1e-6;
            String text = Ui.tick(time, tStep) + (last ? " s" : "");
            float half = pen.measureText(text) / 2, center = Math.min(x(time), getWidth() - half);
            pen.setColor(Ui.SURFACE);
            canvas.drawRect(center - half - d, bottom + 4 * d, center + half + d, bottom + row + 2 * d, pen);
            pen.setColor(Ui.DIM);
            pen.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(text, center, bottom + row, pen);
        }
        for (var panel : panels) drawPanel(canvas, panel, row);
        if (Double.isFinite(cursor) && cursor >= from && cursor <= to) drawCursor(canvas, bottom, row);
        if (zoomed()) drawReset(canvas);
    }

    /** The value axis covers what is visible of this and the previous run. */
    private void scale(Panel panel, float height) {
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
        for (var line : panel.lines) {
            for (int run = 0; run < 2; run++) {
                double[] time = run == 0 ? t : tBefore, values = run == 0 ? line.values() : line.before();
                int n = Math.min(time.length, values.length);
                for (int i = 0; i < n; i++) {
                    // One sample beyond each edge, so lines that cross the window count too.
                    if (time[Math.min(n - 1, i + 1)] < from || time[Math.max(0, i - 1)] > to || !Double.isFinite(values[i])) continue;
                    min = Math.min(min, values[i]);
                    max = Math.max(max, values[i]);
                }
            }
        }
        if (!(max >= min)) { min = 0; max = 1; }
        if (min > 0 && min < 0.5 * max) min = 0;
        if (max < 0 && max > 0.5 * min) max = 0;
        if (max - min < 1e-9) { min -= 1; max += 1; }
        panel.step = Ui.step(max - min, Math.max(2, Math.min(5, height / (34 * d))));
        panel.low = Math.floor(min / panel.step + 1e-6) * panel.step;
        panel.high = Math.ceil(max / panel.step - 1e-6) * panel.step;
        if (!(panel.high > panel.low)) panel.high = panel.low + panel.step;
    }

    /**
     * Each variable's line sample and name with its unit, and its value at the cursor. Returns the number of rows; without a canvas it only counts them.
     */
    private int titles(Canvas canvas, Panel panel, float start, float base, float row) {
        boolean reading = Double.isFinite(cursor) && cursor >= from && cursor <= to;
        int index = reading ? nearest(cursor) : 0, rows = 1;
        float at = start;
        for (var line : panel.lines) {
            boolean valued = reading && index < line.values().length && Double.isFinite(line.values()[index]);
            String unit = line.unit().isEmpty() ? "" : " " + line.unit(), rest = line.unit().isEmpty() ? "" : " (" + line.unit() + ")";
            String text = line.name() + (valued ? "  " + number(line.values()[index]) + unit : rest);
            // Room for the longer of the two texts, so that reading values does not move the plot.
            float width = 21 * d + Math.max(pen.measureText(text), pen.measureText(line.name() + rest));
            if (at > start && at + width > getWidth() - 4 * d) {
                at = start;
                rows++;
            }
            if (canvas != null) {
                float y = base + (rows - 1) * row;
                pen.setStyle(Paint.Style.FILL);
                pen.setPathEffect(null);
                pen.setColor(Ui.SURFACE); // event lines stop behind the title
                canvas.drawRect(at - 2 * d, y - pen.getTextSize() - d, at + width + 4 * d, y + 4 * d, pen);
                style(panel, line, color(line));
                canvas.drawLine(at, y - 4 * d, at + 16 * d, y - 4 * d, pen);
                pen.setPathEffect(null);
                pen.setStyle(Paint.Style.FILL);
                pen.setColor(Ui.INK);
                pen.setTextAlign(Paint.Align.LEFT);
                canvas.drawText(text, at + 21 * d, y, pen);
            }
            at += width + 12 * d;
        }
        return rows;
    }

    private void drawPanel(Canvas canvas, Panel panel, float row) {
        pen.setStyle(Paint.Style.FILL);
        pen.setStrokeWidth(d);
        for (double v = panel.low; v <= panel.high + panel.step / 2; v += panel.step) {
            pen.setColor(Math.abs(v) < panel.step / 1000 ? Ui.DIM : Ui.LINE);
            canvas.drawLine(left, y(panel, v), right, y(panel, v), pen);
            pen.setColor(Ui.DIM);
            pen.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(Ui.tick(v, panel.step), left - 5 * d, y(panel, v) + 4 * d, pen);
        }
        titles(canvas, panel, Math.min(left, 48 * d), panel.top - panel.title + row - d, row);
        canvas.save();
        canvas.clipRect(left, panel.top - 2 * d, right + 1, panel.bottom + 2 * d);
        for (var line : panel.lines) {
            if (line.before().length > 1) {
                style(panel, line, Ui.OFF);
                canvas.drawPath(path(panel, tBefore, line.before()), pen);
            }
        }
        for (var line : panel.lines) {
            style(panel, line, color(line));
            canvas.drawPath(path(panel, t, line.values()), pen);
        }
        canvas.restore();
        pen.setPathEffect(null);
    }

    private static int color(Line line) { return (Ui.dark ? DARK : LIGHT)[line.color()]; }

    private void style(Panel panel, Line line, int color) {
        float[] dashes = panel.lines.size() < 2 || DASHES[line.color()] == null ? null : DASHES[line.color()].clone();
        for (int i = 0; dashes != null && i < dashes.length; i++) dashes[i] *= d;
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeJoin(Paint.Join.ROUND);
        pen.setStrokeWidth(2 * d);
        pen.setColor(color);
        pen.setPathEffect(dashes == null ? null : new DashPathEffect(dashes, 0));
    }

    private Path path(Panel panel, double[] time, double[] values) {
        var path = new Path();
        boolean start = true;
        int n = Math.min(time.length, values.length);
        for (int i = 0; i < n; i++) {
            boolean outside = time[Math.min(n - 1, i + 1)] < from || time[Math.max(0, i - 1)] > to;
            if (outside || !Double.isFinite(values[i])) { start = true; continue; }
            float at = y(panel, values[i]);
            if (start) path.moveTo(x(time[i]), at); else path.lineTo(x(time[i]), at);
            start = false;
        }
        return path;
    }

    /**
     * Dashed event lines, the ejection stronger than the others, run through every panel down to
     * the event's name and time below the time axis. Labels are placed from the last event to the
     * first, each in the first free row, so a line never has to pass through a later event's label.
     */
    private void drawEvents(Canvas canvas, float row, float bottom) {
        marks.clear();
        float first = bottom + row + 6 * d;
        for (int i = events.size() - 1; i >= 0; i--) {
            var event = events.get(i);
            if (event.time() < from || event.time() > to) continue;
            String text = event.label() + String.format(Locale.ROOT, " %.2f s", event.time());
            float x = x(event.time());
            pen.setFakeBoldText(event.ejection());
            float width = pen.measureText(text);
            float start = x + 4 * d + width <= getWidth() ? x + 4 * d : Math.max(0, x - 4 * d - width);
            RectF area = null;
            for (int line = 0; line < MAX_ROWS && area == null; line++) {
                var free = new RectF(start, first + line * row, start + width, first + (line + 1) * row - d);
                var around = new RectF(free.left - 8 * d, free.top, free.right + 8 * d, free.bottom);
                if (marks.stream().noneMatch(mark -> RectF.intersects(mark.area(), around))) area = free;
            }
            pen.setStyle(Paint.Style.STROKE);
            pen.setStrokeWidth(event.ejection() ? 2 * d : d);
            pen.setColor(event.ejection() ? Ui.INK : Ui.alpha(Ui.DIM, 0xa0));
            pen.setPathEffect(new DashPathEffect(event.ejection() ? new float[]{6 * d, 4 * d} : new float[]{2 * d, 3 * d}, 0));
            canvas.drawLine(x, panels.get(0).top, x, area == null ? bottom : area.bottom, pen);
            if (area != null) marks.add(new Mark(event, text, area));
        }
        pen.setPathEffect(null);
        pen.setStyle(Paint.Style.FILL);
        pen.setTextAlign(Paint.Align.LEFT);
        for (var mark : marks) {
            pen.setFakeBoldText(mark.event().ejection());
            pen.setColor(Ui.SURFACE);
            canvas.drawRect(mark.area(), pen);
            pen.setColor(mark.event().ejection() ? Ui.INK : Ui.DIM);
            canvas.drawText(mark.text(), mark.area().left, mark.area().bottom - 3 * d, pen);
        }
        pen.setFakeBoldText(false);
    }
    private void drawCursor(Canvas canvas, float bottom, float row) {
        int i = nearest(cursor);
        float x = x(t[i]);
        pen.setStyle(Paint.Style.FILL);
        pen.setStrokeWidth(d);
        pen.setColor(Ui.INK);
        canvas.drawLine(x, panels.get(0).top, x, bottom, pen);
        for (var panel : panels) {
            for (var line : panel.lines) {
                double[] values = line.values();
                if (i >= values.length || !Double.isFinite(values[i])) continue;
                float y = y(panel, values[i]);
                pen.setColor(Ui.SURFACE);
                canvas.drawCircle(x, y, 5.5f * d, pen);
                pen.setColor(color(line));
                canvas.drawCircle(x, y, 4 * d, pen);
            }
        }
        String text = String.format(Locale.ROOT, "%.2f s", t[i]);
        float half = pen.measureText(text) / 2 + 6 * d;
        float center = Math.max(left + half, Math.min(x, right - half));
        pen.setColor(Ui.INK);
        canvas.drawRoundRect(center - half, bottom + 2 * d, center + half, bottom + row + 4 * d, 6 * d, 6 * d, pen);
        pen.setColor(Ui.SURFACE);
        pen.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(text, center, bottom + row - 1 * d, pen);
    }

    private void drawReset(Canvas canvas) {
        String text = Lang.tr("Show all", "전체 보기");
        float top = panels.get(0).top, width = pen.measureText(text) + 20 * d;
        reset.set(right - width - 12 * d, top - 6 * d, right + 10 * d, top + 46 * d); // 48 dp target
        pen.setStyle(Paint.Style.FILL);
        pen.setColor(Ui.TONE);
        canvas.drawRoundRect(right - width - 4 * d, top + 6 * d, right - 4 * d, top + 34 * d, 10 * d, 10 * d, pen);
        pen.setColor(Ui.ON_TONE);
        pen.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(text, right - 4 * d - width / 2, top + 24 * d, pen);
    }

    private int nearest(double time) {
        int best = 0;
        for (int i = 1; i < t.length; i++) if (Math.abs(t[i] - time) < Math.abs(t[best] - time)) best = i;
        return best;
    }
}
