package ph.printshop.pos;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.concurrent.Executor;

/** Explicit cash collection against the paired desktop; uncertain sends remain in private storage. */
final class DesktopCollectionPanel {
    interface Transport {
        byte[] send(SyncOriginPolicy origin,String bearer,String customer,byte[] body)throws IOException;
    }
    private static final Object PENDING_LOCK=new Object();
    private final Activity host;
    private final SyncSessionExchange.ActiveSession active;
    private final Executor worker;
    private final Runnable onRecorded;
    private final SharedPreferences pending;
    private final LinearLayout panel;
    private final TextView summary;
    private final EditText amount;
    private final Button review,confirm,edit;
    private SyncSessionExchange.Session session;
    private long generation;
    private String customer,customerName;
    private long balance;
    private SyncCollectionRequest reviewed;
    private boolean busy,stored,corrupt;
    Transport submitTransport=SyncHttpsTransport::collectCustomerCash;

    DesktopCollectionPanel(Activity host,LinearLayout root,SyncSessionExchange.ActiveSession active,Executor worker,Runnable onRecorded){
        this.host=host;this.active=active;this.worker=worker;this.onRecorded=onRecorded;
        pending=host.getSharedPreferences("desktop_collection_pending_v1",Context.MODE_PRIVATE);
        panel=new LinearLayout(host);panel.setOrientation(LinearLayout.VERTICAL);root.addView(panel);
        summary=new TextView(host);summary.setId(R.id.desktop_collection_summary);summary.setSaveEnabled(false);panel.addView(summary);
        TextView label=new TextView(host);label.setText("Cash received (PHP)");label.setLabelFor(R.id.desktop_collection_amount);panel.addView(label);
        amount=new EditText(host);amount.setId(R.id.desktop_collection_amount);amount.setSaveEnabled(false);
        amount.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        amount.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
        amount.setSingleLine(true);amount.setFilters(new InputFilter[]{new InputFilter.LengthFilter(16)});panel.addView(amount);
        review=button("Review desktop payment",R.id.desktop_collection_review);
        confirm=button("Record cash on desktop",R.id.desktop_collection_confirm);
        edit=button("Edit payment",R.id.desktop_collection_edit);
        review.setOnClickListener(v->review());confirm.setOnClickListener(v->send());
        edit.setOnClickListener(v->{if(!stored&&!busy){reviewed=null;renderSelection();}});
        bind(null);
    }
    private Button button(String text,int id){
        Button b=new Button(host);b.setText(text);b.setId(id);
        b.setMinHeight((int)(48*host.getResources().getDisplayMetrics().density));panel.addView(b);return b;
    }
    void bind(SyncSessionExchange.Session next){
        generation++;session=next;customer=null;customerName=null;balance=0;
        reviewed=null;busy=false;stored=false;corrupt=false;amount.setText("");summary.setText("");
        if(next!=null&&next.canCreateCustomer()){
            synchronized(PENDING_LOCK){
                String saved=pending.getString(SyncCustomerPending.scope(next),null);
                if(saved!=null)try{reviewed=SyncCollectionRequest.restore(saved);stored=true;}
                catch(IllegalArgumentException ex){corrupt=true;}
            }
        }
        renderSelection();
    }
    void clearSelection(){
        customer=null;customerName=null;balance=0;
        if(!busy&&!stored&&!corrupt){reviewed=null;amount.setText("");renderSelection();}
    }
    void select(String id,String name,Long outstanding){
        if(session==null||!session.canCreateCustomer()||busy||stored||corrupt)return;
        customer=id;customerName=name;balance=outstanding==null?0:outstanding;
        reviewed=null;amount.setText("");renderSelection();
    }
    private void show(Button button,boolean visible){
        button.setVisibility(visible?View.VISIBLE:View.GONE);button.setEnabled(visible&&!busy);
    }
    private void renderSelection(){
        boolean visible=corrupt||reviewed!=null||(customer!=null&&balance>0);
        panel.setVisibility(visible?View.VISIBLE:View.GONE);
        amount.setEnabled(visible&&!corrupt&&reviewed==null&&!busy);
        show(review,visible&&!corrupt&&reviewed==null);
        show(confirm,reviewed!=null);show(edit,reviewed!=null&&!stored);
        if(corrupt)summary.setText("Saved payment needs desktop reconciliation. Do not take payment again.");
        else if(reviewed!=null){
            confirm.setText(stored?"Retry saved payment":"Record cash on desktop");
            summary.setText(stored?"Saved payment · PHP "+money(reviewed.amountCentavos)+" · "+reviewed.customerId+
                "\nReference: "+reviewed.mutationId+"\nDo not take cash again.":
                "Record PHP "+money(reviewed.amountCentavos)+" cash for "+customerName+" on the desktop?");
        }else if(visible)summary.setText("Desktop cash collection · "+customerName+" · balance PHP "+money(balance));
    }
    private static String money(long value){return BigDecimal.valueOf(value,2).toPlainString();}
    private void review(){
        if(customer==null||balance<=0||busy||stored||corrupt||session==null||!Instant.now().isBefore(session.expires))return;
        try{reviewed=SyncCollectionRequest.review(customer,amount.getText().toString(),balance);renderSelection();}
        catch(IllegalArgumentException ex){summary.setText("Enter a positive cash amount that does not exceed the displayed balance.");}
    }
    private void send(){
        final var s=session;final var request=reviewed;
        if(s==null||request==null||busy||corrupt)return;
        final long epoch=active.epoch(), ticket=generation;
        if(active.match(s,epoch)!=s||!Instant.now().isBefore(s.expires))return;
        final String key=SyncCustomerPending.scope(s), record=request.pendingRecord();
        // Persist before sending. Never replace an unresolved request with a new reference.
        synchronized(PENDING_LOCK){
            String saved=pending.getString(key,null);
            if((saved!=null&&!record.equals(saved))||(saved==null&&!pending.edit().putString(key,record).commit())){
                summary.setText("Payment not sent. Check the saved payment before continuing.");return;
            }
        }
        stored=true;busy=true;renderSelection();
        final Transport sender=submitTransport;
        worker.execute(()->{
            boolean confirmed=false;
            try{
                byte[] reply=SyncSessionExchange.cashierExchange(active,s,epoch,request.bytes(),
                    (origin,bearer,body)->sender.send(origin,bearer,request.customerId,body));
                request.acknowledge(reply);
                synchronized(active){
                    if(active.match(s,epoch)!=s||!Instant.now().isBefore(s.expires))throw new IllegalStateException();
                    synchronized(PENDING_LOCK){
                        if(!record.equals(pending.getString(key,null))||!pending.edit().remove(key).commit())throw new IllegalStateException();
                    }
                }
                confirmed=true;
            }catch(IOException|RuntimeException ignored){/* Retain the exact pending request on any uncertainty. */}
            final boolean result=confirmed;
            host.runOnUiThread(()->{
                if(ticket!=generation||host.isFinishing()||host.isDestroyed()||active.match(s,epoch)!=s)return;
                busy=false;
                if(result){
                    stored=false;reviewed=null;customer=null;customerName=null;balance=0;amount.setText("");
                    amount.setEnabled(false);show(review,false);show(confirm,false);show(edit,false);
                    summary.setText("Desktop payment confirmed. Refresh the balance before recording another payment.");
                    onRecorded.run();
                }else{
                    renderSelection();
                    summary.setText("Payment unconfirmed · PHP "+money(request.amountCentavos)+" · "+request.customerId+
                        "\nReference: "+request.mutationId+"\nRetry the saved payment; do not take cash again.");
                }
            });
        });
    }
}
