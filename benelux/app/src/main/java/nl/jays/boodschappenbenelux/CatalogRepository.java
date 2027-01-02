package nl.jays.boodschappenbenelux;

import android.database.Cursor;
import java.util.*;
import java.math.*;

/** Read models are derived from saved receipt lines, never from an online catalog. */
final class CatalogRepository {
  static final class Product {
    String key, name, image = "";
    final Set<String> shops = new TreeSet<>();
    final ArrayList<Offer> offers = new ArrayList<>();
  }

  static final class Offer {
    String shop, receipt, barcode, date;
    long bought;
    int cents;
    Integer originalCents;
    long discountTotalCents, lineOriginalCents, linePaidCents;
    String quantity="1", quantityUnit="";
    boolean measured;

    boolean hasDiscount() { return originalCents != null && discountTotalCents > 0; }
  }

  private static final class PriceSummary {
    BigDecimal quantity = BigDecimal.ZERO;
    long gross, discount;
    String unit="";
    final Set<String> lines = new HashSet<>();
  }

  static final class Receipt {
    String id, shop;
    long bought, total;
  }

  private final Store db;

  CatalogRepository(Store db) {
    this.db = db;
  }

  static String key(String name) {
    return ReceiptParser.normalized(name).trim();
  }

  List<Product> products(String query, String shop) {
    Map<String, Product> map = new LinkedHashMap<>();
    String sql =
        "SELECT ri.label,ri.barcode,p.store,p.id,p.bought,pr.cents,COALESCE(pd.image_url,''),ri.quantity,ri.line_cents,ri.discount_cents,ri.line_id,ri.quantity_unit FROM"
            + " receipt_items ri JOIN purchases p ON p.id=ri.receipt_id LEFT JOIN products pd ON"
            + " pd.barcode=ri.barcode LEFT JOIN prices pr ON pr.purchase_id=p.id AND"
            + " pr.barcode=ri.barcode WHERE ri.type=? ORDER BY p.bought DESC,ri.label";
    Map<String, PriceSummary> summaries = new HashMap<>();
    try (Cursor c = db.getReadableDatabase().rawQuery(sql, new String[] {ReceiptParser.PRODUCT})) {
      Set<String> seen = new HashSet<>();
      while (c.moveToNext()) {
        String name = c.getString(0), k = key(name), store = c.getString(2);
        String priceKey = c.getString(3) + "|" + c.getString(1);
        PriceSummary summary = summaries.get(priceKey);
        if (summary == null) { summary = new PriceSummary(); summaries.put(priceKey, summary); }
        // Each stored receipt line contributes once, including repeated purchases of one barcode.
        if (summary.lines.add(c.getString(10))) {
          summary.quantity = summary.quantity.add(new BigDecimal(c.getString(7)));
          summary.gross += c.getLong(8);
          summary.discount += c.getLong(9);
          if(summary.unit.isEmpty())summary.unit=c.getString(11);
        }
        if (!key(name).contains(key(query)) || (!shop.isEmpty() && !store.equals(shop))) continue;
        Product product = map.get(k);
        if (product == null) {
          product = new Product();
          product.key = k;
          product.name = name;
          map.put(k, product);
        }
        product.shops.add(store);
        if (product.image.isEmpty() && !c.getString(6).isEmpty()) product.image = c.getString(6);
        if (c.isNull(5) || !seen.add(k + "|" + store + "|" + c.getString(3) + "|" + c.getString(1)))
          continue;
        Offer offer = new Offer();
        offer.shop = store;
        offer.receipt = c.getString(3);
        offer.bought = c.getLong(4);
        offer.cents = c.getInt(5);
        offer.barcode = c.getString(1);
        product.offers.add(offer);
      }
    }
    for (Product product : map.values()) for (Offer offer : product.offers) {
      PriceSummary summary = summaries.get(offer.receipt + "|" + offer.barcode);
      if(summary!=null){
        offer.lineOriginalCents=summary.gross;offer.linePaidCents=summary.gross-summary.discount;offer.quantity=summary.quantity.stripTrailingZeros().toPlainString();offer.quantityUnit=summary.unit;
        offer.measured=summary.unit.matches("kg|g|l|ml")||summary.quantity.stripTrailingZeros().scale()>0;
      }
      if (summary != null && summary.discount > 0 && summary.quantity.signum() > 0) {
        offer.originalCents = BigDecimal.valueOf(summary.gross).divide(summary.quantity, 0, RoundingMode.HALF_UP).intValueExact();
        offer.discountTotalCents = summary.discount;
      }
    }
    ArrayList<Product> result = new ArrayList<>(map.values());
    Collections.sort(result, (a, b) -> a.name.compareToIgnoreCase(b.name));
    return result;
  }

  List<Receipt> receipts(String query, Long date) {
    List<Receipt> rows = new ArrayList<>();
    try (Cursor c = db.purchases()) {
      while (c.moveToNext()) {
        Receipt row = new Receipt();
        row.id = c.getString(0);
        row.shop = c.getString(1);
        row.bought = c.getLong(2);
        row.total = c.isNull(4) ? c.getLong(3) : c.getLong(4);
        String formatted =
            new java.text.SimpleDateFormat("dd-MM-yyyy", Locale.ROOT).format(new Date(row.bought));
        if (!key(row.shop + " " + formatted).contains(key(query))) continue;
        if (date != null
            && !formatted.equals(
                new java.text.SimpleDateFormat("dd-MM-yyyy", Locale.ROOT).format(new Date(date))))
          continue;
        rows.add(row);
      }
    }
    return rows;
  }

  Set<String> shops(String query) {
    Set<String> rows = new TreeSet<>();
    for (Receipt r : receipts("", null)) if (key(r.shop).contains(key(query))) rows.add(r.shop);
    return rows;
  }

  void image(Product product, String path) {
    image(product.key, path);
  }

  void image(String productKey, String path) {
    // Update all historical catalog aliases without altering receipt lines or prices.
    android.database.sqlite.SQLiteDatabase d = db.getWritableDatabase();
    d.beginTransaction();
    try (Cursor c = d.rawQuery("SELECT barcode,name FROM products", null)) {
      while (c.moveToNext())
        if (key(c.getString(1)).equals(productKey)) {
          android.content.ContentValues values = new android.content.ContentValues();
          values.put("image_url", path);
          d.update("products", values, "barcode=?", new String[] {c.getString(0)});
        }
      d.setTransactionSuccessful();
    } finally {
      d.endTransaction();
    }
  }
}
