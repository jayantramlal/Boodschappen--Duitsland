package nl.jays.boodschappenbenelux;

import static org.junit.Assert.*;
import android.app.*;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteException;
import android.graphics.*;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowAlertDialog;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28, qualifiers="w360dp-h720dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class DiscountDisplayTest {
  Application app;Store db;ReceiptFiles files;
  @Before public void setup(){app=RuntimeEnvironment.getApplication();app.deleteDatabase("benelux.db");db=new Store(app);files=new ReceiptFiles(app);files.clear();}
  @After public void close(){db.close();}
  private ReceiptDraft save(String name,int cents,int discount,String quantity,String date)throws Exception{
    ReceiptDraft d=new ReceiptDraft();d.shop="Lidl";d.date=date;
    ReceiptParser.Line l=new ReceiptParser.Line(name,cents);l.discountCents=discount;l.quantity=quantity;
    l.unitCents=java.math.BigDecimal.valueOf(cents).divide(new java.math.BigDecimal(quantity),0,java.math.RoundingMode.HALF_UP).intValueExact();
    d.lines.add(l);d.totalText=String.format(Locale.ROOT,"%.2f",d.total()/100.0);files.archive(d);db.savePurchase(d,d.id);return d;
  }
  private CatalogRepository.Offer offer(String query){return new CatalogRepository(db).products(query,"").get(0).offers.get(0);}
  @Test public void actualProductDiscountKeepsOriginalPaidAndSavings()throws Exception{
    save("Broccoli",99,35,"1","30-10-2026");CatalogRepository.Offer o=offer("Broccoli");
    assertTrue(o.hasDiscount());assertEquals(Integer.valueOf(99),o.originalCents);assertEquals(64,o.cents);assertEquals(35,o.discountTotalCents);
  }
  @Test public void noDiscountDoesNotInventAnOriginalPrice()throws Exception{
    save("Broccoli",64,0,"1","30-10-2026");assertFalse(offer("Broccoli").hasDiscount());assertNull(offer("Broccoli").originalCents);
  }
  @Test public void unitPricesAndTotalSavingsForMultipleQuantity()throws Exception{
    save("Melk",298,100,"2","30-10-2026");CatalogRepository.Offer o=offer("Melk");
    assertEquals(Integer.valueOf(149),o.originalCents);assertEquals(99,o.cents);assertEquals(100,o.discountTotalCents);
  }
  @Test public void weightedUnitPricesUseExactDecimalQuantity()throws Exception{
    save("Bananen",150,25,"0.5","30-10-2026");CatalogRepository.Offer o=offer("Bananen");
    assertEquals(Integer.valueOf(300),o.originalCents);assertEquals(250,o.cents);assertEquals(25,o.discountTotalCents);
  }
  @Test public void repeatedBarcodeAggregatesDiscountOnceAndSearchDoesNotChangePrice()throws Exception{
    ReceiptDraft d=new ReceiptDraft();d.shop="Lidl";d.date="30-10-2026";
    ReceiptParser.Line a=new ReceiptParser.Line("Melk",100);a.barcode="123";a.discountCents=20;
    ReceiptParser.Line b=new ReceiptParser.Line("MELK BIO",200);b.barcode="123";b.quantity="2";b.unitCents=100;b.discountCents=40;
    d.lines.add(a);d.lines.add(b);files.archive(d);db.savePurchase(d,d.id);
    CatalogRepository.Offer o=offer("BIO");assertEquals(Integer.valueOf(100),o.originalCents);assertEquals(80,o.cents);assertEquals(60,o.discountTotalCents);
  }
  @Test public void latestNormalPriceDoesNotInheritAnOlderPromotion()throws Exception{
    save("Broccoli",99,35,"1","30-10-2026");save("Broccoli",89,0,"1","31-10-2026");
    List<CatalogRepository.Offer> offers=new CatalogRepository(db).products("","").get(0).offers;
    assertFalse(offers.get(0).hasDiscount());assertEquals(89,offers.get(0).cents);assertTrue(offers.get(1).hasDiscount());
  }
  @Test public void addingOriginalPriceToSavedProductKeepsPaidTotal()throws Exception{
    ReceiptDraft d=save("Broccoli",64,0,"1","30-10-2026");db.correctPurchaseLineOriginalPrice(d.id,d.lines.get(0).id,99);
    ReceiptDraft loaded=files.purchase(d.id);assertEquals(99,loaded.lines.get(0).cents);assertEquals(35,loaded.lines.get(0).discountCents);assertEquals(64,loaded.total());assertEquals("0.64",loaded.totalText);
    assertEquals(Integer.valueOf(99),offer("Broccoli").originalCents);assertEquals(64,offer("Broccoli").cents);
    try(Cursor c=db.purchases()){assertTrue(c.moveToFirst());assertEquals(64,c.getLong(3));assertEquals(64,c.getLong(4));}
    db.close();db=new Store(app);assertEquals(35,files.purchase(d.id).lines.get(0).discountCents);
  }
  @Test public void originalPriceCorrectionCanRemoveDiscountWithoutChangingPayment()throws Exception{
    ReceiptDraft d=save("Broccoli",99,35,"1","30-10-2026");db.correctPurchaseLineOriginalPrice(d.id,d.lines.get(0).id,64);
    assertFalse(offer("Broccoli").hasDiscount());assertEquals(64,files.purchase(d.id).total());
  }
  @Test public void originalPriceLowerThanPaymentOrOverflowCannotChangeSavedData()throws Exception{
    ReceiptDraft d=save("Broccoli",64,0,"1","30-10-2026");
    for(int price:new int[]{63,-1,100000001}){try{db.correctPurchaseLineOriginalPrice(d.id,d.lines.get(0).id,price);fail();}catch(IllegalArgumentException expected){}}
    assertEquals(64,files.purchase(d.id).total());assertFalse(offer("Broccoli").hasDiscount());
  }
  @Test public void failedPriceRebuildRollsBackOriginalAndDiscount()throws Exception{
    ReceiptDraft d=save("Broccoli",64,0,"1","30-10-2026");db.getWritableDatabase().execSQL("CREATE TRIGGER reject_discount BEFORE INSERT ON prices BEGIN SELECT RAISE(ABORT,'test'); END");
    try{db.correctPurchaseLineOriginalPrice(d.id,d.lines.get(0).id,99);fail();}catch(SQLiteException expected){}
    ReceiptParser.Line l=files.purchase(d.id).lines.get(0);assertEquals(64,l.cents);assertEquals(0,l.discountCents);assertEquals(64,offer("Broccoli").cents);
  }
  @Test public void savedDiscountDialogComputesDiscountAndOverviewShowsBothPrices()throws Exception{
    ReceiptDraft d=save("Broccoli",64,0,"1","30-10-2026");
    ActivityController<ReceiptActivity> review=Robolectric.buildActivity(ReceiptActivity.class,new Intent(app,ReceiptActivity.class).putExtra("purchaseId",d.id)).setup();
    try{
      review.get().findViewById(android.R.id.content).findViewWithTag("savedDiscount:"+d.lines.get(0).id).performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();EditText input=dialog.findViewById(android.R.id.content).findViewWithTag("originalPriceInput");assertTrue(input.isEnabled());input.setText("0,99");
      assertEquals("Korting op deze regel: € 0,35",((TextView)dialog.findViewById(android.R.id.content).findViewWithTag("discountPreview")).getText().toString());
      dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();Shadows.shadowOf(Looper.getMainLooper()).idle();assertEquals("Korting na opslaan; melding: "+org.robolectric.shadows.ShadowToast.getTextOfLatestToast(),35,offer("Broccoli").discountTotalCents);
    }finally{review.pause().stop().destroy();}
    ActivityController<MainActivity> home=Robolectric.buildActivity(MainActivity.class).setup();
    try{
      String key=d.id+":"+offer("Broccoli").barcode;
      for(String tab:new String[]{"Producten","Vergelijken"}){
        home.get().findViewById(android.R.id.content).findViewWithTag("nav:"+tab).performClick();
        View root=home.get().findViewById(android.R.id.content);
        TextView original=root.findViewWithTag("originalPrice:"+key),paid=root.findViewWithTag("paidPrice:"+key),discount=root.findViewWithTag("discount:"+key);
        assertNotNull(original);assertEquals("OriginalPriceView",original.getClass().getSimpleName());assertEquals("€ 0,99",original.getText().toString());
        assertEquals("€ 0,64",paid.getText().toString());assertEquals("Korting € 0,35",discount.getText().toString());assertNotNull(root.findViewWithTag("promotion:"+key));
        root.measure(View.MeasureSpec.makeMeasureSpec(360,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(720,View.MeasureSpec.EXACTLY));root.layout(0,0,360,720);
        Bitmap image=Bitmap.createBitmap(360,720,Bitmap.Config.ARGB_8888);root.draw(new Canvas(image));File folder=new File("build/receipt-qa");assertTrue(folder.isDirectory()||folder.mkdirs());
        try(FileOutputStream out=new FileOutputStream(new File(folder,"discount-"+tab+".png"))){image.compress(Bitmap.CompressFormat.PNG,100,out);}image.recycle();
      }
    }finally{home.pause().stop().destroy();}
  }
  @Test public void standaloneCouponsAreNotMisrepresentedAsProductDiscounts()throws Exception{
    ReceiptDraft d=save("Broccoli",99,0,"1","30-10-2026");
    ReceiptDraft coupon=new ReceiptDraft();coupon.shop="Lidl";coupon.date="30-10-2026";ReceiptParser.Line l=new ReceiptParser.Line("Algemene coupon",-35);l.type=ReceiptParser.DISCOUNT;coupon.lines.add(l);files.archive(coupon);db.savePurchase(coupon,coupon.id);
    assertFalse(offer("Broccoli").hasDiscount());
    try{db.correctPurchaseLineOriginalPrice(coupon.id,l.id,99);fail();}catch(IllegalArgumentException expected){}
  }
}
