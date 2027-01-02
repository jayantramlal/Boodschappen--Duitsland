package nl.jays.boodschappenbenelux;

import java.util.*;

/** Joins OCR columns into receipt rows without chaining several physical rows together. */
final class ReceiptTextLayout {
  static final class Fragment {
    final String text;
    final int left,top,right,bottom;
    Fragment(String text,int left,int top,int right,int bottom){this.text=text;this.left=left;this.top=top;this.right=right;this.bottom=bottom;}
    float center(){return (top+bottom)/2f;}
    int height(){return Math.max(1,bottom-top);}
  }
  private static final class Row {
    final ArrayList<Fragment> parts=new ArrayList<>();
    final float anchor;
    float low,high;
    int height;
    Row(Fragment part){anchor=low=high=part.center();height=part.height();parts.add(part);}
    float score(Fragment part){
      int maxHeight=Math.max(height,part.height());
      if(Math.max(high,part.center())-Math.min(low,part.center())>maxHeight*.75f)return Float.MAX_VALUE;
      for(Fragment other:parts){
        int overlap=Math.min(other.right,part.right)-Math.max(other.left,part.left);
        int narrow=Math.min(other.right-other.left,part.right-part.left);
        if(overlap>Math.max(3,narrow*.25f))return Float.MAX_VALUE;
      }
      return Math.abs(part.center()-anchor)/maxHeight;
    }
    void add(Fragment part){parts.add(part);low=Math.min(low,part.center());high=Math.max(high,part.center());height=Math.max(height,part.height());}
  }
  static String order(List<Fragment> input){
    ArrayList<Fragment> fragments=new ArrayList<>();
    for(Fragment part:input){
      String text=part.text.trim();
      // Column headers and isolated tax/edge glyphs must not bridge two item rows.
      if(text.isEmpty()||text.matches("(?i)omschrijving|beschreibung|eur|€")||text.matches("[ABCDP]"))continue;
      fragments.add(part);
    }
    Collections.sort(fragments,(a,b)->Float.compare(a.center(),b.center()));
    ArrayList<Row> rows=new ArrayList<>();
    for(Fragment part:fragments){
      Row best=null;float score=Float.MAX_VALUE;
      for(int i=rows.size()-1;i>=Math.max(0,rows.size()-16);i--){float candidate=rows.get(i).score(part);if(candidate<score){score=candidate;best=rows.get(i);}}
      if(best==null)rows.add(new Row(part));else best.add(part);
    }
    Collections.sort(rows,(a,b)->Float.compare(a.anchor,b.anchor));
    StringBuilder result=new StringBuilder();
    for(Row row:rows){
      Collections.sort(row.parts,(a,b)->Integer.compare(a.left,b.left));
      for(int i=0;i<row.parts.size();i++){if(i>0)result.append(' ');result.append(row.parts.get(i).text);}
      result.append('\n');
    }
    return result.toString();
  }
}
