package ph.printshop.pos;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.*;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Ordinary local operator authentication and shift reconciliation; not training. */
public final class OrdinaryCashierActivity extends Activity {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private String token; // worker only
    private volatile boolean foreground;
    private volatile int generation;
    private LinearLayout root;
    private TextView status;
    private EditText username,password,amount;
    @Override public void onCreate(Bundle state){super.onCreate(state);getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);}
    @Override protected void onResume(){super.onResume();foreground=true;showLogin("");}
    private boolean current(int t){return foreground&&!isFinishing()&&!isDestroyed()&&generation==t;}
    private void post(int t,Runnable r){runOnUiThread(()->{if(current(t))r.run();});}
    private TextView label(String v,int size){TextView x=new TextView(this);x.setText(v);x.setTextSize(size);root.addView(x);return x;}
    private Button button(String v,Runnable r){Button x=new Button(this);x.setText(v);OperatorLayout.touch(x);root.addView(x);x.setOnClickListener(w->r.run());return x;}
    private EditText field(String hint,int type,int max){
        EditText x=new EditText(this);x.setHint(hint);x.setSingleLine(true);x.setSaveEnabled(false);x.setInputType(type);
        x.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(max)});
        if(android.os.Build.VERSION.SDK_INT>=26)x.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        OperatorLayout.fieldLabel(root,x,hint);root.addView(x);return x;
    }
    private void clear(){for(EditText x:new EditText[]{username,password,amount})if(x!=null)x.getText().clear();}
    private void surface(String message){
        clear();username=password=amount=null;
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        int p=Math.round(20*getResources().getDisplayMetrics().density);root.setPadding(p,p,p,p);scroll.addView(root);setContentView(scroll);
        OperatorLayout.heading(label("Local cashier",24));label("Ordinary local database · shift and cash checkout · non-tax records",14);status=label(message,16);OperatorLayout.live(status);
    }
    private void showLogin(String notice){
        generation++;surface(notice.isEmpty()?"Sign in to your local cashier account.":notice);
        username=field("Cashier username",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,32);
        password=field("Cashier password",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD,128);
        button("Sign in cashier",()->{
            String user=username.getText().toString();char[] pass=new char[password.length()];password.getText().getChars(0,pass.length,pass,0);
            if(pass.length==0){status.setText("Enter cashier credentials.");return;}
            int t=++generation;surface("Signing in…");
            worker.execute(()->{
                try(CatalogStore store=new CatalogStore(getApplicationContext())){
                    if(!current(t))return;
                    token=store.signInOrdinaryOperator(user,pass);
                    refresh(store,t,"Cashier signed in.");
                }catch(RuntimeException ex){revoke();post(t,()->showLogin("Sign in denied. Check credentials or wait before retrying."));}
                finally{Arrays.fill(pass,(char)0);}
            });
        });
        button("Close",this::finish);
    }
    private void refresh(CatalogStore store,int t,String notice){
        CashierJournal.Shift shift=store.activeOrdinaryShift(token);
        long expected=shift==null?0:store.expectedOrdinaryCash(token,shift.id);
        boolean owner=store.ordinaryOperator(token).role==CashierSecurity.Role.OWNER;
        post(t,()->showShift(shift,expected,notice,owner));
    }
    private static String money(long centavos){return String.format(java.util.Locale.ROOT,"PHP %d.%02d",centavos/100,centavos%100);}
    private void showShift(CashierJournal.Shift shift,long expected,String notice,boolean owner){
        surface(notice);
        button("Paired desktop checkout",()->startActivity(new android.content.Intent(this,SyncPairingActivity.class)));
        if(shift==null){
            label("No open shift",20);amount=field("Opening cash (PHP)",InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL,18);
            confirm("I confirm the opening cash.","Open shift",()->{
                long value;try{value=ShiftMath.money(QuoteMath.parseCentavos(amount.getText().toString()));}
                catch(RuntimeException ex){status.setText("Enter a valid cash amount.");return;}
                String id=java.util.UUID.randomUUID().toString();mutate(store->store.openOrdinaryShift(token,id,value),"Shift opened.");
            });
        }else{
            label("Open shift",20);label("Expected cash: "+money(expected),18);
            button("Record expense",()->expenseEntry(shift.id,expected));
            button("Recover pending expense",()->expenseRecover(shift.id));
            button("Cash checkout",()->loadServices(shift.id,0));
            button("Credit checkout",()->loadCreditCustomers(shift.id,"",0));
            button("Collect customer balance",()->loadDebtors(shift.id,"",0));
            button("Recover credit or collection",()->recoverCredit(shift.id));
            button("Recover pending checkout",()->loadPending(shift.id));
            amount=field("Counted cash (PHP)",InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL,18);
            confirm("I confirm the counted cash and reviewed expected balance.","Close shift",()->{
                long value;try{value=ShiftMath.money(QuoteMath.parseCentavos(amount.getText().toString()));}
                catch(RuntimeException ex){status.setText("Enter a valid cash amount.");return;}
                mutate(store->store.closeOrdinaryShift(token,shift.id,value,expected),"Shift closed.");
            });
        }
        if(owner){button("Recurring expenses",()->recurringList(shift,expected,0));button("Cash refunds / voids",()->refundList(0));}
        button("New quotation",()->quoteServices(0));
        button("Saved quotations",()->quoteHistory(0));
        button("Expense history",()->expenseHistory(0));
        button("Production jobs",()->jobList(0));
        button("Recorded cash receipts",()->receiptHistory(false,0));
        button("Recorded credit receipts",()->receiptHistory(true,0));
        button("Reload shift",this::reload);
        button("Sign out cashier",()->{worker.execute(this::revoke);showLogin("Signed out.");});
        button("Close",this::finish);
    }
    private <T> void receiptRead(java.util.function.Function<CatalogStore,T> task,java.util.function.Consumer<T> render){
        int ticket=++generation;surface("Loading recorded receipts…");
        worker.execute(()->{
            if(!current(ticket))return;
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                T result=task.apply(store);post(ticket,()->render.accept(result));
            }catch(RuntimeException ex){post(ticket,()->{surface("Receipt unavailable. Sign in again if the session expired.");button("Back to shift",this::reload);});}
        });
    }
    private void receiptHistory(boolean credit,int offset){
        if(credit)receiptRead(store->store.authorizedOrdinaryCreditReceiptPage(token,offset),rows->{
            surface("Recorded credit receipts");
            if(rows.isEmpty())label("No recorded receipts",16);
            for(int i=0;i<Math.min(8,rows.size());i++){CreditCheckoutJournal.Record r=rows.get(i);
                button(r.serviceName+" · "+money(r.total)+" · "+r.id,()->receiptPreview(r.id,true,()->receiptHistory(true,offset)));}
            receiptPages(true,offset,rows.size()>8);
        });
        else receiptRead(store->store.authorizedOrdinaryReceiptPage(token,offset),rows->{
            surface("Recorded cash receipts");
            if(rows.isEmpty())label("No recorded receipts",16);
            for(int i=0;i<Math.min(8,rows.size());i++){CheckoutJournal.Record r=rows.get(i);
                button(r.serviceName+" · "+money(r.total)+" · "+r.id,()->receiptPreview(r.id,false,()->receiptHistory(false,offset)));}
            receiptPages(false,offset,rows.size()>8);
        });
    }
    private void receiptPages(boolean credit,int offset,boolean more){
        if(offset>0)button("Previous receipts",()->receiptHistory(credit,offset-8));
        if(more)button("Next receipts",()->receiptHistory(credit,offset+8));
        button("Back to shift",this::reload);
    }
    private void receiptPreview(String id,boolean credit,Runnable back){
        receiptRead(store->store.authorizedOrdinaryReceiptDocument(token,id,credit),doc->{
            surface("Original recorded receipt · non-tax");
            for(String line:doc.lines(true))label(line,16);
            Spinner paper=new Spinner(this);
            paper.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"58 mm thermal","80 mm thermal","A4","Letter"}));
            paper.setSelection(1);root.addView(paper);
            button("Open Android print dialog / save PDF",()->{
                int choice=paper.getSelectedItemPosition();
                receiptRead(store->store.authorizedOrdinaryReceiptDocument(token,id,credit),verified->{
                    try{
                        android.print.PrintAttributes.MediaSize media;
                        switch(choice){
                            case 0:media=new android.print.PrintAttributes.MediaSize("THERMAL_58","58 mm thermal",2283,5906);break;
                            case 1:media=new android.print.PrintAttributes.MediaSize("THERMAL_80","80 mm thermal",3150,5906);break;
                            case 2:media=android.print.PrintAttributes.MediaSize.ISO_A4;break;
                            default:media=android.print.PrintAttributes.MediaSize.NA_LETTER;
                        }
                        android.print.PrintManager manager=(android.print.PrintManager)getSystemService(PRINT_SERVICE);
                        if(manager==null)throw new IllegalStateException("Print service unavailable");
                        manager.print("Receipt copy",new ReceiptPrintAdapter(verified),new android.print.PrintAttributes.Builder().setMediaSize(media).setColorMode(android.print.PrintAttributes.COLOR_MODE_MONOCHROME).build());
                        status.setText("Print dialog requested; physical printing is not verified.");
                    }catch(RuntimeException ex){status.setText("Print dialog unavailable.");}
                    button("Back to receipt",()->receiptPreview(id,credit,back));
                    button("Back to shift",this::reload);
                });
            });
            button("Production job",()->jobOpen(id));
            button("Back",back);
        });
    }
    private void expenseEntry(String shift,long expected){
        receiptRead(store->store.pendingOrdinaryDrawer(token,shift),pending->{
            if(pending!=null){openExpense(pending.id);return;}
            surface("Record expense");label("Expected cash: "+money(expected),18);
            EditText value=field("Expense amount (PHP)",InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL,18);
            EditText category=field("Expense category",InputType.TYPE_CLASS_TEXT,80);
            EditText reason=field("Expense reason",InputType.TYPE_CLASS_TEXT,160);
            button("Review expense",()->{
                final long cents,after;final String cat,why;
                try{cents=QuoteMath.parseCentavos(value.getText().toString());cat=ShiftMath.category(ShiftMath.DrawerKind.EXPENSE,category.getText().toString());why=StockMath.reason(reason.getText().toString());after=ShiftMath.drawerAfter(expected,ShiftMath.DrawerKind.EXPENSE,cents);}
                catch(RuntimeException ex){status.setText("Check amount, category, reason and available cash.");return;}
                String id=java.util.UUID.randomUUID().toString();surface("Review expense");
                label(cat+" · "+money(cents),18);label(why,16);label("Cash before: "+money(expected),16);label("Cash after: "+money(after),16);
                confirm("I confirm the reviewed expense.","Save pending expense",()->expenseMutation(id,store->store.stageOrdinaryDrawer(token,shift,id,ShiftMath.DrawerKind.EXPENSE,cents,cat,why,expected)));
                button("Back to shift",this::reload);
            });button("Back to shift",this::reload);
        });
    }
    private void expenseRecover(String shift){
        receiptRead(store->store.pendingOrdinaryDrawer(token,shift),r->{if(r!=null)openExpense(r.id);else{surface("No pending expense.");button("Back to shift",this::reload);}});
    }
    private void openExpense(String id){
        receiptRead(store->store.isOrdinaryRecurring(token,id),linked->{
            if(linked)openRecurring(id);else receiptRead(store->store.isOrdinaryRefund(token,id),refund->{if(refund)openRefund(id);else receiptRead(store->store.authorizedOrdinaryDrawer(token,id),this::expenseRecord);});
        });
    }
    private void refundList(int offset){
        receiptRead(store->store.authorizedOrdinaryRefundReceipts(token,offset,9),rows->{
            surface("Cash refunds / voids · owner only");
            label("Cash compensation only. Original sale and stock history remain unchanged.",16);
            if(rows.isEmpty())label("No cash receipts.",16);
            for(int i=0;i<Math.min(8,rows.size());i++){
                RefundJournal.Receipt r=rows.get(i);
                button(r.serviceName+" · Remaining "+money(r.review.remaining())+" · "+r.review.checkoutId,()->refundReview(r));
            }
            if(offset>0)button("Previous cash receipts",()->refundList(offset-8));
            if(rows.size()>8)button("Next cash receipts",()->refundList(offset+8));
            button("Refund / void history",()->refundHistory(0));button("Back to shift",this::reload);
        });
    }
    private void refundReview(RefundJournal.Receipt receipt){
        receiptRead(store->store.reviewOrdinaryRefund(token,receipt.review.checkoutId),r->{
            surface("Original cash receipt");label(receipt.serviceName,20);label("Receipt: "+r.checkoutId,14);
            label("Original paid: "+money(r.originalPaid),18);label("Previously refunded: "+money(r.compensated),16);label("Remaining: "+money(r.remaining()),18);
            if(r.remaining()>0){
                button("Prepare cash refund",()->refundShift(r,RefundJournal.Kind.REFUND));
                if(r.compensated==0)button("Prepare full cash void",()->refundShift(r,RefundJournal.Kind.VOID));
            }
            button("Back to receipts",()->refundList(0));button("Back to shift",this::reload);
        });
    }
    private void refundShift(RefundJournal.Review review,RefundJournal.Kind kind){
        receiptRead(store->{CashierJournal.Shift s=store.activeOrdinaryShift(token);return s==null?null:new Object[]{s.id,store.expectedOrdinaryCash(token,s.id)};},v->{
            if(v==null){surface("Open your own shift before compensation.");button("Back to shift",this::reload);return;}
            refundEntry(review,kind,(String)v[0],(Long)v[1]);
        });
    }
    private void refundEntry(RefundJournal.Review review,RefundJournal.Kind kind,String shift,long before){
        surface("Prepare "+kind);label("Receipt: "+review.checkoutId,16);label("Remaining: "+money(review.remaining()),18);
        label("No automatic stock return or external payment.",16);
        EditText value=kind==RefundJournal.Kind.REFUND?number("Refund amount (PHP)","",true):null;
        if(value==null)label("Full void: "+money(review.originalPaid),18);
        EditText reason=field("Compensation reason",InputType.TYPE_CLASS_TEXT,160);
        button("Review compensation",()->{
            final long amount,after;final String note;
            try{amount=value==null?review.originalPaid:QuoteMath.parseCentavos(value.getText().toString());
                if(amount<=0||amount>review.remaining())throw new IllegalArgumentException("Invalid amount");
                after=ShiftMath.drawerAfter(before,ShiftMath.DrawerKind.CASH_OUT,amount);note=StockMath.reason(reason.getText().toString());}
            catch(RuntimeException ex){status.setText("Check amount, reason and available drawer cash.");return;}
            String id=java.util.UUID.randomUUID().toString();surface("Review cash compensation");
            label(kind+" · "+money(amount),20);label("Receipt: "+review.checkoutId,16);label("Reason: "+note,16);
            label("Cash before: "+money(before)+" · Proposed after: "+money(after),16);label("Saving does not move cash.",16);
            confirm("I confirm the reviewed compensation.","Save pending compensation",()->refundMutation(id,store->store.stageOrdinaryRefund(token,shift,id,review.checkoutId,kind,review.originalPaid,review.compensated,amount,note,before)));
            button("Discard review",()->refundList(0));button("Back to shift",this::reload);
        });button("Back to receipts",()->refundList(0));
    }
    private void refundMutation(String id,java.util.function.Function<CatalogStore,RefundJournal.Request> task){
        int ticket=++generation;surface("Checking saved compensation…");
        worker.execute(()->{
            if(!current(ticket))return;
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                RefundJournal.Request result=task.apply(store);post(ticket,()->refundRecord(result));
            }catch(RuntimeException ex){post(ticket,()->{surface("Compensation not confirmed. Recover original request before retrying.");
                button("Check exact compensation",()->openRefund(id));button("Back to shift",this::reload);});}
        });
    }
    private void openRefund(String id){receiptRead(store->store.authorizedOrdinaryRefund(token,id),this::refundRecord);}
    private void refundRecord(RefundJournal.Request request){
        DrawerJournal.Request d=request.drawer;surface("Cash compensation · "+d.state);
        label(request.kind+" · "+money(d.amount),20);label("Original receipt: "+request.checkoutId,16);
        label("Original paid: "+money(request.originalPaid)+" · Prior: "+money(request.priorPaid),16);
        label("Reason: "+d.reason,16);label("Cash before: "+money(d.before)+" · Proposed after: "+money(d.after),16);
        label("Request: "+d.id+" · Shift: "+d.shiftId,14);label("Operator: "+d.operatorId+" · "+new java.util.Date(d.createdMs),14);
        if(d.cancelReason!=null)label("Cancellation: "+d.cancelReason,16);
        if("PENDING".equals(d.state)){
            confirm("I confirm the cash payout.","Apply saved compensation",()->refundMutation(d.id,store->store.resolveOrdinaryRefund(token,d.id,true,null)));
            EditText reason=field("Cancellation reason",InputType.TYPE_CLASS_TEXT,160);
            button("Cancel saved compensation",()->{String note;try{note=StockMath.reason(reason.getText().toString());}catch(RuntimeException ex){status.setText("Enter a cancellation reason.");return;}refundMutation(d.id,store->store.resolveOrdinaryRefund(token,d.id,false,note));});
        }
        button("Refund / void history",()->refundHistory(0));button("Back to shift",this::reload);
    }
    private void refundHistory(int offset){
        receiptRead(store->store.authorizedOrdinaryRefundHistory(token,offset,9),rows->{
            surface("Refund / void history");if(rows.isEmpty())label("No compensation records.",16);
            for(int i=0;i<Math.min(8,rows.size());i++){RefundJournal.Request r=rows.get(i);button(r.kind+" · "+r.drawer.state+" · "+money(r.drawer.amount),()->openRefund(r.drawer.id));}
            if(offset>0)button("Previous compensation",()->refundHistory(offset-8));
            if(rows.size()>8)button("Next compensation",()->refundHistory(offset+8));
            button("Back to receipts",()->refundList(0));button("Back to shift",this::reload);
        });
    }
    private void recurringList(CashierJournal.Shift shift,long expected,int offset){
        receiptRead(store->store.authorizedOrdinaryRecurringDefinitions(token,offset,9),rows->{
            surface("Recurring expenses · owner only");label("No automatic debit. Review and record each due expense.",16);
            button("New schedule",()->recurringEditor(shift,expected,null,false));
            if(rows.isEmpty())label("No schedules.",16);
            for(int i=0;i<Math.min(8,rows.size());i++){
                RecurringJournal.Definition d=rows.get(i);
                button(d.name+" · "+money(d.amount)+" · "+(d.active?d.nextDue:"Archived"),()->recurringDetail(shift,expected,d));
            }
            if(offset>0)button("Previous schedules",()->recurringList(shift,expected,offset-8));
            if(rows.size()>8)button("Next schedules",()->recurringList(shift,expected,offset+8));
            button("Recurring expense history",()->recurringHistory(0));button("Back to shift",this::reload);
        });
    }
    private void recurringDetail(CashierJournal.Shift shift,long expected,RecurringJournal.Definition d){
        surface(d.name);label(d.category+" · "+money(d.amount)+" · "+d.cadence,18);
        label("First due: "+d.firstDue+" · Next due: "+d.nextDue+" · Revision "+d.revision,16);
        if(d.active&&d.nextDue!=null&&d.nextDue.compareTo(RecurringMath.today(System.currentTimeMillis()))<=0){
            if(shift==null)label("Open your own shift first.",16);
            else button("Prepare due expense",()->recurringEntry(shift,expected,d));
        }
        button(d.active?"Edit schedule":"Reactivate schedule",()->recurringEditor(shift,expected,d,false));
        if(d.active)button("Archive schedule",()->recurringEditor(shift,expected,d,true));
        button("Back to schedules",()->recurringList(shift,expected,0));button("Back to shift",this::reload);
    }
    private void recurringEditor(CashierJournal.Shift shift,long expected,RecurringJournal.Definition d,boolean archive){
        surface(archive?"Archive schedule":d==null?"New recurring schedule":"Revise recurring schedule");
        label("A revision supersedes unpaid dates. It must start after every paid occurrence. No cash moves.",16);
        String id=d==null?java.util.UUID.randomUUID().toString():d.id;
        EditText name=field("Name",InputType.TYPE_CLASS_TEXT,80),cat=field("Category",InputType.TYPE_CLASS_TEXT,80),value=field("Amount (PHP)",InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL,18),date=field("First due (YYYY-MM-DD)",InputType.TYPE_CLASS_TEXT,10);
        Spinner cadence=new Spinner(this);cadence.setContentDescription("Frequency");
        cadence.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"Daily","Weekly","Monthly"}));root.addView(cadence);
        cadence.setSelection(d==null?2:d.cadence.ordinal());date.setText(d==null?RecurringMath.today(System.currentTimeMillis()):d.nextDue);
        if(d!=null){name.setText(d.name);cat.setText(d.category);value.setText(java.math.BigDecimal.valueOf(d.amount,2).toPlainString());}
        if(archive){name.setEnabled(false);cat.setEnabled(false);value.setEnabled(false);cadence.setEnabled(false);}
        confirm("I confirm this schedule revision.",archive?"Archive schedule":"Save schedule",()->{
            String n=name.getText().toString(),c=cat.getText().toString(),f=date.getText().toString();long amount;
            try{amount=QuoteMath.parseCentavos(value.getText().toString());RecurringMath.date(f);}catch(RuntimeException ex){status.setText("Check amount and due date.");return;}
            RecurringMath.Cadence frequency=RecurringMath.Cadence.values()[cadence.getSelectedItemPosition()];
            receiptRead(store->store.saveOrdinaryRecurringDefinition(token,id,d==null?0:d.revision,n,c,amount,frequency,f,!archive),saved->recurringList(shift,expected,0));
        });button("Discard changes",()->recurringList(shift,expected,0));
    }
    private void recurringEntry(CashierJournal.Shift shift,long expected,RecurringJournal.Definition d){
        surface("Prepare due expense");label(d.name+" · "+d.nextDue+" · "+money(d.amount),18);
        EditText reason=field("Payment reason",InputType.TYPE_CLASS_TEXT,160);
        button("Review due expense",()->{
            String why;long after;try{why=StockMath.reason(reason.getText().toString());after=ShiftMath.drawerAfter(expected,ShiftMath.DrawerKind.EXPENSE,d.amount);}catch(RuntimeException ex){status.setText("Check reason and available cash.");return;}
            String id=java.util.UUID.randomUUID().toString();surface("Review due expense");
            label(d.name+" · "+d.nextDue+" · "+money(d.amount),18);label("Reason: "+why,16);label("Before: "+money(expected)+" · Proposed after: "+money(after),16);
            confirm("I confirm the reviewed occurrence.","Save pending recurring expense",()->recurringMutation(id,store->store.stageOrdinaryRecurringExpense(token,shift.id,id,d.id,d.revision,d.nextIndex,d.nextDue,d.amount,d.category,why,expected)));
            button("Back to shift",this::reload);
        });button("Back to schedules",()->recurringList(shift,expected,0));
    }
    private void recurringMutation(String id,java.util.function.Function<CatalogStore,RecurringJournal.Occurrence> task){
        int ticket=++generation;surface("Checking saved recurring expense…");
        worker.execute(()->{
            if(!current(ticket))return;
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                RecurringJournal.Occurrence result=task.apply(store);post(ticket,()->recurringRecord(result));
            }catch(RuntimeException ex){post(ticket,()->{surface("Occurrence not confirmed. Recover original reference before retrying.");button("Check exact occurrence",()->openRecurring(id));button("Back to shift",this::reload);});}
        });
    }
    private void openRecurring(String id){receiptRead(store->store.authorizedOrdinaryRecurringExpense(token,id),this::recurringRecord);}
    private void recurringRecord(RecurringJournal.Occurrence occurrence){
        DrawerJournal.Request d=occurrence.drawer;surface("Recurring expense · "+d.state);
        label(occurrence.name+" · "+occurrence.dueDate+" · Revision "+occurrence.revision,18);
        label(d.category+" · "+money(d.amount),16);label("Reason: "+d.reason,16);label("Before: "+money(d.before)+" · Proposed after: "+money(d.after),16);label("Reference: "+d.id,14);
        if(d.cancelReason!=null)label("Cancellation: "+d.cancelReason,16);
        if("PENDING".equals(d.state)){
            confirm("I confirm the cash payment.","Apply saved recurring expense",()->recurringMutation(d.id,store->store.resolveOrdinaryRecurringExpense(token,d.id,true,null)));
            EditText reason=field("Cancellation reason",InputType.TYPE_CLASS_TEXT,160);
            button("Cancel saved expense",()->{String why;try{why=StockMath.reason(reason.getText().toString());}catch(RuntimeException ex){status.setText("Enter cancellation reason.");return;}recurringMutation(d.id,store->store.resolveOrdinaryRecurringExpense(token,d.id,false,why));});
        }
        button("Recurring expense history",()->recurringHistory(0));button("Back to shift",this::reload);
    }
    private void recurringHistory(int offset){
        receiptRead(store->store.authorizedOrdinaryRecurringHistory(token,offset,9),rows->{
            surface("Recurring expense history");if(rows.isEmpty())label("No occurrences.",16);
            for(int i=0;i<Math.min(8,rows.size());i++){RecurringJournal.Occurrence o=rows.get(i);button(o.name+" · "+o.dueDate+" · "+o.drawer.state,()->openRecurring(o.drawer.id));}
            if(offset>0)button("Previous occurrences",()->recurringHistory(offset-8));
            if(rows.size()>8)button("Next occurrences",()->recurringHistory(offset+8));button("Back to shift",this::reload);
        });
    }
    private void expenseMutation(String id,java.util.function.Function<CatalogStore,DrawerJournal.Request> task){
        int ticket=++generation;surface("Checking saved expense…");
        worker.execute(()->{
            if(!current(ticket))return;
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                DrawerJournal.Request r=task.apply(store);post(ticket,()->expenseRecord(r));
            }catch(RuntimeException ex){post(ticket,()->{surface("Expense not confirmed. Recover the original request before retrying.");
                button("Check exact expense",()->receiptRead(store->store.authorizedOrdinaryDrawer(token,id),this::expenseRecord));button("Back to shift",this::reload);});}
        });
    }
    private void expenseRecord(DrawerJournal.Request r){
        surface("Expense: "+r.state);label(r.kind+" · "+money(r.amount),18);label("Category: "+r.category,16);label("Reason: "+r.reason,16);
        label("Cash before: "+money(r.before),16);label("Proposed cash after: "+money(r.after),16);label("Reference: "+r.id,14);
        if(r.cancelReason!=null)label("Cancellation reason: "+r.cancelReason,16);
        if("PENDING".equals(r.state)&&r.kind==ShiftMath.DrawerKind.EXPENSE){
            confirm("I confirm the cash expense.","Apply expense",()->expenseMutation(r.id,store->store.resolveOrdinaryDrawer(token,r.id,true,null)));
            EditText reason=field("Cancellation reason",InputType.TYPE_CLASS_TEXT,160);
            button("Cancel expense",()->{String note;try{note=StockMath.reason(reason.getText().toString());}catch(RuntimeException ex){status.setText("Enter a cancellation reason.");return;}expenseMutation(r.id,store->store.resolveOrdinaryDrawer(token,r.id,false,note));});
        }
        button("Expense history",()->expenseHistory(0));button("Back to shift",this::reload);
    }
    private void expenseHistory(int offset){
        receiptRead(store->store.authorizedOrdinaryDrawerHistory(token,offset,9),rows->{
            surface("Expense and drawer history");
            if(rows.isEmpty())label("No records",16);
            for(int i=0;i<Math.min(8,rows.size());i++){DrawerJournal.Request r=rows.get(i);
                button(r.kind+" · "+r.state+" · "+money(r.amount),()->openExpense(r.id));}
            if(offset>0)button("Previous expenses",()->expenseHistory(offset-8));
            if(rows.size()>8)button("Next expenses",()->expenseHistory(offset+8));button("Back to shift",this::reload);
        });
    }
    private static String jobLabel(ProductionWorkflow.Status status){
        return status.name().replace('_',' ').toLowerCase(java.util.Locale.ROOT);
    }
    private void jobList(int offset){
        receiptRead(store->store.authorizedOrdinaryJobs(token,offset),rows->{
            surface("Production jobs");
            if(rows.isEmpty())label("No jobs. Open a recorded receipt to create one.",16);
            for(int i=0;i<Math.min(8,rows.size());i++){ProductionJournal.Job j=rows.get(i);
                button(j.service+" · "+jobLabel(j.status)+" · "+j.receipt,()->jobOpen(j.receipt));}
            if(offset>0)button("Previous jobs",()->jobList(offset-8));
            if(rows.size()>8)button("Next jobs",()->jobList(offset+8));
            button("Back to shift",this::reload);
        });
    }
    private void jobOpen(String id){
        receiptRead(store->store.findAuthorizedOrdinaryJob(token,id),job->{
            if(job!=null){jobDetail(job);return;}
            surface("Create production job");label("Receipt: "+id,16);
            jobConfirm(id,0,ProductionWorkflow.Status.PENDING);
            button("Back to shift",this::reload);
        });
    }
    private void jobDetail(ProductionJournal.Job job){
        surface("Production job: "+jobLabel(job.status));label(job.service,20);
        label("Receipt: "+job.receipt,14);label("Revision: "+job.revision,14);
        label("Total: "+money(job.financial.total),16);label("Outstanding: "+money(job.financial.balance),16);
        label("Payment: "+job.financial.payment,16);label("Last note: "+job.note,16);
        if(job.pendingCompensation)label("Resolve pending compensation first.",16);
        else if(job.financial.reversed())label("Receipt reversed. Production progression blocked.",16);
        else{
            if(job.status==ProductionWorkflow.Status.READY_FOR_PICKUP&&job.financial.balance>0)label("Release blocked: collect outstanding payment first.",16);
            for(ProductionWorkflow.Status next:ProductionWorkflow.allowed(job.status,job.financial))
                button("Move to "+jobLabel(next),()->{
                    surface("Confirm production transition");label(jobLabel(job.status)+" → "+jobLabel(next),18);
                    label("Outstanding: "+money(job.financial.balance),16);
                    jobConfirm(job.receipt,job.revision,next);button("Back to job",()->jobOpen(job.receipt));
                });
        }
        button("Job event history",()->jobHistory(job.receipt,0));
        button("Reload job",()->jobOpen(job.receipt));
        button("Production jobs",()->jobList(0));button("Back to shift",this::reload);
    }
    private void jobConfirm(String id,long prior,ProductionWorkflow.Status next){
        EditText note=field("Production note",InputType.TYPE_CLASS_TEXT,160);
        String event=java.util.UUID.randomUUID().toString();
        confirm("I confirm this production change.",prior==0?"Create job":"Confirm transition",()->{
            String raw=note.getText().toString();
            try{CustomerJournal.text(raw,160,true);}catch(RuntimeException ex){status.setText("Enter a production note.");return;}
            int ticket=++generation;surface("Saving production change…");
            worker.execute(()->{
                if(!current(ticket))return;
                try(CatalogStore store=new CatalogStore(getApplicationContext())){
                    ProductionJournal.Job result=store.appendAuthorizedOrdinaryJob(token,id,event,prior,next,raw);
                    post(ticket,()->jobDetail(result));
                }catch(RuntimeException ex){post(ticket,()->{surface("Production change not confirmed. Reload the recorded job before retrying.");
                    button("Reload exact job",()->jobOpen(id));button("Back to shift",this::reload);});}
            });
        });
    }
    private void jobHistory(String id,int offset){
        receiptRead(store->store.authorizedOrdinaryJobHistory(token,id,offset),rows->{
            surface("Job event history");
            for(int i=0;i<Math.min(8,rows.size());i++){ProductionJournal.Event e=rows.get(i);
                label("#"+e.revision+" · "+jobLabel(ProductionWorkflow.Status.valueOf(e.status)),18);
                label(e.actor+" · Account revision "+e.actorRevision+" · "+new java.util.Date(e.created),14);label(e.note,16);}
            if(offset>0)button("Previous events",()->jobHistory(id,offset-8));
            if(rows.size()>8)button("Next events",()->jobHistory(id,offset+8));
            button("Back to job",()->jobOpen(id));
        });
    }
    private void quoteServices(int offset){
        receiptRead(store->store.authorizedOrdinaryCheckoutServices(token,offset),page->{
            surface("Choose quotation service");
            for(CatalogEntry e:page.entries)button(e.name,()->receiptRead(store->store.authorizedOrdinaryCheckoutSelection(token,e.id,e.revision),v->showSaleForm(null,v,null,true)));
            if(offset>0)button("Previous services",()->quoteServices(offset-8));
            if(page.more)button("Next services",()->quoteServices(offset+8));
            button("Back to shift",this::reload);
        });
    }
    private void quoteReview(CatalogStore.CheckoutSelection selected,SavedQuotation q,CustomerLinkJournal.Selection customer){
        surface("Review quotation");label(q.serviceName,20);label("Total: "+money(q.totalCentavos),20);
        label("Estimated material cost: "+money(q.materialCostCentavos),16);
        label("Stock is not reserved. Conversion checks current terms.",14);
        label("Customer: "+(customer==null?"Walk-in / unassigned":customer.name),16);
        button("Choose quotation customer",()->quoteCustomers(selected,q,0));
        if(customer!=null)button("Clear customer",()->quoteReview(selected,q,null));
        confirm("I confirm the quotation terms.","Save quotation",()->receiptRead(store->store.saveAuthorizedOrdinaryQuotation(token,selected,q,customer),this::quoteDetail));
        button("Check saved quotations",()->quoteHistory(0));button("Back to shift",this::reload);
    }
    private void quoteCustomers(CatalogStore.CheckoutSelection selected,SavedQuotation q,int offset){
        receiptRead(store->store.authorizedOrdinaryQuotationCustomers(token,"",offset,9),rows->{
            surface("Choose quotation customer");
            for(int i=0;i<Math.min(8,rows.size());i++){CustomerLinkJournal.Selection c=rows.get(i);button(c.name,()->quoteReview(selected,q,c));}
            if(offset>0)button("Previous customers",()->quoteCustomers(selected,q,offset-8));
            if(rows.size()>8)button("Next customers",()->quoteCustomers(selected,q,offset+8));
            button("Back to quotation",()->quoteReview(selected,q,null));
        });
    }
    private void quoteHistory(int offset){
        receiptRead(store->store.authorizedOrdinaryQuotationHistory(token,offset),page->{
            surface("Saved quotations");
            for(QuotationJournal.Record q:page.rows)button(q.historical().serviceName+" · "+money(q.total)+" · "+q.id,()->quoteOpen(q.id));
            if(offset>0)button("Previous quotations",()->quoteHistory(offset-8));
            if(page.more)button("Next quotations",()->quoteHistory(offset+8));button("Back to shift",this::reload);
        });
    }
    private void quoteOpen(String id){receiptRead(store->store.authorizedOrdinaryQuotation(token,id),this::quoteDetail);}
    private void quoteDetail(QuotationJournal.Record q){
        SavedQuotation.Historical h=q.historical();surface("Saved quotation");label(h.serviceName,20);label("Total: "+money(q.total),18);
        label("Reference: "+q.id,14);label("Customer: "+(q.customerName==null?"Walk-in / unassigned":q.customerName),16);
        if(q.cancelled)label("Cancelled: "+q.cancelReason,16);
        else if(q.cashCheckout!=null)button("Open cash receipt",()->receiptPreview(q.cashCheckout,false,()->quoteOpen(q.id)));
        else if(q.creditCheckout!=null)button("Open credit receipt",()->receiptPreview(q.creditCheckout,true,()->quoteOpen(q.id)));
        else{
            button("Pre-sale production job", () -> openQuoteJob(q));
            if(q.convertible)button("Review quotation conversion",()->receiptRead(store->store.activeOrdinaryShift(token),shift->{if(shift==null){surface("Open a shift before conversion.");button("Back to shift",this::reload);}else quoteTender(q,shift.id);}));
            EditText reason=field("Cancellation reason",InputType.TYPE_CLASS_TEXT,160);
            button("Cancel quotation",()->{String note=reason.getText().toString();receiptRead(store->store.cancelAuthorizedOrdinaryQuotation(token,q.id,note),this::quoteDetail);});
        }
        button("Reload quotation",()->quoteOpen(q.id));button("Saved quotations",()->quoteHistory(0));button("Back to shift",this::reload);
    }
    private void openQuoteJob(QuotationJournal.Record quote) {
        receiptRead(store -> store.ordinaryQuoteJob(token, quote.id), job -> {
            surface("Pre-sale production job");
            label(quote.historical().serviceName, 20);
            label("Quote " + quote.id, 16);
            if (job == null) {
                quoteJobAction(quote, 0, ProductionWorkflow.Status.QUOTATION, "Create job");
            } else {
                label(jobLabel(ProductionWorkflow.Status.valueOf(job.status)), 18);
                label(job.note, 16);
                if ("QUOTATION".equals(job.status)) {
                    quoteJobAction(quote, job.revision, ProductionWorkflow.Status.AWAITING_APPROVAL, "Send for approval");
                } else if ("AWAITING_APPROVAL".equals(job.status)) {
                    quoteJobAction(quote, job.revision, ProductionWorkflow.Status.QUOTATION, "Return to quotation");
                }
                if ("QUOTATION".equals(job.status) || "AWAITING_APPROVAL".equals(job.status))
                    quoteJobAction(quote, job.revision, ProductionWorkflow.Status.CANCELLED, "Cancel job");
            }
            button("Back to quotation", () -> quoteOpen(quote.id));
        });
    }

    private void quoteJobAction(QuotationJournal.Record quote, long revision, ProductionWorkflow.Status target, String action) {
        button(action, () -> {
            surface(action);
            label(quote.historical().serviceName, 20);
            EditText note = field("Production note", InputType.TYPE_CLASS_TEXT, 160);
            String eventId = java.util.UUID.randomUUID().toString();
            confirm("I confirm this production change.", action, () -> {
                String reason = note.getText().toString().trim();
                if (reason.isEmpty()) {
                    note.setError("Enter a production note.");
                    return;
                }
                receiptRead(store -> store.appendOrdinaryQuoteJob(token, quote.id, eventId, revision, target, reason),
                        saved -> openQuoteJob(quote));
            });
            button("Back to job", () -> openQuoteJob(quote));
        });
    }

    private void quoteTender(QuotationJournal.Record q,String shift){
        surface("Quotation conversion");label("Total: "+money(q.total),20);
        EditText tender=number("Cash received (PHP)","",true);
        button("Review cash conversion",()->{final long paid;try{paid=QuoteMath.parseCentavos(tender.getText().toString());}catch(RuntimeException ex){status.setText("Enter valid tender.");return;}
            String id=java.util.UUID.randomUUID().toString();
            receiptRead(store->store.prepareAuthorizedOrdinaryQuotationCash(token,shift,q.id,id,paid),plan->{
                surface("Confirm cash conversion");label(CheckoutPreview.render(plan),16);
                confirm("I confirm payment and conversion.","Record cash conversion",()->receiptRead(store->store.convertAuthorizedOrdinaryQuotationCash(token,shift,q.id,plan),r->quoteOpen(q.id)));
                button("Reload quotation",()->quoteOpen(q.id));
            });
        });
        if(q.customer!=null)button("Review credit conversion",()->{final long paid;try{paid=QuoteMath.parseCentavos(tender.getText().toString());}catch(RuntimeException ex){status.setText("Enter valid tender.");return;}
            String id=java.util.UUID.randomUUID().toString();
            receiptRead(store->store.prepareAuthorizedOrdinaryQuotationCredit(token,shift,q.id,id,paid),plan->{
                surface("Confirm credit conversion");label("Total: "+money(plan.total),18);label("Paid: "+money(plan.paid),16);label("Balance: "+money(plan.total-plan.paid),16);
                confirm("I confirm payment and conversion.","Record credit conversion",()->receiptRead(store->store.convertAuthorizedOrdinaryQuotationCredit(token,shift,q.id,plan),r->quoteOpen(q.id)));
                button("Reload quotation",()->quoteOpen(q.id));
            });
        });
        button("Back to quotation",()->quoteOpen(q.id));
    }
    private void loadServices(String shift,int offset){loadServices(shift,offset,null);}
    private void loadServices(String shift,int offset,CustomerLinkJournal.Selection customer){
        int ticket=++generation;surface("Loading active services…");
        worker.execute(()->{
            if(!current(ticket))return;
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                java.util.List<CheckoutJournal.Record> pending=store.pendingAuthorizedOrdinaryCheckouts(token,shift,50);
                if(!pending.isEmpty()){post(ticket,()->showPending(shift,pending));return;}
                CatalogStore.CatalogPage page=store.authorizedOrdinaryCheckoutServices(token,offset);
                post(ticket,()->{
                    surface("Select a service");
                    for(CatalogEntry e:page.entries)button(e.name,()->selectService(shift,e,customer));
                    if(offset>0)button("Previous services",()->loadServices(shift,Math.max(0,offset-TrainingForms.PAGE_SIZE),customer));
                    if(page.more)button("Next services",()->loadServices(shift,offset+TrainingForms.PAGE_SIZE,customer));
                    button("Back to shift",this::reload);
                });
            }catch(RuntimeException ex){post(ticket,()->checkoutError(shift,null));}
        });
    }
    private void selectService(String shift,CatalogEntry item,CustomerLinkJournal.Selection customer){
        int ticket=++generation;surface("Checking service…");
        worker.execute(()->{
            if(!current(ticket))return;
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                CatalogStore.CheckoutSelection selection=store.authorizedOrdinaryCheckoutSelection(token,item.id,item.revision);
                post(ticket,()->showSaleForm(shift,selection,customer));
            }catch(RuntimeException ex){post(ticket,()->checkoutError(shift,null));}
        });
    }
    private EditText number(String hint,String value,boolean decimal){
        EditText x=field(hint,InputType.TYPE_CLASS_NUMBER|(decimal?InputType.TYPE_NUMBER_FLAG_DECIMAL:0),18);x.setText(value);return x;
    }
    private void showSaleForm(String shift,CatalogStore.CheckoutSelection selected,CustomerLinkJournal.Selection customer){showSaleForm(shift,selected,customer,false);}
    private void showSaleForm(String shift,CatalogStore.CheckoutSelection selected,CustomerLinkJournal.Selection customer,boolean quotation){
        surface("Review service: "+selected.service.name);
        label(PricingProfile.label(selected.profile.method)+" · "+money(selected.service.centavos),16);
        boolean document=selected.profile.pagesAndCopies;
        PricingMath.Method method=selected.profile.method;
        boolean measured=method==PricingMath.Method.PER_SQFT||method==PricingMath.Method.PER_LINEAR_FT||method==PricingMath.Method.PER_METER;
        EditText count=document?null:number("Quantity","1",false);
        EditText pages=document?number("Pages per copy","1",false):null,copies=document?number("Copies","1",false):null;
        EditText width=measured?number("Width / length","",true):null,height=method==PricingMath.Method.PER_SQFT?number("Height","",true):null;
        Spinner unit=measured?new Spinner(this):null;
        if(unit!=null){unit.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,PricingMath.DimensionUnit.values()));root.addView(unit);}
        boolean perPrintedPage=document&&method==PricingMath.Method.PER_PAGE&&ServiceVariant.PAGE.equals(selected.service.unit);
        if(perPrintedPage&&selected.hasMaterials)label("Material usage follows pages × copies.",16);
        Spinner basis=selected.hasMaterials&&!perPrintedPage&&selected.profile.needsAdvancedQuote()?new Spinner(this):null;
        if(basis!=null){label("Material usage basis",16);basis.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new CheckoutPlan.UsageBasis[]{CheckoutPlan.UsageBasis.BILLABLE_UNIT,CheckoutPlan.UsageBasis.PRODUCED_ITEM}));root.addView(basis);}
        if(customer!=null)label("Customer: "+customer.name+" · enter 0 for unpaid",16);
        if(!quotation)amount=number("Cash received (PHP)","",true);
        button(quotation?"Review quotation":customer==null?"Review cash checkout":"Review credit checkout",()->{
            final CheckoutPlan.Inputs input;
            try{
                input=new CheckoutPlan.Inputs(count==null?1:Integer.parseInt(count.getText().toString()),pages==null?1:Integer.parseInt(pages.getText().toString()),copies==null?1:Integer.parseInt(copies.getText().toString()),
                    width==null?null:width.getText().toString(),height==null?null:height.getText().toString(),unit==null?null:(PricingMath.DimensionUnit)unit.getSelectedItem(),
                    !selected.hasMaterials?CheckoutPlan.UsageBasis.NONE:basis==null?CheckoutPlan.UsageBasis.BILLABLE_UNIT:(CheckoutPlan.UsageBasis)basis.getSelectedItem(),quotation?0:QuoteMath.parseCentavos(amount.getText().toString()));
            }catch(RuntimeException ex){status.setText("Check quantity, dimensions and cash received.");return;}
            if(quotation){String id=java.util.UUID.randomUUID().toString();receiptRead(store->store.prepareAuthorizedOrdinaryQuotation(token,id,selected,input),q->quoteReview(selected,q,null));return;}
            int ticket=++generation;String id=java.util.UUID.randomUUID().toString();surface("Calculating authoritative checkout…");
            worker.execute(()->{
                if(!current(ticket))return;
                try(CatalogStore store=new CatalogStore(getApplicationContext())){
                    if(customer==null){CheckoutPlan.Proposal p=store.prepareAuthorizedOrdinaryCheckout(token,shift,id,selected,input);post(ticket,()->showReview(shift,p));}
                    else{CreditCheckoutPlan p=store.prepareAuthorizedOrdinaryCreditCheckout(token,shift,id,selected,customer,input);post(ticket,()->showCreditReview(shift,customer,p));}
                }catch(RuntimeException ex){post(ticket,()->{showSaleForm(shift,selected,customer);status.setText("Checkout refused. Check tender, pricing and stock.");});}
            });
        });
        button("Back to services",()->{if(quotation)quoteServices(0);else loadServices(shift,0,customer);});
    }
    private <T> void creditWork(String shift,String message,java.util.function.Function<CatalogStore,T> task,java.util.function.Consumer<T> render){
        creditWork(shift,message,null,false,task,render);
    }
    private <T> void creditWork(String shift,String message,String exactId,boolean collection,java.util.function.Function<CatalogStore,T> task,java.util.function.Consumer<T> render){
        int ticket=++generation;surface(message);
        worker.execute(()->{
            if(!current(ticket))return;
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                T result=task.apply(store);post(ticket,()->render.accept(result));
            }catch(RuntimeException ex){post(ticket,()->{
                surface("Operation could not be confirmed. Check saved requests before retrying.");
                if(exactId!=null)button("Check exact transaction",()->{
                    if(collection)creditWork(shift,"Checking collection…",exactId,true,store->store.authorizedOrdinaryCollection(token,exactId),r->showCollectionRecord(shift,r));
                    else creditWork(shift,"Checking credit…",exactId,false,store->store.authorizedOrdinaryCreditCheckout(token,exactId),r->showCreditRecord(shift,r));
                });
                button("Recover credit or collection",()->recoverCredit(shift));button("Back to shift",this::reload);
            });}
        });
    }
    private void loadCreditCustomers(String shift,String search,int offset){
        creditWork(shift,"Loading active customers…",store->store.authorizedOrdinaryCheckoutCustomers(token,shift,search,offset,11),rows->{
            surface("Select credit customer");
            EditText q=field("Customer search",InputType.TYPE_CLASS_TEXT,80);q.setText(search);
            button("Search customers",()->loadCreditCustomers(shift,q.getText().toString(),0));
            for(int i=0;i<Math.min(10,rows.size());i++){CustomerLinkJournal.Selection c=rows.get(i);button(c.name,()->loadServices(shift,0,c));}
            if(offset>0)button("Previous customers",()->loadCreditCustomers(shift,search,offset-10));
            if(rows.size()>10)button("Next customers",()->loadCreditCustomers(shift,search,offset+10));
            button("Back to shift",this::reload);
        });
    }
    private LinearLayout paymentReview(LinearLayout parent,String secondaryLabel,long total,String tenderLabel,long tender,long secondary){
        LinearLayout panel=new LinearLayout(this);
        panel.setId(R.id.ordinary_checkout_payment_review);
        panel.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams layout=new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,LinearLayout.LayoutParams.WRAP_CONTENT);
        layout.topMargin=dp(16);
        parent.addView(panel,layout);
        TextView heading=reviewText(panel,"Payment summary",18,true);
        if(android.os.Build.VERSION.SDK_INT>=28)heading.setAccessibilityHeading(true);
        reviewText(panel,"Total: "+money(total),18,false);
        reviewText(panel,tenderLabel+": "+money(tender),18,false);
        reviewText(panel,secondaryLabel+": "+money(secondary),24,true);
        reviewText(panel,"Not recorded yet. Saving keeps this checkout pending.",14,false);
        return panel;
    }
    private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
    private TextView reviewText(LinearLayout panel,String message,int size,boolean bold){
        TextView text=new TextView(this);
        text.setText(message);text.setTextSize(size);
        if(bold)text.setTypeface(text.getTypeface(),android.graphics.Typeface.BOLD);
        panel.addView(text);
        return text;
    }
    private void showCreditReview(String shift,CustomerLinkJournal.Selection customer,CreditCheckoutPlan p){
        surface("Review credit checkout");
        OperatorLayout.Panes review=OperatorLayout.panes(root);
        OperatorLayout.heading(reviewText(review.first,customer.name,20,true));
        for(CheckoutPlan.Consumption m:p.materials)reviewText(review.first,m.name+" · stock deduction "+java.math.BigDecimal.valueOf(m.quantityMilli,3).toPlainString()+" "+m.unit,14,false);
        LinearLayout panel=paymentReview(review.second,"Balance",p.total,"Paid",p.paid,p.owed);
        consentAction(panel,"I confirm the reviewed credit sale.","Save pending credit",()->creditWork(shift,"Saving credit…",p.id,false,store->store.stageAuthorizedOrdinaryCreditCheckout(token,shift,p),r->showCreditRecord(shift,r)));
        button("Cancel review",this::reload);
    }
    private void showCreditRecord(String shift,CreditCheckoutJournal.Record r){
        surface("Credit checkout: "+r.state);label(r.customerName,20);label(r.serviceName,16);label("Transaction: "+r.id,14);label("Total: "+money(r.total),18);label("Paid: "+money(r.paid),18);label("Balance: "+money(r.total-r.paid),18);
        if("PENDING".equals(r.state)){
            confirm("I confirm the payment and customer balance.","Record credit sale",()->creditWork(shift,"Recording credit…",r.id,false,store->store.applyAuthorizedOrdinaryCreditCheckout(token,r.id,r.fingerprint),v->showCreditRecord(shift,v)));
            EditText reason=field("Cancellation reason",InputType.TYPE_CLASS_TEXT,160);
            button("Cancel pending credit",()->{String note=reason.getText().toString();try{StockMath.reason(note);}catch(RuntimeException e){status.setText("Enter a cancellation reason.");return;}creditWork(shift,"Cancelling credit…",r.id,false,store->store.cancelAuthorizedOrdinaryCreditCheckout(token,r.id,r.fingerprint,note),v->showCreditRecord(shift,v));});
        }else if("APPLIED".equals(r.state)){label("Recorded local sale · NOT A TAX DOCUMENT",16);button("Preview / reprint receipt",()->receiptPreview(r.id,true,this::reload));}
        button("Back to shift",this::reload);
    }
    private void loadDebtors(String shift,String search,int offset){
        creditWork(shift,"Loading balances…",store->store.authorizedOrdinaryDebtors(token,shift,search,offset,11),rows->{
            surface("Select customer balance");
            EditText q=field("Customer search",InputType.TYPE_CLASS_TEXT,80);q.setText(search);
            button("Search balances",()->loadDebtors(shift,q.getText().toString(),0));
            for(int i=0;i<Math.min(10,rows.size());i++){ReceivableJournal.Debtor d=rows.get(i);button(d.name+" · "+balance(d.outstanding),()->showCollectionForm(shift,d));}
            if(offset>0)button("Previous balances",()->loadDebtors(shift,search,offset-10));
            if(rows.size()>10)button("Next balances",()->loadDebtors(shift,search,offset+10));
            if(rows.isEmpty())label("No outstanding balances.",16);
            button("Back to shift",this::reload);
        });
    }
    private static String balance(java.math.BigInteger cents){return "PHP "+new java.math.BigDecimal(cents,2).toPlainString();}
    private void showCollectionForm(String shift,ReceivableJournal.Debtor d){
        surface("Collect balance: "+d.name);label("Outstanding: "+balance(d.outstanding),18);
        amount=number("Collection amount (PHP)","",true);
        button("Review collection",()->{
            long paid;try{paid=QuoteMath.parseCentavos(amount.getText().toString());}catch(RuntimeException e){status.setText("Enter a valid collection amount.");return;}
            String id=java.util.UUID.randomUUID().toString();
            creditWork(shift,"Reviewing collection…",store->store.prepareAuthorizedOrdinaryCollection(token,shift,id,d.id,d.revision,paid),p->{
                surface("Review collection");label(d.name,20);label("Payment: "+money(p.collection.amount),18);label("Remaining: "+balance(p.collection.outstandingAfter),18);
                label("Drawer after: "+money(p.collection.drawerAfter),16);
                confirm("I confirm the reviewed collection.","Save pending collection",()->creditWork(shift,"Saving collection…",p.id,true,store->store.stageAuthorizedOrdinaryCollection(token,p),r->showCollectionRecord(shift,r)));
                button("Cancel review",this::reload);
            });
        });button("Back to shift",this::reload);
    }
    private void showCollectionRecord(String shift,ReceivableJournal.Record r){
        surface("Collection: "+r.state);label(r.customerName,20);label("Transaction: "+r.id,14);label("Payment: "+money(r.amount),18);label("Drawer after: "+money(r.after),18);
        if("PENDING".equals(r.state)){
            confirm("I confirm receipt of the collection.","Record collection",()->creditWork(shift,"Recording collection…",r.id,true,store->store.applyAuthorizedOrdinaryCollection(token,r.id,r.fingerprint),v->showCollectionRecord(shift,v)));
            EditText reason=field("Cancellation reason",InputType.TYPE_CLASS_TEXT,160);
            button("Cancel pending collection",()->{String note=reason.getText().toString();try{StockMath.reason(note);}catch(RuntimeException e){status.setText("Enter a cancellation reason.");return;}creditWork(shift,"Cancelling collection…",r.id,true,store->store.cancelAuthorizedOrdinaryCollection(token,r.id,r.fingerprint,note),v->showCollectionRecord(shift,v));});
        }
        button("Back to shift",this::reload);
    }
    private void recoverCredit(String shift){
        creditWork(shift,"Checking pending credit…",store->store.pendingAuthorizedOrdinaryCreditCheckout(token,shift),credit->{
            if(credit!=null){showCreditRecord(shift,credit);return;}
            creditWork(shift,"Checking pending collection…",store->store.pendingAuthorizedOrdinaryCollection(token,shift),r->{
                if(r!=null)showCollectionRecord(shift,r);else {surface("No pending credit or collection.");button("Back to shift",this::reload);}
            });
        });
    }
    private void showReview(String shift,CheckoutPlan.Proposal p){
        surface("Review cash checkout");
        OperatorLayout.Panes review=OperatorLayout.panes(root);
        OperatorLayout.heading(reviewText(review.first,p.serviceName,20,true));
        for(CheckoutPlan.Consumption m:p.materials)reviewText(review.first,m.name+" · stock deduction "+java.math.BigDecimal.valueOf(m.quantityMilli,3).toPlainString()+" "+m.unit,14,false);
        LinearLayout panel=paymentReview(review.second,"Change",p.totalCentavos,"Cash received",p.receivedCentavos,p.changeCentavos);
        consentAction(panel,"I confirm the reviewed checkout.","Save pending checkout",()->{
            int ticket=++generation;surface("Saving pending checkout…");
            worker.execute(()->{
                if(!current(ticket))return;
                try(CatalogStore store=new CatalogStore(getApplicationContext())){
                    CheckoutJournal.Record record=store.stageAuthorizedOrdinaryCheckout(token,shift,p);
                    post(ticket,()->showRecord(shift,record));
                }catch(RuntimeException ex){post(ticket,()->checkoutError(shift,p.requestId));}
            });
        });
        button("Cancel review",()->loadServices(shift,0));
    }
    private void loadPending(String shift){
        int ticket=++generation;surface("Checking saved pending transactions…");
        worker.execute(()->{
            if(!current(ticket))return;
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                java.util.List<CheckoutJournal.Record> records=store.pendingAuthorizedOrdinaryCheckouts(token,shift,50);
                post(ticket,()->showPending(shift,records));
            }catch(RuntimeException ex){post(ticket,()->checkoutError(shift,null));}
        });
    }
    private void showPending(String shift,java.util.List<CheckoutJournal.Record> records){
        surface(records.isEmpty()?"No pending checkout.":"Resolve saved pending checkout");
        for(CheckoutJournal.Record r:records)button(r.serviceName+" · "+money(r.total)+" · "+r.id,()->showRecord(shift,r));
        button("Back to shift",this::reload);
    }
    private void showRecord(String shift,CheckoutJournal.Record r){
        surface("Checkout: "+r.state);label(r.serviceName,20);label("Transaction: "+r.id,14);
        label("Total: "+money(r.total),18);label("Cash received: "+money(r.received),18);label("Change: "+money(r.change),18);
        if("PENDING".equals(r.state)){
            confirm("I confirm receipt of cash and authorize the recorded sale.","Record cash sale",()->resolveSale(shift,r,true,null));
            EditText reason=field("Cancellation reason",InputType.TYPE_CLASS_TEXT,160);
            button("Cancel pending checkout",()->{
                String note;try{note=StockMath.reason(reason.getText().toString());}catch(RuntimeException ex){status.setText("Enter a cancellation reason.");return;}
                resolveSale(shift,r,false,note);
            });
        }else if("APPLIED".equals(r.state)){label("Recorded local sale · NOT A TAX DOCUMENT",16);button("Preview / reprint receipt",()->receiptPreview(r.id,false,this::reload));}
        button("Back to shift",this::reload);
    }
    private void resolveSale(String shift,CheckoutJournal.Record r,boolean apply,String reason){
        int ticket=++generation;surface("Resolving exact saved transaction…");
        worker.execute(()->{
            if(!current(ticket))return;
            try(CatalogStore store=new CatalogStore(getApplicationContext())){
                CheckoutJournal.Record result=apply?store.applyAuthorizedOrdinaryCheckout(token,r.id,r.fingerprint):store.cancelAuthorizedOrdinaryCheckout(token,r.id,r.fingerprint,reason);
                post(ticket,()->showRecord(shift,result));
            }catch(RuntimeException ex){post(ticket,()->checkoutError(shift,r.id));}
        });
    }
    private void checkoutError(String shift,String request){
        surface("Checkout outcome unavailable. Review saved transaction before retrying.");
        if(request!=null)button("Check exact transaction",()->{
            int ticket=++generation;surface("Checking transaction…");
            worker.execute(()->{
                if(!current(ticket))return;
                try(CatalogStore store=new CatalogStore(getApplicationContext())){
                    CheckoutJournal.Record record=store.authorizedOrdinaryCheckout(token,request);
                    post(ticket,()->{if(record==null)checkoutError(shift,null);else showRecord(shift,record);});
                }catch(RuntimeException ex){post(ticket,()->checkoutError(shift,request));}
            });
        });
        else button("Recover pending checkout",()->loadPending(shift));
        button("Close",this::finish);
    }
    private void confirm(String message,String action,Runnable work){
        consentAction(root,message,action,work);
    }
    private void consentAction(LinearLayout parent,String message,String action,Runnable work){
        CheckBox consent=new CheckBox(this);consent.setText(message);consent.setSaveEnabled(false);parent.addView(consent);
        Button commit=new Button(this);commit.setText(action);parent.addView(commit);commit.setEnabled(false);
        OperatorLayout.touch(consent);OperatorLayout.touch(commit);
        commit.setOnClickListener(v->{if(consent.isChecked()&&foreground)work.run();});
        consent.setOnCheckedChangeListener((v,checked)->commit.setEnabled(checked));
    }
    private interface Mutation{void run(CatalogStore store);}
    private void mutate(Mutation m,String message){
        int t=++generation;surface("Checking shift…");
        worker.execute(()->{
            if(!current(t))return;
            try(CatalogStore store=new CatalogStore(getApplicationContext())){m.run(store);refresh(store,t,message);}
            catch(RuntimeException ex){post(t,()->{surface("Shift change could not be confirmed. Reload before retrying.");button("Reload shift",this::reload);button("Close",this::finish);});}
        });
    }
    private void reload(){mutate(store->{},"Shift refreshed.");}
    private void revoke(){
        String prior=token;token=null;
        if(prior!=null)try(CatalogStore store=new CatalogStore(getApplicationContext())){store.signOutOrdinaryOperator(prior);}catch(RuntimeException ignored){}
    }
    @Override protected void onPause(){foreground=false;generation++;clear();worker.execute(this::revoke);super.onPause();}
    @Override protected void onDestroy(){worker.shutdown();super.onDestroy();}
}
