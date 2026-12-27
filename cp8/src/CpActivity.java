package io.shubolab.bridge;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;

/** Local controller. A projection grant is used once, never saved. */
public final class CpActivity extends Activity {
    private static final int PERMISSION = 41, SHARE = 42;
    private static final int BG=0xff09131d, PANEL=0xff132433, TEXT=0xfff1f6fc,
            SUB=0xffafc2d0, ACCENT=0xff69e4cb, SECOND=0xff243c4f;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView status, detail;
    private Switch audio;
    private Button start, stop, access, open;
    private boolean resumed, pending, launch, requestedAudio;
    private long startingUntil;
    private String message = "";

    private final Runnable update = new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            refresh();
            ui.postDelayed(this, 600);
        }
    };
    private final Runnable foreground = () -> {
        if (!resumed || !launch || isFinishing() || isDestroyed()) return;
        launch = false;
        if (!DiTouch.connected() || !openTarget()) {
            stopBridge();
            fail("无法打开 DiPlay，已停止转发");
        }
    };

    private int dp(int v) { return Math.round(getResources().getDisplayMetrics().density*v); }
    private GradientDrawable fill(int color, int r) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(r)); return d;
    }
    private LinearLayout box(boolean row) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(row ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        return l;
    }
    private TextView line(LinearLayout p, String s, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(size); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setIncludeFontPadding(false);
        t.setPadding(0,dp(3),0,dp(3)); t.setLineSpacing(dp(2),1);
        p.addView(t, new LinearLayout.LayoutParams(-1,-2)); return t;
    }
    private Button button(LinearLayout p, String s, int bg, int fg, float weight, int gap) {
        Button b = new Button(this);
        b.setText(s); b.setTextSize(15); b.setAllCaps(false); b.setTextColor(fg);
        b.setTypeface(Typeface.DEFAULT_BOLD); b.setBackground(fill(bg,13));
        b.setPadding(dp(4),0,dp(4),0);
        b.setForeground(getDrawable(android.R.drawable.list_selector_background));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,dp(48),weight);
        lp.leftMargin=dp(gap); p.addView(b,lp);
        return b;
    }
    private LinearLayout row(LinearLayout section) {
        LinearLayout r = box(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin = dp(12); section.addView(r,lp); return r;
    }
    private void layout(boolean withAudio) {
        boolean wide = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true); scroll.setBackgroundColor(BG);
        LinearLayout content = box(wide);
        content.setGravity(Gravity.CENTER_VERTICAL);
        int inset = dp(wide?20:18);
        content.setPadding(inset,dp(12),inset,dp(12));
        scroll.addView(content, new ScrollView.LayoutParams(-1,-2));
        LinearLayout first=box(false), second=box(false);
        second.setPadding(dp(18),dp(15),dp(18),dp(17)); second.setBackground(fill(PANEL,20));
        content.addView(first,new LinearLayout.LayoutParams(wide?0:-1,-2,wide?1:0));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(wide?0:-1,-2,wide?1.08f:0);
        if (wide) lp.leftMargin=dp(22); else lp.topMargin=dp(20);
        content.addView(second,lp);
        line(first,"DriveLink CP",27,TEXT,true);
        line(first,"iPhone   →   小米 8 SE   →   USB 车机",14,SUB,false);
        status = line(first,"",17,ACCENT,true);
        status.setPadding(0,dp(15),0,dp(3));
        detail = line(first,"",14,SUB,false);
        LinearLayout actions=row(first);
        access=button(actions,"无障碍设置",SECOND,TEXT,1,0);
        open=button(actions,"打开 DiPlay",SECOND,TEXT,1,9);
        line(second,"无线 CarPlay",20,TEXT,true);
        line(second,"先退出 CarWith 桥接。8 SE 请保持横屏、亮屏，让 DiPlay 留在前台。",14,SUB,false);
        audio=new Switch(this);
        audio.setText("转发媒体声音"); audio.setTextColor(TEXT); audio.setTextSize(15);
        audio.setChecked(withAudio); audio.setSwitchPadding(dp(8));
        audio.setThumbTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked},{}},
                new int[]{ACCENT,SUB}));
        second.addView(audio,new LinearLayout.LayoutParams(-1,dp(46)));
        line(second,"系统会授权录制整个屏幕，切换应用或弹出通知时可能显示敏感信息。",13,0xfff7d49a,false);
        LinearLayout primary=row(second);
        start=button(primary,"开始转发",ACCENT,BG,1.7f,0);
        stop=button(primary,"停止",SECOND,0xffffc5ba,1,9);
        access.setOnClickListener(v -> {
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
            catch (RuntimeException e) { fail("请从系统设置打开无障碍服务"); }
        });
        open.setOnClickListener(v -> { if (!openTarget()) fail("请先安装原版 DiPlay"); });
        start.setOnClickListener(v -> begin());
        stop.setOnClickListener(v -> stopBridge());
        setContentView(scroll);
        refresh();
    }
    private boolean openTarget() {
        try { return DiTarget.uid(this)>=0 && DiTarget.open(this); }
        catch (RuntimeException e) { return false; }
    }
    private static void enable(View v, boolean yes) {
        v.setEnabled(yes);v.setAlpha(yes?1f:0.42f);
    }
    private void refresh() {
        boolean active=CpService.running, waiting=SystemClock.uptimeMillis()<startingUntil;
        boolean busy=active||pending||waiting;
        boolean ready=DiTouch.connected();
        status.setText(active?"●  转发服务运行中":pending?"等待系统授权":waiting?"正在启动":
                ready?"●  反控服务已连接":"请先开启无障碍服务");
        String info=CpService.info;
        detail.setText(active ? (info==null||info.isEmpty()?"等待 DiPlay 画面":info) :
                !message.isEmpty()?message:!ready?"在系统设置中启用「DriveLink CP · DiPlay 车机反控」。":
                "连接车机数据口，确认 USB 配件授权。");
        enable(start,!busy);enable(stop,active||waiting);
        enable(audio,!busy);enable(open,!pending);enable(access,!busy);
    }
    private void fail(String msg) {
        pending=false; message=msg;
        Toast.makeText(this,msg,Toast.LENGTH_SHORT).show();
        refresh();
    }
    private boolean ready() {
        if (DiTarget.uid(this)<0) {fail("未检测到原版 DiPlay");return false;}
        if (!DiTouch.connected()) {fail("请先在无障碍设置中启用 DriveLink CP");return false;}
        return true;
    }
    private boolean granted(String name) {
        return checkSelfPermission(name)==PackageManager.PERMISSION_GRANTED;
    }
    private void begin() {
        if (pending || CpService.running || !ready()) return;
        pending=true;message="";requestedAudio=audio.isChecked();refresh();
        ArrayList<String> ask=new ArrayList<>();
        if (!granted(Manifest.permission.POST_NOTIFICATIONS)) ask.add(Manifest.permission.POST_NOTIFICATIONS);
        if (requestedAudio && !granted(Manifest.permission.RECORD_AUDIO)) ask.add(Manifest.permission.RECORD_AUDIO);
        if (ask.isEmpty()) share();
        else requestPermissions(ask.toArray(new String[0]),PERMISSION);
    }
    private void share() {
        if (!pending || !ready()) return;
        if (requestedAudio && !granted(Manifest.permission.RECORD_AUDIO)) {
            audio.setChecked(false);
            fail("未允许声音采集。可关闭声音后重新开始");
            return;
        }
        try {
            startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(),SHARE);
        } catch (RuntimeException e) { fail("系统无法发起录屏授权"); }
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results) {
        super.onRequestPermissionsResult(request,permissions,results);
        if (request==PERMISSION && pending) {
            if (results.length==0) fail("已取消授权"); else share();
        }
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request!=SHARE || !pending) return;
        pending=false;
        if (result!=RESULT_OK || data==null) {fail("已取消录屏");return;}
        if (!ready() || CpService.running) return;
        if (requestedAudio && !granted(Manifest.permission.RECORD_AUDIO)) {
            fail("声音授权已失效，请重新开始");return;
        }
        try {
            startForegroundService(new Intent(this,CpService.class)
                    .putExtra("grant",data).putExtra("audio",requestedAudio));
            startingUntil=SystemClock.uptimeMillis()+1800;
            launch=true;
            if (resumed) ui.postDelayed(foreground,300);
        } catch (RuntimeException e) {fail("系统未允许启动转发服务");}
        refresh();
    }
    private void stopBridge() {
        ui.removeCallbacks(foreground);launch=false;pending=false;startingUntil=0;
        stopService(new Intent(this,CpService.class));
        message="已请求停止转发";refresh();
    }
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        layout(false);
    }
    @Override public void onConfigurationChanged(Configuration cfg) {
        super.onConfigurationChanged(cfg);layout(audio.isChecked());
    }
    @Override protected void onResume() {
        super.onResume();resumed=true;ui.removeCallbacks(update);ui.post(update);
        if (launch) {ui.removeCallbacks(foreground);ui.postDelayed(foreground,300);}
    }
    @Override protected void onPause() {
        resumed=false;ui.removeCallbacks(update);ui.removeCallbacks(foreground);super.onPause();
    }
    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);super.onDestroy();
    }
}
