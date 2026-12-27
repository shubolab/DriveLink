package io.shubolab.bridge;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.widget.*;

/** Keep the existing top activity as the USB sink. Does not try to unlock the phone. */
final class PowerGuard {
    private static final String TAG="DriveBridge";
    private static final int DEBOUNCE=2500;
    private final BridgeActivity owner;
    private final Window window;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final View shade;
    private final Button hide;
    private final PowerManager pm;
    private final KeyguardManager km;
    private boolean started,active,checking,preview;
    private long firstDown;
    private final Runnable cover=()->mask(true);
    private final Runnable settle=()->{
        checking=false;
        if(started) switchTo(isPlugged());
    };
    private final BroadcastReceiver power=new BroadcastReceiver(){
        public void onReceive(Context context,Intent event){
            if(!started)return;
            String a=event.getAction();
            if(Intent.ACTION_SCREEN_OFF.equals(a)||Intent.ACTION_SCREEN_ON.equals(a)){
                Log.i(TAG,"POWER "+a.substring(a.lastIndexOf('.')+1)+" active="+active);
                if(Intent.ACTION_SCREEN_OFF.equals(a))mask(true);
            }else check();
        }
    };

    PowerGuard(BridgeActivity a,FrameLayout root){
        owner=a;
        window=a.getWindow();
        pm=a.getSystemService(PowerManager.class);
        km=a.getSystemService(KeyguardManager.class);
        hide=new Button(a);
        hide.setText("恢复黑屏");
        hide.setOnClickListener(v->mask(true));
        root.addView(hide,new FrameLayout.LayoutParams(-2,-2,Gravity.RIGHT|Gravity.TOP));
        shade=new View(a);
        shade.setBackgroundColor(Color.BLACK);
        shade.setClickable(true);
        shade.setContentDescription("车载黑屏，长按一秒查看接收状态");
        shade.setOnTouchListener((v,e)->{
            int action=e.getActionMasked();
            if(action==MotionEvent.ACTION_DOWN)firstDown=e.getEventTime();
            if(action==MotionEvent.ACTION_CANCEL||e.getPointerCount()!=1)firstDown=-1;
            if(action==MotionEvent.ACTION_UP&&firstDown>=0&&e.getEventTime()-firstDown>=800
                    &&pm.isInteractive()&&!km.isKeyguardLocked()){
                firstDown=-1;
                mask(false);
            }
            return true;
        });
        root.addView(shade,new FrameLayout.LayoutParams(-1,-1));
    }
    private boolean isPlugged(){
        Intent s=owner.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return s!=null&&s.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)!=0;
    }
    void start(){
        started=true;
        IntentFilter f=new IntentFilter();
        f.addAction(Intent.ACTION_POWER_CONNECTED);
        f.addAction(Intent.ACTION_POWER_DISCONNECTED);
        f.addAction(Intent.ACTION_BATTERY_CHANGED);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        if(Build.VERSION.SDK_INT>=33)owner.registerReceiver(power,f,Context.RECEIVER_NOT_EXPORTED);
        else owner.registerReceiver(power,f);
        // Session is armed by a user launch or the approved USB accessory intent.
        try{owner.startForegroundService(new Intent(owner,BridgeStandby.class));}
        catch(RuntimeException e){Log.w(TAG,"standby "+e.getClass().getSimpleName());}
        mask(true);
        check();
    }
    void check(){
        if(!started)return;
        boolean now=isPlugged();
        if(now){
            if(checking)Log.i(TAG,"POWER short interruption ignored");
            checking=false;ui.removeCallbacks(settle);
            switchTo(true);
        }else if(active&&!checking){
            checking=true;
            Log.i(TAG,"POWER supply lost, graceMs="+DEBOUNCE);
            ui.postDelayed(settle,DEBOUNCE);
        }
    }
    private void switchTo(boolean on){
        if(on==active)return;
        active=on;
        mask(true);
        owner.setTurnScreenOn(on);
        owner.setShowWhenLocked(on&&!km.isDeviceSecure());
        if(on){
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            Log.i(TAG,"POWER ON interactive="+pm.isInteractive()+" secureLock="+km.isDeviceSecure());
            if(!pm.isInteractive()){
                // A single bounded wake-up per attach. Never hold a standby lock.
                try{
                    PowerManager.WakeLock wake=pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK|
                         PowerManager.ACQUIRE_CAUSES_WAKEUP,"DriveLink:attach");
                    wake.acquire(3000);
                }catch(RuntimeException e){Log.w(TAG,"POWER wake "+e.getClass().getSimpleName());}
            }
            owner.enableBridge();
        }else{
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            Log.i(TAG,"POWER OFF releasing session and screen");
            owner.suspendBridge();
        }
    }
    void focus(){
        if(!started)return;
        window.getDecorView().setSystemUiVisibility(5894);
        check();
        if(active&&km.isKeyguardLocked()&&!km.isDeviceSecure()){
            // Only the non-secure swipe screen. Never ask to dismiss a secure lock.
            km.requestDismissKeyguard(owner,null);
        }
    }
    private void mask(boolean black){
        ui.removeCallbacks(cover);
        preview=!black;
        shade.setVisibility(black?View.VISIBLE:View.GONE);
        hide.setVisibility(black?View.GONE:View.VISIBLE);
        WindowManager.LayoutParams p=window.getAttributes();
        p.screenBrightness=black&&active?0.01f:WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        window.setAttributes(p);
        if(preview)ui.postDelayed(cover,20000);
        Log.i(TAG,black?"DISPLAY black":"DISPLAY preview 20s");
    }
    void stop(){
        if(!started)return;
        started=false;
        ui.removeCallbacksAndMessages(null);
        owner.unregisterReceiver(power);
        if(!owner.handoff)owner.stopService(new Intent(owner,BridgeStandby.class));
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
}
