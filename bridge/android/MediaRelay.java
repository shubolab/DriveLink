package io.shubolab.bridge;

import com.ucar.vehiclesdk.UCarCommon;
import com.ucarsink.sink.natives.SinkNative;
import java.lang.reflect.Field;
import java.util.Locale;

/** Local compatibility adapter for the SDK shipped with MiAuto 0.1.4.
 * Observe only our own process's media. There is no public listener getter.
 * Preserve the SDK receiver on every callback, including all control events.
 */
final class MediaRelay implements SinkNative.WfdListener {
    private final SinkNative.WfdListener original;
    private final BridgeWire wire;
    private volatile String mime="";
    private volatile int hz,channels;
    private static Field current;
    static synchronized boolean attach(BridgeWire wire) throws ReflectiveOperationException {
        if(current==null){
            Field f=SinkNative.class.getDeclaredField("mWfdListener");
            f.setAccessible(true); current=f;
        }
        SinkNative.WfdListener l=(SinkNative.WfdListener)current.get(null);
        if(l==null)return false;
        if(l instanceof MediaRelay && ((MediaRelay)l).wire==wire)return true;
        if(l instanceof MediaRelay)l=((MediaRelay)l).original;
        if(!l.getClass().getName().startsWith("com.ucar.vehiclesdk.cast.CastManager$"))return false;
        MediaRelay r=new MediaRelay(l,wire);
        SinkNative.registerWfdListener(r);
        wire.events.status("Media listener attached; SDK preview retained");
        return current.get(null)==r;
    }
    static synchronized void release(BridgeWire wire) {
        try{
            Object obs=current==null?null:current.get(null);
            if(obs instanceof MediaRelay&&((MediaRelay)obs).wire==wire)SinkNative.registerWfdListener(((MediaRelay)obs).original);
        }catch(ReflectiveOperationException ignored){}
    }
    MediaRelay(SinkNative.WfdListener orig,BridgeWire w){original=orig;wire=w;}
    public void onWfdSinkStarted(String s){original.onWfdSinkStarted(s);}
    public void onWfdSinkStopped(String s){original.onWfdSinkStopped(s);wire.reset();}
    public void onUibcEncryptionConfigured(String s,boolean enabled){original.onUibcEncryptionConfigured(s,enabled);}
    public void onCastVideoInitialized(String s,String f,int w,int h){
        original.onCastVideoInitialized(s,f,w,h);
        wire.format(w,h);wire.events.status("video format "+f+" "+w+"x"+h);
    }
    public void onCastAudioInitialized(String s,String f,int r,int c){
        original.onCastAudioInitialized(s,f,r,c);
        hz=r;channels=c;mime=f==null?"":f.toLowerCase(Locale.ROOT);
        wire.events.status("audio format "+mime+" "+r+" Hz channels="+c);
    }
    public void onVideoDataReceived(String s,UCarCommon.VideoType kind,int n,byte[] d,long pts){
        original.onVideoDataReceived(s,kind,n,d,pts);
        if(kind!=UCarCommon.VideoType.STREAM_CAST_VIDEO)return;
        try{wire.video(d,n,pts);}catch(RuntimeException e){wire.events.status("video framing: "+e.getClass().getSimpleName());}
    }
    public void onAudioDataReceived(String s,UCarCommon.AudioType kind,int n,byte[] d){
        original.onAudioDataReceived(s,kind,n,d);
        if(kind!=UCarCommon.AudioType.STREAM_CAST_MUSIC&&kind!=UCarCommon.AudioType.STREAM_TTS)return;
        try{wire.audio(kind.getValue(),kind==UCarCommon.AudioType.STREAM_CAST_MUSIC?mime:"",hz,channels,d,n);}
        catch(RuntimeException e){wire.events.status("audio framing: "+e.getClass().getSimpleName());}
    }
}
