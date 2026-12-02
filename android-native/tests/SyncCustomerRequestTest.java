package ph.printshop.pos;
import java.nio.charset.StandardCharsets;
public final class SyncCustomerRequestTest {
    static void require(boolean b){if(!b)throw new AssertionError();}
    static void rejects(Runnable r){try{r.run();throw new AssertionError();}catch(IllegalArgumentException expected){}}
    public static void main(String[] args){
        var r=SyncCustomerRequest.review("  Synthetic \"name\"  ");
        require(r.name.equals("Synthetic \"name\""));
        String customer="cust_12345678-1234-4123-8123-123456789abc";
        String reply="{\"status\":\"applied\",\"clientMutationId\":"+SyncRequestEncoder.quote(r.id)+",\"customer\":{\"id\":"+SyncRequestEncoder.quote(customer)+",\"name\":"+SyncRequestEncoder.quote(r.name)+"},\"createdAt\":\"2026-01-01T00:00:00Z\"}";
        require(r.acknowledge(reply.getBytes(StandardCharsets.UTF_8)).equals(customer));
        require(r.acknowledge(reply.replace("applied","duplicate").getBytes(StandardCharsets.UTF_8)).equals(customer));
        rejects(()->r.acknowledge(reply.replace(r.id,java.util.UUID.randomUUID().toString()).getBytes(StandardCharsets.UTF_8)));
        rejects(()->r.acknowledge(reply.replace("Synthetic","Altered").getBytes(StandardCharsets.UTF_8)));
        rejects(()->r.acknowledge(reply.replace("\"status\":","\"status\":\"applied\",\"status\":").getBytes(StandardCharsets.UTF_8)));
        rejects(()->SyncCustomerRequest.review("invalid\nname"));
        System.out.println("Customer request protocol checks passed");
    }
}
