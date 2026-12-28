package nl.jays.boodschappenbenelux;

import static org.junit.Assert.*;
import android.app.Application;
import android.database.Cursor;
import android.database.sqlite.SQLiteException;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class) @Config(sdk=28)
public class ReceiptReconciliationTest {
 Application app;Store db;ReceiptFiles files;
 @Before public void setup(){app=RuntimeEnvironment.getApplication();app.deleteDatabase("benelux.db");db=new Store(app);files=new ReceiptFiles(app);files.clear();}
 @After public void close(){db.close();}
 private ReceiptDraft save(ReceiptParser.Line... rows)throws Exception{
  ReceiptDraft d=new ReceiptDraft();d.shop="Lidl";d.date="30-10-2026";d.totalText="0.64";Collections.addAll(d.lines,rows);files.archive(d);db.savePurchase(d,d.id);return d;
 }
 private ReceiptParser.Line wrong(){ReceiptParser.Line l=new ReceiptParser.Line("Broccoli",-64);l.type=ReceiptParser.DISCOUNT;return l;}
 private void old(ReceiptDraft d){db.getWritableDatabase().execSQL("UPDATE purchases SET discount_scan_version=0 WHERE id=?",new Object[]{d.id});}
 private int count(String table){try(Cursor c=db.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM "+table,null)){c.moveToFirst();return c.getInt(0);}}
 @Test public void changingOnlyTypeStillAllowsAutomaticWeightedDiscount()throws Exception{
  ReceiptDraft d=save(wrong());db.correctPurchaseLineType(d.id,d.lines.get(0).id,ReceiptParser.PRODUCT);
  assertTrue(db.needsPhotoRepair(d.id));assertTrue(db.repairReceiptFromRecognizedText(d.id,WeightedLidlReceiptTest.NORMAL));
  ReceiptParser.Line l=files.purchase(d.id).lines.get(0);assertEquals("0.644",l.quantity);assertEquals(148,l.cents);assertEquals(84,l.discountCents);assertEquals(64,l.net());
 }
 @Test public void manuallyEnteredPriceIsNeverReplacedAutomatically()throws Exception{
  ReceiptDraft d=save(wrong());db.correctPurchaseLineType(d.id,d.lines.get(0).id,ReceiptParser.PRODUCT);db.correctPurchaseLineOriginalPrice(d.id,d.lines.get(0).id,90);old(d);
  assertFalse(db.repairReceiptFromRecognizedText(d.id,WeightedLidlReceiptTest.NORMAL));assertEquals(26,files.purchase(d.id).lines.get(0).discountCents);
 }
 @Test public void multipleMisclassifiedProductsRecoverTogether()throws Exception{
  ReceiptParser.Line a=wrong(),b=new ReceiptParser.Line("Melk",-119);b.type=ReceiptParser.DISCOUNT;ReceiptDraft d=save(a,b);db.getWritableDatabase().execSQL("UPDATE purchases SET total_cents=183 WHERE id=?",new Object[]{d.id});
  assertTrue(db.repairReceiptFromRecognizedText(d.id,"Lidl\nBroccoli 1,48\nKorting -0,84\nMelk 1,39\nKorting -0,20\nTotaal 1,83"));assertEquals(2,new CatalogRepository(db).products("","").size());assertEquals(183,files.purchase(d.id).total());
 }
 @Test public void separatePrintedDiscountBecomesProductDiscountWithoutDoubleDeduction()throws Exception{
  ReceiptParser.Line item=new ReceiptParser.Line("Broccoli",148),off=new ReceiptParser.Line("Lidl Plus korting",-84);off.type=ReceiptParser.DISCOUNT;ReceiptDraft d=save(item,off);old(d);
  assertTrue(db.repairReceiptFromRecognizedText(d.id,WeightedLidlReceiptTest.NORMAL));assertEquals(1,count("receipt_items"));assertEquals(64,files.purchase(d.id).total());assertEquals(84,files.purchase(d.id).lines.get(0).discountCents);
 }
 @Test public void productWithOnlyPaidPriceGetsWeightedOriginalPrice()throws Exception{
  ReceiptDraft d=save(new ReceiptParser.Line("Broccoli",64));old(d);assertTrue(db.repairReceiptFromRecognizedText(d.id,WeightedLidlReceiptTest.NORMAL));assertEquals(148,files.purchase(d.id).lines.get(0).cents);
 }
 @Test public void ambiguousDuplicateNamesAreNotAutomaticallyMerged()throws Exception{
  ReceiptDraft d=save(new ReceiptParser.Line("Broccoli",32),new ReceiptParser.Line("Broccoli",32));old(d);assertFalse(db.repairReceiptFromRecognizedText(d.id,WeightedLidlReceiptTest.NORMAL));assertEquals(2,count("receipt_items"));
 }
 @Test public void differentProductCannotReplaceStoredProductEvenIfTotalMatches()throws Exception{
  ReceiptDraft d=save(wrong());assertFalse(db.repairReceiptFromRecognizedText(d.id,WeightedLidlReceiptTest.NORMAL.replace("Broccoli","Tomaat")));assertEquals("Broccoli",files.purchase(d.id).lines.get(0).label);
 }
 @Test public void invalidPhotoTotalCannotPartiallyChangeAnyRow()throws Exception{
  ReceiptDraft d=save(wrong());String state=db.purchaseState(d.id);assertFalse(db.repairReceiptFromRecognizedText(d.id,WeightedLidlReceiptTest.NORMAL.replace("Totaal 0,64","Totaal 0,65")));assertEquals(state,db.purchaseState(d.id));
 }
 @Test public void confirmedPhotoReviewCanRecoverLegacyProtectedRow()throws Exception{
  ReceiptParser.Line l=wrong();l.manualKind=1;ReceiptDraft d=save(l);assertFalse(db.needsPhotoRepair(d.id));String state=db.purchaseState(d.id);
  db.acceptRecognizedReceipt(d.id,WeightedLidlReceiptTest.NORMAL,state);assertEquals(84,files.purchase(d.id).lines.get(0).discountCents);assertEquals(1,count("purchases"));assertEquals(1,count("prices"));assertEquals(l.id,files.purchase(d.id).lines.get(0).id);
 }
 @Test public void explicitReviewRejectsStaleData()throws Exception{
  ReceiptDraft d=save(wrong());String state=db.purchaseState(d.id);db.correctPurchaseLineType(d.id,d.lines.get(0).id,ReceiptParser.PRODUCT);
  try{db.acceptRecognizedReceipt(d.id,WeightedLidlReceiptTest.NORMAL,state);fail();}catch(IllegalStateException expected){}
  assertEquals(0,files.purchase(d.id).lines.get(0).discountCents);
 }
 @Test public void acceptedReviewRollsBackWhenPriceWriteFails()throws Exception{
  ReceiptDraft d=save(wrong());String state=db.purchaseState(d.id);db.getWritableDatabase().execSQL("CREATE TRIGGER reject_review BEFORE INSERT ON prices BEGIN SELECT RAISE(ABORT,'test'); END");
  try{db.acceptRecognizedReceipt(d.id,WeightedLidlReceiptTest.NORMAL,state);fail();}catch(SQLiteException expected){}
  assertEquals(state,db.purchaseState(d.id));assertEquals(0,count("prices"));
 }
 @Test public void reviewCannotChangeDeclaredReceiptTotal()throws Exception{
  ReceiptDraft d=save(wrong());String state=db.purchaseState(d.id);
  try{db.acceptRecognizedReceipt(d.id,"Melk 1,00\nTotaal 1,00",state);fail();}catch(IllegalArgumentException expected){}assertEquals(state,db.purchaseState(d.id));
 }
 @Test public void nameCorrectionDoesNotLockDiscountAndManualMarkersSurviveDraftSave()throws Exception{
  ReceiptParser.Line l=new ReceiptParser.Line("Broccoli",64);l.edited=true;ReceiptDraft d=save(l);old(d);assertTrue(db.repairReceiptFromRecognizedText(d.id,WeightedLidlReceiptTest.NORMAL));
  l.manualKind=2;ReceiptDraft loaded=ReceiptDraft.from(d.json());assertEquals(2,loaded.lines.get(0).manualKind);l.manualKind=1;assertEquals(1,ReceiptDraft.from(d.json()).lines.get(0).manualKind);
 }
 @Test public void newTypeMarkerDoesNotEraseEarlierManualPriceProtection()throws Exception{
  ReceiptDraft d=save(new ReceiptParser.Line("Broccoli",64));db.correctPurchaseLineOriginalPrice(d.id,d.lines.get(0).id,90);db.correctPurchaseLineType(d.id,d.lines.get(0).id,ReceiptParser.DISCOUNT);
  try(Cursor c=db.getReadableDatabase().rawQuery("SELECT discount_manual FROM receipt_items",null)){c.moveToFirst();assertEquals(1,c.getInt(0));}
 }
}
