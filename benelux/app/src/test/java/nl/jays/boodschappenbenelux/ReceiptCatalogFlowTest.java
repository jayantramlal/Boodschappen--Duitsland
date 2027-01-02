package nl.jays.boodschappenbenelux;

import static org.junit.Assert.*;

import android.app.Application;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

/** Exercises the actual save button and the visible tab contents, across lifecycle transitions. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {23, 28, 35})
public class ReceiptCatalogFlowTest {
  @Test
  public void savingReceiptPopulatesAllTabsAndSurvivesProcessStyleRestart() throws Exception {
    Application app = RuntimeEnvironment.getApplication();
    app.deleteDatabase("benelux.db");
    ReceiptFiles files = new ReceiptFiles(app);
    files.clear();
    ReceiptDraft draft = new ReceiptDraft();
    draft.shop = "REWE";
    draft.date = "12-12-2026";
    draft.totalText = "3.78";
    ReceiptParser.Line milk = new ReceiptParser.Line("Volle melk 1L", 258);
    milk.quantity = "2";
    milk.unitCents = 129;
    draft.lines.add(milk);
    draft.lines.add(new ReceiptParser.Line("Boter 250g", 120));
    files.save(draft);

    ActivityController<MainActivity> home = Robolectric.buildActivity(MainActivity.class).setup();
    try {
      assertTrue(hasText(content(home), "Je producten beginnen bij een bon"));
      home.pause().stop();
      ActivityController<ReceiptActivity> review =
          Robolectric.buildActivity(ReceiptActivity.class).setup();
      try {
        Button save = content(review).findViewWithTag("saveAll");
        assertNotNull(save);
        assertTrue(save.isEnabled());
        save.performClick();
        assertTrue("Actual save must finish review", review.get().isFinishing());
        assertNull("Saved receipt must no longer be a draft", files.load());
        assertEquals(2, files.purchase(draft.id).lines.size());
      } finally {
        review.pause().stop().destroy();
      }
      home.restart().start().resume().visible();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      assertTabs(home);
      home.recreate();
      assertTabs(home);
    } finally {
      home.pause().stop().destroy();
    }
    ActivityController<MainActivity> reopened =
        Robolectric.buildActivity(MainActivity.class).setup();
    try {
      assertTabs(reopened);
    } finally {
      reopened.pause().stop().destroy();
    }
  }

  private void assertTabs(ActivityController<MainActivity> home) {
    for (String tab : new String[] {"Producten", "Vergelijken", "Winkels", "Bonnen"}) {
      View nav = content(home).findViewWithTag("nav:" + tab);
      assertNotNull(nav);
      nav.performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      View root = content(home);
      assertFalse(tab, hasText(root, "Je producten beginnen bij een bon"));
      assertFalse(tab, hasText(root, "Overzicht kon niet laden"));
      if (tab.equals("Producten") || tab.equals("Vergelijken")) {
        assertTrue(tab + " must show saved milk", hasText(root, "Volle melk 1L"));
        assertTrue(tab + " must show saved butter", hasText(root, "Boter 250g"));
        assertTrue(tab + " must show milk unit price", containsText(root, "1,29"));
      } else {
        assertTrue(tab + " must show saved store", hasText(root, "REWE"));
      }
    }
  }

  private View content(ActivityController<? extends android.app.Activity> controller) {
    return controller.get().findViewById(android.R.id.content);
  }

  private boolean hasText(View root, String text) {
    if (root instanceof TextView && ((TextView) root).getText().toString().equals(text)) return true;
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = 0; i < group.getChildCount(); i++)
        if (hasText(group.getChildAt(i), text)) return true;
    }
    return false;
  }

  private boolean containsText(View root, String text) {
    if (root instanceof TextView && ((TextView) root).getText().toString().contains(text)) return true;
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = 0; i < group.getChildCount(); i++)
        if (containsText(group.getChildAt(i), text)) return true;
    }
    return false;
  }
}
