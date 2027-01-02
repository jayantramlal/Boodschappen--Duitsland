package nl.jays.boodschappenbenelux;

import static org.junit.Assert.*;

import android.app.Application;
import android.graphics.*;
import android.view.View;
import android.widget.*;
import java.io.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, qualifiers = "w360dp-h720dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class CatalogPreviewTest {
  @Test
  public void searchNavigationAndGalleryPreferenceSurviveRecreation() throws Exception {
    Application app = RuntimeEnvironment.getApplication();
    app.deleteDatabase("benelux.db");
    Store db = new Store(app);
    ReceiptDraft receipt = new ReceiptDraft();
    receipt.shop = "REWE";
    receipt.date = "12-12-2026";
    receipt.lines.add(new ReceiptParser.Line("Volle melk 1L", 129));
    receipt.lines.add(new ReceiptParser.Line("Pasta penne 500g", 149));
    new ReceiptFiles(app).archive(receipt);
    db.savePurchase(receipt, "preview");
    db.close();
    ActivityController<MainActivity> controller =
        Robolectric.buildActivity(MainActivity.class).setup();
    for (String name : new String[] {"Producten", "Winkels", "Vergelijken", "Bonnen"}) {
      View root = controller.get().findViewById(android.R.id.content);
      View button = root.findViewWithTag("nav:" + name);
      assertNotNull(button);
      button.performClick();
      org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
      root = controller.get().findViewById(android.R.id.content);
      root.measure(
          View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
          View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY));
      root.layout(0, 0, 360, 720);
      EditText search = root.findViewWithTag("catalogSearch");
      assertNotNull(search);
      android.graphics.Rect visible = new android.graphics.Rect();
      assertTrue(name + " search must remain visible", search.getGlobalVisibleRect(visible));
      assertTrue(name + " search width", visible.width() > 200);
      assertTrue(name + " search height", visible.height() >= 40);
      View scan = root.findViewWithTag("scanReceipt");
      assertNotNull(scan);
      assertTrue(name + " scan must remain visible", scan.getGlobalVisibleRect(visible));
      assertTrue(visible.width() > 70 && visible.height() >= 40);
      Bitmap image = Bitmap.createBitmap(360, 720, Bitmap.Config.ARGB_8888);
      root.draw(new Canvas(image));
      File directory = new File("build/receipt-qa");
      assertTrue(directory.isDirectory() || directory.mkdirs());
      try (FileOutputStream out =
          new FileOutputStream(new File(directory, "edition2-" + name + ".png"))) {
        assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, out));
      }
      image.recycle();
    }
    View root = controller.get().findViewById(android.R.id.content);
    Switch mode = root.findViewWithTag("receiptPreviewMode");
    mode.setChecked(false);
    EditText search = root.findViewWithTag("catalogSearch");
    search.setText("REWE");
    controller.recreate();
    root = controller.get().findViewById(android.R.id.content);
    assertEquals("REWE", ((EditText) root.findViewWithTag("catalogSearch")).getText().toString());
    assertFalse(((Switch) root.findViewWithTag("receiptPreviewMode")).isChecked());
    controller.pause().stop().destroy();
  }
}
