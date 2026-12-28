package nl.jays.boodschappenbenelux;

import android.content.*;
import android.database.*;
import android.database.sqlite.*;
import java.util.*;

final class Store extends SQLiteOpenHelper {
    static final int AUTO_DISCOUNT_VERSION=4;
    Store(Context c) { super(c, "benelux.db", null, 5); }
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
                ContentValues v=new ContentValues();v.put("receipt_id",draft.id);v.put("line_id",l.id);v.put("label",l.label.trim());v.put("quantity",l.quantity);v.put("quantity_unit",l.quantityUnit);v.put("unit_cents",l.unitCents);v.put("line_cents",l.cents);v.put("discount_cents",l.discountCents);v.put("type",l.type);v.put("barcode",barcode);v.put("discount_manual",l.edited?1:0);d.insertOrThrow("receipt_items",null,v);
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
        try(Cursor c=d.rawQuery("SELECT line_id,label,quantity,unit_cents,line_cents,discount_cents,type,barcode,quantity_unit FROM receipt_items WHERE receipt_id=? ORDER BY rowid",new String[]{draft.id})){
            while(c.moveToNext()){
                ReceiptParser.Line l=new ReceiptParser.Line(c.getString(1),c.getInt(4));
                l.id=c.getString(0);l.quantity=c.getString(2);l.unitCents=c.getInt(3);l.discountCents=c.getInt(5);l.type=c.getString(6);l.barcode=c.isNull(7)?"":c.getString(7);l.quantityUnit=c.getString(8);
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
            String label,barcode,oldType;int cents;
            try(Cursor c=d.rawQuery("SELECT label,barcode,type,line_cents FROM receipt_items WHERE receipt_id=? AND line_id=?",new String[]{receiptId,lineId})){
                if(!c.moveToFirst())throw new IllegalArgumentException("Bonregel niet gevonden");
                label=c.getString(0);barcode=c.isNull(1)?"":c.getString(1);oldType=c.getString(2);cents=c.getInt(3);
            }
            if(oldType.equals(nextType)){d.setTransactionSuccessful();return;}
            if(ReceiptParser.PRODUCT.equals(nextType)&&barcode.isEmpty())barcode="receipt-product:"+UUID.nameUUIDFromBytes(ReceiptParser.normalized(label).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            ContentValues row=new ContentValues();row.put("type",nextType);row.put("line_cents",(ReceiptParser.DISCOUNT.equals(nextType)||ReceiptParser.RETURN.equals(nextType)?-1:1)*Math.abs(cents));row.put("discount_cents",0);row.put("barcode",barcode);row.put("discount_manual",1);
            d.update("receipt_items",row,"receipt_id=? AND line_id=?",new String[]{receiptId,lineId});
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
        ReceiptParser.Document parsed=ReceiptParser.document(archive.raw);
        Map<String,ReceiptParser.Line> candidates=new HashMap<>();Set<String> ambiguous=new HashSet<>();
        for(ReceiptParser.Line l:parsed.lines)if(ReceiptParser.PRODUCT.equals(l.type)){
            String key=ReceiptParser.normalized(l.label);
            if(candidates.containsKey(key))ambiguous.add(key);else candidates.put(key,l);
        }
        Map<String,ReceiptParser.Line> original=new HashMap<>();for(ReceiptParser.Line l:archive.lines)original.put(l.id,l);
        d.beginTransaction();
        try{
            boolean changed=restoreMisclassifiedReceipt(d,archive.id,parsed);
            try(Cursor c=d.rawQuery("SELECT line_id,label,quantity,line_cents,discount_cents,discount_manual,type FROM receipt_items WHERE receipt_id=?",new String[]{archive.id})){
                while(c.moveToNext()){
                    if(!ReceiptParser.PRODUCT.equals(c.getString(6))||c.getInt(5)!=0||c.getInt(4)!=0)continue;
                    String key=ReceiptParser.normalized(c.getString(1));ReceiptParser.Line inferred=candidates.get(key),old=original.get(c.getString(0));
                    if(inferred==null||ambiguous.contains(key)||inferred.discountCents<=0)continue;
                    // A legacy user may already have removed a discount before override markers existed.
                    if(old!=null&&(old.edited||old.discountCents>0))continue;
                    if(new java.math.BigDecimal(c.getString(2)).compareTo(new java.math.BigDecimal(inferred.quantity))!=0||inferred.net()!=c.getLong(3))continue;
                    ContentValues row=new ContentValues();row.put("line_cents",inferred.cents);row.put("unit_cents",inferred.unitCents);row.put("discount_cents",inferred.discountCents);row.put("quantity_unit",inferred.quantityUnit);
                    d.update("receipt_items",row,"receipt_id=? AND line_id=?",new String[]{archive.id,c.getString(0)});changed=true;
                }
            }
            if(changed)rebuildPurchasePrices(d,archive.id);
            if(!needsPhotoRepair(archive.id)){
                ContentValues checked=new ContentValues();checked.put("discount_scan_version",AUTO_DISCOUNT_VERSION);d.update("purchases",checked,"id=?",new String[]{archive.id});
            }
            d.setTransactionSuccessful();
        }finally{d.endTransaction();}
    }

    /** A check marker never makes an internally inconsistent receipt valid. */
    List<String> automaticReceiptChecks(){
        List<String> ids=new ArrayList<>();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT id,discount_scan_version FROM purchases",null)){
            while(c.moveToNext())if(c.getInt(1)<AUTO_DISCOUNT_VERSION||needsPhotoRepair(c.getString(0)))ids.add(c.getString(0));
        }
        return ids;
    }

    boolean needsPhotoRepair(String id){
        try(Cursor c=getReadableDatabase().rawQuery("SELECT p.total_cents,p.calculated_cents,p.discount_scan_version,r.type,r.line_cents,r.discount_cents,r.discount_manual,(SELECT COUNT(*) FROM receipt_items WHERE receipt_id=p.id) FROM purchases p JOIN receipt_items r ON r.receipt_id=p.id WHERE p.id=?",new String[]{id})){
            return c.moveToFirst()&&!c.isNull(0)&&c.getLong(0)>0&&c.getLong(1)<0&&ReceiptParser.DISCOUNT.equals(c.getString(3))&&c.getLong(4)==-c.getLong(0)&&c.getInt(5)==0&&c.getInt(6)==0&&c.getInt(7)==1;
        }
    }
    private boolean restoreMisclassifiedReceipt(SQLiteDatabase d,String id,ReceiptParser.Document parsed){
        if(!needsPhotoRepair(id)||parsed.lines.size()!=1||parsed.totalCents==null)return false;
        ReceiptParser.Line inferred=parsed.lines.get(0);
        if(!ReceiptParser.PRODUCT.equals(inferred.type)||inferred.discountCents<=0||inferred.net()!=parsed.totalCents)return false;
        String lineId,label;long receiptTotal;
        try(Cursor c=d.rawQuery("SELECT r.line_id,r.label,p.total_cents FROM receipt_items r JOIN purchases p ON p.id=r.receipt_id WHERE p.id=?",new String[]{id})){
            if(!c.moveToFirst())return false;lineId=c.getString(0);label=c.getString(1);receiptTotal=c.getLong(2);
        }
        if(inferred.net()!=receiptTotal||!ReceiptParser.normalized(label).equals(ReceiptParser.normalized(inferred.label)))return false;
        String barcode="receipt-product:"+UUID.nameUUIDFromBytes(ReceiptParser.normalized(label).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        ContentValues row=new ContentValues();row.put("type",ReceiptParser.PRODUCT);row.put("barcode",barcode);row.put("quantity",inferred.quantity);row.put("quantity_unit",inferred.quantityUnit);row.put("unit_cents",inferred.unitCents);row.put("line_cents",inferred.cents);row.put("discount_cents",inferred.discountCents);row.put("discount_manual",0);
        d.update("receipt_items",row,"receipt_id=? AND line_id=?",new String[]{id,lineId});return true;
    }
    boolean repairReceiptFromRecognizedText(String id,String raw){
        ReceiptParser.Document parsed=ReceiptParser.document(raw);SQLiteDatabase d=getWritableDatabase();d.beginTransaction();
        try{
            boolean repaired=restoreMisclassifiedReceipt(d,id,parsed);
            if(repaired){rebuildPurchasePrices(d,id);ContentValues checked=new ContentValues();checked.put("discount_scan_version",AUTO_DISCOUNT_VERSION);d.update("purchases",checked,"id=?",new String[]{id});}
            d.setTransactionSuccessful();return repaired;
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
    boolean hasPurchase(String id){try(Cursor c=getReadableDatabase().rawQuery("SELECT 1 FROM purchases WHERE id=?",new String[]{id})){return c.moveToFirst();}}
    Cursor purchases(){return getReadableDatabase().rawQuery("SELECT id,store,bought,calculated_cents,total_cents FROM purchases ORDER BY created DESC",null);}

}

