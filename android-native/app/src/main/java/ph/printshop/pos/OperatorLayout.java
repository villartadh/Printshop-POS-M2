package ph.printshop.pos;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Native operator layout shared by the home, cashier and owner screens. */
final class OperatorLayout {
    private OperatorLayout() {}
    static int dp(Context context,int value){
        return Math.round(value*context.getResources().getDisplayMetrics().density);
    }
    static void touch(View view){view.setMinimumHeight(dp(view.getContext(),48));}
    static void heading(TextView view){if(Build.VERSION.SDK_INT>=28)view.setAccessibilityHeading(true);}
    static void live(TextView view){view.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);}
    static void fieldLabel(LinearLayout parent,EditText field,String text){
        field.setId(View.generateViewId());
        TextView label=new TextView(parent.getContext());
        label.setText(text);label.setTextSize(14);label.setLabelFor(field.getId());
        parent.addView(label);
        touch(field);
    }
    static LinearLayout column(Context context){
        LinearLayout v=new LinearLayout(context);v.setOrientation(LinearLayout.VERTICAL);return v;
    }
    static final class Panes {
        final LinearLayout row,first,second;
        Panes(LinearLayout row,LinearLayout first,LinearLayout second){
            this.row=row;this.first=first;this.second=second;
        }
    }
    static Panes panes(LinearLayout parent){
        Configuration c=parent.getResources().getConfiguration();
        return panes(parent,c.screenWidthDp,c.fontScale);
    }
    // Explicit metrics also let the installed harness measure both phone and tablet layouts.
    static Panes panes(LinearLayout parent,int widthDp,float fontScale){
        Context context=parent.getContext();
        boolean split=widthDp>=720&&fontScale<=1.30f;
        LinearLayout row=column(context),first=column(context),second=column(context);
        row.setOrientation(split?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        parent.addView(row,new LinearLayout.LayoutParams(-1,-2));
        if(split){
            LinearLayout.LayoutParams left=new LinearLayout.LayoutParams(0,-2,1f);
            left.setMarginEnd(dp(context,24));
            row.addView(first,left);
            row.addView(second,new LinearLayout.LayoutParams(0,-2,1f));
        }else{
            row.addView(first,new LinearLayout.LayoutParams(-1,-2));
            LinearLayout.LayoutParams bottom=new LinearLayout.LayoutParams(-1,-2);
            bottom.topMargin=dp(context,12);
            row.addView(second,bottom);
        }
        return new Panes(row,first,second);
    }
}
