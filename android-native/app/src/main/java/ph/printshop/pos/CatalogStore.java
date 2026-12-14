package ph.printshop.pos;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.util.ArrayList;
import java.util.List;

/** App-private preview catalog. Checkout writes are isolated to explicit synthetic fixtures. */
public final class CatalogStore extends SQLiteOpenHelper {
    private final boolean fixtureCheckoutWrites;
    private final Context backupContext;
    private final java.nio.file.Path databasePath;
    private DatabaseLifecycleLease lifecycleLease;
    public CatalogStore(Context context) { this(context, "preview-catalog.db"); }
    CatalogStore(Context context, String filename) { this(context,filename,false); }
    private CatalogStore(Context context,String filename,boolean fixtureCheckoutWrites) {
        super(context,filename,null,SCHEMA_VERSION);this.fixtureCheckoutWrites=fixtureCheckoutWrites;this.backupContext=context.getApplicationContext();
        this.databasePath=context.getDatabasePath(filename).toPath();
    }
    /** No production/ordinary preview API can record sales or consume stock through checkout.
     * Only a separately identified synthetic fixture database opts in to transaction experiments.
     */
    static CatalogStore checkoutFixture(Context context,String fixtureId) {
        StockMath.validateRequestId(fixtureId);
        return new CatalogStore(context,"checkout-fixture-"+fixtureId+".db",true);
    }
    private void acquireLifecycle(){
        if(lifecycleLease!=null)return;
        try{
            lifecycleLease=DatabaseLifecycleLease.open(databasePath,false);
            if(NativeRestoreCoordinator.hasArtifacts(databasePath)){
                try{lifecycleLease.close();}finally{lifecycleLease=null;}
                if(!fixtureCheckoutWrites)throw new java.io.IOException("Interrupted restore requires authorized recovery");
                try(DatabaseLifecycleLease recovery=DatabaseLifecycleLease.open(databasePath,true)){
                    if(RestoreJournal.hasArtifacts(databasePath))new RestoreJournal(databasePath,recovery).recover();
                }
                lifecycleLease=DatabaseLifecycleLease.open(databasePath,false);
                if(RestoreJournal.hasArtifacts(databasePath)){
                    try{lifecycleLease.close();}finally{lifecycleLease=null;}
                    throw new java.io.IOException("Interrupted restore requires rollback");
                }
            }
        }
        catch(java.io.IOException ex){throw new IllegalStateException(fixtureCheckoutWrites?"Training database is unavailable":"Database is unavailable",ex);}
    }
    @Override public synchronized SQLiteDatabase getWritableDatabase(){
        acquireLifecycle();
        return super.getWritableDatabase();
    }
    @Override public synchronized SQLiteDatabase getReadableDatabase(){
        acquireLifecycle();
        return super.getReadableDatabase();
    }
    @Override public synchronized void close(){
        // Do not release the lease if the underlying close failed.
        super.close();
        if(lifecycleLease!=null){
            try{lifecycleLease.close();}
            catch(java.io.IOException ex){throw new IllegalStateException("Unable to release database lifecycle",ex);}
            finally{lifecycleLease=null;}
        }
    }
    private void requireCheckoutFixture(){
        if(!fixtureCheckoutWrites)throw new IllegalStateException("Checkout recording disabled until native authentication and shift acceptance");
    }
    /** Called inside the write transaction, so session revocation/initialization cannot race a write. */
    private CashierJournal.Principal authorizeCatalogWrite(SQLiteDatabase db,String token){
        if(token!=null)return fixtureCheckoutWrites?requireFixtureOwner(db,token):requireOrdinaryOwner(db,token);
        if(CashierJournal.initialized(db))
            throw new IllegalStateException("Use owner-authorized catalog administration");
        return null;
    }
    private CashierJournal.Principal requireFixtureOwner(SQLiteDatabase db,String token){
        requireCheckoutFixture();
        if(token==null)throw new IllegalStateException("Sign in required");
        CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
        CashierSecurity.requireOwner(actor.role);return actor;
    }
    private String ownerToken(String token){
        requireCheckoutFixture();
        if(token==null)throw new IllegalStateException("Sign in required");
        return token;
    }
    @Override public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        db.setForeignKeyConstraintsEnabled(true);
    }
    static final int SCHEMA_VERSION=25;
    @Override public void onCreate(SQLiteDatabase db) {
        createSchemaThrough21(db);
        QuoteProductionJournal.upgrade(db);
        SyncOutboxSchema.install(db);
        SyncOutboxSchema.installConflictJournal(db);
        SyncOutboxSchema.installConflictClosures(db);
    }
    static void createSchemaThrough21(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE catalog (id TEXT PRIMARY KEY NOT NULL, kind TEXT NOT NULL CHECK(kind IN ('SERVICE','MATERIAL')), name TEXT NOT NULL, unit TEXT NOT NULL, centavos INTEGER NOT NULL CHECK(centavos BETWEEN 0 AND 99999999999), revision INTEGER NOT NULL CHECK(revision >= 1), archived INTEGER NOT NULL CHECK(archived IN (0,1)))");
        db.execSQL("CREATE TABLE catalog_history (id TEXT NOT NULL REFERENCES catalog(id), revision INTEGER NOT NULL, kind TEXT NOT NULL, name TEXT NOT NULL, unit TEXT NOT NULL, centavos INTEGER NOT NULL, archived INTEGER NOT NULL, action TEXT NOT NULL CHECK(action IN ('CREATE','EDIT','ARCHIVE','RESTORE')), PRIMARY KEY(id,revision))");
        createStockLedger(db);
        createRecipeSchema(db);
        createPricingSchema(db);
        createStockRequests(db);
        CheckoutJournal.create(db);
        CashierJournal.create(db);
        CredentialJournal.upgrade(db);
        StaffJournal.upgrade(db);
        AdminJournal.upgrade(db);
        DrawerJournal.upgrade(db);
        RefundJournal.upgrade(db);
        RecurringJournal.upgrade(db);
        CustomerJournal.upgrade(db);
        CustomerLinkJournal.upgrade(db);
        upgradeCreditSchema(db);
        QuotationJournal.upgrade(db);
        QuotationJournal.upgradeConversion(db);
        QuotationJournal.upgradeCreditConversion(db);
        ProductionJournal.upgrade(db);
        ProductionPolicy.upgrade(db);
    }
    private static void upgradeCreditSchema(SQLiteDatabase db){
        ReceivableJournal.createCandidate(db); CreditCashJournal.createCandidate(db); CreditCheckoutJournal.createCandidate(db);
    }
    private static void createStockLedger(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE stock_movements (request_id TEXT PRIMARY KEY NOT NULL, material_id TEXT NOT NULL REFERENCES catalog(id), catalog_revision INTEGER NOT NULL CHECK(catalog_revision>=1), stock_revision INTEGER NOT NULL CHECK(stock_revision>=1), unit TEXT NOT NULL, reason TEXT NOT NULL, delta INTEGER NOT NULL CHECK(delta BETWEEN -999999999999 AND 999999999999 AND delta<>0), before_quantity INTEGER NOT NULL CHECK(before_quantity BETWEEN 0 AND 999999999999), after_quantity INTEGER NOT NULL CHECK(after_quantity BETWEEN 0 AND 999999999999 AND after_quantity=before_quantity+delta), created_ms INTEGER NOT NULL, UNIQUE(material_id,stock_revision))");
    }
    private static void createRecipeSchema(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE service_materials (service_id TEXT NOT NULL REFERENCES catalog(id), material_id TEXT NOT NULL REFERENCES catalog(id), quantity_milli INTEGER NOT NULL CHECK(quantity_milli BETWEEN 1 AND 999999999999), unit TEXT NOT NULL, PRIMARY KEY(service_id,material_id))");
        db.execSQL("CREATE TABLE recipe_history (service_id TEXT NOT NULL REFERENCES catalog(id), revision INTEGER NOT NULL CHECK(revision>=1), material_id TEXT NOT NULL REFERENCES catalog(id), quantity_milli INTEGER NOT NULL CHECK(quantity_milli BETWEEN 0 AND 999999999999), unit TEXT NOT NULL, material_revision INTEGER NOT NULL, service_revision INTEGER NOT NULL, created_ms INTEGER NOT NULL, PRIMARY KEY(service_id,revision))");
    }
    private static void createPricingSchema(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE pricing_profile_versions (service_id TEXT NOT NULL REFERENCES catalog(id), revision INTEGER NOT NULL CHECK(revision>=1), method TEXT NOT NULL CHECK(method IN ('FIXED','PER_UNIT','PER_PAGE','PER_COPY','PER_SHEET','PER_SQFT','PER_LINEAR_FT','PER_METER','TIERED_BULK')), pages_copies INTEGER NOT NULL CHECK(pages_copies IN (0,1) AND (pages_copies=0 OR method IN ('PER_PAGE','PER_COPY','PER_SHEET'))), service_revision INTEGER NOT NULL CHECK(service_revision>=1), catalog_unit TEXT NOT NULL, created_ms INTEGER NOT NULL, PRIMARY KEY(service_id,revision))");
        db.execSQL("CREATE TABLE pricing_tier_versions (service_id TEXT NOT NULL, profile_revision INTEGER NOT NULL, threshold_hundredths INTEGER NOT NULL CHECK(threshold_hundredths BETWEEN 1 AND 10000000), rate_centavos INTEGER NOT NULL CHECK(rate_centavos BETWEEN 0 AND 99999999999), PRIMARY KEY(service_id,profile_revision,threshold_hundredths), FOREIGN KEY(service_id,profile_revision) REFERENCES pricing_profile_versions(service_id,revision))");
    }
    private static void createStockRequests(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE stock_requests (request_id TEXT PRIMARY KEY NOT NULL, material_id TEXT NOT NULL REFERENCES catalog(id), catalog_revision INTEGER NOT NULL CHECK(catalog_revision>=1), expected_stock_revision INTEGER NOT NULL CHECK(expected_stock_revision>=0 AND expected_stock_revision<9223372036854775807), delta INTEGER NOT NULL CHECK(delta BETWEEN -999999999999 AND 999999999999 AND delta<>0), reason TEXT NOT NULL CHECK(length(reason) BETWEEN 1 AND 160), created_ms INTEGER NOT NULL, state TEXT NOT NULL CHECK(state IN ('PENDING','APPLIED','CANCELLED')), resolved_ms INTEGER, CHECK((state='PENDING' AND resolved_ms IS NULL) OR (state<>'PENDING' AND resolved_ms IS NOT NULL)))");
        db.execSQL("CREATE UNIQUE INDEX one_pending_stock_request ON stock_requests(material_id) WHERE state='PENDING'");
        db.execSQL("CREATE TRIGGER stock_request_no_delete BEFORE DELETE ON stock_requests BEGIN SELECT RAISE(ABORT,'Stock request audit cannot be deleted'); END");
        db.execSQL("CREATE TRIGGER stock_request_initial_state BEFORE INSERT ON stock_requests WHEN NEW.state<>'PENDING' BEGIN SELECT RAISE(ABORT,'Stock request must begin pending'); END");
        db.execSQL("CREATE TRIGGER stock_request_resolution BEFORE UPDATE ON stock_requests WHEN OLD.state<>'PENDING' OR NEW.state NOT IN ('APPLIED','CANCELLED') OR NEW.request_id IS NOT OLD.request_id OR NEW.material_id IS NOT OLD.material_id OR NEW.catalog_revision IS NOT OLD.catalog_revision OR NEW.expected_stock_revision IS NOT OLD.expected_stock_revision OR NEW.delta IS NOT OLD.delta OR NEW.reason IS NOT OLD.reason OR NEW.created_ms IS NOT OLD.created_ms OR (NEW.state='APPLIED' AND NOT EXISTS (SELECT 1 FROM stock_movements m WHERE m.request_id=OLD.request_id AND m.material_id=OLD.material_id AND m.catalog_revision=OLD.catalog_revision AND m.stock_revision=OLD.expected_stock_revision+1 AND m.delta=OLD.delta AND m.reason=OLD.reason)) OR (NEW.state='CANCELLED' AND EXISTS (SELECT 1 FROM stock_movements m WHERE m.request_id=OLD.request_id)) BEGIN SELECT RAISE(ABORT,'Invalid stock request transition'); END");
    }
    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (newVersion == SCHEMA_VERSION && oldVersion >= 1 && oldVersion < SCHEMA_VERSION) {
            if (oldVersion < 2) createStockLedger(db);
            if (oldVersion < 3) createRecipeSchema(db);
            if (oldVersion < 4) createPricingSchema(db);
            if(oldVersion < 5) createStockRequests(db);
            if(oldVersion<6) CheckoutJournal.create(db);
            if(oldVersion<7) CashierJournal.create(db);
            if(oldVersion<8) CredentialJournal.upgrade(db);
            if(oldVersion<9) StaffJournal.upgrade(db);
            if(oldVersion<10) AdminJournal.upgrade(db);
            if(oldVersion<11) DrawerJournal.upgrade(db);
            if(oldVersion<12) RefundJournal.upgrade(db);
            if(oldVersion<13) RecurringJournal.upgrade(db);
            if(oldVersion<14) CustomerJournal.upgrade(db);
            if(oldVersion<15) CustomerLinkJournal.upgrade(db);
            if(oldVersion<16) upgradeCreditSchema(db);
            if(oldVersion<17)QuotationJournal.upgrade(db);
            if(oldVersion<18)QuotationJournal.upgradeConversion(db);
            if(oldVersion<19)QuotationJournal.upgradeCreditConversion(db);
            if(oldVersion<20)ProductionJournal.upgrade(db);
            if(oldVersion<21)ProductionPolicy.upgrade(db);
            if(oldVersion<22)QuoteProductionJournal.upgrade(db);
            if(oldVersion<23)SyncOutboxSchema.install(db);
            if(oldVersion<24)SyncOutboxSchema.installConflictJournal(db);
            if(oldVersion<25)SyncOutboxSchema.installConflictClosures(db);
            return;
        }
        throw new IllegalStateException("No migration path; existing catalog preserved");
    }
    private static PricingProfile readPricing(SQLiteDatabase db,String serviceId) {
        long revision;
        PricingMath.Method method;
        boolean pages;
        try (Cursor c=db.query("pricing_profile_versions",new String[]{"revision","method","pages_copies"},"service_id=?",new String[]{serviceId},null,null,"revision DESC","1")) {
            if(!c.moveToFirst())return PricingProfile.defaults();
            revision=c.getLong(0);method=PricingMath.Method.valueOf(c.getString(1));pages=c.getInt(2)==1;
        }
        List<PricingMath.Tier> tiers=new ArrayList<>();
        try(Cursor c=db.query("pricing_tier_versions",new String[]{"threshold_hundredths","rate_centavos"},"service_id=? AND profile_revision=?",new String[]{serviceId,Long.toString(revision)},null,null,"threshold_hundredths")) {
            while(c.moveToNext())tiers.add(new PricingMath.Tier(c.getLong(0),c.getLong(1)));
        }
        return new PricingProfile(revision,method,pages,tiers);
    }
    /** Immutable snapshots make an earlier configured rate reproducible without changing catalog price history. */
    public PricingProfile pricing(String serviceId) {
        SQLiteDatabase db=getReadableDatabase();
        if(read(db,serviceId).kind!=CatalogEntry.Kind.SERVICE)throw new IllegalArgumentException("Not a service");
        return readPricing(db,serviceId);
    }
    public PricingProfile savePricing(String serviceId,long serviceRevision,long expectedPricingRevision,
                                      PricingMath.Method method,boolean pagesAndCopies,List<PricingMath.Tier> tiers) {
        return savePricing(null,serviceId,serviceRevision,expectedPricingRevision,method,pagesAndCopies,tiers);
    }
    PricingProfile saveAuthorizedFixturePricing(String token,String serviceId,long serviceRevision,long expectedPricingRevision,
                                      PricingMath.Method method,boolean pagesAndCopies,List<PricingMath.Tier> tiers) {
        return savePricing(ownerToken(token),serviceId,serviceRevision,expectedPricingRevision,method,pagesAndCopies,tiers);
    }
    private PricingProfile savePricing(String token,String serviceId,long serviceRevision,long expectedPricingRevision,
                                      PricingMath.Method method,boolean pagesAndCopies,List<PricingMath.Tier> tiers) {
        PricingProfile next=new PricingProfile(Math.addExact(expectedPricingRevision,1),method,pagesAndCopies,tiers);
        if(expectedPricingRevision<0)throw new IllegalArgumentException("Invalid expected pricing revision");
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try {
            CashierJournal.Principal actor=authorizeCatalogWrite(db,token);
            CatalogEntry service=read(db,serviceId);
            if(service.kind!=CatalogEntry.Kind.SERVICE||service.archived)throw new IllegalStateException("Select an active service");
            PricingProfile prior=readPricing(db,serviceId);
            if(service.revision!=serviceRevision||prior.revision!=expectedPricingRevision)
                throw new IllegalStateException("Service or pricing changed; reload before editing");
            if(prior.sameConfiguration(next))throw new IllegalArgumentException("No pricing change");
            ContentValues profile=new ContentValues();
            profile.put("service_id",serviceId);profile.put("revision",next.revision);
            profile.put("method",next.method.name());profile.put("pages_copies",next.pagesAndCopies?1:0);
            profile.put("service_revision",serviceRevision);profile.put("catalog_unit",service.unit);
            profile.put("created_ms",System.currentTimeMillis());
            db.insertOrThrow("pricing_profile_versions",null,profile);
            for(PricingMath.Tier tier:next.tiers){
                ContentValues row=new ContentValues();
                row.put("service_id",serviceId);row.put("profile_revision",next.revision);
                row.put("threshold_hundredths",tier.minQuantityHundredths);row.put("rate_centavos",tier.rateCentavos);
                db.insertOrThrow("pricing_tier_versions",null,row);
            }
            AdminJournal.append(db,actor,"PRICING_SAVE",serviceId,next.revision,null);
            db.setTransactionSuccessful();return next;
        } finally {db.endTransaction();}
    }
    public CatalogEntry create(CatalogEntry.Kind kind, String name, String unit, String price) {
        return create(null,kind,name,unit,price);
    }
    CatalogEntry createAuthorizedFixtureCatalog(String token,CatalogEntry.Kind kind, String name, String unit, String price) {
        return create(ownerToken(token),kind,name,unit,price);
    }
    private CatalogEntry create(String token,CatalogEntry.Kind kind, String name, String unit, String price) {
        return create(token,CatalogEntry.create(kind,name,unit,price),false);
    }
    /** One stable identity per native creation form; exact replay never creates a second item. */
    CatalogEntry createAuthorizedFixtureCatalog(String token,String id,CatalogEntry.Kind kind,String name,String unit,String price){
        return create(ownerToken(token),new CatalogEntry(id,kind,name,unit,QuoteMath.parseCentavos(price),1,false),true);
    }
    private CatalogEntry create(String token,CatalogEntry entry,boolean replay){
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            CashierJournal.Principal actor=authorizeCatalogWrite(db,token);
            if(replay){
                try(Cursor c=db.query("catalog",null,"id=?",new String[]{entry.id},null,null,null)){
                    if(c.moveToFirst()){
                        CatalogEntry existing=entry(c);
                        boolean exact=existing.revision==1&&!existing.archived&&existing.kind==entry.kind&&
                            existing.name.equals(entry.name)&&existing.unit.equals(entry.unit)&&existing.centavos==entry.centavos;
                        try(Cursor audit=db.rawQuery("SELECT 1 FROM cashier_admin_events WHERE action='CATALOG_CREATE' AND subject_id=? AND revision=1 AND actor_id=?",new String[]{entry.id,actor.id})){
                            if(!exact||!audit.moveToFirst())throw new IllegalStateException("Creation already recorded or changed; reload catalog");
                        }
                        db.setTransactionSuccessful();return existing;
                    }
                }
            }
            db.insertOrThrow("catalog", null, values(entry));
            history(db, entry, "CREATE");
            AdminJournal.append(db,actor,"CATALOG_CREATE",entry.id,entry.revision,null);
            db.setTransactionSuccessful();
            return entry;
        } finally { db.endTransaction(); }
    }
    public CatalogEntry edit(String id, long expectedRevision, String name, String unit, String price) {
        return mutate(null,id, expectedRevision, current -> current.edit(name, unit, price), "EDIT");
    }
    CatalogEntry editAuthorizedFixtureCatalog(String token,String id,long expectedRevision,String name,String unit,String price){
        return mutate(ownerToken(token),id,expectedRevision,current->current.edit(name,unit,price),"EDIT");
    }
    public CatalogEntry archive(String id, long expectedRevision, boolean archived) {
        return mutate(null,id, expectedRevision, current -> current.archive(archived), archived ? "ARCHIVE" : "RESTORE");
    }
    CatalogEntry archiveAuthorizedFixtureCatalog(String token,String id,long expectedRevision,boolean archived){
        return mutate(ownerToken(token),id,expectedRevision,current->current.archive(archived),archived?"ARCHIVE":"RESTORE");
    }
    private interface Change { CatalogEntry apply(CatalogEntry current); }
    private CatalogEntry mutate(String token,String id, long expectedRevision, Change change, String action) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            CashierJournal.Principal actor=authorizeCatalogWrite(db,token);
            CatalogEntry current = read(db, id);
            if (current.revision != expectedRevision) throw new IllegalStateException("Catalog entry changed; reload before editing");
            CatalogEntry next = change.apply(current);
            if (current.kind == CatalogEntry.Kind.MATERIAL) {
                if (pendingStock(db,id)!=null) throw new IllegalStateException("Resolve the pending stock movement before editing this material");
                StockMath.Balance stock = stockBalance(db, id);
                if (stock.revision > 0 && !current.unit.equals(next.unit)) throw new IllegalStateException("Material unit cannot change after stock movement history exists");
                if (!current.unit.equals(next.unit) && hasReference(db,"recipe_history",id)) throw new IllegalStateException("Material unit cannot change after recipe history exists");
                if (next.archived && hasReference(db,"service_materials",id)) throw new IllegalStateException("Remove material from linked service recipes before archiving");
                if (next.archived && stock.quantity != 0) throw new IllegalStateException("Reduce material stock to zero with a reason before archiving");
            }
            if (current.kind == CatalogEntry.Kind.SERVICE && !current.unit.equals(next.unit)
                    && (recipeRevision(db,id)>0 || readPricing(db,id).revision>0))
                throw new IllegalStateException("Service unit cannot change after material or pricing history exists; create a new service");
            int rows = db.update("catalog", values(next), "id=? AND revision=?", new String[]{id, Long.toString(expectedRevision)});
            if (rows != 1) throw new IllegalStateException("Catalog entry changed; reload before editing");
            history(db, next, action);
            AdminJournal.append(db,actor,"CATALOG_"+action,next.id,next.revision,null);
            db.setTransactionSuccessful();
            return next;
        } finally { db.endTransaction(); }
    }
    private static boolean hasReference(SQLiteDatabase db,String table,String materialId) {
        try(Cursor c=db.query(table,new String[]{"material_id"},"material_id=?",new String[]{materialId},null,null,null,"1")) {return c.moveToFirst();}
    }
    private static long recipeRevision(SQLiteDatabase db,String serviceId) {
        try(Cursor c=db.rawQuery("SELECT COALESCE(MAX(revision),0) FROM recipe_history WHERE service_id=?",new String[]{serviceId})) {
            if(!c.moveToFirst())throw new IllegalStateException("Cannot read recipe revision");
            return c.getLong(0);
        }
    }
    public long recipeRevision(String serviceId) {
        SQLiteDatabase db=getReadableDatabase();
        if(read(db,serviceId).kind!=CatalogEntry.Kind.SERVICE)throw new IllegalArgumentException("Not a service");
        return recipeRevision(db,serviceId);
    }
    public long setMaterialUsage(String serviceId,long serviceRevision,String materialId,long materialRevision,long expectedRecipeRevision,long quantityMilli) {
        return setMaterialUsage(null,serviceId,serviceRevision,materialId,materialRevision,expectedRecipeRevision,quantityMilli);
    }
    long setAuthorizedFixtureMaterialUsage(String token,String serviceId,long serviceRevision,String materialId,long materialRevision,long expectedRecipeRevision,long quantityMilli) {
        return setMaterialUsage(ownerToken(token),serviceId,serviceRevision,materialId,materialRevision,expectedRecipeRevision,quantityMilli);
    }
    private long setMaterialUsage(String token,String serviceId,long serviceRevision,String materialId,long materialRevision,long expectedRecipeRevision,long quantityMilli) {
        if(quantityMilli<0||quantityMilli>StockMath.MAX)throw new IllegalArgumentException("Invalid recipe quantity");
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransaction();
        try {
            CashierJournal.Principal actor=authorizeCatalogWrite(db,token);
            CatalogEntry service=read(db,serviceId), material=read(db,materialId);
            if(service.kind!=CatalogEntry.Kind.SERVICE||material.kind!=CatalogEntry.Kind.MATERIAL||service.archived||material.archived)
                throw new IllegalStateException("Only active services and materials may be linked");
            if(service.revision!=serviceRevision||material.revision!=materialRevision||recipeRevision(db,serviceId)!=expectedRecipeRevision)
                throw new IllegalStateException("Catalog or recipe changed; reload before editing");
            String[] pair={serviceId,materialId};
            long prior=0;
            try(Cursor c=db.query("service_materials",new String[]{"quantity_milli"},"service_id=? AND material_id=?",pair,null,null,null)) {
                if(c.moveToFirst())prior=c.getLong(0);
            }
            if(prior==quantityMilli)throw new IllegalArgumentException("No recipe change");
            if(prior==0 && quantityMilli>0) {
                try(Cursor c=db.rawQuery("SELECT COUNT(*) FROM service_materials WHERE service_id=?",new String[]{serviceId})) {
                    if(!c.moveToFirst()||c.getInt(0)>=100)throw new IllegalArgumentException("Maximum 100 material bindings");
                }
            }
            if(quantityMilli==0) {
                if(db.delete("service_materials","service_id=? AND material_id=?",pair)!=1)throw new IllegalStateException("Recipe changed");
            } else {
                ContentValues binding=new ContentValues();
                binding.put("service_id",serviceId);binding.put("material_id",materialId);binding.put("quantity_milli",quantityMilli);binding.put("unit",material.unit);
                if(prior==0)db.insertOrThrow("service_materials",null,binding);
                else if(db.update("service_materials",binding,"service_id=? AND material_id=?",pair)!=1)throw new IllegalStateException("Recipe changed");
            }
            long revision=Math.addExact(expectedRecipeRevision,1);
            ContentValues log=new ContentValues();
            log.put("service_id",serviceId);log.put("material_id",materialId);log.put("revision",revision);log.put("quantity_milli",quantityMilli);log.put("unit",material.unit);
            log.put("material_revision",materialRevision);log.put("service_revision",serviceRevision);log.put("created_ms",System.currentTimeMillis());
            db.insertOrThrow("recipe_history",null,log);
            AdminJournal.append(db,actor,"RECIPE_SAVE",serviceId,revision,null);
            db.setTransactionSuccessful();return revision;
        } finally {db.endTransaction();}
    }
    public static final class RecipeBinding {
        public final String materialId, unit;
        public final long quantityMilli;
        RecipeBinding(String id,String unit,long quantity){this.materialId=id;this.unit=unit;this.quantityMilli=quantity;}
    }
    public List<RecipeBinding> recipeBindings(String serviceId) {
        SQLiteDatabase db=getReadableDatabase();
        if(read(db,serviceId).kind!=CatalogEntry.Kind.SERVICE)throw new IllegalArgumentException("Not a service");
        return readRecipeBindings(db,serviceId);
    }
    private static List<RecipeBinding> readRecipeBindings(SQLiteDatabase db,String serviceId){
        List<RecipeBinding> result=new ArrayList<>();
        try(Cursor c=db.query("service_materials",new String[]{"material_id","unit","quantity_milli"},"service_id=?",new String[]{serviceId},null,null,"material_id")){
            while(c.moveToNext())result.add(new RecipeBinding(c.getString(0),c.getString(1),c.getLong(2)));
        }
        return result;
    }
    public MaterialCost.Estimate estimateMaterials(String serviceId,int quantity) {
        QuoteMath.total(0,quantity);
        return estimateMaterialsByHundredths(serviceId,(long)quantity*100);
    }
    public MaterialCost.Estimate estimateMaterialsByHundredths(String serviceId,long unitsHundredths) {
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransactionNonExclusive();
        try {
            CatalogEntry service=read(db,serviceId);
            if(service.kind!=CatalogEntry.Kind.SERVICE||service.archived)throw new IllegalArgumentException("Select an active service");
            List<MaterialCost.Component> components=new ArrayList<>();
            try(Cursor c=db.query("service_materials",new String[]{"material_id","quantity_milli","unit"},"service_id=?",new String[]{serviceId},null,null,"material_id")) {
                while(c.moveToNext()) {
                    CatalogEntry material=read(db,c.getString(0));
                    if(material.archived||material.kind!=CatalogEntry.Kind.MATERIAL||!material.unit.equals(c.getString(2)))
                        throw new IllegalStateException("Recipe contains unavailable material");
                    components.add(new MaterialCost.Component(material.centavos,c.getLong(1),stockBalance(db,material.id).quantity));
                }
            }
            MaterialCost.Estimate result=MaterialCost.estimateFractional(components,unitsHundredths);
            db.setTransactionSuccessful();return result;
        } finally {db.endTransaction();}
    }
    /** Read-only confirmation plan from one consistent database snapshot. */
    public CheckoutPlan.Proposal prepareCheckout(String requestId,String serviceId,long expectedServiceRevision,
                                                  long expectedPricingRevision,long expectedRecipeRevision,
                                                  CheckoutPlan.Inputs inputs) {
        SQLiteDatabase db=getWritableDatabase();
        db.beginTransactionNonExclusive();
        try {
            CheckoutPlan.Proposal p=readCheckoutPlan(db,requestId,serviceId,expectedServiceRevision,expectedPricingRevision,expectedRecipeRevision,inputs);
            db.setTransactionSuccessful();return p;
        }finally{db.endTransaction();}
    }
    private static CheckoutPlan.Proposal readCheckoutPlan(SQLiteDatabase db,String requestId,String serviceId,
                             long expectedServiceRevision,long expectedPricingRevision,long expectedRecipeRevision,CheckoutPlan.Inputs inputs){
        CatalogEntry service=read(db,serviceId);
        if(service.kind!=CatalogEntry.Kind.SERVICE||service.archived)throw new IllegalArgumentException("Select an active service");
        PricingProfile profile=readPricing(db,serviceId);
        long recipe=recipeRevision(db,serviceId);
        if(service.revision!=expectedServiceRevision||profile.revision!=expectedPricingRevision||recipe!=expectedRecipeRevision)
            throw new IllegalStateException("Service, pricing or recipe changed; review a fresh quotation");
        return CheckoutPlan.prepare(requestId,service,profile,recipe,inputs,readCheckoutMaterials(db,serviceId));
    }
    private static List<CheckoutPlan.Material> readCheckoutMaterials(SQLiteDatabase db,String serviceId){
        List<CheckoutPlan.Material> materials=new ArrayList<>();
        try(Cursor c=db.query("service_materials",new String[]{"material_id","quantity_milli","unit"},
                              "service_id=?",new String[]{serviceId},null,null,"material_id")){
            while(c.moveToNext()){
                CatalogEntry material=read(db,c.getString(0));
                if(!material.unit.equals(c.getString(2)))throw new IllegalStateException("Recipe unit changed; review before checkout");
                StockMath.Balance balance=stockBalance(db,material.id);
                materials.add(new CheckoutPlan.Material(material,c.getLong(1),balance.revision,balance.quantity,pendingStock(db,material.id)!=null));
            }
        }
        return materials;
    }
    private interface FixtureAction<T>{T run(SQLiteDatabase db);}
    private <T> T fixtureTransaction(FixtureAction<T> action){
        requireCheckoutFixture();SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{T result=action.run(db);db.setTransactionSuccessful();return result;}
        finally{db.endTransaction();}
    }
    /** Isolated ordinary owner foundation; not exposed by the preview UI.
     * Existing populated preview catalogs require an explicit migration, never silent account setup.
     * Ordinary checkout, restore replacement and automatic recovery remain disabled.
     */
    private String ordinaryOwnerToken(String token){
        if(fixtureCheckoutWrites||token==null)throw new IllegalStateException("Ordinary owner sign in required");
        return token;
    }
    static final class OrdinaryProductionPolicyView {
        final CatalogEntry service;
        final ProductionPolicy.Setting setting;

        OrdinaryProductionPolicyView(CatalogEntry service, ProductionPolicy.Setting setting) {
            this.service = service;
            this.setting = setting;
        }
    }

    OrdinaryProductionPolicyView authorizedOrdinaryProductionPolicy(String token, String serviceId) {
        return ordinaryOwnerTransaction(db -> {
            requireOrdinaryOwner(db, token);
            CatalogEntry service = read(db, serviceId);
            if (service.kind != CatalogEntry.Kind.SERVICE || service.archived)
                throw new IllegalStateException("Active service required");
            return new OrdinaryProductionPolicyView(service, ProductionPolicy.read(db, serviceId));
        });
    }

    ProductionPolicy.Setting setAuthorizedOrdinaryProductionPolicy(String token, String serviceId,
            long catalogRevision, long policyRevision, boolean enabled) {
        return ordinaryOwnerTransaction(db -> {
            CashierJournal.Principal owner = requireOrdinaryOwner(db, token);
            CatalogEntry service = read(db, serviceId);
            if (service.kind != CatalogEntry.Kind.SERVICE || service.archived || service.revision != catalogRevision)
                throw new IllegalStateException("Service changed. Reload the production setting.");
            return ProductionPolicy.set(db, owner, serviceId, catalogRevision, policyRevision,
                    enabled, System.currentTimeMillis());
        });
    }

    static final class OrdinaryPricingView {
        final CatalogEntry service;final PricingProfile profile;
        OrdinaryPricingView(CatalogEntry service,PricingProfile profile){this.service=service;this.profile=profile;}
    }
    OrdinaryPricingView authorizedOrdinaryPricing(String token,String id){
        return ordinaryOwnerTransaction(db->{
            requireOrdinaryOwner(db,token);CatalogEntry service=read(db,id);
            if(service.kind!=CatalogEntry.Kind.SERVICE||service.archived)throw new IllegalStateException("Active service required");
            return new OrdinaryPricingView(service,readPricing(db,id));
        });
    }
    PricingProfile saveAuthorizedOrdinaryPricing(String token,String serviceId,long serviceRevision,long expectedPricingRevision,
                                      PricingMath.Method method,boolean pagesAndCopies,List<PricingMath.Tier> tiers) {
        return savePricing(ordinaryOwnerToken(token),serviceId,serviceRevision,expectedPricingRevision,method,pagesAndCopies,tiers);
    }
    CatalogEntry createAuthorizedOrdinaryCatalog(String token,CatalogEntry.Kind kind, String name, String unit, String price) {
        return create(ordinaryOwnerToken(token),kind,name,unit,price);
    }
    CatalogEntry createAuthorizedOrdinaryCatalog(String token,String id,CatalogEntry.Kind kind,String name,String unit,String price){
        return create(ordinaryOwnerToken(token),new CatalogEntry(id,kind,name,unit,QuoteMath.parseCentavos(price),1,false),true);
    }
    CatalogEntry createAuthorizedOrdinaryServiceStarter(String token,String id,String name,String unit,String price,
                                                       PricingMath.Method method,boolean pages){
        PricingProfile requested=new PricingProfile(0,method,pages,java.util.Collections.emptyList());
        CatalogEntry entry=new CatalogEntry(id,CatalogEntry.Kind.SERVICE,name,unit,QuoteMath.parseCentavos(price),1,false);
        return ordinaryOwnerTransaction(db->{
            requireOrdinaryOwner(db,token);
            String owner=ordinaryOwnerToken(token);
            // The nested catalog/pricing operations share this transaction on the current thread.
            // A pricing failure rolls back the catalog row and both audit entries.
            CatalogEntry saved=create(owner,entry,false);
            if(!PricingProfile.defaults().sameConfiguration(requested))
                savePricing(owner,id,saved.revision,0,method,pages,requested.tiers);
            return saved;
        });
    }
    // A pair is one owner transaction. A duplicate second name must roll back the first
    // service, pricing, paper binding and all associated owner events.
    void createDocumentVariants(String token,String title,CatalogEntry paper,String monoId,String mono,
                                String colorId,String color){
        ordinaryOwnerTransaction(db->{
            requireOrdinaryOwner(db,token);
            CatalogEntry current=read(db,paper.id);
            if(current.revision!=paper.revision||ServiceVariant.paper(current)==null)
                throw new IllegalStateException("Paper changed. Select it again.");
            if(mono.isEmpty()&&color.isEmpty())throw new IllegalArgumentException("Enter at least one rate.");
            for(boolean colored:new boolean[]{false,true}){
                String rate=colored?color:mono;
                if(rate.isEmpty())continue;
                ServiceVariant variant=ServiceVariant.document(colored?colorId:monoId,title,current,colored,rate);
                insertVariant(db,token,variant);
                setMaterialUsage(ordinaryOwnerToken(token),variant.entry.id,1,current.id,current.revision,0,1000);
            }
            return null;
        });
    }

    private void insertVariant(SQLiteDatabase db,String token,ServiceVariant variant){
        CatalogEntry entry=variant.entry;
        try(Cursor duplicate=db.rawQuery("SELECT 1 FROM catalog WHERE kind='SERVICE' AND archived=0 AND name=? COLLATE NOCASE LIMIT 1",
                new String[]{entry.name})){
            if(duplicate.moveToFirst())throw new IllegalArgumentException("That service already exists. Edit it or use another name.");
        }
        String owner=ordinaryOwnerToken(token);
        create(owner,entry,false);
        PricingProfile profile=variant.profile;
        if(!PricingProfile.defaults().sameConfiguration(profile))
            savePricing(owner,entry.id,1,0,profile.method,profile.pagesAndCopies,profile.tiers);
    }

    static final class OptionSource {
        final CatalogEntry service;
        final PricingProfile profile;
        final long recipe;
        final ProductionPolicy.Setting production;
        final int materialCount;
        OptionSource(SQLiteDatabase db,String id){
            service=read(db,id);
            if(service.archived||service.kind!=CatalogEntry.Kind.SERVICE)throw new IllegalArgumentException("Select an active service.");
            profile=readPricing(db,id);
            recipe=recipeRevision(db,id);
            production=ProductionPolicy.read(db,id);
            materialCount=readRecipeBindings(db,id).size();
        }
    }
    OptionSource optionSource(String token,String id){
        return ordinaryOwnerTransaction(db->{requireOrdinaryOwner(db,token);return new OptionSource(db,id);});
    }
    void createServiceOption(String token,OptionSource expected,String id,String label,String delta,String multiplier){
        ordinaryOwnerTransaction(db->{
            CashierJournal.Principal actor=requireOrdinaryOwner(db,token);
            String source=expected.service.id;
            OptionSource now=new OptionSource(db,source);
            if(now.service.revision!=expected.service.revision||now.profile.revision!=expected.profile.revision||
                now.recipe!=expected.recipe||now.production.revision!=expected.production.revision)
                throw new IllegalStateException("Source settings changed. Review the service again.");
            ServiceVariant variant=ServiceVariant.option(id,now.service,now.profile,label,delta,multiplier);
            insertVariant(db,token,variant);
            long revision=0;
            for(RecipeBinding binding:readRecipeBindings(db,source)){
                CatalogEntry material=read(db,binding.materialId);
                if(!material.unit.equals(binding.unit))throw new IllegalStateException("Material unit changed.");
                revision=setMaterialUsage(ordinaryOwnerToken(token),id,1,material.id,material.revision,revision,binding.quantityMilli);
            }
            if(now.production.enabled)ProductionPolicy.set(db,actor,id,1,0,true,System.currentTimeMillis());
            return null;
        });
    }
    CatalogEntry editAuthorizedOrdinaryCatalog(String token,String id,long expectedRevision,String name,String unit,String price){
        return mutate(ordinaryOwnerToken(token),id,expectedRevision,current->current.edit(name,unit,price),"EDIT");
    }
    CatalogEntry archiveAuthorizedOrdinaryCatalog(String token,String id,long expectedRevision,boolean archived){
        return mutate(ordinaryOwnerToken(token),id,expectedRevision,current->current.archive(archived),archived?"ARCHIVE":"RESTORE");
    }
    static final class OrdinaryRecipeView {
        final CatalogEntry service;final long revision;final CatalogPage materials;
        final List<RecipeBinding> bindings;final MaterialCost.Estimate estimate;
        OrdinaryRecipeView(CatalogEntry service,long revision,CatalogPage materials,List<RecipeBinding> bindings,MaterialCost.Estimate estimate){
            this.service=service;this.revision=revision;this.materials=materials;
            this.bindings=java.util.Collections.unmodifiableList(new ArrayList<>(bindings));this.estimate=estimate;
        }
        long usage(String id){for(RecipeBinding binding:bindings)if(binding.materialId.equals(id))return binding.quantityMilli;return 0;}
    }
    OrdinaryRecipeView authorizedOrdinaryRecipe(String token,String id,int offset){
        return ordinaryOwnerTransaction(db->{
            requireOrdinaryOwner(db,token);CatalogEntry service=read(db,id);
            if(service.kind!=CatalogEntry.Kind.SERVICE||service.archived)throw new IllegalStateException("Active service required");
            List<RecipeBinding> bindings=readRecipeBindings(db,id);
            List<MaterialCost.Component> components=new ArrayList<>();MaterialCost.Estimate estimate=null;
            try{
                for(RecipeBinding binding:bindings){
                    CatalogEntry material=read(db,binding.materialId);
                    if(material.archived||material.kind!=CatalogEntry.Kind.MATERIAL||!material.unit.equals(binding.unit))
                        throw new IllegalStateException("Material unavailable");
                    components.add(new MaterialCost.Component(material.centavos,binding.quantityMilli,stockBalance(db,material.id).quantity));
                }
                estimate=MaterialCost.estimate(components,1);
            }catch(IllegalArgumentException|IllegalStateException unavailable){/* Expose unavailable estimate, not a false cost. */}
            return new OrdinaryRecipeView(service,recipeRevision(db,id),catalogPage(db,CatalogEntry.Kind.MATERIAL,false,offset),bindings,estimate);
        });
    }
    long setAuthorizedOrdinaryMaterialUsage(String token,String serviceId,long serviceRevision,String materialId,long materialRevision,long expectedRecipeRevision,long quantityMilli) {
        return setMaterialUsage(ordinaryOwnerToken(token),serviceId,serviceRevision,materialId,materialRevision,expectedRecipeRevision,quantityMilli);
    }
    StockRequest stageAuthorizedOrdinaryStock(String token,String requestId,String id,long catalogRevision,long expectedStockRevision,long delta,String note) {
        return stageStock(ordinaryOwnerToken(token),requestId,id,catalogRevision,expectedStockRevision,delta,note);
    }
    StockMath.Balance applyAuthorizedOrdinaryStock(String token,String requestId) {
        return applyStagedStock(ordinaryOwnerToken(token),requestId);
    }
    void cancelAuthorizedOrdinaryStock(String token,String requestId) {
        cancelStagedStock(ordinaryOwnerToken(token),requestId);
    }
    private <T> T ordinaryOwnerTransaction(FixtureAction<T> action){
        if(fixtureCheckoutWrites)throw new IllegalStateException("Ordinary database required");
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try{T result=action.run(db);db.setTransactionSuccessful();return result;}
        finally{db.endTransaction();}
    }
    private static CashierJournal.Principal requireOrdinaryOwner(SQLiteDatabase db,String token){
        CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
        CashierSecurity.requireOwner(actor.role);return actor;
    }
    enum OrdinaryOwnerState { EMPTY, EXISTING_CATALOG, CONFIGURED }
    OrdinaryOwnerState ordinaryOwnerState(){
        return ordinaryOwnerTransaction(db->{
            if(CashierJournal.initialized(db))return OrdinaryOwnerState.CONFIGURED;
            try(Cursor rows=db.rawQuery("SELECT COUNT(*) FROM catalog",null)){
                if(!rows.moveToFirst())throw new IllegalStateException("Catalog state unavailable");
                return rows.getLong(0)==0?OrdinaryOwnerState.EMPTY:OrdinaryOwnerState.EXISTING_CATALOG;
            }
        });
    }
    CashierJournal.Principal bootstrapOrdinaryOwner(String username,char[] password){
        return ordinaryOwnerTransaction(db->{
            try(Cursor c=db.rawQuery("SELECT COUNT(*) FROM catalog",null)){
                if(!c.moveToFirst()||c.getLong(0)!=0)throw new IllegalStateException("Existing catalog requires explicit migration");
            }
            NativeBackupSnapshot.requireRestoreReady(db);
            return CashierJournal.bootstrap(db,username,password,System.currentTimeMillis());
        });
    }
    /** Explicit local setup for a populated, previously unauthenticated catalog.
     * Retain encrypted pre-setup recovery before committing the owner account.
     * This is not a live restore.
     */
    java.nio.file.Path migrateOrdinaryOwner(String username,char[] password,char[] recoveryPassword,boolean confirmed){
        if(!confirmed)throw new IllegalArgumentException("Explicit catalog migration confirmation required");
        CashierSecurity.username(username);
        CashierSecurity.validatePassword(password);
        CashierSecurity.validatePassword(recoveryPassword);
        if(java.util.Arrays.equals(password,recoveryPassword))throw new IllegalArgumentException("Use an independent recovery passphrase");
        return ordinaryOwnerTransaction(db->{
            if(CashierJournal.initialized(db))throw new IllegalStateException("Owner setup already completed");
            NativeBackupSnapshot.requireRestoreReady(db);
            byte[] archive=NativeBackupSnapshot.create(db,backupContext.getCacheDir(),recoveryPassword);
            try{
                NativeBackupSnapshot.review(db,backupContext.getCacheDir(),archive,recoveryPassword);
                java.nio.file.Path directory=RecoveryArchive.ordinaryDirectory(backupContext.getFilesDir().toPath(),databasePath);
                java.nio.file.Path recovery=RecoveryArchive.persist(directory,archive,SCHEMA_VERSION,recoveryPassword);
                CashierJournal.bootstrap(db,username,password,System.currentTimeMillis());
                return recovery;
            }catch(java.io.IOException ex){throw new IllegalStateException("Unable to retain pre-setup recovery",ex);}
            finally{java.util.Arrays.fill(archive,(byte)0);}
        });
    }
    String signInOrdinaryOwner(String username,char[] password){
        String token=ordinaryOwnerTransaction(db->{
            long now=System.currentTimeMillis();
            String result=CashierJournal.signIn(db,username,password,now);
            if(result!=null){
                CashierJournal.Principal principal=CashierJournal.requireSession(db,result,now);
                if(principal.role!=CashierSecurity.Role.OWNER){CashierJournal.signOut(db,result,now);return null;}
            }
            return result;
        });
        if(token==null)throw new IllegalStateException("Sign in denied");
        return token;
    }
    /** Ordinary staff/shift foundation. No checkout writes or UI activation in this increment. */
    CashierJournal.Principal createOrdinaryCashier(String ownerToken,String username,char[] password){
        return ordinaryOwnerTransaction(db->CashierJournal.createCashier(db,requireOrdinaryOwner(db,ownerToken),username,password,System.currentTimeMillis()));
    }
    String signInOrdinaryOperator(String username,char[] password){
        String token=ordinaryOwnerTransaction(db->CashierJournal.signIn(db,username,password,System.currentTimeMillis()));
        if(token==null)throw new IllegalStateException("Sign in denied");
        return token;
    }
    CashierJournal.Principal ordinaryOperator(String token){
        return ordinaryOwnerTransaction(db->CashierJournal.requireSession(db,token,System.currentTimeMillis()));
    }
    void signOutOrdinaryOperator(String token){
        ordinaryOwnerTransaction(db->{CashierJournal.signOut(db,token,System.currentTimeMillis());return null;});
    }
    CashierJournal.Shift openOrdinaryShift(String token,String id,long opening){
        return ordinaryOwnerTransaction(db->CashierJournal.openShift(db,CashierJournal.requireSession(db,token,System.currentTimeMillis()),id,opening,System.currentTimeMillis()));
    }
    CashierJournal.Shift activeOrdinaryShift(String token){
        return ordinaryOwnerTransaction(db->CashierJournal.activeShift(db,CashierJournal.requireSession(db,token,System.currentTimeMillis())));
    }
    long expectedOrdinaryCash(String token,String id){
        return ordinaryOwnerTransaction(db->CashierJournal.expected(db,CashierJournal.requireShift(db,CashierJournal.requireSession(db,token,System.currentTimeMillis()),id,false)));
    }
    CashierJournal.Shift closeOrdinaryShift(String token,String id,long counted,long reviewedExpected){
        return ordinaryOwnerTransaction(db->{
            long now=System.currentTimeMillis();
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,now);
            CashierJournal.Shift shift=CashierJournal.requireShift(db,actor,id,false);
            if(CashierJournal.expected(db,shift)!=ShiftMath.money(reviewedExpected))
                throw new IllegalStateException("Drawer changed; reload and review again");
            return CashierJournal.closeShift(db,actor,id,counted,now);
        });
    }

    CatalogPage authorizedOrdinaryCheckoutServices(String token,int offset){
        return ordinaryOwnerTransaction(db->{
            CashierJournal.requireSession(db,token,System.currentTimeMillis());
            return catalogPage(db,CatalogEntry.Kind.SERVICE,false,offset);
        });
    }
    CheckoutSelection authorizedOrdinaryCheckoutSelection(String token,String id,long expectedRevision){
        return ordinaryOwnerTransaction(db->{
            CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CatalogEntry service=read(db,id);
            if(service.kind!=CatalogEntry.Kind.SERVICE||service.archived||service.revision!=expectedRevision)
                throw new IllegalStateException("Service changed; reload and select again");
            return new CheckoutSelection(service,readPricing(db,id),recipeRevision(db,id),!readRecipeBindings(db,id).isEmpty());
        });
    }
    CheckoutPlan.Proposal prepareAuthorizedOrdinaryCheckout(String token,String shiftId,String requestId,CheckoutSelection selected,CheckoutPlan.Inputs inputs){
        return ordinaryOwnerTransaction(db->{
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CashierJournal.requireShift(db,actor,shiftId,true);
            DrawerJournal.requireNoPending(db,shiftId);
            if(selected==null)throw new IllegalArgumentException("Select an active service");
            return readCheckoutPlan(db,requestId,selected.service.id,selected.service.revision,selected.profile.revision,selected.recipeRevision,inputs);
        });
    }
    CheckoutJournal.Record stageAuthorizedOrdinaryCheckout(String token,String shiftId,CheckoutPlan.Proposal reviewed){
        return ordinaryOwnerTransaction(db->{
            CashierJournal.Principal p=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            if(reviewed==null)throw new IllegalArgumentException("Checkout proposal required");
            CheckoutJournal.Record prior=CheckoutJournal.read(db,reviewed.requestId);
            if(prior!=null){
                CashierJournal.Shift linked=CashierJournal.requireCheckoutLink(db,p,prior.id,"PENDING".equals(prior.state));
                if(!linked.id.equals(shiftId))throw new IllegalStateException("Checkout assigned to another shift");
                prior.verifyFingerprint(reviewed.fingerprint());CustomerLinkJournal.verify(db,prior.id,null);return prior;
            }
            CashierJournal.Shift shift=CashierJournal.requireShift(db,p,shiftId,true);
            DrawerJournal.requireNoPending(db,shift.id);
            CheckoutJournal.Record staged=stageCheckout(db,reviewed);
            CashierJournal.link(db,staged.id,shift);CustomerLinkJournal.link(db,p,staged.id,null);return staged;
        });
    }
    CheckoutJournal.Record authorizedOrdinaryCheckout(String token,String id){
        return ordinaryOwnerTransaction(db->{
            StockMath.validateRequestId(id);
            CashierJournal.Principal p=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CashierJournal.requireCheckoutLink(db,p,id,false);
            return CheckoutJournal.read(db,id);
        });
    }
    List<CheckoutJournal.Record> pendingAuthorizedOrdinaryCheckouts(String token,String shiftId,int limit){
        return ordinaryOwnerTransaction(db->{
            if(limit<1||limit>50)throw new IllegalArgumentException("Invalid checkout limit");
            CashierJournal.Principal p=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CashierJournal.requireShift(db,p,shiftId,false);List<CheckoutJournal.Record> result=new ArrayList<>();
            try(Cursor c=db.rawQuery("SELECT r.request_id FROM cashier_shift_checkouts l JOIN checkout_requests r ON l.request_id=r.request_id WHERE l.shift_id=? AND r.state='PENDING' ORDER BY r.created_ms,r.request_id LIMIT ?",new String[]{shiftId,Integer.toString(limit)})){
                while(c.moveToNext())result.add(CheckoutJournal.read(db,c.getString(0)));
            }
            return result;
        });
    }
    CheckoutJournal.Record applyAuthorizedOrdinaryCheckout(String token,String id,String fingerprint){
        return ordinaryOwnerTransaction(db->{
            StockMath.validateRequestId(id);CashierJournal.Principal p=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CheckoutJournal.Record r=CheckoutJournal.read(db,id);if(r==null)throw new IllegalStateException("Unknown checkout request");
            CashierJournal.Shift shift=CashierJournal.requireCheckoutLink(db,p,id,"PENDING".equals(r.state));
            if("PENDING".equals(r.state)){
                DrawerJournal.requireNoPending(db,shift.id);
                ShiftMath.addPayment(CashierJournal.expected(db,shift),r.total);
            }
            // The immutable stock-link trigger requires the historical checkout reason prefix.
            // Ordinary provenance is established by the authenticated operator/shift link, not the reason label.
            CheckoutJournal.Record applied=applyCheckout(db,id,fingerprint);
            if("PENDING".equals(r.state))ProductionPolicy.onNewSale(db,p,applied.serviceId,applied.id,System.currentTimeMillis());
            return applied;
        });
    }
    CheckoutJournal.Record cancelAuthorizedOrdinaryCheckout(String token,String id,String fingerprint,String reason){
        return ordinaryOwnerTransaction(db->{
            StockMath.validateRequestId(id);CashierJournal.Principal p=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CheckoutJournal.Record r=CheckoutJournal.read(db,id);if(r==null)throw new IllegalStateException("Unknown checkout request");
            CashierJournal.requireCheckoutLink(db,p,id,"PENDING".equals(r.state));
            return cancelCheckout(db,id,fingerprint,reason);
        });
    }
    void signOutOrdinaryOwner(String token){
        ordinaryOwnerTransaction(db->{requireOrdinaryOwner(db,token);CashierJournal.signOut(db,token,System.currentTimeMillis());return null;});
    }
    java.util.List<RecoveryArchive.Entry> listOrdinaryBackups(String token){
        return ordinaryOwnerTransaction(db->{
            requireOrdinaryOwner(db,token);
            try{return RecoveryArchive.list(RecoveryArchive.ordinaryDirectory(backupContext.getFilesDir().toPath(),databasePath));}
            catch(java.io.IOException ex){throw new IllegalStateException("Backup list unavailable",ex);}
        });
    }
    String retainOrdinaryBackup(String token,char[] password){
        return ordinaryOwnerTransaction(db->{
            requireOrdinaryOwner(db,token);
            byte[] archive=NativeBackupSnapshot.create(db,backupContext.getCacheDir(),password);
            try{
                NativeBackupSnapshot.review(db,backupContext.getCacheDir(),archive,password);
                return RecoveryArchive.persist(RecoveryArchive.ordinaryDirectory(backupContext.getFilesDir().toPath(),databasePath),archive,SCHEMA_VERSION,password).getFileName().toString();
            }catch(java.io.IOException ex){throw new IllegalStateException("Backup retention unavailable",ex);}
            finally{java.util.Arrays.fill(archive,(byte)0);}
        });
    }
    NativeBackupSnapshot.Review reviewRetainedOrdinaryBackup(String token,String name,char[] password){
        return ordinaryOwnerTransaction(db->{
            requireOrdinaryOwner(db,token);
            byte[] archive=null;
            try{
                archive=RecoveryArchive.read(RecoveryArchive.ordinaryDirectory(backupContext.getFilesDir().toPath(),databasePath),name);
                return NativeBackupSnapshot.review(db,backupContext.getCacheDir(),archive,password);
            }catch(java.io.IOException ex){throw new IllegalStateException("Backup unavailable",ex);}
            finally{if(archive!=null)java.util.Arrays.fill(archive,(byte)0);}
        });
    }
    byte[] encryptedOrdinaryBackup(String token,char[] password){
        return ordinaryOwnerTransaction(db->{requireOrdinaryOwner(db,token);return NativeBackupSnapshot.create(db,backupContext.getCacheDir(),password);});
    }
    NativeBackupSnapshot.Review reviewEncryptedOrdinaryBackup(String token,byte[] archive,char[] password){
        return ordinaryOwnerTransaction(db->{requireOrdinaryOwner(db,token);return NativeBackupSnapshot.review(db,backupContext.getCacheDir(),archive,password);});
    }
    NativeBackupSnapshot.Review checkOrdinaryRestoreReadiness(String token,byte[] archive,char[] password){
        return ordinaryOwnerTransaction(db->{
            requireOrdinaryOwner(db,token);
            return NativeBackupSnapshot.reviewForRestore(db,backupContext.getCacheDir(),archive,password,token);
        });
    }
    byte[] encryptedFixtureBackup(String token,char[] password){
        return fixtureTransaction(db->{requireFixtureOwner(db,token);return NativeBackupSnapshot.create(db,backupContext.getCacheDir(),password);});
    }
    NativeBackupSnapshot.Review reviewEncryptedFixtureBackup(String token,byte[] archive,char[] password){
        return fixtureTransaction(db->{requireFixtureOwner(db,token);return NativeBackupSnapshot.review(db,backupContext.getCacheDir(),archive,password);});
    }
    byte[] migrateEncryptedFixtureBackup(String token,byte[] archive,char[] password){
        return fixtureTransaction(db->{requireFixtureOwner(db,token);return NativeBackupSnapshot.migrateToCurrent(db,backupContext.getCacheDir(),archive,password);});
    }
    boolean fixtureInitialized(){
        return fixtureTransaction(CashierJournal::initialized);
    }
    /** UI training setup: create the owner and deterministic-scope demonstration records together.
     * The fixture database must be empty; never import or overwrite ordinary preview catalog data.
     */
    void bootstrapDemoFixtureOwner(String username,char[] password){
        fixtureTransaction(db->{
            try(Cursor c=db.rawQuery("SELECT COUNT(*) FROM catalog",null)){
                if(!c.moveToFirst()||c.getLong(0)!=0)throw new IllegalStateException("Training catalog must be empty");
            }
            CashierJournal.bootstrap(db,username,password,System.currentTimeMillis());
            CatalogEntry service=CatalogEntry.create(CatalogEntry.Kind.SERVICE,"Training document print","page","2.50");
            CatalogEntry paper=CatalogEntry.create(CatalogEntry.Kind.MATERIAL,"Training paper","sheet","1.00");
            db.insertOrThrow("catalog",null,values(service));history(db,service,"CREATE");
            db.insertOrThrow("catalog",null,values(paper));history(db,paper,"CREATE");
            appendMovement(db,java.util.UUID.randomUUID().toString(),paper.id,1,0,50000,"Synthetic training initial stock");
            ContentValues binding=new ContentValues();binding.put("service_id",service.id);binding.put("material_id",paper.id);
            binding.put("quantity_milli",1000L);binding.put("unit",paper.unit);db.insertOrThrow("service_materials",null,binding);
            ContentValues audit=new ContentValues();audit.put("service_id",service.id);audit.put("revision",1L);audit.put("material_id",paper.id);
            audit.put("quantity_milli",1000L);audit.put("unit",paper.unit);audit.put("material_revision",1L);audit.put("service_revision",1L);
            audit.put("created_ms",System.currentTimeMillis());db.insertOrThrow("recipe_history",null,audit);
            return null;
        });
    }
    private static CatalogEntry demoService(SQLiteDatabase db){
        try(Cursor c=db.query("catalog",null,"kind='SERVICE' AND archived=0 AND name='Training document print'",null,null,null,"id")){
            if(!c.moveToFirst())throw new IllegalStateException("Training service unavailable");
            CatalogEntry service=entry(c);
            if(c.moveToNext())throw new IllegalStateException("Training service ambiguous");
            return service;
        }
    }
    /** Bounded, deterministic catalog browsing; no unrestricted catalog reads from training UI. */
    static final class CatalogPage {
        final List<CatalogEntry> entries;
        final boolean more;
        CatalogPage(List<CatalogEntry> entries,boolean more){
            this.entries=java.util.Collections.unmodifiableList(new ArrayList<>(entries));this.more=more;
        }
    }
    private static CatalogPage catalogPage(SQLiteDatabase db,CatalogEntry.Kind kind,boolean archived,int offset){
        TrainingForms.validatePageOffset(offset);
        if(kind==null)throw new IllegalArgumentException("Select a catalog kind");
        List<CatalogEntry> entries=new ArrayList<>();
        try(Cursor c=db.rawQuery("SELECT * FROM catalog WHERE kind=? AND archived=? ORDER BY name COLLATE NOCASE,id LIMIT ? OFFSET ?",
            new String[]{kind.name(),archived?"1":"0",Integer.toString(TrainingForms.PAGE_SIZE+1),Integer.toString(offset)})){
            while(c.moveToNext())entries.add(entry(c));
        }
        boolean more=entries.size()>TrainingForms.PAGE_SIZE;
        if(more)entries.remove(entries.size()-1);
        return new CatalogPage(entries,more);
    }
    CatalogPage authorizedOrdinaryOwnerCatalog(String token,CatalogEntry.Kind kind,boolean archived,int offset){
        return ordinaryOwnerTransaction(db->{requireOrdinaryOwner(db,token);return catalogPage(db,kind,archived,offset);});
    }
    CatalogPage authorizedFixtureOwnerCatalog(String token,CatalogEntry.Kind kind,boolean archived,int offset){
        return fixtureTransaction(db->{requireFixtureOwner(db,token);return catalogPage(db,kind,archived,offset);});
    }
    CatalogPage authorizedFixtureCheckoutServices(String token,int offset){
        return fixtureTransaction(db->{
            CashierJournal.requireSession(db,token,System.currentTimeMillis());
            return catalogPage(db,CatalogEntry.Kind.SERVICE,false,offset);
        });
    }
    static final class CatalogAdminView {
        final CatalogEntry item;
        final PricingProfile profile;
        final long recipeRevision;
        final List<RecipeBinding> bindings;
        final List<CatalogEntry> materials;
        final StockMath.Balance stock;
        final ProductionPolicy.Setting production;
        CatalogAdminView(CatalogEntry item,PricingProfile profile,long revision,List<RecipeBinding> bindings,List<CatalogEntry> materials,StockMath.Balance stock,ProductionPolicy.Setting production){
            this.item=item;this.profile=profile;recipeRevision=revision;
            this.bindings=java.util.Collections.unmodifiableList(new ArrayList<>(bindings));
            this.materials=java.util.Collections.unmodifiableList(new ArrayList<>(materials));this.stock=stock;this.production=production;
        }
        long usage(String materialId){
            for(RecipeBinding b:bindings)if(b.materialId.equals(materialId))return b.quantityMilli;
            return 0;
        }
    }
    CatalogAdminView authorizedFixtureCatalogDetail(String token,String id){
        return fixtureTransaction(db->{
            requireFixtureOwner(db,token);CatalogEntry item=read(db,id);
            if(item.kind==CatalogEntry.Kind.MATERIAL)return new CatalogAdminView(item,null,0,java.util.Collections.emptyList(),java.util.Collections.emptyList(),stockBalance(db,id),null);
            List<RecipeBinding> bindings=readRecipeBindings(db,id);
            List<CatalogEntry> materials=new ArrayList<>();
            for(RecipeBinding b:bindings)materials.add(read(db,b.materialId));
            return new CatalogAdminView(item,readPricing(db,id),recipeRevision(db,id),bindings,materials,null,ProductionPolicy.read(db,id));
        });
    }
    ProductionPolicy.Setting setAuthorizedFixtureProductionPolicy(String token,String service,long catalogRevision,long prior,boolean enabled){
        return fixtureTransaction(db->ProductionPolicy.set(db,requireFixtureOwner(db,token),service,catalogRevision,prior,enabled,System.currentTimeMillis()));
    }
    static final class CheckoutSelection {
        final CatalogEntry service;final PricingProfile profile;final long recipeRevision;final boolean hasMaterials;
        CheckoutSelection(CatalogEntry service,PricingProfile profile,long revision,boolean hasMaterials){
            this.service=service;this.profile=profile;recipeRevision=revision;this.hasMaterials=hasMaterials;
        }
    }
    CheckoutSelection authorizedFixtureCheckoutSelection(String token,String id,long expectedRevision){
        return fixtureTransaction(db->{
            CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CatalogEntry service=read(db,id);
            if(service.kind!=CatalogEntry.Kind.SERVICE||service.archived||service.revision!=expectedRevision)
                throw new IllegalStateException("Service changed; reload and select again");
            return new CheckoutSelection(service,readPricing(db,id),recipeRevision(db,id),!readRecipeBindings(db,id).isEmpty());
        });
    }
    private static SavedQuotation readQuotationReview(SQLiteDatabase db,String id,CheckoutSelection selected,CheckoutPlan.Inputs inputs){
        if(selected==null)throw new IllegalArgumentException("Select an active service");
        CatalogEntry service=read(db,selected.service.id);PricingProfile profile=readPricing(db,service.id);long recipe=recipeRevision(db,service.id);
        if(service.revision!=selected.service.revision||profile.revision!=selected.profile.revision||recipe!=selected.recipeRevision)
            throw new IllegalStateException("Service changed; review quotation again");
        return SavedQuotation.review(id,service,profile,recipe,inputs,readCheckoutMaterials(db,service.id));
    }
    SavedQuotation prepareAuthorizedFixtureQuotation(String token,String id,CheckoutSelection selected,CheckoutPlan.Inputs inputs){return prepareAuthorizedScopedQuotation(true,token, id, selected, inputs);}
    SavedQuotation prepareAuthorizedOrdinaryQuotation(String token,String id,CheckoutSelection selected,CheckoutPlan.Inputs inputs){return prepareAuthorizedScopedQuotation(false,token, id, selected, inputs);}
    private SavedQuotation prepareAuthorizedScopedQuotation(boolean fixture,String token,String id,CheckoutSelection selected,CheckoutPlan.Inputs inputs){
        return creditScope(fixture,db->{CashierJournal.requireSession(db,token,System.currentTimeMillis());return readQuotationReview(db,id,selected,inputs);});
    }
    QuotationJournal.Record saveAuthorizedFixtureQuotation(String token,CheckoutSelection selected,SavedQuotation reviewed,CustomerLinkJournal.Selection customer){return saveAuthorizedScopedQuotation(true,token, selected, reviewed, customer);}
    QuotationJournal.Record saveAuthorizedOrdinaryQuotation(String token,CheckoutSelection selected,SavedQuotation reviewed,CustomerLinkJournal.Selection customer){return saveAuthorizedScopedQuotation(false,token, selected, reviewed, customer);}
    private QuotationJournal.Record saveAuthorizedScopedQuotation(boolean fixture,String token,CheckoutSelection selected,SavedQuotation reviewed,CustomerLinkJournal.Selection customer){
        return creditScope(fixture,db->{
            long now=System.currentTimeMillis();CashierJournal.Principal actor=CashierJournal.requireSession(db,token,now);
            if(reviewed==null)throw new IllegalArgumentException("Review quotation first");
            QuotationJournal.Record existing=QuotationJournal.read(db,reviewed.id);
            if(existing!=null){existing.verifyReplay(actor,reviewed,customer);return existing;}
            SavedQuotation current=readQuotationReview(db,reviewed.id,selected,reviewed.inputs);
            if(!reviewed.commercialSnapshot().equals(current.commercialSnapshot()))throw new IllegalStateException("Quotation changed; review again");
            return QuotationJournal.save(db,actor,current,customer,now);
        });
    }
    private static QuotationJournal.Record requireQuotation(SQLiteDatabase db,CashierJournal.Principal actor,String quoteId){
        StockMath.validateRequestId(quoteId);QuotationJournal.Record q=QuotationJournal.read(db,quoteId);
        if(q==null||(!actor.id.equals(q.actor)&&actor.role!=CashierSecurity.Role.OWNER))throw new IllegalStateException("Quotation unavailable");
        return q;
    }
    private static SavedQuotation currentQuotationForConversion(SQLiteDatabase db,QuotationJournal.Record q){
        if(q.cancelled||q.cashCheckout!=null||q.creditCheckout!=null||!q.convertible)throw new IllegalStateException("Quotation cannot be converted");
        SavedQuotation.Historical h=q.historical();
        CatalogEntry service=read(db,h.serviceId);PricingProfile profile=readPricing(db,h.serviceId);long recipe=recipeRevision(db,h.serviceId);
        SavedQuotation current=SavedQuotation.review(q.id,service,profile,recipe,h.inputs,readCheckoutMaterials(db,h.serviceId));
        if(!q.snapshot.equals(current.commercialSnapshot()))throw new IllegalStateException("Quotation terms changed; save a new quotation");
        if(q.customer!=null){
            CustomerJournal.Customer c=CustomerJournal.current(db,q.customer);
            if(c==null||!c.active||c.revision!=q.customerRevision)throw new IllegalStateException("Quotation customer changed; save a new quotation");
        }
        return current;
    }
    CheckoutPlan.Proposal prepareAuthorizedFixtureQuotationCash(String token,String shiftId,String quoteId,String checkoutId,long received){return prepareAuthorizedScopedQuotationCash(true,token, shiftId, quoteId, checkoutId, received);}
    CheckoutPlan.Proposal prepareAuthorizedOrdinaryQuotationCash(String token,String shiftId,String quoteId,String checkoutId,long received){return prepareAuthorizedScopedQuotationCash(false,token, shiftId, quoteId, checkoutId, received);}
    private CheckoutPlan.Proposal prepareAuthorizedScopedQuotationCash(boolean fixture,String token,String shiftId,String quoteId,String checkoutId,long received){
        return creditScope(fixture,db->{
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CashierJournal.requireShift(db,actor,shiftId,true);DrawerJournal.requireNoPending(db,shiftId);
            QuotationJournal.Record q=requireQuotation(db,actor,quoteId);SavedQuotation current=currentQuotationForConversion(db,q);
            CheckoutPlan.Proposal sale=readCheckoutPlan(db,checkoutId,current.serviceId,current.serviceRevision,current.pricingRevision,current.recipeRevision,q.historical().withTender(received));
            current.requireSameCommercialTerms(sale);return sale;
        });
    }
    /** A quotation conversion has no externally visible pending phase: all sale, stock, drawer
     * and unique conversion-link writes share the existing writer transaction. */
    CheckoutJournal.Record convertAuthorizedFixtureQuotationCash(String token,String shiftId,String quoteId,CheckoutPlan.Proposal reviewed){return convertAuthorizedScopedQuotationCash(true,token, shiftId, quoteId, reviewed);}
    CheckoutJournal.Record convertAuthorizedOrdinaryQuotationCash(String token,String shiftId,String quoteId,CheckoutPlan.Proposal reviewed){return convertAuthorizedScopedQuotationCash(false,token, shiftId, quoteId, reviewed);}
    private CheckoutJournal.Record convertAuthorizedScopedQuotationCash(boolean fixture,String token,String shiftId,String quoteId,CheckoutPlan.Proposal reviewed){
        return creditScope(fixture,db->{
            long now=System.currentTimeMillis();CashierJournal.Principal actor=CashierJournal.requireSession(db,token,now);
            if(reviewed==null)throw new IllegalArgumentException("Review quotation conversion first");
            QuotationJournal.Record q=requireQuotation(db,actor,quoteId);
            if(q.cashCheckout!=null){
                if(!q.cashCheckout.equals(reviewed.requestId))throw new IllegalStateException("Quotation already converted");
                CheckoutJournal.Record prior=CheckoutJournal.read(db,q.cashCheckout);
                if(prior==null||!"APPLIED".equals(prior.state))throw new IllegalStateException("Quotation receipt unavailable");
                CashierJournal.Shift link=CashierJournal.requireCheckoutLink(db,actor,prior.id,false);
                if(!link.id.equals(shiftId))throw new IllegalStateException("Quotation checkout assigned to another shift");
                prior.verifyFingerprint(reviewed.fingerprint());return prior;
            }
            SavedQuotation current=currentQuotationForConversion(db,q);current.requireSameCommercialTerms(reviewed);
            if(CheckoutJournal.read(db,reviewed.requestId)!=null||CreditCheckoutJournal.read(db,reviewed.requestId)!=null)
                throw new IllegalStateException("Checkout identity already used");
            CashierJournal.Shift shift=CashierJournal.requireShift(db,actor,shiftId,true);DrawerJournal.requireNoPending(db,shift.id);
            ShiftMath.addPayment(CashierJournal.expected(db,shift),reviewed.totalCentavos);
            CheckoutJournal.Record staged=stageCheckout(db,reviewed);
            CashierJournal.link(db,staged.id,shift);
            CustomerLinkJournal.link(db,actor,staged.id,q.customer==null?null:new CustomerLinkJournal.Selection(q.customer,q.customerName,q.customerRevision));
            CheckoutJournal.Record applied=applyCheckout(db,staged.id,reviewed.fingerprint());
            QuotationJournal.linkCash(db,actor,q.id,applied.id,now);
            if(!QuoteProductionJournal.onConversion(db,actor,q.id,applied.id,System.currentTimeMillis()))
                ProductionPolicy.onNewSale(db,actor,applied.serviceId,applied.id,System.currentTimeMillis());return applied;
        });
    }
    CreditCheckoutPlan prepareAuthorizedFixtureQuotationCredit(String token,String shift,String quoteId,String checkoutId,long paid){return prepareAuthorizedScopedQuotationCredit(true,token, shift, quoteId, checkoutId, paid);}
    CreditCheckoutPlan prepareAuthorizedOrdinaryQuotationCredit(String token,String shift,String quoteId,String checkoutId,long paid){return prepareAuthorizedScopedQuotationCredit(false,token, shift, quoteId, checkoutId, paid);}
    private CreditCheckoutPlan prepareAuthorizedScopedQuotationCredit(boolean fixture,String token,String shift,String quoteId,String checkoutId,long paid){
        return creditScope(fixture,db->{
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CashierJournal.requireShift(db,actor,shift,true);DrawerJournal.requireNoPending(db,shift);
            QuotationJournal.Record q=requireQuotation(db,actor,quoteId);SavedQuotation current=currentQuotationForConversion(db,q);
            if(q.customer==null)throw new IllegalStateException("Credit conversion requires a named quotation customer");
            return readCreditPlan(db,checkoutId,q.customer,q.customerRevision,current.serviceId,current.serviceRevision,current.pricingRevision,current.recipeRevision,q.historical().withTender(paid)).bind(actor.id,actor.revision,shift);
        });
    }
    CreditCheckoutJournal.Record convertAuthorizedFixtureQuotationCredit(String token,String shift,String quoteId,CreditCheckoutPlan reviewed){return convertAuthorizedScopedQuotationCredit(true,token, shift, quoteId, reviewed);}
    CreditCheckoutJournal.Record convertAuthorizedOrdinaryQuotationCredit(String token,String shift,String quoteId,CreditCheckoutPlan reviewed){return convertAuthorizedScopedQuotationCredit(false,token, shift, quoteId, reviewed);}
    private CreditCheckoutJournal.Record convertAuthorizedScopedQuotationCredit(boolean fixture,String token,String shift,String quoteId,CreditCheckoutPlan reviewed){
        return creditScope(fixture,db->{
            long now=System.currentTimeMillis();CashierJournal.Principal actor=CashierJournal.requireSession(db,token,now);
            if(reviewed==null)throw new IllegalArgumentException("Review credit quotation conversion first");
            reviewed.requireAuthorization(actor.id,shift);
            QuotationJournal.Record q=requireQuotation(db,actor,quoteId);
            if(q.creditCheckout!=null){
                if(!q.creditCheckout.equals(reviewed.id))throw new IllegalStateException("Quotation already converted");
                CreditCheckoutJournal.Record prior=requireCreditRecord(db,actor,reviewed.id);
                if(!"APPLIED".equals(prior.state)||!prior.shiftId.equals(shift))throw new IllegalStateException("Quotation credit receipt unavailable");
                prior.requireIdentity(reviewed.fingerprint);return prior;
            }
            reviewed.requireFreshAuthorization(actor.id,actor.revision,shift);
            SavedQuotation quote=currentQuotationForConversion(db,q);
            if(q.customer==null||!q.customer.equals(reviewed.customerId)||q.customerRevision!=reviewed.customerRevision)
                throw new IllegalStateException("Quotation customer changed");
            if(CheckoutJournal.read(db,reviewed.id)!=null||CreditCheckoutJournal.read(db,reviewed.id)!=null)
                throw new IllegalStateException("Checkout identity already used");
            CashierJournal.requireShift(db,actor,shift,true);DrawerJournal.requireNoPending(db,shift);
            CreditCheckoutPlan current=readCreditPlan(db,reviewed.id,q.customer,q.customerRevision,quote.serviceId,quote.serviceRevision,quote.pricingRevision,quote.recipeRevision,q.historical().withTender(reviewed.paid));
            reviewed.requireSameReview(current);
            CreditCheckoutJournal.stage(db,actor,shift,current,now);
            CreditCheckoutJournal.Record applied=CreditCheckoutJournal.resolve(db,actor,current.id,true,null,System.currentTimeMillis());
            QuotationJournal.linkCredit(db,actor,q.id,applied.id,now);
            if(!QuoteProductionJournal.onConversion(db,actor,q.id,applied.id,System.currentTimeMillis()))
                ProductionPolicy.onNewSale(db,actor,applied.serviceId,applied.id,System.currentTimeMillis());return applied;
        });
    }
    QuoteProductionJournal.Job ordinaryQuoteJob(String token, String quoteId) {
        return ordinaryOwnerTransaction(db -> QuoteProductionJournal.read(db,
                CashierJournal.requireSession(db, token, System.currentTimeMillis()), quoteId));
    }

    QuoteProductionJournal.Job appendOrdinaryQuoteJob(String token, String quoteId, String eventId,
            long priorRevision, ProductionWorkflow.Status target, String note) {
        return ordinaryOwnerTransaction(db -> {
            long now = System.currentTimeMillis();
            return QuoteProductionJournal.append(db, CashierJournal.requireSession(db, token, now),
                    quoteId, eventId, priorRevision, target, note, now);
        });
    }

    QuoteProductionJournal.Job authorizedFixtureQuoteJob(String token,String quote){
        return fixtureTransaction(db->QuoteProductionJournal.read(db,CashierJournal.requireSession(db,token,System.currentTimeMillis()),quote));
    }
    List<QuoteProductionJournal.Job> authorizedFixtureQuoteJobs(String token,int offset){
        return fixtureTransaction(db->QuoteProductionJournal.page(db,CashierJournal.requireSession(db,token,System.currentTimeMillis()),offset));
    }
    List<ProductionJournal.Event> authorizedFixtureQuoteJobHistory(String token,String quote,int offset){
        return fixtureTransaction(db->QuoteProductionJournal.history(db,CashierJournal.requireSession(db,token,System.currentTimeMillis()),quote,offset));
    }
    QuoteProductionJournal.Job appendAuthorizedFixtureQuoteJob(String token,String quote,String event,long prior,ProductionWorkflow.Status status,String note){
        return fixtureTransaction(db->{long now=System.currentTimeMillis();return QuoteProductionJournal.append(db,CashierJournal.requireSession(db,token,now),quote,event,prior,status,note,now);});
    }
    ProductionJournal.Job appendAuthorizedFixtureJob(String token,String receipt,String event,long prior,ProductionWorkflow.Status target,String note){return appendAuthorizedScopedJob(true,token,receipt,event,prior,target,note);}
    ProductionJournal.Job appendAuthorizedOrdinaryJob(String token,String receipt,String event,long prior,ProductionWorkflow.Status target,String note){return appendAuthorizedScopedJob(false,token,receipt,event,prior,target,note);}
    private ProductionJournal.Job appendAuthorizedScopedJob(boolean fixture,String token,String receipt,String event,long prior,ProductionWorkflow.Status target,String note){
        return creditScope(fixture,db->{long now=System.currentTimeMillis();return ProductionJournal.append(db,CashierJournal.requireSession(db,token,now),receipt,event,prior,target,note,now);});
    }
    List<ProductionJournal.Job> authorizedFixtureJobs(String token,int offset){return authorizedScopedJobs(true,token,offset);}
    List<ProductionJournal.Job> authorizedOrdinaryJobs(String token,int offset){return authorizedScopedJobs(false,token,offset);}
    private List<ProductionJournal.Job> authorizedScopedJobs(boolean fixture,String token,int offset){
        return creditScope(fixture,db->ProductionJournal.page(db,CashierJournal.requireSession(db,token,System.currentTimeMillis()),offset));
    }
    ProductionJournal.Job findAuthorizedFixtureJob(String token,String receipt){return findAuthorizedScopedJob(true,token,receipt);}
    ProductionJournal.Job findAuthorizedOrdinaryJob(String token,String receipt){return findAuthorizedScopedJob(false,token,receipt);}
    private ProductionJournal.Job findAuthorizedScopedJob(boolean fixture,String token,String receipt){
        return creditScope(fixture,db->{StockMath.validateRequestId(receipt);return ProductionJournal.read(db,CashierJournal.requireSession(db,token,System.currentTimeMillis()),receipt);});
    }
    List<ProductionJournal.Event> authorizedFixtureJobHistory(String token,String receipt,int offset){return authorizedScopedJobHistory(true,token,receipt,offset);}
    List<ProductionJournal.Event> authorizedOrdinaryJobHistory(String token,String receipt,int offset){return authorizedScopedJobHistory(false,token,receipt,offset);}
    private List<ProductionJournal.Event> authorizedScopedJobHistory(boolean fixture,String token,String receipt,int offset){
        return creditScope(fixture,db->ProductionJournal.history(db,CashierJournal.requireSession(db,token,System.currentTimeMillis()),receipt,offset));
    }
    ProductionJournal.Job authorizedFixtureJob(String token,String receipt){return authorizedScopedJob(true,token,receipt);}
    ProductionJournal.Job authorizedOrdinaryJob(String token,String receipt){return authorizedScopedJob(false,token,receipt);}
    private ProductionJournal.Job authorizedScopedJob(boolean fixture,String token,String receipt){
        return creditScope(fixture,db->{StockMath.validateRequestId(receipt);ProductionJournal.Job job=ProductionJournal.read(db,CashierJournal.requireSession(db,token,System.currentTimeMillis()),receipt);
            if(job==null)throw new IllegalStateException("Job unavailable");return job;});
    }
    QuotationJournal.Page authorizedFixtureQuotationHistory(String token,int offset){return authorizedScopedQuotationHistory(true,token, offset);}
    QuotationJournal.Page authorizedOrdinaryQuotationHistory(String token,int offset){return authorizedScopedQuotationHistory(false,token, offset);}
    private QuotationJournal.Page authorizedScopedQuotationHistory(boolean fixture,String token,int offset){
        return creditScope(fixture,db->QuotationJournal.page(db,CashierJournal.requireSession(db,token,System.currentTimeMillis()),offset));
    }
    List<CustomerLinkJournal.Selection> authorizedFixtureQuotationCustomers(String token,String search,int offset,int limit){return authorizedScopedQuotationCustomers(true,token, search, offset, limit);}
    List<CustomerLinkJournal.Selection> authorizedOrdinaryQuotationCustomers(String token,String search,int offset,int limit){return authorizedScopedQuotationCustomers(false,token, search, offset, limit);}
    private List<CustomerLinkJournal.Selection> authorizedScopedQuotationCustomers(boolean fixture,String token,String search,int offset,int limit){
        return creditScope(fixture,db->{CashierJournal.requireSession(db,token,System.currentTimeMillis());
            return CustomerLinkJournal.list(db,search,offset,limit);});
    }
    QuotationJournal.Record authorizedFixtureQuotation(String token,String id){return authorizedScopedQuotation(true,token, id);}
    QuotationJournal.Record authorizedOrdinaryQuotation(String token,String id){return authorizedScopedQuotation(false,token, id);}
    private QuotationJournal.Record authorizedScopedQuotation(boolean fixture,String token,String id){
        return creditScope(fixture,db->{CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            StockMath.validateRequestId(id);QuotationJournal.Record record=QuotationJournal.read(db,id);
            if(record==null||(!actor.id.equals(record.actor)&&actor.role!=CashierSecurity.Role.OWNER))throw new IllegalStateException("Quotation unavailable");
            return record;});
    }
    QuotationJournal.Record cancelAuthorizedFixtureQuotation(String token,String id,String reason){return cancelAuthorizedScopedQuotation(true,token, id, reason);}
    QuotationJournal.Record cancelAuthorizedOrdinaryQuotation(String token,String id,String reason){return cancelAuthorizedScopedQuotation(false,token, id, reason);}
    private QuotationJournal.Record cancelAuthorizedScopedQuotation(boolean fixture,String token,String id,String reason){
        return creditScope(fixture,db->{long now=System.currentTimeMillis();StockMath.validateRequestId(id);
            return QuotationJournal.cancel(db,CashierJournal.requireSession(db,token,now),id,reason,now);});
    }
    CheckoutPlan.Proposal prepareAuthorizedFixtureCheckout(String token,String shiftId,String requestId,CheckoutSelection selected,CheckoutPlan.Inputs inputs){
        return fixtureTransaction(db->{
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CashierJournal.requireShift(db,actor,shiftId,true);
            DrawerJournal.requireNoPending(db,shiftId);
            if(selected==null)throw new IllegalArgumentException("Select an active service");
            return readCheckoutPlan(db,requestId,selected.service.id,selected.service.revision,selected.profile.revision,selected.recipeRevision,inputs);
        });
    }
    private <T> T creditScope(boolean fixture,FixtureAction<T> action){
        return fixture?fixtureTransaction(action):ordinaryOwnerTransaction(action);
    }
    private static CreditCheckoutPlan readCreditPlan(SQLiteDatabase db,String id,String customerId,long customerRevision,String serviceId,long serviceRevision,long pricingRevision,long expectedRecipe,CheckoutPlan.Inputs inputs){
        CustomerJournal.Customer customer=CustomerJournal.current(db,customerId);
        if(customer==null||!customer.active||customer.revision!=customerRevision)throw new IllegalStateException("Customer changed; review again");
        CatalogEntry service=read(db,serviceId);PricingProfile profile=readPricing(db,serviceId);long recipe=recipeRevision(db,serviceId);
        if(service.kind!=CatalogEntry.Kind.SERVICE||service.archived||service.revision!=serviceRevision||profile.revision!=pricingRevision||recipe!=expectedRecipe)
            throw new IllegalStateException("Service changed; review again");
        return CreditCheckoutPlan.prepare(id,customerId,customerRevision,inputs.receivedCentavos==0?ReceivableMath.Mode.UNPAID:ReceivableMath.Mode.PARTIAL_CASH,service,profile,recipe,inputs,readCheckoutMaterials(db,serviceId));
    }
    CreditCheckoutPlan prepareAuthorizedFixtureCreditCheckout(String token,String shift,String id,CheckoutSelection selected,CustomerLinkJournal.Selection customer,CheckoutPlan.Inputs inputs){return prepareAuthorizedScopedCreditCheckout(true,token,shift,id,selected,customer,inputs);}
    CreditCheckoutPlan prepareAuthorizedOrdinaryCreditCheckout(String token,String shift,String id,CheckoutSelection selected,CustomerLinkJournal.Selection customer,CheckoutPlan.Inputs inputs){return prepareAuthorizedScopedCreditCheckout(false,token,shift,id,selected,customer,inputs);}
    private CreditCheckoutPlan prepareAuthorizedScopedCreditCheckout(boolean fixture,String token,String shift,String id,CheckoutSelection selected,CustomerLinkJournal.Selection customer,CheckoutPlan.Inputs inputs){
        return creditScope(fixture,db->{
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CashierJournal.requireShift(db,actor,shift,true);DrawerJournal.requireNoPending(db,shift);
            if(selected==null||customer==null||inputs==null)throw new IllegalArgumentException("Select service and customer");
            return readCreditPlan(db,id,customer.id,customer.revision,selected.service.id,selected.service.revision,selected.profile.revision,selected.recipeRevision,inputs).bind(actor.id,actor.revision,shift);
        });
    }
    private static CreditCheckoutJournal.Record requireCreditRecord(SQLiteDatabase db,CashierJournal.Principal actor,String id){
        CreditCheckoutJournal.Record r=CreditCheckoutJournal.read(db,id);
        if(r==null||!actor.id.equals(r.operatorId))throw new IllegalStateException("Credit checkout unavailable");
        CashierJournal.requireShift(db,actor,r.shiftId,"PENDING".equals(r.state));return r;
    }
    CreditCheckoutJournal.Record stageAuthorizedFixtureCreditCheckout(String token,String shift,CreditCheckoutPlan reviewed){return stageAuthorizedScopedCreditCheckout(true,token,shift,reviewed);}
    CreditCheckoutJournal.Record stageAuthorizedOrdinaryCreditCheckout(String token,String shift,CreditCheckoutPlan reviewed){return stageAuthorizedScopedCreditCheckout(false,token,shift,reviewed);}
    private CreditCheckoutJournal.Record stageAuthorizedScopedCreditCheckout(boolean fixture,String token,String shift,CreditCheckoutPlan reviewed){
        return creditScope(fixture,db->{
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            if(reviewed==null)throw new IllegalArgumentException("Review credit checkout first");
            reviewed.requireAuthorization(actor.id,shift);
            CreditCheckoutJournal.Record existing=CreditCheckoutJournal.read(db,reviewed.id);
            if(existing!=null){
                existing=requireCreditRecord(db,actor,reviewed.id);
                if(!existing.shiftId.equals(shift))throw new IllegalStateException("Credit shift changed");
                existing.requireIdentity(reviewed.fingerprint);return existing;
            }
            reviewed.requireFreshAuthorization(actor.id,actor.revision,shift);
            CashierJournal.requireShift(db,actor,shift,true);DrawerJournal.requireNoPending(db,shift);
            CreditCheckoutPlan current=readCreditPlan(db,reviewed.id,reviewed.customerId,reviewed.customerRevision,reviewed.serviceId,reviewed.serviceRevision,reviewed.pricingRevision,reviewed.recipeRevision,reviewed.actualInputs);
            reviewed.requireSameReview(current);CreditCheckoutJournal.stage(db,actor,shift,current,System.currentTimeMillis());
            return requireCreditRecord(db,actor,current.id);
        });
    }
    CreditCheckoutJournal.Record authorizedFixtureCreditCheckout(String token,String id){return authorizedScopedCreditCheckout(true,token,id);}
    CreditCheckoutJournal.Record authorizedOrdinaryCreditCheckout(String token,String id){return authorizedScopedCreditCheckout(false,token,id);}
    private CreditCheckoutJournal.Record authorizedScopedCreditCheckout(boolean fixture,String token,String id){
        return creditScope(fixture,db->requireCreditRecord(db,CashierJournal.requireSession(db,token,System.currentTimeMillis()),id));
    }
    List<CreditCheckoutJournal.Record> recentAuthorizedFixtureCreditReceipts(String token,int limit){
        return fixtureTransaction(db->{
            if(limit<1||limit>50)throw new IllegalArgumentException("Invalid receipt limit");
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            List<CreditCheckoutJournal.Record> records=new ArrayList<>();
            try(Cursor c=db.rawQuery("SELECT id FROM credit_checkout_requests WHERE operator_id=? AND state='APPLIED' ORDER BY resolved_ms DESC,id LIMIT ?",new String[]{actor.id,Integer.toString(limit)})){
                while(c.moveToNext())records.add(requireCreditRecord(db,actor,c.getString(0)));
            }
            return records;
        });
    }
    CreditCheckoutJournal.Record pendingAuthorizedFixtureCreditCheckout(String token,String shift){return pendingAuthorizedScopedCreditCheckout(true,token,shift);}
    CreditCheckoutJournal.Record pendingAuthorizedOrdinaryCreditCheckout(String token,String shift){return pendingAuthorizedScopedCreditCheckout(false,token,shift);}
    private CreditCheckoutJournal.Record pendingAuthorizedScopedCreditCheckout(boolean fixture,String token,String shift){
        return creditScope(fixture,db->{
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CashierJournal.requireShift(db,actor,shift,false);
            try(Cursor c=db.rawQuery("SELECT id FROM credit_checkout_requests WHERE shift_id=? AND state='PENDING'",new String[]{shift})){
                return c.moveToFirst()?requireCreditRecord(db,actor,c.getString(0)):null;
            }
        });
    }
    CreditCheckoutJournal.Record applyAuthorizedFixtureCreditCheckout(String token,String id,String fingerprint){return applyAuthorizedScopedCreditCheckout(true,token,id,fingerprint);}
    CreditCheckoutJournal.Record applyAuthorizedOrdinaryCreditCheckout(String token,String id,String fingerprint){return applyAuthorizedScopedCreditCheckout(false,token,id,fingerprint);}
    private CreditCheckoutJournal.Record applyAuthorizedScopedCreditCheckout(boolean fixture,String token,String id,String fingerprint){
        return creditScope(fixture,db->{
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CreditCheckoutJournal.Record r=requireCreditRecord(db,actor,id);r.requireIdentity(fingerprint);
            if("APPLIED".equals(r.state))return r;
            if(!"PENDING".equals(r.state))throw new IllegalStateException("Credit checkout cancelled");
            CreditCheckoutPlan current=readCreditPlan(db,r.id,r.customerId,r.customerRevision,r.serviceId,r.serviceRevision,r.pricingRevision,r.recipeRevision,r.inputs);
            r.requireIdentity(current.fingerprint);
            CreditCheckoutJournal.Record applied=CreditCheckoutJournal.resolve(db,actor,id,true,null,System.currentTimeMillis());
            ProductionPolicy.onNewSale(db,actor,applied.serviceId,applied.id,System.currentTimeMillis());return applied;
        });
    }
    CreditCheckoutJournal.Record cancelAuthorizedFixtureCreditCheckout(String token,String id,String fingerprint,String reason){return cancelAuthorizedScopedCreditCheckout(true,token,id,fingerprint,reason);}
    CreditCheckoutJournal.Record cancelAuthorizedOrdinaryCreditCheckout(String token,String id,String fingerprint,String reason){return cancelAuthorizedScopedCreditCheckout(false,token,id,fingerprint,reason);}
    private CreditCheckoutJournal.Record cancelAuthorizedScopedCreditCheckout(boolean fixture,String token,String id,String fingerprint,String reason){
        final String clean=CustomerJournal.text(reason,160,true);
        return creditScope(fixture,db->{
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CreditCheckoutJournal.Record r=requireCreditRecord(db,actor,id);r.requireIdentity(fingerprint);
            if("CANCELLED".equals(r.state)&&clean.equals(r.cancelReason))return r;
            if(!"PENDING".equals(r.state))throw new IllegalStateException("Credit checkout already resolved");
            return CreditCheckoutJournal.resolve(db,actor,id,false,clean,System.currentTimeMillis());
        });
    }
    private static ReceivableJournal.Review readCollectionReview(SQLiteDatabase db,CashierJournal.Principal actor,String shift,String id,String customer,long revision,long amount){
        CashierJournal.requireShift(db,actor,shift,true);DrawerJournal.requireNoPending(db,shift);
        CustomerJournal.Customer current=CustomerJournal.current(db,customer);
        if(current==null||current.revision!=revision)throw new IllegalStateException("Customer changed; review again");
        return new ReceivableJournal.Review(id,customer,revision,shift,actor.id,ReceivableMath.collect(customer,amount,DrawerJournal.expected(db,shift),ReceivableJournal.debts(db,customer)));
    }
    List<ReceivableJournal.Debtor> authorizedFixtureDebtors(String token,String shift,String search,int offset,int limit){return authorizedScopedDebtors(true,token,shift,search,offset,limit);}
    List<ReceivableJournal.Debtor> authorizedOrdinaryDebtors(String token,String shift,String search,int offset,int limit){return authorizedScopedDebtors(false,token,shift,search,offset,limit);}
    private List<ReceivableJournal.Debtor> authorizedScopedDebtors(boolean fixture,String token,String shift,String search,int offset,int limit){
        return creditScope(fixture,db->{
            CashierJournal.requireShift(db,CashierJournal.requireSession(db,token,System.currentTimeMillis()),shift,true);
            return ReceivableJournal.debtors(db,search,offset,limit);
        });
    }
    List<ReceivableJournal.Record> authorizedFixtureCollectionHistory(String token,int offset,int limit){
        return fixtureTransaction(db->{
            if(offset<0||limit<1||limit>51)throw new IllegalArgumentException("Invalid collection history page");
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            List<ReceivableJournal.Record> rows=new ArrayList<>();
            try(Cursor c=db.rawQuery(ReceivableJournal.HISTORY_PAGE,new String[]{actor.id,Integer.toString(limit),Integer.toString(offset)})){
                while(c.moveToNext())rows.add(requireCollectionRecord(db,actor,c.getString(0)));
            }
            return rows;
        });
    }
    ReceivableJournal.Review prepareAuthorizedFixtureCollection(String token,String shift,String id,String customer,long revision,long amount){return prepareAuthorizedScopedCollection(true,token,shift,id,customer,revision,amount);}
    ReceivableJournal.Review prepareAuthorizedOrdinaryCollection(String token,String shift,String id,String customer,long revision,long amount){return prepareAuthorizedScopedCollection(false,token,shift,id,customer,revision,amount);}
    private ReceivableJournal.Review prepareAuthorizedScopedCollection(boolean fixture,String token,String shift,String id,String customer,long revision,long amount){
        return creditScope(fixture,db->readCollectionReview(db,CashierJournal.requireSession(db,token,System.currentTimeMillis()),shift,id,customer,revision,amount));
    }
    java.math.BigInteger authorizedFixtureOutstanding(String token,String shift,String customer){return authorizedScopedOutstanding(true,token,shift,customer);}
    java.math.BigInteger authorizedOrdinaryOutstanding(String token,String shift,String customer){return authorizedScopedOutstanding(false,token,shift,customer);}
    private java.math.BigInteger authorizedScopedOutstanding(boolean fixture,String token,String shift,String customer){
        return creditScope(fixture,db->{
            CashierJournal.requireShift(db,CashierJournal.requireSession(db,token,System.currentTimeMillis()),shift,true);
            if(CustomerJournal.current(db,customer)==null)throw new IllegalStateException("Customer unavailable");
            return ReceivableJournal.outstanding(db,customer);
        });
    }
    private static ReceivableJournal.Record requireCollectionRecord(SQLiteDatabase db,CashierJournal.Principal actor,String id){
        ReceivableJournal.Record r=ReceivableJournal.read(db,id);
        if(r==null||!actor.id.equals(r.operator))throw new IllegalStateException("Collection unavailable");
        CashierJournal.requireShift(db,actor,r.shift,"PENDING".equals(r.state));return r;
    }
    ReceivableJournal.Record stageAuthorizedFixtureCollection(String token,ReceivableJournal.Review reviewed){return stageAuthorizedScopedCollection(true,token,reviewed);}
    ReceivableJournal.Record stageAuthorizedOrdinaryCollection(String token,ReceivableJournal.Review reviewed){return stageAuthorizedScopedCollection(false,token,reviewed);}
    private ReceivableJournal.Record stageAuthorizedScopedCollection(boolean fixture,String token,ReceivableJournal.Review reviewed){
        return creditScope(fixture,db->{
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            if(reviewed==null||!actor.id.equals(reviewed.operator))throw new IllegalStateException("Collection review unavailable");
            ReceivableJournal.Record prior=ReceivableJournal.read(db,reviewed.id);
            if(prior!=null){prior=requireCollectionRecord(db,actor,reviewed.id);prior.requireIdentity(reviewed.fingerprint);return prior;}
            ReceivableJournal.Review current=readCollectionReview(db,actor,reviewed.shift,reviewed.id,reviewed.customer,reviewed.customerRevision,reviewed.collection.amount);
            reviewed.collection.requireSameReview(current.collection);
            if(!reviewed.fingerprint.equals(current.fingerprint))throw new IllegalStateException("Collection identity changed");
            ReceivableJournal.stage(db,actor,current,System.currentTimeMillis());
            return requireCollectionRecord(db,actor,current.id);
        });
    }
    ReceivableJournal.Record authorizedFixtureCollection(String token,String id){return authorizedScopedCollection(true,token,id);}
    ReceivableJournal.Record authorizedOrdinaryCollection(String token,String id){return authorizedScopedCollection(false,token,id);}
    private ReceivableJournal.Record authorizedScopedCollection(boolean fixture,String token,String id){
        return creditScope(fixture,db->requireCollectionRecord(db,CashierJournal.requireSession(db,token,System.currentTimeMillis()),id));
    }
    ReceivableJournal.Record pendingAuthorizedFixtureCollection(String token,String shift){return pendingAuthorizedScopedCollection(true,token,shift);}
    ReceivableJournal.Record pendingAuthorizedOrdinaryCollection(String token,String shift){return pendingAuthorizedScopedCollection(false,token,shift);}
    private ReceivableJournal.Record pendingAuthorizedScopedCollection(boolean fixture,String token,String shift){
        return creditScope(fixture,db->{
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CashierJournal.requireShift(db,actor,shift,false);
            try(Cursor c=db.rawQuery("SELECT id FROM credit_collection_requests WHERE shift_id=? AND state='PENDING'",new String[]{shift})){
                return c.moveToFirst()?requireCollectionRecord(db,actor,c.getString(0)):null;
            }
        });
    }
    ReceivableJournal.Record applyAuthorizedFixtureCollection(String token,String id,String fingerprint){return applyAuthorizedScopedCollection(true,token,id,fingerprint);}
    ReceivableJournal.Record applyAuthorizedOrdinaryCollection(String token,String id,String fingerprint){return applyAuthorizedScopedCollection(false,token,id,fingerprint);}
    private ReceivableJournal.Record applyAuthorizedScopedCollection(boolean fixture,String token,String id,String fingerprint){
        return creditScope(fixture,db->{
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            ReceivableJournal.Record r=requireCollectionRecord(db,actor,id);r.requireIdentity(fingerprint);
            if("APPLIED".equals(r.state))return r;
            if(!"PENDING".equals(r.state))throw new IllegalStateException("Collection cancelled");
            r.requireCurrent(ReceivableMath.collect(r.customer,r.amount,DrawerJournal.expected(db,r.shift),ReceivableJournal.debts(db,r.customer)));
            return ReceivableJournal.resolve(db,actor,id,true,null,System.currentTimeMillis());
        });
    }
    ReceivableJournal.Record cancelAuthorizedFixtureCollection(String token,String id,String fingerprint,String reason){return cancelAuthorizedScopedCollection(true,token,id,fingerprint,reason);}
    ReceivableJournal.Record cancelAuthorizedOrdinaryCollection(String token,String id,String fingerprint,String reason){return cancelAuthorizedScopedCollection(false,token,id,fingerprint,reason);}
    private ReceivableJournal.Record cancelAuthorizedScopedCollection(boolean fixture,String token,String id,String fingerprint,String reason){
        final String clean=CustomerJournal.text(reason,160,true);
        return creditScope(fixture,db->{
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            ReceivableJournal.Record r=requireCollectionRecord(db,actor,id);r.requireIdentity(fingerprint);
            if("CANCELLED".equals(r.state)&&clean.equals(r.reason))return r;
            if(!"PENDING".equals(r.state))throw new IllegalStateException("Collection already resolved");
            return ReceivableJournal.resolve(db,actor,id,false,clean,System.currentTimeMillis());
        });
    }
    CatalogEntry authorizedDemoService(String token){
        return fixtureTransaction(db->{CashierJournal.requireSession(db,token,System.currentTimeMillis());return demoService(db);});
    }
    CheckoutPlan.Proposal prepareDemoFixtureCheckout(String token,String shiftId,String requestId,int count,long cash){
        return fixtureTransaction(db->{
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CashierJournal.requireShift(db,actor,shiftId,true);
            DrawerJournal.requireNoPending(db,shiftId);
            CatalogEntry service=demoService(db);PricingProfile profile=readPricing(db,service.id);
            if(profile.method!=PricingMath.Method.PER_UNIT||profile.pagesAndCopies||!profile.tiers.isEmpty())
                throw new IllegalStateException("Training service pricing unexpectedly changed");
            long revision=recipeRevision(db,service.id);
            CheckoutPlan.Inputs input=new CheckoutPlan.Inputs(count,1,1,null,null,null,CheckoutPlan.UsageBasis.BILLABLE_UNIT,cash);
            return readCheckoutPlan(db,requestId,service.id,service.revision,profile.revision,revision,input);
        });
    }
    ReceiptDocument authorizedFixtureReceiptDocument(String token,String id,boolean credit){return scopedReceiptDocument(true,token,id,credit);}
    ReceiptDocument authorizedOrdinaryReceiptDocument(String token,String id,boolean credit){return scopedReceiptDocument(false,token,id,credit);}
    private ReceiptDocument scopedReceiptDocument(boolean fixture,String token,String id,boolean credit){
        return creditScope(fixture,db->{
            StockMath.validateRequestId(id);
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            if(credit){
                CreditCheckoutJournal.Record r=requireCreditRecord(db,actor,id);
                if(!"APPLIED".equals(r.state))throw new IllegalStateException("Receipt not recorded");
                return fixture?ReceiptDocument.credit(r.id,r.serviceName,r.customerName,r.total,r.paid):ReceiptDocument.ordinaryCredit(r.id,r.serviceName,r.customerName,r.total,r.paid);
            }
            CashierJournal.requireCheckoutLink(db,actor,id,false);
            CheckoutJournal.Record r=CheckoutJournal.read(db,id);
            if(r==null||!"APPLIED".equals(r.state))throw new IllegalStateException("Receipt not recorded");
            CustomerLinkJournal.Selection customer=CustomerLinkJournal.read(db,id);
            return fixture?ReceiptDocument.cash(r.id,r.serviceName,customer==null?null:customer.name,r.total,r.received,r.change):ReceiptDocument.ordinaryCash(r.id,r.serviceName,customer==null?null:customer.name,r.total,r.received,r.change);
        });
    }
    List<CheckoutJournal.Record> authorizedFixtureReceiptPage(String token,int offset){return scopedReceiptPage(true,token,offset);}
    List<CheckoutJournal.Record> authorizedOrdinaryReceiptPage(String token,int offset){return scopedReceiptPage(false,token,offset);}
    private List<CheckoutJournal.Record> scopedReceiptPage(boolean fixture,String token,int offset){
        return creditScope(fixture,db->{
            TrainingForms.validatePageOffset(offset);
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            List<CheckoutJournal.Record> rows=new ArrayList<>();
            try(Cursor c=db.rawQuery("SELECT r.request_id FROM cashier_shift_checkouts l JOIN checkout_requests r ON l.request_id=r.request_id WHERE l.operator_id=? AND r.state='APPLIED' ORDER BY r.resolved_ms DESC,r.request_id LIMIT 9 OFFSET ?",new String[]{actor.id,Integer.toString(offset)})){
                while(c.moveToNext())rows.add(CheckoutJournal.read(db,c.getString(0)));
            }return rows;
        });
    }
    List<CreditCheckoutJournal.Record> authorizedFixtureCreditReceiptPage(String token,int offset){return scopedCreditReceiptPage(true,token,offset);}
    List<CreditCheckoutJournal.Record> authorizedOrdinaryCreditReceiptPage(String token,int offset){return scopedCreditReceiptPage(false,token,offset);}
    private List<CreditCheckoutJournal.Record> scopedCreditReceiptPage(boolean fixture,String token,int offset){
        return creditScope(fixture,db->{
            TrainingForms.validatePageOffset(offset);
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            List<CreditCheckoutJournal.Record> rows=new ArrayList<>();
            try(Cursor c=db.rawQuery("SELECT id FROM credit_checkout_requests WHERE operator_id=? AND state='APPLIED' ORDER BY resolved_ms DESC,id LIMIT 9 OFFSET ?",new String[]{actor.id,Integer.toString(offset)})){
                while(c.moveToNext())rows.add(requireCreditRecord(db,actor,c.getString(0)));
            }return rows;
        });
    }
    List<CheckoutJournal.Record> recentAuthorizedFixtureReceipts(String token,int limit){
        return fixtureTransaction(db->{
            if(limit<1||limit>50)throw new IllegalArgumentException("Invalid receipt limit");
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            List<CheckoutJournal.Record> records=new ArrayList<>();
            try(Cursor c=db.rawQuery("SELECT r.request_id FROM cashier_shift_checkouts l JOIN checkout_requests r ON l.request_id=r.request_id WHERE l.operator_id=? AND r.state='APPLIED' ORDER BY r.resolved_ms DESC,r.request_id LIMIT ?",new String[]{actor.id,Integer.toString(limit)})){
                while(c.moveToNext())records.add(CheckoutJournal.read(db,c.getString(0)));
            }
            return records;
        });
    }

    // Explicit synthetic setup only. No default credentials or real UI path.
    CashierJournal.Principal bootstrapFixtureOwner(String username,char[] password){
        return fixtureTransaction(db->CashierJournal.bootstrap(db,username,password,System.currentTimeMillis()));
    }
    String signInFixture(String username,char[] password){
        String token=fixtureTransaction(db->CashierJournal.signIn(db,username,password,System.currentTimeMillis()));
        if(token==null)throw new IllegalStateException("Sign in denied");
        return token;
    }
    CashierJournal.Principal fixturePrincipal(String token){
        return fixtureTransaction(db->CashierJournal.requireSession(db,token,System.currentTimeMillis()));
    }
    void signOutFixture(String token){
        fixtureTransaction(db->{CashierJournal.signOut(db,token,System.currentTimeMillis());return null;});
    }
    CashierJournal.Principal createFixtureCashier(String token,String username,char[] password){
        return fixtureTransaction(db->CashierJournal.createCashier(db,CashierJournal.requireSession(db,token,System.currentTimeMillis()),username,password,System.currentTimeMillis()));
    }

    void changeFixturePassphrase(String token,char[] current,char[] replacement){
        boolean changed=fixtureTransaction(db->{
            long now=System.currentTimeMillis();
            return CashierJournal.changeOwnCredential(db,CashierJournal.requireSession(db,token,now),current,replacement,now);
        });
        if(!changed)throw new IllegalStateException("Credential confirmation denied");
    }
    void resetFixtureCashierPassphrase(String token,char[] current,String username,char[] replacement){
        boolean changed=fixtureTransaction(db->{
            long now=System.currentTimeMillis();
            return CashierJournal.resetCashierCredential(db,CashierJournal.requireSession(db,token,now),current,username,replacement,now);
        });
        if(!changed)throw new IllegalStateException("Credential confirmation denied");
    }
    List<AdminJournal.Entry> authorizedFixtureAdminHistory(String token,long before,int limit){
        return fixtureTransaction(db->{requireFixtureOwner(db,token);return AdminJournal.list(db,before,limit);});
    }
    List<CashierJournal.StaffSummary> authorizedFixtureStaff(String token){
        return fixtureTransaction(db->CashierJournal.staff(db,CashierJournal.requireSession(db,token,System.currentTimeMillis())));
    }
    void disableFixtureCashier(String token,String id,long expectedRevision,char[] current,String reason){
        boolean disabled=fixtureTransaction(db->{
            long now=System.currentTimeMillis();
            return CashierJournal.disableCashier(db,CashierJournal.requireSession(db,token,now),id,expectedRevision,current,reason,now);
        });
        if(!disabled)throw new IllegalStateException("Credential confirmation denied");
    }
    CashierJournal.Shift openFixtureShift(String token,String id,long opening){
        return fixtureTransaction(db->CashierJournal.openShift(db,CashierJournal.requireSession(db,token,System.currentTimeMillis()),id,opening,System.currentTimeMillis()));
    }
    CashierJournal.Shift activeFixtureShift(String token){
        return fixtureTransaction(db->CashierJournal.activeShift(db,CashierJournal.requireSession(db,token,System.currentTimeMillis())));
    }
    DrawerJournal.Request pendingFixtureDrawer(String token,String shiftId){return pendingScopedDrawer(true,token,shiftId);}
    DrawerJournal.Request pendingOrdinaryDrawer(String token,String shiftId){return pendingScopedDrawer(false,token,shiftId);}
    private DrawerJournal.Request pendingScopedDrawer(boolean fixture,String token,String shiftId){
        return creditScope(fixture,db->{
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CashierJournal.requireShift(db,actor,shiftId,false);return DrawerJournal.pending(db,shiftId);
        });
    }
    DrawerJournal.Request stageFixtureDrawer(String token,String shiftId,String id,ShiftMath.DrawerKind kind,long amount,String category,String reason,long before){return stageScopedDrawer(true,token,shiftId,id,kind,amount,category,reason,before);}
    DrawerJournal.Request stageOrdinaryDrawer(String token,String shiftId,String id,ShiftMath.DrawerKind kind,long amount,String category,String reason,long before){return stageScopedDrawer(false,token,shiftId,id,kind,amount,category,reason,before);}
    private DrawerJournal.Request stageScopedDrawer(boolean fixture,String token,String shiftId,String id,ShiftMath.DrawerKind kind,long amount,String category,String reason,long before){
        return creditScope(fixture,db->{
            long now=System.currentTimeMillis();CashierJournal.Principal actor=CashierJournal.requireSession(db,token,now);
            return DrawerJournal.stage(db,actor,shiftId,id,kind,amount,category,reason,before,now);
        });
    }
    DrawerJournal.Request resolveFixtureDrawer(String token,String id,boolean apply,String cancelReason){return resolveScopedDrawer(true,token,id,apply,cancelReason);}
    DrawerJournal.Request resolveOrdinaryDrawer(String token,String id,boolean apply,String cancelReason){return resolveScopedDrawer(false,token,id,apply,cancelReason);}
    private DrawerJournal.Request resolveScopedDrawer(boolean fixture,String token,String id,boolean apply,String cancelReason){
        return creditScope(fixture,db->{
            long now=System.currentTimeMillis();CashierJournal.Principal actor=CashierJournal.requireSession(db,token,now);
            return DrawerJournal.resolve(db,actor,id,apply,cancelReason,now);
        });
    }
    DrawerJournal.Request authorizedFixtureDrawer(String token,String id){return authorizedScopedDrawer(true,token,id);}
    DrawerJournal.Request authorizedOrdinaryDrawer(String token,String id){return authorizedScopedDrawer(false,token,id);}
    private DrawerJournal.Request authorizedScopedDrawer(boolean fixture,String token,String id){
        return creditScope(fixture,db->{
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            if(RefundJournal.linked(db,id))throw new IllegalStateException("Use receipt compensation review");
            if(RecurringJournal.linked(db,id))throw new IllegalStateException("Use recurring expense review");
            return DrawerJournal.requireRequest(db,actor,id);
        });
    }
    List<DrawerJournal.Request> authorizedFixtureDrawerHistory(String token,int offset,int limit){return authorizedScopedDrawerHistory(true,token,offset,limit);}
    List<DrawerJournal.Request> authorizedOrdinaryDrawerHistory(String token,int offset,int limit){return authorizedScopedDrawerHistory(false,token,offset,limit);}
    private List<DrawerJournal.Request> authorizedScopedDrawerHistory(boolean fixture,String token,int offset,int limit){
        return creditScope(fixture,db->DrawerJournal.history(db,CashierJournal.requireSession(db,token,System.currentTimeMillis()),offset,limit));
    }
    boolean isOrdinaryRecurring(String token,String id){
        return ordinaryOwnerTransaction(db->{
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            DrawerJournal.requireRequest(db,actor,id);
            return RecurringJournal.linked(db,id);
        });
    }
    boolean isFixtureRecurring(String token,String id){
        return fixtureTransaction(db->{
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            DrawerJournal.requireRequest(db,actor,id);
            return RecurringJournal.linked(db,id);
        });
    }
    List<CustomerJournal.Customer> authorizedOrdinaryCustomers(String token,boolean active,String search,int offset,int limit){
        return ordinaryOwnerTransaction(db->CustomerJournal.list(db,requireOrdinaryOwner(db,token),active,search,offset,limit));
    }
    List<CustomerJournal.Customer> authorizedOrdinaryCustomerHistory(String token,String id,int offset,int limit){
        return ordinaryOwnerTransaction(db->CustomerJournal.history(db,requireOrdinaryOwner(db,token),id,offset,limit));
    }
    CustomerJournal.Customer saveOrdinaryCustomer(String token,String id,long revision,String name,String contact,boolean active){
        return ordinaryOwnerTransaction(db->CustomerJournal.save(db,requireOrdinaryOwner(db,token),id,revision,name,contact,active,System.currentTimeMillis()));
    }
    List<CustomerJournal.Customer> authorizedFixtureCustomers(String token,boolean active,String search,int offset,int limit){
        return fixtureTransaction(db->CustomerJournal.list(db,requireFixtureOwner(db,token),active,search,offset,limit));
    }
    List<CustomerJournal.Customer> authorizedFixtureCustomerHistory(String token,String id,int offset,int limit){
        return fixtureTransaction(db->CustomerJournal.history(db,requireFixtureOwner(db,token),id,offset,limit));
    }
    CustomerJournal.Customer saveFixtureCustomer(String token,String id,long revision,String name,String contact,boolean active){
        return fixtureTransaction(db->CustomerJournal.save(db,requireFixtureOwner(db,token),id,revision,name,contact,active,System.currentTimeMillis()));
    }
    List<RecurringJournal.Definition> authorizedOrdinaryRecurringDefinitions(String token,int offset,int limit){
        return ordinaryOwnerTransaction(db->RecurringJournal.list(db,requireOrdinaryOwner(db,token),offset,limit));
    }
    List<RecurringJournal.Occurrence> authorizedOrdinaryRecurringHistory(String token,int offset,int limit){
        return ordinaryOwnerTransaction(db->RecurringJournal.history(db,requireOrdinaryOwner(db,token),offset,limit));
    }
    RecurringJournal.Definition saveOrdinaryRecurringDefinition(String token,String id,long revision,String name,String category,long amount,RecurringMath.Cadence cadence,String firstDue,boolean active){
        return ordinaryOwnerTransaction(db->RecurringJournal.save(db,requireOrdinaryOwner(db,token),id,revision,name,category,amount,cadence,firstDue,active,System.currentTimeMillis()));
    }
    RecurringJournal.Occurrence stageOrdinaryRecurringExpense(String token,String shift,String id,String schedule,long revision,long index,String date,long amount,String category,String reason,long before){
        return ordinaryOwnerTransaction(db->RecurringJournal.stage(db,requireOrdinaryOwner(db,token),shift,id,schedule,revision,index,date,amount,category,reason,before,System.currentTimeMillis()));
    }
    RecurringJournal.Occurrence authorizedOrdinaryRecurringExpense(String token,String id){
        return ordinaryOwnerTransaction(db->RecurringJournal.read(db,requireOrdinaryOwner(db,token),id));
    }
    RecurringJournal.Occurrence resolveOrdinaryRecurringExpense(String token,String id,boolean apply,String reason){
        return ordinaryOwnerTransaction(db->RecurringJournal.resolve(db,requireOrdinaryOwner(db,token),id,apply,reason,System.currentTimeMillis()));
    }
    List<RecurringJournal.Definition> authorizedFixtureRecurringDefinitions(String token,int offset,int limit){
        return fixtureTransaction(db->RecurringJournal.list(db,requireFixtureOwner(db,token),offset,limit));
    }
    List<RecurringJournal.Occurrence> authorizedFixtureRecurringHistory(String token,int offset,int limit){
        return fixtureTransaction(db->RecurringJournal.history(db,requireFixtureOwner(db,token),offset,limit));
    }
    RecurringJournal.Definition saveFixtureRecurringDefinition(String token,String id,long revision,String name,String category,long amount,RecurringMath.Cadence cadence,String firstDue,boolean active){
        return fixtureTransaction(db->RecurringJournal.save(db,requireFixtureOwner(db,token),id,revision,name,category,amount,cadence,firstDue,active,System.currentTimeMillis()));
    }
    RecurringJournal.Occurrence stageFixtureRecurringExpense(String token,String shift,String id,String schedule,long revision,long index,String date,long amount,String category,String reason,long before){
        return fixtureTransaction(db->RecurringJournal.stage(db,requireFixtureOwner(db,token),shift,id,schedule,revision,index,date,amount,category,reason,before,System.currentTimeMillis()));
    }
    RecurringJournal.Occurrence authorizedFixtureRecurringExpense(String token,String id){
        return fixtureTransaction(db->RecurringJournal.read(db,requireFixtureOwner(db,token),id));
    }
    RecurringJournal.Occurrence resolveFixtureRecurringExpense(String token,String id,boolean apply,String reason){
        return fixtureTransaction(db->RecurringJournal.resolve(db,requireFixtureOwner(db,token),id,apply,reason,System.currentTimeMillis()));
    }
    ReportJournal.Report authorizedFixtureSalesReport(String token,ReportMath.Range range){
        return fixtureTransaction(db->ReportJournal.read(db,requireFixtureOwner(db,token),range));
    }
    ReportJournal.Report authorizedOrdinarySalesReport(String token,ReportMath.Period period){
        return ordinaryOwnerTransaction(db->ReportJournal.read(db,requireOrdinaryOwner(db,token),ReportMath.range(period,System.currentTimeMillis()),period));
    }
    ReportJournal.Report authorizedFixtureSalesReport(String token,ReportMath.Period period){
        return fixtureTransaction(db->ReportJournal.read(db,requireFixtureOwner(db,token),ReportMath.range(period,System.currentTimeMillis()),period));
    }
    List<ReportJournal.Event> authorizedOrdinaryReportEvents(String token,ReportMath.Range range,int offset,int limit){
        return ordinaryOwnerTransaction(db->ReportJournal.events(db,requireOrdinaryOwner(db,token),range,offset,limit));
    }
    List<ReportJournal.Event> authorizedFixtureReportEvents(String token,ReportMath.Range range,int offset,int limit){
        return fixtureTransaction(db->ReportJournal.events(db,requireFixtureOwner(db,token),range,offset,limit));
    }
    List<RefundJournal.Receipt> authorizedFixtureRefundReceipts(String token,int offset,int limit){
        return fixtureTransaction(db->RefundJournal.receipts(db,requireFixtureOwner(db,token),offset,limit));
    }
    List<RefundJournal.Request> authorizedFixtureRefundHistory(String token,int offset,int limit){
        return fixtureTransaction(db->RefundJournal.history(db,requireFixtureOwner(db,token),offset,limit));
    }
    boolean isFixtureRefund(String token,String id){
        return fixtureTransaction(db->{
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            DrawerJournal.requireRequest(db,actor,id);
            return RefundJournal.linked(db,id);
        });
    }
    RefundJournal.Review reviewFixtureRefund(String token,String checkoutId){
        return fixtureTransaction(db->RefundJournal.review(db,requireFixtureOwner(db,token),checkoutId));
    }
    RefundJournal.Request stageFixtureRefund(String token,String shiftId,String id,String checkoutId,RefundJournal.Kind kind,long originalPaid,long priorPaid,long amount,String reason,long before){
        return fixtureTransaction(db->RefundJournal.stage(db,requireFixtureOwner(db,token),shiftId,id,checkoutId,kind,originalPaid,priorPaid,amount,reason,before,System.currentTimeMillis()));
    }
    RefundJournal.Request authorizedFixtureRefund(String token,String id){
        return fixtureTransaction(db->RefundJournal.read(db,requireFixtureOwner(db,token),id));
    }
    RefundJournal.Request resolveFixtureRefund(String token,String id,boolean apply,String cancelReason){
        return fixtureTransaction(db->RefundJournal.resolve(db,requireFixtureOwner(db,token),id,apply,cancelReason,System.currentTimeMillis()));
    }
    List<RefundJournal.Receipt> authorizedOrdinaryRefundReceipts(String token,int offset,int limit){
        return ordinaryOwnerTransaction(db->RefundJournal.receipts(db,requireOrdinaryOwner(db,token),offset,limit));
    }
    List<RefundJournal.Request> authorizedOrdinaryRefundHistory(String token,int offset,int limit){
        return ordinaryOwnerTransaction(db->RefundJournal.history(db,requireOrdinaryOwner(db,token),offset,limit));
    }
    boolean isOrdinaryRefund(String token,String id){
        return ordinaryOwnerTransaction(db->{
            CashierJournal.Principal actor=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            DrawerJournal.requireRequest(db,actor,id);
            return RefundJournal.linked(db,id);
        });
    }
    RefundJournal.Review reviewOrdinaryRefund(String token,String checkoutId){
        return ordinaryOwnerTransaction(db->RefundJournal.review(db,requireOrdinaryOwner(db,token),checkoutId));
    }
    RefundJournal.Request stageOrdinaryRefund(String token,String shiftId,String id,String checkoutId,RefundJournal.Kind kind,long originalPaid,long priorPaid,long amount,String reason,long before){
        return ordinaryOwnerTransaction(db->RefundJournal.stage(db,requireOrdinaryOwner(db,token),shiftId,id,checkoutId,kind,originalPaid,priorPaid,amount,reason,before,System.currentTimeMillis()));
    }
    RefundJournal.Request authorizedOrdinaryRefund(String token,String id){
        return ordinaryOwnerTransaction(db->RefundJournal.read(db,requireOrdinaryOwner(db,token),id));
    }
    RefundJournal.Request resolveOrdinaryRefund(String token,String id,boolean apply,String cancelReason){
        return ordinaryOwnerTransaction(db->RefundJournal.resolve(db,requireOrdinaryOwner(db,token),id,apply,cancelReason,System.currentTimeMillis()));
    }
    long expectedFixtureCash(String token,String shiftId){
        return fixtureTransaction(db->CashierJournal.expected(db,CashierJournal.requireShift(db,CashierJournal.requireSession(db,token,System.currentTimeMillis()),shiftId,false)));
    }
    CashierJournal.Shift closeFixtureShift(String token,String shiftId,long counted){
        return fixtureTransaction(db->CashierJournal.closeShift(db,CashierJournal.requireSession(db,token,System.currentTimeMillis()),shiftId,counted,System.currentTimeMillis()));
    }

    /** Native reconciliation must confirm the exact balance displayed to the operator. */
    CashierJournal.Shift closeFixtureShift(String token,String shiftId,long counted,long reviewedExpected){
        return fixtureTransaction(db->{
            long now=System.currentTimeMillis();CashierJournal.Principal actor=CashierJournal.requireSession(db,token,now);
            CashierJournal.Shift shift=CashierJournal.requireShift(db,actor,shiftId,false);
            if(CashierJournal.expected(db,shift)!=ShiftMath.money(reviewedExpected))
                throw new IllegalStateException("Drawer changed; reload and review again");
            return CashierJournal.closeShift(db,actor,shiftId,counted,now);
        });
    }

    /** v6 compatibility experiment only: disabled the moment an account is initialized.
     * This preserves prior synthetic fixture tests, not a real checkout authorization path.
     */
    CheckoutJournal.Record stageFixtureCheckout(CheckoutPlan.Proposal reviewed) {
        return fixtureTransaction(db->{CashierJournal.requireLegacyFixture(db);return stageCheckout(db,reviewed);});
    }
    CheckoutJournal.Record fixtureCheckout(String id){
        return fixtureTransaction(db->{CashierJournal.requireLegacyFixture(db);StockMath.validateRequestId(id);return CheckoutJournal.read(db,id);});
    }
    List<CheckoutJournal.Record> pendingFixtureCheckouts(int limit){
        return fixtureTransaction(db->{CashierJournal.requireLegacyFixture(db);return CheckoutJournal.pending(db,limit);});
    }
    CheckoutJournal.Record applyFixtureCheckout(String id,String fingerprint){
        return fixtureTransaction(db->{CashierJournal.requireLegacyFixture(db);return applyCheckout(db,id,fingerprint);});
    }
    CheckoutJournal.Record cancelFixtureCheckout(String id,String fingerprint,String reason){
        return fixtureTransaction(db->{CashierJournal.requireLegacyFixture(db);return cancelCheckout(db,id,fingerprint,reason);});
    }

    /** Each authorized request is linked atomically to the operator's reviewed open shift. */
    CheckoutJournal.Record stageAuthorizedFixtureCheckout(String token,String shiftId,CheckoutPlan.Proposal reviewed){
        return stageAuthorizedFixtureCheckout(token,shiftId,reviewed,null);
    }
    List<CustomerLinkJournal.Selection> authorizedFixtureCheckoutCustomers(String token,String shiftId,String search,int offset,int limit){return authorizedScopedCheckoutCustomers(true,token,shiftId,search,offset,limit);}
    List<CustomerLinkJournal.Selection> authorizedOrdinaryCheckoutCustomers(String token,String shiftId,String search,int offset,int limit){return authorizedScopedCheckoutCustomers(false,token,shiftId,search,offset,limit);}
    private List<CustomerLinkJournal.Selection> authorizedScopedCheckoutCustomers(boolean fixture,String token,String shiftId,String search,int offset,int limit){
        return creditScope(fixture,db->{
            CashierJournal.Principal p=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CashierJournal.requireShift(db,p,shiftId,true);
            return CustomerLinkJournal.list(db,search,offset,limit);
        });
    }
    CustomerLinkJournal.Selection authorizedFixtureCheckoutCustomer(String token,String id){
        return fixtureTransaction(db->{
            CashierJournal.Principal p=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CashierJournal.requireCheckoutLink(db,p,id,false);return CustomerLinkJournal.read(db,id);
        });
    }
    CheckoutJournal.Record stageAuthorizedFixtureCheckout(String token,String shiftId,CheckoutPlan.Proposal reviewed,CustomerLinkJournal.Selection customer){
        return fixtureTransaction(db->{
            CashierJournal.Principal p=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            if(reviewed==null)throw new IllegalArgumentException("Checkout proposal required");
            CheckoutJournal.Record prior=CheckoutJournal.read(db,reviewed.requestId);
            if(prior!=null){
                CashierJournal.Shift linked=CashierJournal.requireCheckoutLink(db,p,prior.id,"PENDING".equals(prior.state));
                if(!linked.id.equals(shiftId))throw new IllegalStateException("Checkout assigned to another shift");
                prior.verifyFingerprint(reviewed.fingerprint());CustomerLinkJournal.verify(db,prior.id,customer);return prior;
            }
            CashierJournal.Shift shift=CashierJournal.requireShift(db,p,shiftId,true);
            DrawerJournal.requireNoPending(db,shift.id);
            CheckoutJournal.Record staged=stageCheckout(db,reviewed);
            CashierJournal.link(db,staged.id,shift);CustomerLinkJournal.link(db,p,staged.id,customer);return staged;
        });
    }
    CheckoutJournal.Record authorizedFixtureCheckout(String token,String id){
        return fixtureTransaction(db->{
            StockMath.validateRequestId(id);
            CashierJournal.Principal p=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CashierJournal.requireCheckoutLink(db,p,id,false);
            return CheckoutJournal.read(db,id);
        });
    }
    List<CheckoutJournal.Record> pendingAuthorizedFixtureCheckouts(String token,String shiftId,int limit){
        return fixtureTransaction(db->{
            if(limit<1||limit>50)throw new IllegalArgumentException("Invalid checkout limit");
            CashierJournal.Principal p=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CashierJournal.requireShift(db,p,shiftId,false);List<CheckoutJournal.Record> result=new ArrayList<>();
            try(Cursor c=db.rawQuery("SELECT r.request_id FROM cashier_shift_checkouts l JOIN checkout_requests r ON l.request_id=r.request_id WHERE l.shift_id=? AND r.state='PENDING' ORDER BY r.created_ms,r.request_id LIMIT ?",new String[]{shiftId,Integer.toString(limit)})){
                while(c.moveToNext())result.add(CheckoutJournal.read(db,c.getString(0)));
            }
            return result;
        });
    }
    CheckoutJournal.Record applyAuthorizedFixtureCheckout(String token,String id,String fingerprint){
        return fixtureTransaction(db->{
            StockMath.validateRequestId(id);CashierJournal.Principal p=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CheckoutJournal.Record r=CheckoutJournal.read(db,id);if(r==null)throw new IllegalStateException("Unknown checkout request");
            CashierJournal.Shift shift=CashierJournal.requireCheckoutLink(db,p,id,"PENDING".equals(r.state));
            if("PENDING".equals(r.state)){
                DrawerJournal.requireNoPending(db,shift.id);
                ShiftMath.addPayment(CashierJournal.expected(db,shift),r.total);
            }
            CheckoutJournal.Record applied=applyCheckout(db,id,fingerprint);
            if("PENDING".equals(r.state))ProductionPolicy.onNewSale(db,p,applied.serviceId,applied.id,System.currentTimeMillis());
            return applied;
        });
    }
    CheckoutJournal.Record cancelAuthorizedFixtureCheckout(String token,String id,String fingerprint,String reason){
        return fixtureTransaction(db->{
            StockMath.validateRequestId(id);CashierJournal.Principal p=CashierJournal.requireSession(db,token,System.currentTimeMillis());
            CheckoutJournal.Record r=CheckoutJournal.read(db,id);if(r==null)throw new IllegalStateException("Unknown checkout request");
            CashierJournal.requireCheckoutLink(db,p,id,"PENDING".equals(r.state));
            return cancelCheckout(db,id,fingerprint,reason);
        });
    }
    private static CheckoutJournal.Record stageCheckout(SQLiteDatabase db,CheckoutPlan.Proposal reviewed){
        if(reviewed==null)throw new IllegalArgumentException("Checkout proposal required");
        CheckoutJournal.Record prior=CheckoutJournal.read(db,reviewed.requestId);
        if(prior!=null){prior.verifyFingerprint(reviewed.fingerprint());return prior;}
        CheckoutPlan.Proposal current=readCheckoutPlan(db,reviewed.requestId,reviewed.serviceId,reviewed.serviceRevision,reviewed.pricingRevision,reviewed.recipeRevision,reviewed.inputs);
        reviewed.requireSameSnapshot(current);CheckoutJournal.stage(db,current);
        CheckoutJournal.Record result=CheckoutJournal.read(db,current.requestId);
        if(result==null)throw new IllegalStateException("Staged checkout unavailable");return result;
    }
    private static CheckoutJournal.Record applyCheckout(SQLiteDatabase db,String id,String fingerprint){
        // Preserve the exact persisted reason required by checkout_link_insert across schema versions.
        StockMath.validateRequestId(id);
        CheckoutJournal.Record r=CheckoutJournal.read(db,id);
        if(r==null)throw new IllegalStateException("Unknown checkout request");
        r.verifyFingerprint(fingerprint);
        if("CANCELLED".equals(r.state))throw new IllegalStateException("Cancelled checkout cannot be applied");
        if("APPLIED".equals(r.state))return r;
        CheckoutPlan.Proposal current=readCheckoutPlan(db,id,r.serviceId,r.serviceRevision,r.pricingRevision,r.recipeRevision,r.inputs);
        r.verifyFingerprint(current.fingerprint());CheckoutJournal.saleAndCash(db,r);
        for(CheckoutPlan.Consumption m:current.materials){
            String movementId=java.util.UUID.randomUUID().toString();
            if(readRequest(db,"request_id=?",movementId)!=null)throw new IllegalStateException("Stock operation ID collision");
            StockMath.Balance result=appendMovement(db,movementId,m.materialId,m.catalogRevision,m.stockRevision,-m.quantityMilli,"Preview checkout "+id);
            if(result.quantity!=m.afterMilli||result.revision!=m.stockRevision+1)throw new IllegalStateException("Stock result differs from confirmed snapshot");
            CheckoutJournal.link(db,id,m.materialId,movementId);
        }
        CheckoutJournal.resolve(db,id,"APPLIED",null);
        CheckoutJournal.Record applied=CheckoutJournal.read(db,id);
        if(applied==null||!"APPLIED".equals(applied.state))throw new IllegalStateException("Checkout result unavailable");
        return applied;
    }
    private static CheckoutJournal.Record cancelCheckout(SQLiteDatabase db,String id,String fingerprint,String reason){
        StockMath.validateRequestId(id);String note=StockMath.reason(reason);
        CheckoutJournal.Record r=CheckoutJournal.read(db,id);
        if(r==null)throw new IllegalStateException("Unknown checkout request");
        r.verifyFingerprint(fingerprint);
        if("APPLIED".equals(r.state))throw new IllegalStateException("Recorded checkout cannot be cancelled");
        if("CANCELLED".equals(r.state)){
            if(!note.equals(r.cancelReason))throw new IllegalStateException("Cancellation reason differs from audit");return r;
        }
        CheckoutJournal.resolve(db,id,"CANCELLED",note);
        CheckoutJournal.Record cancelled=CheckoutJournal.read(db,id);
        if(cancelled==null||!"CANCELLED".equals(cancelled.state))throw new IllegalStateException("Cancellation confirmation unavailable");
        return cancelled;
    }
    public StockMath.Balance stockBalance(String id) {
        SQLiteDatabase db = getReadableDatabase();
        if (read(db,id).kind != CatalogEntry.Kind.MATERIAL) throw new IllegalArgumentException("Stock is available only for materials");
        return stockBalance(db,id);
    }
    private static StockMath.Balance stockBalance(SQLiteDatabase db,String id) {
        try (Cursor c = db.query("stock_movements",new String[]{"after_quantity","stock_revision"},"material_id=?",new String[]{id},null,null,"stock_revision DESC","1")) {
            return c.moveToFirst() ? new StockMath.Balance(c.getLong(0),c.getLong(1)) : new StockMath.Balance(0,0);
        }
    }
    /** The request payload remains immutable; the only transition is pending to applied or explicitly cancelled. */
    public static final class StockRequest {
        public final String id, materialId, reason, state;
        public final long catalogRevision, stockRevision, delta;
        private StockRequest(Cursor c) {
            id=c.getString(0);materialId=c.getString(1);catalogRevision=c.getLong(2);
            stockRevision=c.getLong(3);delta=c.getLong(4);reason=c.getString(5);state=c.getString(6);
        }
        private void verify(String material,long catalog,long stock,long amount,String note) {
            if(!materialId.equals(material)||catalogRevision!=catalog||stockRevision!=stock||delta!=amount||!reason.equals(note))
                throw new IllegalStateException("Movement identity already used for different request");
        }
    }
    static final class InventoryItem {
        final CatalogEntry material;
        final StockMath.Balance balance;
        final StockRequest pending;
        InventoryItem(CatalogEntry m,StockMath.Balance b,StockRequest p){material=m;balance=b;pending=p;}
    }
    InventoryItem authorizedOrdinaryInventoryItem(String token,String id){
        return ordinaryOwnerTransaction(db->{
            requireOrdinaryOwner(db,token);CatalogEntry item=read(db,id);
            if(item.kind!=CatalogEntry.Kind.MATERIAL||item.archived)throw new IllegalStateException("Active material required");
            return new InventoryItem(item,stockBalance(db,id),pendingStock(db,id));
        });
    }
    List<InventoryItem> authorizedFixtureInventory(String token){
        return fixtureTransaction(db->{
            requireFixtureOwner(db,token);
            List<InventoryItem> result=new ArrayList<>();
            try(Cursor c=db.query("catalog",null,"kind='MATERIAL' AND archived=0",null,null,null,"name COLLATE NOCASE,id")){
                while(c.moveToNext()){
                    CatalogEntry item=entry(c);
                    result.add(new InventoryItem(item,stockBalance(db,item.id),pendingStock(db,item.id)));
                }
            }
            return result;
        });
    }
    private static StockRequest readRequest(SQLiteDatabase db,String where,String value) {
        try(Cursor c=db.query("stock_requests",new String[]{"request_id","material_id","catalog_revision","expected_stock_revision","delta","reason","state"},where,new String[]{value},null,null,null,"1")) {
            return c.moveToFirst()?new StockRequest(c):null;
        }
    }
    private static StockRequest pendingStock(SQLiteDatabase db,String materialId) {
        return readRequest(db,"material_id=? AND state='PENDING'",materialId);
    }
    public StockRequest pendingStock(String materialId) {
        return pendingStock(getReadableDatabase(),materialId);
    }
    public StockRequest stockRequest(String requestId) {
        StockMath.validateRequestId(requestId);
        return readRequest(getReadableDatabase(),"request_id=?",requestId);
    }
    private static void validateMovement(String requestId,long catalogRevision,long stockRevision) {
        StockMath.validateRequestId(requestId);
        if(catalogRevision<1||stockRevision<0||stockRevision==Long.MAX_VALUE)
            throw new IllegalArgumentException("Invalid movement revision.");
    }
    private static StockMath.Balance previousMovement(SQLiteDatabase db,String requestId,String id,long catalogRevision,long expectedStockRevision,long delta,String reason) {
        try(Cursor c=db.query("stock_movements",new String[]{"material_id","catalog_revision","stock_revision","delta","reason","after_quantity"},"request_id=?",new String[]{requestId},null,null,null)) {
            if(!c.moveToFirst())return null;
            if(!id.equals(c.getString(0))||catalogRevision!=c.getLong(1)||expectedStockRevision+1!=c.getLong(2)||delta!=c.getLong(3)||!reason.equals(c.getString(4)))
                throw new IllegalStateException("Movement identity already used for different request");
            return new StockMath.Balance(c.getLong(5),c.getLong(2));
        }
    }
    private static CatalogEntry eligibleMaterial(SQLiteDatabase db,String id,long catalogRevision,long expectedStockRevision,long delta) {
        CatalogEntry material=read(db,id);
        if(material.kind!=CatalogEntry.Kind.MATERIAL||material.archived)throw new IllegalStateException("Only active materials can have stock movements");
        if(material.revision!=catalogRevision)throw new IllegalStateException("Material changed; reload before adjusting stock");
        StockMath.Balance before=stockBalance(db,id);
        if(before.revision!=expectedStockRevision)throw new IllegalStateException("Stock changed; reload before adjusting");
        StockMath.apply(before.quantity,delta);
        return material;
    }
    /** Commit the identity and exact payload before attempting any stock adjustment. */
    public StockRequest stageStock(String requestId,String id,long catalogRevision,long expectedStockRevision,long delta,String note) {
        return stageStock(null,requestId,id,catalogRevision,expectedStockRevision,delta,note);
    }
    StockRequest stageAuthorizedFixtureStock(String token,String requestId,String id,long catalogRevision,long expectedStockRevision,long delta,String note) {
        return stageStock(ownerToken(token),requestId,id,catalogRevision,expectedStockRevision,delta,note);
    }
    private StockRequest stageStock(String token,String requestId,String id,long catalogRevision,long expectedStockRevision,long delta,String note) {
        validateMovement(requestId,catalogRevision,expectedStockRevision);
        String reason=StockMath.reason(note);
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try {
            CashierJournal.Principal actor=authorizeCatalogWrite(db,token);
            StockRequest prior=readRequest(db,"request_id=?",requestId);
            if(prior!=null){
                prior.verify(id,catalogRevision,expectedStockRevision,delta,reason);
                db.setTransactionSuccessful();return prior;
            }
            if(previousMovement(db,requestId,id,catalogRevision,expectedStockRevision,delta,reason)!=null)
                throw new IllegalStateException("Movement identity already recorded in legacy ledger");
            if(pendingStock(db,id)!=null)throw new IllegalStateException("Resolve the existing pending stock movement first");
            eligibleMaterial(db,id,catalogRevision,expectedStockRevision,delta);
            ContentValues row=new ContentValues();
            row.put("request_id",requestId);row.put("material_id",id);row.put("catalog_revision",catalogRevision);
            row.put("expected_stock_revision",expectedStockRevision);row.put("delta",delta);row.put("reason",reason);
            row.put("created_ms",System.currentTimeMillis());row.put("state","PENDING");
            db.insertOrThrow("stock_requests",null,row);
            StockRequest staged=readRequest(db,"request_id=?",requestId);
            if(staged==null)throw new IllegalStateException("Staged movement unavailable");
            AdminJournal.append(db,actor,"STOCK_STAGE",id,expectedStockRevision,requestId);
            db.setTransactionSuccessful();return staged;
        }finally{db.endTransaction();}
    }
    private static StockMath.Balance appendMovement(SQLiteDatabase db,String requestId,String id,long catalogRevision,long expectedStockRevision,long delta,String reason) {
        CatalogEntry material=eligibleMaterial(db,id,catalogRevision,expectedStockRevision,delta);
        StockMath.Balance before=stockBalance(db,id);
        long after=StockMath.apply(before.quantity,delta),revision=Math.addExact(before.revision,1);
        ContentValues values=new ContentValues();
        values.put("request_id",requestId);values.put("material_id",id);values.put("catalog_revision",catalogRevision);
        values.put("stock_revision",revision);values.put("unit",material.unit);values.put("reason",reason);values.put("delta",delta);
        values.put("before_quantity",before.quantity);values.put("after_quantity",after);values.put("created_ms",System.currentTimeMillis());
        db.insertOrThrow("stock_movements",null,values);
        return new StockMath.Balance(after,revision);
    }
    private static void resolveRequest(SQLiteDatabase db,String requestId,String status) {
        ContentValues row=new ContentValues();row.put("state",status);row.put("resolved_ms",System.currentTimeMillis());
        if(db.update("stock_requests",row,"request_id=? AND state='PENDING'",new String[]{requestId})!=1)
            throw new IllegalStateException("Pending movement changed; reload");
    }
    /** Ledger insert and APPLIED state commit together, or neither commits. Repeat returns original result. */
    public StockMath.Balance applyStagedStock(String requestId) {
        return applyStagedStock(null,requestId);
    }
    StockMath.Balance applyAuthorizedFixtureStock(String token,String requestId) {
        return applyStagedStock(ownerToken(token),requestId);
    }
    private StockMath.Balance applyStagedStock(String token,String requestId) {
        StockMath.validateRequestId(requestId);
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try {
            CashierJournal.Principal actor=authorizeCatalogWrite(db,token);
            StockRequest r=readRequest(db,"request_id=?",requestId);
            if(r==null||"CANCELLED".equals(r.state))throw new IllegalStateException("No applicable staged movement");
            StockMath.Balance prior=previousMovement(db,r.id,r.materialId,r.catalogRevision,r.stockRevision,r.delta,r.reason);
            if("APPLIED".equals(r.state)){
                if(prior==null)throw new IllegalStateException("Applied request missing ledger row; review required");
                db.setTransactionSuccessful();return prior;
            }
            if(prior!=null)throw new IllegalStateException("Pending request already has a ledger row; review required");
            StockMath.Balance applied=appendMovement(db,r.id,r.materialId,r.catalogRevision,r.stockRevision,r.delta,r.reason);
            resolveRequest(db,requestId,"APPLIED");
            AdminJournal.append(db,actor,"STOCK_APPLY",r.materialId,applied.revision,r.id);
            db.setTransactionSuccessful();return applied;
        }finally{db.endTransaction();}
    }
    /** Explicit cancellation is allowed only if the movement has not been recorded. Keep the audit record. */
    public void cancelStagedStock(String requestId) {
        cancelStagedStock(null,requestId);
    }
    void cancelAuthorizedFixtureStock(String token,String requestId) {
        cancelStagedStock(ownerToken(token),requestId);
    }
    private void cancelStagedStock(String token,String requestId) {
        StockMath.validateRequestId(requestId);
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try {
            CashierJournal.Principal actor=authorizeCatalogWrite(db,token);
            StockRequest r=readRequest(db,"request_id=?",requestId);
            if(r==null||"APPLIED".equals(r.state))throw new IllegalStateException("Applied or unknown movement cannot be cancelled");
            if(previousMovement(db,r.id,r.materialId,r.catalogRevision,r.stockRevision,r.delta,r.reason)!=null)
                throw new IllegalStateException("Recorded movement cannot be cancelled");
            if("PENDING".equals(r.state)){
                resolveRequest(db,requestId,"CANCELLED");
                AdminJournal.append(db,actor,"STOCK_CANCEL",r.materialId,r.stockRevision,r.id);
            }
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    /** Legacy exact replay remains valid. New direct mutations cannot bypass a pending request. */
    public StockMath.Balance moveStock(String requestId,String id,long catalogRevision,long expectedStockRevision,long delta,String note) {
        validateMovement(requestId,catalogRevision,expectedStockRevision);
        String reason=StockMath.reason(note);
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();
        try {
            authorizeCatalogWrite(db,null);
            if(readRequest(db,"request_id=?",requestId)!=null)throw new IllegalStateException("Use staged movement recovery for this identity");
            StockMath.Balance prior=previousMovement(db,requestId,id,catalogRevision,expectedStockRevision,delta,reason);
            if(prior!=null){db.setTransactionSuccessful();return prior;}
            if(pendingStock(db,id)!=null)throw new IllegalStateException("Resolve the pending stock movement first");
            StockMath.Balance result=appendMovement(db,requestId,id,catalogRevision,expectedStockRevision,delta,reason);
            db.setTransactionSuccessful();return result;
        }finally{db.endTransaction();}
    }
    public static final class StockMovement {
        public final long revision, delta, before, after, createdMs;
        public final String reason, unit;
        StockMovement(long revision,long delta,long before,long after,long createdMs,String reason,String unit) {
            this.revision=revision; this.delta=delta; this.before=before; this.after=after; this.createdMs=createdMs; this.reason=reason; this.unit=unit;
        }
    }
    public List<StockMovement> stockHistory(String id,long beforeRevision,int limit) {
        if (beforeRevision<0 || limit<1 || limit>50) throw new IllegalArgumentException("Invalid history page.");
        SQLiteDatabase db=getReadableDatabase();
        if (read(db,id).kind!=CatalogEntry.Kind.MATERIAL) throw new IllegalArgumentException("Stock history is only available for materials.");
        List<StockMovement> result=new ArrayList<>();
        String selection=beforeRevision==0?"material_id=?":"material_id=? AND stock_revision<?";
        String[] args=beforeRevision==0?new String[]{id}:new String[]{id,Long.toString(beforeRevision)};
        try (Cursor c=db.query("stock_movements",new String[]{"stock_revision","delta","before_quantity","after_quantity","created_ms","reason","unit"},selection,args,null,null,"stock_revision DESC",Integer.toString(limit))) {
            while(c.moveToNext()) result.add(new StockMovement(c.getLong(0),c.getLong(1),c.getLong(2),c.getLong(3),c.getLong(4),c.getString(5),c.getString(6)));
        }
        return result;
    }
    public List<CatalogEntry> list(boolean includeArchived) {
        List<CatalogEntry> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query("catalog", null, includeArchived ? null : "archived=0", null, null, null, "kind,name COLLATE NOCASE,id")) {
            while (cursor.moveToNext()) result.add(entry(cursor));
        }
        return result;
    }
    public CatalogEntry get(String id) { return read(getReadableDatabase(), id); }
    private static CatalogEntry read(SQLiteDatabase db, String id) {
        try (Cursor cursor = db.query("catalog", null, "id=?", new String[]{id}, null, null, null)) {
            if (!cursor.moveToFirst()) throw new IllegalArgumentException("Catalog entry not found");
            return entry(cursor);
        }
    }
    private static CatalogEntry entry(Cursor c) {
        return new CatalogEntry(c.getString(c.getColumnIndexOrThrow("id")), CatalogEntry.Kind.valueOf(c.getString(c.getColumnIndexOrThrow("kind"))),
            c.getString(c.getColumnIndexOrThrow("name")), c.getString(c.getColumnIndexOrThrow("unit")), c.getLong(c.getColumnIndexOrThrow("centavos")),
            c.getLong(c.getColumnIndexOrThrow("revision")), c.getInt(c.getColumnIndexOrThrow("archived")) == 1);
    }
    private static ContentValues values(CatalogEntry entry) {
        ContentValues v = new ContentValues();
        v.put("id", entry.id); v.put("kind", entry.kind.name()); v.put("name", entry.name); v.put("unit", entry.unit);
        v.put("centavos", entry.centavos); v.put("revision", entry.revision); v.put("archived", entry.archived ? 1 : 0);
        return v;
    }
    private static void history(SQLiteDatabase db, CatalogEntry entry, String action) {
        ContentValues record = values(entry);
        record.put("action", action);
        db.insertOrThrow("catalog_history", null, record);
    }
}

