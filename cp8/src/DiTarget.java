package io.shubolab.bridge;

import android.content.*;
import android.content.pm.*;
import android.os.Build;

final class DiTarget {
    private static final String NAME="com.shihab.diplay";
    private static final String HOST="com.shilapi.xcertplay.CarPlayHostActivity";
    // Public Android package signing certificate for the tested unmodified 0.2.22 build.
    private static final String CERT="87b38b12788dcb202a961215f2572e30ec2dc9d8ef4bc070d05f77e49291a363";
    static int uid(Context c){
        try{
            PackageManager pm=c.getPackageManager();
            PackageInfo info=pm.getPackageInfo(NAME,0);
            if(info.applicationInfo==null||!info.applicationInfo.enabled||info.sharedUserId!=null)return -1;
            byte[] cert=new byte[32];
            for(int i=0;i<cert.length;i++)cert[i]=(byte)Integer.parseInt(CERT.substring(2*i,2*i+2),16);
            if(!pm.hasSigningCertificate(NAME,cert,PackageManager.CERT_INPUT_SHA256))return -1;
            return info.applicationInfo.uid;
        }catch(Exception e){return -1;}
    }
    static boolean open(Context c){
        if(uid(c)<0)return false;
        try{
            c.startActivity(new Intent(Intent.ACTION_MAIN).setClassName(NAME,HOST)
                  .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP));
            return true;
        }catch(RuntimeException ex){return false;}
    }
}
