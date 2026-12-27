"""Offline Android-shaped fakes test gate policy and gesture state. No USB or Android required."""
import pathlib
import subprocess
import tempfile

STUBS = {
'android.app.KeyguardManager': 'public boolean locked; public boolean isDeviceLocked(){return locked;} public boolean isKeyguardLocked(){return false;}',
'android.content.Intent': '',
'android.view.accessibility.AccessibilityManager': 'public boolean exploration; public boolean isTouchExplorationEnabled(){return exploration;}',
'android.os.Build': 'public static class VERSION{public static int SDK_INT=33;}',
'android.os.PowerManager': 'public boolean on=true; public boolean isInteractive(){ return on; }',
'android.os.SystemClock': 'public static long t; public static long uptimeMillis(){return t;}',
'android.view.MotionEvent': 'public static final int ACTION_DOWN=0,ACTION_MOVE=2,ACTION_UP=1,ACTION_CANCEL=3;',
'android.view.Display': 'public static final int DEFAULT_DISPLAY=0,STATE_ON=2; public int getState(){return 2;} public int rotate=1;public int getRotation(){return rotate;}',
'android.hardware.display.DisplayManager': 'public android.view.Display d=new android.view.Display();public android.view.Display getDisplay(int id){return d;}',
'android.view.WindowManager': 'public WindowMetrics getMaximumWindowMetrics(){return new WindowMetrics();}',
'android.view.WindowMetrics': 'public android.graphics.Rect getBounds(){return new android.graphics.Rect(0,0,2244,1080);}public WindowInsets getWindowInsets(){return new WindowInsets();}',
'android.view.WindowInsets': '''
 public static class Type {public static int displayCutout(){return 1;}public static int systemBars(){return 2;}public static int systemGestures(){return 4;}}
 public android.graphics.Insets getInsetsIgnoringVisibility(int flags){return new android.graphics.Insets();}
''',
'android.graphics.Insets': 'public int bottom;',
'android.graphics.Path': 'public void moveTo(int x,int y){}public void lineTo(int x,int y){}',
'android.graphics.Rect': '''
 public int left,top,right,bottom;
 public Rect(){}
 public Rect(Rect r){this(r.left,r.top,r.right,r.bottom);}
 public Rect(int l,int t,int r,int b){left=l;top=t;right=r;bottom=b;}
 public int width(){return right-left;}public int height(){return bottom-top;}
 public boolean contains(int x,int y){return x>=left&&x<right&&y>=top&&y<bottom;}
 public boolean isEmpty(){return width()<=0||height()<=0;}
 public void inset(Insets in){left+=72;right-=72;top+=64;bottom-=64;}
 public boolean equals(Object v){Rect r=(Rect)v;return r.left==left&&r.right==right&&r.top==top&&r.bottom==bottom;}
 public static boolean intersects(Rect a,Rect b){return a.left<b.right&&a.right>b.left&&a.top<b.bottom&&a.bottom>b.top;}
''',
'android.graphics.Region': '''
 public static enum Op { DIFFERENCE, INTERSECT }
 public Rect area, cut;
 public boolean op(Rect r, Op m){if(m==Op.INTERSECT) area=r;else cut=r;return true;}
 public boolean contains(int x,int y){return complete&&area.contains(x,y)&&(cut==null||!cut.contains(x,y));}
 public boolean complete;
 public Region(){}public Region(Rect r){}
 public boolean op(Region r, Op mode){return !r.complete;}
''',
'android.view.accessibility.AccessibilityEvent': '''
 public static final int TYPE_WINDOW_STATE_CHANGED=32;
 public int getEventType(){return TYPE_WINDOW_STATE_CHANGED;}public String getPackageName(){return "android";}
''',
'android.view.accessibility.AccessibilityNodeInfo': '''
 public String pkg="com.shihab.diplay";
 public String getPackageName(){return pkg;} public int getWindowId(){return 41;}
''',
'android.view.accessibility.AccessibilityWindowInfo': '''
 public static final int TYPE_APPLICATION=1, TYPE_SYSTEM=3;
 public int kind=1,layer=1;public boolean active=true,focused=true,pip,full=true;
 public int top,bottom=64;
 public AccessibilityNodeInfo node=new AccessibilityNodeInfo();
 public int getDisplayId(){return 0;}public int getId(){return 41;}
 public int getType(){return kind;}public int getLayer(){return layer;}public int getChildCount(){return 0;}
 public boolean isActive(){return active;} public boolean isFocused(){return focused;}
 public boolean isInPictureInPictureMode(){return pip;} public AccessibilityWindowInfo getParent(){return null;}
 public AccessibilityNodeInfo getRoot(int flags){if(flags!=0)throw new AssertionError();return node;}
 public void getRegionInScreen(android.graphics.Region r){r.complete=full;}
 public void getBoundsInScreen(android.graphics.Rect r){r.right=2244;r.top=top;r.bottom=bottom;}
''',
'android.accessibilityservice.GestureDescription': '''
 public static class Builder {
  public Builder setDisplayId(int id){if(id!=0)throw new AssertionError();return this;}
  public Builder addStroke(StrokeDescription d){return this;}
  public GestureDescription build(){return new GestureDescription();}
 }
 public static class StrokeDescription {public StrokeDescription(android.graphics.Path p,long start,long ms){if(ms<1||ms>240)throw new AssertionError();}}
''',
'android.accessibilityservice.AccessibilityService': '''
 public static class GestureResultCallback{
  public void onCancelled(GestureDescription g){}public void onCompleted(GestureDescription g){}
 }
 public int sent;
 public GestureResultCallback last;
 public boolean dispatchGesture(GestureDescription d,GestureResultCallback cb,Object h){sent++;last=cb;return true;}
 public void onAccessibilityEvent(android.view.accessibility.AccessibilityEvent e){}
 public boolean onUnbind(android.content.Intent i){return true;}
 public void onDestroy(){} protected void onServiceConnected(){}public void onInterrupt(){}
 public java.util.List<android.view.accessibility.AccessibilityWindowInfo> wins=new java.util.ArrayList<>();
 public java.util.List<android.view.accessibility.AccessibilityWindowInfo> getWindows(){return wins;}
 public AccessibilityService getMagnificationController(){return this;}
 public float getScale(){return 1;}
 private final java.util.Map<Class<?>,Object> map=new java.util.HashMap<>();
 public <T> T getSystemService(Class<T> k){
  try{if(!map.containsKey(k))map.put(k,k.getDeclaredConstructor().newInstance());return k.cast(map.get(k));}
  catch(Exception x){throw new AssertionError(x);}
 }
''',
'io.shubolab.bridge.TestDiTouch': '''
 static int checked, interrupted;
 static void check(boolean ok){if(!ok)throw new AssertionError("Case "+(checked+1));checked++;}
 static void input(int a){DiTouch.touch(a,120,290,2244,1080);}
 public static void main(String[] args){
  check(!DiTouch.allowed());
  DiTouch s=new DiTouch();
  s.onServiceConnected();
  DiTouch.watch(()->interrupted++);
  check(!DiTouch.allowed());
  android.view.accessibility.AccessibilityWindowInfo w=new android.view.accessibility.AccessibilityWindowInfo();
  s.wins.add(w);
  check(DiTouch.allowed());
  w.node.pkg="launcher"; check(!DiTouch.allowed());w.node.pkg="com.shihab.diplay";
  w.active=false;check(!DiTouch.allowed());w.active=true;
  w.focused=false;check(!DiTouch.allowed());w.focused=true;
  w.full=false;check(!DiTouch.allowed());w.full=true;
  w.pip=true;check(!DiTouch.allowed());w.pip=false;
  android.app.KeyguardManager kg=s.getSystemService(android.app.KeyguardManager.class);
  kg.locked=true;check(!DiTouch.allowed());kg.locked=false;
  android.os.PowerManager pm=s.getSystemService(android.os.PowerManager.class);
  pm.on=false;check(!DiTouch.allowed());pm.on=true;
  android.view.accessibility.AccessibilityManager am=s.getSystemService(android.view.accessibility.AccessibilityManager.class);
  am.exploration=true;check(!DiTouch.allowed());am.exploration=false;
  android.view.accessibility.AccessibilityWindowInfo bar=new android.view.accessibility.AccessibilityWindowInfo();
  bar.kind=3;bar.layer=2;bar.focused=false;bar.active=false;s.wins.add(bar);
  check(DiTouch.allowed());bar.bottom=456;check(!DiTouch.allowed());
  bar.bottom=60;bar.kind=2;check(!DiTouch.allowed());s.wins.remove(bar);
  input(1);check(s.sent==0);
  input(0);input(3);input(1);check(s.sent==0);
  input(0);DiTouch.touch(2,0,0,2244,1080);input(1);check(s.sent==0);
  input(0);DiTouch.touch(1,92,150,1080,2244);check(s.sent==0);
  input(0);android.os.SystemClock.t+=3000;input(1);check(s.sent==0);
  input(0);input(1);check(s.sent==1);
  input(0);input(1);check(s.sent==1);s.last.onCompleted(null);
  input(0);DiTouch.touch(2,700,300,2244,1080);input(1);check(s.sent==2);s.last.onCancelled(null);
  input(0);s.onAccessibilityEvent(new android.view.accessibility.AccessibilityEvent());input(1);
  check(interrupted==1&&s.sent==2);android.os.SystemClock.t+=250;
  input(0);w.node.pkg="another";input(1);check(interrupted==2&&s.sent==2);
  w.node.pkg="com.shihab.diplay";android.os.SystemClock.t+=250;
  input(0);DiTouch.reset();input(1);check(s.sent==2);
  DiTouch.touch(0,154,1017,2244,1080);input(1);check(s.sent==2);
  DiTouch.touch(0,154,1017,2244,1080);DiTouch.touch(1,154,1017,2244,1080);check(s.sent==3);s.last.onCompleted(null);
  DiTouch.touch(0,154,1017,2244,1080);
  bar.kind=3;bar.top=1016;bar.bottom=1080;s.wins.add(bar);
  DiTouch.touch(1,154,1017,2244,1080);check(s.sent==3);
  DiTouch.touch(0,154,1017,2244,1080);DiTouch.touch(1,154,1017,2244,1080);check(s.sent==3);
  s.wins.remove(bar);
  DiTouch.touch(0,154,1070,2244,1080);DiTouch.touch(1,154,1070,2244,1080);check(s.sent==3);
  input(0);s.onDestroy();input(1);check(!DiTouch.connected()&&s.sent==3&&interrupted==3);
  System.out.println("DiTouch offline policy and gestures: "+checked+" checks passed");
 }
''',
}
source=pathlib.Path(__file__).resolve().parents[1]/'src/DiTouch.java'
with tempfile.TemporaryDirectory() as t:
    root=pathlib.Path(t)
    for qualified, body in STUBS.items():
        pkg,name=qualified.rsplit('.',1)
        dst=root/(qualified.replace('.','/')+'.java')
        dst.parent.mkdir(parents=True,exist_ok=True)
        dst.write_text('package '+pkg+'; public class '+name+'{'+body+'}')
    subprocess.run(['javac','--release','8','-encoding','UTF-8','-d',str(root),str(source),*map(str,root.rglob('*.java'))],check=True)
    subprocess.run(['java','-cp',str(root),'io.shubolab.bridge.TestDiTouch'],check=True)
