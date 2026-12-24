// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.offline;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

import rocketry.figure.RocketFigureData;

import java.util.List;
import java.util.Locale;

/**
 * Colours and building blocks of the screens. The brand colours come from the Rocketry logo in the
 * desktop fork; drawing colours are the desktop's UITheme LIGHT and DARK_CONTRAST values.
 */
final class Ui {
    static final int FILLED = 0, TONAL = 1, PLAIN = 2;
    static boolean dark;
    static int PAGE, SURFACE, FIELD, INK, DIM, LINE, PRIMARY, ON_PRIMARY, TONE, ON_TONE, ORANGE, WARN, WARN_BACK, GOOD, ERROR, OFF;
    /** Design figure: sheet, CG, CP (desktop UITheme). */
    static int SHEET, CG, CP;

    private Ui() {}

    static void init(Context context) {
        dark = (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        PAGE = dark ? 0xff17191f : 0xfff2f4fa;
        SURFACE = dark ? 0xff22242b : 0xffffffff;
        FIELD = dark ? 0xff2b2e37 : 0xfff5f6fb;
        INK = dark ? 0xffe9ebf3 : 0xff1a1e2e;
        DIM = dark ? 0xffa5abb8 : 0xff5a6278;
        LINE = dark ? 0xff3d414d : 0xffd9deeb;
        PRIMARY = dark ? 0xff9daeff : 0xff364592;
        ON_PRIMARY = dark ? 0xff151e52 : 0xffffffff;
        TONE = dark ? 0xff333b66 : 0xffe3e7fa;
        ON_TONE = dark ? 0xffd5dcff : 0xff2b387c;
        ORANGE = dark ? 0xfff5a04a : 0xffe68114;
        WARN = dark ? 0xffffc77a : 0xff854600;
        WARN_BACK = dark ? 0xff43331c : 0xfffff0da;
        GOOD = dark ? 0xff7ad6a4 : 0xff1e7b4f;
        ERROR = dark ? 0xffff9a9a : 0xffb3261e;
        OFF = dark ? 0xff686e7c : 0xffa3a9b8;
        SHEET = dark ? 0xff2b2d33 : 0xffffffff;
        CG = dark ? 0xff5585fd : 0xff0000ff;
        CP = dark ? 0xffff486a : 0xffff0000;
    }

    /** Default outline colour of a component class (desktop UITheme.getDefault…Color). */
    static int ink(RocketFigureData.Ink ink) {
        return switch (ink) {
            case BODY -> dark ? 0xff96afff : 0xff0000f0;
            case TUBE_FIN, FIN -> dark ? 0xff96b8ff : 0xff0000c8;
            case LUG -> dark ? 0xff8e99ee : 0xff0000b4;
            case INTERNAL -> dark ? 0xffb58097 : 0xffaa0064;
            case MASS -> dark ? 0xffd2d2d2 : 0xff000000;
            case RECOVERY -> dark ? 0xffdc5a5a : 0xffff0000;
            case POD -> dark ? 0xffbebeeb : 0xffa0a0d7;
            case BOOSTER -> dark ? 0xffd2b4c3 : 0xffc6a3b8;
            case OTHER -> INK;
        };
    }

    static int dp(Context context, float n) {
        return Math.round(n * context.getResources().getDisplayMetrics().density);
    }

    static int alpha(int color, int alpha) { return (color & 0xffffff) | (alpha << 24); }

    // ---- Drawables

    static GradientDrawable rounded(Context context, int color, float radius) {
        var shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(context, radius));
        return shape;
    }

    static Drawable ripple(Context context, Drawable content, float radius) {
        return new RippleDrawable(ColorStateList.valueOf(alpha(PRIMARY, 0x33)), content, rounded(context, 0xffffffff, radius));
    }

    /** A symbol ({@code ic_…}) or component icon ({@code part_…}) from res/drawable, untinted (black). */
    static Drawable icon(Context context, String name) {
        int id = context.getResources().getIdentifier(name, "drawable", context.getPackageName());
        if (id == 0) throw new IllegalArgumentException("No icon " + name);
        return context.getDrawable(id).mutate();
    }

