package ph.printshop.pos;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;

final class SyncInventorySnapshotTest {
    private static final Instant NOW=Instant.parse("2026-11-29T00:00:00Z");
    private static final SyncSessionExchange.Session SESSION=new SyncSessionExchange.Session(
        SyncOriginPolicy.parse("https://pos.example"),"owner","synthetic.token",NOW.plusSeconds(60));
    private static final String ROW="{\"id\":\"inv-1\",\"name\":\"Paper\",\"unit\":\"sheet\",\"onHandHundredths\":1234,\"reservedHundredths\":201}";
    private static int checks;
    private static String envelope(String rows){return "{\"ownerId\":\"owner\",\"serverTime\":\"2026-11-29T00:00:00.000Z\",\"items\":["+rows+"]}";}
    private static SyncInventorySnapshot decode(String value){return SyncInventorySnapshot.decode(value.getBytes(StandardCharsets.UTF_8),SESSION,NOW);}
    private static void check(boolean ok){checks++;if(!ok)throw new AssertionError("Inventory snapshot check "+checks);}
    private static void reject(String value){
        try{decode(value);throw new AssertionError("Unsafe inventory snapshot");}
        catch(IllegalArgumentException expected){checks++;}
    }
    public static void main(String[] args){
        var s=decode(envelope(ROW));check(s.owner.equals("owner")&&s.server.equals("https://pos.example")&&s.serverTime.equals(NOW));
        var row=s.items.get(0);check(row.id.equals("inv-1")&&row.name.equals("Paper")&&row.unit.equals("sheet"));
        check(row.onHandHundredths==1234&&row.reservedHundredths==201&&row.availableHundredths()==1033);
        check(decode(envelope("")).items.isEmpty());
        try{s.items.clear();throw new AssertionError("Mutable snapshot");}catch(UnsupportedOperationException expected){checks++;}
        reject(envelope(ROW).replace("\"owner\"","\"other\""));
        reject(envelope(ROW).replace("2026-11-29T00:00:00.000Z","invalid"));
        reject(envelope(ROW+","+ROW));
        reject(envelope(ROW.replace("1234","1234.0")));
        reject(envelope(ROW.replace("1234","1e3")));
        reject(envelope(ROW.replace("1234","01234")));
        reject(envelope(ROW.replace("1234","-1")));
        reject(envelope(ROW.replace("1234","100000000001")));
        reject(envelope(ROW.replace("201","1235")));
        reject(envelope(ROW.replace("inv-1","bad id")));
        reject(envelope(ROW.replace("Paper","")));
        reject(envelope(ROW.replace("sheet","\\u000a")));
        reject(envelope(ROW.replace("\"reservedHundredths\":201","\"reservedHundredths\":201,\"reservedHundredths\":201")));
        reject(envelope(ROW.replace(",\"reservedHundredths\":201","")));
        reject(envelope(ROW.replace("\"unit\":\"sheet\"","\"unit\":\"sheet\",\"sku\":\"x\"")));
        reject(envelope(ROW)+"x");
        var oversized=new ArrayList<String>();
        for(int i=0;i<1001;i++)oversized.add(ROW.replace("inv-1","inv-"+i));
        reject(envelope(String.join(",",oversized)));
        try{SyncInventorySnapshot.decode(envelope(ROW).getBytes(StandardCharsets.UTF_8),SESSION,NOW.plusSeconds(60));throw new AssertionError("Expired session accepted");}catch(IllegalArgumentException expected){checks++;}
        try{SyncInventorySnapshot.decode(new byte[]{(byte)0xff},SESSION,NOW);throw new AssertionError("Invalid UTF-8 accepted");}catch(IllegalArgumentException expected){checks++;}
        System.out.println("SyncInventorySnapshot: "+checks+" checks PASS");
    }
}
