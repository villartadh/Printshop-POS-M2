package ph.printshop.pos;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Explicit native pairing. A connection is scoped to this foreground screen;
 * no saved credentials, discovery, background reconnect or inventory mutation. */
public final class SyncPairingActivity extends Activity {
    private final SyncOutboxStore.ActiveSession active=new SyncOutboxStore.ActiveSession();
    private final SyncPairingController pairing=new SyncPairingController(active,Instant::now);
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private EditText origin,username,password,deviceName;
    private Button review,confirm,cancel,loadInventory,previousItem,nextItem;
    private TextView inventoryDetails;
    private SyncSessionExchange.InventoryRead inventoryRead;
    private int inventoryIndex;
    private final Handler sessionTimer=new Handler(Looper.getMainLooper());
    private final Runnable expiryCheck=new Runnable(){public void run(){
        if(!foreground)return;
        if(!pairing.connected()){cancelConnection();status.setText("Session ended — reconnect to view inventory.");return;}
        sessionTimer.postDelayed(this,1000);
    }};
    private TextView status;
    private String reviewedOrigin;
    private long uiEpoch;
    private boolean foreground;
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20),dp(16),dp(20),dp(16));root.setBackgroundColor(Color.rgb(247,249,252));
        scroll.addView(root);setContentView(scroll);
        label(root,"Connect to desktop POS",26);
        label(root,"Enter the HTTPS address supplied by your desktop administrator. Verify the address before sending credentials. Inventory is read-only; no adjustments or sales are sent on this screen.",15);
        origin=field(root,"Desktop HTTPS address",R.id.sync_origin,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI,300);
        username=field(root,"Desktop username",R.id.sync_username,InputType.TYPE_CLASS_TEXT,254);
        password=field(root,"Desktop password",R.id.sync_password,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD,128);
        deviceName=field(root,"Device name",R.id.sync_device_name,InputType.TYPE_CLASS_TEXT,128);
        deviceName.setText("Printshop Android");
        status=label(root,"Not connected",16);status.setId(R.id.sync_status);
        review=button(root,"Review connection",R.id.sync_review);
        confirm=button(root,"Confirm and connect",R.id.sync_confirm);confirm.setVisibility(View.GONE);
        cancel=button(root,"Cancel / disconnect",R.id.sync_cancel);
        loadInventory=button(root,"Load desktop inventory",R.id.sync_inventory_load);loadInventory.setVisibility(View.GONE);
        inventoryDetails=label(root,"",16);inventoryDetails.setId(R.id.sync_inventory_details);inventoryDetails.setVisibility(View.GONE);
        previousItem=button(root,"Previous item",R.id.sync_inventory_previous);previousItem.setVisibility(View.GONE);
        nextItem=button(root,"Next item",R.id.sync_inventory_next);nextItem.setVisibility(View.GONE);
        loadInventory.setOnClickListener(v->loadInventory());
        previousItem.setOnClickListener(v->showInventoryItem(inventoryIndex-1));
        nextItem.setOnClickListener(v->showInventoryItem(inventoryIndex+1));
        review.setOnClickListener(v->reviewAddress());
        confirm.setOnClickListener(v->connect());
        cancel.setOnClickListener(v->cancelConnection());
    }
    private TextView label(LinearLayout root,String text,int size){
        TextView t=new TextView(this);t.setText(text);t.setTextSize(size);t.setTextColor(Color.rgb(27,39,58));
        t.setPadding(0,dp(6),0,dp(6));root.addView(t);return t;
    }
    private EditText field(LinearLayout root,String title,int id,int type,int max){
        label(root,title,16).setLabelFor(id);
        EditText e=new EditText(this);e.setId(id);e.setInputType(type);e.setSingleLine(true);
        e.setMinHeight(dp(48));e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        e.setSaveEnabled(false);e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        root.addView(e);return e;
    }
    private Button button(LinearLayout root,String text,int id){
        Button b=new Button(this);b.setId(id);b.setText(text);b.setMinHeight(dp(48));root.addView(b);return b;
    }
    private void fieldsEnabled(boolean enabled){
        origin.setEnabled(enabled);username.setEnabled(enabled);password.setEnabled(enabled);deviceName.setEnabled(enabled);review.setEnabled(enabled);
    }
    private void reviewAddress(){
        try{
            reviewedOrigin=SyncOriginPolicy.parse(origin.getText().toString()).identity();
            if(username.getText().toString().trim().isEmpty()||password.length()==0||deviceName.getText().toString().trim().isEmpty())
                throw new IllegalArgumentException();
            fieldsEnabled(false);confirm.setVisibility(View.VISIBLE);
            status.setText("Verify desktop address: "+reviewedOrigin);
        }catch(IllegalArgumentException e){
            reviewedOrigin=null;password.setText("");status.setText("Enter a valid HTTPS address, username, password and device name.");
        }
    }
    private String deviceId(){
        // Only a random installation ID is persisted, never address, user, password or bearer.
        var prefs=getSharedPreferences("sync_installation",MODE_PRIVATE);
        String id=prefs.getString("device_id",null);
        if(id!=null&&id.matches("[0-9a-f-]{36}"))return id;
        id=UUID.randomUUID().toString();
        if(!prefs.edit().putString("device_id",id).commit())throw new IllegalStateException("Device identity unavailable");
        return id;
    }
    private void connect(){
        if(!foreground||reviewedOrigin==null)return;
        String secret=password.getText().toString();
        password.setText("");
        confirm.setVisibility(View.GONE);
        final SyncPairingController.Attempt attempt;
        try{attempt=pairing.begin(reviewedOrigin,username.getText().toString(),deviceId(),deviceName.getText().toString());}
        catch(RuntimeException e){cancelConnection();status.setText("Connection could not be started.");return;}
        reviewedOrigin=null;
        clearInventory();loadInventory.setVisibility(View.GONE);
        long epoch=++uiEpoch;
        status.setText("Connecting securely…");
        worker.execute(()->{
            boolean success=false;
            try{pairing.finish(attempt,secret);success=pairing.connected();}
            catch(java.io.IOException|RuntimeException ignored){/* Never expose server or credential details. */}
            final boolean connected=success;
            runOnUiThread(()->{
                if(!foreground||epoch!=uiEpoch||isFinishing()||isDestroyed())return;
                boolean valid=connected&&pairing.connected();
                fieldsEnabled(!valid);
                status.setText(valid?"Connected — inventory not loaded":"Connection failed or canceled.");
                loadInventory.setVisibility(valid?View.VISIBLE:View.GONE);
                if(valid){sessionTimer.removeCallbacks(expiryCheck);sessionTimer.postDelayed(expiryCheck,1000);}
            });
        });
    }
    private void loadInventory(){
        if(!foreground||!pairing.connected()){cancelConnection();return;}
        clearInventory();loadInventory.setEnabled(false);
        final long epoch=++uiEpoch;
        status.setText("Loading desktop inventory…");
        worker.execute(()->{
            SyncSessionExchange.InventoryRead result=null;
            try{result=SyncSessionExchange.inventory(active,Instant::now,SyncHttpsTransport::inventory);}
            catch(java.io.IOException|RuntimeException ignored){/* No server or credential details. */}
            final SyncSessionExchange.InventoryRead read=result;
            runOnUiThread(()->{
                if(!foreground||epoch!=uiEpoch||isFinishing()||isDestroyed())return;
                if(!pairing.connected()){cancelConnection();return;}
                loadInventory.setEnabled(true);
                if(read==null){status.setText("Inventory unavailable — try again.");return;}
                inventoryRead=read;
                showInventoryItem(0);
            });
        });
    }
    private void clearInventory(){
        inventoryRead=null;inventoryIndex=0;
        if(inventoryDetails!=null){
            inventoryDetails.setText("");inventoryDetails.setVisibility(View.GONE);
            previousItem.setVisibility(View.GONE);nextItem.setVisibility(View.GONE);
            loadInventory.setEnabled(true);
        }
    }
    private void showInventoryItem(int index){
        if(!foreground||inventoryRead==null)return;
        try{
            var snapshot=inventoryRead.current(Instant.now());
            int count=snapshot.items.size();
            if(count==0){
                inventoryDetails.setText("No active desktop inventory items.");
                inventoryDetails.setVisibility(View.VISIBLE);
                status.setText("Desktop inventory loaded — read-only");return;
            }
            if(index<0||index>=count)return;
            inventoryIndex=index;
            var item=snapshot.items.get(index);
            inventoryDetails.setText("Item "+(index+1)+" of "+count+"\n"+item.name+"\nID: "+item.id+
                "\nOn hand: "+quantity(item.onHandHundredths)+" "+item.unit+
                "\nReserved: "+quantity(item.reservedHundredths)+" "+item.unit+
                "\nAvailable: "+quantity(item.availableHundredths())+" "+item.unit);
            inventoryDetails.setVisibility(View.VISIBLE);
            previousItem.setVisibility(View.VISIBLE);previousItem.setEnabled(index>0);
            nextItem.setVisibility(View.VISIBLE);nextItem.setEnabled(index+1<count);
            status.setText("Desktop inventory loaded — read-only");
        }catch(IllegalArgumentException e){cancelConnection();status.setText("Session ended — reconnect to view inventory.");}
    }
    private static String quantity(long hundredths){
        return java.math.BigDecimal.valueOf(hundredths,2).toPlainString();
    }
    private void cancelConnection(){
        ++uiEpoch;pairing.disconnect();reviewedOrigin=null;
        sessionTimer.removeCallbacks(expiryCheck);clearInventory();
        if(loadInventory!=null)loadInventory.setVisibility(View.GONE);
        if(password!=null){password.setText("");confirm.setVisibility(View.GONE);fieldsEnabled(true);status.setText("Not connected");}
    }
    @Override protected void onResume(){super.onResume();foreground=true;}
    @Override protected void onPause(){foreground=false;cancelConnection();super.onPause();}
    @Override protected void onDestroy(){cancelConnection();worker.shutdownNow();super.onDestroy();}
}