    static Drawable icon(Context context, String name, int color, int width, int height) {
        var icon = icon(context, name);
        icon.setTint(color);
        icon.setBounds(0, 0, dp(context, width), dp(context, height));
        return icon;
    }

    private static Drawable fieldBox(Context context) {
        var focused = rounded(context, SURFACE, 12);
        focused.setStroke(dp(context, 2), PRIMARY);
        var normal = rounded(context, FIELD, 12);
        normal.setStroke(dp(context, 1), LINE);
        var states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[0], normal);
        return states;
    }

    private static ColorStateList enabled(int on) {
        return new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}}, new int[]{OFF, on});
    }

    // ---- Layout

    static LinearLayout column(Context context) {
        var box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        return box;
    }

    /** A horizontal row whose children share the width, 8 dp apart. */
    static LinearLayout row(LinearLayout parent) {
        var box = new LinearLayout(parent.getContext());
        var gap = new GradientDrawable();
        gap.setSize(dp(parent.getContext(), 8), 0);
        box.setDividerDrawable(gap);
        box.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        box.setBaselineAligned(false); // Korean and Latin labels have different baselines
        parent.addView(box, new LinearLayout.LayoutParams(-1, -2));
        return box;
    }

    static LinearLayout card(LinearLayout parent) {
        var context = parent.getContext();
        var box = column(context);
        int p = dp(context, 16);
        box.setPadding(p, dp(context, 14), p, p);
        box.setBackground(rounded(context, SURFACE, 20));
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(context, 12);
        parent.addView(box, params);
        return box;
    }

    static TextView text(LinearLayout parent, String value, int size, int color) {
        var view = new TextView(parent.getContext());
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setPadding(0, dp(parent.getContext(), 2), 0, dp(parent.getContext(), 2));
        parent.addView(view, new LinearLayout.LayoutParams(-1, -2));
        return view;
    }

    static void bold(TextView view) { view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); }

    /** Card heading, with an optional icon. */
    static TextView section(LinearLayout parent, String value, String icon) {
        var view = text(parent, value, 16, INK);
        bold(view);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setPadding(0, 0, 0, dp(parent.getContext(), 8));
        view.setAccessibilityHeading(true);
        if (icon != null) setIcon(view, icon);
        return view;
    }

    static void setIcon(TextView view, String icon) {
        boolean part = icon.startsWith("part_");
        view.setCompoundDrawablesRelative(icon(view.getContext(), icon, PRIMARY, part ? 35 : 22, part ? 28 : 22), null, null, null);
        view.setCompoundDrawablePadding(dp(view.getContext(), 10));
    }

    /** Amber note with a warning sign. */
    static TextView note(LinearLayout parent) {
        var context = parent.getContext();
        var view = text(parent, "", 14, WARN);
        int p = dp(context, 12);
        view.setPadding(p, p, p, p);
        view.setBackground(rounded(context, WARN_BACK, 14));
        view.setCompoundDrawablesRelative(icon(context, "ic_warning", WARN, 22, 22), null, null, null);
        view.setCompoundDrawablePadding(dp(context, 10));
        var params = (LinearLayout.LayoutParams) view.getLayoutParams();
        params.topMargin = dp(context, 4);
        params.bottomMargin = dp(context, 12);
        view.setVisibility(View.GONE);
        return view;
    }

    // ---- Buttons

    static Button button(LinearLayout parent, String label, String icon, int style, Runnable action) {
        var context = parent.getContext();
        var view = plainButton(context, label, action);
        view.setTextSize(style == FILLED ? 16 : 15);
        int content = style == FILLED ? ON_PRIMARY : style == TONAL ? ON_TONE : PRIMARY;
        view.setTextColor(enabled(content));
        view.setMinHeight(dp(context, style == FILLED ? 52 : 48));
        var shape = rounded(context, 0, 16);
        if (style != PLAIN) {
            shape.setColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                    new int[]{LINE, style == FILLED ? PRIMARY : TONE}));
        }
        view.setBackground(ripple(context, shape, 16));
        int side = dp(context, 14);
        view.setPadding(side, 0, side, 0);
        if (icon != null) {
            // Icon and label are centred together: text alignment alone would leave the icon at the edge.
            var span = new android.text.SpannableString("  " + label);
            var drawable = icon(context, icon, content, 20, 20);
            span.setSpan(new android.text.style.ImageSpan(drawable, android.text.style.DynamicDrawableSpan.ALIGN_CENTER),
                    0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            view.setText(span);
            view.setContentDescription(label);
        }
        boolean horizontal = parent.getOrientation() == LinearLayout.HORIZONTAL;
        parent.addView(view, horizontal ? new LinearLayout.LayoutParams(0, -2, 1) : new LinearLayout.LayoutParams(-1, -2));
        return view;
    }

    private static Button plainButton(Context context, String label, Runnable action) {
        var view = new Button(context);
        view.setText(label);
        view.setAllCaps(false);
        view.setStateListAnimator(null);
        view.setMinWidth(0);
        view.setMinimumWidth(0);
        view.setOnClickListener(v -> action.run());
        bold(view);
        return view;
    }

    /** Toolbar or tab button: icon over a short label. Tabs show their selected state. */
    static Button tool(LinearLayout parent, String label, String icon, boolean tab, int width, Runnable action) {
        var context = parent.getContext();
        var view = plainButton(context, label, action);
        view.setTextSize(11);
        view.setMaxLines(1);
        view.setMinHeight(dp(context, 52));
        view.setMinimumHeight(dp(context, 52));
        var colors = new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {android.R.attr.state_selected}, {}},
                new int[]{OFF, ON_TONE, tab ? DIM : PRIMARY});
        view.setTextColor(colors);
        var drawable = icon(context, icon);
        drawable.setTintList(colors);
        drawable.setBounds(0, 0, dp(context, 22), dp(context, 22));
        view.setCompoundDrawablesRelative(null, drawable, null, null);
        view.setCompoundDrawablePadding(dp(context, 2));
        view.setPadding(0, dp(context, 6), 0, dp(context, 4));
        var states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_selected}, rounded(context, TONE, 16));
        states.addState(new int[0], rounded(context, 0, 16));
        view.setBackground(ripple(context, states, 16));
        parent.addView(view, width == 0 ? new LinearLayout.LayoutParams(0, -2, 1)
                : new LinearLayout.LayoutParams(dp(context, width), -2));
        return view;
    }

    /** One choice of a segmented control; its parent comes from {@link #segments}. */
    static Button segment(LinearLayout parent, String label, Runnable action) {
        var context = parent.getContext();
        var view = plainButton(context, label, action);
        view.setTextSize(13);
        view.setTextColor(new ColorStateList(new int[][]{{android.R.attr.state_selected}, {}}, new int[]{ON_TONE, DIM}));
        view.setMinHeight(dp(context, 40));
        view.setMinimumHeight(dp(context, 40));
        view.setPadding(dp(context, 16), 0, dp(context, 16), 0);
        var states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_selected}, rounded(context, TONE, 12));
        states.addState(new int[0], rounded(context, 0, 12));
        view.setBackground(ripple(context, states, 12));
        parent.addView(view, new LinearLayout.LayoutParams(-2, -2));
        return view;
    }

    static LinearLayout segments(LinearLayout parent) {
        var box = new LinearLayout(parent.getContext());
        box.setBackground(rounded(parent.getContext(), FIELD, 12));
        parent.addView(box, new LinearLayout.LayoutParams(-2, -2));
        return box;
    }

    static Switch toggle(LinearLayout parent, String label) {
        var view = new Switch(parent.getContext());
        view.setText(label);
        view.setTextSize(15);
        view.setTextColor(enabled(INK));
        view.setMinHeight(dp(parent.getContext(), 48));
        parent.addView(view, new LinearLayout.LayoutParams(-1, -2));
        return view;
    }

    // ---- Fields

    private static LinearLayout labelled(LinearLayout parent, String label) {
        var context = parent.getContext();
        var box = column(context);
        boolean horizontal = parent.getOrientation() == LinearLayout.HORIZONTAL;
        var params = horizontal ? new LinearLayout.LayoutParams(0, -2, 1) : new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(context, 10);
        params.gravity = Gravity.BOTTOM; // boxes line up even when a neighbour's label wraps
        parent.addView(box, params);
        var view = text(box, label, 13, DIM);
        view.setPadding(dp(context, 2), 0, 0, dp(context, 4));
        return box;
    }

    /** A labelled input in an outlined box, with its unit at the end. */
    static EditText input(LinearLayout parent, String label, String unit) {
        var context = parent.getContext();
        var column = labelled(parent, label);
        var box = new LinearLayout(context);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBackground(fieldBox(context));
        box.setAddStatesFromChildren(true); // the box shows the input's focus
        box.setPadding(dp(context, 12), 0, dp(context, 10), 0);
        column.addView(box, new LinearLayout.LayoutParams(-1, -2));
        var view = new EditText(context);
        view.setBackground(null);
        view.setPadding(0, 0, 0, 0);
        view.setTextSize(16);
        view.setTextColor(enabled(INK));
        view.setSingleLine();
        view.setMinHeight(dp(context, 48)); // after setSingleLine, which resets it
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        view.setContentDescription(unit.isEmpty() ? label : label + " (" + unit + ")");
        box.addView(view, new LinearLayout.LayoutParams(0, -2, 1));
        if (!unit.isEmpty()) {
            var suffix = new TextView(context);
            suffix.setText(unit);
            suffix.setTextSize(13);
            suffix.setTextColor(DIM);
            suffix.setPadding(dp(context, 4), 0, 0, 0);
            suffix.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            suffix.setOnClickListener(v -> view.requestFocus());
            box.addView(suffix);
        }
        return view;
    }

    static void decimal(EditText view) {
        view.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
    }

    /** A labelled drop-down in the same box as {@link #input}. */
    static Spinner spinner(LinearLayout parent, String label) {
        var context = parent.getContext();
        var column = label == null ? parent : labelled(parent, label);
        var view = new Spinner(context);
        if (label != null) view.setContentDescription(label);
        var background = new LayerDrawable(new Drawable[]{fieldBox(context), icon(context, "ic_chevron", DIM, 22, 22)});
        background.setLayerGravity(1, Gravity.END | Gravity.CENTER_VERTICAL);
        background.setLayerSize(1, dp(context, 22), dp(context, 22));
        background.setLayerInsetEnd(1, dp(context, 8));
        view.setBackground(background);
        view.setPadding(dp(context, 12), 0, dp(context, 36), 0);
        view.setMinimumHeight(dp(context, 48));
        var popup = rounded(context, SURFACE, 14);
        popup.setStroke(dp(context, 1), LINE);
        view.setPopupBackgroundDrawable(popup);
        column.addView(view, new LinearLayout.LayoutParams(-1, dp(context, 50)));
        return view;
    }

    static ArrayAdapter<String> choices(Context context, List<String> items) {
        var adapter = new ArrayAdapter<>(context, android.R.layout.simple_spinner_item, items) {
            @Override public View getView(int position, View old, ViewGroup parent) {
                return style(super.getView(position, old, parent), 0);
            }
            @Override public View getDropDownView(int position, View old, ViewGroup parent) {
                return style(super.getDropDownView(position, old, parent), dp(context, 16));
            }
            private View style(View view, int side) {
                var text = (TextView) view;
                text.setTextColor(enabled(INK));
                text.setTextSize(16);
                text.setPadding(side, 0, side, 0);
                return view;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return adapter;
    }

    /** Disabling reaches the fields inside cards and rows. */
    static void enable(View view, boolean on) {
        view.setEnabled(on);
        if (view instanceof ViewGroup group && !(view instanceof Spinner)) {
            for (int i = 0; i < group.getChildCount(); i++) enable(group.getChildAt(i), on);
        }
    }

    // ---- Values

    /** A small tile: caption, value and (when there is one) the previous value. */
    static final class Metric {
        final TextView value, before;

        Metric(LinearLayout parent, String caption, int size) {
            var context = parent.getContext();
            var box = column(context);
            int p = dp(context, 12);
            box.setPadding(p, dp(context, 8), p, dp(context, 8));
            box.setBackground(rounded(context, FIELD, 14));
            boolean horizontal = parent.getOrientation() == LinearLayout.HORIZONTAL;
            var params = horizontal ? new LinearLayout.LayoutParams(0, -1, 1) : new LinearLayout.LayoutParams(-1, -2);
            params.bottomMargin = dp(context, 8);
            parent.addView(box, params);
            text(box, caption, 13, DIM);
            value = text(box, "", size, INK);
            bold(value);
            before = text(box, "", 12, DIM);
            before.setVisibility(View.GONE);
        }

        private Metric(TextView value, TextView before) {
            this.value = value;
            this.before = before;
            before.setVisibility(View.GONE);
        }

        /** The main result: a large number in the middle. */
        static Metric hero(LinearLayout parent, String caption) {
            var label = text(parent, caption, 14, DIM);
            var value = text(parent, "", 40, INK);
            bold(value);
            var before = text(parent, "", 13, DIM);
            for (var view : List.of(label, value, before)) {
                view.setGravity(Gravity.CENTER);
                view.setPadding(0, 0, 0, 0);
            }
            return new Metric(value, before);
        }

        /** A line of a list: caption on the left, values on the right. */
        static Metric line(LinearLayout parent, String caption) {
            var context = parent.getContext();
            var box = new LinearLayout(context);
            box.setGravity(Gravity.CENTER_VERTICAL);
            box.setPadding(0, dp(context, 7), 0, dp(context, 7));
            parent.addView(box, new LinearLayout.LayoutParams(-1, -2));
            text(box, caption, 14, DIM).setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            var right = column(context);
            box.addView(right, new LinearLayout.LayoutParams(-2, -2));
            var value = text(right, "", 15, INK);
            bold(value);
            var before = text(right, "", 12, DIM);
            for (var view : List.of(value, before)) {
                view.setGravity(Gravity.END);
                view.setPadding(0, 0, 0, 0);
            }
            return new Metric(value, before);
        }

        void set(String text, String earlier) {
            value.setText(text);
            before.setText(earlier == null ? "" : earlier);
            before.setVisibility(earlier == null ? View.GONE : View.VISIBLE);
        }
    }

    /** Label on the left, value on the right (returned, so it can be updated). */
    static TextView pair(LinearLayout parent, String label, String value) {
        var context = parent.getContext();
        var box = new LinearLayout(context);
        box.setPadding(0, dp(context, 8), 0, dp(context, 8));
        parent.addView(box, new LinearLayout.LayoutParams(-1, -2));
        var left = text(box, label, 14, DIM);
        left.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        var right = text(box, value, 14, INK);
        right.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        bold(right);
        return right;
    }

    static ImageView image(LinearLayout parent, Drawable drawable, int width, int height) {
        var view = new ImageView(parent.getContext());
        view.setImageDrawable(drawable);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        parent.addView(view, new LinearLayout.LayoutParams(dp(parent.getContext(), width), dp(parent.getContext(), height)));
        return view;
    }

    // ---- Rows, chips and sheets

    /** A tappable row: icon, title over a line of text, then an optional value and a symbol at the end. */
    static LinearLayout item(LinearLayout parent, String icon, String title, String more, String value, String end, Runnable action) {
        var context = parent.getContext();
        var view = new LinearLayout(context);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setMinimumHeight(dp(context, 56));
        view.setPadding(dp(context, 8), dp(context, 5), dp(context, 6), dp(context, 5));
        view.setBackground(ripple(context, rounded(context, 0, 12), 12));
        boolean part = icon.startsWith("part_");
        var image = image(view, icon(context, icon, PRIMARY, part ? 40 : 24, part ? 32 : 24), 42, part ? 32 : 24);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        var names = column(context);
        names.setPadding(dp(context, 12), 0, dp(context, 8), 0);
        var name = text(names, title, 16, INK);
        name.setPadding(0, 0, 0, 0);
        bold(name);
        if (!more.isEmpty()) text(names, more, 13, DIM).setPadding(0, 0, 0, 0);
        view.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        if (!value.isEmpty()) {
            var right = text(view, value, 13, DIM);
            right.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
            right.setPadding(0, 0, dp(context, 4), 0);
        }
        if (end != null) image(view, icon(context, end, DIM, 20, 20), 20, 20);
        view.setContentDescription(title + (more.isEmpty() ? "" : ", " + more) + (value.isEmpty() ? "" : ", " + value));
        view.setOnClickListener(v -> action.run());
        parent.addView(view, new LinearLayout.LayoutParams(-1, -2));
        return view;
    }

    private static Drawable chipBack(Context context, int state) {
        var on = rounded(context, TONE, 18);
        var off = rounded(context, 0, 18);
        off.setStroke(dp(context, 1), LINE);
        var states = new StateListDrawable();
        states.addState(new int[]{state}, on);
        states.addState(new int[0], off);
        return ripple(context, states, 18);
    }

    private static void chipStyle(Button view, int state) {
        var context = view.getContext();
        view.setTextSize(14);
        view.setSingleLine();
        view.setTextColor(new ColorStateList(new int[][]{{state}, {}}, new int[]{ON_TONE, DIM}));
        view.setMinHeight(dp(context, 40));
        view.setMinimumHeight(dp(context, 40));
        view.setPadding(dp(context, 14), 0, dp(context, 14), 0);
        view.setBackground(chipBack(context, state));
        var params = new LinearLayout.LayoutParams(-2, dp(context, 40));
        params.setMarginEnd(dp(context, 6));
        view.setLayoutParams(params);
    }

    /** One of several choices; the caller marks the chosen one with {@code setSelected}. */
    static Button chip(LinearLayout parent, String label, Runnable action) {
        var view = plainButton(parent.getContext(), label, action);
        chipStyle(view, android.R.attr.state_selected);
        parent.addView(view);
        return view;
    }

    /** A choice that is on or off by itself. */
    static android.widget.CheckBox checkChip(LinearLayout parent, String label, boolean checked) {
        var view = new android.widget.CheckBox(parent.getContext());
        view.setText(label);
        view.setButtonDrawable(null);
        view.setGravity(Gravity.CENTER);
        bold(view);
        chipStyle(view, android.R.attr.state_checked);
        view.setChecked(checked);
        parent.addView(view);
        return view;
    }

    /** A line of chips that scrolls sideways when it is too long. */
    static LinearLayout chips(LinearLayout parent) {
        var context = parent.getContext();
        var scroll = new android.widget.HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        var box = new LinearLayout(context);
        box.setPadding(0, dp(context, 4), 0, dp(context, 4));
        scroll.addView(box);
        parent.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        return box;
    }

    /** A panel at the lower edge of the screen; tapping above it closes it. */
    static Dialog sheet(android.app.Activity activity, View content) {
        var dialog = new Dialog(activity);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        var scroll = new android.widget.ScrollView(activity);
        scroll.addView(content);
        dialog.setContentView(scroll);
        dialog.setCanceledOnTouchOutside(true);
        var window = dialog.getWindow();
        var shape = new GradientDrawable();
        shape.setColor(SURFACE);
        float r = dp(activity, 22);
        shape.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        window.setBackgroundDrawable(shape);
        window.setGravity(Gravity.BOTTOM);
        window.setLayout(-1, -2);
        window.setWindowAnimations(android.R.style.Animation_InputMethod);
        dialog.show();
        return dialog;
    }

    // ---- Settings in one line each: label on the left, control on the right

    interface Step {
        /** One press (-1 or 1); {@code more} while the button stays down. False when it was not applied. */
        boolean by(int direction, boolean more);
    }

    private static LinearLayout setting(LinearLayout parent, String label) {
        var context = parent.getContext();
        var box = new LinearLayout(context);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setMinimumHeight(dp(context, 52));
        parent.addView(box, new LinearLayout.LayoutParams(-1, -2));
        var view = text(box, label, 15, INK);
        view.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_FULL);
        view.setPadding(0, 0, dp(context, 8), 0);
        view.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        return box;
    }

    private static EditText field(LinearLayout box, String label, String unit) {
        var context = box.getContext();
        var view = new EditText(context);
        view.setBackground(null);
        view.setPadding(dp(context, 2), 0, dp(context, 2), 0);
        view.setTextSize(16);
        view.setTextColor(enabled(INK));
        view.setSingleLine();
        view.setMinHeight(dp(context, 44)); // after setSingleLine, which resets it
        view.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        view.setSelectAllOnFocus(true);
        view.setContentDescription(unit.isEmpty() ? label : label + " (" + unit + ")");
        box.setBackground(fieldBox(context));
        box.setAddStatesFromChildren(true); // the box shows the input's focus
        return view;
    }

    /** A number between a minus and a plus button; holding a button down repeats it. */
    static EditText stepper(LinearLayout parent, String label, String unit, Step step) {
        var context = parent.getContext();
        var line = setting(parent, label);
        var box = new LinearLayout(context);
        box.setGravity(Gravity.CENTER_VERTICAL);
        var view = field(box, label, unit);
        view.setGravity(Gravity.CENTER);
        stepButton(box, "ic_remove", label + " −", -1, step);
        var middle = column(context);
        middle.setGravity(Gravity.CENTER);
        middle.setAddStatesFromChildren(true);
        middle.addView(view, new LinearLayout.LayoutParams(-1, dp(context, unit.isEmpty() ? 44 : 30)));
        if (!unit.isEmpty()) {
            view.setMinHeight(0);
            view.setMinimumHeight(0);
            var suffix = text(middle, unit, 11, DIM);
            suffix.setGravity(Gravity.CENTER);
            suffix.setPadding(0, 0, 0, dp(context, 3));
            suffix.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            suffix.setOnClickListener(v -> view.requestFocus());
        }
        box.addView(middle, new LinearLayout.LayoutParams(dp(context, 76), -2));
        stepButton(box, "ic_add", label + " +", 1, step);
        line.addView(box, new LinearLayout.LayoutParams(-2, dp(context, 48)));
        return view;
    }

    private static void stepButton(LinearLayout box, String icon, String description, int direction, Step step) {
        var view = iconButton(box, icon, description, () -> step.by(direction, false));
        view.setTooltipText(null); // it would take the long press
        view.setLayoutParams(new LinearLayout.LayoutParams(dp(box.getContext(), 44), -1));
        view.setOnLongClickListener(v -> {
            new Runnable() {
                boolean started;
                @Override public void run() {
                    if (!view.isPressed() || !view.isAttachedToWindow()) return;
                    started |= step.by(direction, started);
                    view.postDelayed(this, 90);
                }
            }.run();
            return true;
        });
    }

    /** A text setting. */
    static EditText entry(LinearLayout parent, String label) {
        var context = parent.getContext();
        var line = setting(parent, label);
        var box = new LinearLayout(context);
        var view = field(box, label, "");
        box.setPadding(dp(context, 10), 0, dp(context, 10), 0);
        box.addView(view, new LinearLayout.LayoutParams(-1, -2));
        line.addView(box, new LinearLayout.LayoutParams(dp(context, 190), -2));
        return view;
    }

    static Spinner choice(LinearLayout parent, String label) {
        var view = spinner(setting(parent, label), null);
        view.setContentDescription(label);
        view.setLayoutParams(new LinearLayout.LayoutParams(dp(parent.getContext(), 190), dp(parent.getContext(), 46)));
        return view;
    }

    /** A dialog that fills the screen; its content comes from {@link #screen}. */
    static Dialog fullScreen(android.app.Activity activity) {
        return new Dialog(activity, activity.getApplicationInfo().theme);
    }

    /** Title bar with a back arrow; returns the column below it. */
    static LinearLayout screen(Dialog dialog, String title, Runnable back) {
        var context = dialog.getContext();
        var root = column(context);
        root.setBackgroundColor(PAGE);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            var area = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                    | android.view.WindowInsets.Type.displayCutout() | android.view.WindowInsets.Type.ime());
            view.setPadding(area.left, area.top, area.right, area.bottom);
            return insets;
        });
        var bar = new LinearLayout(context);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(context, 4), dp(context, 4), dp(context, 16), dp(context, 4));
        root.addView(bar);
        iconButton(bar, "ic_back", Lang.tr("Back to the previous screen", "이전 화면으로"), back);
        var text = text(bar, title, 20, INK);
        text.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        text.setPadding(dp(context, 4), 0, 0, 0);
        text.setAccessibilityHeading(true);
        bold(text);
        dialog.setContentView(root, new ViewGroup.LayoutParams(-1, -1));
        return root;
    }

    /** A 48 dp button with only an icon. */
    static android.widget.ImageButton iconButton(LinearLayout parent, String icon, String description, Runnable action) {
        var context = parent.getContext();
        var view = new android.widget.ImageButton(context);
        var drawable = icon(context, icon);
        drawable.setTintList(enabled(PRIMARY));
        view.setImageDrawable(drawable);
        view.setBackground(ripple(context, rounded(context, 0, 24), 24));
        view.setContentDescription(description);
        view.setTooltipText(description);
        view.setOnClickListener(v -> action.run());
        parent.addView(view, new LinearLayout.LayoutParams(dp(context, 48), dp(context, 48)));
        return view;
    }

    static android.widget.CheckBox check(LinearLayout parent, String label, boolean checked) {
        var view = new android.widget.CheckBox(parent.getContext());
        view.setText(label);
        view.setTextSize(15);
        view.setTextColor(enabled(INK));
        view.setChecked(checked);
        view.setMinHeight(dp(parent.getContext(), 48));
        boolean horizontal = parent.getOrientation() == LinearLayout.HORIZONTAL;
        parent.addView(view, horizontal ? new LinearLayout.LayoutParams(0, -2, 1) : new LinearLayout.LayoutParams(-1, -2));
        return view;
    }

    /** Shows a dialog on a rounded surface in the app's colours. */
    static void show(Dialog dialog) {
        dialog.show();
        var context = dialog.getContext();
        dialog.getWindow().setBackgroundDrawable(new InsetDrawable(rounded(context, SURFACE, 24), dp(context, 16)));
    }

    /** Stability margin on a 0–3 caliber scale; below 1 caliber is the app's warning zone. */
    static final class StabilityBar extends View {
        private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private double calibers = Double.NaN;

        StabilityBar(Context context) {
            super(context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); // the value is in the text above
        }

        void set(double calibers) {
            this.calibers = calibers;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float d = getResources().getDisplayMetrics().density;
            float left = 8 * d, right = getWidth() - 8 * d, y = 12 * d, h = 8 * d, gap = 2 * d;
            float unit = (right - left) / 3;
            for (int i = 0; i < 3; i++) {
                pen.setColor(i == 0 ? alpha(ORANGE, 0x66) : alpha(PRIMARY, i == 1 ? 0x80 : 0x40));
                canvas.drawRoundRect(left + i * unit + (i == 0 ? 0 : gap / 2), y - h / 2,
                        left + (i + 1) * unit - (i == 2 ? 0 : gap / 2), y + h / 2, h / 2, h / 2, pen);
            }
            pen.setColor(DIM);
            pen.setTextSize(Ui.sp(getContext(), 11));
            pen.setTextAlign(Paint.Align.CENTER);
            for (int i = 0; i <= 3; i++) {
                canvas.drawText(i == 3 ? "3+" : String.format(Locale.ROOT, "%d", i), left + i * unit, y + 22 * d, pen);
            }
            if (!Double.isFinite(calibers)) return;
            float x = left + unit * (float) Math.max(0, Math.min(3, calibers));
            pen.setColor(SURFACE);
            canvas.drawCircle(x, y, 9 * d, pen);
            pen.setColor(calibers < 1 ? ORANGE : PRIMARY);
            canvas.drawCircle(x, y, 7 * d, pen);
        }
    }

    static float sp(Context context, float size) {
        return android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, size,
                context.getResources().getDisplayMetrics());
    }

    /** Axis step of 1, 2 or 5 times a power of ten giving at most {@code count} steps over {@code span}. */
    static double step(double span, double count) {
        double raw = span / Math.max(1, count), power = Math.pow(10, Math.floor(Math.log10(raw))), n = raw / power;
        return (n <= 1 ? 1 : n <= 2 ? 2 : n <= 5 ? 5 : 10) * power;
    }

    static String tick(double value, double step) {
        int decimals = (int) Math.max(0, Math.min(6, -Math.floor(Math.log10(step) + 1e-9)));
        String text = String.format(Locale.ROOT, "%." + decimals + "f", value);
        return Double.parseDouble(text) == 0 ? "0" : text;
    }
}
