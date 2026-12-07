package ph.printshop.pos;

/** Editable native defaults. The owner supplies the actual selling price and material setup. */
enum ServiceStarter {
    DOCUMENT("Document printing","page",PricingMath.Method.PER_PAGE,true),
    SIGNAGE("Large-format signage","sq ft",PricingMath.Method.PER_SQFT,false),
    PHOTO("Photo and ID package","set",PricingMath.Method.PER_UNIT,false),
    FINISHING("Finishing and binding","pc",PricingMath.Method.PER_UNIT,false);
    final String title,unit;
    final PricingMath.Method method;
    final boolean pages;
    ServiceStarter(String title,String unit,PricingMath.Method method,boolean pages){
        this.title=title;this.unit=unit;this.method=method;this.pages=pages;
    }
}
