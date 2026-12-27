package io.shubolab.bridge;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import java.io.IOException;

/** Developer bench transport only. No LAN endpoint. ADB shell peer required. */
final class DebugLink implements AutoCloseable {
    private volatile LocalServerSocket server;
    private volatile LocalSocket active;
    private volatile boolean closed;
    void start(BridgeWire w) {
        new Thread(()->{
            try(LocalServerSocket srv=new LocalServerSocket("dlb.sirius.1")){
                server=srv;
                while(!closed){
                    try(LocalSocket client=srv.accept()){
                        if(closed)break;
                        int uid=client.getPeerCredentials().getUid();
                        if(uid!=2000&&uid!=0){w.events.status("non adb client refused");continue;}
                        active=client;
                        w.serve(client.getInputStream(),client.getOutputStream(),"ADB");
                    }catch(IOException e){if(closed)break;}
                    finally{active=null;}
                }
            }catch(IOException e){if(!closed)w.events.status("ADB "+e.getClass().getSimpleName());}
        },"DLB-local").start();
    }
    public void close(){
        closed=true;
        try{if(active!=null)active.close();}catch(IOException ignored){}
        try{if(server!=null)server.close();}catch(IOException ignored){}
    }
}
