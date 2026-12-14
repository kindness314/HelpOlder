package cn.helpolder.qa.linkprobe;
import android.app.Service;
import android.content.Intent;
import android.media.audiofx.LoudnessEnhancer;
import android.os.IBinder;
import android.util.Log;
import java.io.*;
import java.util.*;
import java.util.regex.*;

public class Probe extends Service {
    private static final Pattern PLAYER = Pattern.compile("AudioPlaybackConfiguration piid:\\d+ .*?u/pid:(\\d+)/\\d+ state:started .*?usage=USAGE_MEDIA .*?sessionId:(\\d+)");
    private Thread worker;
    private String tag = "FamilyProbe";
    public IBinder onBind(Intent i){ return null; }
    public int onStartCommand(Intent i,int flags,int id){
        android.app.NotificationManager nm=getSystemService(android.app.NotificationManager.class);
        nm.createNotificationChannel(new android.app.NotificationChannel("test","Audio test",2));
        startForeground(1,new android.app.Notification.Builder(this,"test").setSmallIcon(android.R.drawable.ic_media_play).setContentTitle("Testing media gain").build());
        if(i != null && i.hasExtra("tag")) tag = i.getStringExtra("tag");
        Log.i(tag,checkSelfPermission(android.Manifest.permission.DUMP) == android.content.pm.PackageManager.PERMISSION_GRANTED ? "GRANTED" : "UNGRANTED");
        if(worker==null){ worker=new Thread(this::observe);worker.start(); }
        return START_NOT_STICKY;
    }
    private void observe(){
        Map<Integer,LoudnessEnhancer> effects=new HashMap<>();
        try {
            Map<Integer,String> targets=new HashMap<>();
            for(String pkg:new String[]{"com.ss.android.ugc.aweme","com.qiyi.video"}) {
                try { targets.put(getPackageManager().getApplicationInfo(pkg,0).uid,pkg); }
                catch(android.content.pm.PackageManager.NameNotFoundException ignored) { }
            }
            while(!Thread.currentThread().isInterrupted()){
                Process p=new ProcessBuilder("/system/bin/dumpsys","-t","3","audio").redirectErrorStream(true).start();
                Set<Integer> seen=new HashSet<>();int rows=0;
                try(BufferedReader reader=new BufferedReader(new InputStreamReader(p.getInputStream()))){
                    for(String line;(line=reader.readLine())!=null;){
                        if(line.contains("Permission Denial") || line.contains("Permission denied")) Log.i(tag,"DENIED");
                        if(line.contains("AudioPlaybackConfiguration piid:"))rows++;
                        Matcher m=PLAYER.matcher(line);if(!m.find())continue;
                        String pkg=targets.get(Integer.valueOf(m.group(1)));int session=Integer.parseInt(m.group(2));
                        if(pkg==null||session<=0)continue;
                        seen.add(session);
                        if(!effects.containsKey(session)){
                            LoudnessEnhancer fx=new LoudnessEnhancer(session);effects.put(session,fx);fx.setTargetGain(300);fx.setEnabled(true);
                            Log.i(tag,fx.getEnabled() ? "ATTACHED" : "DISABLED");
                        }
                    }
                } finally {p.destroy();}
                Iterator<Map.Entry<Integer,LoudnessEnhancer>> it=effects.entrySet().iterator();while(it.hasNext()){Map.Entry<Integer,LoudnessEnhancer> e=it.next();if(!seen.contains(e.getKey())){e.getValue().release();it.remove();}}
                Log.i(tag,rows==0 ? "NO_VISIBLE_ROWS" : "VISIBLE_ROWS");
                Thread.sleep(1400);
            }
        } catch(InterruptedException e){Thread.currentThread().interrupt();}
        catch(Exception e){Log.i(tag,"FAILED");}finally{for(LoudnessEnhancer fx:effects.values())fx.release();}
    }
    public void onDestroy(){if(worker!=null)worker.interrupt();super.onDestroy();}
}
