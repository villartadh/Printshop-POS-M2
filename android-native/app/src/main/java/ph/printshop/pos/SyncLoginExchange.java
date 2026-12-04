package ph.printshop.pos;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.function.Supplier;

/** Explicit login against a provisioned HTTPS origin; no persistence or UI caller.
 * Never retry automatically: a lost response may have created a server session. */
final class SyncLoginExchange {
    private SyncLoginExchange(){}
    static SyncSessionExchange.Session login(SyncOriginPolicy origin,String username,
            String password,String deviceId,String deviceName,Supplier<Instant> clock)throws IOException{
        if(origin==null||clock==null||username==null||username.trim().isEmpty()||username.length()>254||
            password==null||password.isEmpty()||password.length()>128||
            deviceId==null||!deviceId.matches("[!-~]{1,128}")||
            deviceName==null||deviceName.trim().isEmpty()||deviceName.length()>128)
            throw new IllegalArgumentException("Invalid synchronization login request");
        byte[] raw=null,reply=null;
        try{
            raw=("{\"username\":"+SyncRequestEncoder.quote(username)+
                ",\"password\":"+SyncRequestEncoder.quote(password)+
                ",\"deviceId\":"+SyncRequestEncoder.quote(deviceId)+
                ",\"deviceName\":"+SyncRequestEncoder.quote(deviceName)+"}").getBytes(StandardCharsets.UTF_8);
            reply=SyncHttpsTransport.login(origin,raw);
            return SyncLoginDecoder.decode(reply,origin,deviceId,deviceName,clock.get());
        }catch(SyncHttpsTransport.LoginFailure e){
            throw e;
        }catch(IOException|RuntimeException e){
            throw new IOException("Synchronization login failed");
        }finally{
            if(raw!=null)java.util.Arrays.fill(raw,(byte)0);
            if(reply!=null)java.util.Arrays.fill(reply,(byte)0);
        }
    }
}
