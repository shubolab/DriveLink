package io.shubolab.bridge;

import android.app.*;
import android.content.Intent;
import android.os.IBinder;

/** Keep the armed activity's process resident while its display sleeps. No wake lock. */
public final class BridgeStandby extends Service {
    @Override public IBinder onBind(Intent i){return null;}
    @Override public void onCreate(){
        super.onCreate();
        String id="bridge_power";
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel(id,"车载电源",NotificationManager.IMPORTANCE_LOW));
        PendingIntent go=PendingIntent.getActivity(this,1,new Intent(this,BridgeActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        startForeground(820,new Notification.Builder(this,id)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("DriveLink 车载模式")
            .setContentText("接电运行，断电待机。长按黑屏一秒查看。")
            .setContentIntent(go).setOngoing(true).setShowWhen(false).build());
    }
    @Override public int onStartCommand(Intent i,int flags,int id){return START_NOT_STICKY;}
}
