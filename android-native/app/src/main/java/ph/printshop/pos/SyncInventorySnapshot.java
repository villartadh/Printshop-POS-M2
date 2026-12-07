package ph.printshop.pos;

import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

/** Strict bounded read-only server inventory projection. Never guesses identity from SKU or name. */
final class SyncInventorySnapshot {
    static final int MAX_BYTES=1024*1024, MAX_ITEMS=1000;
    static final class Item {
        final String id,name,unit;
        final long onHandHundredths,reservedHundredths;
        private Item(String id,String name,String unit,long onHand,long reserved){
            this.id=id;this.name=name;this.unit=unit;this.onHandHundredths=onHand;this.reservedHundredths=reserved;
        }
        long availableHundredths(){return onHandHundredths-reservedHundredths;}
    }
    final String server,owner;
    final Instant serverTime;
    final List<Item> items;
    private SyncInventorySnapshot(String server,String owner,Instant time,List<Item> items){
        this.server=server;this.owner=owner;this.serverTime=time;this.items=Collections.unmodifiableList(new ArrayList<>(items));
    }
    static SyncInventorySnapshot decode(byte[] raw,SyncSessionExchange.Session session,Instant now){
        if(raw==null||raw.length==0||raw.length>MAX_BYTES||session==null||now==null||!now.isBefore(session.expires))throw invalid();
        try{
            String input=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString();
            var p=new SyncAckDecoder.Parser(input);p.take('{');Set<String> keys=new HashSet<>();
            String owner=null,time=null;List<Item> items=null;
            if(!p.peek('}'))do{
                String key=p.string();if(!keys.add(key))throw invalid();p.take(':');
                switch(key){
                    case "ownerId":owner=p.string();break;
                    case "serverTime":time=p.string();break;
                    case "items":items=rows(p);break;
                    default:throw invalid();
                }
            }while(p.optional(','));
            p.take('}');p.space();
            if(p.pos!=input.length()||!session.owner.equals(owner)||time==null||items==null)throw invalid();
            return new SyncInventorySnapshot(session.origin.identity(),owner,Instant.parse(time),items);
        }catch(java.nio.charset.CharacterCodingException|RuntimeException ex){throw invalid();}
    }
    private static List<Item> rows(SyncAckDecoder.Parser p){
        p.take('[');List<Item> rows=new ArrayList<>();Set<String> ids=new HashSet<>();
        if(!p.peek(']'))do{
            if(rows.size()>=MAX_ITEMS)throw invalid();
            p.take('{');Set<String> keys=new HashSet<>();String id=null,name=null,unit=null;long onHand=-1,reserved=-1;
            if(!p.peek('}'))do{
                String key=p.string();if(!keys.add(key))throw invalid();p.take(':');
                switch(key){
                    case "id":id=p.string();break;
                    case "name":name=p.string();break;
                    case "unit":unit=p.string();break;
                    case "onHandHundredths":onHand=integer(p);break;
                    case "reservedHundredths":reserved=integer(p);break;
                    default:throw invalid();
                }
            }while(p.optional(','));
            p.take('}');
            if(id==null||!id.matches("[!-~]{1,200}")||!ids.add(id)||!printable(name,200)||!printable(unit,80)||
                onHand<0||reserved<0||reserved>onHand)throw invalid();
            rows.add(new Item(id,name,unit,onHand,reserved));
        }while(p.optional(','));
        p.take(']');return rows;
    }
    /** Strict projection: only server identity and display name, never local merge. */
    static final class Customers {
        static final class Customer {
            final String id,name;
            Customer(String id,String name){this.id=id;this.name=name;}
        }
        final List<Customer> rows;
        private Customers(List<Customer> rows){this.rows=Collections.unmodifiableList(new ArrayList<>(rows));}
        static Customers decode(byte[] raw,SyncSessionExchange.Session session,Instant now){
            if(raw==null||raw.length==0||raw.length>MAX_BYTES||session==null||now==null||!now.isBefore(session.expires))throw invalid();
            try{
                String input=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString();
                var p=new SyncAckDecoder.Parser(input);p.take('{');Set<String> keys=new HashSet<>();
                String owner=null,time=null;List<Customer> customers=null;
                if(!p.peek('}'))do{
                    String key=p.string();if(!keys.add(key))throw invalid();p.take(':');
                    switch(key){
                        case "ownerId":owner=p.string();break;
                        case "serverTime":time=p.string();break;
                        case "customers":customers=readRows(p);break;
                        default:throw invalid();
                    }
                }while(p.optional(','));
                p.take('}');p.space();
                if(p.pos!=input.length()||!session.owner.equals(owner)||time==null||customers==null)throw invalid();
                Instant.parse(time);return new Customers(customers);
            }catch(java.nio.charset.CharacterCodingException|RuntimeException ex){throw invalid();}
        }
        private static List<Customer> readRows(SyncAckDecoder.Parser p){
            p.take('[');List<Customer> rows=new ArrayList<>();Set<String> ids=new HashSet<>();
            if(!p.peek(']'))do{
                if(rows.size()>=MAX_ITEMS)throw invalid();
                p.take('{');Set<String> keys=new HashSet<>();String id=null,name=null;
                if(!p.peek('}'))do{
                    String key=p.string();if(!keys.add(key))throw invalid();p.take(':');
                    switch(key){case "id":id=p.string();break;case "name":name=p.string();break;default:throw invalid();}
                }while(p.optional(','));
                p.take('}');
                if(id==null||!id.matches("[!-~]{1,200}")||!ids.add(id)||!printable(name,200))throw invalid();
                rows.add(new Customer(id,name));
            }while(p.optional(','));
            p.take(']');return rows;
        }
    }
    private static long integer(SyncAckDecoder.Parser p){
        p.space();int start=p.pos;
        while(p.pos<p.input.length()&&p.input.charAt(p.pos)>='0'&&p.input.charAt(p.pos)<='9')p.pos++;
        String n=p.input.substring(start,p.pos);
        if(!n.matches("0|[1-9][0-9]{0,11}"))throw invalid();
        long v=Long.parseLong(n);if(v>100000000000L)throw invalid();return v;
    }
    private static boolean printable(String value,int limit){
        if(value==null||value.trim().isEmpty()||value.length()>limit)return false;
        for(int i=0;i<value.length();i++)if(value.charAt(i)<32||value.charAt(i)==127)return false;
        return true;
    }
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("Invalid synchronization inventory snapshot");}
}
