package io.am.ace.android;

import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;

/**
 * Cross-process bridge used by the in-app capture overlay.
 *
 * <p>The overlay runs inside the target app process (Xposed), which cannot read
 * the accessibility tree nor bind to this app's private data. It binds this
 * exported service explicitly and asks for a JSON snapshot of the focused
 * window through a Messenger. Only layout data (class/text/description/bounds)
 * is returned, never any user content.</p>
 */
public final class A11yBridgeService extends Service {

    public static final int MSG_TREE = 1;

    private final Messenger messenger = new Messenger(new Handler(Looper.getMainLooper()) {
        @Override
        public void handleMessage(Message msg) {
            if (msg.what != MSG_TREE) return;
            Message reply = Message.obtain(null, MSG_TREE);
            Bundle data = new Bundle();
            try {
                data.putString("json", A11yTree.dump(""));
            } catch (Throwable t) {
                data.putString("json", "[]");
            }
            reply.setData(data);
            try {
                if (msg.replyTo != null) msg.replyTo.send(reply);
            } catch (Throwable ignored) {
            }
        }
    });

    @Override
    public IBinder onBind(Intent intent) {
        return messenger.getBinder();
    }
}
