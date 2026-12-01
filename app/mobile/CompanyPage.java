// SPDX-License-Identifier: GPL-3.0-or-later
package rocketry.offline;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The ROCKETRY tab: company vision, links and contact. Everything opens in another app (browser,
 * dialer, mail), so the app needs no permission, and nothing about the design is passed on.
 */
final class CompanyPage {
    // Checked against the public website on 2026-12-01. Change contact details and links only here.
    static final String SITE = "https://rocketryindustry.com/";
    static final String PRODUCTS = SITE + "product/list.html?cate_no=24";
    static final String PROGRAMS = SITE + "board/product/list.html?board_no=8";
    static final String ABOUT = SITE + "_sub/sub1.html";
    static final String INQUIRY = SITE + "_sub/education.html";
    static final String KAKAO = "https://pf.kakao.com/_xoxkvfG/chat";
    static final String INSTAGRAM = "https://www.instagram.com/rocketry_korea/";
    static final String YOUTUBE = "https://www.youtube.com/@rocketry_korea";
    static final String BLOG = "https://blog.naver.com/rocketry_korea";
    /** Shown in the app and checked by Build-Release.ps1 -Final. Both pages must be public before the app is distributed. */
    static final String SOURCE = "https://github.com/rocketrykorea-tech/rocketry-design";
    static final String PRIVACY = "https://github.com/rocketrykorea-tech/rocketry-design/blob/main/PRIVACY.md";
    static final String EMAIL = "help@rocketryindustry.com";
    static final String PHONE = "010-2889-3950", PHONE_ABROAD = "+82 10-2889-3950";
    private static final int BRAND = 0xff364592, ORANGE = 0xfff08a1c;

    private final Activity activity;
    private final Consumer<Intent> opener;
    private final boolean korean = Lang.current().tag().equals("ko");
    /** Every link by its target, and the topics of the open mail dialog (tests press them). */
    final Map<String, View> links = new LinkedHashMap<>(), topics = new LinkedHashMap<>();
    AlertDialog dialog;

