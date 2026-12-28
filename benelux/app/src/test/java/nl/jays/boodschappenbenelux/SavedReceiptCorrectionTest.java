package nl.jays.boodschappenbenelux;

import static org.junit.Assert.*;
import android.app.Application;
import android.app.AlertDialog;
import android.database.Cursor;
import android.database.sqlite.SQLiteException;
import android.view.View;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class SavedReceiptCorrectionTest {
  Application app;
  Store db;
  ReceiptFiles files;

  @Before public void setup() {
    app=RuntimeEnvironment.getApplication();app.deleteDatabase("benelux.db");
    db=new Store(app);files=new ReceiptFiles(app);files.clear();
  }
  @After public void close(){db.close();}
  private ReceiptDraft saveWrongBroccoli() throws Exception {
    ReceiptDraft draft=new ReceiptDraft();draft.shop="Lidl";draft.date="30-10-2026";draft.totalText="0.64";
    ReceiptParser.Line line=new ReceiptParser.Line("Broccoli",-64);line.type=ReceiptParser.DISCOUNT;
    draft.lines.add(line);files.archive(draft);db.savePurchase(draft,draft.id);return draft;
  }
  private int count(String table){try(Cursor c=db.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM "+table,null)){c.moveToFirst();return c.getInt(0);}}
  @Test public void correctingSavedBroccoliMakesBothCatalogAndTotalPositive() throws Exception {
    ReceiptDraft draft=saveWrongBroccoli();CatalogRepository catalog=new CatalogRepository(db);
    assertTrue(catalog.products("","").isEmpty());assertEquals(-64,draft.total());
    db.correctPurchaseLineType(draft.id,draft.lines.get(0).id,ReceiptParser.PRODUCT);
    ReceiptDraft corrected=files.purchase(draft.id);
    assertEquals(ReceiptParser.PRODUCT,corrected.lines.get(0).type);assertEquals(64,corrected.total());
    assertEquals("0.64",corrected.totalText);assertEquals(1,count("purchases"));
    assertEquals(1,count("receipt_items"));assertEquals(1,count("prices"));
    assertEquals("Broccoli",catalog.products("","").get(0).name);
    assertEquals(64,catalog.products("","").get(0).offers.get(0).cents);
    try(Cursor c=db.purchases()){assertTrue(c.moveToFirst());assertEquals(64,c.getLong(3));assertEquals(64,c.getLong(4));}
    db.close();db=new Store(app);assertEquals(64,files.purchase(draft.id).total());
  }
  @Test public void repeatedCorrectionDoesNotDuplicateAnything() throws Exception {
    ReceiptDraft d=saveWrongBroccoli();String line=d.lines.get(0).id;
    db.correctPurchaseLineType(d.id,line,ReceiptParser.PRODUCT);db.correctPurchaseLineType(d.id,line,ReceiptParser.PRODUCT);
    assertEquals(1,count("purchases"));assertEquals(1,count("receipt_items"));assertEquals(1,count("prices"));
  }
  @Test public void correctionCanBeReversedWithoutKeepingStalePrice() throws Exception {
    ReceiptDraft d=saveWrongBroccoli();String line=d.lines.get(0).id;
    db.correctPurchaseLineType(d.id,line,ReceiptParser.PRODUCT);db.correctPurchaseLineType(d.id,line,ReceiptParser.DISCOUNT);
    assertEquals(-64,files.purchase(d.id).total());assertEquals(0,count("prices"));assertTrue(new CatalogRepository(db).products("","").isEmpty());
  }
  @Test public void failedPriceWriteRollsBackCorrectionAndArchiveView() throws Exception {
    ReceiptDraft d=saveWrongBroccoli();
    db.getWritableDatabase().execSQL("CREATE TRIGGER reject_correction BEFORE INSERT ON prices BEGIN SELECT RAISE(ABORT,'test'); END");
    try{db.correctPurchaseLineType(d.id,d.lines.get(0).id,ReceiptParser.PRODUCT);fail();}catch(SQLiteException expected){}
    assertEquals(-64,files.purchase(d.id).total());assertEquals(0,count("products"));assertEquals(0,count("prices"));
    try(Cursor c=db.purchases()){assertTrue(c.moveToFirst());assertEquals(-64,c.getLong(3));}
  }
  @Test public void otherPurchasesManualPricesAndProductPhotoRemain() throws Exception {
    ReceiptDraft d=saveWrongBroccoli();ReceiptDraft other=new ReceiptDraft();other.shop="REWE";other.date="31-10-2026";
    ReceiptParser.Line milk=new ReceiptParser.Line("Melk",119);milk.barcode="123";other.lines.add(milk);files.archive(other);db.savePurchase(other,other.id);
    db.product("123","Melk","1L","/photo.jpg");db.recordPrice("123","REWE",109,"HANDMATIG",null,null);
    db.correctPurchaseLineType(d.id,d.lines.get(0).id,ReceiptParser.PRODUCT);
    assertEquals(2,count("purchases"));assertEquals(3,count("prices"));assertEquals("/photo.jpg",db.productImage("123"));
    assertEquals(119,files.purchase(other.id).total());
  }
  @Test public void savedTypePopupConfirmsBeforeWritingAndUpdatesHome() throws Exception {
    ReceiptDraft d=saveWrongBroccoli();
    ActivityController<MainActivity> home=Robolectric.buildActivity(MainActivity.class).setup();
    try{
      View content=home.get().findViewById(android.R.id.content);
      assertNotNull(content.findViewWithTag("nav:Bonnen"));
      home.pause().stop();
      android.content.Intent intent=new android.content.Intent(app,ReceiptActivity.class).putExtra("purchaseId",d.id);
      ActivityController<ReceiptActivity> review=Robolectric.buildActivity(ReceiptActivity.class,intent).setup();
      try{
        View type=review.get().findViewById(android.R.id.content).findViewWithTag("savedType:"+d.lines.get(0).id);
        assertNotNull(type);type.performClick();
        AlertDialog choices=ShadowAlertDialog.getLatestAlertDialog();
        choices.getListView().performItemClick(choices.getListView().getChildAt(0),0,0);
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals(-64,files.purchase(d.id).total());
        AlertDialog confirm=ShadowAlertDialog.getLatestAlertDialog();
        assertEquals("Bonregel corrigeren?",Shadows.shadowOf(confirm).getTitle().toString());
        confirm.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertEquals(64,files.purchase(d.id).total());
      }finally{review.pause().stop().destroy();}
      home.restart().start().resume().visible();
      android.widget.EditText search=home.get().findViewById(android.R.id.content).findViewWithTag("catalogSearch");
      search.setText("Broccoli");
      assertEquals(1,new CatalogRepository(db).products("Broccoli","").size());
      for(String tab:new String[]{"Producten","Vergelijken"}){
        home.get().findViewById(android.R.id.content).findViewWithTag("nav:"+tab).performClick();
        assertTrue("Corrected product must be visible in "+tab,hasText(home.get().findViewById(android.R.id.content),"Broccoli"));
      }
    }finally{home.pause().stop().destroy();}
  }
  @Test public void invalidTypeOrUnknownLineChangesNothing() throws Exception {
    ReceiptDraft d=saveWrongBroccoli();
    try{db.correctPurchaseLineType(d.id,d.lines.get(0).id,"PRODUCT? ");fail();}catch(IllegalArgumentException expected){}
    try{db.correctPurchaseLineType(d.id,"missing",ReceiptParser.PRODUCT);fail();}catch(IllegalArgumentException expected){}
    assertEquals(-64,files.purchase(d.id).total());assertEquals(1,count("receipt_items"));
  }
  private boolean hasText(View root,String text){
    if(root instanceof android.widget.TextView&&((android.widget.TextView)root).getText().toString().equals(text))return true;
    if(root instanceof android.view.ViewGroup){android.view.ViewGroup group=(android.view.ViewGroup)root;for(int i=0;i<group.getChildCount();i++)if(hasText(group.getChildAt(i),text))return true;}
    return false;
  }
}
