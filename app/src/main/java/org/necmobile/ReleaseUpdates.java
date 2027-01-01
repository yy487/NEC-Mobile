package org.necmobile;

import android.app.*;
import android.app.job.*;
import android.content.*;
import org.json.*;
import java.net.*;
import java.io.*;
import java.util.*;
import javax.net.ssl.SSLException;

public final class ReleaseUpdates extends JobService {
    static final String API = "https://api.github.com/repos/yy487/NEC-Mobile/releases?per_page=50";
    static final String FEED = "https://yy487.github.io/NEC-Mobile/releases.json";
    private static final int JOB = 98088;
    private static final String CHANNEL = "releases";
    private static final String BUILD = BuildConfig.VERSION_NAME + "/" + BuildConfig.VERSION_CODE;
    private static final String NUMBER = "[0-9]{1,6}(\\.[0-9]{1,6}){0,3}";
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("release-updates",MODE_PRIVATE); }
    static String version(String tag) { return tag.replaceFirst("(?i)^(android[-_/])?v?", ""); }
    static int compare(String a,String b) {
        String[] x=a.split("\\."), y=b.split("\\.");
        for (int i=0;i<Math.max(x.length,y.length);i++) {
            int d=Integer.compare(i<x.length?Integer.parseInt(x[i]):0,i<y.length?Integer.parseInt(y[i]):0);
            if (d!=0) return d;
        }
        return 0;
    }
    static boolean https(String value) {
        try { URI u=new URI(value); return "https".equalsIgnoreCase(u.getScheme()) && u.getHost()!=null && u.getUserInfo()==null; }
        catch(Exception e) { return false; }
    }
    private static JSONArray read(String url) throws Exception {
        if (!https(url)) throw new IOException("更新源需要 HTTPS 地址");
        HttpURLConnection conn=(HttpURLConnection)new URL(url).openConnection();
        conn.setConnectTimeout(5000); conn.setReadTimeout(6500); conn.setRequestProperty("User-Agent","NEC-Mobile");
        conn.setUseCaches(false);
        conn.setRequestProperty("Accept","application/json");
        try {
            int code=conn.getResponseCode();
            if(code!=200) throw new IOException("HTTP "+code);
            try (InputStream in=conn.getInputStream(); ByteArrayOutputStream out=new ByteArrayOutputStream()) {
                Library.copy(in,out,2*1024*1024);
                Object data=new JSONTokener(out.toString("UTF-8")).nextValue();
                if(data instanceof JSONArray) return (JSONArray)data;
                if(data instanceof JSONObject) return ((JSONObject)data).getJSONArray("releases");
                throw new JSONException("Invalid feed");
            }
        } finally { conn.disconnect(); }
    }
    // Find the published version independently of the installed build. A
    // locally distributed build may be ahead of every public APK.
    static final class Release {
        final String version, download, mirror;
        Release(String version,String download,String mirror) {
            this.version=version; this.download=download; this.mirror=mirror;
        }
    }
    static Release latest(JSONArray releases) {
        Release best=null;
        for (int i=0;i<releases.length();i++) {
            JSONObject r=releases.optJSONObject(i);
            if(r==null || r.optBoolean("draft") || r.optBoolean("prerelease")) continue;
            String v=version(r.optString("tag_name",r.optString("tag")).trim());
            if (!v.matches(NUMBER) || (best!=null && compare(v,best.version)<=0)) continue;
            JSONArray assets=r.optJSONArray("assets"); if (assets==null) continue;
            for (int j=0;j<assets.length();j++) {
                JSONObject a=assets.optJSONObject(j); if(a==null) continue;
                String name=a.optString("name").toLowerCase(Locale.ROOT);
                String download=a.optString("browser_download_url",a.optString("url"));
                if (!name.endsWith(".apk") || !name.contains("arm64") || !https(download) ||
                        !"uploaded".equals(a.optString("state","uploaded"))) continue;
                String mirror=a.optString("mirror");
                best=new Release(v,download,https(mirror)?mirror:"");
                if(name.contains("builtin-bios")) break;
            }
        }
        return best;
    }
    static final class Result {
        final String status, source, download, mirror, version;
        final long checked;
        final boolean available, failed, notifications;
        Result(Context c) {
            SharedPreferences p=prefs(c);
            boolean valid=BUILD.equals(p.getString("checkedFor","")) &&
                    p.getString("feed","").equals(p.getString("checkedFeed",""));
            checked=valid?p.getLong("checked",0):0;
            source=valid?p.getString("source",""):"";
            version=valid?p.getString("version",""):"";
            String error=valid?p.getString("failure",""):"";
            failed=!error.isEmpty();
            int order=version.matches(NUMBER)?compare(version,BuildConfig.VERSION_NAME):0;
            String apk=p.getString("download","");
            available=!failed && order>0 && https(apk);
            download=available?apk:"";
            mirror=available?p.getString("mirror",""):"";
            status=failed?error:checked==0?"":available?"可更新至 "+version:
                    order<0?"本机版本高于已发布的稳定版 "+version:"当前已是最新稳定版 "+version;
            notifications=notificationsEnabled(c);
        }
    }
    private static String failure(Exception error) {
        if(error instanceof SocketTimeoutException) return "连接超时";
        if(error instanceof UnknownHostException) return "域名解析失败";
        if(error instanceof SSLException) return "HTTPS 连接失败";
        if(error instanceof JSONException) return "清单格式错误";
        String detail=error.getMessage();
        return detail!=null && detail.matches("HTTP [0-9]{3}")?detail:"无法读取更新源";
    }
    static synchronized void check(Context c, boolean manual) {
        SharedPreferences p=prefs(c);
        if (!manual && !p.getBoolean("enabled",true)) return;
        Result previous=new Result(c);
        long age=System.currentTimeMillis()-previous.checked;
        if(!manual && previous.checked>0 && age>=0 && age<(previous.failed?15*60000L:12*3600000L)) {
            notifyIfNeeded(c,previous);
            return;
        }
        String mirror=p.getString("feed","");
        Map<String,String> endpoints=new LinkedHashMap<>();
        if(!mirror.isEmpty()) endpoints.put(mirror,"镜像");
        endpoints.put(API,"GitHub"); endpoints.put(FEED,"官网");
        Release best=null;
        String source="";
        List<String> errors=new ArrayList<>();
        for(Map.Entry<String,String> endpoint:endpoints.entrySet()) {
            try {
                Release candidate=latest(read(endpoint.getKey()));
                if(candidate==null) { errors.add(endpoint.getValue()+" 未找到稳定版 ARM64 APK"); continue; }
                if(best==null || compare(candidate.version,best.version)>0) {
                    best=candidate;
                    source=endpoint.getValue();
                }
                // A reachable mirror can be behind the published release.
                if(endpoint.getKey().equals(API) || compare(best.version,BuildConfig.VERSION_NAME)>0) break;
            } catch(Exception e) { errors.add(endpoint.getValue()+" "+failure(e)); }
        }
        if(!mirror.equals(p.getString("feed",""))) return;
        SharedPreferences.Editor edit=p.edit().putString("checkedFor",BUILD).putString("checkedFeed",mirror)
                .putLong("checked",System.currentTimeMillis()).putString("source",source).remove("page").remove("status");
        boolean newer=best!=null && compare(best.version,BuildConfig.VERSION_NAME)>0;
        edit.putString("version",best!=null?best.version:"").putString("download",newer?best.download:"")
                .putString("mirror",newer?best.mirror:"").putString("failure",best==null?"检查失败 · "+String.join("，",errors):"").apply();
        if(!newer) c.getSystemService(NotificationManager.class).cancel(JOB);
        else if(!manual) notifyIfNeeded(c,new Result(c));
    }
    static boolean notificationsEnabled(Context c) {
        NotificationManager manager=c.getSystemService(NotificationManager.class);
        NotificationChannel channel=manager.getNotificationChannel(CHANNEL);
        return manager.areNotificationsEnabled() && (channel==null || channel.getImportance()!=NotificationManager.IMPORTANCE_NONE);
    }
    private static void notifyIfNeeded(Context c,Result result) {
        SharedPreferences p=prefs(c);
        String version=result.version;
        if(!result.available || !result.notifications || !p.getBoolean("enabled",true) || version.equals(p.getString("notified",""))) return;
        NotificationManager manager=c.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,"版本更新",NotificationManager.IMPORTANCE_DEFAULT));
        Intent open=new Intent(c,MainActivity.class).putExtra("updates",true).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent tap=PendingIntent.getActivity(c,JOB,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        try {
            manager.notify(JOB,new Notification.Builder(c,CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("NEC Mobile "+version).setContentText("点此查看稳定版更新").setContentIntent(tap).setAutoCancel(true).build());
            p.edit().putString("notified",version).apply();
        } catch(SecurityException denied) { /* Permission changed after the check. Keep the in-app result. */ }
    }
    static void schedule(Context c) {
        JobScheduler jobs=c.getSystemService(JobScheduler.class);
        boolean enabled=prefs(c).getBoolean("enabled",true);
        if (!enabled || !new Result(c).available) c.getSystemService(NotificationManager.class).cancel(JOB);
        if (!enabled) { jobs.cancel(JOB); return; }
        if (jobs.getPendingJob(JOB)==null) jobs.schedule(new JobInfo.Builder(JOB,new ComponentName(c,ReleaseUpdates.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(24*3600000L).setPersisted(true).build());
    }
    @Override public boolean onStartJob(JobParameters params) {
        new Thread(()->{try { check(this,false); } finally { jobFinished(params,false); }},"release-check").start(); return true;
    }
    @Override public boolean onStopJob(JobParameters params) { return true; }
}
