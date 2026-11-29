package ph.printshop.pos;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.time.Instant;
import java.util.UUID;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/** Installed emulator acceptance against a disposable desktop server.
 * Test-process trust is scoped to the supplied ephemeral certificate;
 * platform hostname verification and application source are unchanged. */
final class NativeDesktopSyncSmoke {
    static void verify(android.app.Instrumentation test,Bundle args)throws Exception {
        String originText=args.getString("sync_origin"), id=args.getString("sync_item");
        require(originText!=null&&originText.matches("https://127\\.0\\.0\\.1:[0-9]+"),"loopback required");
        require(id!=null&&!id.isEmpty(),"fixture item required");
        var cert=CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(
            android.util.Base64.decode(args.getString("sync_cert"),android.util.Base64.DEFAULT)));
        KeyStore keys=KeyStore.getInstance(KeyStore.getDefaultType());keys.load(null,null);keys.setCertificateEntry("fixture",cert);
        var tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());tm.init(keys);
        var tls=SSLContext.getInstance("TLS");tls.init(null,tm.getTrustManagers(),null);
        var previous=HttpsURLConnection.getDefaultSSLSocketFactory();
        HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());
        try(SQLiteDatabase db=SQLiteDatabase.create(null)){
            db.beginTransaction();
            try{SyncOutboxSchema.install(db);SyncOutboxSchema.installConflictJournal(db);SyncOutboxSchema.installConflictClosures(db);db.setTransactionSuccessful();}
            finally{db.endTransaction();}
            var origin=SyncOriginPolicy.parse(originText);
            var session=SyncLoginExchange.login(origin,args.getString("sync_user"),args.getString("sync_password"),
                UUID.randomUUID().toString(),"Synthetic installed Android",Instant::now);
            var active=new SyncOutboxStore.ActiveSession();active.replace(session);
            var store=new SyncOutboxStore(db);
            require(quantity(active,id)==2000,"initial desktop stock mismatch");
            var read=SyncSessionExchange.inventory(active,Instant::now,SyncHttpsTransport::inventory);
            var snapshot=read.current(Instant.now());int index=-1;
            for(int i=0;i<snapshot.items.size();i++)if(snapshot.items.get(i).id.equals(id))index=i;
            var draft=read.review(index,"1.25","Synthetic installed Android stock adjustment",Instant.now());
            store.enqueueReviewed(active,draft,Instant::now);
            var review=store.recovery(active,Instant::now);
            try{
                store.synchronizeReviewed(active,review,Instant::now,(o,b,p)->{
                    byte[] reply=SyncHttpsTransport.post(o,b,p);
                    require(reply.length>0,"empty desktop acknowledgment");
                    throw new IOException("Synthetic lost response");
                });
                throw new AssertionError("lost response accepted");
            }catch(IOException expected){}
            require(quantity(active,id)==2125,"desktop commit missing after response loss");
            require(store.pending(session,Instant.now()).size()==1,"request lost from SQLite");
            require(store.synchronizeReviewed(active,store.recovery(active,Instant::now),Instant::now,SyncHttpsTransport::post)==1,"retry not acknowledged");
            require(store.pending(session,Instant.now()).isEmpty(),"acknowledged request still pending");
            require(quantity(active,id)==2125,"duplicate stock adjustment");
            try(Cursor c=db.rawQuery("SELECT state,version FROM native_sync_outbox WHERE mutation_id=?",new String[]{draft.row.identity.id})){
                require(c.moveToFirst()&&"acknowledged".equals(c.getString(0))&&c.getInt(1)==2&&!c.moveToNext(),"durable acknowledgment missing");
            }
            verifyOperator(test,args,active,id);
            active.replace(null);
            try{
                store.synchronize(active,Instant::now,(o,b,p)->{throw new AssertionError("logged-out session transmitted");});
                throw new AssertionError("logged-out session accepted");
            }catch(IllegalArgumentException expected){}
        }finally{HttpsURLConnection.setDefaultSSLSocketFactory(previous);}
    }
    /** Exercise production widgets and the application database, without injecting a session or transport. */
    private static void verifyOperator(android.app.Instrumentation test,Bundle args,SyncOutboxStore.ActiveSession observer,String id)throws Exception{
        var intent=new android.content.Intent(android.content.Intent.ACTION_MAIN);
        intent.setClassName(test.getTargetContext().getPackageName(),SyncPairingActivity.class.getName());
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        android.app.Activity screen=test.startActivitySync(intent);
        final String note="Synthetic operator UI adjustment";
        try{
            test.waitForIdleSync();
            field(test,screen,R.id.sync_origin,args.getString("sync_origin"));
            field(test,screen,R.id.sync_username,args.getString("sync_user"));
            field(test,screen,R.id.sync_password,args.getString("sync_password"));
            click(test,screen,R.id.sync_review);
            awaitStatus(test,screen,"Verify desktop address: "+SyncOriginPolicy.parse(args.getString("sync_origin")).identity());
            click(test,screen,R.id.sync_confirm);
            awaitStatus(test,screen,"Connected — inventory not loaded");
            main(test,()->require(((android.widget.EditText)screen.findViewById(R.id.sync_password)).length()==0,"password retained"));
            click(test,screen,R.id.sync_inventory_load);
            awaitStatus(test,screen,"Desktop inventory loaded — review a stock change below");
            boolean found=false;
            for(int i=0;i<1000;i++){
                String details=readText(test,screen,R.id.sync_inventory_details);
                if(details.contains("\nID: "+id+"\n")){
                    require(details.contains("On hand: 21.25 sheet"),"operator read wrong desktop quantity");
                    found=true;break;
                }
                var next=new java.util.concurrent.atomic.AtomicBoolean();
                main(test,()->next.set(screen.findViewById(R.id.sync_inventory_next).isEnabled()));
                if(!next.get())break;
                click(test,screen,R.id.sync_inventory_next);
            }
            require(found,"operator fixture not found");
            field(test,screen,R.id.sync_adjustment_delta,"0.75");
            field(test,screen,R.id.sync_adjustment_reason,note);
            click(test,screen,R.id.sync_adjustment_review);
            awaitStatus(test,screen,"Review the stock change before saving.");
            require(readText(test,screen,R.id.sync_adjustment_details).contains("0.75 sheet"),"review amount absent");
            click(test,screen,R.id.sync_adjustment_cancel);
            require(quantity(observer,id)==2125,"cancel adjusted desktop stock");
            require(uiRows(test,id,note,"pending")==0,"cancel left a pending row");
            field(test,screen,R.id.sync_adjustment_delta,"0.75");
            field(test,screen,R.id.sync_adjustment_reason,note);
            click(test,screen,R.id.sync_adjustment_review);
            click(test,screen,R.id.sync_adjustment_confirm);
            awaitStatus(test,screen,"Stock change saved on this device — not sent to desktop.");
            require(uiRows(test,id,note,"pending")==1,"local pending row missing");
            require(quantity(observer,id)==2125,"save sent desktop stock without consent");
            click(test,screen,R.id.sync_recovery_load);
            awaitStatus(test,screen,"Review the waiting changes. Changes needing attention will not be sent.");
            require(readText(test,screen,R.id.sync_recovery_details).contains(note),"pending review missing");
            click(test,screen,R.id.sync_recovery_send);
            awaitStatus(test,screen,"Desktop response recorded. Review unfinished changes again.");
            require(quantity(observer,id)==2200,"operator send did not update desktop");
            require(uiRows(test,id,note,"pending")==0&&uiRows(test,id,note,"acknowledged")==1,"operator acknowledgment missing");
            click(test,screen,R.id.sync_recovery_load);
            awaitStatus(test,screen,"Review the waiting changes. Changes needing attention will not be sent.");
            require(readText(test,screen,R.id.sync_recovery_details).contains("No unfinished stock changes"),"acknowledged row still waiting");
            main(test,()->require(screen.findViewById(R.id.sync_recovery_send).getVisibility()==android.view.View.GONE,"duplicate send still offered"));
            click(test,screen,R.id.sync_cancel);
            awaitStatus(test,screen,"Not connected");
            main(test,()->require(screen.findViewById(R.id.sync_inventory_load).getVisibility()==android.view.View.GONE,"disconnected inventory exposed"));
        }finally{main(test,screen::finish);test.waitForIdleSync();}
    }
    private static long uiRows(android.app.Instrumentation test,String id,String note,String state){
        try(CatalogStore catalog=new CatalogStore(test.getTargetContext());
            Cursor c=catalog.getReadableDatabase().rawQuery("SELECT count(*) FROM native_sync_outbox WHERE item_id=? AND note=? AND state=?",new String[]{id,note,state})){
            require(c.moveToFirst(),"operator row count unavailable");return c.getLong(0);
        }
    }
    private static void main(android.app.Instrumentation test,Runnable body){
        var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
        test.runOnMainSync(()->{try{body.run();}catch(Throwable t){failure.set(t);}});
        if(failure.get()!=null)throw new AssertionError("operator widget assertion",failure.get());
    }
    private static void click(android.app.Instrumentation test,android.app.Activity screen,int id){
        main(test,()->{android.view.View v=screen.findViewById(id);require(v!=null&&v.isEnabled()&&v.getVisibility()==android.view.View.VISIBLE&&v.performClick(),"operator action unavailable");});
    }
    private static void field(android.app.Instrumentation test,android.app.Activity screen,int id,String value){
        main(test,()->{android.widget.EditText e=screen.findViewById(id);require(e!=null&&e.isEnabled(),"operator input unavailable");e.setText(value);});
    }
    private static String readText(android.app.Instrumentation test,android.app.Activity screen,int id){
        var value=new java.util.concurrent.atomic.AtomicReference<String>();
        main(test,()->value.set(((android.widget.TextView)screen.findViewById(id)).getText().toString()));
        return value.get();
    }
    private static void awaitStatus(android.app.Instrumentation test,android.app.Activity screen,String expected){
        long deadline=android.os.SystemClock.elapsedRealtime()+15000;
        do{test.waitForIdleSync();if(expected.equals(readText(test,screen,R.id.sync_status)))return;android.os.SystemClock.sleep(50);}
        while(android.os.SystemClock.elapsedRealtime()<deadline);
        throw new AssertionError("operator status not reached: "+expected);
    }

    private static long quantity(SyncOutboxStore.ActiveSession active,String id)throws IOException{
        return SyncSessionExchange.inventory(active,Instant::now,SyncHttpsTransport::inventory).current(Instant.now()).items.stream()
            .filter(i->i.id.equals(id)).findFirst().orElseThrow().onHandHundredths;
    }
    private static void require(boolean value,String label){if(!value)throw new AssertionError(label);}
}
