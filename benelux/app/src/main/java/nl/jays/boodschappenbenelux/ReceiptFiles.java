package nl.jays.boodschappenbenelux;

import android.content.Context;
import android.graphics.*;
import android.net.Uri;
import android.util.AtomicFile;
import androidx.exifinterface.media.ExifInterface;
import java.io.*;
import java.security.*;
import java.util.*;
import org.json.*;

/** Private, compressed receipt images and crash-safe draft storage. */
final class ReceiptFiles {
    private static final Object DRAFT_LOCK=new Object(),DELETE_LOCK=new Object();
    private final Context context;
    private final File root;
    private String automaticCheckMessage="";
    String automaticCheckMessage(){return automaticCheckMessage;}
    ReceiptFiles(Context c){context=c;root=new File(c.getFilesDir(),"receipts");if(!root.isDirectory()&&!root.mkdirs())throw new IllegalStateException("Geen opslagruimte");}
    File folder(ReceiptDraft d){File f=new File(root,d.id);if(!f.isDirectory()&&!f.mkdirs())throw new IllegalStateException("Geen opslagruimte");return f;}
    File page(ReceiptDraft d,ReceiptDraft.Page p){return new File(new File(root,d.id),p.file);}
    private AtomicFile active(){return new AtomicFile(new File(root,"draft.json"));}
    ReceiptDraft load() throws Exception {synchronized(DRAFT_LOCK){if(!active().getBaseFile().exists()&&!new File(root,"draft.json.bak").exists())return null;return ReceiptDraft.from(new JSONObject(new String(active().readFully(),"UTF-8")));}}
    void save(ReceiptDraft d) throws Exception {synchronized(DRAFT_LOCK){write(active(),d.json().toString());}}
    void archive(ReceiptDraft d) throws Exception {write(new AtomicFile(new File(folder(d),"receipt.json")),d.json().toString());}
    ReceiptDraft purchase(String id)throws Exception{if(!id.matches("[a-fA-F0-9-]{36}"))throw new IOException("Ongeldige bon");ReceiptDraft draft=ReceiptDraft.from(new JSONObject(new String(new AtomicFile(new File(new File(root,id),"receipt.json")).readFully(),"UTF-8")));try(Store db=new Store(context)){db.readPurchase(draft);}return draft;}
    /** Recheck old saved OCR once; called in the background when the overview resumes. */
    int checkAutomaticDiscounts(){
        recoverDeletedPurchases();
        ArrayList<String> ids=new ArrayList<>();
        try(Store db=new Store(context)){ids.addAll(db.automaticReceiptChecks());}
        int checked=0,missing=0,unmatched=0,failed=0;
        for(String id:ids)try{
            ReceiptDraft draft=purchase(id);
            try(Store db=new Store(context)){
                if(db.needsPhotoRepair(id)){
                    ArrayList<File> images=new ArrayList<>();
                    for(ReceiptDraft.Page p:draft.pages){File image=page(draft,p);if(image.isFile())images.add(image);}
                    if(images.size()!=draft.pages.size()||images.isEmpty()){missing++;continue;}
                    if(!db.repairReceiptFromRecognizedText(id,recognizePhoto(draft))&&db.needsPhotoRepair(id))unmatched++;
                }
            }
            checked++;
        }catch(Exception e){failed++;android.util.Log.w("ReceiptFiles","Bon kon niet automatisch worden gecontroleerd",e);}
        if(failed>0)automaticCheckMessage="Een bon kon niet opnieuw worden gelezen. Open de bon om te controleren of de originele foto nog beschikbaar is.";
        else if(missing>0)automaticCheckMessage="De originele foto ontbreekt bij een opgeslagen bon. Scan die bon opnieuw om producten en kortingen automatisch te herkennen.";
        else if(unmatched>0)automaticCheckMessage="De bon is opnieuw gelezen, maar de herkende producten sluiten niet aan op het opgeslagen totaal. Open de bon om de gegevens te controleren.";
        else automaticCheckMessage="";
        return checked;
    }
    /** Reads the actual saved photo, shared by automatic repair and explicit review. */
    String recognizePhoto(ReceiptDraft draft)throws Exception{
        if(draft.pages.isEmpty())throw new IOException("De originele bonfoto ontbreekt");
        com.google.mlkit.vision.text.TextRecognizer recognizer=com.google.mlkit.vision.text.TextRecognition.getClient(com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS);
        try{
            ArrayList<String> parts=new ArrayList<>(),blocks=new ArrayList<>();
            for(ReceiptDraft.Page p:draft.pages){
                File image=page(draft,p);if(!image.isFile())throw new IOException("De originele bonfoto ontbreekt");
                com.google.mlkit.vision.text.Text text=com.google.android.gms.tasks.Tasks.await(recognizer.process(com.google.mlkit.vision.common.InputImage.fromFilePath(context,Uri.fromFile(image))),45,java.util.concurrent.TimeUnit.SECONDS);
                parts.add(ReceiptActivity.orderedText(text));blocks.add(text.getText());
            }
            return ReceiptRecognition.select(ReceiptParser.money(draft.totalText),Arrays.asList(ReceiptParser.mergePages(parts),ReceiptParser.mergePages(blocks)));
        }finally{recognizer.close();}
    }
    /** Quarantine photos before the database commit, so failures can restore them. */
    boolean deleteSavedPurchase(String id)throws Exception{
        validateReceiptId(id);
        synchronized(DELETE_LOCK){
            recoverDeletedPurchases();
            try(Store db=new Store(context)){
                if(!db.hasPurchase(id))return false;
                File original=new File(root,id),trash=new File(root,".deleted-"+id);
                boolean moved=original.exists();
                if(moved&&(trash.exists()||!original.renameTo(trash)))throw new IOException("Bonfoto’s konden niet worden vrijgemaakt");
                boolean removed;
                try{removed=db.deletePurchase(id);}
                catch(RuntimeException e){if(moved&&!trash.renameTo(original))android.util.Log.e("ReceiptFiles","Bonfoto’s worden bij de volgende controle hersteld");throw e;}
                clearMatchingDraft(id);
                if(!deleteTree(trash))android.util.Log.w("ReceiptFiles","Verwijderde bonfoto’s worden later verder opgeruimd");
                return removed;
            }
        }
    }
    private void clearMatchingDraft(String id){
        synchronized(DRAFT_LOCK){try{ReceiptDraft activeDraft=load();if(activeDraft!=null&&id.equals(activeDraft.id))active().delete();}catch(Exception e){android.util.Log.w("ReceiptFiles","Concept niet aangepast tijdens opruimen",e);}}
    }
    /** Finish a committed delete, or restore photos when a crash rolled the database back. */
    void recoverDeletedPurchases(){
        synchronized(DELETE_LOCK){
            File[] pending=root.listFiles((directory,name)->name.startsWith(".deleted-"));if(pending==null||pending.length==0)return;
            try(Store db=new Store(context)){
                for(File trash:pending){String id=trash.getName().substring(9);if(!id.matches("[a-fA-F0-9-]{36}"))continue;
                    if(db.hasPurchase(id)){
                        File original=new File(root,id);if(!original.exists()&&!trash.renameTo(original))android.util.Log.w("ReceiptFiles","Bonfoto’s konden nog niet worden hersteld");
                    }else{clearMatchingDraft(id);if(!deleteTree(trash))android.util.Log.w("ReceiptFiles","Bonfoto’s konden nog niet worden opgeruimd");}
                }
            }
        }
    }
    private void validateReceiptId(String id){if(id==null||!id.matches("[a-fA-F0-9-]{36}"))throw new IllegalArgumentException("Ongeldige bon");}
    private boolean deleteTree(File file){
        try{
        if(!file.exists())return true;
        File expected=new File(file.getParentFile().getCanonicalFile(),file.getName());
        // Delete a link itself, never follow it outside this receipt's folder.
        if(!expected.equals(file.getCanonicalFile()))return file.delete();
        boolean complete=true;
        if(file.isDirectory()){File[] children=file.listFiles();if(children==null)return false;for(File child:children)complete=deleteTree(child)&&complete;}
        return file.delete()&&complete;
        }catch(IOException e){android.util.Log.w("ReceiptFiles","Bonfoto’s konden nog niet worden opgeruimd",e);return false;}
    }
    void clear(){synchronized(DRAFT_LOCK){active().delete();}}
    void discard(ReceiptDraft d){clear();File directory=new File(root,d.id);if(d.id.matches("[a-fA-F0-9-]{36}")){File[] all=directory.listFiles();if(all!=null)for(File f:all)if(f.isFile())f.delete();directory.delete();}}

