package com.yinyangeq.qudelixprobe;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/**
 * Every theme on one page, each with a small preview. Choosing one shows the whole page in it, and only the button at
 * the bottom saves it. YYEQ 5K and PhoneEQ share this file, so it uses no resources of its own.
 */
public final class ThemePage extends Dialog {
    public static final int SYSTEM = 5, DARK = 6, LIGHT = 7;
    /** Saved numbers never change meaning. */
    private static final String[] NAMES = {"Rain", "AMOLED Black", "Soft Light", "Forest", "Neo Green",
            "System", "Dark", "Light", "Mono", "Mono on White"};
    private static final int[] ORIGINALS = {0, 3, 4, 1, 2}, SITE = {SYSTEM, DARK, LIGHT, 8, 9};

    public static String name(int theme) { return NAMES[theme]; }
    public static boolean known(int theme) { return theme >= 0 && theme < NAMES.length; }

    /** The colors a theme gives a screen. */
    public static final class Look {
        final int background, panel, line, control, grid, ink, muted, main, mainInk, accent;
        /** Lines on the large preview. A small one has a single line in the accent, which is easier to tell apart. */
        final int[] curves;
        final boolean light;
        /** Artwork behind the title, or 0. Bright artwork gets more shade under the words. */
        final int art;
        final boolean brightArt;
        public Look(int background, int panel, int line, int control, int grid, int ink, int muted,
                    int main, int mainInk, int accent, int[] curves, boolean light, int art, boolean brightArt) {
            this.background = background; this.panel = panel; this.line = line; this.control = control;
            this.grid = grid; this.ink = ink; this.muted = muted; this.main = main; this.mainInk = mainInk;
            this.accent = accent; this.curves = curves; this.light = light; this.art = art; this.brightArt = brightArt;
        }
    }

    private final Activity owner;
    private final int saved;
    private final IntFunction<Look> looks;
    private final IntConsumer use;
    private final List<Tile> tiles = new ArrayList<>();
    private final List<TextView> headings = new ArrayList<>();
    private LinearLayout page;
    private TextView title;
    private Preview sample;
    private Button close, apply;
    private int shown;

    /**
     * @param saved the theme in use, which can be {@link #SYSTEM}
     * @param shown the theme to preview first
     * @param looks colors of any theme except System
     * @param sections two section names from the app, drawn in the large preview
     */
    public ThemePage(Activity owner, int saved, int shown, IntFunction<Look> looks, String[] sections,
                     IntConsumer use) {
        super(owner, android.R.style.Theme_Material_NoActionBar);
        this.owner = owner; this.saved = saved; this.shown = known(shown) ? shown : saved;
        this.looks = looks; this.use = use;
        build(sections);
        setContentView(page);
        paint();
    }

    /** The theme on the page now. It is saved only after the listener confirms it. */
    public int shown() { return shown; }

    private Look look(int theme) {
        if (theme != SYSTEM) return looks.apply(theme);
        int night = owner.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        return looks.apply(night == android.content.res.Configuration.UI_MODE_NIGHT_NO ? LIGHT : DARK);
    }

    private void build(String[] sections) {
        page = new LinearLayout(owner);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setOnApplyWindowInsetsListener((v, insets) -> { inset(v, insets); return insets; });

        LinearLayout top = new LinearLayout(owner);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(18), dp(6), dp(10), dp(6));
        title = text("Theme", 24, true);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        close = button("Close");
        close.setOnClickListener(v -> cancel());
        top.addView(close, -2, -2);
        page.addView(centered(top), -1, -2);

