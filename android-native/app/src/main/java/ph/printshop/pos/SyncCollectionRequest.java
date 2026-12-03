package ph.printshop.pos;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.UUID;

/** Immutable cash collection for a selected desktop customer; persist before sending. */
final class SyncCollectionRequest {
    private static final long MAX_PAYMENT_CENTAVOS=100_000_000_000L;
    final String customerId,mutationId;
    final long amountCentavos;
    SyncCollectionRequest(String customerId,String mutationId,long amountCentavos){
        if(customerId==null||!customerId.matches("[A-Za-z0-9_-]{1,200}")||mutationId==null||
            !mutationId.matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")||
            amountCentavos<=0||amountCentavos>MAX_PAYMENT_CENTAVOS)throw invalid();
        this.customerId=customerId;this.mutationId=mutationId;this.amountCentavos=amountCentavos;
    }
    static SyncCollectionRequest review(String customerId,String amount,long outstandingCentavos){
        long centavos=QuoteMath.parseCentavos(amount);
        if(centavos>outstandingCentavos)throw invalid();
        return new SyncCollectionRequest(customerId,UUID.randomUUID().toString(),centavos);
    }
    String pendingRecord(){return "v1\n"+customerId+"\n"+mutationId+"\n"+amountCentavos;}
    static SyncCollectionRequest restore(String record){
        if(record==null||record.length()>275)throw invalid();
        String[] fields=record.split("\\n",-1);
        if(fields.length!=4||!"v1".equals(fields[0])||!fields[3].matches("[1-9][0-9]{0,11}"))throw invalid();
        return new SyncCollectionRequest(fields[1],fields[2],Long.parseLong(fields[3]));
    }
    byte[] bytes(){
        return ("{\"clientMutationId\":\""+mutationId+"\",\"amount\":"+
            BigDecimal.valueOf(amountCentavos,2).toPlainString()+"}").getBytes(StandardCharsets.UTF_8);
    }
    static final class Acknowledgment {
        final boolean duplicate;
        final long outstandingCentavos;
        Acknowledgment(boolean duplicate,long outstandingCentavos){
            this.duplicate=duplicate;this.outstandingCentavos=outstandingCentavos;
        }
    }
    Acknowledgment acknowledge(byte[] raw){
        if(raw==null||raw.length==0||raw.length>4096)throw invalid();
        try{
            String body=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw)).toString();
            var p=new SyncAckDecoder.Parser(body);var seen=new HashSet<String>();p.take('{');
            String id=null,reference=null;Long amount=null,balance=null;Boolean duplicate=null;
            do{
                String key=p.string();if(!seen.add(key))throw invalid();p.take(':');
                switch(key){
                    case "id":id=p.string();break;
                    case "clientMutationId":reference=p.string();break;
                    case "amount":amount=money(p);break;
                    case "outstandingBalance":balance=money(p);break;
                    case "duplicate":duplicate=p.bool();break;
                    default:throw invalid();
                }
            }while(p.optional(','));
            p.take('}');p.space();
            if(p.pos!=body.length()||!customerId.equals(id)||!mutationId.equals(reference)||amount==null||
                amount!=amountCentavos||balance==null||duplicate==null)throw invalid();
            return new Acknowledgment(duplicate,balance);
        }catch(java.nio.charset.CharacterCodingException|RuntimeException e){throw invalid();}
    }
    private static long money(SyncAckDecoder.Parser p){
        p.space();int start=p.pos;
        while(p.pos<p.input.length()&&"0123456789.".indexOf(p.input.charAt(p.pos))>=0)p.pos++;
        if(p.pos-start>21)throw invalid();
        String value=p.input.substring(start,p.pos);
        if(!value.matches("(?:0|[1-9][0-9]*)(?:\\.[0-9]{1,2})?"))throw invalid();
        return QuoteMath.parseCentavos(value);
    }
    static IllegalArgumentException invalid(){return new IllegalArgumentException("Invalid desktop collection request or acknowledgment");}
}
