package nl.jays.boodschappenbenelux;

import static org.junit.Assert.*;
import android.app.Application;
import android.database.Cursor;
import android.database.sqlite.*;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;

/** Sanitized fixture: item, weight, discount and totals only; no payment identifiers or photo. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk=28, qualifiers="w360dp-h720dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class WeightedLidlReceiptTest {
 static final String NORMAL="Lidl\nOMSCHRIJVING\nBroccoli 1,48 B\n0,644 kg x 2,30 EUR/kg\nLidl Plus korting -0,84\nAantal 1 art.\nTotaal 0,64\nBankpas 0,64\nKopie Kaarthouder\nBedr.Excl BTW Bedr.Incl\nB 9 0,59 0,05 0,64\nJouw totale besparing is\n0,84 EUR\nWaarvan je met Lidl Plus\n0,84 EUR hebt bespaard";
 static final String COLUMNS="Lidl\nOMSCHRIJVING\nBroccoli\n0,644 kg x 2,30 EUR/kg\nLidl Plus korting -0,84\nEUR\n1,48 B\nAantal 1 art.\nTotaal 0,64\nBankpas 0,64\nJouw totale besparing is\n0,84 EUR";
 Application app;Store db;ReceiptFiles files;
 @Before public void setup(){app=RuntimeEnvironment.getApplication();app.deleteDatabase("benelux.db");db=new Store(app);files=new ReceiptFiles(app);files.clear();}
 @After public void close(){db.close();}
 private void assertBroccoli(ReceiptParser.Document doc){
  assertEquals(1,doc.lines.size());ReceiptParser.Line l=doc.lines.get(0);assertEquals("Broccoli",l.label);assertEquals(ReceiptParser.PRODUCT,l.type);assertEquals("0.644",l.quantity);assertEquals("kg",l.quantityUnit);assertEquals(230,l.unitCents);assertEquals(148,l.cents);assertEquals(84,l.discountCents);assertEquals(64,l.net());assertEquals(Integer.valueOf(64),doc.totalCents);
 }
 private ReceiptDraft broken(String raw)throws Exception{
  ReceiptDraft d=new ReceiptDraft();d.shop="Lidl";d.date="30-10-2026";d.totalText="0.64";d.raw=raw;ReceiptParser.Line l=new ReceiptParser.Line("Broccoli",-64);l.type=ReceiptParser.DISCOUNT;d.lines.add(l);files.archive(d);db.savePurchase(d,d.id);
  db.getWritableDatabase().execSQL("UPDATE purchases SET discount_scan_version=1 WHERE id=?",new Object[]{d.id});return d;
 }
 private String incomplete(){return "Lidl\nBroccoli\nLidl Plus korting 0,64\nTotaal 0,64";}
 @Test public void actualWeightedReceiptExcludesPaymentTaxAndSavings(){assertBroccoli(ReceiptParser.document(NORMAL));}
 @Test public void splitColumnsWithPriceAfterDiscountAreRecognized(){assertBroccoli(ReceiptParser.document(COLUMNS));}
 @Test public void splitNameThenPriceThenWeightIsRecognized(){assertBroccoli(ReceiptParser.document("Lidl\nBroccoli\n1,48 B\n0,644 kg x 2,30 EUR/kg\nLidl Plus korting -0,84\nTotaal 0,64"));}
 @Test public void weightAndUnitPriceRecoverGrossWhenRightColumnIsMissing(){assertBroccoli(ReceiptParser.document("Lidl\nBroccoli\n0,644 kg x 2,30 EUR/kg\nLidl Plus korting -0,84\nTotaal 0,64"));}
 @Test public void quantityForNextProductDoesNotOverwritePreviousProduct(){
  java.util.List<ReceiptParser.Line> rows=ReceiptParser.parse("Boter 1,00\nBroccoli\n0,644 kg x 2,30 EUR/kg\nLidl Plus korting -0,84");assertEquals(2,rows.size());assertEquals("1",rows.get(0).quantity);assertEquals(64,rows.get(1).net());
 }
 @Test public void storedMisclassifiedRowIsRestoredAutomaticallyFromCompleteText()throws Exception{
  ReceiptDraft d=broken(COLUMNS);ReceiptDraft loaded=files.purchase(d.id);assertEquals(ReceiptParser.PRODUCT,loaded.lines.get(0).type);assertEquals("0.644",loaded.lines.get(0).quantity);assertEquals("kg",loaded.lines.get(0).quantityUnit);assertEquals(148,loaded.lines.get(0).cents);assertEquals(84,loaded.lines.get(0).discountCents);assertEquals(64,loaded.total());assertFalse(db.needsPhotoRepair(d.id));
  assertEquals(1,new CatalogRepository(db).products("","").size());
 }
 @Test public void incompleteOldTextKeepsReceiptEligibleForPhotoOcr()throws Exception{
  ReceiptDraft d=broken(incomplete());files.purchase(d.id);assertTrue(db.needsPhotoRepair(d.id));assertTrue(new CatalogRepository(db).products("","").isEmpty());
 }
 @Test public void recognizedOriginalPhotoRepairsSamePurchaseWithoutDuplicates()throws Exception{
  ReceiptDraft d=broken(incomplete());assertTrue(db.repairReceiptFromRecognizedText(d.id,COLUMNS));assertFalse(db.repairReceiptFromRecognizedText(d.id,COLUMNS));ReceiptDraft loaded=files.purchase(d.id);assertEquals(84,loaded.lines.get(0).discountCents);assertEquals(64,loaded.total());
  try(Cursor c=db.purchases()){assertTrue(c.moveToFirst());assertEquals(d.id,c.getString(0));assertEquals(64,c.getLong(3));assertEquals(64,c.getLong(4));assertFalse(c.moveToNext());}
 }
 @Test public void differentReceiptTotalCannotRewriteSavedPurchase()throws Exception{
  ReceiptDraft d=broken(incomplete());assertFalse(db.repairReceiptFromRecognizedText(d.id,COLUMNS.replace("Totaal 0,64","Totaal 0,80")));assertTrue(db.needsPhotoRepair(d.id));
 }
 @Test public void rollbackKeepsBrokenReceiptIntactIfPriceWriteFails()throws Exception{
  ReceiptDraft d=broken(incomplete());db.getWritableDatabase().execSQL("CREATE TRIGGER reject_photo_repair BEFORE INSERT ON prices BEGIN SELECT RAISE(ABORT,'test'); END");
  try{db.repairReceiptFromRecognizedText(d.id,COLUMNS);fail();}catch(SQLiteException expected){}
  assertTrue(db.needsPhotoRepair(d.id));try(Cursor c=db.getReadableDatabase().rawQuery("SELECT type,line_cents FROM receipt_items WHERE receipt_id=?",new String[]{d.id})){assertTrue(c.moveToFirst());assertEquals(ReceiptParser.DISCOUNT,c.getString(0));assertEquals(-64,c.getInt(1));}
 }
 @Test public void manualCorrectionAfterRecoveryIsNotReplacedByReprocessing()throws Exception{
  ReceiptDraft d=broken(COLUMNS);files.purchase(d.id);db.correctPurchaseLineOriginalPrice(d.id,d.lines.get(0).id,200);assertEquals(65,files.purchase(d.id).lines.get(0).discountCents);assertFalse(db.repairReceiptFromRecognizedText(d.id,COLUMNS));assertEquals(65,files.purchase(d.id).lines.get(0).discountCents);
 }
 @Test public void versionFourMigrationKeepsManualMarkerAndAddsUnit(){
  db.close();app.deleteDatabase("benelux.db");SQLiteDatabase old=app.openOrCreateDatabase("benelux.db",0,null);old.execSQL("CREATE TABLE receipt_items(label TEXT,quantity TEXT,discount_manual INTEGER)");old.execSQL("INSERT INTO receipt_items VALUES('Broccoli','0.644',1)");old.setVersion(4);old.close();db=new Store(app);
  try(Cursor c=db.getReadableDatabase().rawQuery("SELECT label,quantity,discount_manual,quantity_unit FROM receipt_items",null)){assertTrue(c.moveToFirst());assertEquals("Broccoli",c.getString(0));assertEquals("0.644",c.getString(1));assertEquals(1,c.getInt(2));assertEquals("",c.getString(3));}assertEquals(5,db.getReadableDatabase().getVersion());
 }
 @Test public void weightedOverviewShowsExactReceiptPricesAndDiscount()throws Exception{
  ReceiptDraft d=broken(COLUMNS);files.purchase(d.id);CatalogRepository.Offer offer=new CatalogRepository(db).products("Broccoli","").get(0).offers.get(0);
  assertTrue(offer.measured);assertEquals(148,offer.lineOriginalCents);assertEquals(64,offer.linePaidCents);assertEquals(99,offer.cents);assertEquals("kg",offer.quantityUnit);
  ActivityController<ReceiptActivity> review=Robolectric.buildActivity(ReceiptActivity.class,new android.content.Intent(app,ReceiptActivity.class).putExtra("purchaseId",d.id)).setup();
  try{View root=review.get().findViewById(android.R.id.content);EditText quantity=root.findViewWithTag("quantity:"+d.lines.get(0).id),unit=root.findViewWithTag("unit:"+d.lines.get(0).id);assertEquals("Hoeveelheid (kg)",quantity.getContentDescription().toString());assertEquals("Oorspronkelijke prijs per kg €",unit.getContentDescription().toString());assertEquals("2.30",unit.getText().toString());}finally{review.pause().stop().destroy();}
  ActivityController<MainActivity> home=Robolectric.buildActivity(MainActivity.class).setup();
  try{
   String key=d.id+":"+offer.barcode;
   for(String tab:new String[]{"Producten","Vergelijken"}){
    home.get().findViewById(android.R.id.content).findViewWithTag("nav:"+tab).performClick();View root=home.get().findViewById(android.R.id.content);
    assertEquals("€ 1,48",((TextView)root.findViewWithTag("originalPrice:"+key)).getText().toString());assertEquals("€ 0,64",((TextView)root.findViewWithTag("paidPrice:"+key)).getText().toString());assertEquals("Korting € 0,84",((TextView)root.findViewWithTag("discount:"+key)).getText().toString());
    root.measure(View.MeasureSpec.makeMeasureSpec(360,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(720,View.MeasureSpec.EXACTLY));root.layout(0,0,360,720);Bitmap image=Bitmap.createBitmap(360,720,Bitmap.Config.ARGB_8888);root.draw(new Canvas(image));File folder=new File("build/receipt-qa");assertTrue(folder.isDirectory()||folder.mkdirs());try(FileOutputStream out=new FileOutputStream(new File(folder,"weighted-"+tab+".png"))){image.compress(Bitmap.CompressFormat.PNG,100,out);}image.recycle();
   }
  }finally{home.pause().stop().destroy();}
 }
 @Test public void commonLidlOcrBracketDoesNotBreakDiscountLink(){assertBroccoli(ReceiptParser.document(COLUMNS.replace("Lidl Plus korting","Lid] Plus korting")));}
 @Test public void versionThreeCheckedReceiptStillGetsAnotherAutomaticCheck()throws Exception{
  ReceiptDraft d=broken(incomplete());db.getWritableDatabase().execSQL("UPDATE purchases SET discount_scan_version=3 WHERE id=?",new Object[]{d.id});
  assertTrue(db.automaticReceiptChecks().contains(d.id));assertTrue(db.needsPhotoRepair(d.id));
  assertTrue(db.repairReceiptFromRecognizedText(d.id,COLUMNS));assertEquals(1,new CatalogRepository(db).products("","").size());
 }
 @Test public void currentCheckMarkerCannotHideAnInvalidReceipt()throws Exception{
  ReceiptDraft d=broken(incomplete());db.getWritableDatabase().execSQL("UPDATE purchases SET discount_scan_version=? WHERE id=?",new Object[]{Store.AUTO_DISCOUNT_VERSION,d.id});
  assertTrue(db.automaticReceiptChecks().contains(d.id));files.purchase(d.id);assertTrue(db.needsPhotoRepair(d.id));
  assertTrue(db.repairReceiptFromRecognizedText(d.id,COLUMNS));assertFalse(db.automaticReceiptChecks().contains(d.id));
 }
 @Test public void newlySavedInvalidReceiptIsEligibleWithoutDowngradingItsCheckMarker()throws Exception{
  ReceiptDraft d=new ReceiptDraft();d.shop="Lidl";d.date="30-10-2026";d.totalText="0.64";d.raw=incomplete();ReceiptParser.Line line=new ReceiptParser.Line("Broccoli",-64);line.type=ReceiptParser.DISCOUNT;d.lines.add(line);files.archive(d);db.savePurchase(d,d.id);
  assertTrue(db.automaticReceiptChecks().contains(d.id));assertTrue(db.repairReceiptFromRecognizedText(d.id,COLUMNS));assertEquals(64,files.purchase(d.id).total());
 }
 @Test public void automaticPhotoRepairDoesNotOverwriteManualTypeChoice()throws Exception{
  ReceiptDraft d=broken(incomplete());db.getWritableDatabase().execSQL("UPDATE receipt_items SET discount_manual=1 WHERE receipt_id=?",new Object[]{d.id});
  assertFalse(db.needsPhotoRepair(d.id));assertFalse(db.repairReceiptFromRecognizedText(d.id,COLUMNS));assertEquals(ReceiptParser.DISCOUNT,files.purchase(d.id).lines.get(0).type);
 }
 @Test public void missingPhotoHasAnActionableResultInsteadOfSilentSuccess()throws Exception{
  ReceiptDraft d=broken(incomplete());files.checkAutomaticDiscounts();assertTrue(files.automaticCheckMessage().contains("foto ontbreekt"));assertTrue(db.needsPhotoRepair(d.id));
 }
 @Test public void missingPhotoFileHasTheSameActionableResult()throws Exception{
  ReceiptDraft d=broken(incomplete());ReceiptDraft.Page page=new ReceiptDraft.Page();page.file=java.util.UUID.randomUUID()+".jpg";d.pages.add(page);files.archive(d);files.checkAutomaticDiscounts();assertTrue(files.automaticCheckMessage().contains("foto ontbreekt"));
 }
}
