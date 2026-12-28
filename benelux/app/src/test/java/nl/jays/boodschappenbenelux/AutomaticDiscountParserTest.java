package nl.jays.boodschappenbenelux;
import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;

public class AutomaticDiscountParserTest {
 private ReceiptParser.Line one(String raw){List<ReceiptParser.Line> rows=ReceiptParser.parse(raw);assertEquals(1,rows.size());return rows.get(0);}
 @Test public void unsignedExplicitDiscountAttachesAutomatically(){ReceiptParser.Line l=one("Broccoli 0,99\nKorting 0,35");assertEquals(35,l.discountCents);assertEquals(64,l.net());}
 @Test public void namedDiscountFindsProductInsteadOfWrongNeighbour(){List<ReceiptParser.Line> rows=ReceiptParser.parse("Broccoli 0,99\nMelk 1,29\nKorting Broccoli -0,35");assertEquals(2,rows.size());assertEquals(35,rows.get(0).discountCents);assertEquals(0,rows.get(1).discountCents);}
 @Test public void namedProductCouponIsNotMistakenForGlobalCoupon(){ReceiptParser.Line l=one("Broccoli 0,99\nCoupon Broccoli -0,35");assertEquals(64,l.net());}
 @Test public void namedDiscountBeforeProductCanBeResolvedAfterwards(){ReceiptParser.Line l=one("Korting Broccoli -0,35\nBroccoli 0,99");assertEquals(35,l.discountCents);}
 @Test public void unnamedBasketCouponStaysIndependent(){List<ReceiptParser.Line> rows=ReceiptParser.parse("Broccoli 0,99\nMelk 1,29\nCoupon -0,35");assertEquals(3,rows.size());assertEquals(0,rows.get(0).discountCents);assertEquals(0,rows.get(1).discountCents);}
 @Test public void namedAmbiguousCouponDoesNotGuess(){List<ReceiptParser.Line> rows=ReceiptParser.parse("Broccoli 0,99\nBroccoli 0,99\nSUMME 1,63\nCoupon Broccoli -0,35");assertEquals(3,rows.size());assertEquals(0,rows.get(0).discountCents);}
 @Test public void ordinaryReturnDoesNotBecomeDiscount(){List<ReceiptParser.Line> rows=ReceiptParser.parse("Broccoli 0,99\nBroccoli -0,99");assertEquals(2,rows.size());assertEquals(ReceiptParser.RETURN,rows.get(1).type);}
 @Test public void discountCannotExceedProductPrice(){List<ReceiptParser.Line> rows=ReceiptParser.parse("Broccoli 0,99\nKorting -1,20");assertEquals(2,rows.size());assertEquals(0,rows.get(0).discountCents);}
 @Test public void percentageDiscountIsAppliedWithCentRounding(){ReceiptParser.Line l=one("Broccoli 0,99\n30% korting");assertEquals(30,l.discountCents);assertEquals(69,l.net());}
 @Test public void percentageAndEuroDescriptionDoNotCountTwice(){ReceiptParser.Line l=one("Broccoli 0,99\n30% korting\nKorting -0,30");assertEquals(30,l.discountCents);}
 @Test public void repeatedPercentageDescriptionIsAppliedOnce(){ReceiptParser.Line l=one("Broccoli 0,99\n30% korting\n30% korting");assertEquals(30,l.discountCents);}
 @Test public void distinctPercentageProposalsRequireReview(){ReceiptParser.Line l=one("Broccoli 0,99\n30% korting\n20% korting");assertEquals(0,l.discountCents);assertTrue(l.uncertain);}
 @Test public void inlineVanVoorKeepsBothPrices(){ReceiptParser.Line l=one("Broccoli van 0,99 voor 0,64");assertEquals("Broccoli",l.label);assertEquals(99,l.cents);assertEquals(35,l.discountCents);}
 @Test public void germanInlinePromotionWorks(){ReceiptParser.Line l=one("Brokkoli statt 0,99 jetzt 0,64 A");assertEquals(99,l.cents);assertEquals(64,l.net());}
 @Test public void normalPricePrintedAfterPaidPriceIsUsed(){ReceiptParser.Line l=one("Broccoli 0,64\nNormale prijs 0,99");assertEquals(99,l.cents);assertEquals(35,l.discountCents);assertEquals(64,l.net());}
 @Test public void salePricePrintedAfterOriginalPriceIsUsed(){ReceiptParser.Line l=one("Broccoli 0,99\nActieprijs 0,64");assertEquals(35,l.discountCents);}
 @Test public void unsignedLoyaltyDiscountNeedsMatchingReceiptTotal(){ReceiptParser.Document d=ReceiptParser.document("Broccoli 0,99\nLidl Plus 0,35\nTotaal 0,64");assertEquals(1,d.lines.size());assertEquals(35,d.lines.get(0).discountCents);}
 @Test public void unsignedLoyaltyLabelWithoutTotalIsNotInventedDiscount(){assertEquals(2,ReceiptParser.parse("Broccoli 0,99\nLidl Plus 0,35").size());}
 @Test public void finalPriceAloneNeverInventsOriginalPrice(){ReceiptParser.Line l=one("Broccoli 0,64");assertEquals(64,l.cents);assertEquals(0,l.discountCents);}
 @Test public void multipleDiscountRowsAccumulateWithoutLosingProduct(){ReceiptParser.Line l=one("Broccoli 1,99\nActiekorting -0,50\nLidl Plus -0,25");assertEquals(75,l.discountCents);assertEquals(124,l.net());}
}
