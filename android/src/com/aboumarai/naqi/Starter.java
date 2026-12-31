package com.aboumarai.naqi;

import android.os.Binder;
import android.os.Parcel;
import android.os.RemoteException;

/** Runs inside Shizuku with the adb shell's rights; it starts the filter process and passes on what it reports. */
public class Starter extends Binder {
    static final int START = 1, STATUS = 2, DESTROY = 16777115;          // the second number is Shizuku's

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == DESTROY) System.exit(0);
        if (code == STATUS) {
            reply.writeString(status());
            return true;
        }
        if (code != START) return super.onTransact(code, data, reply, flags);
        String apk = data.readString(), libs = data.readString(), model = data.readString();
        String log = "/data/local/tmp/naqi-app.log";
        try {
            run("pkill -f '/ Helper [0-9]'");                 // its own shell: the pattern must not match the next one
            STATUS_FILE.delete();                             // what the stopped one said is over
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

    private static final java.io.File STATUS_FILE = new java.io.File("/data/local/tmp/naqi-status");

    /** The filter's last line (see Helper.tell), its age in ms in place of its time; empty when there is none. */
    private static String status() {
        try {
            String line = new String(java.nio.file.Files.readAllBytes(STATUS_FILE.toPath())).trim();
            int space = line.indexOf(' ');
            return android.os.SystemClock.elapsedRealtime() - Long.parseLong(line.substring(0, space)) + line.substring(space);
        } catch (Exception e) {
            return "";
        }
    }

    private static int run(String cmd) throws Exception {
        return new ProcessBuilder("sh", "-c", cmd).start().waitFor();
    }
}
