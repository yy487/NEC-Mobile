package org.necmobile;

import android.app.*;
import android.app.job.*;
import android.content.*;
import android.net.Uri;
import android.os.Build;
import org.json.*;
import java.net.*;
import java.io.*;
import java.util.*;

public final class ReleaseUpdates extends JobService {
    static final String API = "https://api.github.com/repos/yy487/NEC-Mobile/releases?per_page=50";
    static final String FEED = "https://yy487.github.io/NEC-Mobile/releases.json";
    private static final int JOB = 98088;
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
        try (InputStream in=conn.getInputStream(); ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            Library.copy(in,out,2*1024*1024);
            Object data=new JSONTokener(out.toString("UTF-8")).nextValue();
            return data instanceof JSONArray ? (JSONArray)data : ((JSONObject)data).getJSONArray("releases");
        } finally { conn.disconnect(); }
    }
    static synchronized String check(Context c, boolean manual) {
        SharedPreferences p=prefs(c); long now=System.currentTimeMillis();
        if (!manual && (!p.getBoolean("enabled",true) || now-p.getLong("checked",0)<12*3600000L)) return p.getString("status","");
        LinkedHashSet<String> endpoints=new LinkedHashSet<>();
        String mirror=p.getString("feed",""); if (!mirror.isEmpty()) endpoints.add(mirror);
        endpoints.add(API); endpoints.add(FEED);
        for (String endpoint:endpoints) try {
            JSONArray releases=read(endpoint);
            String best=BuildConfig.VERSION_NAME, link="", direct="", backup="";
            for (int i=0;i<releases.length();i++) {
                JSONObject r=releases.getJSONObject(i);
                String v=version(r.optString("tag_name",r.optString("tag")));
                if (r.optBoolean("draft") || r.optBoolean("prerelease") || !v.matches("[0-9]{1,6}(\\.[0-9]{1,6}){0,3}") || compare(v,best)<=0) continue;
                JSONArray assets=r.optJSONArray("assets"); if (assets==null) continue;
                for (int j=0;j<assets.length();j++) {
                    JSONObject a=assets.getJSONObject(j); String name=a.optString("name").toLowerCase(Locale.ROOT);
                    String download=a.optString("browser_download_url",a.optString("url"));
                    if (!name.endsWith(".apk") || !name.contains("arm64") || !https(download) || (!a.optString("state","uploaded").equals("uploaded"))) continue;
                    String page=r.optString("html_url",r.optString("url"));
                    best=v; direct=download; link=https(page)?page:""; backup=https(a.optString("mirror"))?a.optString("mirror"):"";
                    if(name.contains("builtin-bios")) break;
                }
            }
            String status=direct.isEmpty()?"当前已是最新稳定版":"可更新至 "+best;
            p.edit().putString("version",best).putString("download",direct).putString("mirror",backup).putString("page",link)
                    .putString("status",status).putLong("checked",now).apply();
            if (!direct.isEmpty() && !manual && p.getBoolean("enabled",true) && !best.equals(p.getString("notified",""))) notifyUpdate(c,best);
            return status;
        } catch(Exception ignored) { }
        return "暂时无法连接更新源，可稍后重试";
    }
    private static void notifyUpdate(Context c,String version) {
        NotificationManager manager=c.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("releases","版本更新",NotificationManager.IMPORTANCE_DEFAULT));
        if (!manager.areNotificationsEnabled() || manager.getNotificationChannel("releases").getImportance()==NotificationManager.IMPORTANCE_NONE) return;
        Intent open=new Intent(c,MainActivity.class).putExtra("updates",true).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent tap=PendingIntent.getActivity(c,JOB,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        manager.notify(JOB,new Notification.Builder(c,"releases").setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("NEC Mobile "+version).setContentText("点此查看稳定版更新").setContentIntent(tap).setAutoCancel(true).build());
        prefs(c).edit().putString("notified",version).apply();
    }
    static void schedule(Context c) {
        JobScheduler jobs=c.getSystemService(JobScheduler.class);
        if (!prefs(c).getBoolean("enabled",true)) { jobs.cancel(JOB); return; }
        if (jobs.getPendingJob(JOB)==null) jobs.schedule(new JobInfo.Builder(JOB,new ComponentName(c,ReleaseUpdates.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(24*3600000L).setPersisted(true).build());
    }
    @Override public boolean onStartJob(JobParameters params) {
        new Thread(()->{check(this,false); jobFinished(params,false);},"release-check").start(); return true;
    }
    @Override public boolean onStopJob(JobParameters params) { return true; }
}
