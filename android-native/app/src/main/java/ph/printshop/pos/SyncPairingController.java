package ph.printshop.pos;

import java.io.IOException;
import java.time.Instant;
import java.util.function.Supplier;

/** Explicit pairing lifecycle. Network I/O is outside the session lock.
 * No background discovery, persistence, automatic retries or credential logging. */
final class SyncPairingController {
    interface Login {
        SyncSessionExchange.Session login(SyncOriginPolicy origin,String username,String password,
            String deviceId,String deviceName,Supplier<Instant> clock)throws IOException;
    }
    private final SyncSessionExchange.ActiveSession active;
    private final Supplier<Instant> clock;
    private final Login login;
    SyncPairingController(SyncSessionExchange.ActiveSession active,Supplier<Instant> clock){
        this(active,clock,SyncLoginExchange::login);
    }
    SyncPairingController(SyncSessionExchange.ActiveSession active,Supplier<Instant> clock,Login login){
        if(active==null||clock==null||login==null)throw new IllegalArgumentException("Pairing unavailable");
        this.active=active;this.clock=clock;this.login=login;
    }
    /** UI creates a ticket before dispatching worker; it contains no password. */
    static final class Attempt {
        private final SyncPairingController controller;
        private final long epoch;
        private final SyncOriginPolicy origin;
        private final String username,deviceId,deviceName;
        private boolean consumed;
        private Attempt(SyncPairingController controller,long epoch,SyncOriginPolicy origin,
                        String username,String deviceId,String deviceName){
            this.controller=controller;this.epoch=epoch;this.origin=origin;
            this.username=username;this.deviceId=deviceId;this.deviceName=deviceName;
        }
    }
    Attempt begin(String address,String username,String deviceId,String deviceName){
        SyncOriginPolicy origin=SyncOriginPolicy.parse(address);
        if(username==null||username.trim().isEmpty()||username.length()>254||
            deviceId==null||!deviceId.matches("[!-~]{1,128}")||
            deviceName==null||deviceName.trim().isEmpty()||deviceName.length()>128)
            throw new IllegalArgumentException("Invalid pairing request");
        synchronized(active){
            active.replace(null);
            return new Attempt(this,active.epoch(),origin,username,deviceId,deviceName);
        }
    }
    /** A valid explicit attempt replaces prior authority, even if login fails.
     * Caller must invoke finish from a worker, never the Android UI thread. */
    void finish(Attempt attempt,String password)throws IOException{
        if(password==null||password.isEmpty()||password.length()>128)
            throw new IllegalArgumentException("Invalid pairing request");
        synchronized(active){
            if(attempt==null||attempt.controller!=this||attempt.consumed||
                active.epoch()!=attempt.epoch||active.get()!=null)
                throw new IOException("Synchronization pairing failed or canceled");
            attempt.consumed=true;
        }
        try{
            SyncSessionExchange.Session result=login.login(attempt.origin,attempt.username,password,
                attempt.deviceId,attempt.deviceName,clock);
            Instant now=clock.get();
            if(result==null||now==null||!now.isBefore(result.expires)||
                !attempt.origin.identity().equals(result.origin.identity())||
                !active.installIfCurrent(attempt.epoch,result))throw new IOException("Pairing unavailable");
        }catch(SyncHttpsTransport.LoginFailure ex){
            synchronized(active){
                if(active.epoch()==attempt.epoch&&active.get()==null)throw ex;
            }
            throw new IOException("Synchronization pairing failed or canceled");
        }catch(IOException|RuntimeException ex){
            throw new IOException("Synchronization pairing failed or canceled");
        }
    }
    void connect(String address,String username,String password,String deviceId,String deviceName)throws IOException{
        if(password==null||password.isEmpty()||password.length()>128)
            throw new IllegalArgumentException("Invalid pairing request");
        finish(begin(address,username,deviceId,deviceName),password);
    }
    void disconnect(){active.replace(null);}
    boolean connected(){
        synchronized(active){
            SyncSessionExchange.Session session=active.get();
            Instant now=clock.get();
            if(session==null)return false;
            if(now==null||!now.isBefore(session.expires)){active.replace(null);return false;}
            return true;
        }
    }
}
