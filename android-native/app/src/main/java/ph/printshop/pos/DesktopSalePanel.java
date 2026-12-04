package ph.printshop.pos;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.InputType;
import android.view.View;
import android.widget.*;
import org.json.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.concurrent.Executor;

/** Confirms a desktop-priced sale and retains its reviewed payload until acknowledgment. */
final class DesktopSalePanel {
    private static final Object lock=new Object();
    private final Activity activity;
    private final SyncSessionExchange.ActiveSession active;
    private final SharedPreferences pending;
    private final Executor worker;
    private final LinearLayout panel;
    private final EditText sku,cash,quantity,customer;
    private final TextView summary;
    private final LinearLayout documentChoices;
    private final Button review,send,resolve,confirmNoFunds;
    private final LinearLayout cancellationForm;
    private final EditText cancellationReason;
    private String reviewed;
    private long generation;
    SyncSessionExchange.Transport submitTransport=SyncHttpsTransport::post;

    DesktopSalePanel(Activity activity,LinearLayout root,SyncSessionExchange.ActiveSession active,Executor worker){
        this.activity=activity;this.active=active;this.worker=worker;
        pending=activity.getSharedPreferences("desktop_sale_pending_v1",Context.MODE_PRIVATE);
        panel=new LinearLayout(activity);panel.setOrientation(LinearLayout.VERTICAL);root.addView(panel);
        sku=input("Desktop service SKU",R.id.desktop_sku);
        quantity=input("Quantity (single-sided pages for Document Printing)",R.id.desktop_quantity);quantity.setInputType(InputType.TYPE_CLASS_NUMBER);
        customer=input("Desktop customer ID (optional for fully paid sales)",R.id.desktop_customer);
        cash=input("Cash received (PHP)",R.id.desktop_cash);
        cash.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
        review=button("Review desktop sale",R.id.desktop_sale_review);
        documentChoices=new LinearLayout(activity);
        documentChoices.setOrientation(LinearLayout.VERTICAL);
        panel.addView(documentChoices);
        summary=new TextView(activity);summary.setId(R.id.desktop_sale_summary);summary.setSaveEnabled(false);panel.addView(summary);
        send=button("Confirm and send to desktop",R.id.desktop_sale_send);
        resolve=button("Reconcile saved sale",R.id.desktop_sale_resolve);
        cancellationForm=new LinearLayout(activity);cancellationForm.setOrientation(LinearLayout.VERTICAL);panel.addView(cancellationForm);
        TextView warning=new TextView(activity);
        warning.setText("Review with a manager first. Confirm only if no money was taken or moved. The desktop will refuse to cancel a recorded sale.");
        cancellationForm.addView(warning);
        cancellationReason=new EditText(activity);cancellationReason.setId(R.id.desktop_sale_cancel_reason);
        cancellationReason.setHint("Reconciliation reason");cancellationReason.setSaveEnabled(false);cancellationForm.addView(cancellationReason);
        confirmNoFunds=new Button(activity);confirmNoFunds.setId(R.id.desktop_sale_cancel_confirm);
        confirmNoFunds.setText("Confirm no funds moved and cancel sale");cancellationForm.addView(confirmNoFunds);
        review.setOnClickListener(v->review());send.setOnClickListener(v->submit());
        resolve.setOnClickListener(v->toggleCancellation());confirmNoFunds.setOnClickListener(v->confirmCancellation());
        bind(null);
    }
    private EditText input(String title,int id){
        TextView label=new TextView(activity);label.setText(title);label.setLabelFor(id);panel.addView(label);
        EditText input=new EditText(activity);input.setSingleLine(true);input.setSaveEnabled(false);input.setId(id);panel.addView(input);return input;
    }
    private Button button(String name,int id){
        Button b=new Button(activity);b.setText(name);b.setId(id);panel.addView(b);return b;
    }
    void bind(SyncSessionExchange.Session s){
        generation++;reviewed=null;sku.setText("");quantity.setText("1");customer.setText("");cash.setText("");review.setText("Review desktop sale");summary.setText("");
        panel.setVisibility(s!=null&&s.canCreateCustomer()?View.VISIBLE:View.GONE);
        edit(true);
        if(s!=null&&s.canCreateCustomer()){
            String saved=pending.getString(SyncCustomerPending.scope(s),null);
            if(saved!=null)try{display(saved,true);}catch(JSONException ex){edit(false);send.setEnabled(false);summary.setText("Saved sale needs desktop reconciliation.");}
        }
    }
    private void edit(boolean enabled){
        documentChoices.removeAllViews();
        sku.setEnabled(enabled);quantity.setEnabled(enabled);customer.setEnabled(enabled);cash.setEnabled(enabled);review.setEnabled(enabled);
        send.setVisibility(enabled?View.GONE:View.VISIBLE);send.setEnabled(!enabled);
        resolve.setVisibility(View.GONE);resolve.setEnabled(false);hideCancellation();
    }
    private void display(String raw,boolean retry)throws JSONException{
        JSONObject response=new JSONObject(raw),s=response.getJSONObject("sale");
        reviewed=raw;edit(false);
        String currency="PHP ";
        JSONObject item=s.getJSONArray("items").getJSONObject(0), config=item.getJSONObject("config");
        JSONObject attributes=config.optJSONObject("selectedAttributes");
        String detail=attributes!=null&&attributes.has("paperSize")
            ? " · "+item.getString("displaySummary")
            : " × "+config.getInt("quantity");
        summary.setText(item.getString("serviceName")+detail+" · "+s.getString("customerName")+"\nTotal "+currency+s.getString("totalAmount")+
            " · Paid "+currency+s.getString("amountPaid")+" · Change "+currency+s.getString("changeAmount")+" · Balance "+currency+s.getString("balanceDue"));
        send.setText(retry?"Retry saved desktop sale":"Confirm and send to desktop");
        if(retry) showRecovery();
        else{review.setEnabled(true);review.setText("Edit sale");}
    }
    void selectCustomer(String id){
        if(customer.isEnabled())customer.setText(id);
    }
    private boolean current(SyncSessionExchange.Session s,long epoch,long ticket){
        return generation==ticket&&s!=null&&active.match(s,epoch)!=null&&Instant.now().isBefore(s.expires);
    }
    private void review(){ review(null,null); }
    private void review(String paperSize,String colorMode){
        if(reviewed!=null){reviewed=null;edit(true);review.setText("Review desktop sale");summary.setText("");return;}
        final String number=sku.getText().toString().trim();
        final long tender;final int count;final String customerId=customer.getText().toString().trim();
        try{count=Integer.parseInt(quantity.getText().toString());if(count<1||count>100000)throw new IllegalArgumentException();tender=QuoteMath.parseCentavos(cash.getText().toString());if(number.isEmpty()||number.length()>200)throw new IllegalArgumentException();}
        catch(RuntimeException ex){summary.setText("Enter a service SKU, quantity and cash received.");return;}
        var s=active.get();long epoch=active.epoch(),ticket=++generation;
        edit(false);send.setVisibility(View.GONE);summary.setText("Calculating desktop sale…");
        worker.execute(()->{
            try{
                JSONObject input=new JSONObject().put("sku",number).put("quantity",count).put("customerId",customerId.isEmpty()?JSONObject.NULL:customerId).put("cashCentavos",tender);
                input.put("supportsDocumentSelection",true);
                if(paperSize!=null)input.put("documentSelection",new JSONObject().put("paperSize",paperSize).put("colorMode",colorMode));
                byte[] data=SyncSessionExchange.cashierExchange(active,s,epoch,input.toString().getBytes(StandardCharsets.UTF_8),SyncHttpsTransport::saleReview);
                String raw=new String(data,StandardCharsets.UTF_8);
                JSONObject response=new JSONObject(raw);
                if(!number.equals(response.getString("sku")))throw new JSONException("Unexpected service");
                if(paperSize==null&&response.has("documentOptions")){
                    JSONArray options=response.getJSONArray("documentOptions");
                    if(options.length()<1||options.length()>8)throw new JSONException("Invalid document options");
                    String[][] choices=new String[options.length()][3];
                    for(int i=0;i<options.length();i++){
                        JSONObject option=options.getJSONObject(i);
                        choices[i][0]=option.getString("paperSize");
                        choices[i][1]=option.getString("colorMode");
                        choices[i][2]=choices[i][0]+" · "+option.getString("label")+" · PHP "+option.getString("rate")+"/page";
                    }
                    activity.runOnUiThread(()->{
                        if(!current(s,epoch,ticket))return;
                        summary.setText("Choose a paper size and print mode.");
                        for(String[] choice:choices){
                            Button button=new Button(activity);button.setText(choice[2]);documentChoices.addView(button);
                            button.setTag("document:"+choice[0]+":"+choice[1]);
                            button.setOnClickListener(v->review(choice[0],choice[1]));
                        }
                        Button back=new Button(activity);back.setText("Edit sale");documentChoices.addView(back);
                        back.setOnClickListener(v->{edit(true);summary.setText("");});
                    });
                    return;
                }
                JSONObject sale=response.getJSONObject("sale");
                JSONArray items=sale.getJSONArray("items");
                JSONObject line=items.getJSONObject(0);
                long received=QuoteMath.parseCentavos(sale.getString("amountPaid"))+QuoteMath.parseCentavos(sale.getString("changeAmount"));
                JSONObject config=line.getJSONObject("config");
                JSONObject attrs=config.getJSONObject("selectedAttributes");
                boolean matchesSelection=paperSize==null
                    ? attrs.length()==0 && config.getInt("quantity")==count && config.getInt("pages")==1
                    : paperSize.equals(attrs.getString("paperSize")) && colorMode.equals(attrs.getString("colorMode"))
                        && config.getInt("pages")==count && config.getInt("quantity")==1;
                if(items.length()!=1||!number.equals(line.getString("sku"))||!matchesSelection||config.getInt("copies")!=1||
                    received!=tender||!(customerId.isEmpty()?sale.isNull("customerId"):customerId.equals(sale.getString("customerId")))||
                    !number.equals(response.getString("sku"))||!s.owner.equals(sale.getString("cashierId"))||
                    !sale.getString("id").equals(sale.getString("clientMutationId"))||!"sale".equals(sale.getString("type")))throw new JSONException("Unexpected sale");
                activity.runOnUiThread(()->{if(current(s,epoch,ticket))try{display(raw,false);}catch(JSONException ex){bind(s);}});
            }catch(Exception ex){activity.runOnUiThread(()->{if(current(s,epoch,ticket)){edit(true);summary.setText("Review unavailable. Check the SKU, print options, customer, cash and open desktop shift.");}});}
        });
    }
    private void submit(){
        final String raw=reviewed;if(raw==null)return;
        var s=active.get();long epoch=active.epoch(),ticket=++generation;
        review.setEnabled(false);send.setEnabled(false);resolve.setEnabled(false);hideCancellation();
        worker.execute(()->{
            String message;boolean done=false;
            try{
                JSONObject sale=new JSONObject(raw).getJSONObject("sale");String id=sale.getString("clientMutationId");
                String key=SyncCustomerPending.scope(s),origin=s.origin.identity();
                JSONObject mutation=new JSONObject().put("type","CREATE_TRANSACTION").put("ownerId",s.owner).put("clientMutationId",id).put("payload",sale);
                byte[] body=new JSONObject().put("mutations",new JSONArray().put(mutation)).toString().getBytes(StandardCharsets.UTF_8);
                if(body.length>SyncHttpsTransport.MAX_REQUEST_BYTES)throw new IllegalStateException();
                synchronized(lock){
                    String saved=pending.getString(key,null);
                    if((saved!=null&&!raw.equals(saved))||(saved==null&&!pending.edit().putString(key,raw).commit()))throw new IllegalStateException();
                }
                byte[] reply=SyncSessionExchange.cashierExchange(active,s,epoch,body,submitTransport);
                var item=new SyncBatchPolicy.Mutation(origin,s.owner,id,SyncBatchPolicy.Kind.CREATE_TRANSACTION);
                var batch=SyncBatchPolicy.prepare(origin,s.owner,Collections.singletonList(item));
                var result=SyncAckDecoder.decode(reply,batch,origin,s.owner).get(id);
                if(result==SyncBatchPolicy.Resolution.ACKNOWLEDGED){
                    clearConfirmed(s,epoch,key,raw);
                    done=true;message="Desktop sale confirmed · "+sale.getString("receiptNumber");
                }else message=result==SyncBatchPolicy.Resolution.RETAIN_CONFLICT?"Desktop rejected the sale. Reconcile the saved sale on desktop.":"Sale unconfirmed. Retry the saved sale.";
            }catch(Exception ex){message="Sale unconfirmed. Retry the saved sale.";}
            final boolean finished=done;final String notice=message;
            activity.runOnUiThread(()->{if(current(s,epoch,ticket)){if(finished)bind(s);else{send.setEnabled(true);send.setText("Retry saved desktop sale");showRecovery();}summary.setText(notice);}});
        });
    }
    private void clearConfirmed(SyncSessionExchange.Session s,long epoch,String key,String raw){
        synchronized(active){synchronized(lock){
            if(active.match(s,epoch)==null||!Instant.now().isBefore(s.expires)||!raw.equals(pending.getString(key,null))||
                !pending.edit().remove(key).commit())throw new IllegalStateException();
        }}
    }
    private void showRecovery(){
        resolve.setVisibility(View.VISIBLE);resolve.setEnabled(true);
    }
    private void hideCancellation(){
        cancellationForm.setVisibility(View.GONE);cancellationReason.setText("");cancellationReason.setError(null);
        resolve.setText("Reconcile saved sale");
    }
    private void toggleCancellation(){
        if(cancellationForm.getVisibility()==View.VISIBLE){hideCancellation();return;}
        cancellationForm.setVisibility(View.VISIBLE);resolve.setText("Keep saved sale");
    }
    private void confirmCancellation(){
        String raw=reviewed;
        var s=active.get();long epoch=active.epoch(),ticket=generation;
        if(raw==null||!current(s,epoch,ticket)||!raw.equals(pending.getString(SyncCustomerPending.scope(s),null)))return;
        String note=cancellationReason.getText().toString().trim();
        if(note.isEmpty()||note.length()>500){cancellationReason.setError("Enter a reason (1–500 characters).");return;}
        hideCancellation();
        cancelOnDesktop(s,epoch,raw,note);
    }
    private void cancelOnDesktop(SyncSessionExchange.Session s,long epoch,String raw,String note){
        long ticket=++generation;
        send.setEnabled(false);resolve.setEnabled(false);
        worker.execute(()->{
            boolean cleared=false;
            try{
                String key=SyncCustomerPending.scope(s);
                if(!raw.equals(pending.getString(key,null)))throw new IllegalStateException();
                String id=new JSONObject(raw).getJSONObject("sale").getString("clientMutationId");
                byte[] body=new JSONObject().put("kind","sale").put("clientMutationId",id).put("reason",note)
                    .put("confirmedNoFundsMoved",true).toString().getBytes(StandardCharsets.UTF_8);
                var ack=new JSONObject(new String(SyncSessionExchange.cashierExchange(active,s,epoch,body,SyncHttpsTransport::cancelSale),StandardCharsets.UTF_8));
                if(!"sale".equals(ack.getString("kind"))||!id.equals(ack.getString("clientMutationId"))||
                    !s.owner.equals(ack.getString("ownerId"))||!"cancelled".equals(ack.getString("status")))
                    throw new JSONException("Unexpected cancellation acknowledgment");
                clearConfirmed(s,epoch,key,raw);cleared=true;
            }catch(Exception ignored){/* Retain the original pending sale unless the exact cancellation is confirmed. */}
            final boolean done=cleared;
            activity.runOnUiThread(()->{
                if(!current(s,epoch,ticket))return;
                if(done)bind(s);else{send.setEnabled(true);showRecovery();}
                summary.setText(done?"Unrecorded sale cancelled on desktop. You can review a new sale.":
                    "Cancellation not confirmed. The sale is still saved; retry or reconcile with the manager.");
            });
        });
    }

}
