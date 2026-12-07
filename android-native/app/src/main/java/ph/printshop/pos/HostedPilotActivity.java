package ph.printshop.pos;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

/** Foreground-only synthetic connectivity screen. No local business writes. */
public final class HostedPilotActivity extends Activity {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private EditText outer,device,id,value;private TextView status;private Button send,read,generate;
    private long epoch;private boolean busy,foreground;
    @Override public void onCreate(Bundle state){
        super.onCreate(state);getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        var scroll=new ScrollView(this);var root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(24,24,24,24);scroll.addView(root);setContentView(scroll);
        text(root,"Hosted device pilot — synthetic only").setTextSize(24);
        text(root,"Private Printshop POS M2 server. No customer or financial records are sent. Credentials remain on this screen only.");
        outer=field(root,"Private Sites access credential",4098,true);
        device=field(root,"Android device credential",64,true);
        id=field(root,"Synthetic mutation ID",36,false);
        value=field(root,"Synthetic value (1–100)",3,false);value.setInputType(InputType.TYPE_CLASS_NUMBER);value.setText("17");
        generate=button(root,"New test ID",()->{id.setText(UUID.randomUUID().toString());status.setText("New synthetic identity");});
        send=button(root,"Send test record",()->submit(true));read=button(root,"Read test record",()->submit(false));
        button(root,"Clear credentials",this::clear);
        status=text(root,"Ready");status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    }
    private TextView text(LinearLayout root,String message){var t=new TextView(this);t.setText(message);t.setTextSize(16);root.addView(t);return t;}
    private EditText field(LinearLayout root,String label,int max,boolean secret){
        var e=new EditText(this);e.setId(View.generateViewId());text(root,label).setLabelFor(e.getId());e.setSingleLine(true);e.setSaveEnabled(false);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        e.setInputType(InputType.TYPE_CLASS_TEXT|(secret?InputType.TYPE_TEXT_VARIATION_PASSWORD:0));root.addView(e);return e;
    }
    private Button button(LinearLayout root,String text,Runnable action){var b=new Button(this);b.setText(text);b.setOnClickListener(v->action.run());root.addView(b);return b;}
    private void lock(boolean on){busy=on;send.setEnabled(!on);read.setEnabled(!on);generate.setEnabled(!on);outer.setEnabled(!on);device.setEnabled(!on);id.setEnabled(!on);value.setEnabled(!on);}
    private void submit(boolean write){
        if(busy||!foreground)return;
        final String o=outer.getText().toString(),d=device.getText().toString(),i=id.getText().toString();final Integer v;
        try{v=write?Integer.parseInt(value.getText().toString()):null;if(o.isEmpty()||d.isEmpty()||!HostedPilotProtocol.validId(i)||v!=null&&(v<1||v>100))throw new IllegalArgumentException();}
        catch(RuntimeException e){status.setText("Enter both credentials, a valid test ID and value.");return;}
        final long ticket=++epoch;lock(true);status.setText("Connecting to private server…");
        worker.execute(()->{String message;try{var result=HostedPilotProtocol.decode(SyncHttpsTransport.hostedPilot(o,d,i,v),i,v);message=result.status+" · ID "+result.id+" · value "+result.value;}
            catch(Exception e){message="Hosted request unavailable or rejected. Keep the original test ID for retry.";}
            final String display=message;runOnUiThread(()->{if(foreground&&ticket==epoch&&!isFinishing()){status.setText(display);lock(false);}});});
    }
    private void clear(){epoch++;outer.setText("");device.setText("");id.setText("");status.setText("Credentials cleared");lock(false);}
    @Override protected void onResume(){super.onResume();foreground=true;}
    @Override protected void onPause(){foreground=false;clear();super.onPause();}
    @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}
}
