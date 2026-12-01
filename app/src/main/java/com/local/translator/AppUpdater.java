package com.local.translator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.provider.Settings;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import org.json.*;
import java.io.*;
import java.net.*;
import java.util.*;

final class AppUpdater {
    private static final String API="https://api.github.com/repos/hujiangli-ship-it/fanyi/releases/latest";
    private static final String ASSET="OfflineTranslator.apk";
    private static final long MAX=350L*1024*1024;
    private final Activity a;
    private boolean busy, waitingPermission;
    private File pending;
    AppUpdater(Activity activity){a=activity;}
    private boolean alive(){return !a.isFinishing()&&!a.isDestroyed();}
    private void ui(Runnable r){a.runOnUiThread(()->{if(alive())r.run();});}
    private void say(String s){Toast.makeText(a,s,Toast.LENGTH_LONG).show();}
    private HttpURLConnection connect(String address)throws Exception{
        URL u=new URL(address); if(!"https".equals(u.getProtocol()))throw new IOException("必须使用 HTTPS");
        HttpURLConnection c=(HttpURLConnection)u.openConnection(); c.setConnectTimeout(15000);c.setReadTimeout(45000);
        c.setRequestProperty("User-Agent","OfflineTranslator-Android");
        c.setInstanceFollowRedirects(true);
        return c;
    }
    private int compare(String first,String second){
        String[] x=first.replaceFirst("^v","").split("\\."),y=second.replaceFirst("^v","").split("\\.");
        for(int i=0;i<Math.max(x.length,y.length);i++){
            int p=i<x.length?Integer.parseInt(x[i]):0,q=i<y.length?Integer.parseInt(y[i]):0;
            if(p!=q)return Integer.compare(p,q);
        }return 0;
    }
    void check(boolean manual){
        if(busy){if(manual)say("正在检查或下载更新");return;}
        busy=true;if(manual)say("正在检查更新…");
        new Thread(()->{
            HttpURLConnection c=null;
            try{
                c=connect(API);int code=c.getResponseCode();
                if(code==404){ui(()->{busy=false;if(manual)say("暂无正式发布的更新版本");});return;}
                if(code!=200)throw new IOException("更新服务 HTTP "+code);
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                try(InputStream in=c.getInputStream()){byte[] buf=new byte[8192];int n;while((n=in.read(buf))!=-1){if(bytes.size()+n>1024*1024)throw new IOException("更新信息过大");bytes.write(buf,0,n);}}
                JSONObject release=new JSONObject(bytes.toString("UTF-8"));
                String tag=release.getString("tag_name");
                if(!tag.matches("v[0-9]+(\\.[0-9]+){1,2}"))throw new IOException("版本格式无效");
                if(compare(tag,BuildConfig.VERSION_NAME)<=0){ui(()->{busy=false;if(manual)say("已是最新版本");});return;}
                JSONArray assets=release.getJSONArray("assets");String link=null;
                for(int i=0;i<assets.length();i++){JSONObject v=assets.getJSONObject(i);if(ASSET.equals(v.optString("name"))){link=v.getString("browser_download_url");break;}}
                if(link==null||!link.startsWith("https://github.com/hujiangli-ship-it/fanyi/releases/download/"))throw new IOException("未找到正式安装包");
                final String url=link;
                ui(()->{busy=false;new AlertDialog.Builder(a).setTitle("发现新版本 "+tag).setMessage("联网下载更新，安卓将要求确认安装。建议使用 Wi-Fi。").setNegativeButton("稍后",null).setPositiveButton("下载并更新",(d,w)->download(url)).show();});
            }catch(Exception e){ui(()->{busy=false;if(manual)say("检查更新失败："+e.getMessage());});}
            finally{if(c!=null)c.disconnect();}
        },"update-check").start();
    }
    private void download(String url){
        if(busy)return;busy=true;say("正在下载更新…");
        new Thread(()->{
            File f=null; HttpURLConnection c=null;
            try{
                File dir=new File(a.getCacheDir(),"updates");if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("无法创建更新目录");
                f=new File(dir,"OfflineTranslator.apk");c=connect(url);
                if(c.getResponseCode()!=200)throw new IOException("下载失败 HTTP "+c.getResponseCode());
                long total=0;try(InputStream in=c.getInputStream();OutputStream out=new FileOutputStream(f)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1){total+=n;if(total>MAX)throw new IOException("安装包过大");out.write(b,0,n);}}
                verify(f); final File done=f;
                ui(()->{busy=false;pending=done;install();});
            }catch(Exception e){if(f!=null)f.delete();ui(()->{busy=false;say("更新失败："+e.getMessage());});}
            finally{if(c!=null)c.disconnect();}
        },"update-download").start();
    }
    private void verify(File f)throws Exception{
        PackageManager pm=a.getPackageManager();int flags=PackageManager.GET_SIGNING_CERTIFICATES;
        PackageInfo installed=pm.getPackageInfo(a.getPackageName(),flags);
        PackageInfo next=pm.getPackageArchiveInfo(f.getAbsolutePath(),flags);
        if(next==null||!a.getPackageName().equals(next.packageName)||next.getLongVersionCode()<=installed.getLongVersionCode())throw new IOException("安装包名称或版本不正确");
        if(installed.signingInfo==null||next.signingInfo==null)throw new IOException("无法读取应用签名");
        Set<Signature> a1=new HashSet<>(Arrays.asList(installed.signingInfo.getApkContentsSigners()));
        Set<Signature> a2=new HashSet<>(Arrays.asList(next.signingInfo.getApkContentsSigners()));
        if(a1.isEmpty()||!a1.equals(a2))throw new IOException("签名不一致，无法覆盖更新");
    }
    private void install(){
        if(pending==null||!pending.isFile())return;
        try{
            if(!a.getPackageManager().canRequestPackageInstalls()){
                new AlertDialog.Builder(a).setTitle("允许安装更新").setMessage("请在系统设置中允许本应用安装更新，返回后继续。").setNegativeButton("取消",null).setPositiveButton("前往设置",(d,w)->{try{waitingPermission=true;a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+a.getPackageName())));}catch(Exception e){waitingPermission=false;say("无法打开安装权限设置");}}).show();return;
            }
            verify(pending);
            Uri uri=FileProvider.getUriForFile(a,a.getPackageName()+".updates",pending);
            Intent i=new Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivity(i);
        }catch(Exception e){say("无法安装更新："+e.getMessage());}
    }
    void resume(){if(waitingPermission){waitingPermission=false;if(a.getPackageManager().canRequestPackageInstalls())install();else say("未授权安装，可重新检查更新");}}
}
