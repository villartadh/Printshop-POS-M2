package ph.printshop.pos;
import java.nio.charset.StandardCharsets;
public class HostedPilotProtocolTest {
    static final String id="a1234567-1234-4123-8123-123456789abc",actor="b1234567-1234-4123-8123-123456789abc";
    static String base="{\"id\":\""+id+"\",\"actorId\":\""+actor+"\",\"createdAt\":\"2026-12-02T00:00:00Z\",\"value\":17";
    static byte[] bytes(String s){return s.getBytes(StandardCharsets.UTF_8);}
    static void reject(String s,Integer val){try{HostedPilotProtocol.decode(bytes(s),id,val);throw new AssertionError("accepted malformed response");}catch(IllegalArgumentException expected){}}
    public static void main(String[] args){
        if(!"read".equals(HostedPilotProtocol.decode(bytes(base+"}"),id,null).status))throw new AssertionError();
        if(!"applied".equals(HostedPilotProtocol.decode(bytes(base+",\"status\":\"applied\"}"),id,17).status))throw new AssertionError();
        reject(base+"}",17);reject(base+",\"status\":\"applied\"}",18);reject(base+",\"value\":17}",null);reject(base+",\"secret\":\"x\"}",null);
        System.out.println("Hosted pilot protocol checks passed");
    }
}