    private void write(AtomicFile target,String s)throws Exception {
        FileOutputStream out=null;try{out=target.startWrite();out.write(s.getBytes("UTF-8"));target.finishWrite(out);}catch(Exception e){if(out!=null)target.failWrite(out);throw e;}
    }
    ReceiptDraft.Page importImage(ReceiptDraft d,Uri uri)throws Exception {
        BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;
        try(InputStream in=context.getContentResolver().openInputStream(uri)){BitmapFactory.decodeStream(in,null,o);}
        if(o.outWidth<=0||o.outHeight<=0)throw new IOException("Geen bruikbare afbeelding");
        int sample=1;while(Math.max(o.outWidth,o.outHeight)/sample>3200)sample*=2;
        o.inJustDecodeBounds=false;o.inSampleSize=sample;
        Bitmap b;try(InputStream in=context.getContentResolver().openInputStream(uri)){b=BitmapFactory.decodeStream(in,null,o);}
        if(b==null)throw new IOException("Foto kon niet worden gelezen");
        try{
            int orientation=ExifInterface.ORIENTATION_NORMAL;
            try(InputStream in=context.getContentResolver().openInputStream(uri)){orientation=new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL);}catch(Exception ignored){}
            Matrix m=new Matrix();
            switch(orientation){case 2:m.setScale(-1,1);break;case 3:m.setRotate(180);break;case 4:m.setScale(1,-1);break;case 5:m.setRotate(90);m.postScale(-1,1);break;case 6:m.setRotate(90);break;case 7:m.setRotate(270);m.postScale(-1,1);break;case 8:m.setRotate(270);break;}
            if(!m.isIdentity()){Bitmap rotated=Bitmap.createBitmap(b,0,0,b.getWidth(),b.getHeight(),m,true);if(rotated!=b){b.recycle();b=rotated;}}
            int longest=Math.max(b.getWidth(),b.getHeight());if(longest>2600){double scale=2600.0/longest;Bitmap scaled=Bitmap.createScaledBitmap(b,Math.max(1,(int)(b.getWidth()*scale)),Math.max(1,(int)(b.getHeight()*scale)),true);if(scaled!=b){b.recycle();b=scaled;}}
            ReceiptDraft.Page p=new ReceiptDraft.Page();p.file=UUID.randomUUID()+".jpg";p.qualityWarning=qualityWarning(b);
            File f=new File(folder(d),p.file);AtomicFile atomic=new AtomicFile(f);FileOutputStream out=null;
            try{out=atomic.startWrite();if(!b.compress(Bitmap.CompressFormat.JPEG,88,out))throw new IOException("Foto opslaan mislukt");atomic.finishWrite(out);}catch(Exception e){if(out!=null)atomic.failWrite(out);throw e;}
            try(InputStream in=new FileInputStream(f)){MessageDigest md=MessageDigest.getInstance("SHA-256");byte[] bytes=new byte[8192];int n;while((n=in.read(bytes))!=-1)md.update(bytes,0,n);p.hash=hex(md.digest());}
            for(ReceiptDraft.Page old:d.pages)if(old.hash.equals(p.hash)){f.delete();return null;}
            return p;
        }finally{b.recycle();}
    }
    static boolean qualityWarning(Bitmap b){
        if(b.getWidth()<600||b.getHeight()<600)return true;
        double sum=0,edge=0;int n=0;
        for(int y=b.getHeight()/10;y<b.getHeight()*9/10;y+=Math.max(1,b.getHeight()/100))for(int x=b.getWidth()/10;x<b.getWidth()*9/10;x+=Math.max(1,b.getWidth()/100)){
            int a=gray(b.getPixel(x,y)),next=gray(b.getPixel(Math.min(x+2,b.getWidth()-1),y));sum+=a;edge+=Math.abs(a-next);n++;
        }double mean=sum/Math.max(1,n);return mean<45||mean>251||edge/Math.max(1,n)<1.2;
    }
    private static int gray(int c){return (Color.red(c)*30+Color.green(c)*59+Color.blue(c)*11)/100;}
    static String fingerprint(String raw)throws Exception{return hex(MessageDigest.getInstance("SHA-256").digest(ReceiptParser.normalized(raw).getBytes("UTF-8")));}
    private static String hex(byte[] a){StringBuilder s=new StringBuilder();for(byte b:a)s.append(String.format(Locale.ROOT,"%02x",b&255));return s.toString();}
}