    CompanyPage(Activity activity, LinearLayout page, Consumer<Intent> opener) {
        this.activity = activity;
        this.opener = opener;
        vision(page);

        var discover = Ui.card(page);
        Ui.section(discover, tr("Discover ROCKETRY", "로켓트리 둘러보기"), null);
        web(discover, "ic_kit", tr("Kits and launch equipment", "키트·발사 장비"),
                tr("See rockets you can build and launch", "직접 만들고 발사하는 로켓 보기"), PRODUCTS);
        web(discover, "ic_school", tr("Classes and events", "교육·행사 기록"),
                tr("See programs with schools and institutions", "학교·기관과 함께한 활동 보기"), PROGRAMS);
        web(discover, "ic_design", tr("About ROCKETRY", "회사 소개"),
                tr("Our story and the Rocket in Pocket brand", "로켓트리와 로켓인포켓 이야기"), ABOUT);

        var contact = Ui.card(page);
        Ui.section(contact, tr("Contact us", "연락하기"), null);
        Ui.text(contact, tr("Weekdays 09:00–18:00 (lunch 12:00–13:00), Korea time. Closed on weekends and holidays.",
                "평일 09:00~18:00 (점심 12:00~13:00) · 주말·공휴일 휴무"), 13, Ui.DIM).setPadding(0, 0, 0, dp(6));
        String phone = korean ? PHONE : PHONE_ABROAD;
        // The dialer opens with the number; the person decides whether to call.
        link(contact, "tel", "ic_phone", tr("Call", "전화하기"), phone,
                () -> opener.accept(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + phone.replaceAll("[ -]", "")))));
        link(contact, "mail", "ic_mail", tr("Email", "이메일 보내기"), EMAIL, this::chooseTopic);
        if (korean) web(contact, "ic_chat", "카카오톡 상담", "로켓트리 채널에서 상담하기", KAKAO);
        web(contact, "ic_language", tr("Classes, partnerships and bulk orders", "교육·제휴·대량구매 문의"),
                tr("Open the inquiry page", "홈페이지 문의 페이지 열기"), INQUIRY);

        var follow = Ui.card(page);
        Ui.section(follow, tr("Follow ROCKETRY", "로켓트리 소식"), null);
        var channels = new LinearLayout(activity);
        channels.setBaselineAligned(false);
        follow.addView(channels, new LinearLayout.LayoutParams(-1, -2));
        var symbol = Ui.icon(activity, "ic_brand", 0xffffffff, 36, 36);
        var site = new LayerDrawable(new Drawable[]{Ui.rounded(activity, BRAND, 16), symbol});
        site.setLayerGravity(1, Gravity.CENTER);
        site.setLayerSize(1, dp(36), dp(36));
        channel(channels, tr("Website", "홈페이지"), site, SITE);
        channel(channels, "Instagram", Ui.icon(activity, "logo_instagram"), INSTAGRAM);
        channel(channels, "YouTube", Ui.icon(activity, "logo_youtube"), YOUTUBE);
        channel(channels, tr("Naver Blog", "네이버 블로그"), Ui.icon(activity, "logo_naver"), BLOG);

        var note = Ui.text(page, (korean ? "" : tr("The website is in Korean.", "홈페이지는 한국어로 제공됩니다.") + "\n")
                + tr("Links open in your browser, phone or mail app. Your design is not sent.",
                "버튼을 누르면 브라우저·전화·메일 앱이 열립니다. 설계는 전송되지 않습니다."), 12, Ui.DIM);
        note.setGravity(Gravity.CENTER);
        note.setPadding(dp(8), dp(4), dp(8), dp(4));
    }

    private static String tr(String en, String ko) { return Lang.tr(en, ko); }

    private int dp(float n) { return Ui.dp(activity, n); }

    /**
     * The company's vision: the greeting on its "About" page ("a rocket in your pocket, close and
     * familiar to everyone") in fewer words. Brand colours in both themes, so its texts are always light.
     */
    private void vision(LinearLayout page) {
        var hero = Ui.card(page);
        hero.setBackground(new Sky());
        hero.setPadding(dp(24), dp(24), dp(24), dp(28));
        var top = new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        hero.addView(top, new LinearLayout.LayoutParams(-1, -2));
        Ui.image(top, Ui.icon(activity, "ic_brand", 0xffffffff, 28, 28), 28, 28);
        var label = Ui.text(top, "VISION", 12, 0xffffffff);
        label.setLetterSpacing(0.24f);
        label.setPadding(dp(12), 0, 0, 0);
        Ui.bold(label);
        hero.addView(new android.widget.Space(activity), new LinearLayout.LayoutParams(-1, dp(22)));
        var vision = Ui.text(hero, tr("Rockets,|closer to everyone", "로켓을,|모두의 가까이에").replace('|', '\n'), 32, 0xffffffff);
        vision.setLineSpacing(0, 1.12f);
        vision.setLetterSpacing(-0.01f);
        vision.setAccessibilityHeading(true);
        Ui.bold(vision);
        var line = new View(activity);
        line.setBackgroundColor(ORANGE);
        var params = new LinearLayout.LayoutParams(dp(32), dp(3));
        params.setMargins(0, dp(16), 0, dp(16));
        hero.addView(line, params);
        Ui.text(hero, tr("From a rocket that fits in your pocket, we make rockets that anyone can build and launch with ease.",
                "주머니 속에 들어가는 로켓부터, 누구나 쉽게 만들고 직접 발사할 수 있는 로켓을 만듭니다."), 15, 0xffdfe4fb)
                .setLineSpacing(0, 1.25f);
    }

    /** Night sky with thin orbits and one flight path that rises to a bright point. */
    private final class Sky extends Drawable {
        private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path shape = new Path();
        private final RectF area = new RectF();

        @Override public void draw(Canvas canvas) {
            area.set(getBounds());
            float w = area.width(), h = area.height(), x = area.left, y = area.top;
            shape.rewind();
            shape.addRoundRect(area, dp(24), dp(24), Path.Direction.CW);
            pen.setStyle(Paint.Style.FILL);
            pen.setShader(new LinearGradient(x, y, x + w, y + h, new int[]{0xff10163a, 0xff232f70, BRAND},
                    new float[]{0, 0.6f, 1}, Shader.TileMode.CLAMP));
            canvas.drawPath(shape, pen);
            canvas.save();
            canvas.clipPath(shape);
            pen.setShader(null);
            pen.setStyle(Paint.Style.STROKE);
            pen.setStrokeWidth(dp(1));
            for (int i = 0; i < 4; i++) {
                pen.setColor(Ui.alpha(0xffffff, 0x22 - 5 * i));
                canvas.drawCircle(x + w, y + h * 0.62f, dp(110 + 62 * i), pen);
            }
            // A short path beside the label, above the headline.
            float endX = x + w - dp(44), endY = y + dp(34), startX = x + w * 0.45f, startY = y + dp(68);
            var flight = new Path();
            flight.moveTo(startX, startY);
            flight.quadTo(x + w * 0.74f, y + dp(66), endX, endY);
            pen.setColor(0xffffffff); // the orbits' transparency would also fade the gradients
            pen.setStrokeWidth(dp(3));
            pen.setStrokeCap(Paint.Cap.ROUND);
            pen.setShader(new LinearGradient(startX, startY, endX, endY, Ui.alpha(ORANGE, 0), ORANGE, Shader.TileMode.CLAMP));
            canvas.drawPath(flight, pen);
            pen.setStyle(Paint.Style.FILL);
            pen.setShader(new RadialGradient(endX, endY, dp(26), Ui.alpha(0xffc27a, 0x90), Ui.alpha(0xffc27a, 0), Shader.TileMode.CLAMP));
            canvas.drawCircle(endX, endY, dp(26), pen);
            pen.setShader(null);
            pen.setColor(0xffffffff);
            canvas.drawCircle(endX, endY, dp(4), pen);
            canvas.restore();
        }

        @Override public void setAlpha(int alpha) {}

        @Override public void setColorFilter(android.graphics.ColorFilter filter) {}

        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }
    private void web(LinearLayout parent, String icon, String title, String detail, String address) {
        link(parent, address, icon, title, detail, () -> open(address));
    }

    private void open(String address) {
        opener.accept(new Intent(Intent.ACTION_VIEW, Uri.parse(address)).addCategory(Intent.CATEGORY_BROWSABLE));
    }

    /** The channel's logo over its name; all four share the row. */
    private void channel(LinearLayout row, String label, Drawable logo, String address) {
        var tile = Ui.column(activity);
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        tile.setPadding(0, dp(8), 0, dp(8));
        tile.setBackground(Ui.ripple(activity, Ui.rounded(activity, 0, 16), 16));
        Ui.image(tile, logo, 56, 56).setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
        var name = Ui.text(tile, label, 12, Ui.INK);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, dp(8), 0, 0);
        Ui.bold(name);
        tile.setContentDescription(label);
        asButton(tile);
        tile.setOnClickListener(v -> open(address));
        row.addView(tile, new LinearLayout.LayoutParams(0, -1, 1));
        links.put(address, tile);
    }

    private static void asButton(View view) {
        view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Button");
            }
        });
    }

    /** Icon, title over detail, and an arrow showing that it leaves the app. */
    private void link(LinearLayout parent, String key, String icon, String title, String detail, Runnable action) {
        if (parent.getChildAt(parent.getChildCount() - 1).hasOnClickListeners()) { // a thin line between links
            var line = new View(activity);
            line.setBackgroundColor(Ui.LINE);
            var params = new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.5f)));
            params.setMarginStart(dp(40));
            parent.addView(line, params);
        }
        var row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(64));
        row.setPadding(0, dp(6), 0, dp(6));
        row.setBackground(Ui.ripple(activity, Ui.rounded(activity, 0, 12), 12));
        Ui.image(row, Ui.icon(activity, icon, Ui.PRIMARY, 24, 24), 24, 24);
        var texts = Ui.column(activity);
        texts.setPadding(dp(16), 0, dp(8), 0);
        var name = Ui.text(texts, title, 15, Ui.INK);
        name.setPadding(0, 0, 0, 0);
        Ui.bold(name);
        Ui.text(texts, detail, 13, Ui.DIM).setPadding(0, 0, 0, 0);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        Ui.image(row, Ui.icon(activity, "ic_external", Ui.DIM, 18, 18), 18, 18);
        row.setContentDescription(title + ", " + detail);
        asButton(row);
        row.setOnClickListener(v -> action.run());
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
        links.put(key, row);
    }

    /** The topic becomes the mail subject (also in Korean, for the people who answer). */
    private void chooseTopic() {
        var box = Ui.column(activity);
        box.setPadding(dp(20), dp(20), dp(20), dp(4));
        Ui.section(box, tr("What is your message about?", "어떤 문의인가요?"), "ic_mail");
        topics.clear();
        topic(box, "kit", tr("Buying a kit", "키트 구매"), "키트 구매");
        topic(box, "class", tr("School or group classes", "학교·단체 교육"), "학교·단체 교육");
        topic(box, "partner", tr("Partnership", "협력"), "협력");
        topic(box, "app", tr("App problem", "앱 오류"), "앱 오류");
        dialog = new AlertDialog.Builder(activity).setView(box).setNegativeButton(android.R.string.cancel, null).create();
        Ui.show(dialog);
    }

    private void topic(LinearLayout box, String key, String label, String koreanLabel) {
        var row = Ui.text(box, label, 16, Ui.INK);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinHeight(dp(52));
        row.setPadding(dp(14), 0, dp(14), 0);
        row.setBackground(Ui.ripple(activity, Ui.rounded(activity, Ui.FIELD, 12), 12));
        ((LinearLayout.LayoutParams) row.getLayoutParams()).bottomMargin = dp(8);
        row.setOnClickListener(v -> {
            dialog.dismiss();
            String subject = "[Rocketry Design] " + (korean ? label : label + " (" + koreanLabel + ")");
            // Only a problem report carries anything beyond the subject: the app version.
            String body = key.equals("app") ? "\n\n" + tr("App version:", "앱 버전:") + " " + version() : "";
            opener.accept(new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + EMAIL + "?subject=" + Uri.encode(subject)
                    + (body.isEmpty() ? "" : "&body=" + Uri.encode(body)))));
        });
        topics.put(key, row);
    }

    private String version() {
        try {
            return activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return "?";
        }
    }
}
