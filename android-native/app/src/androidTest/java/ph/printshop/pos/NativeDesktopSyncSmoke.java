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
    static void verify(Bundle args)throws Exception {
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
            active.replace(null);
            try{
                store.synchronize(active,Instant::now,(o,b,p)->{throw new AssertionError("logged-out session transmitted");});
                throw new AssertionError("logged-out session accepted");
            }catch(IllegalArgumentException expected){}
        }finally{HttpsURLConnection.setDefaultSSLSocketFactory(previous);}
    }
    private static long quantity(SyncOutboxStore.ActiveSession active,String id)throws IOException{
        return SyncSessionExchange.inventory(active,Instant::now,SyncHttpsTransport::inventory).current(Instant.now()).items.stream()
            .filter(i->i.id.equals(id)).findFirst().orElseThrow().onHandHundredths;
    }
    private static void require(boolean value,String label){if(!value)throw new AssertionError(label);}
}
