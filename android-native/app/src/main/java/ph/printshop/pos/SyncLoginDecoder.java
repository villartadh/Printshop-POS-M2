package ph.printshop.pos;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.charset.CodingErrorAction;
import java.time.Instant;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;

/** Maps only a successful response obtained by a trusted HTTPS login caller.
 * Does not verify the server HMAC locally, authenticate arbitrary JSON, store a
 * credential, or authorize a mutation. */
final class SyncLoginDecoder {
    private SyncLoginDecoder(){}
    static SyncSessionExchange.Session decode(byte[] raw,SyncOriginPolicy origin,
            String expectedDevice,String expectedName,Instant now){
        try{
            if(origin==null||expectedDevice==null||expectedDevice.isEmpty()||
                expectedName==null||expectedName.isEmpty()||now==null)throw invalid();
            var p=parser(raw,16384);
            p.take('{');Set<String> seen=new HashSet<>();
            String token=null,device=null,name=null,expiry=null,owner=null,role=null;
            do{
                String key=p.string();if(!seen.add(key))throw invalid();p.take(':');
                switch(key){
                    case "token":token=p.string();break;
                    case "deviceId":device=p.string();break;
                    case "deviceName":name=p.string();break;
                    case "expiresAt":expiry=p.string();break;
                    case "user":String[] identity=user(p);owner=identity[0];role=identity[1];break;
                    default:throw invalid();
                }
            }while(p.optional(','));
            finish(p);
            if(seen.size()!=5||token==null||expiry==null||owner==null||
                !expectedDevice.equals(device)||!expectedName.equals(name))throw invalid();
            Instant end=Instant.parse(expiry);
            if(!end.isAfter(now)||end.isAfter(now.plusSeconds(7*86400+300)))throw invalid();
            checkToken(token,owner);
            return new SyncSessionExchange.Session(origin,owner,token,end,role);
        }catch(Exception e){throw invalid();}
    }
    private static String[] user(SyncAckDecoder.Parser p){
        p.take('{');Set<String> seen=new HashSet<>();String id=null,role=null;boolean active=false;
        do{
            String key=p.string();if(!seen.add(key))throw invalid();p.take(':');
            switch(key){
                case "id":id=p.string();break;
                case "isActive":active=p.bool();break;
                case "hasPin":p.bool();break;
                case "role":
                    role=p.string();if(!Set.of("admin","manager","cashier","operator").contains(role))throw invalid();
                    break;
                case "username":case "fullName":case "email":
                case "preferredLandingModule":case "createdAt":p.string();break;
                default:throw invalid();
            }
        }while(p.optional(','));
        p.take('}');
        if(!active||id==null||!seen.containsAll(Set.of("id","username","fullName","email",
            "role","isActive","hasPin","createdAt")))throw invalid();
        return new String[]{id,role};
    }
    private static void checkToken(String token,String owner)throws Exception{
        if(token.length()>2048||!token.matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+"))throw invalid();
        String[] parts=token.split("\\.");
        byte[] payload=Base64.getUrlDecoder().decode(parts[0]),sig=Base64.getUrlDecoder().decode(parts[1]);
        var encoder=Base64.getUrlEncoder().withoutPadding();
        if(sig.length!=32||!parts[0].equals(encoder.encodeToString(payload))||
            !parts[1].equals(encoder.encodeToString(sig)))throw invalid();
        var p=parser(payload,2048);p.take('{');Set<String> seen=new HashSet<>();String sid=null,uid=null;
        do{
            String key=p.string();if(!seen.add(key))throw invalid();p.take(':');
            if("sid".equals(key))sid=p.string();
            else if("uid".equals(key))uid=p.string();
            else throw invalid();
        }while(p.optional(','));
        finish(p);
        // Structural consistency ONLY: the server verifies its HMAC on requests.
        if(sid==null||!sid.matches("ses_[a-f0-9]{24}")||!owner.equals(uid))throw invalid();
    }
    private static SyncAckDecoder.Parser parser(byte[] raw,int limit)throws Exception{
        if(raw==null||raw.length==0||raw.length>limit)throw invalid();
        return new SyncAckDecoder.Parser(StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(raw)).toString());
    }
    private static void finish(SyncAckDecoder.Parser p){
        p.take('}');p.space();if(p.pos!=p.input.length())throw invalid();
    }
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("Invalid synchronization login response");}
}
