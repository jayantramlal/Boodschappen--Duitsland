package nl.jays.boodschappenbenelux;

import static org.junit.Assert.*;
import android.app.*;
import android.database.*;
import android.database.sqlite.SQLiteException;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.file.Files;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;

@RunWith(RobolectricTestRunner.class) @Config(sdk=28)
public class ReceiptDeletionTest {
 Application app;Store db;ReceiptFiles files;
 @Before public void setup(){app=RuntimeEnvironment.getApplication();app.deleteDatabase("benelux.db");db=new Store(app);files=new ReceiptFiles(app);files.clear();}
 @After public void close(){db.close();}
 ReceiptDraft saved(String name,int cents)throws Exception{
  ReceiptDraft d=new ReceiptDraft();d.shop="Lidl";d.date="30-10-2026";d.totalText=String.format(java.util.Locale.ROOT,"%.2f",cents/100.0);ReceiptParser.Line l=new ReceiptParser.Line(name,cents);d.lines.add(l);ReceiptDraft.Page p=new ReceiptDraft.Page();p.file=java.util.UUID.randomUUID()+".jpg";p.done=true;d.pages.add(p);
  files.folder(d);try(FileOutputStream out=new FileOutputStream(files.page(d,p))){out.write(new byte[]{1,2,3});}files.archive(d);db.savePurchase(d,d.id);return d;
 }
 int count(String table){try(Cursor c=db.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM "+table,null)){c.moveToFirst();return c.getInt(0);}}
 File folder(String id){return new File(new File(app.getFilesDir(),"receipts"),id);}
 File trash(String id){return new File(new File(app.getFilesDir(),"receipts"),".deleted-"+id);}
 @Test public void deletingReceiptRemovesItsRowsPricesPhotosAndCatalogProducts()throws Exception{
  ReceiptDraft d=saved("Broccoli",64);assertTrue(files.deleteSavedPurchase(d.id));assertEquals(0,count("purchases"));assertEquals(0,count("receipt_items"));assertEquals(0,count("prices"));assertTrue(new CatalogRepository(db).products("","").isEmpty());assertFalse(folder(d.id).exists());assertFalse(trash(d.id).exists());
 }
 @Test public void sameProductOnAnotherReceiptKeepsItsOwnOffer()throws Exception{
  ReceiptDraft a=saved("Broccoli",64),b=saved("Broccoli",99);assertTrue(files.deleteSavedPurchase(a.id));
  CatalogRepository.Product product=new CatalogRepository(db).products("","").get(0);assertEquals(1,product.offers.size());assertEquals(b.id,product.offers.get(0).receipt);assertEquals(99,product.offers.get(0).cents);assertEquals(1,count("purchases"));assertEquals(1,count("prices"));assertTrue(folder(b.id).exists());
 }
 @Test public void unrelatedReceiptDraftManualPriceAndShoppingListRemain()throws Exception{
  ReceiptDraft a=saved("Broccoli",64),b=saved("Melk",119),draft=new ReceiptDraft();files.save(draft);String code=new CatalogRepository(db).products("Melk","").get(0).offers.get(0).barcode;db.recordPrice(code,"REWE",109,"HANDMATIG",null,null);db.addShopping(code);db.product(code,"Melk","1L","/kept-photo.jpg");
  files.deleteSavedPurchase(a.id);assertEquals(draft.id,files.load().id);assertTrue(db.hasPurchase(b.id));assertEquals(2,count("prices"));assertEquals(1,count("shopping"));assertEquals("/kept-photo.jpg",db.productImage(code));
 }
 @Test public void staleDraftOfDeletedReceiptCannotReappear()throws Exception{
  ReceiptDraft d=saved("Broccoli",64);files.save(d);files.deleteSavedPurchase(d.id);assertNull(files.load());
 }
 @Test public void repeatedDeleteIsSafeAndUnknownDraftIsNotDeleted()throws Exception{
  ReceiptDraft d=saved("Broccoli",64);assertTrue(files.deleteSavedPurchase(d.id));assertFalse(files.deleteSavedPurchase(d.id));ReceiptDraft draft=new ReceiptDraft();files.save(draft);files.folder(draft);assertFalse(files.deleteSavedPurchase(draft.id));assertEquals(draft.id,files.load().id);assertTrue(folder(draft.id).exists());
 }
 @Test public void failedDatabaseDeleteRestoresPhotosAndEveryDatabaseRow()throws Exception{
  ReceiptDraft d=saved("Broccoli",64);db.getWritableDatabase().execSQL("CREATE TRIGGER reject_delete BEFORE DELETE ON purchases BEGIN SELECT RAISE(ABORT,'test'); END");
  try{files.deleteSavedPurchase(d.id);fail();}catch(SQLiteException expected){}
  assertTrue(db.hasPurchase(d.id));assertEquals(1,count("receipt_items"));assertEquals(1,count("prices"));assertTrue(files.page(d,d.pages.get(0)).isFile());assertTrue(new File(folder(d.id),"receipt.json").isFile());assertFalse(trash(d.id).exists());
 }
 @Test public void crashBeforeDatabaseCommitRestoresQuarantinedPhotos()throws Exception{
  ReceiptDraft d=saved("Broccoli",64);assertTrue(folder(d.id).renameTo(trash(d.id)));new ReceiptFiles(app).recoverDeletedPurchases();assertTrue(folder(d.id).isDirectory());assertFalse(trash(d.id).exists());assertTrue(db.hasPurchase(d.id));
 }
 @Test public void crashAfterDatabaseCommitFinishesPhotoAndDraftCleanup()throws Exception{
  ReceiptDraft d=saved("Broccoli",64);files.save(d);assertTrue(folder(d.id).renameTo(trash(d.id)));db.deletePurchase(d.id);new ReceiptFiles(app).recoverDeletedPurchases();assertFalse(trash(d.id).exists());assertFalse(folder(d.id).exists());assertNull(files.load());
 }
 @Test public void deletingNeverFollowsALinkIntoAnotherReceipt()throws Exception{
  ReceiptDraft a=saved("Broccoli",64),b=saved("Melk",119);Files.createSymbolicLink(new File(folder(a.id),"other-receipt").toPath(),folder(b.id).toPath());files.deleteSavedPurchase(a.id);assertTrue(files.page(b,b.pages.get(0)).isFile());assertTrue(db.hasPurchase(b.id));
 }
 @Test public void cancelledUiDeleteKeepsReceipt()throws Exception{
  ReceiptDraft d=saved("Broccoli",64);ActivityController<ReceiptActivity> review=Robolectric.buildActivity(ReceiptActivity.class,new android.content.Intent(app,ReceiptActivity.class).putExtra("purchaseId",d.id)).setup();
  try{review.get().findViewById(android.R.id.content).findViewWithTag("deleteSavedReceipt").performClick();AlertDialog confirm=ShadowAlertDialog.getLatestAlertDialog();assertEquals("Bon verwijderen?",Shadows.shadowOf(confirm).getTitle().toString());confirm.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();assertTrue(db.hasPurchase(d.id));assertTrue(folder(d.id).exists());assertFalse(review.get().isFinishing());}finally{review.pause().stop().destroy();}
 }
 @Test public void confirmedDeleteRefreshesBothOverviews()throws Exception{
  ReceiptDraft d=saved("Broccoli",64);ActivityController<MainActivity> home=Robolectric.buildActivity(MainActivity.class).setup();home.pause().stop();ActivityController<ReceiptActivity> review=Robolectric.buildActivity(ReceiptActivity.class,new android.content.Intent(app,ReceiptActivity.class).putExtra("purchaseId",d.id)).setup();
  try{review.get().findViewById(android.R.id.content).findViewWithTag("deleteSavedReceipt").performClick();ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();assertTrue(review.get().isFinishing());home.restart().start().resume().visible();for(String tab:new String[]{"Producten","Vergelijken","Bonnen"}){home.get().findViewById(android.R.id.content).findViewWithTag("nav:"+tab).performClick();assertFalse(hasText(home.get().findViewById(android.R.id.content),"Broccoli"));assertFalse(hasText(home.get().findViewById(android.R.id.content),"Lidl"));}assertFalse(db.hasPurchase(d.id));}
  finally{review.pause().stop().destroy();home.pause().stop().destroy();}
 }
 @Test public void lateRecognitionCannotBringDeletedReceiptBack()throws Exception{
  ReceiptDraft d=saved("Broccoli",64);String state=db.purchaseState(d.id);files.deleteSavedPurchase(d.id);assertFalse(db.repairReceiptFromRecognizedText(d.id,"Broccoli 0,99\nKorting -0,35\nTotaal 0,64"));try{db.acceptRecognizedReceipt(d.id,"Broccoli 0,99\nKorting -0,35\nTotaal 0,64",state);fail();}catch(IllegalStateException expected){}assertEquals(0,count("purchases"));assertEquals(0,count("prices"));
 }
 @Test public void galleryDeleteWorksEvenWhenArchivedReceiptCannotBeOpened()throws Exception{
  ReceiptDraft d=saved("Broccoli",64);assertTrue(new File(folder(d.id),"receipt.json").delete());ActivityController<MainActivity> home=Robolectric.buildActivity(MainActivity.class).setup();
  try{home.get().findViewById(android.R.id.content).findViewWithTag("nav:Bonnen").performClick();home.get().findViewById(android.R.id.content).findViewWithTag("deleteReceipt:"+d.id).performClick();ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();assertFalse(db.hasPurchase(d.id));assertFalse(folder(d.id).exists());assertNull(home.get().findViewById(android.R.id.content).findViewWithTag("deleteReceipt:"+d.id));}
  finally{home.pause().stop().destroy();}
 }
 @Test public void deleteStillWorksIfAllPhotoFilesAreAlreadyMissing()throws Exception{
  ReceiptDraft d=saved("Broccoli",64);assertTrue(files.page(d,d.pages.get(0)).delete());assertTrue(new File(folder(d.id),"receipt.json").delete());assertTrue(folder(d.id).delete());assertTrue(files.deleteSavedPurchase(d.id));assertFalse(db.hasPurchase(d.id));assertTrue(new CatalogRepository(db).products("","").isEmpty());
 }
 @Test public void delayedPhotoReadDoesNotRecreateDeletedReceiptFolder()throws Exception{
  ReceiptDraft d=saved("Broccoli",64);files.deleteSavedPurchase(d.id);assertFalse(files.page(d,d.pages.get(0)).exists());assertFalse(folder(d.id).exists());
 }
 boolean hasText(View root,String text){if(root instanceof TextView&&((TextView)root).getText().toString().equals(text))return true;if(root instanceof ViewGroup){ViewGroup group=(ViewGroup)root;for(int i=0;i<group.getChildCount();i++)if(hasText(group.getChildAt(i),text))return true;}return false;}
}
