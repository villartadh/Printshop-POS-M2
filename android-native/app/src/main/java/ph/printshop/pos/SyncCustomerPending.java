package ph.printshop.pos;

import android.content.Context;
import android.content.SharedPreferences;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/** One durable unresolved reviewed request per server/account. No tokens or passwords.
 * Separate private storage survives catalog restore and is excluded from OS backup. */
final class SyncCustomerPending {
    private static final Object LOCK=new Object();
    private final SharedPreferences prefs;
    SyncCustomerPending(Context context){prefs=context.getApplicationContext().getSharedPreferences("sync_customer_pending_v1",Context.MODE_PRIVATE);}
    private static String scope(SyncSessionExchange.Session s){
        try{return Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest((s.origin.identity()+"\n"+s.owner).getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    SyncCustomerRequest read(SyncSessionExchange.Session s){
        synchronized(LOCK){
            String raw=prefs.getString(scope(s),null);
            if(raw==null)return null;
            int split=raw.indexOf('\n');if(split<0)throw SyncCustomerRequest.invalid();
            return new SyncCustomerRequest(raw.substring(0,split),raw.substring(split+1));
        }
    }
    void save(SyncSessionExchange.Session s,SyncCustomerRequest r){
        synchronized(LOCK){
            if(read(s)!=null)throw new IllegalStateException("An unfinished customer request exists");
            if(!prefs.edit().putString(scope(s),r.id+"\n"+r.name).commit())throw new IllegalStateException("Customer request could not be saved");
        }
    }
    void finish(SyncSessionExchange.Session s,SyncCustomerRequest r){
        synchronized(LOCK){
            var current=read(s);
            if(current==null||!current.id.equals(r.id)||!current.name.equals(r.name))throw SyncCustomerRequest.invalid();
            if(!prefs.edit().remove(scope(s)).commit())throw new IllegalStateException("Acknowledgment could not be saved");
        }
    }
}
