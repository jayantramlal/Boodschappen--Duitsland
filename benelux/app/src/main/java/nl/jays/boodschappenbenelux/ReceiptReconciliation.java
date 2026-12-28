package nl.jays.boodschappenbenelux;

import java.util.*;

/** A complete, validated plan; no writes occur until all rows and the total agree. */
final class ReceiptReconciliation {
    static final class Row {
        final ReceiptParser.Line line;
        final int manual; // 0 automatic, 1 protected price/legacy edit, 2 explicit type only
        Row(ReceiptParser.Line line,int manual){this.line=line;this.manual=manual;}
    }
    static final class Change {
        final Row stored; final ReceiptParser.Line recognized;
        Change(Row stored,ReceiptParser.Line recognized){this.stored=stored;this.recognized=recognized;}
    }
    static final class Plan {
        final List<Change> changes=new ArrayList<>();
        final List<Row> removed=new ArrayList<>();
        boolean changed(){return !changes.isEmpty()||!removed.isEmpty();}
    }
    static Plan plan(long receiptTotal,List<Row> stored,ReceiptParser.Document photo){
        if(photo.totalCents==null||photo.totalCents!=receiptTotal||photo.lines.isEmpty())return null;
        long recognizedTotal=0;boolean hasProduct=false;
        Map<String,ReceiptParser.Line> recognized=new LinkedHashMap<>();
        for(ReceiptParser.Line l:photo.lines){
            recognizedTotal+=l.net();hasProduct|=ReceiptParser.PRODUCT.equals(l.type);
            if(recognized.put(ReceiptParser.normalized(l.label),l)!=null)return null;
        }
        if(!hasProduct||recognizedTotal!=receiptTotal)return null;
        Set<String> names=new HashSet<>();Plan plan=new Plan();long finalTotal=0;
        for(Row row:stored){
            ReceiptParser.Line old=row.line;String key=ReceiptParser.normalized(old.label);
            if(!names.add(key))return null; // Repeated names require review instead of guessing.
            ReceiptParser.Line next=recognized.remove(key);
            if(next==null){
                if(row.manual==0&&ReceiptParser.DISCOUNT.equals(old.type)&&ReceiptParser.isDiscountLabel(key)&&old.net()<0){plan.removed.add(row);continue;}
                return null;
            }
            if(row.manual==1){finalTotal+=old.net();continue;}
            if(row.manual==2&&!old.type.equals(next.type))return null;
            if(!old.type.equals(next.type)&&!(row.manual==0&&ReceiptParser.DISCOUNT.equals(old.type)&&ReceiptParser.PRODUCT.equals(next.type)))return null;
            // A paid price stays paid. A gross price may acquire its printed discount.
            if(Math.abs(old.net())!=next.net()&&!(old.cents==next.cents&&old.discountCents==0))return null;
            finalTotal+=next.net();
            if(!same(old,next))plan.changes.add(new Change(row,next));
        }
        if(!recognized.isEmpty()||finalTotal!=receiptTotal)return null;
        return plan;
    }
    private static boolean same(ReceiptParser.Line a,ReceiptParser.Line b){
        return a.type.equals(b.type)&&a.quantity.equals(b.quantity)&&a.quantityUnit.equals(b.quantityUnit)&&a.unitCents==b.unitCents&&a.cents==b.cents&&a.discountCents==b.discountCents;
    }
}
