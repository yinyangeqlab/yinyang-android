package com.yinyangeq.qudelixprobe;

import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.function.IntConsumer;

final class LabStyle {
    static int BG, PANEL, LINE, INK, MUTED, BLUE, CORAL, ACTIVE;
    /** The main action and the selected segment: a light pill on dark, a dark pill on light. */
    static int PILL, PILL_INK;
    static int CONTROL, GRID, HINT;
    static boolean MONO;
    private static final int[][] PALETTES = {
        {0xff0e1628,0xff18243d,0xff46597e,0xffeff5fa,0xffb4c4dd,0xff6eaaff,0xffffb292,0xff263b61},
        {0xff000000,0xff0c0c0c,0xff474747,0xfffafafa,0xffbdbdbd,0xffa9d6ff,0xffffb59d,0xff192c3c},
        {0xfff8fafc,0xffffffff,0xffa2aaba,0xff172139,0xff4b586e,0xff254fa3,0xff973b32,0xffdfebff},
        {0xff151b15,0xff23342b,0xff687657,0xfff8f3df,0xffc2cfad,0xffefd189,0xfff6b298,0xff374b37},
        {0xff000000,0xff06140a,0xff1c5a2e,0xffe8ffec,0xff8fcf9e,0xff00e640,0xffff8a70,0xff0b3517},
        // System follows the phone and resolves to Dark or Light before this table is read.
        null,
        {0xff090b10,0xff17181d,0xff24262a,0xfff1f3f7,0xffa8afbd,0xff8db4f0,0xffff8a8a,0xff1f2125},
        {0xfff3f5f8,0xfffafbfc,0xffd8dadf,0xff131722,0xff4a5262,0xff145f9d,0xffb42318,0xffffffff},
        {0xff000000,0xff000000,0xff8c8c8c,0xffffffff,0xffe0e0e0,0xffffffff,0xffffffff,0xff262626},
        {0xffffffff,0xffffffff,0xff6b6b6b,0xff000000,0xff262626,0xff000000,0xff000000,0xffd9d9d9}
    };
    /** Site themes only: control line, graph grid, hint text, main fill, and words on the main fill. */
    private static final int[][] SITE = {
        {0xff3a3c40,0xff1f232c,0xff8f97a6,0xffd9dee8,0xff12161e},
        {0xffbcc0c6,0xffd5dae2,0xff667085,0xff3e4859,0xffffffff},
        {0xffffffff,0xff4d4d4d,0xffbdbdbd,0xffffffff,0xff000000},
        {0xff000000,0xffb3b3b3,0xff4a4a4a,0xff000000,0xffffffff}
    };
    static { palette(0); }
    static void palette(int id) {
        int[] p=PALETTES[id];
        BG=p[0]; PANEL=p[1]; LINE=p[2]; INK=p[3]; MUTED=p[4]; BLUE=p[5]; CORAL=p[6]; ACTIVE=p[7];
        MONO=id==AppearanceActivity.MONO_BLACK || id==AppearanceActivity.MONO_WHITE;
        boolean site=id>=AppearanceActivity.DARK;
        int[] t=site?SITE[id-AppearanceActivity.DARK]:null;
        CONTROL=site?t[0]:CompanionActions.mix(LINE,MUTED,.44f);
        GRID=site?t[1]:LINE;
        HINT=site?t[2]:MUTED;
        PILL=site?t[3]:BLUE;
        PILL_INK=site?t[4]:CompanionActions.readable(BLUE);
    }
    /** A theme's colors for its preview. The palette in use stays as it is. */
    static ThemePage.Look look(int id) {
        int[] p=PALETTES[id], t=id>=AppearanceActivity.DARK?SITE[id-AppearanceActivity.DARK]:null;
        int readable=CompanionActions.contrast(p[5],p[3])>=CompanionActions.contrast(p[5],p[0])?p[3]:p[0];
        return new ThemePage.Look(p[0],p[1],p[2],t!=null?t[0]:CompanionActions.mix(p[2],p[4],.44f),t!=null?t[1]:p[2],p[3],p[4],
                t!=null?t[3]:p[5],t!=null?t[4]:readable,p[5],new int[]{p[5]},AppearanceActivity.lightTheme(id),AppearanceActivity.artwork(id),id==AppearanceActivity.FOREST);
    }
    static void toggle(Switch s) {
        Context c=s.getContext();
        StateListDrawable track=new StateListDrawable(), thumb=new StateListDrawable();
        for(boolean on:new boolean[]{true,false}) {
            int[] state=on ? new int[]{android.R.attr.state_checked} : new int[]{};
            GradientDrawable rail=box(c,on?PILL:PANEL,on?PILL:MUTED,16);
            rail.setSize(dp(c,52),dp(c,26));
            GradientDrawable knob=box(c,on?PILL_INK:MUTED,on?PILL:PANEL,14);
            knob.setStroke(dp(c,4),on?PILL:PANEL);
            knob.setSize(dp(c,24),dp(c,24));
            track.addState(state,rail); thumb.addState(state,knob);
        }
        s.setTrackTintList(null); s.setThumbTintList(null);
        s.setThumbDrawable(thumb); s.setTrackDrawable(track); s.setSplitTrack(false);
        s.setTextColor(INK); s.setSwitchPadding(dp(c,12)); s.setSwitchMinWidth(dp(c,54));
        s.setShowText(false);
        s.setMinHeight(dp(s.getContext(),48));
    }
    static final int PRESETS = 0, EQ = 1, AUDIO = 2, LAB = 3, DIAGNOSTICS = 4, BATTERY = 5, HEADPHONES = 6,
                     TUNING = 7, IMPORT = 8, EXPORT = 9, BLIND = 10, WEBSITE = 11, POWER = 12;
    private LabStyle() {}
    static int dp(Context c, float n) {
        return Math.round(c.getResources().getDisplayMetrics().density * n);
    }
    static TextView text(Context c, String value, int size, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold)
            t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }
    static GradientDrawable box(Context c, int fill, int edge, int radius) {
        GradientDrawable b = new GradientDrawable();
        b.setCornerRadius(dp(c, radius));
        b.setColor(fill);
        if (edge != 0)
            b.setStroke(dp(c, 1), edge);
        return b;
    }
    static Drawable surface(Context c, int fill, int edge, int radius) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled},box(c,edge==0?BG:PANEL,edge==0?0:LINE,radius));
        states.addState(new int[] {android.R.attr.state_focused}, box(c, ACTIVE, BLUE, radius));
        states.addState(new int[] {}, box(c, fill, edge, radius));
        return new RippleDrawable(ColorStateList.valueOf((INK & 0xffffff)|0x30000000), states, null);
    }
    static void toggleLabel(Switch s,String label,boolean checked) {
        String value=label+"    "+(checked?"On":"Off");
        android.text.SpannableString caption=new android.text.SpannableString(value);
        caption.setSpan(new android.text.style.ForegroundColorSpan(checked?INK:MUTED),label.length(),value.length(),0);
        caption.setSpan(new android.text.style.RelativeSizeSpan(.86f),label.length(),value.length(),0);
        s.setText(caption);s.setContentDescription(label);
    }
    static void button(Button b, boolean primary) {
        b.setStateListAnimator(null);
        b.setAllCaps(false);
        b.setMinHeight(dp(b.getContext(), 48));
        b.setMinWidth(0);
        b.setBackgroundTintList(null);
        b.setBackground(CompanionActions.controlSurface(b.getContext(),
                primary ? PILL : PANEL,
                primary ? PILL : CompanionActions.controlEdge(), primary ? PILL_INK : INK));
        b.setTextColor(new ColorStateList(new int[][] {{-android.R.attr.state_enabled}, {}},
                new int[] {MUTED, primary ? PILL_INK : INK}));
        b.setPadding(
                dp(b.getContext(), 10), dp(b.getContext(), 6), dp(b.getContext(), 10), dp(b.getContext(), 6));
        b.setTextSize(15);
    }
    static void quiet(Button b) {
        button(b, false);
        b.setTextSize(14);
        b.setBackground(CompanionActions.controlSurface(b.getContext(), BG, LINE, INK));
    }
    /** A single symbol inside a row, where an outline around every one would crowd the numbers. */
    static void bare(Button b) {
        quiet(b);
        b.setBackground(CompanionActions.controlSurface(b.getContext(), BG, 0, INK));
    }
    static Drawable iconDrawable(Context c,int symbol,int tint,int sizeDp){
        int size=dp(c,sizeDp);
        Bitmap bitmap=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888);
        Icon icon=new Icon(c,symbol,tint);
        icon.layout(0,0,size,size);
        icon.draw(new Canvas(bitmap));
        BitmapDrawable image=new BitmapDrawable(c.getResources(),bitmap);
        image.setBounds(0,0,size,size);
        return image;
    }
    static void tab(Button b, boolean on) {
        quiet(b);
        b.setTextColor(on ? PILL_INK : INK);
        if (!on) b.setTextColor(new ColorStateList(new int[][] {{-android.R.attr.state_enabled},{}},new int[]{MUTED,INK}));
        // A selected choice is often disabled because it is already chosen. It must not look unavailable.
        b.setBackground(on ? CompanionActions.selectedSurface(b.getContext())
                : CompanionActions.controlSurface(b.getContext(), Color.TRANSPARENT, 0, INK));
    }
    /** One row that holds a page's sections. */
    static LinearLayout segments(Context c) {
        LinearLayout row = new LinearLayout(c);
        row.setBackground(box(c, PANEL, LINE, 26));
        row.setBaselineAligned(false);
        row.setPadding(dp(c, 2), dp(c, 2), dp(c, 2), dp(c, 2));
        return row;
    }
    static void markTab(Button b, boolean selected) {
        tab(b, selected);
        b.setSelected(selected);
        b.setMinHeight(dp(b.getContext(), 48));
        b.setMinimumHeight(dp(b.getContext(), 48));
    }

    static LinearLayout switcher(Context context, Button left, Button right, int selected) {
        LinearLayout row = segments(context);
        for (Button button : new Button[]{left, right}) {
            markTab(button, selected >= 0 && selected <= 1 && button == (selected == 0 ? left : right));
            LinearLayout.LayoutParams part = new LinearLayout.LayoutParams(0, -2, 1);
            if (button == right) part.setMarginStart(dp(context, 4));
            row.addView(button, part);
        }
        return row;
    }

    /** Dash lengths for a target line. */
    static final float[] DASH = {7, 4};
    /** A legend entry drawn with the same line as its curve. */
    static TextView curveKey(Context c, String name, int color, boolean dashed) {
        TextView key = text(c, name, 13, INK, true);
        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setColor(color);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(dp(c, 3));
        if (dashed) line.setPathEffect(dash(c));
        Drawable sample = new Drawable() {
            @Override public void draw(Canvas canvas) {
                Rect box = getBounds();
                canvas.drawLine(box.left, box.exactCenterY(), box.right, box.exactCenterY(), line);
            }
            @Override public void setAlpha(int alpha) { line.setAlpha(alpha); }
            @Override public void setColorFilter(ColorFilter filter) { line.setColorFilter(filter); }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
        sample.setBounds(0, 0, dp(c, 25), dp(c, 12));
        key.setCompoundDrawablesRelative(sample, null, null, null);
        key.setCompoundDrawablePadding(dp(c, 7));
        key.setGravity(Gravity.CENTER_VERTICAL);
        return key;
    }
    static DashPathEffect dash(Context c) {
        return new DashPathEffect(new float[]{dp(c, DASH[0]), dp(c, DASH[1])}, 0);
    }

    static void divider(Context c, LinearLayout parent) {
        View line = new View(c);
        line.setBackgroundColor(LINE);
        parent.addView(line, -1, dp(c, 1));
    }
    static void header(Activity a, LinearLayout parent, Runnable showDebug) {
        header(a, parent, showDebug == null ? null : () -> ((AppearanceActivity)a).chooseTheme(), showDebug);
    }
    static void header(Activity a, LinearLayout parent, Runnable themeAction, Runnable showDebug) {
        header(a,parent,themeAction,showDebug,"YYEQ 5K",false);
    }
    static void modelHeader(Activity a,LinearLayout parent,boolean plus,Runnable theme,Runnable debug){
        header(a,parent,theme,debug,plus?"YYEQ 5K · Plus":"YYEQ 5K",false);
    }
    static void standaloneHeader(AppearanceActivity a,LinearLayout parent){
        header(a,parent,a::chooseTheme,null,"YYEQ 5K",true);
    }
    private static String buildLabel;
    static String buildVersion(Activity a){
        if(buildLabel==null){
            try{
                PackageInfo info=a.getPackageManager().getPackageInfo(a.getPackageName(),0);
                long code=Build.VERSION.SDK_INT>=28?info.getLongVersionCode():info.versionCode;
                buildLabel="v"+info.versionName+" · Build "+code;
            }catch(PackageManager.NameNotFoundException e){return "";}
        }
        return buildLabel;
    }
    static void addBuildLabel(Activity a,LinearLayout parent,int endPadding){
        TextView version=text(a,buildVersion(a),12,MUTED,false);
        version.setGravity(Gravity.END);
        version.setPaddingRelative(0,dp(a,4),dp(a,endPadding),0);
        parent.addView(version,-1,-2);
    }
    private static void header(Activity a,LinearLayout parent,Runnable themeAction,Runnable showDebug,String title,boolean standalone){
        LinearLayout h = new LinearLayout(a);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setPadding(dp(a, 18), dp(a, 4), dp(a, 12), dp(a, 4));
        boolean landscape = a.getResources().getConfiguration().orientation ==
                android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        boolean scenicHeader = AppearanceActivity.hasScenery(AppearanceActivity.theme(a)) && !landscape;
        h.setMinimumHeight(dp(a,scenicHeader ? 88 : 54));parent.addView(h,-1,-2);
        ImageView mark = new ImageView(a);
        mark.setImageResource(R.drawable.brand_header);
        h.addView(mark, dp(a, 40), dp(a, 28));
        TextView brand = text(a, title, 17, INK, true);
        brand.setPadding(dp(a, 10), 0, 0, 0);
        brand.setTag(TITLE);
        h.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        if (themeAction != null) {
            Button appearance = new Button(a);
            quiet(appearance);
            appearance.setText("Settings");
            appearance.setOnClickListener(v -> {
                PopupMenu menu = new PopupMenu(a, v);
                menu.getMenu().add("Theme").setOnMenuItemClickListener(i -> { themeAction.run(); return true; });
                if (showDebug != null)
                    menu.getMenu().add("Debug & Bug Report").setOnMenuItemClickListener(i -> { showDebug.run(); return true; });
                menu.getMenu().add(buildVersion(a)).setEnabled(false);
                menu.show();
            });
            h.addView(appearance,-2,dp(a,48));
        }
    }
    private static final String TITLE="app-title";
    static LinearLayout eqMenu(Activity a,LinearLayout parent,int selected,IntConsumer choose){
        return eqMenu(a,parent,selected,false,choose);
    }
    static LinearLayout eqMenu(Activity a,LinearLayout parent,int selected,boolean standalone,IntConsumer choose){
        LinearLayout row=segments(a);
        LinearLayout.LayoutParams place=new LinearLayout.LayoutParams(-1,-2);
        place.setMargins(dp(a,12),dp(a,4),dp(a,12),dp(a,6));
        View title=shortWindow(a)?parent.findViewWithTag(TITLE):null;
        if(title!=null){
            // The sections take the place of the app name, which stays as the description of its mark.
            LinearLayout header=(LinearLayout)title.getParent();
            int at=header.indexOfChild(title);
            header.getChildAt(at-1).setContentDescription(((TextView)title).getText());
            header.removeView(title);
            LinearLayout.LayoutParams joined=new LinearLayout.LayoutParams(0,-2,1);
            joined.setMargins(dp(a,12),0,dp(a,12),0);
            header.addView(row,at,joined);
        }else parent.addView(row,place);
        int[] dests={EQ,TUNING,BLIND};String[] labels={"Filters","Auto EQ","Compare"};
        for(int i=0;i<dests.length;i++){
            int dest=dests[i];
            Button b=CompanionActions.buttonForSize(a,labels[i],false,()->{
                if(!Integer.valueOf(dest).equals(row.getTag()))choose.accept(dest);
            });
            b.setTag(dest);
            b.setEnabled(!standalone || dest==TUNING);
            row.addView(b,new LinearLayout.LayoutParams(0,-2,1));
        }
        selectEqMenu(row,selected);
        return row;
    }

    static void selectEqMenu(LinearLayout row,int selected) {
        if (Integer.valueOf(selected).equals(row.getTag())) return;
        row.setTag(selected);
        for(int i=0;i<row.getChildCount();i++){
            Button button=(Button)row.getChildAt(i);
            boolean active=Integer.valueOf(selected).equals(button.getTag());
            tab(button,active);
            button.setSelected(active);
        }
    }
    /** A phone on its side. Rows above and below the page are joined there, so the page itself keeps some height. */
    static boolean shortWindow(Context c) {
        android.content.res.Configuration now = c.getResources().getConfiguration();
        return now.screenHeightDp < 480 && now.screenWidthDp >= 600 && now.fontScale <= 1.5f;
    }
    static LinearLayout nav(Activity a, LinearLayout root, int active, IntConsumer select) {
        return nav(a,root,active,false,select);
    }
    static LinearLayout nav(Activity a, LinearLayout root, int active, boolean standalone, IntConsumer select) {
        return nav(a, root, active==PRESETS || active==TUNING ? EQ : active, new String[]{"Device","Audio","EQ","Tuning","Sync"},
                new int[]{HEADPHONES,AUDIO,EQ,WEBSITE,LAB}, standalone,select);
    }
    static LinearLayout nav(Activity a, LinearLayout root, int active, String[] names, int[] destinations, IntConsumer select) {
        return nav(a,root,active,names,destinations,false,select);
    }
    private static LinearLayout nav(Activity a, LinearLayout root, int active, String[] names, int[] destinations,
                                    boolean standalone, IntConsumer select) {
        View edge = new View(a);
        edge.setBackgroundColor(LINE);
        root.addView(edge, -1, dp(a, 1));
        boolean flat = shortWindow(a);
        LinearLayout nav = new LinearLayout(a);
        nav.setBackgroundColor(BG);
        nav.setPadding(dp(a, 5), dp(a, 4), dp(a, 5), dp(a, 3));
        root.addView(nav, -1, -2);
        for (int i = 0; i < names.length; i++) {
            final int dest = destinations[i];
            boolean on = dest == active;
            int fill = !on ? BG : MONO ? PILL : ACTIVE, ink = on && MONO ? PILL_INK : INK;
            LinearLayout item = new LinearLayout(a);
            item.setOrientation(flat ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setBackground(surface(a, fill, on ? LINE : 0, 14));
            item.setSelected(on);
            item.setContentDescription(names[i]);
            boolean enabled=!standalone || dest!=AUDIO;
            item.setEnabled(enabled);
            item.setFocusable(enabled);
            if(enabled)item.setOnClickListener(v -> {if(!on)select.accept(dest);});
            else item.setAlpha(.55f);
            item.setForeground(new RippleDrawable(ColorStateList.valueOf((INK & 0xffffff)|0x30000000),null,box(a,0xffffffff,0,14)));
            item.addView(new Icon(a, dest, ink), dp(a, 28), dp(a, 26));
            TextView label = text(a, names[i], 12, ink, true);
            label.setGravity(Gravity.CENTER);
            label.setMaxLines(1);
            // Five names share the width, so large text grows until its name would be cut off.
            float grown = Math.min(1.6f, a.getResources().getConfiguration().fontScale);
            label.setAutoSizeTextTypeUniformWithConfiguration(8, Math.round(12 * grown), 1, android.util.TypedValue.COMPLEX_UNIT_DIP);
            item.addView(label, flat ? dp(a, 56 * Math.max(1, grown)) : -1, dp(a, 18 * Math.max(1, grown)));
            LinearLayout.LayoutParams placement = new LinearLayout.LayoutParams(0,
                    dp(a, flat ? 48 : 38 + 18 * Math.max(1, grown)), 1);
            placement.setMarginStart(dp(a, 2));
            placement.setMarginEnd(dp(a, 2));
            nav.addView(item, placement);
        }
        return nav;
    }
    static LinearLayout card(Context c, LinearLayout p) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(c, 14), dp(c, 8), dp(c, 14), dp(c, 10));
        card.setBackground(box(c, PANEL, LINE, 16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(c, 10);
        p.addView(card, lp);
        return card;
    }
    static void slider(SeekBar s, int accent) {
        Context c = s.getContext();
        ClipDrawable fill = new ClipDrawable(box(c, accent, 0, 5), Gravity.LEFT, ClipDrawable.HORIZONTAL);
        LayerDrawable track = new LayerDrawable(new Drawable[] {box(c, LINE, 0, 5), fill});
        track.setId(0, android.R.id.background);
        track.setId(1, android.R.id.progress);
        for (int i = 0; i < 2; i++) {
            track.setLayerHeight(i, dp(c, 7));
            track.setLayerGravity(i, Gravity.CENTER_VERTICAL | Gravity.FILL_HORIZONTAL);
        }
        s.setProgressDrawable(track);
        GradientDrawable thumb = box(c, accent, INK, 10);
        thumb.setSize(dp(c, 18), dp(c, 18));
        s.setThumb(thumb);
        s.setProgressTintList(ColorStateList.valueOf(accent));
        s.setProgressBackgroundTintList(ColorStateList.valueOf(LINE));
        s.setThumbTintList(new ColorStateList(
                new int[][] {{-android.R.attr.state_enabled}, {}}, new int[] {0xff737989, accent}));
        s.setSplitTrack(false);
        s.setPadding(dp(s.getContext(), 12), 0, dp(s.getContext(), 12), 0);
    }
    static final class VolumeSlider extends SeekBar {
        private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int divisions;
        VolumeSlider(Context c, int accent, int divisions) {
            super(c);
            this.divisions = divisions;
            slider(this,accent);
            tick.setStrokeCap(Paint.Cap.ROUND);
            tick.setStrokeWidth(dp(c,1));
        }
        @Override protected synchronized void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int start = getPaddingLeft(), end = getWidth()-getPaddingRight();
            int center = getHeight()/2;
            int count = divisions == 0 ? Math.max(1,Math.min(20,getMax()-getMin())) : divisions;
            tick.setColor(isEnabled() ? MUTED : LINE);
            for (int n = 0; n <= count; n++) {
                float x = start + (end-start)*n/(float)count;
                int height = n == 0 || n == count || n * 2 == count ? 5 : 2;
                canvas.drawLine(x,center+dp(getContext(),9),x,center+dp(getContext(),9+height),tick);
            }
        }
    }
    static final class Icon extends View {
        private final int id;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Icon(Context c, int id, int color) {
            super(c);
            this.id = id;
            p.setColor(color);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(1.7f);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        private void line(Canvas c, float... xy) {
            Path path = new Path();
            path.moveTo(xy[0], xy[1]);
            for (int i = 2; i < xy.length; i += 2) path.lineTo(xy[i], xy[i + 1]);
            c.drawPath(path, p);
        }
        @Override
        protected void onDraw(Canvas c) {
            float size = Math.min(Math.min(getWidth(), getHeight()), dp(getContext(), 23));
            c.save();
            c.translate((getWidth() - size) / 2, (getHeight() - size) / 2);
            c.scale(size / 24, size / 24);
            switch (id) {
                case IMPORT:
                case EXPORT:
                    line(c,4,17,4,21,20,21,20,17);
                    if(id==IMPORT) { line(c,12,3,12,15); line(c,7,10,12,15,17,10); }
                    else { line(c,12,15,12,3); line(c,7,8,12,3,17,8); }
                    break;
                case POWER:
                    line(c,12,2.8f,12,11.5f);
                    c.drawArc(4,4.5f,20,20.5f,-52,284,false,p);
                    break;
                case PRESETS:
                    c.drawRoundRect(3, 4, 21, 11, 2, 2, p);
                    c.drawRoundRect(3, 14, 21, 21, 2, 2, p);
                    line(c, 7, 7.5f, 10, 7.5f);
                    line(c, 7, 17.5f, 10, 17.5f);
                    break;
                case EQ:
                case TUNING:
                    for (int i = 0; i < 3; i++) {
                        int x = 5 + 7 * i, y = i == 1 ? 15 : 8;
                        line(c, x, 3, x, y - 2);
                        line(c, x, y + 2, x, 21);
                        c.drawCircle(x, y, 2, p);
                    }
                    break;
                case WEBSITE:
                    line(c,2,15,5,15,8,7,12,19,16,10,19,13,22,13);
                    break;
                case AUDIO:
                    line(c, 3, 9, 7, 9, 12, 5, 12, 19, 7, 15, 3, 15, 3, 9);
                    c.drawArc(7, 6, 17, 18, -48, 96, false, p);
                    c.drawArc(5, 2, 21, 22, -42, 84, false, p);
                    break;
                case LAB:
                    c.drawRoundRect(3, 4, 8, 20, 1, 1, p);
                    line(c, 12, 4, 12, 20);
                    line(c, 16, 5, 21, 19);
                    break;
                case DIAGNOSTICS:
                    c.drawRoundRect(7,8,17,20,5,5,p);
                    c.drawArc(9,4,15,10,180,180,false,p);
                    line(c,9,5,7,3); line(c,15,5,17,3);
                    for (int y : new int[]{10,14,18}) {
                        line(c,4,y,7,y); line(c,17,y,20,y);
                    }
                    line(c,12,11,12,17);
                    break;
                case HEADPHONES:
                    c.drawArc(3, 3, 21, 21, 180, 180, false, p);
                    c.drawRoundRect(3, 12, 7, 20, 2, 2, p);
                    c.drawRoundRect(17, 12, 21, 20, 2, 2, p);
                    break;
                case BATTERY:
                    c.drawRoundRect(2, 7, 19, 17, 2, 2, p);
                    line(c, 22, 10, 22, 14);
                    line(c, 6, 12, 14, 12);
                    break;
            }
            c.restore();
        }
    }
}
