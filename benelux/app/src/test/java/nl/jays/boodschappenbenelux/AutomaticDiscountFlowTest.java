package nl.jays.boodschappenbenelux;
import static org.junit.Assert.*;
import android.app.Application;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.widget.Button;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class) @Config(sdk=28)
public class AutomaticDiscountFlowTest {
 Application app;Store db;ReceiptFiles files;
 @Before public void setup(){app=RuntimeEnvironment.getApplication();app.deleteDatabase("benelux.db");db=new Store(app);files=new ReceiptFiles(app);files.clear();}
 @After public void close(){db.close();}
 private ReceiptDraft recognized(){ReceiptDraft d=new ReceiptDraft();ReceiptDraft.Page p=new ReceiptDraft.Page();p.file=java.util.UUID.randomUUID()+".jpg";p.done=true;p.text="Lidl\n30-10-2026\nBroccoli 0,99\nKorting 0,35\nTotaal 0,64";d.pages.add(p);d.recognize();return d;}
 private ReceiptDraft legacySaved()throws Exception{
  ReceiptDraft d=new ReceiptDraft();d.shop="Lidl";d.date="30-10-2026";d.totalText="0.64";d.raw="Lidl\n30-10-2026\nBroccoli 0,64\nNormale prijs 0,99\nTotaal 0,64";d.lines.add(new ReceiptParser.Line("Broccoli",64));files.archive(d);db.savePurchase(d,d.id);
  db.getWritableDatabase().execSQL("UPDATE purchases SET discount_scan_version=0 WHERE id=?",new Object[]{d.id});return d;
 }
 @Test public void scanRecognizesSavesAndDisplaysDiscountWithoutTypingAnyPrice()throws Exception{
  ReceiptDraft d=recognized();assertEquals(1,d.lines.size());assertEquals(35,d.lines.get(0).discountCents);files.save(d);
  ActivityController<ReceiptActivity> review=Robolectric.buildActivity(ReceiptActivity.class).setup();
  try{Button save=review.get().findViewById(android.R.id.content).findViewWithTag("saveAll");assertTrue(save.isEnabled());save.performClick();assertTrue(review.get().isFinishing());}finally{review.pause().stop().destroy();}
  CatalogRepository.Offer offer=new CatalogRepository(db).products("Broccoli","").get(0).offers.get(0);assertTrue(offer.hasDiscount());assertEquals(Integer.valueOf(99),offer.originalCents);assertEquals(64,offer.cents);assertEquals(35,offer.discountTotalCents);
 }
 @Test public void readingLegacyReceiptAddsKnownDiscountAutomaticallyOnce()throws Exception{
  ReceiptDraft d=legacySaved();assertEquals(0,new CatalogRepository(db).products("","").get(0).offers.get(0).discountTotalCents);
  ReceiptDraft loaded=files.purchase(d.id);assertEquals(35,loaded.lines.get(0).discountCents);assertEquals(64,loaded.total());assertEquals(35,files.purchase(d.id).lines.get(0).discountCents);
  assertEquals(1,new CatalogRepository(db).products("","").get(0).offers.size());
 }
 @Test public void automaticCorrectionKeepsManualDiscountChoice()throws Exception{
  ReceiptDraft d=legacySaved();db.correctPurchaseLineOriginalPrice(d.id,d.lines.get(0).id,89);ReceiptDraft loaded=files.purchase(d.id);assertEquals(25,loaded.lines.get(0).discountCents);assertEquals(64,loaded.total());
 }
 @Test public void removingDiscountManuallyIsAlsoProtected()throws Exception{
  ReceiptDraft d=legacySaved();files.purchase(d.id);db.correctPurchaseLineOriginalPrice(d.id,d.lines.get(0).id,64);
  db.getWritableDatabase().execSQL("UPDATE purchases SET discount_scan_version=0 WHERE id=?",new Object[]{d.id});assertEquals(0,files.purchase(d.id).lines.get(0).discountCents);
 }
 @Test public void addingPhotoPartDoesNotOverwriteManualReviewCorrection(){
  ReceiptDraft d=recognized();d.lines.get(0).discountCents=20;d.lines.get(0).edited=true;
  ReceiptDraft.Page next=new ReceiptDraft.Page();next.done=true;next.text="Melk 1,29";d.pages.add(next);d.recognize();assertEquals(20,d.lines.get(0).discountCents);assertEquals(2,d.lines.size());
 }
 @Test public void discountOnSecondPhotoPartUpdatesExistingProductAutomatically(){
  ReceiptDraft d=new ReceiptDraft();ReceiptDraft.Page p=new ReceiptDraft.Page();p.done=true;p.text="Broccoli 0,99";d.pages.add(p);d.recognize();
  ReceiptDraft.Page next=new ReceiptDraft.Page();next.done=true;next.text="Korting Broccoli -0,35";d.pages.add(next);d.recognize();assertEquals(1,d.lines.size());assertEquals(35,d.lines.get(0).discountCents);
 }
 @Test public void versionThreeDatabaseMigratesWithoutLosingRows(){
  db.close();app.deleteDatabase("benelux.db");SQLiteDatabase old=app.openOrCreateDatabase("benelux.db",0,null);
  old.execSQL("CREATE TABLE purchases(id TEXT PRIMARY KEY,fingerprint TEXT,store TEXT,bought INTEGER,total_cents INTEGER,calculated_cents INTEGER,created INTEGER)");
  old.execSQL("CREATE TABLE receipt_items(receipt_id TEXT,line_id TEXT,label TEXT,quantity TEXT,unit_cents INTEGER,line_cents INTEGER,discount_cents INTEGER,type TEXT,barcode TEXT)");
  old.execSQL("INSERT INTO purchases VALUES('old','fingerprint','Lidl',1,64,64,1)");old.execSQL("INSERT INTO receipt_items VALUES('old','line','Broccoli','1',64,64,0,'PRODUCT','code')");old.setVersion(3);old.close();
  db=new Store(app);try(Cursor c=db.getReadableDatabase().rawQuery("SELECT label,discount_manual FROM receipt_items",null)){assertTrue(c.moveToFirst());assertEquals("Broccoli",c.getString(0));assertEquals(0,c.getInt(1));}
  assertEquals(6,db.getReadableDatabase().getVersion());
 }
 @Test public void backgroundOverviewCheckUpdatesLegacyDiscountWithoutOpeningReceipt()throws Exception{
  ReceiptDraft d=legacySaved();assertEquals(1,files.checkAutomaticDiscounts());assertEquals(0,files.checkAutomaticDiscounts());
  CatalogRepository.Offer offer=new CatalogRepository(db).products("","").get(0).offers.get(0);assertTrue(offer.hasDiscount());assertEquals(64,offer.cents);assertEquals(35,offer.discountTotalCents);
 }
}

