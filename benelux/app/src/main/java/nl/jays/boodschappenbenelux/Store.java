package nl.jays.boodschappenbenelux;

import android.content.*;
import android.database.*;
import android.database.sqlite.*;
import java.util.*;

final class Store extends SQLiteOpenHelper {
    static final int AUTO_DISCOUNT_VERSION=7;
    Store(Context c) { super(c, "benelux.db", null, 6); }
    @Override public void onCreate(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE products(barcode TEXT PRIMARY KEY,name TEXT NOT NULL,size TEXT DEFAULT '',image_url TEXT DEFAULT '')");
        d.execSQL("CREATE TABLE shopping(barcode TEXT PRIMARY KEY,quantity INTEGER NOT NULL DEFAULT 1,FOREIGN KEY(barcode) REFERENCES products(barcode))");
        d.execSQL("CREATE TABLE prices(id INTEGER PRIMARY KEY AUTOINCREMENT,barcode TEXT NOT NULL,store TEXT NOT NULL,cents INTEGER NOT NULL CHECK(cents>=0),observed INTEGER NOT NULL,source TEXT NOT NULL CHECK(source IN ('BON','HANDMATIG','ACTIE')),valid_until INTEGER,original_cents INTEGER,FOREIGN KEY(barcode) REFERENCES products(barcode))");
        receiptTables(d);
        d.execSQL("ALTER TABLE prices ADD COLUMN purchase_id TEXT");
        discountColumns(d);
        unitColumn(d);
    }
    private void receiptTables(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE IF NOT EXISTS purchases(id TEXT PRIMARY KEY,fingerprint TEXT NOT NULL UNIQUE,store TEXT NOT NULL,bought INTEGER NOT NULL,total_cents INTEGER,calculated_cents INTEGER NOT NULL,created INTEGER NOT NULL)");
        d.execSQL("CREATE TABLE IF NOT EXISTS receipt_items(receipt_id TEXT NOT NULL,line_id TEXT NOT NULL,label TEXT NOT NULL,quantity TEXT NOT NULL,unit_cents INTEGER NOT NULL,line_cents INTEGER NOT NULL,discount_cents INTEGER NOT NULL,type TEXT NOT NULL,barcode TEXT,PRIMARY KEY(receipt_id,line_id),FOREIGN KEY(receipt_id) REFERENCES purchases(id))");
    }
    private void discountColumns(SQLiteDatabase d){
        d.execSQL("ALTER TABLE receipt_items ADD COLUMN discount_manual INTEGER NOT NULL DEFAULT 0");
        d.execSQL("ALTER TABLE purchases ADD COLUMN discount_scan_version INTEGER NOT NULL DEFAULT 0");
    }
    private void unitColumn(SQLiteDatabase d){d.execSQL("ALTER TABLE receipt_items ADD COLUMN quantity_unit TEXT NOT NULL DEFAULT ''");}
    @Override public void onUpgrade(SQLiteDatabase d,int old,int next) {
        if(old<2)d.execSQL("ALTER TABLE products ADD COLUMN image_url TEXT DEFAULT ''");
        if(old<3){receiptTables(d);d.execSQL("ALTER TABLE prices ADD COLUMN purchase_id TEXT");}
        if(old<4)discountColumns(d);
        if(old<5)unitColumn(d);
        if(old<6)upgradeProductModel(d);
    }
    /** Old type errors must not hide an actual purchase after the product-only update. */
    private void upgradeProductModel(SQLiteDatabase d){
        try(Cursor exists=d.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name='purchases'",null)){if(!exists.moveToFirst())return;}
        ArrayList<String[]> fixes=new ArrayList<>();
        try(Cursor c=d.rawQuery("SELECT receipt_id,line_id,label,line_cents,barcode FROM receipt_items WHERE type=?",new String[]{ReceiptParser.DISCOUNT})){
            while(c.moveToNext())if(!ReceiptParser.isDiscountLabel(ReceiptParser.normalized(c.getString(2))))fixes.add(new String[]{c.getString(0),c.getString(1),c.getString(2),Long.toString(Math.abs(c.getLong(3))),c.isNull(4)?"":c.getString(4)});
        }
        Set<String> changed=new HashSet<>();
        for(String[] fix:fixes){
            ReceiptParser.Line l=new ReceiptParser.Line(fix[2],Integer.parseInt(fix[3]));
            ContentValues row=new ContentValues();row.put("type",ReceiptParser.PRODUCT);row.put("line_cents",l.cents);row.put("discount_cents",0);row.put("discount_manual",2);row.put("barcode",fix[4].isEmpty()?receiptBarcode(l):fix[4]);
            d.update("receipt_items",row,"receipt_id=? AND line_id=?",new String[]{fix[0],fix[1]});changed.add(fix[0]);
        }
        for(String id:changed){rebuildPurchasePrices(d,id);ContentValues pending=new ContentValues();pending.put("discount_scan_version",0);d.update("purchases",pending,"id=?",new String[]{id});}
    }
    void product(String barcode,String name,String size) {
        product(barcode,name,size,"");
    }
    void product(String barcode,String name,String size,String imageUrl) {
        ContentValues v=new ContentValues(); v.put("barcode",barcode); v.put("name",name); v.put("size",size);v.put("image_url",imageUrl);
        getWritableDatabase().insertWithOnConflict("products",null,v,SQLiteDatabase.CONFLICT_REPLACE);
    }
    String productImage(String barcode) {
        try(Cursor c=getReadableDatabase().rawQuery("SELECT image_url FROM products WHERE barcode=?",new String[]{barcode})){
            return c.moveToFirst()?c.getString(0):"";
        }
    }
    String productName(String barcode) {
        try(Cursor c=getReadableDatabase().rawQuery("SELECT name FROM products WHERE barcode=?",new String[]{barcode})) {
            return c.moveToFirst()?c.getString(0):null;
        }
    }
    void addShopping(String barcode) {
        SQLiteDatabase d=getWritableDatabase();
        d.beginTransaction();
        try { ContentValues increment=new ContentValues();
            try(Cursor c=d.rawQuery("SELECT quantity FROM shopping WHERE barcode=?",new String[]{barcode})) {
                if(c.moveToFirst()) { increment.put("quantity",c.getInt(0)+1);d.update("shopping",increment,"barcode=?",new String[]{barcode}); }
                else { increment.put("barcode",barcode);increment.put("quantity",1);d.insertOrThrow("shopping",null,increment); }
            } d.setTransactionSuccessful();
        } finally { d.endTransaction(); }
    }
    void removeShopping(String barcode) {
        getWritableDatabase().delete("shopping","barcode=?",new String[]{barcode});
    }
    void recordPrice(String barcode,String shop,int cents,String source,Long until,Integer original) { recordPriceAt(barcode,shop,cents,source,until,original,System.currentTimeMillis()); }
    void recordPriceAt(String barcode,String shop,int cents,String source,Long until,Integer original,long observed) {
        ContentValues v=new ContentValues();
        v.put("barcode",barcode); v.put("store",shop); v.put("cents",cents); v.put("source",source); v.put("observed",observed);
        if(until!=null)v.put("valid_until",until);
        if(original!=null)v.put("original_cents",original);
        getWritableDatabase().insertOrThrow("prices",null,v);
    }
    Cursor findProducts(String query) { return getReadableDatabase().rawQuery("SELECT barcode,name FROM products WHERE name LIKE ? ORDER BY name LIMIT 20",new String[]{"%"+query.replace("%","").replace("_","")+"%"}); }
    Cursor list() { return getReadableDatabase().rawQuery("SELECT shopping.barcode,products.name,shopping.quantity FROM shopping JOIN products USING(barcode) ORDER BY products.name",null); }
    Cursor prices(String barcode) { return getReadableDatabase().rawQuery("SELECT store,cents,source,observed,valid_until,original_cents FROM prices WHERE barcode=? ORDER BY store,observed DESC",new String[]{barcode}); }
    Cursor shops() { return getReadableDatabase().rawQuery("SELECT DISTINCT store FROM prices ORDER BY store",null); }
    Cursor allForShop(String shop) { return getReadableDatabase().rawQuery("SELECT shopping.barcode,products.name,shopping.quantity,(SELECT cents FROM prices p WHERE p.barcode=shopping.barcode AND p.store=? AND ((p.source='ACTIE' AND p.valid_until>=?) OR (p.source='HANDMATIG' AND p.observed>=?)) ORDER BY CASE WHEN p.source='ACTIE' THEN 0 ELSE 1 END,p.observed DESC LIMIT 1) AS cents FROM shopping JOIN products USING(barcode)",new String[]{shop,Long.toString(System.currentTimeMillis()),Long.toString(System.currentTimeMillis()-86400000L)}); }
    /** All receipt rows and their historic prices commit together, exactly once. */
    boolean savePurchase(ReceiptDraft draft,String fingerprint) {
        draft.validate();
        SQLiteDatabase d=getWritableDatabase();d.beginTransaction();
        try {
            try(Cursor c=d.rawQuery("SELECT id FROM purchases WHERE id=? OR fingerprint=?",new String[]{draft.id,fingerprint})){
                if(c.moveToFirst()){d.setTransactionSuccessful();return false;}
            }
            ContentValues p=new ContentValues();p.put("id",draft.id);p.put("fingerprint",fingerprint);p.put("store",draft.shop.trim());p.put("bought",ReceiptParser.dateMillis(draft.date));
            Integer receiptTotal=ReceiptParser.money(draft.totalText);if(receiptTotal!=null)p.put("total_cents",receiptTotal);p.put("calculated_cents",draft.total());p.put("created",System.currentTimeMillis());p.put("discount_scan_version",AUTO_DISCOUNT_VERSION);d.insertOrThrow("purchases",null,p);
            Map<String,java.math.BigDecimal> quantities=new LinkedHashMap<>();Map<String,Long> amounts=new LinkedHashMap<>();
            for(ReceiptParser.Line l:draft.lines){
                String barcode=l.barcode.trim();
                if(l.type.equals(ReceiptParser.PRODUCT)&&barcode.isEmpty())barcode="receipt-product:"+UUID.nameUUIDFromBytes(ReceiptParser.normalized(l.label).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                ContentValues v=new ContentValues();v.put("receipt_id",draft.id);v.put("line_id",l.id);v.put("label",l.label.trim());v.put("quantity",l.quantity);v.put("quantity_unit",l.quantityUnit);v.put("unit_cents",l.unitCents);v.put("line_cents",l.cents);v.put("discount_cents",l.discountCents);v.put("type",l.type);v.put("barcode",barcode);v.put("discount_manual",l.manualKind);d.insertOrThrow("receipt_items",null,v);
                if(l.type.equals(ReceiptParser.PRODUCT)){
                    ContentValues product=new ContentValues();product.put("barcode",barcode);product.put("name",l.label.trim());product.put("size","");product.put("image_url","");
                    // Never replace an existing product's name, size, image, or shopping list relation.
                    d.insertWithOnConflict("products",null,product,SQLiteDatabase.CONFLICT_IGNORE);
                    quantities.put(barcode,(quantities.containsKey(barcode)?quantities.get(barcode):java.math.BigDecimal.ZERO).add(new java.math.BigDecimal(l.quantity)));
                    amounts.put(barcode,(amounts.containsKey(barcode)?amounts.get(barcode):0L)+l.net());
                }
            }
            for(String barcode:quantities.keySet()){
                int unitNet=java.math.BigDecimal.valueOf(amounts.get(barcode)).divide(quantities.get(barcode),0,java.math.RoundingMode.HALF_UP).intValueExact();
                ContentValues price=new ContentValues();price.put("barcode",barcode);price.put("store",draft.shop.trim());price.put("cents",unitNet);price.put("source","BON");price.put("observed",ReceiptParser.dateMillis(draft.date));price.put("purchase_id",draft.id);d.insertOrThrow("prices",null,price);
            }
            d.setTransactionSuccessful();return true;
        }finally{d.endTransaction();}
    }
    /** Saved database rows are authoritative; the archive retains the original scan and photos. */
    void readPurchase(ReceiptDraft draft) {
        applyAutomaticDiscounts(draft);
        SQLiteDatabase d=getReadableDatabase();
        try(Cursor c=d.rawQuery("SELECT store,bought,total_cents FROM purchases WHERE id=?",new String[]{draft.id})){
            if(!c.moveToFirst())return;
            draft.shop=c.getString(0);
            draft.date=new java.text.SimpleDateFormat("dd-MM-yyyy",Locale.ROOT).format(new Date(c.getLong(1)));
            draft.totalText=c.isNull(2)?"":String.format(Locale.ROOT,"%.2f",c.getLong(2)/100.0);
        }
        Map<String,ReceiptParser.Line> original=new HashMap<>();
        for(ReceiptParser.Line l:draft.lines)original.put(l.id,l);
        ArrayList<ReceiptParser.Line> rows=new ArrayList<>();
        try(Cursor c=d.rawQuery("SELECT line_id,label,quantity,unit_cents,line_cents,discount_cents,type,barcode,quantity_unit,discount_manual FROM receipt_items WHERE receipt_id=? ORDER BY rowid",new String[]{draft.id})){
            while(c.moveToNext()){
                ReceiptParser.Line l=new ReceiptParser.Line(c.getString(1),c.getInt(4));
                l.id=c.getString(0);l.quantity=c.getString(2);l.unitCents=c.getInt(3);l.discountCents=c.getInt(5);l.type=c.getString(6);l.barcode=c.isNull(7)?"":c.getString(7);l.quantityUnit=c.getString(8);l.manualKind=c.getInt(9);
                ReceiptParser.Line old=original.get(l.id);
                if(old!=null&&old.type.equals(l.type)&&old.cents==l.cents){l.uncertain=old.uncertain;l.reason=old.reason;l.edited=old.edited;}
                else l.edited=true;
                rows.add(l);
            }
        }
        draft.lines.clear();draft.lines.addAll(rows);
    }

    /** Correct one saved classification and rebuild its dependent prices in one transaction. */
    void correctPurchaseLineType(String receiptId,String lineId,String nextType) {
        if(!Arrays.asList(ReceiptParser.PRODUCT,ReceiptParser.DISCOUNT,ReceiptParser.DEPOSIT,ReceiptParser.RETURN).contains(nextType))throw new IllegalArgumentException("Ongeldig regeltype");
        SQLiteDatabase d=getWritableDatabase();d.beginTransaction();
        try{
            String label,barcode,oldType;int cents,oldManual;
            try(Cursor c=d.rawQuery("SELECT label,barcode,type,line_cents,discount_manual FROM receipt_items WHERE receipt_id=? AND line_id=?",new String[]{receiptId,lineId})){
                if(!c.moveToFirst())throw new IllegalArgumentException("Bonregel niet gevonden");
                label=c.getString(0);barcode=c.isNull(1)?"":c.getString(1);oldType=c.getString(2);cents=c.getInt(3);oldManual=c.getInt(4);
            }
            if(oldType.equals(nextType)){d.setTransactionSuccessful();return;}
            if(ReceiptParser.PRODUCT.equals(nextType)&&barcode.isEmpty())barcode="receipt-product:"+UUID.nameUUIDFromBytes(ReceiptParser.normalized(label).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            ContentValues row=new ContentValues();row.put("type",nextType);row.put("line_cents",(ReceiptParser.DISCOUNT.equals(nextType)||ReceiptParser.RETURN.equals(nextType)?-1:1)*Math.abs(cents));row.put("discount_cents",0);row.put("barcode",barcode);row.put("discount_manual",oldManual==1?1:2);
            d.update("receipt_items",row,"receipt_id=? AND line_id=?",new String[]{receiptId,lineId});
            ContentValues pending=new ContentValues();pending.put("discount_scan_version",0);d.update("purchases",pending,"id=?",new String[]{receiptId});
            rebuildPurchasePrices(d,receiptId);
            d.setTransactionSuccessful();
        }finally{d.endTransaction();}
    }
    /** Set the original unit price while keeping the paid line amount unchanged. */
    void correctPurchaseLineOriginalPrice(String receiptId,String lineId,int originalUnitCents) {
        if(originalUnitCents<0||originalUnitCents>100000000)throw new IllegalArgumentException("Controleer de oorspronkelijke prijs");
        SQLiteDatabase d=getWritableDatabase();d.beginTransaction();
        try{
            java.math.BigDecimal quantity;long paid;
            try(Cursor c=d.rawQuery("SELECT quantity,line_cents,discount_cents,type FROM receipt_items WHERE receipt_id=? AND line_id=?",new String[]{receiptId,lineId})){
                if(!c.moveToFirst())throw new IllegalArgumentException("Bonregel niet gevonden");
                if(!ReceiptParser.PRODUCT.equals(c.getString(3)))throw new IllegalArgumentException("Kies eerst het regeltype Product");
                quantity=new java.math.BigDecimal(c.getString(0));paid=c.getLong(1)-c.getLong(2);
            }
            if(quantity.signum()<=0||paid<0)throw new IllegalArgumentException("Controleer het aantal en de betaalde prijs");
            long gross=quantity.multiply(java.math.BigDecimal.valueOf(originalUnitCents)).setScale(0,java.math.RoundingMode.HALF_UP).longValueExact();
            if(gross<paid)throw new IllegalArgumentException("De oorspronkelijke prijs mag niet lager zijn dan de betaalde prijs");
            if(gross>100000000)throw new IllegalArgumentException("Bedrag te groot");
            ContentValues row=new ContentValues();row.put("unit_cents",originalUnitCents);row.put("line_cents",gross);row.put("discount_cents",gross-paid);row.put("discount_manual",1);
            d.update("receipt_items",row,"receipt_id=? AND line_id=?",new String[]{receiptId,lineId});
            rebuildPurchasePrices(d,receiptId);
            d.setTransactionSuccessful();
        }finally{d.endTransaction();}
    }

    /** One-time upgrade from original OCR text; never changes the paid amount or manual overrides. */
    private void applyAutomaticDiscounts(ReceiptDraft archive){
        SQLiteDatabase d=getWritableDatabase();
        try(Cursor c=d.rawQuery("SELECT discount_scan_version FROM purchases WHERE id=?",new String[]{archive.id})){
            if(!c.moveToFirst()||c.getInt(0)>=AUTO_DISCOUNT_VERSION)return;
        }
        d.beginTransaction();
        try{
            boolean changed=reconcileRecognizedReceipt(d,archive.id,ReceiptParser.document(archive.raw),false);
            if(changed)rebuildPurchasePrices(d,archive.id);
            if(!needsPhotoRepair(archive.id))markChecked(d,archive.id);
            d.setTransactionSuccessful();
        }finally{d.endTransaction();}
    }

    List<String> automaticReceiptChecks(){
        List<String> ids=new ArrayList<>();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT id,discount_scan_version FROM purchases",null)){
            while(c.moveToNext())if(c.getInt(1)<AUTO_DISCOUNT_VERSION||needsPhotoRepair(c.getString(0)))ids.add(c.getString(0));
        }
        return ids;
    }

    boolean needsPhotoRepair(String id){
        String sql="SELECT p.total_cents,p.calculated_cents,p.discount_scan_version,EXISTS(SELECT 1 FROM receipt_items r WHERE r.receipt_id=p.id AND (r.discount_manual=0 OR (r.discount_manual=2 AND r.type='PRODUCT')) AND r.discount_cents=0),EXISTS(SELECT 1 FROM receipt_items r WHERE r.receipt_id=p.id AND r.type='PRODUCT') FROM purchases p WHERE p.id=?";
        try(Cursor c=getReadableDatabase().rawQuery(sql,new String[]{id})){
            return c.moveToFirst()&&!c.isNull(0)&&c.getLong(0)>=0&&c.getInt(3)!=0&&(c.getInt(2)<AUTO_DISCOUNT_VERSION||c.getInt(4)==0||c.getLong(0)!=c.getLong(1));
        }
    }
    private List<ReceiptReconciliation.Row> reconciliationRows(SQLiteDatabase d,String id){
        List<ReceiptReconciliation.Row> rows=new ArrayList<>();
        try(Cursor c=d.rawQuery("SELECT line_id,label,type,quantity,quantity_unit,unit_cents,line_cents,discount_cents,barcode,discount_manual FROM receipt_items WHERE receipt_id=? ORDER BY rowid",new String[]{id})){
            while(c.moveToNext()){
                ReceiptParser.Line l=new ReceiptParser.Line(c.getString(1),c.getInt(6));l.id=c.getString(0);l.type=c.getString(2);l.quantity=c.getString(3);l.quantityUnit=c.getString(4);l.unitCents=c.getInt(5);l.discountCents=c.getInt(7);l.barcode=c.isNull(8)?"":c.getString(8);
                rows.add(new ReceiptReconciliation.Row(l,c.getInt(9)));
            }
        }
        return rows;
    }
    private void markChecked(SQLiteDatabase d,String id){ContentValues v=new ContentValues();v.put("discount_scan_version",AUTO_DISCOUNT_VERSION);d.update("purchases",v,"id=?",new String[]{id});}
    private ContentValues recognizedValues(ReceiptParser.Line l,String barcode){
        ContentValues row=new ContentValues();row.put("label",l.label);row.put("type",l.type);row.put("barcode",barcode);row.put("quantity",l.quantity);row.put("quantity_unit",l.quantityUnit);row.put("unit_cents",l.unitCents);row.put("line_cents",l.cents);row.put("discount_cents",l.discountCents);return row;
    }
    private String receiptBarcode(ReceiptParser.Line l){return ReceiptParser.PRODUCT.equals(l.type)?"receipt-product:"+UUID.nameUUIDFromBytes(ReceiptParser.normalized(l.label).getBytes(java.nio.charset.StandardCharsets.UTF_8)):"";}
    private boolean reconcileRecognizedReceipt(SQLiteDatabase d,String id,ReceiptParser.Document parsed,boolean fromPhoto){
        long total;
        try(Cursor c=d.rawQuery("SELECT total_cents FROM purchases WHERE id=?",new String[]{id})){if(!c.moveToFirst()||c.isNull(0))return false;total=c.getLong(0);}
        ReceiptReconciliation.Plan plan=ReceiptReconciliation.plan(total,reconciliationRows(d,id),parsed);
        if(plan==null)return false;
        for(ReceiptReconciliation.Change change:plan.changes){
            String barcode=change.stored.line.barcode;if(barcode.isEmpty())barcode=receiptBarcode(change.recognized);
            d.update("receipt_items",recognizedValues(change.recognized,barcode),"receipt_id=? AND line_id=?",new String[]{id,change.stored.line.id});
        }
        for(ReceiptReconciliation.Row row:plan.removed)d.delete("receipt_items","receipt_id=? AND line_id=?",new String[]{id,row.line.id});
        if(fromPhoto||plan.changed())markChecked(d,id);
        return plan.changed();
    }
    boolean repairReceiptFromRecognizedText(String id,String raw){
        if(!needsPhotoRepair(id))return false;
        SQLiteDatabase d=getWritableDatabase();d.beginTransaction();
        try{
            boolean changed=reconcileRecognizedReceipt(d,id,ReceiptParser.document(raw),true);
            if(changed)rebuildPurchasePrices(d,id);
            d.setTransactionSuccessful();return changed;
        }finally{d.endTransaction();}
    }

    /** Fingerprint for rejecting a review that became stale while OCR was running. */
    String purchaseState(String id){
        StringBuilder s=new StringBuilder();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT total_cents,calculated_cents FROM purchases WHERE id=?",new String[]{id})){if(c.moveToFirst())s.append(c.getString(0)).append(':').append(c.getString(1));}
        for(ReceiptReconciliation.Row r:reconciliationRows(getReadableDatabase(),id)){ReceiptParser.Line l=r.line;s.append('|').append(l.id).append(':').append(l.label).append(':').append(l.type).append(':').append(l.quantity).append(':').append(l.quantityUnit).append(':').append(l.unitCents).append(':').append(l.cents).append(':').append(l.discountCents).append(':').append(r.manual);}
        return s.toString();
    }
    /** Explicitly accepted photo review; keeps the same receipt, images and other purchases. */
    void acceptRecognizedReceipt(String id,String raw,String expectedState){
        ReceiptParser.Document parsed=ReceiptParser.document(raw);SQLiteDatabase d=getWritableDatabase();d.beginTransaction();
        try{
            if(!purchaseState(id).equals(expectedState))throw new IllegalStateException("De bon is ondertussen gewijzigd. Lees de bon opnieuw.");
            long total=0;boolean product=false;for(ReceiptParser.Line l:parsed.lines){total+=l.net();product|=ReceiptParser.PRODUCT.equals(l.type);}
            if(!product||parsed.totalCents==null||total!=parsed.totalCents)throw new IllegalArgumentException("Herkende regels sluiten niet aan op het bontotaal");
            try(Cursor c=d.rawQuery("SELECT total_cents FROM purchases WHERE id=?",new String[]{id})){if(!c.moveToFirst()||c.isNull(0)||c.getLong(0)!=total)throw new IllegalArgumentException("Het herkende totaal wijkt af van de opgeslagen bon");}
            Map<String,ReceiptParser.Line> old=new HashMap<>();Set<String> duplicates=new HashSet<>();
            for(ReceiptReconciliation.Row row:reconciliationRows(d,id)){String key=ReceiptParser.normalized(row.line.label);if(old.put(key,row.line)!=null)duplicates.add(key);}
            d.delete("receipt_items","receipt_id=?",new String[]{id});
            Set<String> reused=new HashSet<>();
            for(ReceiptParser.Line l:parsed.lines){String key=ReceiptParser.normalized(l.label);ReceiptParser.Line prior=duplicates.contains(key)||!reused.add(key)?null:old.get(key);String barcode=prior==null||prior.barcode.isEmpty()?receiptBarcode(l):prior.barcode;
                ContentValues row=recognizedValues(l,barcode);row.put("receipt_id",id);row.put("line_id",prior==null?UUID.randomUUID().toString():prior.id);row.put("discount_manual",0);d.insertOrThrow("receipt_items",null,row);
            }
            rebuildPurchasePrices(d,id);markChecked(d,id);d.setTransactionSuccessful();
        }finally{d.endTransaction();}
    }

    /** Call only inside the same transaction that changes a receipt line. */
    private void rebuildPurchasePrices(SQLiteDatabase d,String receiptId) {
            String shop;long bought;
            try(Cursor c=d.rawQuery("SELECT store,bought FROM purchases WHERE id=?",new String[]{receiptId})){
                if(!c.moveToFirst())throw new IllegalArgumentException("Bon niet gevonden");shop=c.getString(0);bought=c.getLong(1);
            }
            Map<String,java.math.BigDecimal> quantities=new LinkedHashMap<>();Map<String,Long> amounts=new LinkedHashMap<>();
            long total=0;
            try(Cursor c=d.rawQuery("SELECT label,barcode,quantity,line_cents,discount_cents,type FROM receipt_items WHERE receipt_id=?",new String[]{receiptId})){
                while(c.moveToNext()){
                    long net=c.getLong(3)-c.getLong(4);total+=net;
                    if(!ReceiptParser.PRODUCT.equals(c.getString(5)))continue;
                    String code=c.getString(1);
                    ContentValues product=new ContentValues();product.put("barcode",code);product.put("name",c.getString(0));
                    d.insertWithOnConflict("products",null,product,SQLiteDatabase.CONFLICT_IGNORE);
                    quantities.put(code,(quantities.containsKey(code)?quantities.get(code):java.math.BigDecimal.ZERO).add(new java.math.BigDecimal(c.getString(2))));
                    amounts.put(code,(amounts.containsKey(code)?amounts.get(code):0L)+net);
                }
            }
            d.delete("prices","purchase_id=?",new String[]{receiptId});
            for(String code:quantities.keySet()){
                int unit=java.math.BigDecimal.valueOf(amounts.get(code)).divide(quantities.get(code),0,java.math.RoundingMode.HALF_UP).intValueExact();
                ContentValues price=new ContentValues();price.put("barcode",code);price.put("store",shop);price.put("cents",unit);price.put("source","BON");price.put("observed",bought);price.put("purchase_id",receiptId);d.insertOrThrow("prices",null,price);
            }
            ContentValues purchase=new ContentValues();purchase.put("calculated_cents",total);d.update("purchases",purchase,"id=?",new String[]{receiptId});
    }
    /** Delete only this receipt's observations; shared products and manual prices remain. */
    boolean deletePurchase(String id){
        if(id==null||!id.matches("[a-fA-F0-9-]{36}"))throw new IllegalArgumentException("Ongeldige bon");
        SQLiteDatabase d=getWritableDatabase();d.beginTransaction();
        try{
            boolean exists;try(Cursor c=d.rawQuery("SELECT 1 FROM purchases WHERE id=?",new String[]{id})){exists=c.moveToFirst();}
            if(!exists){d.setTransactionSuccessful();return false;}
            d.delete("prices","purchase_id=?",new String[]{id});
            d.delete("receipt_items","receipt_id=?",new String[]{id});
            d.delete("purchases","id=?",new String[]{id});
            d.setTransactionSuccessful();return true;
        }finally{d.endTransaction();}
    }
    boolean hasPurchase(String id){try(Cursor c=getReadableDatabase().rawQuery("SELECT 1 FROM purchases WHERE id=?",new String[]{id})){return c.moveToFirst();}}
    Cursor purchases(){return getReadableDatabase().rawQuery("SELECT id,store,bought,calculated_cents,total_cents FROM purchases ORDER BY created DESC",null);}

}



