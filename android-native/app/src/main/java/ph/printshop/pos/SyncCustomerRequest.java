package ph.printshop.pos;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import java.util.HashSet;

/** Minimal reviewed customer creation; exact identity retained until acknowledgment. */
final class SyncCustomerRequest {
    final String id,name;
    SyncCustomerRequest(String id,String name){
        if(id==null||!id.matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")||
            name==null||name.length()>200||name.trim().isEmpty()||!name.equals(trimName(name)))throw invalid();
        for(int i=0;i<name.length();i++)if(name.charAt(i)<32||name.charAt(i)==127)throw invalid();
        SyncRequestEncoder.quote(name);
        this.id=id;this.name=name;
    }
    static SyncCustomerRequest review(String name){return new SyncCustomerRequest(UUID.randomUUID().toString(),trimName(name));}
    private static String trimName(String name){
        if(name==null)throw invalid();
        int start=0,end=name.length();
        while(start<end&&space(name.charAt(start)))start++;
        while(end>start&&space(name.charAt(end-1)))end--;
        return name.substring(start,end);
    }
    private static boolean space(char c){
        return c==' '||c=='\t'||c=='\n'||c=='\r'||c==11||c==12||c==0xA0||c==0x1680||
            (c>=0x2000&&c<=0x200A)||c==0x2028||c==0x2029||c==0x202F||c==0x205F||c==0x3000||c==0xFEFF;
    }
    byte[] bytes(){return ("{\"clientMutationId\":"+SyncRequestEncoder.quote(id)+",\"name\":"+SyncRequestEncoder.quote(name)+"}").getBytes(StandardCharsets.UTF_8);}
    String acknowledge(byte[] raw){
        if(raw==null||raw.length==0||raw.length>4096)throw invalid();
        try{
            String input=StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString();
            var p=new SyncAckDecoder.Parser(input);p.take('{');var seen=new HashSet<String>();
            String status=null,mutation=null,customer=null,returnedName=null,time=null;
            do{
                String key=p.string();if(!seen.add(key))throw invalid();p.take(':');
                switch(key){
                    case "status":status=p.string();break;
                    case "clientMutationId":mutation=p.string();break;
                    case "createdAt":time=p.string();break;
                    case "customer":
                        p.take('{');var keys=new HashSet<String>();
                        do{String k=p.string();if(!keys.add(k))throw invalid();p.take(':');
                            if(k.equals("id"))customer=p.string();else if(k.equals("name"))returnedName=p.string();else throw invalid();
                        }while(p.optional(','));p.take('}');break;
                    default:throw invalid();
                }
            }while(p.optional(','));p.take('}');p.space();
            if(p.pos!=input.length()||!("applied".equals(status)||"duplicate".equals(status))||!id.equals(mutation)||
                !name.equals(returnedName)||customer==null||!customer.matches("cust_[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")||time==null)throw invalid();
            Instant.parse(time);return customer;
        }catch(java.nio.charset.CharacterCodingException|RuntimeException e){throw invalid();}
    }
    static IllegalArgumentException invalid(){return new IllegalArgumentException("Invalid customer synchronization request or acknowledgment");}
}
