package ph.printshop.pos;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
public final class SyncLoginDecoderTest {
    static int checks;
    static final Instant NOW=Instant.parse("2026-11-28T05:00:00Z");
    static final SyncOriginPolicy ORIGIN=SyncOriginPolicy.parse("https://pos.example");
    static final String TOKEN=token("owner");
    static String token(String owner){
        var enc=Base64.getUrlEncoder().withoutPadding();
        return enc.encodeToString(("{\"sid\":\"ses_1234567890abcdef12345678\",\"uid\":\""+owner+"\"}").getBytes(StandardCharsets.UTF_8))
            +"."+enc.encodeToString(new byte[32]);
    }
    static final String RAW="{\"token\":\""+TOKEN+"\",\"deviceId\":\"tablet\",\"deviceName\":\"Shop Tablet\",\"expiresAt\":\"2026-12-05T05:00:00Z\",\"user\":{\"id\":\"owner\",\"username\":\"demo\",\"fullName\":\"Demo\",\"email\":\"\",\"role\":\"admin\",\"isActive\":true,\"hasPin\":false,\"preferredLandingModule\":\"pos\",\"createdAt\":\"2026-11-28T05:00:00Z\"}}";
    static SyncSessionExchange.Session decode(String raw){return SyncLoginDecoder.decode(raw.getBytes(StandardCharsets.UTF_8),ORIGIN,"tablet","Shop Tablet",NOW);}
    static void check(boolean ok){checks++;if(!ok)throw new AssertionError("login "+checks);}
    static void reject(String raw){checks++;try{decode(raw);}catch(IllegalArgumentException e){if(e.toString().contains(TOKEN)||e.getCause()!=null)throw new AssertionError("secret exposed");return;}throw new AssertionError("invalid login accepted");}
    public static void main(String[] args){
        var s=decode(RAW);check(s.owner.equals("owner"));check(s.origin.identity().equals(ORIGIN.identity()));check(s.expires.equals(NOW.plusSeconds(604800)));
        reject(RAW.replace("tablet","other"));
        reject(RAW.replace("Shop Tablet","Other"));
        reject(RAW.replace("2026-12-05","2026-11-27"));
        reject(RAW.replace("2026-12-05","2026-12-06"));
        reject(RAW.replace("\"isActive\":true","\"isActive\":false"));
        reject(RAW.replace("\"role\":\"admin\"","\"role\":\"unknown\""));
        reject(RAW.replace("\"id\":\"owner\"","\"id\":\"other\""));
        reject(RAW.replace(TOKEN,token("other")));
        reject(RAW.replace(TOKEN,"x.y"));
        reject(RAW.replace("\"id\":\"owner\"","\"id\":\"owner\",\"id\":\"owner\""));
        reject(RAW.replace("\"deviceId\":\"tablet\"","\"deviceId\":\"tablet\",\"deviceId\":\"tablet\""));
        reject(RAW.replace(",\"hasPin\":false",""));
        reject(RAW+"!");
        reject("x".repeat(16385));
        System.out.println("SyncLoginDecoder: "+checks+" checks PASS");
    }
}
