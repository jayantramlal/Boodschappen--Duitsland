package nl.jays.boodschappenbenelux;

import java.math.*;
import java.text.*;
import java.util.*;
import java.util.regex.*;

/** Conservative receipt parser. Recognition is always a proposal, never a database write. */
final class ReceiptParser {
    static final String PRODUCT="PRODUCT", DISCOUNT="DISCOUNT", DEPOSIT="DEPOSIT", RETURN="RETURN";
    private static final Pattern MONEY=Pattern.compile("(?i)(-?\\d{1,6}[,.]\\d{2})(-?)\\s*(?:(?:EUR|€)\\s*[A-D*]?|[A-D*]\\s*(?:EUR|€)?)?\\s*$");
    private static final Pattern QUANTITY=Pattern.compile("(?i)(\\d{1,4}(?:[,.]\\d{1,3})?)\\s*(?:stk\\.?|st\\.?|kg|l)?\\s*[x×*]\\s*(\\d{1,5}[,.]\\d{2})");
    static final class Line {
        String id=UUID.randomUUID().toString(),label,barcode="",quantity="1",quantityUnit="",type=PRODUCT;
        int cents,unitCents,discountCents,manualKind;
        boolean uncertain,edited;
        String reason="",unitText=null,discountText=null;
        Line(String label,int cents){this.label=label;this.cents=cents;this.unitCents=Math.abs(cents);}
        long net(){return (long)cents-discountCents;}
        void flag(String why){uncertain=true;reason=reason.isEmpty()?why:reason+" · "+why;}
        void setQuantityAndUnit(String q,int unit){
            BigDecimal n=new BigDecimal(q.replace(',','.'));
            if(n.signum()<=0||n.compareTo(new BigDecimal("10000"))>0||unit<0)throw new IllegalArgumentException("Aantal of prijs ongeldig");
            int total=n.multiply(BigDecimal.valueOf(unit)).setScale(0,RoundingMode.HALF_UP).intValueExact();
            if(total>100000000)throw new IllegalArgumentException("Bedrag te groot");
            quantity=n.stripTrailingZeros().toPlainString();unitCents=unit;cents=(type.equals(DISCOUNT)||type.equals(RETURN)||(type.equals(DEPOSIT)&&cents<0))?-total:total;
        }
    }
    static final class Document {
        String shop="",date="",raw="";
        Integer totalCents;
        final List<Line> lines=new ArrayList<>();
        final List<String> warnings=new ArrayList<>();
    }
    static Integer money(String value){
        try{
            String s=value.trim().replace("€","").replace("EUR","").replace(" ","");
            if(s.endsWith("-"))s="-"+s.substring(0,s.length()-1);
            if(s.contains(","))s=s.replace(".","").replace(',','.');
            int v=new BigDecimal(s).movePointRight(2).intValueExact();
            return Math.abs((long)v)>100000000?null:v;
        }catch(Exception e){return null;}
    }
    static Document document(String raw){
        Document d=new Document();d.raw=raw;d.shop=shop(raw);d.date=date(raw);
        String pending="";Line previous=null,computedWeightPrice=null;
        boolean waitingTotal=false,itemsFinished=false;
        Set<Integer> paymentTotals=new HashSet<>();
        ArrayList<DiscountProposal> unlinked=new ArrayList<>();
        ArrayList<PercentProposal> percentages=new ArrayList<>();
        for(String s:raw.split("\\r?\\n")){
            if(s.equals("\f")){if(itemsFinished)previous=null;itemsFinished=false;waitingTotal=false;pending="";computedWeightPrice=null;continue;}
            String line=s.trim().replace('−','-').replaceAll("\\s+"," ");if(line.isEmpty())continue;
            line=line.replaceAll("(?i)\\blid[li1|\\]]\\s*p[l1i|}]us\\b","Lidl Plus");
            line=line.replaceFirst("(?i)^(totaal|total|summe|gesamtsumme)(?=\\d)","$1 ");
            line=line.replaceFirst("(?i)^(totaal|total|summe|gesamtsumme)\\s+o(?=[,.]\\d{2}\\b)","$1 0");
            if(waitingTotal&&line.matches("(?i)EUR|€"))continue;
            if(waitingTotal)line=line.replaceFirst("(?i)^(?:EUR|€)\\s*","");
            if(waitingTotal)line=line.replaceFirst("(?i)^o(?=[,.]\\d{2}\\b)","0");
            line=line.replaceFirst("(?i)^[ABCDP]\\s+(?=\\d+[,.]\\d+\\s*(?:kg|g|ml|l)\\s*[x×*])","");
            String lower=line.toLowerCase(Locale.ROOT);
            String compact=lower.replaceAll("[\\s.]", "");
            if(compact.startsWith("kaartbetaling")||compact.startsWith("bankpas")||compact.startsWith("kopiekaarthouder")){
                Matcher payment=MONEY.matcher(line);
                if(!compact.startsWith("kopiekaarthouder")&&payment.find()){Integer v=money(payment.group(1)+payment.group(2));if(v!=null&&v>=0)paymentTotals.add(v);}
                itemsFinished=true;waitingTotal=false;pending="";previous=null;continue;
            }

            if(lower.matches("^(omschrijving|beschreibung|eur|€)$"))continue;
            if(waitingTotal){
                Matcher separate=MONEY.matcher(line);waitingTotal=false;
                if(separate.find()&&separate.start()==0){Integer v=money(separate.group(1)+separate.group(2));if(v!=null&&v>=0){d.totalCents=v;pending="";continue;}}
            }
            if(lower.contains("ersparnis")||lower.contains("sie sparen")||lower.contains("besparing")||lower.contains("bespaard")) { pending="";previous=null;continue; }
            if(lower.matches("^(?:aantal\\b|bankpas\\b|kopie kaarthouder|terminal\\b|aid\\b|kaart\\b|volgnr|kaartbetaling|geen cvm|leesmethode|betaling gelukt|bedr[. ]).*")) {pending="";previous=null;continue;}
            if(lower.matches("^[a-d]?\\s*(?:7|9|19|21)\\s+\\d+[,.]\\d{2}\\s+\\d+[,.]\\d{2}(?:\\s+\\d+[,.]\\d{2})?.*")) {pending="";continue;}
            Matcher amount=MONEY.matcher(line);
            boolean has=amount.find();
            if(lower.matches("^(?:gesamt(?:betrag)?|gesamtsumme|summe|total|totaal|te betalen|zu zahlen|endbetrag|betrag eur)\\b.*")&&!lower.contains("erspar")){
                if(has){Integer v=money(amount.group(1)+amount.group(2));if(v!=null&&v>=0)d.totalCents=v;}
                waitingTotal=!has;itemsFinished=true;pending="";previous=null;continue;
            }
            if(itemsFinished){
                if(!isDiscountLabel(lower))continue;
                long current=0;for(Line l:d.lines)current+=l.net();
                if((d.totalCents!=null&&current==d.totalCents)||(paymentTotals.size()==1&&paymentTotals.contains((int)current)))continue;
            }
            // Tax/payment/account numbers must never be offered as groceries.
            if(lower.matches("^(?:zwischen\\s*summe|subtotal|subtotaal|netto|brutto|mwst|ust|steuer|btw|bar(?:zahlung)?|gegeben|rückgeld|ruckgeld|wechselgeld|ec[- ]|kartenzahlung|visa|mastercard|girocard|pin\\b|zahlung|bezahlt|gezahlt|debit|karte|betaling|cash|saldo|ersparnis|sie sparen|datum|uhrzeit|kasse|kassa|bon[- ]?nr|beleg|transaktion|tel[.: ]|www\\.|https?://|\\d{5}\\s+).*")){
                pending="";continue;
            }
            if(lower.matches("^[a-d]?\\s*(?:7|19|9|21)[,.]\\d{2}\\s*%.*"))continue;
            Matcher quantity=QUANTITY.matcher(line);
            if(quantity.find()&&quantity.start()==0){
                try{
                    String q=quantity.group(1).replace(',','.');Integer unit=money(quantity.group(2));
                    if(unit!=null){
                        BigDecimal n=new BigDecimal(q);long calculated=n.multiply(BigDecimal.valueOf(unit)).setScale(0,RoundingMode.HALF_UP).longValueExact();
                        if(n.signum()<=0||n.compareTo(new BigDecimal("10000"))>0||calculated>100000000)throw new IllegalArgumentException();
                        if(!pending.isEmpty()&&!isDiscountLabel(normalized(pending))){
                            int lineAmount=(has&&amount.start()>=quantity.end()&&money(amount.group(1)+amount.group(2))!=null)?money(amount.group(1)+amount.group(2)):(int)calculated;
                            previous=new Line(pending,lineAmount);d.lines.add(previous);computedWeightPrice=previous;pending="";
                        }
                        if(previous!=null&&PRODUCT.equals(previous.type)){
                            previous.quantity=n.stripTrailingZeros().toPlainString();previous.unitCents=unit;
                            Matcher measure=Pattern.compile("(?i)\\b(kg|g|ml|l|stk|st)\\b").matcher(line);if(measure.find())previous.quantityUnit=measure.group(1).toLowerCase(Locale.ROOT);
                            if(Math.abs(calculated-previous.cents)>1)previous.flag("Aantal en regelbedrag controleren");
                        }
                    }
                }catch(Exception e){if(previous!=null)previous.flag("Aantal controleren");}
                continue;
            }
            if(!has&&isDiscountLabel(lower)){
                Matcher percent=Pattern.compile("(\\d{1,3}(?:[,.]\\d{1,2})?)\\s*%").matcher(lower);
                if(percent.find()){
                    BigDecimal rate=new BigDecimal(percent.group(1).replace(',','.'));
                    if(rate.signum()>0&&rate.compareTo(new BigDecimal("100"))<=0)
                        percentages.add(new PercentProposal(lower,previous,rate));
                    else if(previous!=null)previous.flag("Kortingspercentage controleren");
                    pending="";continue;
                }
            }
            if(!has){
                // Only a short name directly adjacent to a price may be continued.
                if(line.matches(".*[\\p{L}].*")&&!line.matches(".*\\d{4,}.*")&&line.length()<65)pending=line;
                else pending="";
                continue;
            }
            String label=line.substring(0,amount.start()).replaceAll("[.*: ]+$","").trim();
            Integer cents=money(amount.group(1)+amount.group(2));if(cents==null)continue;
            if(label.isEmpty()&&pending.isEmpty()&&computedWeightPrice!=null&&cents>=0&&Math.abs((long)cents-computedWeightPrice.cents)<=1){
                computedWeightPrice.cents=cents;computedWeightPrice=null;continue;
            }
            if(label.isEmpty()&&!pending.isEmpty()){label=pending;pending="";}
            if(label.length()<2||!label.matches(".*[\\p{L}].*"))continue;
            Line inline=inlinePromotion(line);
            if(inline!=null){d.lines.add(inline);previous=inline;pending="";continue;}
            String kindLabel=normalized(label);
            if(isOriginalPriceLabel(kindLabel)||isSalePriceLabel(kindLabel)){
                applyPriceMetadata(previous,kindLabel,cents);pending="";continue;
            }
            // Classify the resolved label, including names with the price on the next line.
            boolean deposit=kindLabel.contains("pfand")||kindLabel.contains("statiegeld")||kindLabel.contains("leergut");
            boolean explicitDiscount=isDiscountLabel(kindLabel);
            boolean loyaltyDiscount=cents<0&&kindLabel.matches("lidl plus(?:\\s+.*)?");
            boolean discount=explicitDiscount||loyaltyDiscount;
            if(discount&&!deposit){
                int reduction=Math.abs(cents);
                Line target=discountTarget(d.lines,kindLabel,previous);
                if(target!=null&&attachDiscount(target,reduction)){
                    if(cents>0)target.flag("Korting zonder minteken automatisch herkend");
                    pending="";continue;
                }
            }
            Line item=new Line(label,cents);
            if(deposit)item.type=DEPOSIT;
            else if(discount){item.type=DISCOUNT;item.cents=-Math.abs(cents);item.flag("Korting niet eenduidig aan een product gekoppeld");unlinked.add(new DiscountProposal(item,previous,false));}
            else if(cents<0)item.type=RETURN;
            else if(kindLabel.contains("lidl plus")){
                item.flag("Product of korting? Controleer het regeltype");
                unlinked.add(new DiscountProposal(item,previous,true));
            }
            quantity=QUANTITY.matcher(label);
            if(quantity.find()){
                try{item.quantity=new BigDecimal(quantity.group(1).replace(',','.')).stripTrailingZeros().toPlainString();
                    Integer u=money(quantity.group(2));if(u!=null)item.unitCents=u;
                    Matcher measure=Pattern.compile("(?i)\\b(kg|g|ml|l|stk|st)\\b").matcher(label);if(measure.find())item.quantityUnit=measure.group(1).toLowerCase(Locale.ROOT);
                    String stripped=(label.substring(0,quantity.start())+label.substring(quantity.end())).trim();if(!stripped.isEmpty())item.label=stripped;
                    long sum=new BigDecimal(item.quantity).multiply(BigDecimal.valueOf(item.unitCents)).setScale(0,RoundingMode.HALF_UP).longValueExact();
                    if(Math.abs(sum-Math.abs((long)item.cents))>1)item.flag("Aantal en prijs controleren");
                }catch(Exception e){item.flag("Aantal controleren");}
            }
            if(!pending.isEmpty()&&!pending.equals(label)){
                // A name ending in '-' indicates a reliably split label. Other headers stay separate.
                if(pending.endsWith("-"))item.label=pending.substring(0,pending.length()-1)+item.label;
            }
            pending="";
            if(item.quantity.equals("1")&&item.type.equals(PRODUCT)){
                Matcher prefix=Pattern.compile("^(\\d{1,2})\\s+(?!g\\b|kg\\b|ml\\b|l\\b)([\\p{L}].*)",Pattern.CASE_INSENSITIVE).matcher(item.label);
                if(prefix.matches()&&Integer.parseInt(prefix.group(1))>1){
                    item.quantity=prefix.group(1);item.label=prefix.group(2);item.unitCents=BigDecimal.valueOf(item.cents).divide(new BigDecimal(item.quantity),0,RoundingMode.HALF_UP).intValue();item.flag("Aantal afgeleid: controleren");
                }
            }
            if(item.label.matches(".*[?~�].*")||item.label.length()<3)item.flag("Naam controleren");
            if(item.cents==0)item.flag("Prijs controleren");
            d.lines.add(item);previous=item;
        }
        // Named discounts may be printed at the end of a receipt instead of beside the item.
        for(DiscountProposal proposal:unlinked){
            Line target=discountTarget(d.lines,normalized(proposal.row.label),proposal.nearby);
            if(target==null||target==proposal.row)continue;
            int reduction=Math.abs(proposal.row.cents);
            if(proposal.positiveLoyalty){
                long sum=0;for(Line l:d.lines)sum+=l.net();
                if(d.totalCents==null||sum-2L*reduction!=d.totalCents)continue;
            }
            if(attachDiscount(target,reduction))d.lines.remove(proposal.row);
        }
        Map<Line,Set<BigDecimal>> rates=new LinkedHashMap<>();
        for(PercentProposal proposal:percentages){
            Line target=discountTarget(d.lines,proposal.label,proposal.nearby);
            if(target==null)continue;
            Set<BigDecimal> values=rates.get(target);if(values==null){values=new HashSet<>();rates.put(target,values);}values.add(proposal.rate.stripTrailingZeros());
        }
        for(Map.Entry<Line,Set<BigDecimal>> entry:rates.entrySet()){
            Line target=entry.getKey();
            // An explicit euro discount takes precedence over a printed percentage description.
            if(target.discountCents!=0)continue;
            if(entry.getValue().size()!=1){target.flag("Meerdere kortingspercentages: controleer korting");continue;}
            int reduction=BigDecimal.valueOf(target.cents).multiply(entry.getValue().iterator().next()).divide(new BigDecimal("100"),0,RoundingMode.HALF_UP).intValueExact();
            attachDiscount(target,reduction);
        }
        if(d.totalCents==null&&paymentTotals.size()==1){long sum=0;for(Line l:d.lines)sum+=l.net();Integer paid=paymentTotals.iterator().next();if(sum==paid)d.totalCents=paid;}
        if(d.date.isEmpty())d.warnings.add("Aankoopdatum invullen");
        if(d.shop.isEmpty())d.warnings.add("Winkel invullen");
        if(d.totalCents==null)d.warnings.add("Bontotaal niet herkend");
        return d;
    }
    private static final class DiscountProposal {
        final Line row,nearby;final boolean positiveLoyalty;
        DiscountProposal(Line row,Line nearby,boolean positiveLoyalty){this.row=row;this.nearby=nearby;this.positiveLoyalty=positiveLoyalty;}
    }
    private static final class PercentProposal {
        final String label;final Line nearby;final BigDecimal rate;
        PercentProposal(String label,Line nearby,BigDecimal rate){this.label=label;this.nearby=nearby;this.rate=rate;}
    }
    static boolean isDiscountLabel(String label){
        return label.matches(".*\\b([\\p{L}]*rabatt|[\\p{L}]*korting|coupon|gutschein|preisvorteil|aktionsvorteil|nachlass|discount)\\b.*");
    }
    private static String discountProductName(String label){
        return normalized(label).replaceAll("\\d+(?:[,.]\\d+)?\\s*%", " ")
            .replaceAll("\\b(?:[\\p{L}]*rabatt|[\\p{L}]*korting|coupon|gutschein|preisvorteil|aktionsvorteil|nachlass|discount|lidl\\s+plus|voor|op|auf|voorraad|artikel)\\b", " ")
            .replaceAll("[^\\p{L}\\p{N}]+", " ").trim().replaceAll("\\s+", " ");
    }
    private static Line discountTarget(List<Line> rows,String label,Line nearby){
        if(label.matches(".*(gesamt|einkauf|aankoop|kassakorting|totaal|totale korting|bestelling|bestell|winkelmand|basket).*"))return null;
        String name=discountProductName(label);
        if(!name.isEmpty()){
            Line unique=null;int count=0;
            for(Line row:rows)if(PRODUCT.equals(row.type)&&discountProductName(row.label).equals(name)){
                if(row==nearby)return row;
                unique=row;count++;
            }
            return count==1?unique:null;
        }
        // A coupon without a product name may apply to the entire basket.
        if(label.matches(".*(coupon|gutschein).*"))return null;
        return nearby!=null&&PRODUCT.equals(nearby.type)?nearby:null;
    }
    private static boolean attachDiscount(Line product,int reduction){
        if(!PRODUCT.equals(product.type)||reduction<0||(long)product.discountCents+reduction>product.cents)return false;
        product.discountCents+=reduction;return true;
    }
    private static boolean isOriginalPriceLabel(String label){
        return label.matches("^(?:normale? (?:stuk)?prijs|oorspronkelijke (?:stuk)?prijs|reguliere (?:stuk)?prijs|originalpreis|normalpreis|regul[aä]rer preis|statt)\\b.*");
    }
    private static boolean isSalePriceLabel(String label){
        return label.matches("^(?:actieprijs|aanbiedingsprijs|nu voor|jetzt(?:preis)?|sonderpreis)\\b.*");
    }
    private static void applyPriceMetadata(Line previous,String label,int value){
        if(previous==null||!PRODUCT.equals(previous.type)||value<0)return;
        BigDecimal quantity=new BigDecimal(previous.quantity);
        boolean unit=label.matches(".*(stuk|st[uü]ck|eenheid|/kg).*" );
        if(quantity.compareTo(BigDecimal.ONE)!=0&&!unit){previous.flag("Prijs bij meerdere stuks controleren");return;}
        long amount=unit?quantity.multiply(BigDecimal.valueOf(value)).setScale(0,RoundingMode.HALF_UP).longValueExact():value;
        if(amount>100000000)return;
        if(isOriginalPriceLabel(label)){
            long paid=previous.net();if(amount<paid){previous.flag("Oorspronkelijke prijs controleren");return;}
            previous.cents=(int)amount;previous.discountCents=(int)(amount-paid);
            previous.unitCents=BigDecimal.valueOf(amount).divide(quantity,0,RoundingMode.HALF_UP).intValueExact();
        }else{
            if(amount>previous.cents){previous.flag("Aanbiedingsprijs controleren");return;}
            previous.discountCents=previous.cents-(int)amount;
        }
    }
    private static Line inlinePromotion(String text){
        Matcher m=Pattern.compile("(?i)^(.*?)\\s+(?:van|statt|normalpreis|originalpreis)\\s*€?\\s*(\\d{1,6}[,.]\\d{2})\\s*(?:EUR|€)?\\s+(?:voor|f[uü]r|fuer|jetzt|actieprijs|aanbiedingsprijs)\\s*€?\\s*(\\d{1,6}[,.]\\d{2})\\s*(?:EUR|€)?\\s*[A-D*]?\\s*$").matcher(text);
        if(!m.matches()||m.group(1).trim().isEmpty()||QUANTITY.matcher(m.group(1)).find())return null;
        Integer gross=money(m.group(2)),paid=money(m.group(3));if(gross==null||paid==null||gross<paid)return null;
        Line line=new Line(m.group(1).trim(),gross);line.discountCents=gross-paid;return line;
    }
    static List<Line> parse(String raw){return document(raw).lines;}
    static String date(String raw){
        Matcher m=Pattern.compile("\\b([0-3]?\\d)[./-]([01]?\\d)[./-](20\\d{2}|\\d{2})\\b").matcher(raw);
        while(m.find()){
            String y=m.group(3);if(y.length()==2)y="20"+y;
            String s=String.format(Locale.ROOT,"%02d-%02d-%s",Integer.parseInt(m.group(1)),Integer.parseInt(m.group(2)),y);
            if(dateMillis(s)!=null)return s;
        }return "";
    }
    static Long dateMillis(String value){
        if(!value.matches("\\d{2}-\\d{2}-20\\d{2}"))return null;
        SimpleDateFormat f=new SimpleDateFormat("dd-MM-yyyy",Locale.ROOT);f.setLenient(false);
        ParsePosition p=new ParsePosition(0);Date d=f.parse(value,p);
        return d==null||p.getIndex()!=value.length()||d.getTime()>System.currentTimeMillis()+86400000L?null:d.getTime();
    }
    static String shop(String raw){
        String top=raw.substring(0,Math.min(500,raw.length())).toLowerCase(Locale.ROOT);
        String[][] names={{"albert heijn","Albert Heijn"},{"jumbo","Jumbo"},{"dirk","Dirk"},{"lidl","Lidl"},{"plus","PLUS"},{"kruidvat","Kruidvat"},{"rewe","REWE"},{"schroff","EDEKA Schroff"},{"edeka","EDEKA"},{"aldi","ALDI SÜD"},{"kaufland","Kaufland"},{"dm-drogerie","dm"}};
        for(String[] item:names)if(top.contains(item[0])){
            if(item[0].equals("lidl")){if(top.matches("(?s).*(mwst|deutschland|ust-id|danke|kauf).*"))return "Lidl Duitsland";if(top.matches("(?s).*(btw|nederland|bedankt).*"))return "Lidl Nederland";}
            return item[1];
        }return "";
    }
    static String normalized(String s){return s.toLowerCase(Locale.ROOT).replaceAll("\\s+"," ").trim();}
    static String mergePages(List<String> pages){
        List<String> merged=new ArrayList<>();Set<String> complete=new HashSet<>();
        for(String page:pages){
            String canonical=normalized(page);if(canonical.isEmpty()||!complete.add(canonical))continue;
            List<String> next=new ArrayList<>();for(String l:page.split("\\r?\\n"))if(!l.trim().isEmpty())next.add(l.trim());
            int overlap=0;
            for(int n=Math.min(merged.size(),next.size());n>=2;n--){
                boolean same=true;for(int j=0;j<n;j++)if(!normalized(merged.get(merged.size()-n+j)).equals(normalized(next.get(j)))){same=false;break;}
                if(same){overlap=n;break;}
            }
            if(overlap<next.size()&&!merged.isEmpty())merged.add("\f");
            for(int i=overlap;i<next.size();i++)merged.add(next.get(i));
        }StringBuilder result=new StringBuilder();for(String line:merged){if(result.length()>0)result.append('\n');result.append(line);}return result.toString();
    }
}

