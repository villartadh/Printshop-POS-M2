package ph.printshop.pos;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Locale;
import java.util.regex.Pattern;

/** Compile sellable choices to ordinary versioned catalog records. No special receipt format. */
final class ServiceVariant {
    enum Paper { Short, A4, Long, A3 }
    static final String PAGE = "printed page";
    final CatalogEntry entry;
    final PricingProfile profile;

    private ServiceVariant(CatalogEntry entry,PricingProfile profile) {
        this.entry=entry;
        this.profile=profile;
    }

    static Paper paper(CatalogEntry item) {
        if(item==null || item.archived || item.kind!=CatalogEntry.Kind.MATERIAL ||
            !(item.unit.equalsIgnoreCase("sheet")||item.unit.equalsIgnoreCase("sheets")))return null;
        String name=item.name.toLowerCase(Locale.ROOT).replace('_',' ');
        if(Pattern.compile("\\blegal\\b").matcher(name).find())return null;
        Paper found=null;
        for(Paper size:Paper.values()){
            if(Pattern.compile("\\b"+size.name().toLowerCase(Locale.ROOT)+"\\b").matcher(name).find()){
                if(found!=null)return null;
                found=size;
            }
        }
        return found;
    }

    static ServiceVariant document(String id,String title,CatalogEntry material,boolean color,String rate) {
        Paper size=paper(material);
        if(size==null)throw new IllegalArgumentException("Select one active paper size sold in sheets.");
        if(title==null||title.trim().isEmpty())throw new IllegalArgumentException("Enter a service name.");
        long price=QuoteMath.parseCentavos(rate.trim());
        if(price==0)throw new IllegalArgumentException("Enter a positive price per page.");
        String name=title.trim()+" · "+size.name()+(color?" · Color":" · B&W");
        return new ServiceVariant(new CatalogEntry(id,CatalogEntry.Kind.SERVICE,name,PAGE,price,1,false),
            new PricingProfile(0,PricingMath.Method.PER_PAGE,true,Collections.emptyList()));
    }

    static ServiceVariant option(String id,CatalogEntry source,PricingProfile original,
                                 String label,String delta,String factor) {
        if(source.archived||source.kind!=CatalogEntry.Kind.SERVICE||label.trim().isEmpty())
            throw new IllegalArgumentException("Choose an active service and enter the option name.");
        if(!delta.matches("-?[0-9]{1,7}(\\.[0-9]{1,2})?")||
            new BigDecimal(delta).abs().compareTo(BigDecimal.valueOf(1000000))>0)
            throw new IllegalArgumentException("Use a price change between -1000000 and 1000000 with up to two decimals.");
        if(!factor.matches("[0-9]{1,4}(\\.[0-9]{1,3})?")||new BigDecimal(factor).signum()<=0)
            throw new IllegalArgumentException("Use a positive multiplier with up to three decimals.");
        BigDecimal adjustment=new BigDecimal(delta).movePointRight(2), multiplier=new BigDecimal(factor);
        long price=adjust(source.centavos,adjustment,multiplier);
        ArrayList<PricingMath.Tier> tiers=new ArrayList<>();
        for(PricingMath.Tier tier:original.tiers)
            tiers.add(new PricingMath.Tier(tier.minQuantityHundredths,adjust(tier.rateCentavos,adjustment,multiplier)));
        String name=source.name+" · "+label.trim();
        return new ServiceVariant(new CatalogEntry(id,CatalogEntry.Kind.SERVICE,name,source.unit,price,1,false),
            new PricingProfile(0,original.method,original.pagesAndCopies,tiers));
    }

    private static long adjust(long cents,BigDecimal delta,BigDecimal multiplier){
        BigDecimal result=BigDecimal.valueOf(cents).add(delta).multiply(multiplier);
        if(result.signum()<=0||result.compareTo(BigDecimal.valueOf(99999999999L))>0)
            throw new IllegalArgumentException("Check the adjustment. Every rate must stay positive and within the catalog limit.");
        try{return result.longValueExact();}
        catch(ArithmeticException ex){throw new IllegalArgumentException("This gives a fraction of a centavo. Change the amount or multiplier.");}
    }
}
