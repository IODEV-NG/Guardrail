package test.guardrail.m02;

import android.content.Intent;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;
import android.util.Log;

/** Disposable second VPN used only to attempt a system revocation event. */
public class RevokeVpnService extends VpnService {
    private static final String TAG = "GuardrailM02";

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            Builder builder = new Builder()
                    .setSession("Guardrail M0.2 revoke trigger")
                    .addAddress("10.222.33.1", 32)
                    .addRoute("10.222.33.1", 32);
            ParcelFileDescriptor descriptor = builder.establish();
            Log.i(TAG, "REVOKE_TRIGGER_ESTABLISH=" + (descriptor != null));
            if (descriptor != null) {
                new Thread(() -> {
                    try {
                        Thread.sleep(1500);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    try {
                        descriptor.close();
                    } catch (Throwable ignored) {
                        // best effort
                    }
                    stopSelf();
                }, "m02-revoke-trigger").start();
            } else {
                stopSelf();
            }
        } catch (Throwable failure) {
            Log.e(TAG, "REVOKE_TRIGGER_FAILED", failure);
            stopSelf();
        }
        return START_NOT_STICKY;
    }
}
