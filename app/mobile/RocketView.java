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

import rocketry.figure.RocketFigureData;
import rocketry.geom.PathSink;
import rocketry.geom.Rectangle2D;
import rocketry.geom.Shape;

/**
 * Draws the desktop OpenRocket design figure (side or back view) from {@link RocketFigureData}:
 * component outlines in desktop draw order and colours, motor silhouettes, the CG/CP markers in
 * side view, and the desktop's rulers (mm; the side view counts from the nose tip). Model y points
 * up, as in the desktop figure. The rocket is fitted to the view; pinch to zoom, drag to move.
 */
final class RocketView extends View {
    private static final float MAX_ZOOM = 10;
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private final ScaleGestureDetector pinch;
    private RocketFigureData data;
    private RocketFigureData.View view = RocketFigureData.View.SIDE;
    private String selectedId;
    private Projection projection;
    private java.util.function.Consumer<String> onPick;
    private boolean upright, sheet = true, marks = true, gesture, focus, showCp = true;
    private float downX, downY, lastX, lastY, zoom = 1, panX, panY;
    /** Sheet area inside the rulers, and the "fit" button shown while zoomed in. */
    private final RectF area = new RectF(), fit = new RectF();

    RocketView(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        pen.setStrokeJoin(Paint.Join.BEVEL);
        pen.setStrokeCap(Paint.Cap.BUTT);
        setClipToOutline(true);
        setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(12));
            }
        });
        pinch = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector detector) {
                float next = Math.max(1, Math.min(MAX_ZOOM, zoom * detector.getScaleFactor())), factor = next / zoom;
                float fx = detector.getFocusX() - area.centerX(), fy = detector.getFocusY() - area.centerY();
                panX = fx - (fx - panX) * factor;
                panY = fy - (fy - panY) * factor;
                zoom = next;
                clampPan();
                invalidate();
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false);
    }

    /** Called with the tapped component id, or null for empty space. */
    void setOnPick(java.util.function.Consumer<String> onPick) { this.onPick = onPick; }

    void setSelectedId(String id) {
        selectedId = id;
        invalidate();
    }

    /** Without the sheet only the rocket is drawn, on a transparent background (tests). */
    void setSheet(boolean sheet) { this.sheet = sheet; }

    /** The side view with the nose at the top, for a tall screen. */
    void setUpright(boolean upright) { this.upright = upright; }

    /** Small drawings leave out the CG and CP, which would cover the rocket. */
    void setMarks(boolean marks) { this.marks = marks; }

    /** Fits the selected part, with its surroundings, instead of the whole rocket. */
    void setFocus(boolean focus) { this.focus = focus; }

    /** The CP says nothing about a rocket without fins. */
    void setShowCp(boolean show) {
        showCp = show;
        invalidate();
    }

    float zoom() { return zoom; }

    /** View pixel of a model point (tests); null before the first draw. */
    float[] toPixels(double x, double y) {
        return projection == null ? null : new float[]{projection.x(x, y), projection.y(x, y)};
    }

    private void clampPan() {
        float x = area.width() * (zoom - 1) / 2, y = area.height() * (zoom - 1) / 2;
        panX = Math.max(-x, Math.min(x, panX));
        panY = Math.max(-y, Math.min(y, panY));
    }

    private void resetZoom() {
        zoom = 1;
        panX = panY = 0;
        invalidate();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (data == null || onPick == null) return super.onTouchEvent(event);
        pinch.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                downX = lastX = event.getX();
                downY = lastY = event.getY();
                gesture = false;
                // Zoomed in, a drag moves the figure; otherwise it scrolls the page around it.
                if (zoom > 1) getParent().requestDisallowInterceptTouchEvent(true);
            }
            case MotionEvent.ACTION_POINTER_DOWN -> {
                gesture = true;
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            case MotionEvent.ACTION_MOVE -> {
                if (Math.hypot(event.getX() - downX, event.getY() - downY) >= dp(12)) gesture = true;
                if (gesture && event.getPointerCount() == 1 && zoom > 1) {
                    panX += event.getX() - lastX;
                    panY += event.getY() - lastY;
                    clampPan();
                    invalidate();
                }
                lastX = event.getX();
                lastY = event.getY();
            }
            case MotionEvent.ACTION_POINTER_UP -> {
                // Continue from the finger that stays down, without a jump.
                int stays = event.getActionIndex() == 0 ? 1 : 0;
                lastX = event.getX(stays);
                lastY = event.getY(stays);
            }
            case MotionEvent.ACTION_UP -> {
                if (!gesture) {
                    performClick();
                    if (zoom > 1 && fit.contains(event.getX(), event.getY())) resetZoom();
                    else onPick.accept(pick(event.getX(), event.getY()));
                }
            }
            default -> { }
        }
        return true;
    }

    @Override public boolean performClick() { return super.performClick(); }

    /** Exact hit first (desktop rule), then a ring of 10 dp for thin parts such as fins and lugs. */
    private String pick(float px, float py) {
        if (projection == null) return null;
        String id = data.componentAt(view, projection.modelX(px, py), projection.modelY(px, py));
        for (int i = 0; id == null && i < 8; i++) {
            double a = Math.PI * i / 4;
            float x = px + dp(10) * (float) Math.cos(a), y = py + dp(10) * (float) Math.sin(a);
            id = data.componentAt(view, projection.modelX(x, y), projection.modelY(x, y));
        }
        return id;
    }

    void setData(RocketFigureData data) {
        this.data = data;
        setContentDescription(describe());
        invalidate();
    }

    RocketFigureData data() { return data; }

    void setView(RocketFigureData.View view) {
        this.view = view;
        setContentDescription(describe());
        resetZoom();
    }

    RocketFigureData.View view() { return view; }

    private String describe() {
        if (data == null) return "";
        var s = data.summary;
        return (view == RocketFigureData.View.SIDE ? Lang.tr("Side", "측면도") : Lang.tr("Back", "후면도"))
                + String.format(java.util.Locale.ROOT, ", CG %.1f mm, CP %.1f mm", s.cgX() * 1000, s.cpX() * 1000);
    }

    private float dp(float n) { return n * density; }

    @Override protected void onDraw(Canvas canvas) {
        if (data == null) return;
        var picture = data.picture(view);
        Rectangle2D box = fitted(picture);
        if (!(box.getWidth() > 0) || !(box.getHeight() > 0)) return;
        boolean side = view == RocketFigureData.View.SIDE;
        area.set(sheet ? dp(30) : 0, sheet ? dp(20) : 0, getWidth(), getHeight());
        float width = area.width() - dp(24), height = area.height() - dp(24);
        if (width <= 0 || height <= 0) return;
        clampPan();
        boolean up = upright && side;
        double scale = Math.min(width / (up ? box.getHeight() : box.getWidth()), height / (up ? box.getWidth() : box.getHeight())) * zoom;
        // Centre the subject; y flips so the model's +y is up (or to the right, with the nose at the top).
        double middleX = (box.getMinX() + box.getWidth() / 2) * scale, middleY = (box.getMinY() + box.getHeight() / 2) * scale;
        double originX = area.centerX() + panX - (up ? middleY : middleX);
        double originY = area.centerY() + panY + (up ? -middleX : middleY);
        var project = new Projection(originX, originY, scale, up);
        projection = project;

        double major = Ui.step(dp(52) / scale * 1000, 1); // mm between numbered ticks, at least 52 dp apart
        if (sheet) {
            pen.setStyle(Paint.Style.FILL);
            pen.setColor(Ui.SHEET);
            canvas.drawRect(0, 0, getWidth(), getHeight(), pen);
            grid(canvas, project, major);
        }
        canvas.save();
        canvas.clipRect(area);
        for (var outline : picture.outlines()) {
            if (outline.hitOnly()) continue;
            // Desktop: selected components are drawn with a 2 px line instead of 1 px.
            boolean chosen = outline.componentId().equals(selectedId);
            int color = outline.defaultColor() ? Ui.ink(outline.ink()) : visible(outline.argb());
            var path = project.path(outline.shape());
            boolean outside = outline.ink() == RocketFigureData.Ink.BODY || outline.ink() == RocketFigureData.Ink.FIN
                    || outline.ink() == RocketFigureData.Ink.TUBE_FIN;
            if (chosen || outside) {
                // Not on the desktop: a light tint gives the rocket body and shows the selection.
                pen.setStyle(Paint.Style.FILL);
                pen.setColor(chosen ? Ui.alpha(Ui.ORANGE, 0x48) : Ui.alpha(color, 0x10));
                canvas.drawPath(path, pen);
            }
            pen.setStyle(Paint.Style.STROKE);
            pen.setStrokeWidth(dp(chosen ? 2.6f : 1.2f));
            pen.setColor(chosen ? Ui.ORANGE : color);
            float[] dashes = outline.dashes();
            if (dashes != null && dashes.length >= 2) {
                float[] scaled = new float[dashes.length];
                for (int i = 0; i < dashes.length; i++) scaled[i] = dashes[i] * density;
                pen.setPathEffect(new DashPathEffect(scaled, 0));
            }
            canvas.drawPath(path, pen);
            pen.setPathEffect(null);
        }
        pen.setStrokeWidth(dp(1.2f));

        // Motors: translucent fill and border (desktop: black 100/200 alpha on white).
        for (Shape motor : picture.motors()) {
            Path path = project.path(motor);
            pen.setStyle(Paint.Style.FILL);
            pen.setColor(Ui.dark ? 0x46000000 : 0x64000000);
            canvas.drawPath(path, pen);
            pen.setStyle(Paint.Style.STROKE);
            pen.setColor(Ui.dark ? 0xc8ffffff : 0xc8000000);
            canvas.drawPath(path, pen);
        }
        if (side && marks) {
            var s = data.summary;
            drawCaret(canvas, project, s.cgX(), s.cgY(), true);
            if (showCp) drawCaret(canvas, project, s.cpX(), s.cpY(), false);
        }
        canvas.restore();
        if (sheet) rulers(canvas, project, major);
        if (zoom > 1) drawFit(canvas);
    }

    /** What is drawn, so uneven fins do not leave half the sheet empty (the desktop fits a symmetric box). */
    private Rectangle2D fitted(RocketFigureData.Picture picture) {
        var all = extent(picture, null);
        var part = focus && selectedId != null ? extent(picture, selectedId) : null;
        if (part == null) return all == null ? picture.bounds() : all;
        double width = Math.max(1.1 * part.getWidth(), 0.2 * all.getWidth());
        double height = Math.max(1.1 * part.getHeight(), 0.25 * all.getHeight());
        return new Rectangle2D.Double(part.getMinX() + (part.getWidth() - width) / 2,
                part.getMinY() + (part.getHeight() - height) / 2, width, height);
    }

    /** Bounds of what is drawn of one component, or of everything; null when there is nothing. */
    private static Rectangle2D extent(RocketFigureData.Picture picture, String id) {
        double x0 = Double.POSITIVE_INFINITY, y0 = x0, x1 = Double.NEGATIVE_INFINITY, y1 = x1;
        for (var outline : picture.outlines()) {
            if (outline.hitOnly() || id != null && !outline.componentId().equals(id)) continue;
            var b = outline.shape().getBounds2D();
            if (b.getWidth() == 0 && b.getHeight() == 0) continue; // e.g. a fin without a tab: empty, at the origin
            x0 = Math.min(x0, b.getMinX());
            y0 = Math.min(y0, b.getMinY());
            x1 = Math.max(x1, b.getMaxX());
            y1 = Math.max(y1, b.getMaxY());
        }
        return x1 > x0 && y1 > y0 ? new Rectangle2D.Double(x0, y0, x1 - x0, y1 - y0) : null;
    }

    private void grid(Canvas canvas, Projection project, double major) {
        pen.setStrokeWidth(Math.max(1, dp(0.5f)));
        pen.setColor(Ui.alpha(Ui.LINE, Ui.dark ? 0x90 : 0xa0));
        for (double mm = first(project.across(area.left), major); project.column(mm / 1000) <= area.right; mm += major) {
            canvas.drawLine(project.column(mm / 1000), area.top, project.column(mm / 1000), area.bottom, pen);
        }
        double end = Math.max(project.down(area.top), project.down(area.bottom)) * 1000;
        for (double mm = first(Math.min(project.down(area.top), project.down(area.bottom)), major); mm <= end; mm += major) {
            canvas.drawLine(area.left, project.line(mm / 1000), area.right, project.line(mm / 1000), pen);
        }
    }

    private static double first(double meters, double step) { return Math.ceil(meters * 1000 / step) * step; }

    /** Desktop ScaleScrollPane rulers: numbered major ticks with shorter ones between them. */
    private void rulers(Canvas canvas, Projection project, double major) {
        pen.setStyle(Paint.Style.FILL);
        pen.setColor(Ui.FIELD);
        canvas.drawRect(0, 0, getWidth(), area.top, pen);
        canvas.drawRect(0, 0, area.left, getHeight(), pen);
        pen.setStrokeWidth(Math.max(1, dp(0.8f)));
        pen.setTextSize(dp(9.5f)); // fixed, like the drawing: the ruler strips do not grow with the font size
        double minor = major / 5;
        pen.setColor(Ui.DIM);
        pen.setTextAlign(Paint.Align.LEFT);
        canvas.save();
        canvas.clipRect(area.left, 0, getWidth(), area.top);
        long start = Math.round(first(project.across(area.left), major) / minor) - 5;
        for (long i = start; project.column(i * minor / 1000) <= area.right; i++) {
            float x = project.column(i * minor / 1000);
            boolean big = Math.floorMod(i, 5) == 0;
            canvas.drawLine(x, area.top - dp(big ? 9 : 4), x, area.top, pen);
            if (big && x >= area.left) {
                String text = Ui.tick(i * minor, major);
                float wide = pen.measureText(text);
                canvas.drawText(text, x + dp(3) + wide < getWidth() - dp(4) ? x + dp(3) : x - dp(3) - wide, dp(10), pen);
            }
        }
        canvas.restore();
        canvas.save();
        canvas.clipRect(0, area.top, area.left, getHeight());
        double low = Math.min(project.down(area.top), project.down(area.bottom)), high = Math.max(project.down(area.top), project.down(area.bottom));
        start = Math.round(first(low, major) / minor) - 5;
        for (long i = start; i * minor / 1000 <= high; i++) {
            float y = project.line(i * minor / 1000);
            boolean big = Math.floorMod(i, 5) == 0;
            canvas.drawLine(area.left - dp(big ? 9 : 4), y, area.left, y, pen);
            if (big && y <= area.bottom && y > area.top + dp(12)) canvas.drawText(Ui.tick(i * minor, major), dp(3), y - dp(2), pen);
        }
        canvas.restore();
        pen.setColor(Ui.FIELD);
        canvas.drawRect(0, 0, area.left, area.top, pen);
        pen.setColor(Ui.DIM);
        canvas.drawText("mm", dp(6), dp(13), pen);
    }

    private void drawFit(Canvas canvas) {
        fit.set(area.right - dp(56), area.bottom - dp(48), area.right, area.bottom); // 48 dp target
        var chip = new RectF(fit.left + dp(4), fit.top + dp(10), fit.right - dp(8), fit.bottom - dp(8));
        pen.setStyle(Paint.Style.FILL);
        pen.setColor(Ui.TONE);
        canvas.drawRoundRect(chip, dp(10), dp(10), pen);
        pen.setColor(Ui.ON_TONE);
        pen.setTextSize(dp(12));
        pen.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(Lang.tr("Fit", "맞춤"), chip.centerX(), chip.centerY() + dp(4), pen);
        pen.setTextAlign(Paint.Align.LEFT);
    }

    /** Keeps custom component colours readable on the sheet. */
    private static int visible(int argb) {
        int r = (argb >> 16) & 0xff, g = (argb >> 8) & 0xff, b = argb & 0xff;
        double light = 0.299 * r + 0.587 * g + 0.114 * b;
        int toward = Ui.dark ? 255 : 0;
        if (Ui.dark ? light < 110 : light > 190) {
            r = (r + toward) / 2;
            g = (g + toward) / 2;
            b = (b + toward) / 2;
        }
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    /** CG: blue/white quartered disc; CP: red ring with a dot (desktop CGCaret/CPCaret). */
    private void drawCaret(Canvas canvas, Projection project, double x, double y, boolean cg) {
        if (!Double.isFinite(x) || !Double.isFinite(y)) return;
        float cx = project.x(x, y), cy = project.y(x, y), r = dp(7);
        var oval = new RectF(cx - r, cy - r, cx + r, cy + r);
        pen.setStyle(Paint.Style.FILL);
        if (cg) {
            for (int q = 0; q < 4; q++) {
                pen.setColor(q % 2 == 0 ? Ui.CG : 0xffffffff);
                canvas.drawArc(oval, q * 90, 90, true, pen);
            }
            pen.setStyle(Paint.Style.STROKE);
            pen.setStrokeWidth(dp(1.2f));
            pen.setColor(Ui.CG);
            canvas.drawOval(oval, pen);
        } else {
            pen.setColor(0xffffffff);
            canvas.drawOval(oval, pen);
            pen.setStyle(Paint.Style.STROKE);
            pen.setStrokeWidth(dp(1.5f));
            pen.setColor(Ui.CP);
            canvas.drawCircle(cx, cy, r - dp(0.75f), pen);
            pen.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx, cy, dp(4), pen);
        }
        // CG label above, CP label below, on the sheet colour so they stay readable over the rocket.
        String label = cg ? "CG" : "CP";
        pen.setStyle(Paint.Style.FILL);
        pen.setTextSize(dp(12));
        pen.setTextAlign(Paint.Align.CENTER);
        float base = cg ? cy - r - dp(6) : cy + r + dp(15), half = pen.measureText(label) / 2 + dp(3);
        if (project.up()) { // beside the marker, where the two labels cannot meet
            base = cy + dp(4);
            cx += cg ? -(r + half + dp(4)) : r + half + dp(4);
        }
        pen.setColor(Ui.alpha(Ui.SHEET, 0xd0));
        canvas.drawRoundRect(cx - half, base - dp(11), cx + half, base + dp(3), dp(4), dp(4), pen);
        pen.setColor(cg ? Ui.CG : Ui.CP);
        canvas.drawText(label, cx, base, pen);
        pen.setTextAlign(Paint.Align.LEFT);
    }

    /** Model metres to view pixels, emitting android.graphics.Path. */
    private record Projection(double ox, double oy, double scale, boolean up) {
        float x(double mx, double my) { return column(up ? my : mx); }

        float y(double mx, double my) { return line(up ? mx : my); }

        double modelX(float px, float py) { return up ? down(py) : across(px); }

        double modelY(float px, float py) { return up ? across(px) : down(py); }

        /** Pixel column of a value on the horizontal model axis, and back. */
        float column(double value) { return (float) (ox + value * scale); }

        double across(float px) { return (px - ox) / scale; }

        /** Pixel row of a value on the vertical model axis (counted down from the nose when upright), and back. */
        float line(double value) { return (float) (up ? oy + value * scale : oy - value * scale); }

        double down(float py) { return up ? (py - oy) / scale : (oy - py) / scale; }

        Path path(Shape shape) {
            var path = new Path();
            shape.emit(new PathSink() {
                @Override public void moveTo(double px, double py) { path.moveTo(x(px, py), y(px, py)); }

                @Override public void lineTo(double px, double py) { path.lineTo(x(px, py), y(px, py)); }

                @Override public void cubicTo(double x1, double y1, double x2, double y2, double x3, double y3) {
                    path.cubicTo(x(x1, y1), y(x1, y1), x(x2, y2), y(x2, y2), x(x3, y3), y(x3, y3));
                }

                @Override public void close() { path.close(); }
            });
            return path;
        }
    }
}
