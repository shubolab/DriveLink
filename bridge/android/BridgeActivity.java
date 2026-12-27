package io.shubolab.bridge;

import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.os.*;
import android.util.Base64;
import android.util.Log;
import android.view.*;
import android.widget.*;
import com.ucar.vehiclesdk.*;
import com.share.connect.WifiOwnerConfig;
import java.io.*;
import java.util.*;
import java.lang.reflect.*;

public final class BridgeActivity extends Activity implements BridgeWire.Events,SurfaceHolder.Callback {
    private static final int W=1280,H=720;
    private static final String TAG="DriveBridge";
    final Handler ui=new Handler(Looper.getMainLooper());
    final BridgeWire wire=new BridgeWire(this);
    final DebugLink debug=new DebugLink();
    AoaTransport usb;
    PowerGuard power;
    boolean powered,handoff;
    private static BridgeActivity current;
    volatile UCarAdapter sdk;
    TextView pin,info,stats,port;
    SurfaceView display;
    LinearLayout waiting;
    boolean init,ready,casting,session,hasRelay;
    volatile boolean closed;
    long lastBroadcast,progressAt;
    String phase="准备连接",peer="DriveLink",transport="USB 未连接";
    int previewW,previewH;
    private int dp(int v){return (int)(v*getResources().getDisplayMetrics().density+.5f);}
    TextView label(int size,int color,String s){
        TextView t=new TextView(this);t.setTextColor(color);t.setTextSize(size);t.setText(s);
        t.setGravity(Gravity.CENTER);t.setPadding(dp(5),dp(3),dp(5),dp(3));return t;
    }
    @Override public void onCreate(Bundle b){
        super.onCreate(b);current=this;
        getWindow().getDecorView().setSystemUiVisibility(5894);
        FrameLayout root=new FrameLayout(this);root.setBackgroundColor(0xff0a101b);
        display=new SurfaceView(this);
        display.getHolder().addCallback(this);
        root.addView(display,new FrameLayout.LayoutParams(1,1,Gravity.CENTER));
        root.addOnLayoutChangeListener((v,l,t,r,bt,ol,ot,or,ob)->{
            int w=r-l,h=bt-t;if(w<=0||h<=0)return;
            int vw=Math.min(w,h*16/9),vh=vw*9/16;
            if(previewW!=vw||previewH!=vh){
                previewW=vw;previewH=vh;display.setLayoutParams(new FrameLayout.LayoutParams(vw,vh,Gravity.CENTER));
            }
        });
        waiting=new LinearLayout(this);waiting.setOrientation(LinearLayout.VERTICAL);waiting.setGravity(Gravity.CENTER);
        waiting.setBackgroundColor(0xff0c1827);
        waiting.addView(label(15,0xff49dbc1,"DRIVELINK   /   BRIDGE      •      ICCOA"));
        info=label(21,Color.WHITE,phase);waiting.addView(info);
        pin=label(40,0xffe1efff,"—");pin.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);waiting.addView(pin);
        port=label(13,0xffb6c8dd,"USB");waiting.addView(port);
        LinearLayout bar=new LinearLayout(this);
        Button refresh=new Button(this);refresh.setText("刷新广播");
        refresh.setOnClickListener(v->{if(!powered)return;if(!session&&init)advertise(true);else if(!init)permissions();});
        bar.addView(refresh);
        Button stop=new Button(this);stop.setText("结束");stop.setOnClickListener(v->finish());bar.addView(stop);
        bar.setGravity(Gravity.CENTER);waiting.addView(bar);root.addView(waiting);
        stats=label(10,0xffb6f6e7,"");
        stats.setBackgroundColor(0xcc071321);
        root.addView(stats,new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.CENTER_HORIZONTAL));
        power=new PowerGuard(this,root);
        setContentView(root);
        display.setOnTouchListener((v,e)->{
            int a=e.getActionMasked();
            if(a<=3&&e.getPointerCount()==1&&casting)
                touch(a,(int)(1000000f*e.getX()/v.getWidth()),(int)(1000000f*e.getY()/v.getHeight()));
            return true;
        });
        usb=new AoaTransport(this,new AoaTransport.Listener(){
            public void status(String s){transport=s;BridgeActivity.this.status(s);}
            public void connected(InputStream in,OutputStream out)throws Exception{wire.serve(in,out,"AOA");}
        });
        power.start();
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(focused&&power!=null)power.focus();
    }
    @Override protected void onResume(){
        super.onResume();
        if(power!=null)power.check();
    }
    @Override protected void onNewIntent(Intent i){
        super.onNewIntent(i);
        if(power!=null)power.check();
    }
    boolean debugStarted;
    private int cycle;
    void enableBridge(){
        if(closed||powered||handoff)return;
        powered=true;progressAt=0;lastBroadcast=0;
        usb.start();
        if(!debugStarted){debug.start(wire);debugStarted=true;}
        if(init)advertise(false);else permissions();
        ui.removeCallbacks(tick);ui.post(tick);
    }
    void suspendBridge(){
        powered=false;
        cycle++;
        ui.removeCallbacksAndMessages(null);
        pendingRefresh=false;refreshing=false;
        session=false;
        if(sdk!=null){
            try{sdk.stopAdvertise();}catch(Throwable e){error("停止广播",e);}
            try{if(casting)sdk.pauseCast();}catch(Throwable e){error("暂停画面",e);}
            try{sdk.disconnect();}catch(Throwable e){error("断开会话",e);}
            // Disconnect alone leaves the SDK's share service holding a partial
            // wake lock on the 8 SE. Release the complete session on power loss.
            MediaRelay.release(wire);
            try{sdk.unregisterCarConnectListener(connect);}catch(Throwable e){error("移除会话监听",e);}
            try{sdk.unregisterPhoneDataListener(phoneData);}catch(Throwable e){error("移除数据监听",e);}
            try{sdk.deInit();status("POWER SDK deinitialized");}catch(Throwable e){error("关闭接收器",e);}
            sdk=null;init=false;hasRelay=false;
        }
        casting=false;
        wire.reset();
        usb.close();
        phase="等待接通电源";info.setText(phase);pin.setText("—");stats.setText("");
        waiting.setVisibility(View.VISIBLE);
        status("POWER standby, receivers idle");
        // SDK services keep a partial CPU lock on this ROM even after deInit().
        // Hand off the task to a small independent activity, then retire our own process.
        if(!isFinishing()&&!closed){
            handoff=true;
            try{
                startActivity(new Intent(this,IdleActivity.class).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION));
                finish();
                overridePendingTransition(0,0);
            }catch(RuntimeException e){handoff=false;error("进入待机",e);}
        }
    }
    void permissions(){
        ArrayList<String> ask=new ArrayList<>();
        if(Build.VERSION.SDK_INT>=31)Collections.addAll(ask,"BLUETOOTH_SCAN","BLUETOOTH_ADVERTISE","BLUETOOTH_CONNECT");
        if(Build.VERSION.SDK_INT>=33)ask.add("NEARBY_WIFI_DEVICES");
        else Collections.addAll(ask,"ACCESS_COARSE_LOCATION","ACCESS_FINE_LOCATION");
        ArrayList<String> miss=new ArrayList<>();
        for(String p:ask){String key="android.permission."+p;if(checkSelfPermission(key)!=PackageManager.PERMISSION_GRANTED)miss.add(key);}
        if(!miss.isEmpty()){phase="请允许附近设备";requestPermissions(miss.toArray(new String[0]),71);}
        else boot();
    }
    @Override public void onRequestPermissionsResult(int code,String[] p,int[] result){
        super.onRequestPermissionsResult(code,p,result);
        if(code==71&&result.length>0){for(int i:result)if(i!=0){phase="需要附近设备权限";return;}boot();}
    }
    byte[] localId(){
        SharedPreferences pref=getSharedPreferences("link",MODE_PRIVATE);
        String s=pref.getString("identity",null);
        if(s!=null)return Base64.decode(s,Base64.NO_WRAP);
        byte[] b=new byte[6];new java.security.SecureRandom().nextBytes(b);b[0]=(byte)((b[0]&252)|2);
        pref.edit().putString("identity",Base64.encodeToString(b,Base64.NO_WRAP)).apply();return b;
    }
    void boot(){
        if(sdk!=null||!powered)return;
        try{
            UCarConfig config=new UCarConfig.Builder().setCarBrMac(localId()).setDpi(160).setRealDpi(160).setFps(60)
                .setScreenWidth(W).setScreenHeight(H).setVideoDisplayWidth(W).setVideoDisplayHeight(H)
                .setSupportP2P(true).setSupportSoftAP(false).setAllowed5gChannels(new int[]{149,153,157,161,165})
                .setSupportCamera(false).setSupportHevc(false).setSupportMic(false).setUseCustomAudioRecord(false)
                .setSupportStereoRecord(false).setSupportLowLatencyDecodingMode(false).setSupportPOINav(false)
                .setCcdFilePath("ccd.data").setSupportedWorkModes(new UCarCommon.WorkMode.Builder().setSupportNormalCast(true).build()).build();
            sdk=UCarAdapter.getInstance();sdk.registerCarConnectListener(connect);
            sdk.registerPhoneDataListener(phoneData);
            final int generation=cycle;
            boolean posted=sdk.init(getApplicationContext(),config,new ICarInitCallback(){
                public void onInitSuccess(){ui.post(()->{if(!closed&&powered&&generation==cycle){init=true;advertise(false);}});}
                public void onInitFailed(int reason){ui.post(()->{if(closed||!powered||generation!=cycle)return;phase="初始化失败 "+reason;status(phase);});}
            });
            status("init posted="+posted+" canvas=1280x720");
        }catch(Throwable x){error("初始化",x);}
    }
    void advertise(boolean again){
        if(!powered||!init||closed||session)return;
        try{
            lastBroadcast=SystemClock.elapsedRealtime();
            if(again)sdk.stopAdvertise();
            phase="等待 CarWith";status("advertise="+sdk.startAdvertise());
        }catch(Throwable e){error("广播",e);}
    }
    final ICarConnectListener connect=new ICarConnectListener(){
        public void onPinCode(String p,String name){
            ui.post(()->{if(closed||!powered)return;pin.setText(p);if(name!=null&&!name.isEmpty())peer=name;
                status("pairing code available");lastBroadcast=SystemClock.elapsedRealtime();});
        }
        public void onConnectStateChanged(String id,int state,int param){ui.post(()->state(state,param));}
        public void onConnectingProgress(String s,int n){ui.post(()->{progressAt=SystemClock.elapsedRealtime();status("progress "+n);});}
        public void onReconfigureWifiInfo(WifiOwnerConfig info){}
        public void onRethinkBluetoothConnect(boolean b){}
        public UCarCommon.WorkMode onSelectWorkMode(String id,UCarCommon.WorkMode options){
            return options!=null&&options.isSupportNormalCast()?UCarCommon.WorkMode.NORMAL_CAST:UCarCommon.WorkMode.NONE;
        }
    };
    final IPhoneDataListener phoneData=new IPhoneDataListener(){
        public void onNavigationInfoReceived(String s,UCarCommon.NavigationInfo n){}
        public void onMusicInfoReceived(String s,UCarCommon.MusicInfo m){}
        public void onCallInfoReceived(String s,UCarCommon.CallInfo m){}
        public void onPhoneStateInfoReceived(String s,UCarCommon.PhoneStateInfo m){}
        public void onPOIReceived(String s,UCarCommon.POIAddress p){}
        public void onAudioFocusChanged(UCarCommon.AudioType t,int f){}
        public void onAppListStateChanged(String s,List l,UCarCommon.AppListState a){}
        public void onAppStateChanged(String s,int i,boolean b,int k,int m,UCarCommon.AppState a){}
        public UCarCommon.AudioAttributes getAudioAttributesByType(UCarCommon.AudioType t){return null;}
    };
    void state(int n,int param){
        if(closed||!powered)return;status("state="+n+" parameter="+param);
        if(n==2||n==4){session=true;pin.setText("—");phase="正在接收";maybeRelay();cast();}
        if(n==1||n==3||n==5){
            refreshing=false;
            session=false;casting=false;waiting.setVisibility(View.VISIBLE);
            wire.reset();phase=n==3?"连接失败 "+param:"等待 CarWith";
            if(SystemClock.elapsedRealtime()-lastBroadcast>2200)
                ui.postDelayed(()->{if(!closed&&!session&&SystemClock.elapsedRealtime()-lastBroadcast>2100)advertise(true);},2300);
        }
    }
    void maybeRelay(){
        if(!powered||!init||closed)return;
        try{hasRelay=MediaRelay.attach(wire);}
        catch(Throwable x){if(!reported){reported=true;error("监听器不可用",x);}}
    }
    boolean reported;
    void cast(){
        if(!powered||refreshing||!ready||!session||closed||casting||!display.getHolder().getSurface().isValid())return;
        try{
            casting=sdk.startCast(display.getHolder().getSurface(),W,H,()->ui.post(()->{
                if(!closed&&session){waiting.setVisibility(View.GONE);status("First frame on Surface");}
            }));status("cast="+casting);
        }catch(Throwable x){error("出画",x);}
    }
    public void surfaceCreated(SurfaceHolder h){ready=true;cast();}
    public void surfaceChanged(SurfaceHolder h,int f,int w,int z){ready=true;cast();}
    public void surfaceDestroyed(SurfaceHolder h){ready=false;if(casting&&sdk!=null)sdk.pauseCast();casting=false;}
    final Runnable tick=new Runnable(){long last,previous;
        @Override public void run(){
            if(closed||!powered)return;
            long t=SystemClock.elapsedRealtime();
            maybeRelay();
            if(init&&!session&&t-Math.max(progressAt,lastBroadcast)>30000)advertise(true);
            if(t-last>=1000){
                cast();
                long count=wire.videos.get();
                String s="  "+wire.videoInfo+"     视频 "+count+" (+"+(count-previous)+")   ·   "+wire.audioInfo+"   "+wire.audios+" 包     USB "+wire.peers()+"   发送 "+wire.sent+"   丢弃 "+wire.dropped+"   触控 "+wire.touches+"  ";
                stats.setText(s);info.setText(phase+"    "+peer);port.setText(transport+"    ·    1280 × 720");
                if(count!=previous)status("stats "+s.trim()+" keys="+wire.keys);
                previous=count;last=t;
            }
            ui.postDelayed(this,(hasRelay&&session)?500:120);
        }};
    @Override public void status(String s){Log.i(TAG,s);}
    void error(String stage,Throwable x){phase=stage+" "+x.getClass().getSimpleName();Log.e(TAG,phase,x);}
    private boolean refreshing,pendingRefresh;
    private long lastRefresh;
    // Joining in the middle of a long GOP is common. If no new IDR arrives,
    // rebind the SDK preview once without restarting Wi-Fi or re-pairing.
    @Override public void refreshVideo(){
        ui.post(()->{
            if(closed||!session||!casting||!ready||pendingRefresh||refreshing)return;
            pendingRefresh=true;
            long key=wire.keys.get();
            long delay=Math.max(450,3200-(SystemClock.elapsedRealtime()-lastRefresh));
            ui.postDelayed(()->{
                pendingRefresh=false;
                if(closed||!ready||!casting||!session||key!=wire.keys.get())return;
                lastRefresh=SystemClock.elapsedRealtime();
                try{
                    if(!sdk.pauseCast()){status("refresh deferred");return;}
                    status("refresh preview for USB receiver");
                    casting=false;refreshing=true;
                    ui.postDelayed(()->{refreshing=false;cast();},350);
                }catch(Throwable e){refreshing=false;error("恢复画面",e);}
            },delay);
        });
    }
    @Override public void touch(int action,int x,int y){
        ui.post(()->{if(closed||!session)return;
            int px=(int)Math.min(W-1,Math.max(0,x)*((long)W)/1000000);
            int py=(int)Math.min(H-1,Math.max(0,y)*((long)H)/1000000);
            try{
                boolean ok=sdk.sendTouchEvent(action,1,new int[]{0},new int[]{px},new int[]{py});
                if(action!=2)status("UIBC action="+action+" "+px+","+py+" accepted="+ok);
            }catch(Throwable err){error("反控",err);}
        });
    }
    @Override protected void onDestroy(){
        closed=true;ui.removeCallbacksAndMessages(null);
        if(power!=null)power.stop();
        if(usb!=null)usb.close();debug.close();wire.close();
        MediaRelay.release(wire);
        if(sdk!=null)try{sdk.unregisterCarConnectListener(connect);sdk.unregisterPhoneDataListener(phoneData);
            sdk.pauseCast();sdk.stopAdvertise();sdk.disconnect();sdk.deInit();}catch(Throwable e){Log.w(TAG,"close",e);}
        super.onDestroy();
        if(current==this)current=null;
        if(handoff){
            new Handler(Looper.getMainLooper()).postDelayed(()->{
                if(current==null && getPackageName().equals(android.app.Application.getProcessName())){
                    status("POWER releasing own receiver process");
                    android.os.Process.killProcess(android.os.Process.myPid());
                }
            },250);
        }
    }
}
