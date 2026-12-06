package ph.printshop.pos;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.charset.CodingErrorAction;
import java.time.Instant;
import java.util.HashSet;

/** Bounded synthetic-only protocol; never imports records into the local shop. */
final class HostedPilotProtocol {
    static final String ORIGIN="https://printshop-pos-m2-sync.shortmaple1.chatgpt.site";
    static boolean validId(String id){return id!=null&&id.matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");}
    static final class Result{
        final String id,actor,status;final int value;
        Result(String id,String actor,String status,int value){this.id=id;this.actor=actor;this.status=status;this.value=value;}
    }
    static Result decode(byte[] bytes,String expected,Integer requested){
        try{
            if(bytes==null||bytes.length<1||bytes.length>2048||!validId(expected))throw new IllegalArgumentException();
            String text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
            var p=new SyncAckDecoder.Parser(text);p.take('{');var seen=new HashSet<String>();
            String id=null,actor=null,status=null,created=null;int value=0;
            if(!p.peek('}'))do{
                String key=p.string();if(!seen.add(key))throw new IllegalArgumentException();p.take(':');
                switch(key){
                    case "id":id=p.string();break;
                    case "actorId":actor=p.string();break;
                    case "status":status=p.string();break;
                    case "createdAt":created=p.string();break;
                    case "value":p.space();int start=p.pos;while(p.pos<text.length()&&text.charAt(p.pos)>='0'&&text.charAt(p.pos)<='9')p.pos++;
                        String raw=text.substring(start,p.pos);if(!raw.matches("[1-9][0-9]{0,2}"))throw new IllegalArgumentException();value=Integer.parseInt(raw);break;
                    default:throw new IllegalArgumentException();
                }
            }while(p.optional(','));
            p.take('}');p.space();if(p.pos!=text.length()||!expected.equals(id)||!validId(actor)||created==null||value<1||value>100)throw new IllegalArgumentException();
            Instant.parse(created);
            if(requested==null){if(status!=null||seen.size()!=4)throw new IllegalArgumentException();status="read";}
            else if(seen.size()!=5||requested!=value||!("applied".equals(status)||"duplicate".equals(status)))throw new IllegalArgumentException();
            return new Result(id,actor,status,value);
        }catch(Exception e){throw new IllegalArgumentException("Invalid hosted pilot response");}
    }
}
