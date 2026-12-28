package nl.jays.boodschappenbenelux;

import java.io.IOException;
import java.util.*;

/** Selects a verifiable OCR reading without adjusting any amounts to force a match. */
final class ReceiptRecognition {
    static final class Failure extends IOException {
        final String report;
        Failure(String message,String report){super(message);this.report=report;}
    }
    static String fresh(List<String> readings)throws Failure{
        Integer total=null;
        for(String raw:readings){ReceiptParser.Document doc=ReceiptParser.document(raw);if(!valid(doc,doc.totalCents))continue;
            if(total!=null&&!total.equals(doc.totalCents))throw new Failure("De foto levert verschillende totalen op. Controleer de bonfoto.",report(null,readings));total=doc.totalCents;
        }
        // A partial page may not contain the total yet; retain it for the next page.
        return total==null?readings.get(0):select(total,readings);
    }
    static String select(Integer expected,List<String> readings)throws Failure{
        String chosen=null;ReceiptParser.Document best=null;
        for(String raw:readings){
            ReceiptParser.Document doc=ReceiptParser.document(raw);
            if(!valid(doc,expected))continue;
            if(best==null){best=doc;chosen=raw;continue;}
            if(signature(best).equals(signature(doc)))continue;
            boolean newer=enhances(doc,best),older=enhances(best,doc);
            if(newer&&!older){best=doc;chosen=raw;}
            else if(!older)throw new Failure("De foto levert verschillende prijzen op. Er is niets gewijzigd.",report(expected,readings));
        }
        if(chosen==null)throw new Failure("De herkenning sluit nog niet aan op het opgeslagen totaal. Bekijk de herkenningsdetails om te zien welke bedragen zijn gelezen.",report(expected,readings));
        return chosen;
    }
    static boolean valid(ReceiptParser.Document doc,Integer expected){
        if(expected==null||doc.totalCents==null||!expected.equals(doc.totalCents))return false;
        boolean product=false;long sum=0;for(ReceiptParser.Line l:doc.lines){if(!ReceiptParser.PRODUCT.equals(l.type))return false;sum+=l.net();product=true;}
        return product&&sum==expected;
    }
    private static String signature(ReceiptParser.Document d){
        List<String> rows=new ArrayList<>();for(ReceiptParser.Line l:d.lines)rows.add(ReceiptParser.normalized(l.label)+"|"+l.type+"|"+l.quantity+"|"+l.quantityUnit+"|"+l.unitCents+"|"+l.cents+"|"+l.discountCents);Collections.sort(rows);return rows.toString();
    }
    /** A reading may supply a missing discount/weight, but must preserve each paid price. */
    private static boolean enhances(ReceiptParser.Document a,ReceiptParser.Document b){
        if(a.lines.size()!=b.lines.size())return false;
        Map<String,ReceiptParser.Line> names=new HashMap<>();
        for(ReceiptParser.Line l:a.lines)if(names.put(ReceiptParser.normalized(l.label),l)!=null)return false;
        Set<String> seen=new HashSet<>();
        for(ReceiptParser.Line old:b.lines){
            String key=ReceiptParser.normalized(old.label);ReceiptParser.Line next=names.get(key);
            if(next==null||!seen.add(key)||!next.type.equals(old.type)||next.net()!=old.net())return false;
            if(old.discountCents>0&&(next.cents!=old.cents||next.discountCents!=old.discountCents))return false;
            if(!old.quantityUnit.isEmpty()&&(!next.quantityUnit.equals(old.quantityUnit)||!next.quantity.equals(old.quantity)||next.unitCents!=old.unitCents))return false;
            if(old.quantityUnit.isEmpty()&&!next.quantity.equals(old.quantity)&&(!old.quantity.equals("1")||next.quantityUnit.isEmpty()))return false;
        }
        return true;
    }
    static String report(Integer expected,List<String> readings){
        StringBuilder text=new StringBuilder("Opgeslagen bontotaal: ").append(expected==null?"onbekend":euro(expected)).append("\n");
        for(int i=0;i<readings.size();i++){
            ReceiptParser.Document d=ReceiptParser.document(readings.get(i));long sum=0;for(ReceiptParser.Line l:d.lines)sum+=l.net();
            text.append("\nLezing ").append(i+1).append("\nHerkend bontotaal: ").append(d.totalCents==null?"niet gevonden":euro(d.totalCents)).append("\nBerekend uit regels: ").append(euro(sum)).append("\n");
            for(ReceiptParser.Line l:d.lines)text.append(l.label).append(" | ").append(l.quantity).append(' ').append(l.quantityUnit).append(" | oorspronkelijk ").append(euro(l.cents)).append(" | korting ").append(euro(l.discountCents)).append(" | betaald ").append(euro(l.net())).append("\n");
            text.append("\nHerkende tekst:\n").append(readings.get(i)).append("\n");
        }
        return text.toString();
    }
    private static String euro(long cents){return String.format(Locale.GERMANY,"€ %.2f",cents/100.0);}
}
