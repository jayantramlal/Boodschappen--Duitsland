package nl.jays.boodschappenbenelux;
import static org.junit.Assert.*;
import java.util.*;
import org.junit.Test;
public class ReceiptTextLayoutTest {
  @Test public void actualAndroidOcrBoxesKeepWeightedProductSeparateFromHeaders(){
    ArrayList<ReceiptTextLayout.Fragment> boxes=new ArrayList<>();
    boxes.add(new ReceiptTextLayout.Fragment("P",25,411,44,437));
    boxes.add(new ReceiptTextLayout.Fragment("D",30,484,43,503));
    boxes.add(new ReceiptTextLayout.Fragment("h",29,515,41,535));
    boxes.add(new ReceiptTextLayout.Fragment("Bon 1 /1",99,80,267,110));
    boxes.add(new ReceiptTextLayout.Fragment("OMSCHRIJVING",92,331,275,373));
    boxes.add(new ReceiptTextLayout.Fragment("Broccoli",92,366,211,401));
    boxes.add(new ReceiptTextLayout.Fragment("0,644 kg x 2,30",121,406,343,451));
    boxes.add(new ReceiptTextLayout.Fragment("Lidl Plus korting",169,444,414,488));
    boxes.add(new ReceiptTextLayout.Fragment("Aantal",91,512,178,542));
    boxes.add(new ReceiptTextLayout.Fragment("Totaal",89,547,263,606));
    boxes.add(new ReceiptTextLayout.Fragment("Bankpas",89,603,198,640));
    boxes.add(new ReceiptTextLayout.Fragment("L\u1ed9DL",337,200,467,252));
    boxes.add(new ReceiptTextLayout.Fragment("Straat 1",322,243,508,288));
    boxes.add(new ReceiptTextLayout.Fragment("Straat 1",228,273,593,324));
    boxes.add(new ReceiptTextLayout.Fragment("1234 AB Plaats",287,313,536,353));
    boxes.add(new ReceiptTextLayout.Fragment("EUR/kg",388,425,469,454));
    boxes.add(new ReceiptTextLayout.Fragment("1 art.",401,526,466,559));
    boxes.add(new ReceiptTextLayout.Fragment("EUR",619,354,661,386));
    boxes.add(new ReceiptTextLayout.Fragment("1,48 B",610,383,688,420));
    boxes.add(new ReceiptTextLayout.Fragment("-0,84",596,458,662,486));
    boxes.add(new ReceiptTextLayout.Fragment("0,64",581,558,689,616));
    boxes.add(new ReceiptTextLayout.Fragment("6,64",609,606,664,642));
    String text=ReceiptTextLayout.order(boxes);
    assertTrue(text,text.contains("Broccoli 1,48 B"));
    assertTrue(text,text.contains("0,644 kg x 2,30 EUR/kg"));
    ReceiptParser.Document receipt=ReceiptParser.document(text);
    assertEquals(text,1,receipt.lines.size());
    ReceiptParser.Line product=receipt.lines.get(0);
    assertEquals("Broccoli",product.label);assertEquals("PRODUCT",product.type);
    assertEquals("0.644",product.quantity);assertEquals("kg",product.quantityUnit);
    assertEquals(148,product.cents);assertEquals(84,product.discountCents);assertEquals(64,product.net());
    assertEquals(Integer.valueOf(64),receipt.totalCents);
  }
  @Test public void internalOcrSpaceInCardPaymentIsStillMetadata(){
    ReceiptParser.Document receipt=ReceiptParser.document("Broccoli 1,48\n0,644 kg x 2,30 EUR/kg\nLidl Plus korting -0,84\nTotaal 0,64\nKaartbetal ing Totaal EUR 0,64");
    assertEquals(1,receipt.lines.size());assertEquals(64,receipt.lines.get(0).net());
  }
  @Test public void overlappingColumnsCannotJoinSuccessiveProductRows(){
    ArrayList<ReceiptTextLayout.Fragment> boxes=new ArrayList<>();
    boxes.add(new ReceiptTextLayout.Fragment("Melk",10,10,80,40));boxes.add(new ReceiptTextLayout.Fragment("1,00",300,22,350,52));
    boxes.add(new ReceiptTextLayout.Fragment("Boter",10,35,90,65));boxes.add(new ReceiptTextLayout.Fragment("2,00",300,47,350,77));
    assertEquals("Melk 1,00\nBoter 2,00\n",ReceiptTextLayout.order(boxes));
  }
}
