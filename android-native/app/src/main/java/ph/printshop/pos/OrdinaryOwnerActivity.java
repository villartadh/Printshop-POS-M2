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

/** Local owner setup and session screen. No checkout or catalog mutation controls. */
public final class OrdinaryOwnerActivity extends Activity {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    // Worker-owned token. Never stored in an Intent, Bundle, preferences or a view.
    private String token;
    private int generation;
    private boolean foreground;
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
        text("Local owner account",24);text("Android preview · local device only · no sales enabled",14);
        username=password=repeat=recovery=recoveryRepeat=null;consent=null;action=null;
        status=text("",16);
    }
    private TextView text(String value,int size){
        TextView view=new TextView(this);view.setText(value);view.setTextSize(size);root.addView(view);return view;
    }
    private EditText field(String hint,boolean secret){
        EditText view=new EditText(this);view.setHint(hint);view.setSingleLine(true);view.setSaveEnabled(false);
        view.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(secret?128:32)});
        view.setInputType(InputType.TYPE_CLASS_TEXT|(secret?InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        if(android.os.Build.VERSION.SDK_INT>=26)view.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        root.addView(view);return view;
    }
    private Button button(String label,Runnable task){
        Button b=new Button(this);b.setText(label);root.addView(b);b.setOnClickListener(v->task.run());return b;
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
                    post(ticket,this::showSignedIn);
                }else{
                    if(migration)store.migrateOrdinaryOwner(user,pass,archive,true);else store.bootstrapOrdinaryOwner(user,pass);
                    post(ticket,()->{showForm(CatalogStore.OrdinaryOwnerState.CONFIGURED);status.setText("Owner setup completed. Sign in with your new password.");});
                }
            }catch(RuntimeException ex){post(ticket,()->{showForm(state);status.setText(configured?"Sign in denied. Check credentials or wait before retrying.":"Owner setup could not be completed. Reopen this screen to check account state.");});}
            finally{Arrays.fill(pass,'\0');Arrays.fill(archive,'\0');}
        });
    }
    private void showSignedIn(){
        surface();status.setText("Owner signed in. Catalog management is not yet available on this screen.");
        button("Sign out",()->{surface();status.setText("Signing out…");worker.execute(this::revoke);loadState();});
        button("Close",this::finish);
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
