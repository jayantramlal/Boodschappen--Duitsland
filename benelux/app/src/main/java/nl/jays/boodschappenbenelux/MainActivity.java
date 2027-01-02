package nl.jays.boodschappenbenelux;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import androidx.core.content.FileProvider;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

/** Edition 2: receipt-based catalog, simple search and a separate receipt gallery. */
public class MainActivity extends Activity {
  private final AppPalette c = AppPalette.DARK;
  private Store store;
  private CatalogRepository catalog;
  private LinearLayout root, body, controls;
  private String tab = "Producten", query = "", shop = "", pendingProduct = "", pendingShop = "";
  private Long date;
  private boolean previews = true;
  private EditText search;
  private final ExecutorService images = Executors.newSingleThreadExecutor();
  private final ExecutorService discountChecks = Executors.newSingleThreadExecutor();
  private boolean checkingDiscounts;
  private String discountCheckMessage="";
  private int generation;
  private final android.util.LruCache<String, Bitmap> cache =
      new android.util.LruCache<String, Bitmap>(12 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap image) {
          return image.getAllocationByteCount();
        }
      };

  @Override
  public void onCreate(Bundle state) {
    getSharedPreferences("appearance", 0).edit().putBoolean("dark", true).apply();
    setTheme(R.style.BeneluxDarkTheme);
    super.onCreate(state);
    store = new Store(this);
    catalog = new CatalogRepository(store);
    getWindow()
        .getDecorView()
        .setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    getWindow().setStatusBarColor(c.canvas);
    getWindow().setNavigationBarColor(c.card);
    if (state != null) {
      tab = state.getString("tab", "Producten");
      query = state.getString("query", "");
      shop = state.getString("shop", "");
      pendingProduct = state.getString("pendingProduct", "");
      pendingShop = state.getString("pendingShop", "");
      if (state.containsKey("date")) date = state.getLong("date");
    }
    previews = getPreferences(0).getBoolean("previews", true);
    render();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (body != null) populate();
    if (!checkingDiscounts && !discountChecks.isShutdown()) {
      checkingDiscounts = true;
      if(body!=null)populate();
      Context app = getApplicationContext();
      discountChecks.execute(() -> {
        String message;
        try { ReceiptFiles receiptFiles = new ReceiptFiles(app); receiptFiles.checkAutomaticDiscounts(); message=receiptFiles.automaticCheckMessage(); }
        catch (Exception e) { message="De automatische boncontrole is niet voltooid. Open het overzicht opnieuw om het nogmaals te proberen."; android.util.Log.w("MainActivity", "Kortingen controleren niet voltooid", e); }
        final String resultMessage=message;
        runOnUiThread(() -> {
          checkingDiscounts = false;
          discountCheckMessage=resultMessage;
          if (!isDestroyed() && !isFinishing() && body != null) populate();
        });
      });
    }
  }

  @Override
  protected void onSaveInstanceState(Bundle b) {
    super.onSaveInstanceState(b);
    b.putString("tab", tab);
    b.putString("query", query);
    b.putString("shop", shop);
    b.putString("pendingProduct", pendingProduct);
    b.putString("pendingShop", pendingShop);
    if (date != null) b.putLong("date", date);
  }

  @Override
  protected void onDestroy() {
    generation++;
    images.shutdown();
    discountChecks.shutdown();
    store.close();
    super.onDestroy();
  }

  private int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  private GradientDrawable shape(int color) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(18));
    d.setStroke(dp(1), c.border);
    return d;
  }

  private TextView text(String value, int size, int color) {
    TextView t = new TextView(this);
    t.setText(value);
    t.setTextColor(color);
    t.setTextSize(size);
    return t;
  }

  private void label(LinearLayout parent, String value, int size, int color) {
    TextView t = text(value, size, color);
    t.setPadding(0, dp(5), 0, dp(5));
    parent.addView(t);
  }

  private Button button(String value, Runnable action) {
    Button b = new Button(this);
    if (value.equals("Bon scannen")) b.setTag("scanReceipt");
    b.setText(value);
    b.setAllCaps(false);
    b.setTextSize(14);
    b.setTextColor(c.accent);
    b.setMinHeight(dp(48));
    b.setBackgroundTintList(null);
    b.setBackground(shape(c.soft));
    b.setOnClickListener(v -> action.run());
    return b;
  }

  private void addButton(LinearLayout parent, String value, Runnable action) {
    Button b = button(value, action);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.topMargin = dp(8);
    parent.addView(b, lp);
  }

  private LinearLayout card(LinearLayout parent) {
    LinearLayout item = new LinearLayout(this);
    item.setOrientation(1);
    item.setPadding(dp(16), dp(12), dp(16), dp(12));
    item.setBackground(shape(c.card));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = dp(12);
    parent.addView(item, lp);
    return item;
  }

  private void navigate(String next) {
    tab = next;
    query = "";
    shop = "";
    date = null;
    render();
  }

  private void render() {
    root = new LinearLayout(this);
    root.setOrientation(1);
    root.setBackgroundColor(c.canvas);
    setContentView(root);
    root.setOnApplyWindowInsetsListener(
        (v, insets) -> {
          v.setPadding(
              insets.getSystemWindowInsetLeft(),
              insets.getSystemWindowInsetTop(),
              insets.getSystemWindowInsetRight(),
              insets.getSystemWindowInsetBottom());
          return insets.consumeSystemWindowInsets();
        });
    LinearLayout header = new LinearLayout(this);
    header.setPadding(dp(16), dp(12), dp(16), dp(8));
    header.setGravity(Gravity.CENTER_VERTICAL);
    TextView title = text(tab, 28, c.ink);
    title.setTypeface(null, 1);
    header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
    header.addView(
        button(
            "Bon scannen",
            () ->
                startActivity(new Intent(this, ReceiptActivity.class).putExtra("capture", true))));
    root.addView(header);
    LinearLayout searchRow = new LinearLayout(this);
    searchRow.setPadding(dp(16), dp(4), dp(16), dp(10));
    search = new EditText(this);
    search.setTag("catalogSearch");
    search.setSingleLine(true);
    search.setTextSize(16);
    search.setTextColor(c.ink);
    search.setHintTextColor(c.muted);
    search.setBackground(shape(c.card));
    search.setPadding(dp(14), dp(12), dp(14), dp(12));
    search.setHint(
        tab.equals("Bonnen")
            ? "Zoek winkel of datum"
            : tab.equals("Winkels") ? "Zoek een winkel" : "Zoek een product van je bon");
    search.setContentDescription(search.getHint());
    search.setText(query);
    searchRow.addView(search, new LinearLayout.LayoutParams(-1, -2));
    root.addView(searchRow);
    controls = new LinearLayout(this);
    controls.setOrientation(1);
    controls.setPadding(dp(16), 0, dp(16), dp(8));
    root.addView(controls);
    filters();
    ScrollView scroll = new ScrollView(this);
    body = new LinearLayout(this);
    body.setOrientation(1);
    body.setPadding(dp(16), dp(8), dp(16), dp(8));
    scroll.addView(body);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    LinearLayout nav = new LinearLayout(this);
    nav.setBackgroundColor(c.card);
    for (String name : new String[] {"Producten", "Winkels", "Vergelijken", "Bonnen"}) {
      Button b = button(name, () -> navigate(name));
      b.setTag("nav:" + name);
      b.setTextSize(11);
      b.setPadding(0, 0, 0, 0);
      b.setTextColor(tab.equals(name) ? c.ink : c.muted);
      b.setBackground(shape(tab.equals(name) ? c.soft : c.card));
      nav.addView(b, new LinearLayout.LayoutParams(0, dp(58), 1));
    }
    root.addView(nav);
    search.addTextChangedListener(
        new TextWatcher() {
          public void beforeTextChanged(CharSequence s, int a, int count, int after) {}

          public void onTextChanged(CharSequence s, int start, int before, int count) {
            query = s.toString();
            populate();
          }

          public void afterTextChanged(Editable e) {}
        });
    populate();
  }

  private void filters() {
    controls.removeAllViews();
    if (!shop.isEmpty())
      addButton(
          controls,
          shop + "  ×  Alle winkels",
          () -> {
            shop = "";
            filters();
            populate();
          });
    if (tab.equals("Bonnen")) {
      LinearLayout row = new LinearLayout(this);
      row.addView(
          button(
              date == null ? "Kies datum" : format(date) + " ×",
              () -> {
                if (date != null) {
                  date = null;
                  filters();
                  populate();
                  return;
                }
                Calendar now = Calendar.getInstance();
                new DatePickerDialog(
                        this,
                        (view, y, m, d) -> {
                          Calendar day = Calendar.getInstance();
                          day.set(y, m, d, 0, 0, 0);
                          day.set(Calendar.MILLISECOND, 0);
                          date = day.getTimeInMillis();
                          filters();
                          populate();
                        },
                        now.get(Calendar.YEAR),
                        now.get(Calendar.MONTH),
                        now.get(Calendar.DAY_OF_MONTH))
                    .show();
              }),
          new LinearLayout.LayoutParams(0, -2, 1));
      row.addView(button("Winkel", this::chooseShop), new LinearLayout.LayoutParams(0, -2, 1));
      controls.addView(row);
      Switch mode = new Switch(this);
      mode.setTag("receiptPreviewMode");
      mode.setText("Bonafbeeldingen direct tonen");
      mode.setTextColor(c.muted);
      mode.setChecked(previews);
      mode.setPadding(0, dp(12), 0, 0);
      mode.setOnCheckedChangeListener(
          (b, on) -> {
            previews = on;
            getPreferences(0).edit().putBoolean("previews", on).apply();
            populate();
          });
      controls.addView(mode);
    } else if (tab.equals("Producten") || tab.equals("Vergelijken"))
      addButton(controls, "Filter op winkel", this::chooseShop);
  }

  private void chooseShop() {
    ArrayList<String> names = new ArrayList<>(catalog.shops(""));
    names.add(0, "Alle winkels");
    new AlertDialog.Builder(this)
        .setTitle("Winkel kiezen")
        .setItems(
            names.toArray(new String[0]),
            (d, n) -> {
              shop = n == 0 ? "" : names.get(n);
              filters();
              populate();
            })
        .setNegativeButton("Annuleren", null)
        .show();
  }

  private void populate() {
    if (isFinishing()) return;
    generation++;
    body.removeAllViews();
    try {
      if (tab.equals("Bonnen")) {
        showReceipts();
        return;
      }
      if (tab.equals("Winkels")) {
        showShops();
        return;
      }
      List<CatalogRepository.Product> products = catalog.products(query, shop);
      if (products.isEmpty()) {
        if(query.isEmpty()&&shop.isEmpty()&&!catalog.receipts("",null).isEmpty()){
          if(checkingDiscounts){empty("Bon wordt opnieuw gelezen", "Producten, gewichten en kortingen worden automatisch gecontroleerd. De resultaten verschijnen hier zodra dit klaar is.");return;}
          empty("Bonnen opgeslagen, nog geen producten", discountCheckMessage.isEmpty()?"De opgeslagen bonnen bevatten nog geen herkende producten. Open je bon en kies Bon opnieuw herkennen om producten en kortingen samen uit de originele foto te halen.":discountCheckMessage);
          addButton(body,"Bonnen controleren",()->navigate("Bonnen"));
          try { label(body,"Versie "+getPackageManager().getPackageInfo(getPackageName(),0).versionName,12,c.muted); } catch(Exception ignored){}
          return;
        }
        empty(
            query.isEmpty() ? "Je producten beginnen bij een bon" : "Geen producten gevonden",
            query.isEmpty()
                ? "Scan een bon, controleer de regels en sla op. Je producten verschijnen hier"
                    + " automatisch."
                : "Probeer een deel van de productnaam of kies een andere winkel.");
        return;
      }
      label(body, products.size() + " producten uit je opgeslagen bonnen", 13, c.muted);
      if (tab.equals("Vergelijken"))
        label(
            body,
            "Historische bonprijzen per stuk of ingevoerd aantal. Controleer zelf inhoud en"
                + " variant; namen bewijzen niet dat producten gelijk zijn.",
            14,
            c.muted);
      for (CatalogRepository.Product product : products) {
        LinearLayout item = card(body);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(
            picture(product.image, "Productfoto toevoegen", 88, () -> photoProduct(product.key)),
            new LinearLayout.LayoutParams(dp(88), dp(88)));
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(1);
        info.setPadding(dp(14), 0, 0, 0);
        label(info, product.name, 19, c.ink);
        label(info, android.text.TextUtils.join(" · ", product.shops), 13, c.muted);
        row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        item.addView(row);
        if (tab.equals("Vergelijken")) offers(item, product, false);
        else {
          if (!product.offers.isEmpty()) {
            CatalogRepository.Offer offer = product.offers.get(0);
            priceBlock(item, offer);
            label(item, offer.shop + " · " + format(offer.bought), 13, c.muted);
          }
          addButton(item, "Bekijk product en prijzen", () -> productDetail(product));
        }
      }
    } catch (Exception e) {
      empty(
          "Overzicht kon niet laden",
          "Je opgeslagen gegevens blijven bewaard. Probeer het scherm opnieuw te openen.");
    }
  }

  private void empty(String title, String note) {
    LinearLayout item = card(body);
    label(item, title, 22, c.ink);
    label(item, note, 16, c.muted);
  }

  private void showShops() {
    Set<String> names = catalog.shops(query);
    if (names.isEmpty()) {
      empty(
          "Nog geen winkel gevonden",
          "Hier verschijnen alleen winkels waarvan je een bon hebt opgeslagen.");
      return;
    }
    for (String name : names) {
      LinearLayout item = card(body);
      String logo = getPreferences(0).getString("logo:" + name, "");
      item.addView(shopLogo(name, logo), new LinearLayout.LayoutParams(dp(80), dp(80)));
      label(item, name, 23, c.ink);
      int count = 0;
      for (CatalogRepository.Receipt receipt : catalog.receipts("", null))
        if (receipt.shop.equals(name)) count++;
      label(item, count + " opgeslagen bonnen", 14, c.muted);
      addButton(
          item,
          "Producten bekijken",
          () -> {
            tab = "Producten";
            query = "";
            shop = name;
            render();
          });
      addButton(
          item,
          "Bonnen bekijken",
          () -> {
            tab = "Bonnen";
            query = "";
            shop = name;
            render();
          });
    }
  }

  private View shopLogo(String name, String path) {
    Runnable choose =
        () -> {
          pendingShop = name;
          pendingProduct = "";
          pick();
        };
    if (!path.isEmpty()) return picture(path, "Winkellogo wijzigen: " + name, 80, choose);
    String lower = name.toLowerCase(Locale.ROOT);
    String resource = "";
    if (lower.contains("lidl")) resource = "lidl";
    else if (lower.contains("rewe")) resource = "rewe";
    else if (lower.contains("kaufland")) resource = "kaufland";
    else if (lower.contains("edeka")) resource = "edeka";
    else if (lower.contains("albert heijn") || lower.equals("ah")) resource = "albertheijn";
    int id = getResources().getIdentifier("logo_" + resource, "drawable", getPackageName());
    if (id == 0) return picture("", "Winkellogo toevoegen", 80, choose);
    ImageView logo = new ImageView(this);
    logo.setImageResource(id);
    logo.setPadding(dp(8), dp(8), dp(8), dp(8));
    logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
    logo.setContentDescription(name + " logo wijzigen");
    logo.setOnClickListener(v -> choose.run());
    return logo;
  }

  private void showReceipts() {
    List<CatalogRepository.Receipt> receipts = catalog.receipts(query, date);
    int count = 0;
    LinearLayout columns = new LinearLayout(this);
    LinearLayout left = new LinearLayout(this), right = new LinearLayout(this);
    left.setOrientation(1);
    right.setOrientation(1);
    columns.addView(left, new LinearLayout.LayoutParams(0, -2, 1));
    LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(0, -2, 1);
    rightParams.leftMargin = dp(10);
    columns.addView(right, rightParams);
    body.addView(columns);
    for (CatalogRepository.Receipt receipt : receipts) {
      if (!shop.isEmpty() && !shop.equals(receipt.shop)) continue;
      LinearLayout item = card(count++ % 2 == 0 ? left : right);
      item.setPadding(dp(10), dp(10), dp(10), dp(10));
      if (previews) {
        try {
          ReceiptDraft draft = new ReceiptFiles(this).purchase(receipt.id);
          if (!draft.pages.isEmpty())
            item.addView(
                picture(
                    new ReceiptFiles(this).page(draft, draft.pages.get(0)).getAbsolutePath(),
                    "Bonafbeelding openen",
                    180,
                    () -> openImage(receipt.id, 0)),
                new LinearLayout.LayoutParams(-1, dp(180)));
          else label(item, "Zonder afbeelding", 13, c.muted);
        } catch (Exception e) {
          label(item, "Afbeelding ontbreekt", 13, c.muted);
        }
      }
      label(item, receipt.shop, 19, c.ink);
      label(item, format(receipt.bought), 13, c.muted);
      label(item, money(receipt.total), 17, c.accent);
      addButton(
          item,
          "Bon openen",
          () ->
              startActivity(
                  new Intent(this, ReceiptActivity.class).putExtra("purchaseId", receipt.id)));
      Button delete=button("Bon verwijderen",()->confirmDeleteReceipt(receipt));
      delete.setTag("deleteReceipt:"+receipt.id);delete.setTextColor(Color.rgb(236,141,132));
      LinearLayout.LayoutParams deleteParams=new LinearLayout.LayoutParams(-1,-2);deleteParams.topMargin=dp(8);item.addView(delete,deleteParams);
      item.setOnLongClickListener(
          v -> {
            openImage(receipt.id, 0);
            return true;
          });
    }
    if (count == 0)
      empty("Geen bonnen gevonden", "Scan je eerste bon of pas de winkel en datum aan.");
  }

  private void confirmDeleteReceipt(CatalogRepository.Receipt receipt){
    new AlertDialog.Builder(this).setTitle("Bon verwijderen?")
        .setMessage("Deze bon, de bonfoto’s en de bijbehorende productprijzen worden verwijderd. Producten die ook op andere bonnen staan, blijven zichtbaar.")
        .setNegativeButton("Annuleren",null).setPositiveButton("Verwijderen",(dialog,which)->{
          try{boolean removed=new ReceiptFiles(getApplicationContext()).deleteSavedPurchase(receipt.id);populate();toast(removed?"Bon verwijderd":"Deze bon was al verwijderd");}
          catch(Exception e){new AlertDialog.Builder(this).setTitle("Verwijderen niet gelukt").setMessage("De bon kon niet worden verwijderd. Probeer het opnieuw.").setPositiveButton("Sluiten",null).show();}
        }).show();
  }

  private void productDetail(CatalogRepository.Product product) {
    LinearLayout content = new LinearLayout(this);
    content.setOrientation(1);
    content.setPadding(dp(18), dp(8), dp(18), dp(18));
    content.setBackgroundColor(c.canvas);
    content.addView(
        picture(product.image, "Productfoto toevoegen", 160, () -> photoProduct(product.key)),
        new LinearLayout.LayoutParams(-1, dp(160)));
    addButton(content, "Productfoto kiezen", () -> photoProduct(product.key));
    label(content, "Prijzen uit je bonnen", 20, c.ink);
    label(
        content, "Controleer inhoud en variant. Bonprijzen zijn historische prijzen.", 14, c.muted);
    offers(content, product, true);
    ScrollView sc = new ScrollView(this);
    sc.addView(content);
    new AlertDialog.Builder(this)
        .setTitle(product.name)
        .setView(sc)
        .setPositiveButton("Sluiten", null)
        .show();
  }

  private void offers(LinearLayout parent, CatalogRepository.Product product, boolean history) {
    List<CatalogRepository.Offer> offers = new ArrayList<>();
    Set<String> shops = new HashSet<>();
    for (CatalogRepository.Offer offer : product.offers)
      if (history || shops.add(offer.shop)) offers.add(offer);
    if (!history) Collections.sort(offers, (a, b) -> Integer.compare(a.cents, b.cents));
    for (CatalogRepository.Offer offer : offers) {
      LinearLayout card = new LinearLayout(this);
      card.setOrientation(1);
      card.setPadding(dp(12), dp(8), dp(12), dp(8));
      card.setBackground(shape(c.soft));
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
      lp.topMargin = dp(8);
      parent.addView(card, lp);
      label(card, offer.shop + " · " + format(offer.bought), 14, c.ink);
      priceBlock(card, offer);
      Button open = button("Bon bekijken / korting wijzigen", () -> startActivity(
          new Intent(this, ReceiptActivity.class).putExtra("purchaseId", offer.receipt)));
      card.addView(open, new LinearLayout.LayoutParams(-1, -2));
    }
    if (offers.isEmpty()) label(parent, "Geen bruikbare prijs op deze bon", 14, c.muted);
  }

  /** Draw the requested diagonal strike across the original price only. */
  private static final class OriginalPriceView extends TextView {
    private final Paint strike = new Paint(Paint.ANTI_ALIAS_FLAG);
    OriginalPriceView(Context context) { super(context); }
    @Override protected void onDraw(Canvas canvas) {
      super.onDraw(canvas);
      strike.setColor(getCurrentTextColor());
      strike.setStrokeWidth(getResources().getDisplayMetrics().density * 1.5f);
      float size = getTextSize();
      canvas.drawLine(getCompoundPaddingLeft(), getBaseline() - size * .15f,
          getWidth() - getCompoundPaddingRight(), getBaseline() - size * .75f, strike);
    }
  }

  private void priceBlock(LinearLayout parent, CatalogRepository.Offer offer) {
    String key = offer.receipt + ":" + offer.barcode;
    long displayPaid=offer.measured?offer.linePaidCents:offer.cents;
    long displayOriginal=offer.measured?offer.lineOriginalCents:(offer.originalCents==null?offer.cents:offer.originalCents);
    if(offer.measured)label(parent,offer.quantity.replace('.',',')+" "+(offer.quantityUnit.isEmpty()?"eenheid":offer.quantityUnit),13,c.muted);
    LinearLayout prices = new LinearLayout(this);
    prices.setGravity(Gravity.CENTER_VERTICAL);
    if (offer.hasDiscount()) {
      TextView original = new OriginalPriceView(this);
      original.setText(money(displayOriginal));
      original.setTextSize(17);
      original.setTextColor(c.muted);
      original.setContentDescription("Oorspronkelijke prijs " + money(displayOriginal));
      original.setTag("originalPrice:" + key);
      original.setPadding(0, dp(5), dp(14), dp(5));
      prices.addView(original, new LinearLayout.LayoutParams(-2, -2));
    }
    TextView paid = text(money(displayPaid), offer.hasDiscount() ? 23 : 18, c.accent);
    paid.setTypeface(null, 1);
    paid.setTag("paidPrice:" + key);
    paid.setContentDescription((offer.hasDiscount() ? "Aanbiedingsprijs " : "Prijs ") + money(displayPaid));
    paid.setPadding(0, dp(5), 0, dp(5));
    prices.addView(paid, new LinearLayout.LayoutParams(0, -2, 1));
    parent.addView(prices, new LinearLayout.LayoutParams(-1, -2));
    if(offer.measured&&!offer.quantityUnit.isEmpty())label(parent,money(offer.cents)+" per "+offer.quantityUnit,13,c.muted);
  }

  private void openImage(String id, int index) {
    try {
      ReceiptFiles files = new ReceiptFiles(this);
      ReceiptDraft receipt = files.purchase(id);
      if (receipt.pages.isEmpty()) {
        toast("Deze bon heeft geen opgeslagen afbeelding");
        return;
      }
      File file = files.page(receipt, receipt.pages.get(index));
      if (!file.isFile()) throw new IOException();
      LinearLayout view = new LinearLayout(this);
      view.setOrientation(1);
      view.setPadding(dp(8), dp(8), dp(8), dp(8));
      label(view, "Knijp om te zoomen · sleep om te lezen", 13, c.muted);
      view.addView(
          picture(file.getAbsolutePath(), "Originele bon", 520, null),
          new LinearLayout.LayoutParams(-1, dp(520)));
      ScrollView scroll = new ScrollView(this);
      scroll.addView(view);
      AlertDialog.Builder dialog =
          new AlertDialog.Builder(this)
              .setTitle(receipt.shop + " · " + (index + 1) + " / " + receipt.pages.size())
              .setView(scroll)
              .setNegativeButton("Sluiten", null)
              .setNeutralButton(
                  "Open in andere app",
                  (d, w) -> {
                    try {
                      Uri uri =
                          FileProvider.getUriForFile(
                              this, getPackageName() + ".receiptfiles", file);
                      startActivity(
                          new Intent(Intent.ACTION_VIEW)
                              .setDataAndType(uri, "image/jpeg")
                              .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                    } catch (ActivityNotFoundException e) {
                      toast("Geen app beschikbaar om afbeeldingen te openen");
                    }
                  });
      if (index + 1 < receipt.pages.size())
        dialog.setPositiveButton("Volgende", (d, w) -> openImage(id, index + 1));
      else if (index > 0) dialog.setPositiveButton("Eerste pagina", (d, w) -> openImage(id, 0));
      dialog.show();
    } catch (Exception e) {
      toast("Bonafbeelding kon niet worden geopend");
    }
  }

  private View picture(String path, String description, int size, Runnable click) {
    FrameLayout frame = new FrameLayout(this);
    frame.setBackground(shape(c.soft));
    TextView placeholder = text(description, 13, c.muted);
    placeholder.setGravity(Gravity.CENTER);
    placeholder.setPadding(dp(10), dp(8), dp(10), dp(8));
    frame.addView(placeholder, new FrameLayout.LayoutParams(-1, -1));
    frame.setContentDescription(description);
    if (click != null) frame.setOnClickListener(v -> click.run());
    if (path != null && !path.isEmpty() && !path.startsWith("http")) {
      ImageView image = size == 520 ? new ZoomImageView(this) : new ImageView(this);
      if (size != 520) image.setScaleType(ImageView.ScaleType.FIT_CENTER);
      frame.addView(image, new FrameLayout.LayoutParams(-1, -1));
      final int version = generation;
      Bitmap cached = cache.get(path);
      if (cached != null) {
        image.setImageBitmap(cached);
        placeholder.setVisibility(View.GONE);
      } else if (!images.isShutdown())
        images.execute(
            () -> {
              if (version != generation) return;
              try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(path, o);
                int sample = 1;
                while (Math.max(o.outWidth, o.outHeight) / sample
                    > (size == 520 ? 3000 : Math.max(500, dp(size) * 2))) sample *= 2;
                o.inJustDecodeBounds = false;
                o.inSampleSize = sample;
                Bitmap bitmap = BitmapFactory.decodeFile(path, o);
                runOnUiThread(
                    () -> {
                      if (bitmap != null && !isDestroyed()) {
                        cache.put(path, bitmap);
                        if (version == generation) {
                          image.setImageBitmap(bitmap);
                          placeholder.setVisibility(View.GONE);
                        }
                      }
                    });
              } catch (Exception ignored) {
              }
            });
    }
    return frame;
  }

  private void photoProduct(String key) {
    pendingProduct = key;
    pendingShop = "";
    pick();
  }

  private void pick() {
    try {
      startActivityForResult(
          new Intent(Intent.ACTION_OPEN_DOCUMENT)
              .setType("image/*")
              .addCategory(Intent.CATEGORY_OPENABLE),
          812);
    } catch (ActivityNotFoundException e) {
      toast("Geen fotokiezer beschikbaar");
    }
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request != 812 || result != RESULT_OK || data == null || data.getData() == null) return;
    Uri uri = data.getData();
    String productKey = pendingProduct, shopName = pendingShop;
    android.content.SharedPreferences preferences = getPreferences(0);
    pendingProduct = "";
    pendingShop = "";
    images.execute(
        () -> {
          try {
            ReceiptFiles files = new ReceiptFiles(getApplicationContext());
            ReceiptDraft temporary = new ReceiptDraft();
            ReceiptDraft.Page page = files.importImage(temporary, uri);
            File source = files.page(temporary, page);
            File folder = new File(getFilesDir(), "catalog-images");
            if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException();
            File destination = new File(folder, UUID.randomUUID() + ".jpg");
            if (!source.renameTo(destination)) throw new IOException();
            files.folder(temporary).delete();
            // Persist outside the Activity: rotating while importing must not lose the photo.
            if (!shopName.isEmpty()) {
              if (!preferences
                  .edit()
                  .putString("logo:" + shopName, destination.getAbsolutePath())
                  .commit()) throw new IOException();
            } else {
              Store imageStore = new Store(getApplicationContext());
              try {
                new CatalogRepository(imageStore).image(productKey, destination.getAbsolutePath());
              } finally {
                imageStore.close();
              }
            }
            runOnUiThread(
                () -> {
                  if (!isDestroyed()) {
                    populate();
                    toast("Afbeelding opgeslagen");
                  }
                });
          } catch (Exception e) {
            runOnUiThread(
                () -> {
                  if (!isDestroyed()) toast("Foto kon niet worden opgeslagen");
                });
          }
        });
  }

  private String money(long cents) {
    return String.format(new Locale("nl", "NL"), "€ %.2f", cents / 100.0);
  }

  private String format(long time) {
    return new SimpleDateFormat("dd-MM-yyyy", Locale.ROOT).format(new Date(time));
  }

  private void toast(String message) {
    Toast.makeText(this, message, Toast.LENGTH_LONG).show();
  }
}


