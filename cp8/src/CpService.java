package io.shubolab.bridge;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.media.projection.*;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import java.io.*;

public final class CpService extends Service implements BridgeWire.Events {
    static volatile boolean running;
    static volatile String info="等待授权";
    static final String CHANNEL="projection";
    final Handler ui=new Handler(Looper.getMainLooper());
    final BridgeWire wire=new BridgeWire(this);
    AoaTransport usb;
    MediaProjection projection;
    volatile MirrorVideo video;
    DiAudio audio;
    int uid,w,h,rotation;
    long idleAt,lastLog,allowAt;
    volatile long epoch;
    boolean sound,stopping;
    String usbText="等待 USB",audioText="仅画面",lastNote="";
    final MediaProjection.Callback callback=new MediaProjection.Callback(){
        public void onStop(){ finish("屏幕共享已结束"); }
    };
    public IBinder onBind(Intent i){return null;}
    private Notification notification(String state) {
        Intent self=new Intent(this,CpActivity.class);
        PendingIntent view=PendingIntent.getActivity(this,1,self,PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop=PendingIntent.getService(this,2,new Intent(this,CpService.class).setAction("STOP"),PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,CHANNEL).setContentTitle("DriveLink CP · 正在共享屏幕")
              .setContentText(state).setSmallIcon(getApplicationInfo().icon).setOnlyAlertOnce(true)
              .setOngoing(true).setContentIntent(view).setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
              .addAction(new Notification.Action.Builder(null,"停止共享",stop).build()).build();
    }
    private void note(String text){
        info=text;
        if(stopping||lastNote.equals(text))return;
        lastNote=text; Log.i("DriveCP",text);
        getSystemService(NotificationManager.class).notify(119,notification(text));
    }
    public int onStartCommand(Intent i,int flags,int startId){
        if(i==null||"STOP".equals(i.getAction())){finish("已停止");return START_NOT_STICKY;}
        if(running)return START_NOT_STICKY;
        try {
            NotificationManager nm=getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL,"屏幕共享",NotificationManager.IMPORTANCE_LOW));
            startForeground(119,notification("等待 DiPlay 前台和车机 USB"),ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            uid=DiTarget.uid(this);
            Intent grant=i.getParcelableExtra("grant",Intent.class);
            if(grant==null||Build.VERSION.SDK_INT!=33||uid<0||!DiTouch.connected())throw new IOException("请检查 Android 13、DiPlay 和反控服务");
            projection=getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,grant);
            if(projection==null)throw new IOException("录屏未授权");
            projection.registerCallback(callback,ui);
            running=true;
            sound=i.getBooleanExtra("audio",false)&&checkSelfPermission("android.permission.RECORD_AUDIO")==PackageManager.PERMISSION_GRANTED;
            idleAt=SystemClock.elapsedRealtime();
            DiTouch.watch(()->{if(!stopping)pause();});
            usb=new AoaTransport(this,new AoaTransport.Listener(){
                public void connected(InputStream in,OutputStream out)throws Exception{
                    try{wire.serve(in,out,"USB");}finally{ui.post(()->{ if(!stopping)finish("USB 已断开，重新接线后请再启动");});}
                }
                public void status(String s){
                    Log.i("DriveCP",s);
                    usbText=s.equals("AOA connected")?"USB 已连接":s.startsWith("Allow")?"请允许 USB 配件":s.startsWith("Waiting")?"等待车机 USB":s;
                }
            });
            usb.start();
            ui.post(tick);
        }catch(Exception e){Log.e("DriveCP","初始化",e);finish("启动失败 · "+e.getMessage());}
        return START_NOT_STICKY;
    }
    private final Runnable tick=new Runnable(){
        public void run(){
            if(stopping)return;
            long now=SystemClock.elapsedRealtime();
            if(!DiTouch.connected()){finish("反控服务已关闭");return;}
            if(!getSystemService(PowerManager.class).isInteractive()){finish("屏幕已关闭");return;}
            if(wire.peers()==0||!DiTouch.allowed()){
                pause();
                if(now-idleAt>120000){finish("等待超时，请重新授权");return;}
                note(wire.peers()==0?usbText:"USB 已连接，等待 DiPlay 全屏");
            }else{
                Display d=getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
                Point p=new Point();
                d.getRealSize(p);
                if(video!=null&&(w!=p.x||h!=p.y||d.getRotation()!=rotation))pause();
                if(video==null){
                    if(allowAt==0)allowAt=now;
                    if(now-allowAt>=350){
                        if(DiTarget.uid(CpService.this)!=uid){finish("接收应用有变化，请重新确认");return;}
                        w=p.x;h=p.y;rotation=d.getRotation();
                        begin();
                    }
                }
                if(video!=null){
                    note("USB 已连接 · 720p · "+audioText);
                    if(now-lastLog>1800){
                        lastLog=now;
                        Log.i("DriveCP","avc="+wire.videos+" key="+wire.keys+" audio="+wire.audios+" out="+wire.sent+" drop="+wire.dropped+" touch="+wire.touches);
                    }
                }
            }
            if(!stopping)ui.postDelayed(this,125);
        }
    };
    void begin(){
        long id=++epoch;
        video=new MirrorVideo(projection,wire,msg->ui.post(()->{if(id==epoch)finish(msg);}));
        try{video.start(w,h,getResources().getDisplayMetrics().densityDpi);}
        catch(Exception e){Log.e("DriveCP","AVC",e);finish("编码失败 · "+e.getMessage());return;}
        if(sound){
            audioText="等待媒体音频";
            audio=new DiAudio(projection,wire,uid,msg->ui.post(()->{if(id==epoch)audioText=msg;}));
            try{audio.start();}catch(Exception e){audio.close();audio=null;audioText="无媒体音频";Log.w("DriveCP","音频不可用",e);}
        }
    }
    void pause(){
        allowAt=0;
        if(video==null)return;
        epoch++; idleAt=SystemClock.elapsedRealtime();
        MirrorVideo old=video;video=null;
        DiTouch.reset();
        if(audio!=null){audio.close();audio=null;}
        old.close();wire.reset();
    }
    void finish(String msg){
        if(stopping)return;
        stopping=true;info=msg;Log.i("DriveCP",msg);stopSelf();
    }
    public void onDestroy(){
        if(!stopping)info="已停止";
        stopping=true;running=false;
        DiTouch.watch(null);ui.removeCallbacksAndMessages(null);
        if(usb!=null)usb.close();wire.close();pause();
        if(projection!=null){projection.unregisterCallback(callback);projection.stop();projection=null;}
        stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();
    }
    public void status(String s){if(!s.startsWith("AVC")&&!s.startsWith("Audio"))Log.i("DriveCP",s);}
    public void refreshVideo(){MirrorVideo m=video;if(m!=null)m.requestKey();}
    public void touch(int a,int x,int y){
        long at=SystemClock.uptimeMillis(), id=epoch;
        if(video==null||wire.peers()!=1)return;
        ui.post(()->{
            if(stopping||id!=epoch||video==null||!DiTouch.allowed()||SystemClock.uptimeMillis()-at>180){DiTouch.reset();return;}
            int[] box=MirrorVideo.content(w,h);
            int px=(int)Math.min(1279,(long)x*1280/1000000);
            int py=(int)Math.min(719,(long)y*720/1000000);
            if(px<box[0]||py<box[1]||px>=box[2]||py>=box[3]){DiTouch.reset();return;}
            DiTouch.touch(a,(px-box[0])*w/(box[2]-box[0]),(py-box[1])*h/(box[3]-box[1]),w,h);
        });
    }
}
