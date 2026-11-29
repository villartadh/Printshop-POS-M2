package ph.printshop.pos;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
final class SyncInventoryAdjustmentTest {
    static int checks;
    static void check(boolean ok){checks++;if(!ok)throw new AssertionError("Adjustment check "+checks);}
    static void reject(Runnable r){try{r.run();throw new AssertionError("Unsafe adjustment accepted");}catch(IllegalArgumentException e){checks++;}}
    public static void main(String[] args)throws Exception{
        var now=Instant.parse("2026-11-29T00:00:00Z");
        var active=new SyncSessionExchange.ActiveSession();
        var session=new SyncSessionExchange.Session(SyncOriginPolicy.parse("https://pos.example"),"owner","synthetic.token",now.plusSeconds(60));
        active.replace(session);
        String payload="{\"ownerId\":\"owner\",\"serverTime\":\""+now+"\",\"items\":[{\"id\":\"paper-1\",\"name\":\"Paper\",\"unit\":\"sheet\",\"onHandHundredths\":1234,\"reservedHundredths\":201}]}";
        var read=SyncSessionExchange.inventory(active,()->now,(o,b)->payload.getBytes(StandardCharsets.UTF_8));
        var draft=read.review(0,"-10.33","counted stock",now);
        check(draft.row.hundredths==-1033&&draft.row.itemId.equals("paper-1"));
        check(draft.row.identity.owner.equals("owner")&&draft.row.identity.server.equals("https://pos.example"));
        check(draft.requireCurrent(active,now)==session);
        var second=read.review(0,"0.01","counted stock",now);
        check(second.row.hundredths==1&&!second.row.identity.id.equals(draft.row.identity.id));
        for(String bad:new String[]{"0","-0.00","-10.34","1.001","1e1","+1","01"," 1","1000000000","NaN","1.",".5"})
            reject(()->read.review(0,bad,"counted stock",now));
        reject(()->read.review(-1,"1","counted stock",now));
        reject(()->read.review(1,"1","counted stock",now));
        reject(()->read.review(0,"1"," ",now));
        reject(()->read.review(0,"1","x".repeat(501),now));
        reject(()->draft.requireCurrent(new SyncSessionExchange.ActiveSession(),now));
        reject(()->draft.requireCurrent(active,session.expires));
        active.replace(null);active.replace(session);
        reject(()->draft.requireCurrent(active,now));
        reject(()->read.review(0,"1","counted stock",now));
        System.out.println("SyncInventoryAdjustment: "+checks+" checks PASS");
    }
}
