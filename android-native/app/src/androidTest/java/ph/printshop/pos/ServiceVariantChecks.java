package ph.printshop.pos;

import java.util.Collections;
import java.util.UUID;

/** Pure Java fixtures also run inside the installed smoke test. */
public final class ServiceVariantChecks {
    private static String id(){return UUID.randomUUID().toString();}
    private static void check(boolean pass){if(!pass)throw new AssertionError("Variant pricing mismatch");}
    private static void reject(Runnable f){
        try{f.run();}catch(IllegalArgumentException expected){return;}
        throw new AssertionError("Invalid service option accepted");
    }
    public static void main(String[] args){
        for(ServiceVariant.Paper size:ServiceVariant.Paper.values()){
            CatalogEntry paper=CatalogEntry.create(CatalogEntry.Kind.MATERIAL,"Bond paper "+size,"sheets","0.50");
            check(ServiceVariant.paper(paper)==size);
            for(boolean color:new boolean[]{false,true}){
                ServiceVariant doc=ServiceVariant.document(id(),"Print",paper,color,color?"8":"2");
                check(doc.entry.name.equals("Print · "+size+(color?" · Color":" · B&W")));
                check(doc.profile.pagesAndCopies&&doc.profile.method==PricingMath.Method.PER_PAGE);
                check(doc.entry.centavos==(color?800:200));
                CheckoutPlan.Material sheet=new CheckoutPlan.Material(paper,1000,1,10000,false);
                CheckoutPlan.Inputs input=new CheckoutPlan.Inputs(1,3,2,null,null,null,CheckoutPlan.UsageBasis.BILLABLE_UNIT,0);
                SavedQuotation q=SavedQuotation.review(id(),doc.entry,doc.profile,1,input,Collections.singletonList(sheet));
                check(q.totalCentavos==(color?4800:1200));
                SavedQuotation.Historical saved=SavedQuotation.decode(q.commercialSnapshot());
                CheckoutPlan.Proposal p=CheckoutPlan.prepare(id(),doc.entry,doc.profile,1,saved.withTender(5000),Collections.singletonList(sheet));
                q.requireSameCommercialTerms(p);
                check(p.materials.get(0).afterMilli==4000&&saved.serviceName.equals(doc.entry.name));
            }
            reject(()->ServiceVariant.document(id(),"Print",paper,true,"0"));
            reject(()->ServiceVariant.document(id(),"Print",paper.archive(true),false,"8"));
        }
        for(String name:new String[]{"Legal","A4 Short","A40","Long Legal","Bond paper"})
            check(ServiceVariant.paper(CatalogEntry.create(CatalogEntry.Kind.MATERIAL,name,"sheet","1"))==null);
        check(ServiceVariant.paper(CatalogEntry.create(CatalogEntry.Kind.MATERIAL,"A4","ream","1"))==null);
        CatalogEntry service=CatalogEntry.create(CatalogEntry.Kind.SERVICE,"Banner","pc","25");
        PricingProfile source=new PricingProfile(1,PricingMath.Method.PER_UNIT,false,Collections.singletonList(new PricingMath.Tier(300,2000)));
        ServiceVariant matte=ServiceVariant.option(id(),service,source,"Matte","4","1.25");
        check(matte.entry.centavos==3625&&matte.profile.tiers.get(0).rateCentavos==3000);
        check(PricingMath.quote(matte.entry.centavos,300,matte.profile.tiers).totalCentavos==9000);
        check(ServiceVariant.option(id(),service,source,"Discount","-1.25","1").entry.centavos==2375);
        check(source.tiers.get(0).rateCentavos==2000&&service.centavos==2500);
        reject(()->ServiceVariant.option(id(),service,source,"  ","0","1"));
        reject(()->ServiceVariant.option(id(),service,source,"Test","-20","1"));
        reject(()->ServiceVariant.option(id(),service,source,"Test","0","0"));
        reject(()->ServiceVariant.option(id(),service,source,"Test","0.01","1.5"));
        reject(()->ServiceVariant.option(id(),service,source,"Test","1000001","1"));
        reject(()->ServiceVariant.option(id(),service,source,"Test","1.234","1"));
        System.out.println("Service variant checks passed");
    }
}
