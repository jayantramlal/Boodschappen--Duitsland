package nl.jays.boodschappenbenelux;

import static org.junit.Assert.*;

import android.app.Application;
import android.database.Cursor;
import java.util.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class CatalogTest {
  Application app;
  Store db;
  CatalogRepository catalog;

  @Before
  public void setup() {
    app = RuntimeEnvironment.getApplication();
    app.deleteDatabase("benelux.db");
    db = new Store(app);
    catalog = new CatalogRepository(db);
  }

  @After
  public void close() {
    db.close();
  }

  private ReceiptDraft save(String shop, String name, int cents, String date) {
    ReceiptDraft draft = new ReceiptDraft();
    draft.shop = shop;
    draft.date = date;
    draft.lines.add(new ReceiptParser.Line(name, cents));
    db.savePurchase(draft, draft.id);
    return draft;
  }

  @Test
  public void receiptProductIsImmediatelySearchableWithoutBarcode() {
    save("REWE", "Volle melk 1L", 129, "01-12-2026");
    assertEquals(1, catalog.products("melk", "").size());
    assertEquals(129, catalog.products("melk", "").get(0).offers.get(0).cents);
  }

  @Test
  public void shopsOnlyComeFromSavedReceipts() {
    db.product("123", "Handmatig", "1L");
    db.recordPrice("123", "Niet bezocht", 100, "HANDMATIG", null, null);
    assertTrue(catalog.shops("").isEmpty());
    save("Lidl", "Melk", 119, "02-12-2026");
    assertEquals(Collections.singleton("Lidl"), catalog.shops(""));
  }

  @Test
  public void repeatedNameAcrossReceiptsSharesCatalogIdentityAndPreservesHistory() {
    save("REWE", "Melk", 139, "02-12-2026");
    save("Lidl", "MELK", 119, "03-12-2026");
    assertEquals(1, catalog.products("", "").size());
    assertEquals(2, catalog.products("", "").get(0).offers.size());
    try (Cursor c = db.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM products", null)) {
      c.moveToFirst();
      assertEquals(1, c.getInt(0));
    }
  }

  @Test
  public void latestObservationComesFirstEvenWhenOlderReceiptScannedLater() {
    save("REWE", "Melk", 139, "09-12-2026");
    save("REWE", "Melk", 119, "01-12-2026");
    assertEquals(139, catalog.products("", "").get(0).offers.get(0).cents);
  }

  @Test
  public void searchAndShopFilterWorkTogether() {
    save("REWE", "Melk", 139, "02-12-2026");
    save("Lidl", "Boter", 199, "03-12-2026");
    assertEquals(0, catalog.products("melk", "Lidl").size());
    assertEquals(1, catalog.products("boter", "Lidl").size());
    assertEquals(0, catalog.products("' OR 1=1 --", "").size());
  }

  @Test
  public void receiptDateAndStoreAreSearchable() {
    save("REWE", "Melk", 139, "02-12-2026");
    save("Lidl", "Boter", 199, "03-12-2026");
    assertEquals(1, catalog.receipts("02-12-2026", null).size());
    assertEquals(1, catalog.receipts("lidl", null).size());
    assertEquals(1, catalog.receipts("", ReceiptParser.dateMillis("03-12-2026")).size());
  }

  @Test
  public void oldReceiptIdsStillAppearAndCanReceivePhoto() {
    ReceiptDraft receipt = save("REWE", "Melk", 139, "02-12-2026");
    db.getWritableDatabase().execSQL("UPDATE receipt_items SET barcode='receipt:old-id'");
    db.product("receipt:old-id", "Melk", "");
    CatalogRepository.Product product = catalog.products("melk", "").get(0);
    assertEquals("Melk", product.name);
    catalog.image(product, "/private/melk.jpg");
    assertEquals("/private/melk.jpg", db.productImage("receipt:old-id"));
  }

  @Test
  public void variantsAreNotMerged() {
    save("REWE", "Melk 1L", 139, "02-12-2026");
    save("Lidl", "Melk 500ml", 119, "03-12-2026");
    assertEquals(2, catalog.products("melk", "").size());
  }

  @Test
  @Config(sdk = {23, 28})
  public void homeStartsAndContainsSearch() {
    save("REWE", "Melk", 139, "02-12-2026");
    try (org.robolectric.android.controller.ActivityController<MainActivity> controller =
        Robolectric.buildActivity(MainActivity.class).setup()) {
      assertNotNull(controller.get().findViewById(android.R.id.content));
      assertTrue(app.getSharedPreferences("appearance", 0).getBoolean("dark", false));
    }
  }
}
