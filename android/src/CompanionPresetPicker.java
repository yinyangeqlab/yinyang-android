package com.yinyangeq.qudelixprobe;

import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Shared native preset layout. The model-specific workbenches own all EQ and storage operations. */
final class CompanionPresetPicker {
    private CompanionPresetPicker() {}

    static final String[] DEMO_NAMES={"Demo · Warm","Demo · Clear"};

    static boolean isPreview(Context context){
        return "enabled".equals(CompanionAccountSync.setting(context,"PRESET_DEMO",""));
    }

    static String demoFilter(int index){
        return "Preamp: -3 dB\nFilter 1: ON PK Fc "+(index==0?"110":"2900")+" Hz Gain 2.5 dB Q 0.8\n";
    }

    static void render(LinearLayout body, String device, String title, String status, boolean phone,
                       String query, Runnable close, Consumer<Boolean> tab, Consumer<String> search,
                       BiConsumer<LinearLayout,String> entries) {
        Context context=body.getContext();
        LinearLayout heading=pair(body);
        TextView label=CompanionActions.heading(context,"Presets");
        label.setTextSize(26);
        heading.addView(label,new LinearLayout.LayoutParams(0,-2,1));
        Button done=CompanionActions.secondary(context,"Done",close);
        heading.addView(done,-2,-2);
        detail(body,status);
        TextView current=LabStyle.text(context,title,21,LabStyle.INK,true);
        body.addView(current,-1,-2);
        LabStyle.divider(context,body);

        LinearLayout tabs=LabStyle.segments(context);
        LinearLayout.LayoutParams place=new LinearLayout.LayoutParams(-1,-2);
        place.topMargin=place.bottomMargin=dp(context,8);
        body.addView(tabs,place);
        Button local=side(tabs,"On this phone",phone,()->tab.accept(true));
        Button hardware=side(tabs,"On "+device,!phone,()->tab.accept(false));
        LabStyle.markTab(local,phone);
        LabStyle.markTab(hardware,!phone);

        EditText filter=new EditText(context);
        filter.setSingleLine(true);
        filter.setTextSize(16);
        filter.setHint("Search presets");
        filter.setTextColor(LabStyle.INK);
        filter.setHintTextColor(LabStyle.HINT);
        filter.setBackground(LabStyle.surface(context,LabStyle.PANEL,CompanionActions.fieldEdge(),10));
        filter.setPadding(dp(context,14),0,dp(context,14),0);
        filter.setMinHeight(dp(context,48));
        filter.setImeOptions(EditorInfo.IME_ACTION_DONE);
        filter.setText(query);
        body.addView(filter,-1,-2);
        LinearLayout list=new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        body.addView(list,-1,-2);
        entries.accept(list,query);
        filter.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text,int start,int count,int after) {}
            @Override public void onTextChanged(CharSequence text,int start,int before,int count) {
                search.accept(text.toString());
                list.removeAllViews();
                entries.accept(list,text.toString());
            }
            @Override public void afterTextChanged(Editable text) {}
        });
    }

    static boolean matches(String text,String query) {
        return text.toLowerCase(Locale.ROOT).contains(query.trim().toLowerCase(Locale.ROOT));
    }

    static void row(LinearLayout list,String title,String subtitle,boolean enabled,Runnable select,Runnable manage) {
        Context context=list.getContext();
        LinearLayout line=pair(list);
        Button name=side(line,subtitle.isEmpty()?title:title+"\n"+subtitle,false,select);
        LabStyle.bare(name);
        name.setGravity(android.view.Gravity.START|android.view.Gravity.CENTER_VERTICAL);
        name.setEnabled(enabled);
        if(manage!=null) {
            Button menu=CompanionActions.buttonForSize(context,"⋮",false,manage);
            LabStyle.bare(menu);
            menu.setContentDescription("Manage "+title);
            menu.setEnabled(enabled);
            line.addView(menu,dp(context,48),dp(context,48));
        }
        LabStyle.divider(context,list);
    }

    static void detail(LinearLayout parent,String summary) {
        TextView text=LabStyle.text(parent.getContext(),summary,14,LabStyle.MUTED,false);
        text.setPadding(0,dp(parent.getContext(),6),0,dp(parent.getContext(),6));
        parent.addView(text,-1,-2);
    }

    static LinearLayout pair(LinearLayout parent) {
        LinearLayout line=new LinearLayout(parent.getContext());
        line.setGravity(android.view.Gravity.CENTER_VERTICAL);
        parent.addView(line,-1,-2);
        return line;
    }

    static Button side(LinearLayout row,String label,boolean active,Runnable action) {
        Button button=CompanionActions.buttonForSize(row.getContext(),label,active,action);
        button.setMinHeight(dp(row.getContext(),48));
        button.setSelected(active);
        LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(0,-2,1);
        if(row.getChildCount()>0)size.setMarginStart(dp(row.getContext(),6));
        row.addView(button,size);
        return button;
    }

    static int comparisonColor(Context context,int side){
        if(LabStyle.MONO)return LabStyle.INK;
        boolean light=AppearanceActivity.light(context);
        return side==0?(light?0xffa42f4c:0xfff56d78):(light?0xff145f9d:0xff8db4f0);
    }

    static void hear(LinearLayout parent,int playing,boolean enabled,java.util.function.IntConsumer click) {
        LinearLayout row=pair(parent);
        for(int index=0;index<2;index++){
            final int side=index;
            boolean active=playing==side;
            Button control=side(row,(active?"Playing ":"Hear ")+(side==0?"A":"B"),active,()->click.accept(side));
            control.setMinHeight(dp(parent.getContext(),72));
            if(active)LabStyle.tab(control,true);
            control.setEnabled(enabled && !active);
        }
    }

    private static int dp(Context context,int value) {
        return Math.round(value*context.getResources().getDisplayMetrics().density);
    }
}