        LinearLayout list = new LinearLayout(owner);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(14), dp(2), dp(14), dp(8));
        sample = new Preview(sections);
        sample.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams wide = new LinearLayout.LayoutParams(-1, sp(38) + dp(72));
        wide.setMargins(dp(4), 0, dp(4), 0);
        list.addView(sample, wide);
        group(list, "Originals", ORIGINALS);
        group(list, "YinYang EQ", SITE);
        ScrollView scroll = new ScrollView(owner);
        scroll.addView(centered(list));
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        apply = button("");
        apply.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        apply.setOnClickListener(v -> {
            int chosen = shown;
            dismiss();
            if (chosen != saved) use.accept(chosen);
        });
        FrameLayout bottom = new FrameLayout(owner);
        bottom.setPadding(dp(18), dp(8), dp(18), dp(12));
        bottom.addView(apply, -1, -2);
        page.addView(centered(bottom), -1, -2);
    }

    private void group(LinearLayout list, String name, int[] themes) {
        TextView heading = text(name, 14, true);
        heading.setPadding(dp(4), dp(10), dp(4), dp(2));
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        headings.add(heading);
        list.addView(heading, -1, -2);
        Grid grid = new Grid();
        for (int theme : themes) {
            Tile tile = new Tile(theme);
            tiles.add(tile);
            grid.addView(tile);
        }
        list.addView(grid, -1, -2);
    }

    private void paint() {
        Look look = look(shown);
        page.setBackground(look.art != 0 ? new ScenicSurface(owner, look) : new ColorDrawable(look.background));
        title.setTextColor(look.ink);
        for (TextView heading : headings) heading.setTextColor(look.muted);
        sample.show(look, look);
        for (Tile tile : tiles) tile.show(look, tile.theme == shown);
        dress(close, look, false);
        boolean change = shown != saved;
        apply.setEnabled(change);
        apply.setText(change ? "Use " + name(shown) : name(shown) + " is in use");
        dress(apply, look, change);
        bars(look);
    }

    @SuppressWarnings("deprecation")
    private void bars(Look look) {
        Window window = getWindow();
        window.setBackgroundDrawable(new ColorDrawable(look.background));
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        window.setStatusBarColor(look.background);
        window.setNavigationBarColor(look.background);
        View decor = window.getDecorView();
        int dark = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        int flags = decor.getSystemUiVisibility();
        decor.setSystemUiVisibility(look.light ? flags | dark : flags & ~dark);
        if (Build.VERSION.SDK_INT >= 30 && window.getInsetsController() != null) {
            int icons = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            window.getInsetsController().setSystemBarsAppearance(look.light ? icons : 0, icons);
        }
    }

    @SuppressWarnings("deprecation")
    private static void inset(View view, WindowInsets insets) {
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets area = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(area.left, area.top, area.right, area.bottom);
        } else {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
        }
    }

    /** One theme: its preview, its name and whether it is chosen. */
    private final class Tile extends LinearLayout {
        final int theme;
        private final Preview preview = new Preview(null);
        private final FrameLayout frame = new FrameLayout(owner);
        private final TextView label;
        private boolean chosen;

        Tile(int theme) {
            super(owner);
            this.theme = theme;
            setOrientation(VERTICAL);
            setPadding(dp(4), dp(4), dp(4), dp(4));
            frame.setPadding(dp(4), dp(4), dp(4), dp(4));
            frame.addView(preview, -1, dp(62));
            addView(frame, -1, -2);
            label = text(name(theme), 13, false);
            label.setPaddingRelative(dp(3), dp(3), 0, dp(3));
            label.setCompoundDrawablePadding(dp(5));
            label.setGravity(Gravity.CENTER_VERTICAL);
            label.setMinHeight(dp(26));
            label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            preview.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(label, -1, -2);
            setContentDescription(name(theme));
            setFocusable(true);
            setClickable(true);
            setOnClickListener(v -> { if (shown != this.theme) { shown = this.theme; paint(); } });
        }

        void show(Look around, boolean chosen) {
            this.chosen = chosen;
            preview.show(theme == SYSTEM ? looks.apply(LIGHT) : looks.apply(theme),
                    theme == SYSTEM ? looks.apply(DARK) : null, around);
            frame.setBackground(box(0, chosen ? around.main : 0, 13, 2));
            label.setTextColor(around.ink);
            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setSize(dp(14), dp(14));
            dot.setStroke(dp(chosen ? 4 : 1), chosen ? around.main : around.muted);
            label.setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, null, null);
            setBackground(touch(around, box(0, 0, 14, 0), 14));
            setSelected(chosen);
        }

        @Override public CharSequence getAccessibilityClassName() { return android.widget.RadioButton.class.getName(); }
        @SuppressWarnings("deprecation")
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setCheckable(true);
            info.setChecked(chosen);
            info.setSelected(false);
            if (theme == saved && Build.VERSION.SDK_INT >= 30) info.setStateDescription(chosen ? "Selected, in use" : "In use");
        }
    }

    /** Three previews in a row on a phone, and as many as five where there is room. Large text gets fewer. */
    private final class Grid extends ViewGroup {
        private int columns = 3;
        Grid() { super(owner); }
        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            columns = Math.max(2, Math.min(5, width / Math.max(dp(100), sp(100))));
            int cell = MeasureSpec.makeMeasureSpec(width / columns, MeasureSpec.EXACTLY), height = 0;
            for (int i = 0; i < getChildCount(); i++)
                getChildAt(i).measure(cell, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            for (int i = 0; i < getChildCount(); i += columns) height += rowHeight(i);
            setMeasuredDimension(width, height);
        }
        private int rowHeight(int from) {
            int tallest = 0;
            for (int i = from; i < Math.min(from + columns, getChildCount()); i++)
                tallest = Math.max(tallest, getChildAt(i).getMeasuredHeight());
            return tallest;
        }
        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int y = 0;
            boolean reversed = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            for (int i = 0; i < getChildCount(); i++) {
                if (i > 0 && i % columns == 0) y += rowHeight(i - columns);
                View child = getChildAt(i);
                int w = child.getMeasuredWidth(), x = i % columns * w;
                if (reversed) x = getWidth() - x - w;
                child.layout(x, y, x + w, y + child.getMeasuredHeight());
            }
        }
    }

    /** A small screen in a theme: its background, two sections and a response line. System is half light and half dark. */
    private final class Preview extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Path shape = new Path(), curve = new Path();
        private final RectF area = new RectF(), item = new RectF();
        private final Rect crop = new Rect();
        private final String[] sections;
        private Look look, night, around;

        Preview(String[] sections) { super(owner); this.sections = sections; }
        void show(Look look, Look around) { show(look, null, around); }
        void show(Look look, Look night, Look around) {
            this.look = look; this.night = night; this.around = around;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float radius = dp(sections == null ? 10 : 14), w = getWidth(), h = getHeight();
            area.set(0, 0, w, h);
            shape.rewind();
            shape.addRoundRect(area, radius, radius, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(shape);
            screen(canvas, look);
            if (night != null) {
                canvas.clipRect(w / 2, 0, w, h);
                screen(canvas, night);
            }
            canvas.restore();
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(around.control);
            float half = dp(1) / 2f;
            area.inset(half, half);
            canvas.drawRoundRect(area, radius - half, radius - half, paint);
        }

        private void screen(Canvas canvas, Look look) {
            boolean large = sections != null;
            float w = getWidth(), h = getHeight(), pad = dp(large ? 12 : 9);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawColor(large ? look.panel : look.background);
            if (!large && look.art != 0) {
                Bitmap art = art(look.art);
                float scale = Math.max(w / art.getWidth(), h / art.getHeight());
                int cw = Math.round(w / scale), ch = Math.round(h / scale);
                int x = (art.getWidth() - cw) / 2, y = (art.getHeight() - ch) / 3;
                crop.set(x, y, x + cw, y + ch);
                item.set(0, 0, w, h);
                canvas.drawBitmap(art, crop, item, paint);
                int rgb = look.background & 0xffffff;
                paint.setShader(new LinearGradient(0, 0, 0, h, rgb | 0x38000000, rgb | 0xb0000000, Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, w, h, paint);
                paint.setShader(null);
            }
            float bar = large ? sp(18) + dp(14) : dp(10), x = pad;
            if (large) {
                paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                paint.setTextSize(sp(13));
            }
            for (int i = 0; i < 2; i++) {
                float span = large ? paint.measureText(sections[i]) + dp(30) : (w - 2 * pad) * (i == 0 ? .44f : .34f);
                item.set(x, pad, Math.min(x + span, w - pad), pad + bar);
                pill(canvas, look, i == 0, bar / 2);
                if (large) {
                    paint.setColor(i == 0 ? look.mainInk : look.ink);
                    Paint.FontMetrics font = paint.getFontMetrics();
                    canvas.drawText(sections[i], x + dp(15), item.centerY() - (font.ascent + font.descent) / 2, paint);
                }
                x += span + dp(large ? 8 : 5);
            }
            item.set(pad, pad + bar + dp(large ? 10 : 6), w - pad, h - dp(large ? 12 : 7));
            paint.setStyle(Paint.Style.STROKE);
            if (large) {
                paint.setStrokeWidth(dp(1));
                paint.setColor(look.grid);
                for (int i = 0; i < 4; i++) canvas.drawLine(item.left, item.top + item.height() * i / 3, item.right, item.top + item.height() * i / 3, paint);
                for (int i = 0; i < 5; i++) canvas.drawLine(item.left + item.width() * i / 4, item.top, item.left + item.width() * i / 4, item.bottom, paint);
            }
            paint.setStrokeWidth(dp(2));
            paint.setStrokeCap(Paint.Cap.ROUND);
            for (int i = large ? look.curves.length - 1 : 0; i >= 0; i--) {
                trace(i * .09f);
                paint.setColor(large ? look.curves[i] : look.accent);
                canvas.drawPath(curve, paint);
            }
        }

        private void pill(Canvas canvas, Look look, boolean main, float radius) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(main ? look.main : look.panel);
            canvas.drawRoundRect(item, radius, radius, paint);
            if (main) return;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(look.control);
            canvas.drawRoundRect(item, radius, radius, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        /** The same made-up response in every preview. */
        private void trace(float lower) {
            float[] points = {.48f, .12f, .9f, .3f, .38f, .24f, .82f, .5f};
            curve.rewind();
            float step = item.width() / (points.length - 1), before = 0;
            for (int i = 0; i < points.length; i++) {
                float x = item.left + step * i, y = item.top + item.height() * Math.min(1, points[i] * (1 - lower) + lower * (i % 3));
                if (i == 0) curve.moveTo(x, y);
                else curve.cubicTo(x - step / 2, before, x - step / 2, y, x, y);
                before = y;
            }
        }
    }

    private final android.util.SparseArray<Bitmap> artwork = new android.util.SparseArray<>();
    private Bitmap art(int resource) {
        Bitmap image = artwork.get(resource);
        if (image == null) {
            BitmapFactory.Options small = new BitmapFactory.Options();
            small.inSampleSize = 2;
            small.inScaled = false;
            image = BitmapFactory.decodeResource(owner.getResources(), resource, small);
            artwork.put(resource, image);
        }
        return image;
    }

    /** Keeps lines short on a tablet. */
    private FrameLayout centered(View content) {
        FrameLayout holder = new FrameLayout(owner) {
            @Override protected void onMeasure(int width, int height) {
                int most = dp(720), room = MeasureSpec.getSize(width);
                int side = Math.max(0, (room - most) / 2);
                setPadding(side, 0, side, 0);
                super.onMeasure(width, height);
            }
        };
        holder.addView(content, -1, -2);
        return holder;
    }

    private TextView text(String value, int size, boolean medium) {
        TextView view = new TextView(owner);
        view.setText(value);
        view.setTextSize(size);
        if (medium) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    private Button button(String value) {
        Button view = new Button(owner);
        view.setText(value);
        view.setTextSize(15);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        view.setAllCaps(false);
        view.setStateListAnimator(null);
        view.setMinHeight(dp(50));
        view.setMinimumHeight(dp(50));
        view.setPadding(dp(18), dp(10), dp(18), dp(10));
        return view;
    }

    private void dress(Button view, Look look, boolean main) {
        view.setTextColor(main ? look.mainInk : view.isEnabled() ? look.ink : look.muted);
        view.setBackground(touch(look, box(main ? look.main : look.panel, main ? look.main : look.control, 25, 1), 25));
    }

    /** The resting shape, with a clear outline when a keyboard or switch reaches it. */
    private Drawable touch(Look look, Drawable resting, int radius) {
        StateListDrawable states = new StateListDrawable();
        GradientDrawable reached = box(look.panel, look.ink, radius, 2);
        states.addState(new int[]{android.R.attr.state_focused}, reached);
        states.addState(new int[]{}, resting);
        return new RippleDrawable(ColorStateList.valueOf(look.ink & 0xffffff | 0x30000000), states, box(Color.WHITE, 0, radius, 0));
    }

    private GradientDrawable box(int fill, int edge, int radius, int width) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        if (edge != 0) shape.setStroke(dp(width), edge);
        return shape;
    }

    private int dp(float value) { return Math.round(value * owner.getResources().getDisplayMetrics().density); }
    private int sp(float value) { return Math.round(value * owner.getResources().getDisplayMetrics().scaledDensity); }
}
