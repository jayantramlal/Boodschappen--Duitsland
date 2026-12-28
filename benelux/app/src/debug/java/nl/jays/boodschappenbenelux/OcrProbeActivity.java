package nl.jays.boodschappenbenelux;

import android.app.Activity;
import android.os.Bundle;
import android.net.Uri;
import android.widget.TextView;
import android.graphics.BitmapFactory;
import com.google.mlkit.vision.text.*;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import com.google.mlkit.vision.common.InputImage;
import com.google.android.gms.tasks.Tasks;
import java.io.*;
import java.util.concurrent.TimeUnit;
import org.json.*;

/** Local Android test hook only; absent from release APKs. Images and reports stay on the device. */
public class OcrProbeActivity extends Activity {
  @Override public void onCreate(Bundle state){
    super.onCreate(state);TextView status=new TextView(this);status.setText("OCR-praktijktest bezig");setContentView(status);
    String id=getIntent().getStringExtra("receiptId"),name=getIntent().getStringExtra("pageFile");
    if(id==null||name==null||!id.matches("[a-fA-F0-9-]{36}")||!name.matches("[a-fA-F0-9-]{36}\\.jpg")){status.setText("Ongeldige testinvoer");return;}
    new Thread(()->{
      JSONObject report=new JSONObject();TextRecognizer recognizer=null;
      try{
        File image=new File(new File(new File(getFilesDir(),"receipts"),id),name);
        BitmapFactory.Options size=new BitmapFactory.Options();size.inJustDecodeBounds=true;BitmapFactory.decodeFile(image.getAbsolutePath(),size);
        report.put("imageWidth",size.outWidth);report.put("imageHeight",size.outHeight);
        recognizer=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        Text text=Tasks.await(recognizer.process(InputImage.fromFilePath(this,Uri.fromFile(image))),90,TimeUnit.SECONDS);
        report.put("rawBlockText",text.getText());String ordered=ReceiptActivity.orderedText(text);report.put("orderedText",ordered);
        JSONArray boxes=new JSONArray();for(Text.TextBlock block:text.getTextBlocks())for(Text.Line line:block.getLines()){
          JSONObject box=new JSONObject();box.put("text",line.getText());if(line.getBoundingBox()!=null)box.put("rect",line.getBoundingBox().flattenToString());boxes.put(box);
        }report.put("boxes",boxes);
        ReceiptParser.Document parsed=ReceiptParser.document(ordered);report.put("totalCents",parsed.totalCents);JSONArray rows=new JSONArray();
        for(ReceiptParser.Line line:parsed.lines){JSONObject row=new JSONObject();row.put("label",line.label);row.put("type",line.type);row.put("quantity",line.quantity);row.put("unit",line.quantityUnit);row.put("unitCents",line.unitCents);row.put("gross",line.cents);row.put("discount",line.discountCents);row.put("paid",line.net());rows.put(row);}report.put("rows",rows);
      }catch(Exception e){try{report.put("error",e.toString());StringWriter stack=new StringWriter();e.printStackTrace(new PrintWriter(stack));report.put("stack",stack.toString());}catch(Exception ignored){}}
      finally{
        if(recognizer!=null)recognizer.close();
        try(FileOutputStream out=new FileOutputStream(new File(getFilesDir(),"ocr-probe.json"))){out.write(report.toString(2).getBytes("UTF-8"));}catch(Exception ignored){}
        runOnUiThread(()->status.setText("OCR-praktijktest gereed"));
      }
    },"private-ocr-probe").start();
  }
}
