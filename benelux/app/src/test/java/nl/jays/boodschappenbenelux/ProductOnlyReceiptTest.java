package nl.jays.boodschappenbenelux;

import static org.junit.Assert.*;
import android.app.Application;
import android.view.*;
import android.widget.TextView;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class) @Config(sdk=28,qualifiers="w360dp-h720dp-mdpi")
public class ProductOnlyReceiptTest {
 static final String EIGHT="Lidl\n30-10-2026\nBroccoli 1,48\n0,644 kg x 2,30 EUR/kg\nLidl Plus korting -0,84\nMelk 1,50\nKorting -0,20\nKoffie 4,00\nKorting -1,00\nRijst 3,20\nKorting -0,70\nPasta 2,00\nKorting -0,40\nBoter 2,25\nBrood 1,75\nEieren 2,90\nTotaal 15,94";
 Application app;Store db;ReceiptFiles files;
 @Before public void setup(){app=RuntimeEnvironment.getApplication();app.deleteDatabase("benelux.db");db=new Store(app);files=new ReceiptFiles(app);files.clear();}
 @After public void close(){db.close();}
 ReceiptDraft draft(String raw){ReceiptDraft d=new ReceiptDraft();ReceiptDraft.Page p=new ReceiptDraft.Page();p.file=java.util.UUID.randomUUID()+".jpg";p.done=true;p.text=raw;d.pages.add(p);d.recognize();return d;}
 @Test public void eightPurchasesWithFiveDiscountsAreAllSavedAsProducts()throws Exception{
  ReceiptDraft d=draft(EIGHT);assertEquals(8,d.lines.size());assertEquals(1594,d.total());int offers=0;
  for(ReceiptParser.Line l:d.lines){assertEquals(ReceiptParser.PRODUCT,l.type);if(l.discountCents>0)offers++;}assertEquals(5,offers);files.archive(d);db.savePurchase(d,d.id);
  for(String name:new String[]{"Broccoli","Melk","Koffie","Rijst","Pasta","Boter","Brood","Eieren"})assertEquals(1,new CatalogRepository(db).products(name,"").size());
  ActivityController<MainActivity> home=Robolectric.buildActivity(MainActivity.class).setup();
  try{for(String tab:new String[]{"Producten","Vergelijken"}){
    home.get().findViewById(android.R.id.content).findViewWithTag("nav:"+tab).performClick();View root=home.get().findViewById(android.R.id.content);
    assertEquals(8,countTags(root,"paidPrice:"));assertEquals(5,countTags(root,"originalPrice:"));assertEquals(0,countTags(root,"promotion:"));assertEquals(0,countTags(root,"discount:"));
    for(CatalogRepository.Product p:new CatalogRepository(db).products("","")){
      CatalogRepository.Offer offer=p.offers.get(0);String key=d.id+":"+offer.barcode;View original=root.findViewWithTag("originalPrice:"+key);TextView paid=root.findViewWithTag("paidPrice:"+key);
      assertNotNull(paid);if(offer.hasDiscount()){assertNotNull(original);assertEquals("OriginalPriceView",original.getClass().getSimpleName());assertSame(original.getParent(),paid.getParent());}else assertNull(original);
    }
  }}finally{home.pause().stop().destroy();}
 }
 @Test public void reviewHasNoTypeChoicesAndKeepsManualDiscountControl()throws Exception{
  ReceiptDraft d=draft(EIGHT);files.archive(d);db.savePurchase(d,d.id);
  ActivityController<ReceiptActivity> review=Robolectric.buildActivity(ReceiptActivity.class,new android.content.Intent(app,ReceiptActivity.class).putExtra("purchaseId",d.id)).setup();
  try{View root=review.get().findViewById(android.R.id.content);assertEquals(0,countTags(root,"savedType:"));assertEquals(8,countTags(root,"savedDiscount:"));String text=text(root);assertFalse(text.contains("Statiegeld"));assertFalse(text.contains("Retour"));assertFalse(text.contains("regeltype"));}finally{review.pause().stop().destroy();}
 }
 @Test public void depositAndReturnAreNotOfferedAsScannedProducts(){
  ReceiptDraft d=draft("Lidl\n30-10-2026\nMelk 1,50\nKorting -0,20\nPfand 0,25\nRetour brood -1,00\nTotaal 0,55");assertEquals(1,d.lines.size());assertEquals("Melk",d.lines.get(0).label);assertEquals(20,d.lines.get(0).discountCents);
 }
 @Test public void oldMisclassifiedPurchaseMigratesToVisibleProductWithoutTyping()throws Exception{
  ReceiptDraft d=new ReceiptDraft();d.shop="Lidl";d.date="30-10-2026";d.totalText="0.64";ReceiptParser.Line l=new ReceiptParser.Line("Broccoli",-64);l.type=ReceiptParser.DISCOUNT;l.manualKind=1;d.lines.add(l);files.archive(d);db.savePurchase(d,d.id);db.getWritableDatabase().setVersion(5);db.close();db=new Store(app);
  assertEquals(6,db.getReadableDatabase().getVersion());assertEquals(1,new CatalogRepository(db).products("Broccoli","").size());assertEquals(64,files.purchase(d.id).total());
  assertTrue(db.repairReceiptFromRecognizedText(d.id,WeightedLidlReceiptTest.NORMAL));assertEquals(84,files.purchase(d.id).lines.get(0).discountCents);assertEquals(64,files.purchase(d.id).total());
 }
 @Test public void upgradingKeepsAnActualManualProductPrice()throws Exception{
  ReceiptDraft d=draft("Lidl\n30-10-2026\nBroccoli 0,64\nTotaal 0,64");files.archive(d);db.savePurchase(d,d.id);db.correctPurchaseLineOriginalPrice(d.id,d.lines.get(0).id,90);db.getWritableDatabase().setVersion(5);db.close();db=new Store(app);
  assertEquals(26,files.purchase(d.id).lines.get(0).discountCents);assertFalse(db.repairReceiptFromRecognizedText(d.id,WeightedLidlReceiptTest.NORMAL));
 }
 int countTags(View v,String prefix){int n=v.getTag() instanceof String&&((String)v.getTag()).startsWith(prefix)?1:0;if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++)n+=countTags(g.getChildAt(i),prefix);}return n;}
 String text(View v){StringBuilder s=new StringBuilder();if(v instanceof TextView)s.append(((TextView)v).getText());if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++)s.append(' ').append(text(g.getChildAt(i)));}return s.toString();}
}
