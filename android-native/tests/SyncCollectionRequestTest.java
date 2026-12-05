package ph.printshop.pos;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

final class SyncCollectionRequestTest {
    static final String REF="bca520fe-6f91-43df-9dfe-d91afb7de63f";
    static byte[] utf8(String s){return s.getBytes(StandardCharsets.UTF_8);}
    static void check(boolean b){if(!b)throw new AssertionError();}
    static void rejected(Runnable f){
        try{f.run();}catch(IllegalArgumentException e){return;}
        throw new AssertionError("expected rejection");
    }
    public static void main(String[] args){
        var r=new SyncCollectionRequest("cust_correct",REF,225);
        check(Arrays.equals(r.bytes(),utf8("{\"clientMutationId\":\""+REF+"\",\"amount\":2.25}")));
        var restored=SyncCollectionRequest.restore(r.pendingRecord());
        check(restored.customerId.equals(r.customerId)&&Arrays.equals(restored.bytes(),r.bytes()));
        rejected(()->SyncCollectionRequest.restore(r.pendingRecord().replace("225","0225")));
        rejected(()->SyncCollectionRequest.restore(r.pendingRecord()+"\nfoo"));
        rejected(()->SyncCollectionRequest.restore(r.pendingRecord().replace("v1","v2")));
        check(SyncCollectionRequest.review("cust_correct","2.25",225).amountCentavos==225L);
        rejected(()->SyncCollectionRequest.review("cust_correct","2.26",225));
        rejected(()->SyncCollectionRequest.review("cust_correct","2.251",500));
        rejected(()->SyncCollectionRequest.review("../wrong","1",500));
        rejected(()->new SyncCollectionRequest("cust_correct",REF,0));
        String ack="{\"id\":\"cust_correct\",\"clientMutationId\":\""+REF+"\",\"amount\":2.25,\"outstandingBalance\":5.25,\"duplicate\":true}";
        var accepted=r.acknowledge(utf8(ack));
        check(accepted.duplicate&&accepted.outstandingCentavos==525L);
        check(!r.acknowledge(utf8(ack.replace("true","false"))).duplicate);
        for(String bad:new String[]{ack+" true",ack.replace("cust_correct","cust_other"),ack.replace(REF,REF+"0"),
            ack.replace("2.25","2.26"),ack.replace("5.25","-1"),ack.replace("5.25","5.251"),
            ack.replace("5.25","\"5.25\""),ack.replace("5.25","05.25"),ack.replace("\"duplicate\":true","\"duplicate\":\"true\""),
            ack.replace("\"duplicate\":true","\"duplicate\":true,\"duplicate\":false"),ack.replace(",\"duplicate\":true","")}){
            rejected(()->r.acknowledge(utf8(bad)));
        }
        rejected(()->r.acknowledge(new byte[4097]));
        rejected(()->r.acknowledge(new byte[]{(byte)0xc0,(byte)0xaf}));
        System.out.println("Desktop collection request and acknowledgment tests passed");
    }
}
