package test.guardrail.m0;

import android.content.Intent;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.net.DatagramSocket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class TestVpnService extends VpnService {
    private static final String TAG = "GuardrailM0";
    private static volatile CountDownLatch latch = new CountDownLatch(1);
    static volatile String result = "NOT_RUN";

    static void reset() {
        result = "NOT_RUN";
        latch = new CountDownLatch(1);
    }

    static boolean await(long timeout, TimeUnit unit) throws InterruptedException {
        return latch.await(timeout, unit);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        new Thread(() -> {
            ParcelFileDescriptor tun = null;
            DatagramSocket socket = null;
            try {
                Builder builder = new Builder()
                        .setSession("Guardrail M0 split DNS")
                        .setMtu(1500)
                        .addAddress("10.111.222.1", 32)
                        .addRoute("10.111.222.1", 32)
                        .addDnsServer("10.111.222.1")
                        .addAddress("fd00:1234:5678::1", 128)
                        .addRoute("fd00:1234:5678::1", 128)
                        .addDnsServer("fd00:1234:5678::1");
                tun = builder.establish();
                if (tun == null) {
                    result = "ESTABLISH_NULL";
                } else {
                    socket = new DatagramSocket();
                    boolean protectedSocket = protect(socket);
                    result = "ESTABLISHED fd=" + tun.getFd()
                            + " protect=" + protectedSocket
                            + " ipv4=true ipv6=true";
                }
            } catch (Throwable failure) {
                result = "ERROR " + failure.getClass().getName() + ": " + failure.getMessage();
                Log.e(TAG, "VPN_ERROR", failure);
            } finally {
                if (socket != null) {
                    socket.close();
                }
                if (tun != null) {
                    try {
                        tun.close();
                    } catch (Throwable ignored) {
                        // The spike reports only whether establishment worked.
                    }
                }
                Log.i(TAG, "VPN_RESULT=" + result);
                latch.countDown();
                stopSelf();
            }
        }, "m0-vpn-test").start();
        return START_NOT_STICKY;
    }

    @Override
    public void onRevoke() {
        Log.i(TAG, "VPN_REVOKED");
        super.onRevoke();
    }
}
