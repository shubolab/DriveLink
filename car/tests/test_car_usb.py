"""Pure JVM simulation. No Android SDK, USB, shell, network or hardware access."""
from pathlib import Path
from tempfile import TemporaryDirectory
from subprocess import run

here = Path(__file__).resolve().parent
sources = {
'android.os.Build': 'class Build { public static class VERSION { public static int SDK_INT=28; } }',
'android.os.SystemClock': 'class SystemClock { public static long delta; public static long elapsedRealtime(){return System.currentTimeMillis()+delta;} }',
'android.content.Context': 'class Context { public static final String USB_SERVICE="usb"; public static final int RECEIVER_NOT_EXPORTED=4; }',
'android.content.IntentFilter': 'class IntentFilter { public IntentFilter(String a){} }',
'android.content.Intent': '''class Intent {String a; public Intent(String a){this.a=a;}
 public Intent setPackage(String p){return this;} public String getAction(){return a;} }''',
'android.content.BroadcastReceiver': '''abstract class BroadcastReceiver {public abstract void onReceive(Context c,Intent i);}''',
'android.app.Activity': '''class Activity extends Context {
 public UsbManager manager = new UsbManager(); public BroadcastReceiver receiver;
 public Object getSystemService(String s){return manager;} public void runOnUiThread(Runnable r){r.run();}
 public boolean isFinishing(){return false;} public boolean isDestroyed(){return false;}
 public String getPackageName(){return "demo";}
 public void registerReceiver(BroadcastReceiver r, IntentFilter f, int... flags){receiver=r;}
 public void unregisterReceiver(BroadcastReceiver r){if (receiver!=r) throw new AssertionError(); receiver=null;} }''',
'android.app.AlertDialog': '''class AlertDialog {
 public static int calls, cancelAt;
 public void dismiss(){}
 public interface Click {void click(AlertDialog d,int i);} public interface Cancel {void cancel(AlertDialog d);}
 public static class Builder {
  Click selected; Cancel cancel;
  public Builder(Activity a){}
  public Builder setTitle(String t){return this;}
  public Builder setItems(String[] s, Click x){selected=x;return this;}
  public Builder setNegativeButton(String s, Click c){return this;}
  public Builder setOnCancelListener(Cancel x){cancel=x;return this;}
  public AlertDialog show(){AlertDialog d=new AlertDialog();
    if(++calls==cancelAt) cancel.cancel(d); else selected.click(d,0);return d;} } }''',
'android.app.PendingIntent': '''class PendingIntent {
 public static final int FLAG_IMMUTABLE=1,FLAG_ONE_SHOT=2;
 public Intent intent; public Activity owner;
 public void cancel(){}
 public static PendingIntent getBroadcast(Activity a,int n,Intent i,int flags){
  if(flags!=3) throw new AssertionError(); PendingIntent p=new PendingIntent();p.owner=a;p.intent=i;return p;} }''',
'android.hardware.usb.UsbManager': '''class UsbManager {
 public UsbDevice phone=new UsbDevice(0x4ee7,"001/003"), aoa=new UsbDevice(0x2d01,"001/004");
 public boolean switched,ambiguous; public int requests,denyAt,opens,claims,releases,switches,closes;
 public String serial="fake",nextSerial="fake"; public boolean malformed,empty,firstTimeout;
 public ByteArrayOutputStream sink = new ByteArrayOutputStream();
 public HashMap<String,UsbDevice> getDeviceList(){
   HashMap<String,UsbDevice> map=new LinkedHashMap<>();
   if(empty)return map;
   UsbDevice d=switched?aoa:phone;map.put(d.name,d);
   UsbDevice other = new UsbDevice(0x1234,"001/002");map.put(other.name,other);
   if(switched&&ambiguous){UsbDevice x=new UsbDevice(0x2d00,"001/005");map.put(x.name,x);}
   return map;
 }
 public boolean hasPermission(UsbDevice d){return d.permitted;}
 public void requestPermission(UsbDevice d,PendingIntent p){
   if(d!=(switched?aoa:phone))throw new AssertionError();
   d.permitted=++requests!=denyAt;p.owner.receiver.onReceive(p.owner,p.intent);
 }
 public UsbDeviceConnection openDevice(UsbDevice d){
   if(!d.permitted)throw new AssertionError();opens++;return new UsbDeviceConnection(this);
 } }''',
'android.hardware.usb.UsbConstants': 'class UsbConstants {public static final int USB_ENDPOINT_XFER_BULK=2,USB_DIR_IN=128;}',
'android.hardware.usb.UsbDevice': '''class UsbDevice {
 public int product,vid=0x18d1; String name; boolean permitted; public boolean adbOnly,mtp;
 public String model="test";
 UsbDevice(int p,String n){product=p;name="/dev/bus/usb/"+n;}
 public String getProductName(){return model;} public String getDeviceName(){return name;}
 public int getVendorId(){return vid;} public int getProductId(){return product;}
 public int getInterfaceCount(){return adbOnly?1:2;} public UsbInterface getInterface(int i){return new UsbInterface(mtp&&i==0?-1:i);} }''',
'android.hardware.usb.UsbInterface': '''class UsbInterface {
 int index; UsbInterface(int i){index=i;} public int getInterfaceClass(){return index<0?6:255;}
 public int getInterfaceSubclass(){return index<0?1:index==0?0x42:255;}
 public int getInterfaceProtocol(){return index<=0?1:0;} public int getAlternateSetting(){return 0;}
 public int getEndpointCount(){return 2;} public UsbEndpoint getEndpoint(int i){return new UsbEndpoint(i*128);} }''',
'android.hardware.usb.UsbEndpoint': '''class UsbEndpoint {int direction;
 UsbEndpoint(int d){direction=d;} public int getDirection(){return direction;}public int getType(){return 2;} }''',
'android.hardware.usb.UsbDeviceConnection': '''class UsbDeviceConnection {
 UsbManager m; UsbDeviceConnection(UsbManager m){this.m=m;} public void close(){m.closes++;}
 public String getSerial(){return m.switched?m.nextSerial:m.serial;}
 public boolean claimInterface(UsbInterface f,boolean force){
   if(f.index!=1||force||!m.switched||!m.aoa.permitted)throw new AssertionError();m.claims++;return true;}
 public boolean releaseInterface(UsbInterface f){m.releases++;return true;}
 public int controlTransfer(int type,int cmd,int value,int index,byte[] data,int n,int t){
   if(m.switched||!m.phone.permitted)throw new AssertionError();
   if(cmd==51){data[0]=(byte)(m.malformed?3:2);return 2;}
   if(cmd==52){if(data[n-1]!=0)throw new AssertionError();return n;}
   if(cmd!=53)throw new AssertionError();m.switched=true;m.switches++;return -1;
 }
 public int bulkTransfer(UsbEndpoint e,byte[] b,int off,int n,int t){
   if(e.direction==128){if(n!=16384)throw new AssertionError();for(int i=0;i<61;i++) b[off+i]=(byte)i;return 61;}
   if(n>16384||n<16384&&n%64==0)throw new AssertionError();
   if(m.firstTimeout){m.firstTimeout=false;android.os.SystemClock.delta+=t;return -1;}
   n=Math.min(113,n);m.sink.write(b,off,n);return n;
 } }''',
'io.shubolab.carbridge.HostTest': '''class HostTest {
 public static void main(String[] args) throws Exception {
  String first="/dev/bus/usb/001/003",second="/dev/bus/usb/001/004";
  assert !CarUsbHost.newNode(first,second,Collections.singleton(second));
  assert !CarUsbHost.newNode(first,"/dev/bus/usb/002/004",Collections.emptySet());
  assert !CarUsbHost.eligible(0x1234,0x4ee7);
  assert !CarUsbHost.eligible(0x18d1,0x2d04);
  byte[] probe=new byte[24];probe[0]=68;probe[1]=76;probe[2]=66;probe[3]=49;
  probe[4]=7;assert !CarUsbHost.probe(probe,0,24);
  probe[4]=5;assert CarUsbHost.probe(probe,0,24);
  probe[4]=8;assert CarUsbHost.probe(probe,0,24);
  for (int scenario=0;scenario<18;scenario++){
   Activity a=new Activity(); UsbManager m=a.manager; AlertDialog.calls=0; AlertDialog.cancelAt=0;
   if(scenario>=11&&scenario<=15){m.phone.mtp=true;m.phone.product=0x4ee2;m.phone.model="Mi 8 SE";}
   switch(scenario){
    case 1: AlertDialog.cancelAt=1;break;
    case 2: m.denyAt=1;break;
    case 3: m.serial="";break;
    case 4: m.malformed=true;break;
    case 5: m.ambiguous=true;break;
    case 6: AlertDialog.cancelAt=2;break;
    case 7: m.denyAt=2;break;
    case 8: m.nextSerial="different";break;
    case 9: m.aoa.adbOnly=true;break;
    case 10: m.switched=true;break;
    case 11: break; // full MTP path
    case 12: m.phone.model="Mi 8";break;
    case 13: m.phone.vid=0x1234;break;
    case 14: m.phone.mtp=false;break;
    case 15: m.phone.vid=0x2717;m.phone.model="sirius";break;
    case 16: m.empty=true;break;
    case 17: m.switched=true;m.firstTimeout=true;break;
   }
   boolean[] connected={false}; CountDownLatch done=new CountDownLatch(1);
   String[] last={""};
   CarUsbHost h=new CarUsbHost(a,new CarUsbHost.Listener(){
    public void status(String s){last[0]=s;if(!s.startsWith("请允许")&&!s.startsWith("等待")&&!s.startsWith("AOA 已连接"))done.countDown();}
    public void connected(InputStream in, OutputStream out)throws Exception{
     if(m.firstTimeout){out.write(probe);assert !m.firstTimeout&&Arrays.equals(probe,m.sink.toByteArray());m.sink.reset();}
     for(int i=0;i<122;i++)assert in.read()==i%61;
     byte[] p=new byte[32832];new Random(13).nextBytes(p);out.write(p);
     assert Arrays.equals(p,m.sink.toByteArray()); connected[0]=true;
    }
   });
   h.start();assert done.await(3,TimeUnit.SECONDS):scenario;h.close();
   boolean mtp=scenario==11||scenario==15;
   if(scenario==16)assert last[0].contains("未列出");
   if(scenario>=12&&scenario<=14)assert last[0].contains("4ee2")&&last[0].contains("未识别");
   assert connected[0]==(scenario==0||scenario==10||mtp||scenario==17):scenario;
   assert m.opens==m.closes && a.receiver==null:scenario;
   assert m.claims==m.releases && m.claims==(connected[0]?1:0):scenario;
   assert m.switches==(scenario==0||scenario>=5&&scenario<=9||mtp?1:0):scenario;
   assert m.requests==(scenario==1||scenario>=12&&scenario<=14||scenario==16?0:scenario==0||scenario>=7&&scenario<=9||mtp?2:1):scenario;
  }
  System.out.println("CarUsbHost: 18 scenarios, 4 identity and 3 probe checks passed");
 } }'''
}
with TemporaryDirectory(dir=here) as directory:
    tmp = Path(directory)
    for name, source in sources.items():
        package, cls = name.rsplit('.', 1)
        (tmp/(cls+'.java')).write_text('package '+package+''';
 import android.hardware.usb.*; import android.app.*; import android.content.*;
 import java.util.*; import java.util.concurrent.*; import java.io.*;
 public '''+source, encoding='utf-8')
    run(['javac','-encoding','UTF-8','--release','8','-d',tmp,here.parent/'CarUsbHost.java',*tmp.glob('*.java')], check=True)
    run(['java','-ea','-cp',tmp,'io.shubolab.carbridge.HostTest'], check=True, timeout=10)
