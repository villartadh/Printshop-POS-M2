package ph.printshop.pos;

import android.app.Activity;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Authenticated local owner setup, catalog administration and reports. */
public final class OrdinaryOwnerActivity extends Activity {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    // Worker-owned token. Never stored in an Intent, Bundle, preferences or a view.
    private String token;
    private volatile int generation;
    private volatile boolean foreground;
    private boolean kioskStartedHere;
    private LinearLayout root;
    private EditText username,password,repeat,recovery,recoveryRepeat;
    private CheckBox consent;
    private Button action;
    private TextView status;

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    @Override protected void onResume(){
        super.onResume();foreground=true;loadState();
    }
    private boolean current(int ticket){return foreground&&!isFinishing()&&!isDestroyed()&&ticket==generation;}
    private void post(int ticket,Runnable task){runOnUiThread(()->{if(current(ticket))task.run();});}
    private void surface(){
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        int padding=Math.round(20*getResources().getDisplayMetrics().density);
        root.setPadding(padding,padding,padding,padding);scroll.addView(root);setContentView(scroll);
        OperatorLayout.heading(text("Local owner account",24));text("Android preview · local device only · no sales enabled",14);
        username=password=repeat=recovery=recoveryRepeat=null;consent=null;action=null;
        status=text("",16);OperatorLayout.live(status);
    }
    private TextView text(String value,int size){
        TextView view=new TextView(this);view.setText(value);view.setTextSize(size);root.addView(view);return view;
    }
    private EditText field(String hint,boolean secret){
        EditText view=new EditText(this);view.setHint(hint);view.setSingleLine(true);view.setSaveEnabled(false);
        view.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(secret?128:32)});
        view.setInputType(InputType.TYPE_CLASS_TEXT|(secret?InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        if(android.os.Build.VERSION.SDK_INT>=26)view.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        OperatorLayout.fieldLabel(root,view,hint);root.addView(view);return view;
    }
    private Button button(String label,Runnable task){return button(root,label,task);}
    private Button button(LinearLayout parent,String label,Runnable task){
        Button b=new Button(this);b.setText(label);OperatorLayout.touch(b);parent.addView(b);b.setOnClickListener(v->task.run());return b;
    }
    private void loadState(){
        final int ticket=++generation;surface();status.setText("Checking local account…");
        worker.execute(()->{
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                CatalogStore.OrdinaryOwnerState state=store.ordinaryOwnerState();
                post(ticket,()->showForm(state));
            }catch(RuntimeException ex){post(ticket,()->{status.setText("Account unavailable. Close and reopen the app after resolving database recovery.");button("Close",this::finish);});}
        });
    }
    private void showForm(CatalogStore.OrdinaryOwnerState state){
        surface();
        boolean configured=state==CatalogStore.OrdinaryOwnerState.CONFIGURED;
        boolean migration=state==CatalogStore.OrdinaryOwnerState.EXISTING_CATALOG;
        status.setText(configured?"Sign in as the local owner.":migration?
            "Existing catalog detected. Setup requires an encrypted recovery copy. After setup, old unauthenticated editing is disabled.":
            "Create the first local owner. Choose a unique password (12–128 characters).");
        username=field("Owner username",false);password=field("Owner password",true);
        if(!configured){
            repeat=field("Confirm owner password",true);
            if(migration){
                text("Choose a different recovery passphrase. Keep it safe; an encrypted copy is retained privately on this device.",16);
                recovery=field("Recovery passphrase",true);recoveryRepeat=field("Confirm recovery passphrase",true);
            }
            consent=new CheckBox(this);consent.setText(migration?"I confirm owner setup and encrypted pre-setup recovery.":"I confirm first owner account setup.");
            consent.setSaveEnabled(false);root.addView(consent);
        }
        action=button(configured?"Sign in":migration?"Protect existing catalog":"Create owner",()->submit(state));
        if(consent!=null){action.setEnabled(false);consent.setOnCheckedChangeListener((v,checked)->action.setEnabled(checked));}
        button("Close",this::finish);
    }
    private static char[] secret(EditText field){
        if(field==null)return new char[0];
        Editable value=field.getText();char[] chars=new char[value.length()];value.getChars(0,value.length(),chars,0);value.clear();return chars;
    }
    private void clearFields(){
        for(EditText field:new EditText[]{username,password,repeat,recovery,recoveryRepeat})if(field!=null)field.getText().clear();
    }
    private void submit(CatalogStore.OrdinaryOwnerState state){
        boolean configured=state==CatalogStore.OrdinaryOwnerState.CONFIGURED;
        boolean migration=state==CatalogStore.OrdinaryOwnerState.EXISTING_CATALOG;
        if(!foreground||!action.isEnabled()||(!configured&&(consent==null||!consent.isChecked())))return;
        String user=username.getText().toString();
        char[] pass=secret(password),confirmation=secret(repeat),archive=secret(recovery),archiveConfirmation=secret(recoveryRepeat);
        boolean valid=true;
        try{
            CashierSecurity.username(user);
            if(!configured){
                CashierSecurity.validatePassword(pass);
                if(!Arrays.equals(pass,confirmation))throw new IllegalArgumentException();
                if(migration){CashierSecurity.validatePassword(archive);if(!Arrays.equals(archive,archiveConfirmation)||Arrays.equals(pass,archive))throw new IllegalArgumentException();}
            }else if(pass.length==0||pass.length>128)throw new IllegalArgumentException();
        }catch(IllegalArgumentException ex){valid=false;}
        Arrays.fill(confirmation,'\0');Arrays.fill(archiveConfirmation,'\0');
        if(!valid){
            Arrays.fill(pass,'\0');Arrays.fill(archive,'\0');
            status.setText("Check username, password length and matching confirmations; recovery must use a different passphrase.");return;
        }
        final int ticket=++generation;
        action.setEnabled(false);if(consent!=null)consent.setEnabled(false);
        username.setEnabled(false);password.setEnabled(false);
        if(repeat!=null)repeat.setEnabled(false);if(recovery!=null)recovery.setEnabled(false);if(recoveryRepeat!=null)recoveryRepeat.setEnabled(false);
        status.setText(configured?"Signing in…":"Protecting local catalog…");
        worker.execute(()->{
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                if(configured){
                    token=store.signInOrdinaryOwner(user,pass);
                    post(ticket,()->{if(selectedDocument!=null)showDocumentForm();else showSignedIn();});
                }else{
                    if(migration)store.migrateOrdinaryOwner(user,pass,archive,true);else store.bootstrapOrdinaryOwner(user,pass);
                    post(ticket,()->{showForm(CatalogStore.OrdinaryOwnerState.CONFIGURED);status.setText("Owner setup completed. Sign in with your new password.");});
                }
            }catch(RuntimeException ex){post(ticket,()->{showForm(state);status.setText(configured?"Sign in denied. Check credentials or wait before retrying.":"Owner setup could not be completed. Reopen this screen to check account state.");});}
            finally{Arrays.fill(pass,'\0');Arrays.fill(archive,'\0');}
        });
    }
    private void showSignedIn(){
        surface();status.setText("Owner signed in.");
        OperatorLayout.Panes dashboard=OperatorLayout.panes(root);
        TextView setup=new TextView(this);setup.setText("Business setup");setup.setTextSize(18);
        OperatorLayout.heading(setup);dashboard.first.addView(setup);
        button(dashboard.first,"Manage services",()->loadCatalog(CatalogEntry.Kind.SERVICE,false,0,""));
        button(dashboard.first,"Manage materials",()->loadCatalog(CatalogEntry.Kind.MATERIAL,false,0,""));
        button(dashboard.first,"Manage customers",()->loadCustomers(true,"",0,""));
        TextView operations=new TextView(this);operations.setText("Operations");operations.setTextSize(18);
        OperatorLayout.heading(operations);dashboard.second.addView(operations);
        button(dashboard.second,"Add cashier account",this::showCashierSetup);
        button(dashboard.second,"Sales and expenses report",()->loadOrdinaryReport(ReportMath.Period.DAY));
        button(dashboard.second,"Local backups",()->loadBackups(0,""));
        button(dashboard.second,"Managed kiosk",()->showKiosk(null));
        button("Sign out",()->{surface();status.setText("Signing out…");worker.execute(this::revoke);loadState();});
        button("Close",this::finish);
    }
    private void showKiosk(String notice){
        surface();status.setText(notice==null?"Managed kiosk":notice);
        ManagedKiosk.Access state=ManagedKiosk.inspect(this,kioskStartedHere);
        if(state==ManagedKiosk.Access.READY){
            text("This device administrator has allowed POS lock task. Starting restricts navigation outside the POS task.",16);
            button("Start managed kiosk",()->confirmKiosk(true));
        }else if(state==ManagedKiosk.Access.STARTED_HERE){
            text("Managed kiosk is active.",16);
            button("Open cashier in kiosk",()->startActivity(new android.content.Intent(this,OrdinaryCashierActivity.class)));
            button("End managed kiosk",()->confirmKiosk(false));
        }else if(state==ManagedKiosk.Access.MANAGED_ELSEWHERE){
            text("Android is locked by another session. Use the device administrator to exit.",16);
        }else if(state==ManagedKiosk.Access.DEVICE_LOCKED){
            text("Unlock the device before starting managed kiosk.",16);
        }else if(state==ManagedKiosk.Access.SCREEN_PINNED){
            text("Android screen pinning is active. It is not managed kiosk.",16);
        }else{
            text("Unavailable: the device administrator has not allowed this app for managed kiosk.",16);
        }
        button("Owner menu",this::showSignedIn);
    }
    private void confirmKiosk(boolean start){
        String action=start?"Start managed kiosk":"End managed kiosk";
        new android.app.AlertDialog.Builder(this).setTitle(action)
                .setMessage(start?"Keep this device in the POS task? A signed-in owner or device administrator can end it.":
                        "Allow ordinary Android navigation again?")
                .setNegativeButton("Cancel",null).setPositiveButton("Confirm",(dialog,which)->applyKiosk(start)).show();
    }
    private void applyKiosk(boolean start){
        int ticket=++generation;surface();status.setText("Checking owner authorization…");
        worker.execute(()->{
            if(!current(ticket))return;
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                CashierSecurity.requireOwner(store.ordinaryOperator(token).role);
                post(ticket,()->{
                    try{
                        ManagedKiosk.Access before=ManagedKiosk.inspect(this,kioskStartedHere);
                        if(start&&before==ManagedKiosk.Access.READY){startLockTask();kioskStartedHere=true;}
                        else if(!start&&before==ManagedKiosk.Access.STARTED_HERE){stopLockTask();kioskStartedHere=false;}
                        else {showKiosk("Kiosk state changed. No action taken.");return;}
                        ManagedKiosk.Access after=ManagedKiosk.inspect(this,kioskStartedHere);
                        showKiosk(start&&after!=ManagedKiosk.Access.STARTED_HERE?"Android did not confirm managed kiosk.":null);
                    }catch(RuntimeException ex){showKiosk("Android did not allow that kiosk change.");}
                });
            }catch(RuntimeException ex){post(ticket,()->{status.setText("Sign in as owner again to change managed kiosk.");button("Return to sign-in",this::loadState);});}
        });
    }
    private void label(String value){text(value,16);}
    private static String reportMoney(java.math.BigInteger value){return "PHP "+new java.math.BigDecimal(value,2).toPlainString();}
    private void loadOrdinaryReport(ReportMath.Period period){
        int ticket=++generation;surface();status.setText("Loading sales report…");
        worker.execute(()->{
            if(!current(ticket))return;
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                ReportJournal.Report r=store.authorizedOrdinarySalesReport(token,period);
                post(ticket,()->ordinaryReport(period,r,0));
            }catch(RuntimeException ex){post(ticket,()->{surface();status.setText("Report unavailable.");button("Owner menu",this::showSignedIn);});}
        });
    }
    private void ordinaryReport(ReportMath.Period period,ReportJournal.Report r,int offset){
        surface();status.setText("Sales and expenses · "+period.name());
        java.text.SimpleDateFormat date=new java.text.SimpleDateFormat("yyyy-MM-dd",java.util.Locale.ROOT);
        date.setTimeZone(java.util.TimeZone.getTimeZone("Asia/Manila"));
        label(date.format(new java.util.Date(r.range.start))+" to "+date.format(new java.util.Date(r.range.end-1)));
        button("Today",()->loadOrdinaryReport(ReportMath.Period.DAY));button("This week",()->loadOrdinaryReport(ReportMath.Period.WEEK));button("This month",()->loadOrdinaryReport(ReportMath.Period.MONTH));
        ReportMath.Totals t=r.totals;
        label("Gross sales: "+reportMoney(t.gross));label("Net sales: "+reportMoney(t.net())+" (not profit)");
        label("Receipts: "+t.sales);label("Refunds: "+reportMoney(t.refunds));label("Voids: "+reportMoney(t.voids));
        label("Cash collected: "+reportMoney(t.cashCollected()));label("Debt created: "+reportMoney(t.debtCreated));label("Debt collected: "+reportMoney(t.debtCollected));
        label("Expenses: "+reportMoney(t.expenses));label("Other cash in: "+reportMoney(t.cashIn));label("Other cash out: "+reportMoney(t.cashOut));label("Net drawer movement: "+reportMoney(t.movement()));
        label("Closed shifts: "+r.closedShifts+" · Variance: "+reportMoney(r.closedVariance));
        label("Sales by original service name");
        for(int i=offset;i<Math.min(offset+8,r.services.size());i++){ReportJournal.Service service=r.services.get(i);label(service.name+" · "+reportMoney(service.totals.net()));}
        if(offset>0)button("Previous services",()->ordinaryReport(period,r,offset-8));
        if(offset+8<r.services.size())button("Next services",()->ordinaryReport(period,r,offset+8));
        button("Net sales chart",()->ordinaryReportChart(period,r,0));button("Report transactions",()->loadOrdinaryReportEvents(period,r,0));
        button("Refresh report",()->loadOrdinaryReport(period));button("Owner menu",this::showSignedIn);
    }
    private void ordinaryReportChart(ReportMath.Period period,ReportJournal.Report report,int offset){
        surface();status.setText("Net sales chart · "+period.name());
        label("Manila shop time · Negative left, positive right · Same scale on every page.");
        ReportMath.Series series=report.chart;
        java.math.BigInteger max=series.maxAbs();
        label("Scale: "+reportMoney(max)+" · Period net: "+reportMoney(report.totals.net()));
        java.text.SimpleDateFormat date=new java.text.SimpleDateFormat(period==ReportMath.Period.DAY?"HH:mm":"MMM dd, EEE",java.util.Locale.ROOT);
        date.setTimeZone(java.util.TimeZone.getTimeZone("Asia/Manila"));
        for(int i=offset;i<Math.min(offset+8,series.buckets.size());i++){
            ReportMath.Bucket bucket=series.buckets.get(i);
            label(date.format(new java.util.Date(bucket.start))+" · Net "+reportMoney(bucket.totals.net()));
            root.addView(new CashierPreviewActivity.ReportBar(this,ReportMath.bar(bucket.totals.net(),max)),new LinearLayout.LayoutParams(-1,Math.round(20*getResources().getDisplayMetrics().density)));
            label("Gross "+reportMoney(bucket.totals.gross)+" · Refund "+reportMoney(bucket.totals.refunds)+" · Void "+reportMoney(bucket.totals.voids));
        }
        if(offset>0)button("Previous periods",()->ordinaryReportChart(period,report,offset-8));
        if(offset+8<series.buckets.size())button("Next periods",()->ordinaryReportChart(period,report,offset+8));
        button("Back to report",()->ordinaryReport(period,report,0));button("Owner menu",this::showSignedIn);
    }
    private static String reportEventDate(long at){
        java.text.SimpleDateFormat date=new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",java.util.Locale.ROOT);
        date.setTimeZone(java.util.TimeZone.getTimeZone("Asia/Manila"));return date.format(new java.util.Date(at));
    }
    private void loadOrdinaryReportEvents(ReportMath.Period period,ReportJournal.Report report,int offset){
        int ticket=++generation;surface();status.setText("Loading report transactions…");
        worker.execute(()->{
            if(!current(ticket))return;
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                java.util.List<ReportJournal.Event> rows=store.authorizedOrdinaryReportEvents(token,report.range,offset,9);
                post(ticket,()->{
                    surface();status.setText("Report transactions");label("Applied events only · Newest first · Live history; refresh report to reconcile new activity.");
                    if(rows.isEmpty())label("No applied transactions on this page.");
                    for(int i=0;i<Math.min(8,rows.size());i++){
                        ReportJournal.Event event=rows.get(i);
                        label(reportEventDate(event.recordedMs)+" · "+event.kind+" · "+reportMoney(java.math.BigInteger.valueOf(event.amount)));
                        if(event.serviceName!=null)label(event.serviceName);
                        button("Inspect "+event.kind+" "+event.id,()->ordinaryReportEvent(period,report,offset,event));
                    }
                    if(offset>0)button("Previous transactions",()->loadOrdinaryReportEvents(period,report,offset-8));
                    if(rows.size()>8)button("Next transactions",()->loadOrdinaryReportEvents(period,report,offset+8));
                    button("Back to report",()->ordinaryReport(period,report,0));button("Owner menu",this::showSignedIn);
                });
            }catch(RuntimeException ex){post(ticket,()->{surface();status.setText("Transactions unavailable.");button("Owner menu",this::showSignedIn);});}
        });
    }
    private void ordinaryReportEvent(ReportMath.Period period,ReportJournal.Report report,int offset,ReportJournal.Event event){
        surface();status.setText("Original applied transaction");
        label(event.kind+" · "+reportMoney(java.math.BigInteger.valueOf(event.amount)));label("Recorded: "+reportEventDate(event.recordedMs));
        label("Event: "+event.id);label("Shift: "+event.shiftId);label("Operator: "+event.operatorId);
        if(event.receiptId!=null)label("Original receipt: "+event.receiptId);
        if(event.serviceName!=null)label("Original service: "+event.serviceName+" · "+event.serviceId);
        if(event.customerId!=null)label("Customer: "+event.customerId+" · Revision "+event.customerRevision);
        if("CREDIT_SALE".equals(event.kind)){label("Cash paid: "+reportMoney(java.math.BigInteger.valueOf(event.upfrontCash)));label("Original debt: "+reportMoney(java.math.BigInteger.valueOf(event.amount-event.upfrontCash)));}
        if("COLLECTION".equals(event.kind))label("Debt settlement only · Not new sales revenue");
        if(event.reason!=null)label("Reason: "+event.reason);
        if(event.recurringSchedule!=null){label("Recurring expense: "+event.recurringName);label("Schedule: "+event.recurringSchedule+" · Revision "+event.recurringRevision);label("Due: "+event.recurringDue);}
        button("Back to transactions",()->loadOrdinaryReportEvents(period,report,offset));button("Back to report",()->ordinaryReport(period,report,0));button("Owner menu",this::showSignedIn);
    }
    private static final int CUSTOMER_PAGE=10;
    private void loadCustomers(boolean active,String search,int offset,String notice){
        int ticket=++generation;surface();status.setText("Loading protected customers…");
        worker.execute(()->{
            if(!current(ticket))return;
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                java.util.List<CustomerJournal.Customer> rows=store.authorizedOrdinaryCustomers(token,active,search,offset,CUSTOMER_PAGE+1);
                post(ticket,()->showCustomers(active,search,offset,rows,notice));
            }catch(RuntimeException ex){post(ticket,this::catalogUnavailable);}
        });
    }
    private void showCustomers(boolean active,String search,int offset,java.util.List<CustomerJournal.Customer> rows,String notice){
        surface();status.setText(notice.isEmpty()?"Customers · "+(active?"Active":"Archived"):notice);
        button("Owner menu",this::showSignedIn);
        EditText query=catalogField("Customer search",search,80,false);
        button("Search customers",()->loadCustomers(active,query.getText().toString(),0,""));
        button(active?"Show archived customers":"Show active customers",()->loadCustomers(!active,search,0,""));
        if(active)button("Add customer",()->editCustomer(null));
        if(rows.isEmpty())text("No matching customers.",16);
        for(int n=0;n<Math.min(CUSTOMER_PAGE,rows.size());n++){
            CustomerJournal.Customer row=rows.get(n);
            text(row.name+" · revision "+row.revision,16);
            if(active)button("Edit customer "+row.name,()->editCustomer(row));
            button((active?"Archive customer ":"Restore customer ")+row.name,()->confirmCustomerState(row));
            button("History "+row.name,()->loadCustomerHistory(row,0));
        }
        if(offset>0)button("Previous customers",()->loadCustomers(active,search,Math.max(0,offset-CUSTOMER_PAGE),""));
        if(rows.size()>CUSTOMER_PAGE)button("Next customers",()->loadCustomers(active,search,offset+CUSTOMER_PAGE,""));
    }
    private void editCustomer(CustomerJournal.Customer row){
        surface();status.setText(row==null?"Add customer":"Edit customer");
        EditText name=catalogField("Customer name",row==null?"":row.name,80,false);
        EditText contact=catalogField("Customer contact (optional)",row==null?"":row.contact,120,false);
        if(android.os.Build.VERSION.SDK_INT>=26){name.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);contact.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);}
        String id=row==null?java.util.UUID.randomUUID().toString():row.id;
        button("Save customer",()->{
            String n,c;
            try{n=CustomerJournal.text(name.getText().toString(),80,true);c=CustomerJournal.text(contact.getText().toString(),120,false);}
            catch(IllegalArgumentException ex){status.setText("Enter valid customer details.");return;}
            name.getText().clear();contact.getText().clear();
            saveCustomer(id,row==null?0:row.revision,n,c,true,true,"Customer saved.");
        });
        button("Cancel",()->loadCustomers(true,"",0,""));
    }
    private void confirmCustomerState(CustomerJournal.Customer row){
        surface();status.setText((row.active?"Archive ":"Restore ")+row.name+"? History is retained.");
        button(row.active?"Confirm customer archive":"Confirm customer restore",()->saveCustomer(row.id,row.revision,row.name,row.contact,!row.active,row.active,row.active?"Customer archived.":"Customer restored."));
        button("Cancel",()->loadCustomers(row.active,"",0,""));
    }
    private void saveCustomer(String id,long revision,String name,String contact,boolean active,boolean listActive,String notice){
        int ticket=++generation;surface();status.setText("Saving protected customer…");
        worker.execute(()->{
            if(!current(ticket))return;
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                store.saveOrdinaryCustomer(token,id,revision,name,contact,active);
                java.util.List<CustomerJournal.Customer> rows=store.authorizedOrdinaryCustomers(token,listActive,"",0,CUSTOMER_PAGE+1);
                post(ticket,()->showCustomers(listActive,"",0,rows,notice));
            }catch(RuntimeException ex){post(ticket,()->{surface();status.setText("Customer change could not be confirmed. Reload before retrying.");button("Reload customers",()->loadCustomers(listActive,"",0,""));button("Owner menu",this::showSignedIn);});}
        });
    }
    private void loadCustomerHistory(CustomerJournal.Customer row,int offset){
        int ticket=++generation;surface();status.setText("Loading customer history…");
        worker.execute(()->{
            if(!current(ticket))return;
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                java.util.List<CustomerJournal.Customer> rows=store.authorizedOrdinaryCustomerHistory(token,row.id,offset,CUSTOMER_PAGE+1);
                post(ticket,()->{
                    surface();status.setText("Customer revision history");
                    for(int n=0;n<Math.min(CUSTOMER_PAGE,rows.size());n++){
                        CustomerJournal.Customer version=rows.get(n);text("Revision "+version.revision+" · "+version.name+" · "+(version.active?"Active":"Archived"),16);
                    }
                    if(offset>0)button("Previous revisions",()->loadCustomerHistory(row,offset-CUSTOMER_PAGE));
                    if(rows.size()>CUSTOMER_PAGE)button("Next revisions",()->loadCustomerHistory(row,offset+CUSTOMER_PAGE));
                    button("Back to customers",()->loadCustomers(row.active,"",0,""));
                });
            }catch(RuntimeException ex){post(ticket,this::catalogUnavailable);}
        });
    }
    private void showCashierSetup(){
        surface();status.setText("Create a local cashier account");
        text("Cashiers can operate their own shifts. Owner management remains restricted.",16);
        username=field("Cashier username",false);
        password=field("Cashier password",true);repeat=field("Confirm cashier password",true);
        consent=new CheckBox(this);consent.setText("I authorize creation of this cashier account.");consent.setSaveEnabled(false);root.addView(consent);
        action=button("Create cashier",this::submitCashierSetup);action.setEnabled(false);
        consent.setOnCheckedChangeListener((v,checked)->action.setEnabled(checked));
        button("Cancel",()->{clearFields();showSignedIn();});
    }
    private void submitCashierSetup(){
        if(!foreground||action==null||!action.isEnabled()||consent==null||!consent.isChecked())return;
        String user=username.getText().toString();char[] pass=secret(password),confirmation=secret(repeat);
        boolean valid=true;
        try{CashierSecurity.username(user);CashierSecurity.validatePassword(pass);if(!Arrays.equals(pass,confirmation))valid=false;}
        catch(IllegalArgumentException ex){valid=false;}
        finally{Arrays.fill(confirmation,(char)0);}
        if(!valid){Arrays.fill(pass,(char)0);status.setText("Check cashier username, password length and matching confirmations.");return;}
        int ticket=++generation;clearFields();surface();status.setText("Creating protected cashier account…");
        worker.execute(()->{
            try{
                if(!foreground||ticket!=generation)return;
                try(CatalogStore store=new CatalogStore(getApplicationContext())){
                    store.createOrdinaryCashier(token,user,pass);
                    post(ticket,()->{showSignedIn();status.setText("Cashier account created.");});
                }
            }catch(RuntimeException ex){post(ticket,()->{surface();status.setText("Cashier creation could not be confirmed. Check account state before trying again.");button("Owner menu",this::showSignedIn);});}
            finally{Arrays.fill(pass,(char)0);}
        });
    }
    private static final int EXPORT_DOCUMENT=8121, REVIEW_DOCUMENT=8122;
    private android.net.Uri selectedDocument;
    private boolean exportDocument;
    private void chooseDocument(boolean export){
        selectedDocument=null;
        android.content.Intent picker=new android.content.Intent(export?android.content.Intent.ACTION_CREATE_DOCUMENT:android.content.Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("application/octet-stream");
        if(export)picker.putExtra(android.content.Intent.EXTRA_TITLE,"printshop-"+java.util.UUID.randomUUID()+".psbak");
        // Revoke before handing control to an external provider, including
        // launch failures or activities that do not emit a separate pause.
        clearFields();worker.execute(this::revoke);loadState();
        try{startActivityForResult(picker,export?EXPORT_DOCUMENT:REVIEW_DOCUMENT);}
        catch(RuntimeException ex){selectedDocument=null;}
    }
    @Override protected void onActivityResult(int request,int result,android.content.Intent data){
        super.onActivityResult(request,result,data);
        if(request!=EXPORT_DOCUMENT&&request!=REVIEW_DOCUMENT)return;
        selectedDocument=result==RESULT_OK&&data!=null?data.getData():null;
        exportDocument=request==EXPORT_DOCUMENT;
        // Also revoke for a picker which returns without a separate pause callback.
        worker.execute(this::revoke);
        if(foreground)loadState();
    }
    private void showDocumentForm(){
        android.net.Uri target=selectedDocument;boolean export=exportDocument;
        surface();status.setText(export?"Export encrypted backup":"Inspect selected encrypted backup");
        text(export?"Create a fresh encrypted snapshot at the selected destination. Only ciphertext leaves this app.":"Read-only inspection. The active database will not be replaced.",16);
        recovery=field("Backup passphrase",true);
        if(export)recoveryRepeat=field("Confirm backup passphrase",true);
        button(export?"Export and verify":"Inspect selected backup",()->{
            char[] pass=secret(recovery),repeat=secret(recoveryRepeat);
            boolean valid=true;
            try{CashierSecurity.validatePassword(pass);if(export&&!Arrays.equals(pass,repeat))valid=false;}
            catch(IllegalArgumentException ex){valid=false;}
            finally{Arrays.fill(repeat,(char)0);}
            if(!valid){Arrays.fill(pass,(char)0);status.setText("Check passphrase length and confirmation.");return;}
            selectedDocument=null;
            int ticket=++generation;surface();status.setText("Verifying encrypted document…");
            worker.execute(()->{
                byte[] archive=null;
                try{
                    if(!foreground||ticket!=generation)return;
                    try(CatalogStore store=new CatalogStore(getApplicationContext())){
                        if(export){
                            archive=store.encryptedOrdinaryBackup(token,pass);
                            store.reviewEncryptedOrdinaryBackup(token,archive,pass);
                            if(!foreground||ticket!=generation)return;
                            try(java.io.OutputStream out=getContentResolver().openOutputStream(target,"wt")){BackupFileTransfer.write(out,archive);}
                            try(java.io.InputStream in=getContentResolver().openInputStream(target)){BackupFileTransfer.verify(in,archive);}
                            post(ticket,()->loadBackups(0,"Encrypted backup exported and verified."));
                        }else{
                            try(java.io.InputStream in=getContentResolver().openInputStream(target)){archive=BackupFileTransfer.read(in);}
                            NativeBackupSnapshot.Review review=store.reviewEncryptedOrdinaryBackup(token,archive,pass);
                            boolean ready;
                            try{store.checkOrdinaryRestoreReadiness(token,archive,pass);ready=true;}
                            catch(IllegalArgumentException|IllegalStateException blocked){ready=false;}
                            final boolean advisoryReady=ready;
                            final byte[] reviewedDigest=sha256(archive);
                            post(ticket,()->{
                                surface();status.setText("Selected backup verified. Live data unchanged.");
                                text("Schema: "+review.schema+" · Sales: "+review.sales+" · Pending operations: "+review.pendingOperations,16);
                                text("Current open shifts: "+review.currentOpenShifts+" · Pending operations: "+review.currentPendingOperations,16);
                                text(advisoryReady?"Restore readiness: preliminary checks passed.":"Restore readiness: blocked by unresolved operations, account security or synchronization history.",16);
                                text("Read-only advisory result. Exclusive stopped-database checks and explicit consent are still required. No data was replaced.",14);
                                if(advisoryReady)button("Prepare reviewed restore",()->showRestoreForm(target,reviewedDigest));
                                button("Back to backups",()->loadBackups(0,""));
                            });
                        }
                    }
                }catch(java.io.IOException|RuntimeException ex){post(ticket,()->{
                    surface();status.setText("Document could not be verified. Keep original data and discard any incomplete export.");
                    button("Back to backups",()->loadBackups(0,""));
                });}
                finally{if(archive!=null)Arrays.fill(archive,(byte)0);Arrays.fill(pass,(char)0);}
            });
        });
        button("Cancel",()->{selectedDocument=null;loadBackups(0,"");});
    }
    private static byte[] sha256(byte[] bytes){
        try{return java.security.MessageDigest.getInstance("SHA-256").digest(bytes);}
        catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
    private void showRestoreForm(android.net.Uri source,byte[] digest){
        surface();status.setText("Confirm reviewed database restoration");
        text("This replaces the current local database with the reviewed backup. A verified encrypted recovery copy is retained first. Keep both passphrases safe. Sign in again after restoration.",16);
        password=field("Owner password",true);
        repeat=field("Backup passphrase",true);
        recovery=field("Recovery passphrase",true);
        recoveryRepeat=field("Confirm recovery passphrase",true);
        consent=new CheckBox(this);consent.setSaveEnabled(false);
        consent.setText("I confirm replacement of the current local database.");root.addView(consent);
        action=button("Restore reviewed database",()->{
            if(!foreground||!consent.isChecked()||!action.isEnabled())return;
            char[] owner=secret(password),sourcePass=secret(repeat),recoveryPass=secret(recovery),again=secret(recoveryRepeat);
            boolean valid=true;
            try{
                CashierSecurity.validatePassword(owner);CashierSecurity.validatePassword(sourcePass);CashierSecurity.validatePassword(recoveryPass);
                if(!Arrays.equals(recoveryPass,again)||Arrays.equals(owner,recoveryPass)||Arrays.equals(sourcePass,recoveryPass))valid=false;
            }catch(IllegalArgumentException ex){valid=false;}
            finally{Arrays.fill(again,(char)0);}
            if(!valid){
                Arrays.fill(owner,(char)0);Arrays.fill(sourcePass,(char)0);Arrays.fill(recoveryPass,(char)0);
                status.setText("Use matching recovery passphrases distinct from owner and backup passphrases.");return;
            }
            int ticket=++generation;surface();status.setText("Restoring reviewed database…");
            worker.execute(()->{
                byte[] archive=null;boolean success=false;
                try{
                    if(!foreground||ticket!=generation)return;
                    try(java.io.InputStream in=getContentResolver().openInputStream(source)){archive=BackupFileTransfer.read(in);}
                    if(!java.security.MessageDigest.isEqual(digest,sha256(archive)))throw new IllegalArgumentException("Reviewed file changed");
                    if(!foreground||ticket!=generation)return;
                    NativeRestoreCoordinator.restoreOrdinary(getApplicationContext(),"preview-catalog.db",token,owner,archive,sourcePass,recoveryPass,true);
                    success=true;
                }catch(java.io.IOException|RuntimeException refused){/* Fail closed; never retry replacement automatically. */}
                finally{
                    if(archive!=null)Arrays.fill(archive,(byte)0);
                    Arrays.fill(owner,(char)0);Arrays.fill(sourcePass,(char)0);Arrays.fill(recoveryPass,(char)0);
                    revoke();
                }
                final boolean restored=success;
                post(ticket,()->{
                    surface();status.setText(restored?"Database restored. Encrypted recovery retained. Sign in again.":"Restore not confirmed. Reopen the app to verify current database state.");
                    button("Return to sign-in",this::loadState);
                    button("Close",this::finish);
                });
            });
        });
        action.setEnabled(false);consent.setOnCheckedChangeListener((v,checked)->action.setEnabled(checked));
        button("Cancel",()->loadBackups(0,""));
    }
    private void loadBackups(int offset,String notice){
        int ticket=++generation;surface();status.setText("Loading local backups…");
        worker.execute(()->{
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                java.util.List<RecoveryArchive.Entry> entries=store.listOrdinaryBackups(token);
                post(ticket,()->{
                    surface();status.setText(notice.isEmpty()?"Encrypted local backups":notice);
                    text("Keep the independent passphrase safe. Export a separate encrypted copy for device loss. Restore requires inspection of an external backup and explicit owner confirmation.",16);
                    button("Create encrypted backup",()->backupForm(null,offset));
                    button("Export encrypted backup",()->chooseDocument(true));
                    button("Inspect external backup",()->chooseDocument(false));
                    int end=Math.min(entries.size(),offset+TrainingForms.PAGE_SIZE);
                    for(int i=offset;i<end;i++){
                        RecoveryArchive.Entry entry=entries.get(i);
                        text(new java.util.Date(entry.modified).toString(),14);
                        button("Review "+entry.name,()->backupForm(entry.name,offset));
                    }
                    if(offset>0)button("Previous page",()->loadBackups(Math.max(0,offset-TrainingForms.PAGE_SIZE),""));
                    if(end<entries.size())button("Next page",()->loadBackups(end,""));
                    button("Owner menu",this::showSignedIn);
                });
            }catch(RuntimeException ex){post(ticket,this::catalogUnavailable);}
        });
    }
    private void backupForm(String name,int offset){
        surface();status.setText(name==null?"Create encrypted local backup":"Review encrypted local backup");
        text(name==null?"Use a separate passphrase of 12–128 characters. This creates a private copy, not an off-device backup.":"Review is read-only and does not replace the live database.",16);
        recovery=field("Backup passphrase",true);
        if(name==null)recoveryRepeat=field("Confirm backup passphrase",true);
        button(name==null?"Save encrypted backup":"Inspect encrypted backup",()->{
            char[] pass=secret(recovery),confirmation=secret(recoveryRepeat);
            boolean valid=true;
            try{CashierSecurity.validatePassword(pass);if(name==null&&!Arrays.equals(pass,confirmation))valid=false;}
            catch(IllegalArgumentException ex){valid=false;}
            finally{Arrays.fill(confirmation,'\0');}
            if(!valid){Arrays.fill(pass,'\0');status.setText("Check passphrase length and confirmation.");return;}
            int ticket=++generation;surface();status.setText("Verifying encrypted backup…");
            worker.execute(()->{
                try{
                    if(!foreground||ticket!=generation)return;
                    try(CatalogStore store=new CatalogStore(getApplicationContext())){
                        if(name==null){
                            String saved=store.retainOrdinaryBackup(token,pass);
                            post(ticket,()->{
                                surface();status.setText("Encrypted backup saved and verified.");
                                button("Review saved backup",()->backupForm(saved,0));
                                button("Back to backups",()->loadBackups(0,""));
                            });
                        }else{
                            NativeBackupSnapshot.Review review=store.reviewRetainedOrdinaryBackup(token,name,pass);
                            post(ticket,()->{
                                surface();status.setText("Encrypted backup verified. Live data unchanged.");
                                text("Schema: "+review.schema+" · Sales: "+review.sales+" · Open shifts: "+review.openShifts,16);
                                text("Pending operations: "+review.pendingOperations+" · Sync history: "+review.syncHistory,16);
                                button("Back to backups",()->loadBackups(offset,""));
                            });
                        }
                    }
                }catch(RuntimeException ex){post(ticket,()->{
                    surface();status.setText("Backup could not be confirmed. Check passphrase or reload the list before retrying.");
                    button("Back to backups",()->loadBackups(offset,""));
                });}
                finally{Arrays.fill(pass,'\0');}
            });
        });
        button("Cancel",()->loadBackups(offset,""));
    }
    private void loadCatalog(CatalogEntry.Kind kind,boolean archived,int offset,String notice){
        int ticket=++generation;surface();status.setText("Loading protected catalog…");
        worker.execute(()->{
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                CatalogStore.CatalogPage page=store.authorizedOrdinaryOwnerCatalog(token,kind,archived,offset);
                post(ticket,()->showCatalog(kind,archived,offset,page,notice));
            }catch(RuntimeException ex){post(ticket,this::catalogUnavailable);}
        });
    }
    private void catalogUnavailable(){
        surface();status.setText("Catalog unavailable. Sign in again to continue.");
        button("Return to sign-in",()->{worker.execute(this::revoke);loadState();});
        button("Close",this::finish);
    }
    private String kindLabel(CatalogEntry.Kind kind){return kind==CatalogEntry.Kind.SERVICE?"Service":"Material";}
    private void showCatalog(CatalogEntry.Kind kind,boolean archived,int offset,CatalogStore.CatalogPage page,String notice){
        surface();String label=kindLabel(kind);
        status.setText(notice.isEmpty()?label+" catalog · "+(archived?"Archived":"Active"):notice);
        button("Owner menu",this::showSignedIn);
        button(archived?"Show active":"Show archived",()->loadCatalog(kind,!archived,0,""));
        if(!archived)button("Add "+label.toLowerCase(java.util.Locale.ROOT),()->showCatalogEditor(kind,null,offset));
        if(!archived&&kind==CatalogEntry.Kind.SERVICE)button("Use a service template",()->showServiceStarters(offset));
        if(!archived&&kind==CatalogEntry.Kind.SERVICE)button("Set up paper and color rates",()->choosePaper(offset,0));
        if(page.entries.isEmpty())text("No entries on this page.",16);
        for(CatalogEntry item:page.entries){
            text(item.name+" · "+item.unit+" · "+QuoteMath.display(item.centavos),16);
            if(!archived)button("Edit "+item.name,()->showCatalogEditor(kind,item,offset));
            if(!archived&&kind==CatalogEntry.Kind.MATERIAL)button("Stock "+item.name,()->loadStock(item.id,offset,""));
            if(!archived&&kind==CatalogEntry.Kind.SERVICE){
                button("Add option to "+item.name,()->loadOption(item.id,offset));
                button("Pricing "+item.name,()->loadPricing(item.id,offset));
                button("Materials "+item.name,()->loadRecipe(item.id,offset,0,""));
                button("Production "+item.name, () -> loadProductionPolicy(item.id, offset, ""));
            }
            button((archived?"Restore ":"Archive ")+item.name,()->confirmArchive(kind,item,offset));
        }
        if(offset>0)button("Previous page",()->loadCatalog(kind,archived,offset-TrainingForms.PAGE_SIZE,""));
        if(page.more)button("Next page",()->loadCatalog(kind,archived,offset+TrainingForms.PAGE_SIZE,""));
    }
    private EditText catalogField(String hint,String value,int max,boolean money){
        EditText field=new EditText(this);field.setHint(hint);field.setSingleLine(true);field.setSaveEnabled(false);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(max)});
        field.setInputType(money?InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL:InputType.TYPE_CLASS_TEXT);
        field.setText(value);OperatorLayout.fieldLabel(root,field,hint);root.addView(field);return field;
    }
    private void showCatalogEditor(CatalogEntry.Kind kind,CatalogEntry item,int offset){
        surface();status.setText((item==null?"Add ":"Edit ")+kindLabel(kind).toLowerCase(java.util.Locale.ROOT));
        EditText name=catalogField("Catalog name",item==null?"":item.name,80,false);
        EditText unit=catalogField("Catalog unit",item==null?"":item.unit,24,false);
        EditText amount=catalogField("Amount (PHP)",item==null?"":TrainingForms.money(item.centavos),16,true);
        String id=item==null?java.util.UUID.randomUUID().toString():item.id;
        button("Save catalog entry",()->{
            String n=name.getText().toString(),u=unit.getText().toString(),price=amount.getText().toString();
            try{new CatalogEntry(id,kind,n,u,QuoteMath.parseCentavos(price),item==null?1:item.revision,false);}
            catch(IllegalArgumentException ex){status.setText("Enter a valid name, unit and amount.");return;}
            runCatalogMutation(kind,false,offset,store->{
                if(item==null)store.createAuthorizedOrdinaryCatalog(token,id,kind,n,u,price);
                else store.editAuthorizedOrdinaryCatalog(token,id,item.revision,n,u,price);
            },"Catalog entry saved.");
        });
        button("Cancel",()->loadCatalog(kind,false,offset,""));
    }
    private void choosePaper(int serviceOffset,int materialOffset){
        int ticket=++generation;surface();status.setText("Finding paper in stock records…");
        worker.execute(()->{
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                CatalogStore.CatalogPage page=store.authorizedOrdinaryOwnerCatalog(token,CatalogEntry.Kind.MATERIAL,false,materialOffset);
                post(ticket,()->{
                    surface();status.setText("Choose paper for document printing");
                    text("Use a material measured in sheets with one size in its name, such as A4 bond paper. Short, A4, Long and A3 are supported.",16);
                    boolean found=false;
                    for(CatalogEntry item:page.entries){
                        ServiceVariant.Paper size=ServiceVariant.paper(item);
                        if(size==null)continue;
                        found=true;
                        button(size+" · "+item.name,()->documentRates(item,serviceOffset,materialOffset));
                    }
                    if(!found)text("No matching paper on this page.",16);
                    if(materialOffset>0)button("Previous materials",()->choosePaper(serviceOffset,materialOffset-TrainingForms.PAGE_SIZE));
                    if(page.more)button("Next materials",()->choosePaper(serviceOffset,materialOffset+TrainingForms.PAGE_SIZE));
                    button("Manage paper stock",()->loadCatalog(CatalogEntry.Kind.MATERIAL,false,0,""));
                    button("Back to services",()->loadCatalog(CatalogEntry.Kind.SERVICE,false,serviceOffset,""));
                });
            }catch(RuntimeException ex){post(ticket,this::catalogUnavailable);}
        });
    }
    private void documentRates(CatalogEntry paper,int serviceOffset,int materialOffset){
        surface();status.setText("Set print rates · "+ServiceVariant.paper(paper));
        text("One sheet of "+paper.name+" per printed page. Enter one or both prices. Leave an unavailable mode blank.",16);
        EditText name=catalogField("Service name","Document printing",60,false);
        EditText mono=catalogField("B&W per page (PHP)","",12,true);
        EditText color=catalogField("Color per page (PHP)","",12,true);
        String monoId=java.util.UUID.randomUUID().toString(),colorId=java.util.UUID.randomUUID().toString();
        button("Review print rates",()->{
            String title=name.getText().toString().trim(),bw=mono.getText().toString().trim(),rgb=color.getText().toString().trim();
            if(bw.isEmpty()&&rgb.isEmpty()){status.setText("Enter a B&W or color rate to continue.");return;}
            try{
                StringBuilder review=new StringBuilder("Each rate becomes a separate service.\n");
                if(!bw.isEmpty())review.append(describeVariant(ServiceVariant.document(monoId,title,paper,false,bw)));
                if(!rgb.isEmpty())review.append(describeVariant(ServiceVariant.document(colorId,title,paper,true,rgb)));
                review.append("Uses one sheet of ").append(paper.name).append(" per page. Add ink through Materials after saving.");
                confirmVariant(review.toString(),serviceOffset,store->store.createDocumentVariants(token,title,paper,monoId,bw,colorId,rgb));
            }catch(IllegalArgumentException ex){status.setText(ex.getMessage());}
        });
        button("Change paper",()->choosePaper(serviceOffset,materialOffset));
    }
    private void loadOption(String id,int offset){
        int ticket=++generation;surface();status.setText("Reading service rates…");
        worker.execute(()->{
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                CatalogStore.OptionSource source=store.optionSource(token,id);
                post(ticket,()->optionForm(source,offset));
            }catch(RuntimeException ex){post(ticket,this::catalogUnavailable);}
        });
    }
    private void optionForm(CatalogStore.OptionSource source,int offset){
        surface();status.setText("Add an option to "+source.service.name);
        text("Start at "+QuoteMath.display(source.service.centavos)+" per "+source.service.unit+
            ". Add a price change to each rate, including bulk rates, then multiply. Use 0 and 1 to keep the price.",16);
        EditText label=catalogField("Option name, such as Matte laminate","",80,false);
        EditText delta=catalogField("Price change (PHP)","0",12,true);
        delta.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL|InputType.TYPE_NUMBER_FLAG_SIGNED);
        EditText factor=catalogField("Multiplier","1",8,true);
        String id=java.util.UUID.randomUUID().toString();
        button("Review option",()->{
            String choice=label.getText().toString().trim(),change=delta.getText().toString().trim(),scale=factor.getText().toString().trim();
            try{
                ServiceVariant option=ServiceVariant.option(id,source.service,source.profile,choice,change,scale);
                String message=describeVariant(option)+"Linked materials copied: "+source.materialCount+
                    "\nProduction jobs: "+(source.production.enabled?"on":"off")+
                    "\nThis is a separate service. Future changes to the original do not update it. Add any extra supplies through Materials.";
                confirmVariant(message,offset,store->store.createServiceOption(token,source,id,choice,change,scale));
            }catch(IllegalArgumentException ex){status.setText(ex.getMessage());}
        });
        button("Cancel option",()->loadCatalog(CatalogEntry.Kind.SERVICE,false,offset,""));
    }
    private static String describeVariant(ServiceVariant variant){
        StringBuilder summary=new StringBuilder(variant.entry.name).append("\n").append(QuoteMath.display(variant.entry.centavos))
            .append(" per ").append(variant.entry.unit).append("\n");
        for(PricingMath.Tier tier:variant.profile.tiers)
            summary.append("From ").append(PricingMath.displayQuantity(tier.minQuantityHundredths)).append(" · ")
                .append(QuoteMath.display(tier.rateCentavos)).append(" each\n");
        return summary.toString();
    }
    private void confirmVariant(String message,int offset,CatalogMutation mutation){
        int reviewed=generation;
        new android.app.AlertDialog.Builder(this).setTitle("Review service options").setMessage(message)
            .setNegativeButton("Keep editing",null).setPositiveButton("Save options",(dialog,which)->{
                if(!current(reviewed))return;
                int ticket=++generation;
                status.setText("Saving options…");
                for(int i=0;i<root.getChildCount();i++)root.getChildAt(i).setEnabled(false);
                worker.execute(()->{
                    if(!foreground||generation!=ticket)return;
                    try(CatalogStore store=new CatalogStore(getApplicationContext())){
                        mutation.run(store);
                        post(ticket,()->loadCatalog(CatalogEntry.Kind.SERVICE,false,offset,"Service options saved."));
                    }catch(IllegalArgumentException ex){
                        post(ticket,()->{
                            for(int i=0;i<root.getChildCount();i++)root.getChildAt(i).setEnabled(true);
                            status.setText("Check the name and rates. An active service may already use this name.");
                        });
                    }catch(RuntimeException ex){post(ticket,()->loadCatalog(CatalogEntry.Kind.SERVICE,false,0,
                        "Save could not be confirmed. Check the catalog before retrying."));}
                });
            }).show();
    }
    private void showServiceStarters(int offset){
        surface();status.setText("Service templates");
        text("Choose editable starting settings. Templates do not set your price or link stock.",16);
        for(ServiceStarter starter:ServiceStarter.values())button(starter.title,()->showServiceStarter(starter,offset));
        button("Cancel templates",()->loadCatalog(CatalogEntry.Kind.SERVICE,false,offset,""));
    }
    private void showServiceStarter(ServiceStarter starter,int offset){
        surface();status.setText("Review service template");
        EditText name=catalogField("Catalog name",starter.title,80,false);
        EditText unit=catalogField("Catalog unit",starter.unit,24,false);
        EditText price=catalogField("Amount (PHP)","",16,true);
        PricingMath.Method[] methods=PricingMath.Method.values();
        String[] labels=new String[methods.length];
        for(int i=0;i<methods.length;i++)labels[i]=PricingProfile.label(methods[i]);
        android.widget.Spinner spinner=new android.widget.Spinner(this);
        spinner.setId(android.view.View.generateViewId());
        text("Billing method",16).setLabelFor(spinner.getId());OperatorLayout.touch(spinner);
        android.widget.ArrayAdapter<String> adapter=new android.widget.ArrayAdapter<>(this,android.R.layout.simple_spinner_item,labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);spinner.setSelection(starter.method.ordinal());spinner.setSaveEnabled(false);root.addView(spinner);
        CheckBox pages=new CheckBox(this);pages.setText("Use pages × copies");pages.setChecked(starter.pages);pages.setSaveEnabled(false);
        OperatorLayout.touch(pages);root.addView(pages);
        String id=java.util.UUID.randomUUID().toString();
        button("Save service from template",()->{
            String n=name.getText().toString(),u=unit.getText().toString(),amount=price.getText().toString();
            int selected=spinner.getSelectedItemPosition();boolean countPages=pages.isChecked();
            if(selected<0||selected>=methods.length){status.setText("Choose a billing method.");return;}
            PricingMath.Method method=methods[selected];
            try{
                new CatalogEntry(id,CatalogEntry.Kind.SERVICE,n,u,QuoteMath.parseCentavos(amount),1,false);
                new PricingProfile(0,method,countPages,java.util.Collections.emptyList());
            }catch(IllegalArgumentException ex){status.setText("Enter a valid name, unit, price and billing method.");return;}
            runCatalogMutation(CatalogEntry.Kind.SERVICE,false,offset,
                    store->store.createAuthorizedOrdinaryServiceStarter(token,id,n,u,amount,method,countPages),"Template service saved.");
        });
        button("Cancel template",()->showServiceStarters(offset));
    }
    private void confirmArchive(CatalogEntry.Kind kind,CatalogEntry item,int offset){
        surface();String verb=item.archived?"Restore":"Archive";
        status.setText(verb+" "+item.name+"? History is retained.");
        button("Confirm "+verb.toLowerCase(java.util.Locale.ROOT),()->runCatalogMutation(kind,item.archived,offset,
            store->store.archiveAuthorizedOrdinaryCatalog(token,item.id,item.revision,!item.archived),verb+" completed."));
        button("Cancel",()->loadCatalog(kind,item.archived,offset,""));
    }
    private interface CatalogMutation{void run(CatalogStore store);}
    private void runCatalogMutation(CatalogEntry.Kind kind,boolean archived,int offset,CatalogMutation mutation,String notice){
        int ticket=++generation;surface();status.setText("Saving protected catalog…");
        worker.execute(()->{
            if(!foreground||ticket!=generation)return;
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                mutation.run(store);
                CatalogStore.CatalogPage page=store.authorizedOrdinaryOwnerCatalog(token,kind,archived,offset);
                post(ticket,()->showCatalog(kind,archived,offset,page,notice));
            }catch(RuntimeException ex){
                // No automatic replay on an ambiguous write; reload the authenticated catalog.
                post(ticket,()->{surface();status.setText("Change could not be confirmed. Reload the catalog before retrying.");
                    button("Reload catalog",()->loadCatalog(kind,archived,0,""));
                    button("Owner menu",this::showSignedIn);});
            }
        });
    }
    private void loadProductionPolicy(String serviceId, int offset, String notice) {
        int ticket = ++generation;
        surface();
        status.setText("Loading production settings…");
        worker.execute(() -> {
            try (CatalogStore store = new CatalogStore(getApplicationContext())) {
                CatalogStore.OrdinaryProductionPolicyView view =
                        store.authorizedOrdinaryProductionPolicy(token, serviceId);
                post(ticket, () -> {
                    surface();
                    status.setText(notice.isEmpty() ? "Automatic production jobs" : notice);
                    text(view.service.name, 20);
                    text(view.setting.enabled ? "Enabled for new sales" : "Disabled for new sales", 16);
                    boolean enable = !view.setting.enabled;
                    String action = enable ? "Enable automatic jobs" : "Disable automatic jobs";
                    button(action, () -> new android.app.AlertDialog.Builder(this)
                            .setTitle(action)
                            .setMessage(enable
                                    ? "New sales for this service will create a production job automatically."
                                    : "New sales for this service will require manual job creation.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Confirm", (dialog, which) -> saveProductionPolicy(view, offset, enable))
                            .show());
                    button("Back to services", () -> loadCatalog(CatalogEntry.Kind.SERVICE, false, offset, ""));
                });
            } catch (RuntimeException ex) {
                post(ticket, this::catalogUnavailable);
            }
        });
    }

    private void saveProductionPolicy(CatalogStore.OrdinaryProductionPolicyView view, int offset, boolean enabled) {
        int ticket = ++generation;
        surface();
        status.setText("Saving production settings…");
        worker.execute(() -> {
            try (CatalogStore store = new CatalogStore(getApplicationContext())) {
                store.setAuthorizedOrdinaryProductionPolicy(token, view.service.id, view.service.revision,
                        view.setting.revision, enabled);
                post(ticket, () -> loadProductionPolicy(view.service.id, offset, "Production settings saved."));
            } catch (RuntimeException ex) {
                post(ticket, () -> loadProductionPolicy(view.service.id, offset,
                        "Save could not be confirmed. Review the current setting."));
            }
        });
    }

    private void loadPricing(String id,int offset){
        int ticket=++generation;surface();status.setText("Loading protected pricing…");
        worker.execute(()->{
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                CatalogStore.OrdinaryPricingView view=store.authorizedOrdinaryPricing(token,id);
                post(ticket,()->showPricing(view,offset,view.profile.method,view.profile.pagesAndCopies,view.profile.tiers));
            }catch(RuntimeException ex){post(ticket,this::catalogUnavailable);}
        });
    }
    private void showPricing(CatalogStore.OrdinaryPricingView view,int offset,PricingMath.Method selected,boolean usePages,java.util.List<PricingMath.Tier> tiers){
        surface();status.setText("Service pricing");
        text(view.service.name+" · "+QuoteMath.display(view.service.centavos)+" base rate",16);
        text("Billing method",16);
        PricingMath.Method[] methods=PricingMath.Method.values();
        String[] labels=new String[methods.length];
        for(int i=0;i<methods.length;i++)labels[i]=PricingProfile.label(methods[i]);
        android.widget.Spinner method=new android.widget.Spinner(this);
        android.widget.ArrayAdapter<String> adapter=new android.widget.ArrayAdapter<>(this,android.R.layout.simple_spinner_item,labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);method.setAdapter(adapter);
        method.setSelection(selected.ordinal());method.setSaveEnabled(false);root.addView(method);
        CheckBox pages=new CheckBox(this);pages.setText("Use pages × copies");pages.setChecked(usePages);pages.setSaveEnabled(false);root.addView(pages);
        text("Bulk tiers (minimum billable quantity and rate)",16);
        for(PricingMath.Tier tier:tiers){
            String threshold=PricingMath.displayQuantity(tier.minQuantityHundredths);
            text(threshold+" · "+QuoteMath.display(tier.rateCentavos),16);
            button("Edit tier "+threshold,()->showTierEditor(view,offset,methods[method.getSelectedItemPosition()],pages.isChecked(),tiers,tier));
            button("Remove tier "+threshold,()->{
                java.util.List<PricingMath.Tier> next=new java.util.ArrayList<>(tiers);next.remove(tier);
                showPricing(view,offset,methods[method.getSelectedItemPosition()],pages.isChecked(),next);
            });
        }
        EditText threshold=catalogField("Tier minimum quantity","",9,true);
        EditText rate=catalogField("Tier rate (PHP)","",16,true);
        button("Add bulk tier",()->{
            try{
                PricingMath.Method choice=methods[method.getSelectedItemPosition()];
                java.util.List<PricingMath.Tier> next=TrainingForms.addTier(choice,pages.isChecked(),tiers,threshold.getText().toString(),rate.getText().toString());
                showPricing(view,offset,choice,pages.isChecked(),next);
            }catch(IllegalArgumentException ex){status.setText("Invalid tier or incompatible pricing method.");}
        });
        button("Save pricing",()->{
            try{
                PricingProfile candidate=new PricingProfile(view.profile.revision,methods[method.getSelectedItemPosition()],pages.isChecked(),tiers);
                if(view.profile.sameConfiguration(candidate)){status.setText("No pricing changes.");return;}
                runCatalogMutation(CatalogEntry.Kind.SERVICE,false,offset,store->store.saveAuthorizedOrdinaryPricing(token,view.service.id,
                    view.service.revision,view.profile.revision,candidate.method,candidate.pagesAndCopies,candidate.tiers),"Pricing saved.");
            }catch(IllegalArgumentException ex){status.setText("Pages and copies require a document billing method.");}
        });
        button("Cancel",()->loadCatalog(CatalogEntry.Kind.SERVICE,false,offset,""));
    }
    private void showTierEditor(CatalogStore.OrdinaryPricingView view,int offset,PricingMath.Method method,boolean pages,
                                java.util.List<PricingMath.Tier> tiers,PricingMath.Tier original){
        surface();status.setText("Edit bulk tier");
        text("Changes are a draft until you save service pricing.",16);
        EditText threshold=catalogField("Tier minimum quantity",PricingMath.displayQuantity(original.minQuantityHundredths),9,true);
        EditText rate=catalogField("Tier rate (PHP)",TrainingForms.money(original.rateCentavos),16,true);
        button("Apply tier edit",()->{
            try {
                java.util.List<PricingMath.Tier> other=new java.util.ArrayList<>(tiers);
                if(!other.remove(original))throw new IllegalArgumentException("Tier is not in the draft");
                java.util.List<PricingMath.Tier> changed=TrainingForms.addTier(method,pages,other,
                        threshold.getText().toString(),rate.getText().toString());
                showPricing(view,offset,method,pages,changed);
            } catch(IllegalArgumentException ex){
                status.setText("Use a unique positive quantity and a valid rate. Check the billing method.");
            }
        });
        button("Cancel tier edit",()->showPricing(view,offset,method,pages,tiers));
    }
    private void loadRecipe(String id,int serviceOffset,int materialOffset,String notice){
        int ticket=++generation;surface();status.setText("Loading material recipe…");
        worker.execute(()->{
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                CatalogStore.OrdinaryRecipeView view=store.authorizedOrdinaryRecipe(token,id,materialOffset);
                post(ticket,()->showRecipe(view,serviceOffset,materialOffset,notice));
            }catch(RuntimeException ex){post(ticket,this::catalogUnavailable);}
        });
    }
    private void showRecipe(CatalogStore.OrdinaryRecipeView view,int serviceOffset,int materialOffset,String notice){
        surface();status.setText(notice.isEmpty()?"Service materials":notice);text(view.service.name,20);
        text("Set material usage per recipe unit. This is an estimate, not a stock deduction.",16);
        if(view.estimate==null)text("Material estimate unavailable. Review linked materials.",16);
        else{
            text("Estimated material cost: "+QuoteMath.display(view.estimate.costCentavos),18);
            text(view.estimate.stockSufficient?"Stock sufficient for one recipe unit.":"Insufficient stock for one recipe unit.",16);
        }
        text("Linked materials: "+view.bindings.size(),16);
        for(CatalogEntry material:view.materials.entries){
            long usage=view.usage(material.id);
            text(material.name+" · "+StockMath.display(usage)+" "+material.unit+" per recipe unit",16);
            button("Set usage "+material.name,()->showRecipeUsage(view,material,serviceOffset,materialOffset));
        }
        if(view.materials.entries.isEmpty())text("No active materials on this page.",16);
        if(materialOffset>0)button("Previous materials",()->loadRecipe(view.service.id,serviceOffset,materialOffset-TrainingForms.PAGE_SIZE,""));
        if(view.materials.more)button("Next materials",()->loadRecipe(view.service.id,serviceOffset,materialOffset+TrainingForms.PAGE_SIZE,""));
        button("Back to services",()->loadCatalog(CatalogEntry.Kind.SERVICE,false,serviceOffset,""));
    }
    private void showRecipeUsage(CatalogStore.OrdinaryRecipeView view,CatalogEntry material,int serviceOffset,int materialOffset){
        surface();status.setText("Material usage");
        text(view.service.name+" · "+material.name+" ("+material.unit+")",16);
        text("Enter the amount used per recipe unit. Enter zero to remove the link.",16);
        EditText amount=catalogField("Material quantity",StockMath.display(view.usage(material.id)),13,true);
        button("Save material usage",()->{
            final long quantity;
            try{quantity=StockMath.parse(amount.getText().toString());}
            catch(IllegalArgumentException ex){status.setText("Enter a quantity with up to three decimal places.");return;}
            if(quantity==view.usage(material.id)){status.setText("No material usage change.");return;}
            int ticket=++generation;surface();status.setText("Saving material recipe…");
            worker.execute(()->{
                if(!foreground||ticket!=generation)return;
                try(CatalogStore store=new CatalogStore(getApplicationContext())){
                    store.setAuthorizedOrdinaryMaterialUsage(token,view.service.id,view.service.revision,material.id,material.revision,view.revision,quantity);
                    CatalogStore.OrdinaryRecipeView updated=store.authorizedOrdinaryRecipe(token,view.service.id,materialOffset);
                    post(ticket,()->showRecipe(updated,serviceOffset,materialOffset,"Material usage saved."));
                }catch(RuntimeException ex){post(ticket,()->{surface();status.setText("Recipe change could not be confirmed. Reload before retrying.");
                    button("Reload recipe",()->loadRecipe(view.service.id,serviceOffset,materialOffset,""));button("Owner menu",this::showSignedIn);});}
            });
        });
        button("Cancel",()->loadRecipe(view.service.id,serviceOffset,materialOffset,""));
    }
    private void loadStock(String id,int offset,String notice){
        int ticket=++generation;surface();status.setText("Loading protected inventory…");
        worker.execute(()->{
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                CatalogStore.InventoryItem item=store.authorizedOrdinaryInventoryItem(token,id);
                post(ticket,()->showStock(item,offset,notice));
            }catch(RuntimeException ex){post(ticket,this::catalogUnavailable);}
        });
    }
    private void showStock(CatalogStore.InventoryItem item,int offset,String notice){
        surface();status.setText(notice.isEmpty()?"Material stock":notice);
        text(item.material.name,20);
        text("On hand: "+StockMath.display(item.balance.quantity)+" "+item.material.unit,18);
        if(item.pending!=null){
            CatalogStore.StockRequest request=item.pending;
            text("Pending movement: "+StockMath.display(request.delta)+" "+item.material.unit,16);
            text("Reason: "+request.reason,16);
            text("Review the pending adjustment. Stock is unchanged until confirmed.",16);
            button("Apply stock adjustment",()->stockAction(item.material.id,offset,
                store->store.applyAuthorizedOrdinaryStock(token,request.id),"Stock adjustment applied."));
            button("Cancel pending adjustment",()->stockAction(item.material.id,offset,
                store->store.cancelAuthorizedOrdinaryStock(token,request.id),"Stock adjustment cancelled."));
        }else{
            button("Receive stock",()->showStockInput(item,offset,true));
            button("Remove stock",()->showStockInput(item,offset,false));
        }
        button("Back to materials",()->loadCatalog(CatalogEntry.Kind.MATERIAL,false,offset,""));
    }
    private void showStockInput(CatalogStore.InventoryItem item,int offset,boolean receive){
        surface();status.setText(receive?"Receive stock":"Remove stock");
        text(item.material.name+" · "+item.material.unit,16);
        text("Current stock: "+StockMath.display(item.balance.quantity),16);
        EditText amount=catalogField("Stock quantity","",13,true);
        EditText reason=catalogField("Movement reason","",160,false);
        String request=java.util.UUID.randomUUID().toString();
        button("Review stock adjustment",()->{
            final long delta;final String note;
            try{
                long qty=StockMath.parse(amount.getText().toString());
                delta=receive?qty:-qty;StockMath.apply(item.balance.quantity,delta);
                note=StockMath.reason(reason.getText().toString());
            }catch(IllegalArgumentException ex){status.setText("Enter a valid quantity and reason. Stock cannot become negative.");return;}
            stockAction(item.material.id,offset,store->store.stageAuthorizedOrdinaryStock(token,request,item.material.id,
                item.material.revision,item.balance.revision,delta,note),"Stock adjustment awaiting confirmation.");
        });
        button("Cancel",()->loadStock(item.material.id,offset,""));
    }
    private void stockAction(String id,int offset,CatalogMutation mutation,String notice){
        int ticket=++generation;surface();status.setText("Saving protected inventory…");
        worker.execute(()->{
            if(!foreground||ticket!=generation)return;
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                mutation.run(store);
                CatalogStore.InventoryItem item=store.authorizedOrdinaryInventoryItem(token,id);
                post(ticket,()->showStock(item,offset,notice));
            }catch(RuntimeException ex){
                post(ticket,()->{surface();status.setText("Stock change could not be confirmed. Reload and review before retrying.");
                    button("Reload stock",()->loadStock(id,offset,""));
                    button("Owner menu",this::showSignedIn);});
            }
        });
    }
    private void revoke(){
        String previous=token;token=null;
        if(previous!=null)try(CatalogStore store=new CatalogStore(getApplicationContext())){store.signOutOrdinaryOwner(previous);}
        catch(RuntimeException ignored){/* Local token is discarded even if storage is unavailable. */}
    }
    @Override protected void onPause(){
        foreground=false;generation++;clearFields();worker.execute(this::revoke);super.onPause();
    }
    @Override protected void onDestroy(){worker.shutdown();super.onDestroy();}
}
