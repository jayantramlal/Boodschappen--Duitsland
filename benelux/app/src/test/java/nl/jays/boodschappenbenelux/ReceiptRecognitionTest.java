package nl.jays.boodschappenbenelux;
import static org.junit.Assert.*;
import java.util.*;
import org.junit.Test;

public class ReceiptRecognitionTest {
 static final String ITEM="Lidl\nBroccoli 1,48 B\n0,644 kg x 2,30 EUR/kg\nLidl Plus korting -0,84\n";
 void verify(String raw){ReceiptParser.Document d=ReceiptParser.document(raw);assertTrue(ReceiptRecognition.valid(d,64));assertEquals(1,d.lines.size());assertEquals("Broccoli",d.lines.get(0).label);assertEquals(148,d.lines.get(0).cents);assertEquals(84,d.lines.get(0).discountCents);}
 @Test public void totalOnItsOwnLineIsRead(){verify(ITEM+"Totaal\n0,64");}
 @Test public void separateTotalMayHaveCurrencyBeforeIt(){verify(ITEM+"Totaal\nEUR\n€ 0,64");}
 @Test public void totalTouchingTheAmountIsRead(){verify(ITEM+"Totaal0,64");}
 @Test public void letterOInsteadOfZeroIsCorrectedOnlyForTotal(){verify(ITEM+"Totaal O,64");verify(ITEM+"Totaal\nO,64");}
 @Test public void footerPricesDoNotBecomeGroceries(){verify(ITEM+"Totaal 0,64\nOnbekende betaaltekst 0,64\nMerchant omschrijving 2,00");}
 @Test public void paymentClosesTheItemSectionEvenWithoutTotal(){verify(ITEM+"Bankpas 0,64\nOnbekende betaaltekst 0,64\nVolgnummertekst 3,00");}
 @Test public void incorrectPaymentCannotInventMissingTotal(){ReceiptParser.Document d=ReceiptParser.document(ITEM+"Bankpas 6,64");assertNull(d.totalCents);assertFalse(ReceiptRecognition.valid(d,64));}
 @Test public void conflictingPaymentsCannotSupplyMissingTotal(){ReceiptParser.Document d=ReceiptParser.document(ITEM+"Bankpas 0,64\nKaartbetaling 1,00");assertNull(d.totalCents);}
 @Test public void explicitContradictoryTotalIsNotOverridden(){ReceiptParser.Document d=ReceiptParser.document(ITEM+"Totaal 0,65\nBankpas 0,64");assertEquals(Integer.valueOf(65),d.totalCents);assertFalse(ReceiptRecognition.valid(d,64));}
 @Test public void lateNamedDiscountIsAppliedOnlyWhenStillNeeded(){verify("Lidl\nBroccoli 1,48\n0,644 kg x 2,30 EUR/kg\nTotaal 0,64\nKorting Broccoli -0,84");verify(ITEM+"Totaal 0,64\nKorting -0,84");}
 @Test public void taxMarkerBeforeCurrencyAndStrayQuantityGlyphAreHandled(){verify(ITEM.replace("1,48 B","1,48 B EUR").replace("0,644 kg","P 0,644 kg")+"Totaal 0,64");}
 @Test public void goodNativeBlockReadingCanRecoverBadSpatialReading()throws Exception{
  String good=ITEM+"Totaal 0,64",bad="Broccoli 0,64\nOnbekende betaaltekst 0,64\nTotaal 0,64";
  assertEquals(good,ReceiptRecognition.select(64,Arrays.asList(bad,good)));
 }
 @Test public void richerReadingKeepsActualDiscountInsteadOfOnlyPaidPrice()throws Exception{
  String good=ITEM+"Totaal 0,64",poor="Broccoli 0,64\nTotaal 0,64";
  assertEquals(good,ReceiptRecognition.select(64,Arrays.asList(poor,good)));assertEquals(good,ReceiptRecognition.select(64,Arrays.asList(good,poor)));
 }
 @Test public void equallyCompleteConflictingDiscountsRequireReview()throws Exception{
  String a=ITEM+"Totaal 0,64",b="Broccoli 0,99\nKorting -0,35\nTotaal 0,64";
  try{ReceiptRecognition.select(64,Arrays.asList(a,b));fail();}catch(ReceiptRecognition.Failure expected){assertTrue(expected.report.contains("oorspronkelijk € 1,48"));assertTrue(expected.report.contains("oorspronkelijk € 0,99"));}
 }
 @Test public void failureReportsAllThreeTotalsAndTheActualReadText()throws Exception{
  String raw="Broccoli 1,48\nTotaal 0,64";
  try{ReceiptRecognition.select(64,Arrays.asList(raw));fail();}catch(ReceiptRecognition.Failure expected){assertTrue(expected.report.contains("Opgeslagen bontotaal: € 0,64"));assertTrue(expected.report.contains("Herkend bontotaal: € 0,64"));assertTrue(expected.report.contains("Berekend uit regels: € 1,48"));assertTrue(expected.report.contains(raw));}
 }
 @Test public void realProductBeforePaymentIsNotDiscardedToForceAMatch()throws Exception{
  String raw=ITEM+"Melk 1,00\nTotaal 0,64\nBankpas 0,64";
  try{ReceiptRecognition.select(64,Arrays.asList(raw));fail();}catch(ReceiptRecognition.Failure expected){assertTrue(expected.report.contains("Melk"));assertTrue(expected.report.contains("Berekend uit regels: € 1,64"));}
 }
 @Test public void initialScanAlsoUsesTheValidAlternativeReading()throws Exception{
  String good=ITEM+"Totaal 0,64",bad="Broccoli 0,64\nOnbekende betaaltekst 0,64\nTotaal 0,64";assertEquals(good,ReceiptRecognition.fresh(Arrays.asList(bad,good)));
 }
 @Test public void partialPageWithoutTotalIsKeptForFurtherScanning()throws Exception{
  String partial="Broccoli 1,48";assertEquals(partial,ReceiptRecognition.fresh(Arrays.asList(partial,"Broccoli")));
 }
 @Test public void anotherPhotoStartsAProductSectionAfterEarlierTotal(){
  ReceiptParser.Document doc=ReceiptParser.document(ReceiptParser.mergePages(Arrays.asList(ITEM+"Totaal 0,64\nOnbekende betaaltekst 0,64","Melk 1,29")));assertEquals(2,doc.lines.size());assertEquals("Melk",doc.lines.get(1).label);
 }
 @Test public void unnamedDiscountOnNextPhotoStillBelongsToAdjacentItem(){
  ReceiptParser.Document doc=ReceiptParser.document(ReceiptParser.mergePages(Arrays.asList("Broccoli 1,48","Korting -0,84\nTotaal 0,64")));assertEquals(1,doc.lines.size());assertEquals(84,doc.lines.get(0).discountCents);assertTrue(ReceiptRecognition.valid(doc,64));
 }
 @Test public void anUnassignedNegativeLineCannotPretendToBeALinkedProductDiscount(){
  ReceiptParser.Document doc=ReceiptParser.document("Broccoli 1,48\nOnbekende omschrijving -0,84\nTotaal 0,64");assertEquals(64,doc.lines.stream().mapToLong(ReceiptParser.Line::net).sum());assertFalse(ReceiptRecognition.valid(doc,64));
 }
}
