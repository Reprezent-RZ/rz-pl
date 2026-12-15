package sk.rz.installer;
import android.app.Activity;
import android.content.*;
import android.content.pm.*;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.security.*;
import java.util.*;

public final class MainActivity extends Activity {
 static final String REPO="Reprezent-RZ/rz-pl";
 static final String PKG="sk.rz.player.debug";
 static final String CERT="54b9c06e96abbd42d54c67cc7cc2c98d2395c75b4eeb55cf33d3d736b8d8edb2";
 static final long MAX=250L*1024*1024;
 static final int SETTINGS=20,INSTALL=21;
 TextView installed,status,available; Button check,download,open; ProgressBar progress;
 volatile boolean busy=false;
 Asset asset;
 static class Asset {String tag,name,url,digest; long size;}
 @Override public void onCreate(Bundle b){
   super.onCreate(b);
   if(b==null)new File(getCacheDir(),"player.part").delete();
   ScrollView sv=new ScrollView(this);sv.setFillViewport(true);sv.setBackgroundColor(Color.rgb(17,24,39));
   LinearLayout ll=new LinearLayout(this);ll.setOrientation(LinearLayout.VERTICAL);ll.setPadding(dp(24),dp(24),dp(24),dp(24));sv.addView(ll);
   TextView title=label(ll,"RZ Installer",32);title.setTextColor(0xffe6a14a);
   installed=label(ll,"",18);available=label(ll,"Android "+Build.VERSION.RELEASE+" · "+android.text.TextUtils.join(", ",Build.SUPPORTED_ABIS),16);
   check=button(ll,"Skontrolovať aktualizáciu");download=button(ll,"Nainštalovať");open=button(ll,"Otvoriť RZ Player");
   progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);progress.setMax(100);ll.addView(progress,new LinearLayout.LayoutParams(-1,dp(8)));progress.setVisibility(View.GONE);
   status=label(ll,"",16);setContentView(sv);
   check.setOnClickListener(v->fetch());download.setOnClickListener(v->getApk());open.setOnClickListener(v->launchPlayer());check.requestFocus();refresh();fetch();
 }
 int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
 TextView label(LinearLayout l,String text,int size){TextView v=new TextView(this);v.setText(tr(text));v.setTextSize(size);v.setTextColor(0xffe5e7eb);v.setPadding(0,dp(10),0,dp(10));l.addView(v);return v;}
 Button button(LinearLayout l,String text){Button b=new Button(this);b.setText(tr(text));b.setAllCaps(false);b.setTextSize(18);l.addView(b,new LinearLayout.LayoutParams(-1,dp(56)));return b;}
 PackageInfo current(){try{return getPackageManager().getPackageInfo(PKG,0);}catch(PackageManager.NameNotFoundException e){return null;}}
 long code(PackageInfo p){return Build.VERSION.SDK_INT>=28?p.getLongVersionCode():p.versionCode;}
 void refresh(){PackageInfo pi=current();installed.setText(pi==null?tr("RZ Player nie je nainštalovaný"):tr("Nainštalované: ")+pi.versionName);open.setEnabled(!busy&&pi!=null);download.setEnabled(!busy&&asset!=null);download.setText(tr(pi==null?"Nainštalovať":"Stiahnuť / aktualizovať"));check.setEnabled(!busy);}
 void setBusy(boolean b){busy=b;refresh();progress.setVisibility(b?View.VISIBLE:View.GONE);}
 void msg(String s){status.setText(tr(s));}
 String tr(String s){
   if(!"cs".equals(Locale.getDefault().getLanguage()))return s;
   switch(s){
    case "Skontrolovať aktualizáciu":return "Zkontrolovat aktualizaci";
    case "Nainštalovať":return "Nainstalovat";
    case "Otvoriť RZ Player":return "Otevřít RZ Player";
    case "RZ Player nie je nainštalovaný":return "RZ Player není nainstalovaný";
    case "Nainštalované: ":return "Nainstalováno: ";
    case "Stiahnuť / aktualizovať":return "Stáhnout / aktualizovat";
    case "Kontrolujem GitHub…":return "Kontroluji GitHub…";
    case "Dostupné: ":return "Dostupné: ";
    case "Pripravené na stiahnutie.":return "Připraveno ke stažení.";
    case "Najnovšia verzia nie je dostupná. Skontroluj internet alebo či je vydanie na GitHube zverejnené.":return "Nejnovější verze není dostupná. Zkontroluj internet nebo zda je vydání na GitHubu zveřejněné.";
    case "Sťahujem ":return "Stahuji ";
    case "Najnovšia verzia je už nainštalovaná.":return "Nejnovější verze je již nainstalována.";
    case "APK overené. Potvrď inštaláciu.":return "APK ověřeno. Potvrď instalaci.";
    case "Sťahovanie alebo overenie APK zlyhalo. Inštalácia sa nezačne.":return "Stažení nebo ověření APK selhalo. Instalace se nespustí.";
    case "Systém nedovolil spustiť inštaláciu.":return "Systém nedovolil spustit instalaci.";
    case "Povoľ inštalovanie aplikácií z RZ Installera.":return "Povol instalaci aplikací z RZ Installeru.";
    case "RZ Player je dostupný.":return "RZ Player je dostupný.";
    case "Inštalácia nebola dokončená.":return "Instalace nebyla dokončena.";
    default:return s;
   }
 }
 void fetch(){if(busy)return;setBusy(true);progress.setIndeterminate(true);msg("Kontrolujem GitHub…");new Thread(()->{
   try{HttpURLConnection c=connect("https://api.github.com/repos/"+REPO+"/releases/latest");
     byte[] data=readLimited(c,1024*1024);JSONObject root=new JSONObject(new String(data,"UTF-8"));JSONArray arr=root.getJSONArray("assets");Asset chosen=choose(root.optString("tag_name"),arr);
     runOnUiThread(()->{asset=chosen;available.setText(tr("Dostupné: ")+chosen.tag+" · "+chosen.name+" · "+String.format(Locale.ROOT,"%.1f MB",chosen.size/1e6));setBusy(false);msg("Pripravené na stiahnutie.");});
   }catch(Exception e){runOnUiThread(()->{asset=null;setBusy(false);msg("Najnovšia verzia nie je dostupná. Skontroluj internet alebo či je vydanie na GitHube zverejnené.");});}
 }).start();}
 Asset choose(String tag,JSONArray arr)throws Exception{
   ArrayList<String> abis=new ArrayList<>(Arrays.asList(Build.SUPPORTED_ABIS));abis.add("universal");
   for(String abi:abis)for(int j=0;j<arr.length();j++){
     JSONObject o=arr.getJSONObject(j);String name=o.optString("name");
     if(!name.matches("RZ-Player-[0-9][0-9A-Za-z._-]*-"+java.util.regex.Pattern.quote(abi)+"\\.apk"))continue;
     Asset a=new Asset();a.tag=tag;a.name=name;a.url=o.getString("browser_download_url");a.digest=o.optString("digest","");a.size=o.getLong("size");
     if(a.size<=0||a.size>MAX||!a.url.startsWith("https://github.com/"+REPO+"/releases/download/"))continue;
     return a;
   }throw new IOException("ABI unavailable");
 }
 static boolean allowed(URL u){String h=u.getHost();return "https".equals(u.getProtocol())&&u.getUserInfo()==null&&(u.getPort()==-1||u.getPort()==443)&&(h.equals("api.github.com")||h.equals("github.com")||h.equals("release-assets.githubusercontent.com")||h.equals("objects.githubusercontent.com")||h.equals("github-releases.githubusercontent.com"));}
 static HttpURLConnection connect(String s)throws Exception{URL u=new URL(s);for(int i=0;i<6;i++){
   if(!allowed(u))throw new IOException("Unexpected origin");HttpURLConnection c=(HttpURLConnection)u.openConnection();c.setInstanceFollowRedirects(false);c.setConnectTimeout(15000);c.setReadTimeout(30000);c.setRequestProperty("User-Agent","RZ-Installer/1.1");c.setRequestProperty("Accept-Encoding","identity");
   int r=c.getResponseCode();if(r==301||r==302||r==303||r==307||r==308){String loc=c.getHeaderField("Location");c.disconnect();if(loc==null)throw new IOException("redirect");u=new URL(u,loc);continue;}
   if(r!=200){c.disconnect();throw new IOException("HTTP "+r);}return c;
 }throw new IOException("redirect limit");}
 static byte[] readLimited(HttpURLConnection c,int max)throws Exception{try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1){if(out.size()+n>max)throw new IOException("limit");out.write(b,0,n);}return out.toByteArray();}finally{c.disconnect();}}
 static String hex(byte[] b){StringBuilder s=new StringBuilder();for(byte x:b)s.append(String.format(Locale.ROOT,"%02x",x&255));return s.toString();}
 void getApk(){if(busy||asset==null)return;Asset a=asset;setBusy(true);progress.setIndeterminate(false);progress.setProgress(0);msg(tr("Sťahujem ")+a.name+"…");
 new Thread(()->{File part=new File(getCacheDir(),"player.part");File apk=new File(getCacheDir(),"player.apk");part.delete();apk.delete();
   String stage="DOWNLOAD";
   try{MessageDigest sha=MessageDigest.getInstance("SHA-256");HttpURLConnection c=connect(a.url);long total=0;int last=-1;
     try(InputStream in=c.getInputStream();FileOutputStream o=new FileOutputStream(part)){byte[] buf=new byte[65536];int n;while((n=in.read(buf))!=-1){total+=n;if(total>a.size||total>MAX)throw new IOException("size");o.write(buf,0,n);sha.update(buf,0,n);int pct=(int)(100*total/a.size);if(pct!=last){last=pct;final int p=pct;runOnUiThread(()->progress.setProgress(p));}}}finally{c.disconnect();}
     stage="SIZE"; if(total!=a.size)throw new IOException("truncated");stage="SHA256";if(a.digest.startsWith("sha256:")&&!a.digest.substring(7).equalsIgnoreCase(hex(sha.digest())))throw new SecurityException("digest");
     stage="CACHE";if(!part.renameTo(apk))throw new IOException("rename");stage="APK_VERIFY";PackageInfo pi=verify(apk);PackageInfo old=current();
     if(old!=null&&code(pi)<code(old))throw new SecurityException("downgrade");
     runOnUiThread(()->{setBusy(false);if(old!=null&&code(pi)==code(old)){apk.delete();msg("Najnovšia verzia je už nainštalovaná.");}else{msg("APK overené. Potvrď inštaláciu.");install();}});
   }catch(Exception e){String why=stage+" / "+e.getClass().getSimpleName();if("APK_VERIFY".equals(stage)&&e instanceof SecurityException)why+=" / "+e.getMessage();final String diagnostic=why;android.util.Log.e("RZInstaller",diagnostic);part.delete();apk.delete();runOnUiThread(()->{setBusy(false);msg("Sťahovanie alebo overenie APK zlyhalo. Inštalácia sa nezačne.");status.append("\n"+diagnostic);});}
 }).start();}
 PackageInfo verify(File f)throws Exception{int flags=Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES;
   PackageManager pm=getPackageManager();PackageInfo pi=pm.getPackageArchiveInfo(f.getPath(),flags);
   android.content.pm.Signature[] signatures=null;
   if(pi!=null)signatures=Build.VERSION.SDK_INT>=28?(pi.signingInfo==null?null:pi.signingInfo.getApkContentsSigners()):pi.signatures;
   // Android 9 vendor frameworks sometimes expose archive signatures only through the legacy flag.
   // Only fall back when the new API supplied no signer; an actual signer mismatch is never ignored.
   if(Build.VERSION.SDK_INT>=28&&(pi==null||signatures==null||signatures.length==0)){
     android.util.Log.i("RZInstaller","Archive signingInfo unavailable; trying legacy signature API");
     pi=pm.getPackageArchiveInfo(f.getPath(),PackageManager.GET_SIGNATURES);
     signatures=pi==null?null:pi.signatures;
   }
   if(pi==null)throw new SecurityException("ARCHIVE_PARSE_NULL");
   if(!PKG.equals(pi.packageName))throw new SecurityException("PACKAGE_MISMATCH");
   if(signatures==null||signatures.length!=1)throw new SecurityException("SIGNERS_MISSING_OR_MULTIPLE");
   if(!CERT.equals(hex(MessageDigest.getInstance("SHA-256").digest(signatures[0].toByteArray()))))throw new SecurityException("CERT_MISMATCH");return pi;
 }
 void install(){File apk=new File(getCacheDir(),"player.apk");if(!apk.exists())return;
   try{verify(apk);if(Build.VERSION.SDK_INT>=26&&!getPackageManager().canRequestPackageInstalls()){
     startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+getPackageName())),SETTINGS);return;}
     Uri uri=Uri.parse("content://sk.rz.installer.apk/player.apk");Intent i=new Intent(Intent.ACTION_INSTALL_PACKAGE);i.setDataAndType(uri,"application/vnd.android.package-archive");i.putExtra(Intent.EXTRA_RETURN_RESULT,true);i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);i.setClipData(ClipData.newRawUri("APK",uri));startActivityForResult(i,INSTALL);
   }catch(Exception e){msg("Systém nedovolil spustiť inštaláciu.");}
 }
 @Override protected void onActivityResult(int req,int res,Intent data){super.onActivityResult(req,res,data);
   if(req==SETTINGS){if(Build.VERSION.SDK_INT<26||getPackageManager().canRequestPackageInstalls())install();else msg("Povoľ inštalovanie aplikácií z RZ Installera.");}
   if(req==INSTALL){PackageInfo pi=current();File f=new File(getCacheDir(),"player.apk");boolean ok=false;try{ok=pi!=null&&code(pi)>=code(verify(f));}catch(Exception ignored){}if(ok)f.delete();refresh();msg(ok?"RZ Player je dostupný.":"Inštalácia nebola dokončená.");}
 }
 void launchPlayer(){Intent i=getPackageManager().getLeanbackLaunchIntentForPackage(PKG);if(i==null)i=getPackageManager().getLaunchIntentForPackage(PKG);if(i!=null)startActivity(i);}
}
