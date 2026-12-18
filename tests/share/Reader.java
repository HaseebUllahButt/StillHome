package dev.fixture.reader;
import android.app.Activity;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.widget.TextView;
import java.io.*;
import java.util.zip.*;
import java.security.MessageDigest;
import java.util.*;

public class Reader extends Activity {
    static void check(boolean ok,String err){if(!ok) throw new IllegalStateException(err);}
    static byte[] digest(InputStream in)throws Exception{
        MessageDigest hash=MessageDigest.getInstance("SHA-256");
        byte[] b=new byte[8192];
        int n;
        while((n=in.read(b))!=-1)hash.update(b,0,n);
        return hash.digest();
    }
    void verify(InputStream in,String path)throws Exception{
        try(FileInputStream ref=new FileInputStream(path)){check(Arrays.equals(digest(in),digest(ref)),"digest "+path);}
    }
    String inspect()throws Exception{
        Intent i=getIntent();
        String mime=i.getType();
        if("text/plain".equals(mime)){
            String t=i.getStringExtra(Intent.EXTRA_TEXT);
            check(("https://play.google.com/store/apps/details?id=dev.fixture.single").equals(t),"link");
            return "link";
        }
        boolean multi="application/zip".equals(mime);
        check(multi||"application/vnd.android.package-archive".equals(mime),"type "+mime);
        String pkg="dev.fixture."+(multi?"multi":"single");
        Uri uri=i.getParcelableExtra(Intent.EXTRA_STREAM);
        check(uri!=null&&"content".equals(uri.getScheme()),"scheme");
        int p=android.os.Process.myPid(), u=android.os.Process.myUid();
        check(checkUriPermission(uri,p,u,1)==0,"read");
        check(checkUriPermission(uri,p,u,2)!=0,"write");
        check((i.getFlags() & (2|64|128))==0,"grant scope");
        ContentResolver cr=getContentResolver();
        check(mime.equals(cr.getType(uri)),"type mismatch");
        String name=pkg+(multi?".zip":".apk");
        try(android.database.Cursor c=cr.query(uri,null,null,null,null)){
            check(c.moveToFirst()&&name.equals(c.getString(c.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))),"name");
            check(c.getLong(c.getColumnIndexOrThrow(OpenableColumns.SIZE))>0,"size");
        }
        ApplicationInfo info=getPackageManager().getApplicationInfo(pkg,0);
        try(InputStream in=cr.openInputStream(uri)){
            if(multi){
                Map<String,String> expected=new HashMap<>();
                expected.put("base.apk",info.sourceDir);
                for(int k=0;k<info.splitSourceDirs.length;k++)expected.put("split_"+(k+1)+".apk",info.splitSourceDirs[k]);
                ZipInputStream z=new ZipInputStream(in);ZipEntry e;
                while((e=z.getNextEntry())!=null)verify(z,expected.remove(e.getName()));
                check(expected.isEmpty(),"missing split");
            }else verify(in,info.sourceDir);
        }
        try(InputStream ignored=cr.openInputStream(Uri.withAppendedPath(uri,"other.apk"))){throw new IllegalStateException("sibling");}
        catch(SecurityException|FileNotFoundException expected){}
        return name+" read-only, SHA-256 matches";
    }
    public void onCreate(Bundle b){
        super.onCreate(b);
        TextView t=new TextView(this);setContentView(t);t.setTextSize(24);
        try{String r="PASS "+inspect();t.setText(r);android.util.Log.i("Fixture",r);}
        catch(Exception e){t.setText("FAIL "+e);android.util.Log.e("Fixture","FAIL",e);}
    }
}
