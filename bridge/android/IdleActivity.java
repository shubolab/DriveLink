package io.shubolab.bridge;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.widget.*;

/** Runs only in :standby. Never loads the ICCOA runtime or takes a standby CPU lock. */
public final class IdleActivity extends Activity {
    private static final String TAG="DriveBridge";
    private final Handler main=new Handler(Looper.getMainLooper());
    private long earliest;
    private boolean launching;
    private final Runnable start=()->{
        if(launching||isFinishing()||isDestroyed()||!powered())return;
        launching=true;
        Log.i(TAG,"POWER starting receiver");
        startActivity(new Intent(this,BridgeActivity.class).addFlags(
                Intent.FLAG_ACTIVITY_NO_ANIMATION|Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP));
        finish();
        overridePendingTransition(0,0);
    };
    private boolean powered(){
        Intent i=registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return i!=null&&i.getIntExtra(BatteryManager.EXTRA_PLUGGED,0)!=0;
    }
    private void reconcile(){
        if(launching||isFinishing())return;
        main.removeCallbacks(start);
        if(!powered())return;
        PowerManager pm=getSystemService(PowerManager.class);
        KeyguardManager km=getSystemService(KeyguardManager.class);
        Log.i(TAG,"POWER supply returned interactive="+pm.isInteractive());
        setTurnScreenOn(true);
        setShowWhenLocked(!km.isDeviceSecure());
        if(!pm.isInteractive()){
            try {
                PowerManager.WakeLock wake=pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK|
                    PowerManager.ACQUIRE_CAUSES_WAKEUP,"DriveLink:restore");
                wake.acquire(3500);
            }catch(RuntimeException e){Log.w(TAG,"wake "+e.getClass().getSimpleName());}
        }
        main.postDelayed(start,Math.max(180,earliest-SystemClock.elapsedRealtime()));
    }
    private final BroadcastReceiver receiver=new BroadcastReceiver(){
        public void onReceive(Context ctx,Intent i){
            if(Intent.ACTION_SCREEN_OFF.equals(i.getAction())){
                Log.i(TAG,"POWER standby SCREEN_OFF");
                return;
            }
            reconcile();
        }
    };
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        earliest=SystemClock.elapsedRealtime()+900;
        getWindow().getDecorView().setSystemUiVisibility(5894);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        View black=new View(this);
        black.setBackgroundColor(Color.BLACK);
        black.setOnLongClickListener(v->{
            Toast.makeText(this,"等待接通电源，返回可退出车载模式",Toast.LENGTH_SHORT).show();
            return true;
        });
        setContentView(black);
        IntentFilter f=new IntentFilter(Intent.ACTION_POWER_CONNECTED);
        f.addAction(Intent.ACTION_BATTERY_CHANGED);
        f.addAction(Intent.ACTION_POWER_DISCONNECTED);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        if(Build.VERSION.SDK_INT>=33)registerReceiver(receiver,f,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(receiver,f);
        Log.i(TAG,"POWER standby monitor ready pid="+android.os.Process.myPid());
    }
    @Override protected void onResume(){super.onResume();reconcile();}
    @Override public void onBackPressed(){stopService(new Intent(this,BridgeStandby.class));finish();}
    @Override protected void onDestroy(){
        main.removeCallbacksAndMessages(null);
        unregisterReceiver(receiver);
        super.onDestroy();
    }
}
