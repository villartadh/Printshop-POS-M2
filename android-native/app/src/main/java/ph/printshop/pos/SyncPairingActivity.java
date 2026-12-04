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
 * no saved credentials, discovery or background reconnect; stock send requires explicit review. */
public final class SyncPairingActivity extends Activity {
    private final SyncOutboxStore.ActiveSession active=new SyncOutboxStore.ActiveSession();
    private final SyncPairingController pairing=new SyncPairingController(active,Instant::now);
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    DesktopSalePanel desktopSale;
    DesktopCollectionPanel desktopCollection;
    private EditText origin,username,password,deviceName;
    private Button review,confirm,cancel,loadInventory,previousItem,nextItem;
    private Button loadCustomers,previousCustomer,nextCustomer,useCustomer;
    private TextView customerDetails,customerBalanceDetails;
    private Button customerBalance;
    private long balanceEpoch;
    private Button createCustomer,reviewCustomer,sendCustomer,closeCustomer;
    private LinearLayout customerPanel;
    private EditText customerName;
    private TextView customerReview;
    private SyncCustomerRequest customerDraft;
    private boolean customerBusy;
    private SyncCustomerPending customerPending;
    private SyncSessionExchange.CustomerRead customerRead;
    private int customerIndex;
    private TextView inventoryDetails,adjustmentDetails,recoveryDetails;
    private Button loadRecovery,sendRecovery,recordConflict;
    private EditText conflictNote;
    private TextView conflictSelection;
    private LinearLayout conflictPanel;
    private int conflictIndex=-1;
    private boolean closingConflict;
    private SyncOutboxStore.RecoveryRead recoveryReview;
    private boolean recoveryLoading;
    private LinearLayout adjustmentPanel;
    private EditText adjustmentDelta,adjustmentReason;
    private Button reviewAdjustment,confirmAdjustment,cancelAdjustment;
    private SyncSessionExchange.InventoryAdjustment draft;
    private boolean saving,saveAttempted;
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
        button(root,"Hosted device pilot",View.generateViewId()).setOnClickListener(v->startActivity(new android.content.Intent(this,HostedPilotActivity.class)));
        label(root,"Enter the HTTPS address supplied by your desktop administrator. Verify the address before sending credentials. Review stock adjustments and save them on this device. Only send reviewed changes when you are ready.",15);
        origin=field(root,"Desktop HTTPS address",R.id.sync_origin,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI,300);
        username=field(root,"Desktop username",R.id.sync_username,InputType.TYPE_CLASS_TEXT,254);
        password=field(root,"Desktop password",R.id.sync_password,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD,128);
        deviceName=field(root,"Device name",R.id.sync_device_name,InputType.TYPE_CLASS_TEXT,128);
        deviceName.setText("Printshop Android");
        status=label(root,"Not connected",16);status.setId(R.id.sync_status);
        review=button(root,"Review connection",R.id.sync_review);
        confirm=button(root,"Confirm and connect",R.id.sync_confirm);confirm.setVisibility(View.GONE);
        cancel=button(root,"Cancel / disconnect",R.id.sync_cancel);
        desktopSale=new DesktopSalePanel(this,root,active,worker);
        loadInventory=button(root,"Load desktop inventory",R.id.sync_inventory_load);loadInventory.setVisibility(View.GONE);
        loadCustomers=button(root,"Load desktop customers",R.id.sync_customer_load);loadCustomers.setVisibility(View.GONE);
        customerDetails=label(root,"",16);customerDetails.setId(R.id.sync_customer_details);customerDetails.setVisibility(View.GONE);
        customerBalance=button(root,"Refresh desktop balance",R.id.sync_customer_balance);customerBalance.setVisibility(View.GONE);
        customerBalanceDetails=label(root,"",16);customerBalanceDetails.setId(R.id.sync_customer_balance_details);customerBalanceDetails.setVisibility(View.GONE);
        customerBalance.setOnClickListener(v->loadCustomerBalance());
        desktopCollection=new DesktopCollectionPanel(this,root,active,worker,()->{
            balanceEpoch++;
            customerBalanceDetails.setText("");customerBalanceDetails.setVisibility(View.GONE);
            customerBalance.setEnabled(true);
        });
        useCustomer=button(root,"Use this customer for desktop checkout",View.generateViewId());useCustomer.setVisibility(View.GONE);
        useCustomer.setOnClickListener(v->{if(customerRead!=null&&pairing.connected())desktopSale.selectCustomer(customerRead.current(Instant.now()).rows.get(customerIndex).id);});
        previousCustomer=button(root,"Previous customer",R.id.sync_customer_previous);previousCustomer.setVisibility(View.GONE);
        nextCustomer=button(root,"Next customer",R.id.sync_customer_next);nextCustomer.setVisibility(View.GONE);
        loadCustomers.setOnClickListener(v->loadCustomers());previousCustomer.setOnClickListener(v->showCustomer(customerIndex-1));nextCustomer.setOnClickListener(v->showCustomer(customerIndex+1));
        customerPending=new SyncCustomerPending(this);
        createCustomer=button(root,"Create / recover desktop customer",R.id.sync_customer_create);createCustomer.setVisibility(View.GONE);
        customerPanel=new LinearLayout(this);customerPanel.setOrientation(LinearLayout.VERTICAL);root.addView(customerPanel);
        customerName=field(customerPanel,"Customer name",R.id.sync_customer_name,InputType.TYPE_CLASS_TEXT,200);
        reviewCustomer=button(customerPanel,"Review customer",R.id.sync_customer_review);
        customerReview=label(customerPanel,"",16);customerReview.setId(R.id.sync_customer_review_text);
        sendCustomer=button(customerPanel,"Save and send reviewed customer",R.id.sync_customer_send);
        closeCustomer=button(customerPanel,"Close customer review",R.id.sync_customer_close);
        customerPanel.setVisibility(View.GONE);
        createCustomer.setOnClickListener(v->openCustomer());
        reviewCustomer.setOnClickListener(v->reviewCustomer());
        sendCustomer.setOnClickListener(v->sendCustomer());
        closeCustomer.setOnClickListener(v->{if(!customerBusy){closeCustomerPanel();}});
        loadRecovery=button(root,"Review unfinished stock changes",R.id.sync_recovery_load);loadRecovery.setVisibility(View.GONE);
        recoveryDetails=label(root,"",16);recoveryDetails.setId(R.id.sync_recovery_details);recoveryDetails.setVisibility(View.GONE);
        sendRecovery=button(root,"Send reviewed waiting changes",R.id.sync_recovery_send);sendRecovery.setVisibility(View.GONE);
        conflictPanel=new LinearLayout(this);conflictPanel.setOrientation(LinearLayout.VERTICAL);root.addView(conflictPanel);
        label(conflictPanel,"Rejected stock change — review on desktop first. Review or closure does not correct stock or resend the original change.",16);
        conflictSelection=label(conflictPanel,"",16);
        conflictNote=field(conflictPanel,"Review note or closure reason",R.id.sync_conflict_note,InputType.TYPE_CLASS_TEXT,500);
        recordConflict=button(conflictPanel,"Record review on this device",R.id.sync_conflict_record);
        recordConflict.setOnClickListener(v->recordConflictReview());conflictPanel.setVisibility(View.GONE);
        sendRecovery.setOnClickListener(w->sendRecovery());
        loadRecovery.setOnClickListener(w->loadRecovery());
        inventoryDetails=label(root,"",16);inventoryDetails.setId(R.id.sync_inventory_details);inventoryDetails.setVisibility(View.GONE);
        previousItem=button(root,"Previous item",R.id.sync_inventory_previous);previousItem.setVisibility(View.GONE);
        nextItem=button(root,"Next item",R.id.sync_inventory_next);nextItem.setVisibility(View.GONE);
        adjustmentPanel=new LinearLayout(this);adjustmentPanel.setOrientation(LinearLayout.VERTICAL);root.addView(adjustmentPanel);
        adjustmentDelta=field(adjustmentPanel,"Stock change (positive to add, negative to remove)",R.id.sync_adjustment_delta,InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_SIGNED|InputType.TYPE_NUMBER_FLAG_DECIMAL,16);
        adjustmentReason=field(adjustmentPanel,"Reason for change",R.id.sync_adjustment_reason,InputType.TYPE_CLASS_TEXT,500);
        reviewAdjustment=button(adjustmentPanel,"Review stock change",R.id.sync_adjustment_review);
        adjustmentDetails=label(adjustmentPanel,"",16);adjustmentDetails.setId(R.id.sync_adjustment_details);
        confirmAdjustment=button(adjustmentPanel,"Save change on this device",R.id.sync_adjustment_confirm);
        cancelAdjustment=button(adjustmentPanel,"Cancel review",R.id.sync_adjustment_cancel);
        reviewAdjustment.setOnClickListener(v->reviewStockChange());
        confirmAdjustment.setOnClickListener(v->saveStockChange());
        cancelAdjustment.setOnClickListener(v->{if(!saving&&!saveAttempted){clearAdjustment();loadInventory.setEnabled(true);loadRecovery.setEnabled(true);showInventoryItem(inventoryIndex);}});
        clearAdjustment();adjustmentPanel.setVisibility(View.GONE);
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
            String problem="Connection failed or canceled.";
            try{pairing.finish(attempt,secret);success=pairing.connected();}
            catch(SyncHttpsTransport.LoginFailure known){problem=known.problem.operatorMessage;}
            catch(java.io.IOException|RuntimeException ignored){/* Never expose server or credential details. */}
            final boolean connected=success;
            final String failureMessage=problem;
            runOnUiThread(()->{
                if(!foreground||epoch!=uiEpoch||isFinishing()||isDestroyed())return;
                boolean valid=connected&&pairing.connected();
                fieldsEnabled(!valid);
                desktopSale.bind(valid?active.get():null);
                desktopCollection.bind(valid?active.get():null);
                status.setText(valid?"Connected — inventory not loaded":failureMessage);
                loadInventory.setVisibility(valid?View.VISIBLE:View.GONE);
                loadCustomers.setVisibility(valid?View.VISIBLE:View.GONE);
                createCustomer.setVisibility(valid&&active.get()!=null&&active.get().canCreateCustomer()?View.VISIBLE:View.GONE);
                loadRecovery.setVisibility(valid?View.VISIBLE:View.GONE);
                if(valid){sessionTimer.removeCallbacks(expiryCheck);sessionTimer.postDelayed(expiryCheck,1000);}
            });
        });
    }
    private void closeCustomerPanel(){
        customerDraft=null;customerBusy=false;
        customerPanel.setVisibility(View.GONE);customerName.setText("");customerReview.setText("");
        createCustomer.setEnabled(true);loadCustomers.setEnabled(true);loadInventory.setEnabled(true);loadRecovery.setEnabled(true);
    }
    private void openCustomer(){
        if(!foreground||!pairing.connected()||saving||draft!=null||recoveryLoading||!loadInventory.isEnabled())return;
        clearInventory();clearRecovery();
        try{
            synchronized(active){
                var session=active.get();
                if(session==null||!session.canCreateCustomer()||!Instant.now().isBefore(session.expires))throw SyncCustomerRequest.invalid();
                customerDraft=customerPending.read(session);
            }
            customerPanel.setVisibility(View.VISIBLE);
            createCustomer.setEnabled(false);loadCustomers.setEnabled(false);loadInventory.setEnabled(false);loadRecovery.setEnabled(false);
            customerName.setEnabled(customerDraft==null);reviewCustomer.setVisibility(customerDraft==null?View.VISIBLE:View.GONE);
            sendCustomer.setVisibility(customerDraft==null?View.GONE:View.VISIBLE);sendCustomer.setEnabled(true);closeCustomer.setEnabled(true);
            customerName.setText(customerDraft==null?"":customerDraft.name);
            customerReview.setText(customerDraft==null?"Enter a regular customer name. No contact details or balances are sent.":"Unfinished request: "+customerDraft.name+" — review and retry the same request.");
        }catch(RuntimeException e){closeCustomerPanel();status.setText("Customer request unavailable. Reconnect before attempting again.");}
    }
    private void reviewCustomer(){
        if(!foreground||!pairing.connected()||customerBusy||customerDraft!=null)return;
        try{
            customerDraft=SyncCustomerRequest.review(customerName.getText().toString());
            customerName.setEnabled(false);reviewCustomer.setVisibility(View.GONE);sendCustomer.setVisibility(View.VISIBLE);
            customerReview.setText("Review: "+customerDraft.name+" — regular customer, zero opening balance.");
        }catch(RuntimeException e){customerReview.setText("Enter a valid customer name.");}
    }
    private void sendCustomer(){
        if(customerBusy||customerDraft==null||!foreground||!pairing.connected())return;
        final var request=customerDraft;
        final SyncSessionExchange.Session session;final long generation;
        synchronized(active){
            session=active.get();generation=active.epoch();
            if(session==null||!Instant.now().isBefore(session.expires))return;
        }
        customerBusy=true;sendCustomer.setEnabled(false);closeCustomer.setEnabled(false);
        long epoch=++uiEpoch;status.setText("Saving reviewed customer request…");
        worker.execute(()->{
            String customerId=null;
            try{
                synchronized(active){
                    if(active.match(session,generation)==null||!Instant.now().isBefore(session.expires))throw SyncCustomerRequest.invalid();
                    var saved=customerPending.read(session);
                    if(saved==null)customerPending.save(session,request);
                    else if(!saved.id.equals(request.id)||!saved.name.equals(request.name))throw SyncCustomerRequest.invalid();
                }
                String accepted=SyncSessionExchange.createCustomer(active,session,generation,Instant::now,request,SyncHttpsTransport::createCustomer);
                synchronized(active){
                    if(active.match(session,generation)==null||!Instant.now().isBefore(session.expires))throw SyncCustomerRequest.invalid();
                    customerPending.finish(session,request);customerId=accepted;
                }
            }catch(java.io.IOException|RuntimeException ignored){}
            final String result=customerId;
            runOnUiThread(()->{
                if(!foreground||epoch!=uiEpoch||isFinishing()||isDestroyed())return;
                if(!pairing.connected()){cancelConnection();return;}
                customerBusy=false;
                if(result==null){
                    sendCustomer.setEnabled(true);closeCustomer.setEnabled(true);
                    status.setText("Customer not confirmed. Retry this same request; do not create another.");
                }else{
                    closeCustomerPanel();status.setText("Customer created on desktop. Load customers to see the shared directory.");
                }
            });
        });
    }
    private void clearCustomers(){
        clearCustomerBalance();if(customerBalance!=null)customerBalance.setVisibility(View.GONE);
        customerRead=null;customerIndex=0;if(useCustomer!=null)useCustomer.setVisibility(View.GONE);
        if(customerDetails!=null){customerDetails.setText("");customerDetails.setVisibility(View.GONE);previousCustomer.setVisibility(View.GONE);nextCustomer.setVisibility(View.GONE);loadCustomers.setEnabled(true);}
    }
    private void loadCustomers(){
        if(saving||draft!=null||recoveryLoading||!loadInventory.isEnabled())return;
        if(!foreground||!pairing.connected()){cancelConnection();return;}
        clearInventory();clearRecovery();clearCustomers();loadCustomers.setEnabled(false);loadInventory.setEnabled(false);loadRecovery.setEnabled(false);
        final long epoch=++uiEpoch;status.setText("Loading desktop customer directory…");
        worker.execute(()->{
            SyncSessionExchange.CustomerRead result=null;
            try{result=SyncSessionExchange.customers(active,Instant::now,SyncHttpsTransport::customers);}
            catch(java.io.IOException|RuntimeException ignored){}
            final SyncSessionExchange.CustomerRead read=result;
            runOnUiThread(()->{
                if(!foreground||epoch!=uiEpoch||isFinishing()||isDestroyed())return;
                if(!pairing.connected()){cancelConnection();return;}
                loadCustomers.setEnabled(true);loadInventory.setEnabled(true);loadRecovery.setEnabled(true);
                if(read==null){status.setText("Customer directory unavailable — try again.");return;}
                customerRead=read;showCustomer(0);
            });
        });
    }
    private void showCustomer(int index){
        if(customerRead==null)return;
        try{
            var rows=customerRead.current(Instant.now()).rows;
            clearCustomerBalance();
            customerIndex=Math.max(0,Math.min(index,rows.size()-1));customerDetails.setVisibility(View.VISIBLE);
            customerBalance.setVisibility(!rows.isEmpty()&&active.get()!=null&&active.get().canCreateCustomer()?View.VISIBLE:View.GONE);
            status.setText("Desktop customer directory · read only");
            if(rows.isEmpty())customerDetails.setText("No customers.");
            else{var c=rows.get(customerIndex);customerDetails.setText(c.name+"\nServer ID: "+c.id+"\n"+(customerIndex+1)+" / "+rows.size());}
            useCustomer.setVisibility(rows.isEmpty()?View.GONE:View.VISIBLE);
            previousCustomer.setVisibility(customerIndex>0?View.VISIBLE:View.GONE);nextCustomer.setVisibility(customerIndex+1<rows.size()?View.VISIBLE:View.GONE);
        }catch(RuntimeException ex){clearCustomers();status.setText("Session changed — reconnect.");}
    }
    private void clearCustomerBalance(){
        balanceEpoch++;
        if(desktopCollection!=null)desktopCollection.clearSelection();
        if(customerBalanceDetails!=null){customerBalanceDetails.setText("");customerBalanceDetails.setVisibility(View.GONE);}
        if(customerBalance!=null)customerBalance.setEnabled(true);
    }
    private void loadCustomerBalance(){
        if(!foreground||!pairing.connected()||customerRead==null||!customerBalance.isEnabled())return;
        final var session=active.get();
        if(session==null||!session.canCreateCustomer())return;
        final String id,name;
        try{var selected=customerRead.current(Instant.now()).rows.get(customerIndex);id=selected.id;name=selected.name;}
        catch(RuntimeException e){clearCustomers();return;}
        final long request=++balanceEpoch,generation=active.epoch();
        desktopCollection.clearSelection();
        customerBalance.setEnabled(false);customerBalanceDetails.setText("Checking desktop balance…");customerBalanceDetails.setVisibility(View.VISIBLE);
        worker.execute(()->{
            Long amount=null;
            try{
                byte[] raw=SyncSessionExchange.cashierExchange(active,session,generation,new byte[0],
                    (server,bearer,ignored)->SyncHttpsTransport.customerReceivable(server,bearer,id));
                var response=new org.json.JSONObject(new String(raw,java.nio.charset.StandardCharsets.UTF_8));
                Object value=response.get("outstandingCentavos");
                if(response.length()==3&&session.owner.equals(response.get("ownerId"))&&id.equals(response.get("customerId"))&&
                    (value instanceof Integer||value instanceof Long)){
                    long whole=((Number)value).longValue();
                    if(whole>=0&&whole<=100000000000L)amount=whole;
                }
            }catch(java.io.IOException|org.json.JSONException|RuntimeException ignored){}
            final Long result=amount;
            runOnUiThread(()->{
                if(!foreground||isFinishing()||isDestroyed()||request!=balanceEpoch)return;
                if(!pairing.connected()||active.match(session,generation)!=session){clearCustomers();return;}
                customerBalance.setEnabled(true);
                customerBalanceDetails.setText(result==null?"Desktop balance unavailable — try again.":"Outstanding on desktop: PHP "+
                    java.math.BigDecimal.valueOf(result,2).toPlainString());
                desktopCollection.select(id,name,result);
            });
        });
    }
    private void loadInventory(){
        if(saving||draft!=null||recoveryLoading)return;
        if(!foreground||!pairing.connected()){cancelConnection();return;}
        clearInventory();clearRecovery();loadInventory.setEnabled(false);loadRecovery.setEnabled(false);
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
                loadInventory.setEnabled(true);loadRecovery.setEnabled(true);
                if(read==null){status.setText("Inventory unavailable — try again.");return;}
                inventoryRead=read;
                showInventoryItem(0);
            });
        });
    }
    private void clearRecovery(){
        recoveryLoading=false;recoveryReview=null;conflictIndex=-1;closingConflict=false;
        if(conflictPanel!=null){conflictPanel.setVisibility(View.GONE);conflictNote.setText("");conflictSelection.setText("");conflictNote.setEnabled(true);recordConflict.setEnabled(true);}
        if(sendRecovery!=null){sendRecovery.setVisibility(View.GONE);sendRecovery.setEnabled(true);}
        if(recoveryDetails!=null){recoveryDetails.setText("");recoveryDetails.setVisibility(View.GONE);loadRecovery.setEnabled(true);}
    }
    private void loadRecovery(){
        if(saving||draft!=null||recoveryLoading)return;
        if(!foreground||!pairing.connected()){cancelConnection();return;}
        clearInventory();clearRecovery();recoveryLoading=true;
        loadRecovery.setEnabled(false);loadInventory.setEnabled(false);
        final long epoch=++uiEpoch;status.setText("Reading unfinished stock changes…");
        worker.execute(()->{
            SyncOutboxStore.RecoveryRead result=null;
            try(CatalogStore catalog=new CatalogStore(this)){
                result=new SyncOutboxStore(catalog.getReadableDatabase()).recovery(active,Instant::now);
            }catch(RuntimeException ignored){result=null;}
            final var read=result;
            runOnUiThread(()->{
                if(!foreground||epoch!=uiEpoch||isFinishing()||isDestroyed())return;
                if(!pairing.connected()){cancelConnection();return;}
                recoveryLoading=false;loadRecovery.setEnabled(true);loadInventory.setEnabled(true);
                if(read==null){status.setText("Unfinished changes unavailable — try again.");return;}
                try{
                    var rows=read.current(Instant.now());
                    StringBuilder details=new StringBuilder();
                    if(rows.isEmpty())details.append("No unfinished stock changes for this desktop account.");
                    for(var entry:rows){
                        var row=entry.adjustment;
                        if(details.length()>0)details.append("\n\n");
                        details.append("pending".equals(entry.state)?"Waiting to send":entry.reviewNote==null?"Needs attention — not reviewed":"Review recorded — still rejected")
                            .append("\nItem ID: ").append(row.itemId).append("\nChange: ").append(quantity(row.hundredths))
                            .append("\nReason: ").append(row.note).append("\nRecorded: ").append(row.occurredAt)
                            .append("\nReference: ").append(row.identity.id);
                        if(entry.reviewNote!=null)details.append("\nReview note: ").append(entry.reviewNote).append("\nReviewed: ").append(entry.reviewedAt);
                    }
                    if(read.more)details.append("\n\nMore unfinished changes exist; contact your desktop administrator.");
                    recoveryDetails.setText(details.toString());recoveryDetails.setVisibility(View.VISIBLE);
                    long pending=rows.stream().filter(entry->"pending".equals(entry.state)).count();
                    recoveryReview=read;
                    for(int i=0;i<rows.size();i++)if("conflict".equals(rows.get(i).state)){conflictIndex=i;closingConflict=rows.get(i).reviewNote!=null;break;}
                    if(conflictIndex>=0){
                        var selected=rows.get(conflictIndex).adjustment;
                        conflictSelection.setText((closingConflict?"Close rejected request for item ":"Reviewing item ")+selected.itemId+" — change "+quantity(selected.hundredths)+"\nReference: "+selected.identity.id+(closingConflict?"\nOnly discard after checking desktop stock. Any new change requires fresh inventory.":""));
                        recordConflict.setText(closingConflict?"Confirm closure — keep history":"Record review on this device");
                        conflictPanel.setVisibility(View.VISIBLE);
                    }
                    if(!read.more&&pending>0){
                        sendRecovery.setText("Send "+pending+" reviewed waiting change(s) to desktop");
                        sendRecovery.setVisibility(View.VISIBLE);
                    }
                    status.setText("Review the waiting changes. Changes needing attention will not be sent.");
                }catch(IllegalArgumentException|IllegalStateException e){cancelConnection();}
            });
        });
    }
    private void recordConflictReview(){
        if(!foreground||saving||draft!=null||recoveryLoading||recoveryReview==null||conflictIndex<0)return;
        if(!pairing.connected()){cancelConnection();return;}
        final var reviewed=recoveryReview;final int index=conflictIndex;final boolean close=closingConflict;
        final String note=conflictNote.getText().toString().trim();
        if(note.isEmpty()){status.setText(close?"Enter a reason for discarding the rejected request.":"Enter a review note first.");return;}
        try{reviewed.current(Instant.now());}catch(RuntimeException e){cancelConnection();return;}
        final long epoch=++uiEpoch;recoveryLoading=true;
        conflictNote.setEnabled(false);recordConflict.setEnabled(false);sendRecovery.setEnabled(false);
        loadRecovery.setEnabled(false);loadInventory.setEnabled(false);
        status.setText(close?"Discarding rejected request…":"Recording review on this device…");
        worker.execute(()->{
            boolean saved=false;
            try(CatalogStore catalog=new CatalogStore(this)){
                var store=new SyncOutboxStore(catalog.getWritableDatabase());
                if(close)store.abandonConflict(active,reviewed,index,note,Instant::now);
                else store.recordConflictReview(active,reviewed,index,note,Instant::now);
                saved=true;
            }catch(RuntimeException ignored){/* Preserve original conflict; do not expose account details. */}
            final boolean result=saved;
            runOnUiThread(()->{
                if(!foreground||epoch!=uiEpoch||isFinishing()||isDestroyed())return;
                if(!pairing.connected()){cancelConnection();return;}
                clearRecovery();loadInventory.setEnabled(true);
                status.setText(result?(close?"Rejected request closed without sending; history retained. Reload desktop inventory before making a new change.":"Review recorded. Reload unfinished changes to review or discard the original request."):"Action not confirmed. Reload unfinished changes before trying again.");
            });
        });
    }
    private void sendRecovery(){
        if(!foreground||saving||draft!=null||recoveryLoading||recoveryReview==null)return;
        if(!pairing.connected()){cancelConnection();return;}
        final var reviewed=recoveryReview;
        try{reviewed.current(Instant.now());}catch(RuntimeException e){cancelConnection();return;}
        final long epoch=++uiEpoch;recoveryLoading=true;recoveryReview=null;
        conflictPanel.setVisibility(View.GONE);conflictNote.setText("");conflictIndex=-1;
        sendRecovery.setVisibility(View.GONE);loadRecovery.setEnabled(false);loadInventory.setEnabled(false);
        status.setText("Sending reviewed changes…");
        worker.execute(()->{
            boolean completed=false;
            try(CatalogStore catalog=new CatalogStore(this)){
                new SyncOutboxStore(catalog.getWritableDatabase()).synchronizeReviewed(active,reviewed,Instant::now,SyncHttpsTransport::post);
                completed=true;
            }catch(java.io.IOException|RuntimeException ignored){/* No server, bearer or exception details. */}
            final boolean result=completed;
            runOnUiThread(()->{
                if(!foreground||epoch!=uiEpoch||isFinishing()||isDestroyed())return;
                if(!pairing.connected()){cancelConnection();return;}
                clearRecovery();loadInventory.setEnabled(true);
                status.setText(result?"Desktop response recorded. Review unfinished changes again.":"Send not confirmed. Review unfinished changes again and retry only the original changes.");
            });
        });
    }
    private void clearInventory(){
        clearCustomers();
        inventoryRead=null;inventoryIndex=0;
        if(adjustmentPanel!=null){clearAdjustment();adjustmentPanel.setVisibility(View.GONE);}
        if(inventoryDetails!=null){
            inventoryDetails.setText("");inventoryDetails.setVisibility(View.GONE);
            previousItem.setVisibility(View.GONE);nextItem.setVisibility(View.GONE);
            loadInventory.setEnabled(true);
        }
    }
    private void showInventoryItem(int index){
        if(!foreground||inventoryRead==null||draft!=null||saving)return;
        try{
            var snapshot=inventoryRead.current(Instant.now());
            int count=snapshot.items.size();
            if(count==0){
                inventoryDetails.setText("No active desktop inventory items.");
                inventoryDetails.setVisibility(View.VISIBLE);
                status.setText("Desktop inventory loaded — no items");return;
            }
            if(index<0||index>=count)return;
            clearAdjustment();inventoryIndex=index;
            var item=snapshot.items.get(index);
            inventoryDetails.setText("Item "+(index+1)+" of "+count+"\n"+item.name+"\nID: "+item.id+
                "\nOn hand: "+quantity(item.onHandHundredths)+" "+item.unit+
                "\nReserved: "+quantity(item.reservedHundredths)+" "+item.unit+
                "\nAvailable: "+quantity(item.availableHundredths())+" "+item.unit);
            inventoryDetails.setVisibility(View.VISIBLE);
            previousItem.setVisibility(View.VISIBLE);previousItem.setEnabled(index>0);
            nextItem.setVisibility(View.VISIBLE);nextItem.setEnabled(index+1<count);
            adjustmentPanel.setVisibility(View.VISIBLE);
            status.setText("Desktop inventory loaded — review a stock change below");
        }catch(IllegalArgumentException e){cancelConnection();status.setText("Session ended — reconnect to view inventory.");}
    }
    private void clearAdjustment(){
        draft=null;saving=false;saveAttempted=false;
        adjustmentDelta.setText("");adjustmentReason.setText("");
        adjustmentDelta.setEnabled(true);adjustmentReason.setEnabled(true);
        reviewAdjustment.setEnabled(true);reviewAdjustment.setVisibility(View.VISIBLE);
        adjustmentDetails.setText("");adjustmentDetails.setVisibility(View.GONE);
        confirmAdjustment.setText("Save change on this device");confirmAdjustment.setVisibility(View.GONE);confirmAdjustment.setEnabled(true);
        cancelAdjustment.setVisibility(View.GONE);
    }
    private void reviewStockChange(){
        if(!foreground||saving||draft!=null||inventoryRead==null)return;
        try{
            var now=Instant.now();
            var item=inventoryRead.current(now).items.get(inventoryIndex);
            draft=inventoryRead.review(inventoryIndex,adjustmentDelta.getText().toString(),adjustmentReason.getText().toString().trim(),now);
            adjustmentDetails.setText("Review: "+item.name+" (ID: "+item.id+")\nChange: "+quantity(draft.row.hundredths)+" "+item.unit+
                "\nReason: "+draft.row.note+"\nThis saves a pending change only. Desktop stock will not change yet.");
            adjustmentDelta.setEnabled(false);adjustmentReason.setEnabled(false);
            reviewAdjustment.setVisibility(View.GONE);adjustmentDetails.setVisibility(View.VISIBLE);
            confirmAdjustment.setVisibility(View.VISIBLE);cancelAdjustment.setVisibility(View.VISIBLE);
            previousItem.setEnabled(false);nextItem.setEnabled(false);loadInventory.setEnabled(false);loadRecovery.setEnabled(false);
            status.setText("Review the stock change before saving.");
        }catch(IllegalArgumentException ex){
            if(!pairing.connected()){cancelConnection();return;}
            status.setText("Enter a valid stock change and reason. Check the available quantity.");
        }
    }
    private void saveStockChange(){
        if(!foreground||saving||draft==null)return;
        final var reviewed=draft;
        final long epoch=++uiEpoch;
        saving=true;saveAttempted=true;confirmAdjustment.setEnabled(false);cancelAdjustment.setVisibility(View.GONE);
        status.setText("Saving stock change on this device…");
        worker.execute(()->{
            boolean saved=false;
            try(CatalogStore catalog=new CatalogStore(this)){
                new SyncOutboxStore(catalog.getWritableDatabase()).enqueueReviewed(active,reviewed,Instant::now);
                saved=true;
            }catch(RuntimeException ignored){/* Retain exact draft for uncertain save or retry; no details exposed. */}
            final boolean success=saved;
            runOnUiThread(()->{
                if(!foreground||epoch!=uiEpoch||isFinishing()||isDestroyed())return;
                if(!pairing.connected()){cancelConnection();return;}
                saving=false;
                if(success){
                    clearInventory();loadRecovery.setEnabled(true);
                    status.setText("Stock change saved on this device — not sent to desktop.");
                }else{
                    confirmAdjustment.setText("Retry saving this same change");confirmAdjustment.setEnabled(true);
                    status.setText("Unable to confirm save. An earlier change may need review. Retry only this same change or disconnect.");
                }
            });
        });
    }
    private static String quantity(long hundredths){
        return java.math.BigDecimal.valueOf(hundredths,2).toPlainString();
    }
    private void cancelConnection(){
        if(desktopSale!=null)desktopSale.bind(null);
        if(desktopCollection!=null)desktopCollection.bind(null);
        ++uiEpoch;pairing.disconnect();reviewedOrigin=null;
        sessionTimer.removeCallbacks(expiryCheck);clearInventory();clearRecovery();
        if(customerPanel!=null){closeCustomerPanel();createCustomer.setVisibility(View.GONE);}
        if(loadRecovery!=null)loadRecovery.setVisibility(View.GONE);
        if(loadInventory!=null)loadInventory.setVisibility(View.GONE);
        if(loadCustomers!=null)loadCustomers.setVisibility(View.GONE);
        if(password!=null){password.setText("");confirm.setVisibility(View.GONE);fieldsEnabled(true);status.setText("Not connected");}
    }
    @Override protected void onResume(){super.onResume();foreground=true;}
    @Override protected void onPause(){foreground=false;cancelConnection();super.onPause();}
    @Override protected void onDestroy(){cancelConnection();worker.shutdownNow();super.onDestroy();}
}
