package com.aboumarai.naqi;

import android.os.Binder;
import android.os.Parcel;
import android.os.RemoteException;

/** Runs inside Shizuku with the adb shell's rights; its one job is to start the filter process. */
public class Starter extends Binder {
    static final int START = 1, DESTROY = 16777115;          // the second number is Shizuku's

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == DESTROY) System.exit(0);
        if (code != START) return super.onTransact(code, data, reply, flags);
        String apk = data.readString(), libs = data.readString(), model = data.readString();
        String log = "/data/local/tmp/naqi-app.log";
        try {
            run("pkill -f '/ Helper [0-9]'");                 // its own shell: the pattern must not match the next one
            String pick = libs.endsWith("64") ? "p=app_process64; "
                    : "p=app_process; [ -x /system/bin/app_process32 ] && p=app_process32; ";
            // the loop brings the filter back if it dies, and ends when the app is updated or removed
            String keep = pick + ": > " + log + "; while [ -f '" + apk + "' ]; do CLASSPATH='" + apk
                    + "' $p -Djava.library.path='" + libs + "' / Helper 0 '" + model + "' >> " + log + " 2>&1; sleep 2; done";
            new ProcessBuilder("sh", "-c", "nohup sh -c \"$0\" > /dev/null 2>&1 &", keep).start().waitFor();
            Thread.sleep(4000);
            boolean up = run("ps -A -o ARGS | grep '[/] Helper '") == 0;
            reply.writeString(up ? "" : "ما قدر الفلتر يشتغل على هذا الجهاز");
        } catch (Exception e) {
            reply.writeString(e.toString());
        }
        return true;
    }

    private static int run(String cmd) throws Exception {
        return new ProcessBuilder("sh", "-c", cmd).start().waitFor();
    }
}
