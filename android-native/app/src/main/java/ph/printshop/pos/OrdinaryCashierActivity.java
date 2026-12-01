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
    private Button button(String v,Runnable r){Button x=new Button(this);x.setText(v);root.addView(x);x.setOnClickListener(w->r.run());return x;}
    private EditText field(String hint,int type,int max){
        EditText x=new EditText(this);x.setHint(hint);x.setSingleLine(true);x.setSaveEnabled(false);x.setInputType(type);
        x.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(max)});
        if(android.os.Build.VERSION.SDK_INT>=26)x.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        root.addView(x);return x;
    }
    private void clear(){for(EditText x:new EditText[]{username,password,amount})if(x!=null)x.getText().clear();}
    private void surface(String message){
        clear();username=password=amount=null;
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        int p=Math.round(20*getResources().getDisplayMetrics().density);root.setPadding(p,p,p,p);scroll.addView(root);setContentView(scroll);
        label("Local cashier",24);label("Ordinary local database · shift controls · no sales screen yet",14);status=label(message,16);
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
        post(t,()->showShift(shift,expected,notice));
    }
    private static String money(long centavos){return String.format(java.util.Locale.ROOT,"PHP %d.%02d",centavos/100,centavos%100);}
    private void showShift(CashierJournal.Shift shift,long expected,String notice){
        surface(notice);
        if(shift==null){
            label("No open shift",20);amount=field("Opening cash (PHP)",InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL,18);
            confirm("I confirm the opening cash.","Open shift",()->{
                long value;try{value=ShiftMath.money(QuoteMath.parseCentavos(amount.getText().toString()));}
                catch(RuntimeException ex){status.setText("Enter a valid cash amount.");return;}
                String id=java.util.UUID.randomUUID().toString();mutate(store->store.openOrdinaryShift(token,id,value),"Shift opened.");
            });
        }else{
            label("Open shift",20);label("Expected cash: "+money(expected),18);
            amount=field("Counted cash (PHP)",InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL,18);
            confirm("I confirm the counted cash and reviewed expected balance.","Close shift",()->{
                long value;try{value=ShiftMath.money(QuoteMath.parseCentavos(amount.getText().toString()));}
                catch(RuntimeException ex){status.setText("Enter a valid cash amount.");return;}
                mutate(store->store.closeOrdinaryShift(token,shift.id,value,expected),"Shift closed.");
            });
        }
        button("Reload shift",this::reload);
        button("Sign out cashier",()->{worker.execute(this::revoke);showLogin("Signed out.");});
        button("Close",this::finish);
    }
    private void confirm(String message,String action,Runnable work){
        CheckBox consent=new CheckBox(this);consent.setText(message);consent.setSaveEnabled(false);root.addView(consent);
        Button commit=button(action,()->{if(consent.isChecked()&&foreground)work.run();});commit.setEnabled(false);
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
