package test.guardrail.m01;

import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.DatagramSocket;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

public class TestVpnService extends VpnService {
    private static final String TAG = "GuardrailM01";
    private volatile boolean running;
    private ParcelFileDescriptor tun;
    private Thread reader;
    private DatagramSocket protectedSocket;

    static void resetState() {
        // The activity writes state through the service; a reset only clears logs.
        Log.i(TAG, "VPN_STATE_RESET");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "STOP".equals(intent.getAction())) {
            stopVpn("STOPPED_BY_ACTION");
            return START_NOT_STICKY;
        }
        if (running) {
            writeState("ALREADY_RUNNING");
            return START_STICKY;
        }
        running = true;
        reader = new Thread(this::runTunnel, "m01-tun-reader");
        reader.start();
        return START_STICKY;
    }

    private void runTunnel() {
        try {
            Builder builder = new Builder()
                    .setSession("Guardrail M0.1 split DNS")
                    .setMtu(1500)
                    .addAddress("10.111.222.1", 32)
                    .addRoute("10.111.222.1", 32)
                    .addDnsServer("10.111.222.1");
            tun = builder.establish();
            if (tun == null) {
                writeState("ESTABLISH_NULL");
                running = false;
                return;
            }
            protectedSocket = new DatagramSocket();
            boolean protectedResult = protect(protectedSocket);
            writeState("ESTABLISHED\nVPN_TUN_FD=" + tun.getFd()
                    + "\nVPN_PROTECT=" + protectedResult
                    + "\nVPN_IPV4=true\nVPN_IPV6=false\nVPN_DNS_IPV4=10.111.222.1"
                    + "\nVPN_SESSION=split-dns-ipv4-only");

            try (FileInputStream input = new FileInputStream(tun.getFileDescriptor());
                 FileOutputStream output = new FileOutputStream(tun.getFileDescriptor())) {
                byte[] buffer = new byte[32767];
                while (running) {
                    int length = input.read(buffer);
                    if (length <= 0) {
                        break;
                    }
                    if ((buffer[0] >> 4) == 4) {
                        handleIpv4(buffer, length, output);
                    } else {
                        Log.i(TAG, "VPN_NON_IPV4_PACKET_IGNORED bytes=" + length);
                    }
                }
            }
        } catch (Throwable failure) {
            writeState("ERROR " + failure.getClass().getName() + ": " + failure.getMessage());
            Log.e(TAG, "VPN_ERROR", failure);
        } finally {
            running = false;
            closeResources();
            stopSelf();
        }
    }

    private void handleIpv4(byte[] packet, int length, FileOutputStream output) throws Exception {
        int ihl = (packet[0] & 0x0f) * 4;
        if (length < ihl + 8 || (packet[9] & 0xff) != 17) {
            return;
        }
        int udp = ihl;
        int destinationPort = ((packet[udp + 2] & 0xff) << 8) | (packet[udp + 3] & 0xff);
        if (destinationPort != 53) {
            return;
        }
        int dnsOffset = udp + 8;
        int dnsLength = length - dnsOffset;
        byte[] response = buildDnsResponse(packet, dnsOffset, dnsLength);
        if (response == null) {
            return;
        }

        int udpLength = 8 + response.length;
        int totalLength = ihl + udpLength;
        byte[] out = new byte[totalLength];
        System.arraycopy(packet, 0, out, 0, ihl);

        // Swap IPv4 source and destination.
        System.arraycopy(packet, 16, out, 12, 4);
        System.arraycopy(packet, 12, out, 16, 4);
        out[2] = (byte) (totalLength >> 8);
        out[3] = (byte) totalLength;
        out[8] = 64;
        out[10] = 0;
        out[11] = 0;
        int checksum = checksum(out, 0, ihl);
        out[10] = (byte) (checksum >> 8);
        out[11] = (byte) checksum;

        int sourcePort = ((packet[udp] & 0xff) << 8) | (packet[udp + 1] & 0xff);
        out[udp] = 0;
        out[udp + 1] = 53;
        out[udp + 2] = (byte) (sourcePort >> 8);
        out[udp + 3] = (byte) sourcePort;
        out[udp + 4] = (byte) (udpLength >> 8);
        out[udp + 5] = (byte) udpLength;
        out[udp + 6] = 0;
        out[udp + 7] = 0;
        System.arraycopy(response, 0, out, udp + 8, response.length);
        output.write(out);
        output.flush();
        Log.i(TAG, "DNS_RESPONSE bytes=" + response.length + " qtype=" + qtype(packet, dnsOffset, dnsLength));
    }

    private byte[] buildDnsResponse(byte[] packet, int offset, int length) {
        if (length < 12) {
            return null;
        }
        int questionEnd = 12;
        while (questionEnd < length && packet[offset + questionEnd] != 0) {
            questionEnd += (packet[offset + questionEnd] & 0xff) + 1;
        }
        if (questionEnd + 5 > length) {
            return null;
        }
        questionEnd++;
        int type = ((packet[offset + questionEnd] & 0xff) << 8)
                | (packet[offset + questionEnd + 1] & 0xff);
        int questionLength = questionEnd + 4;

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(packet[offset]);
        out.write(packet[offset + 1]);
        out.write(0x81);
        out.write(0x80);
        out.write(0);
        out.write(1); // one question
        int answerCount = type == 1 || type == 28 ? 1 : 0;
        out.write(0);
        out.write(answerCount);
        out.write(0);
        out.write(0); // no authority records
        out.write(0);
        out.write(0); // no additional records
        out.write(packet, offset + 12, questionLength - 12);

        if (type == 1) {
            out.write(new byte[] {
                    (byte) 0xc0, 0x0c, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00,
                    0x00, 0x3c, 0x00, 0x04, (byte) 203, 0x00, 0x71, 0x07
            }, 0, 16);
        } else if (type == 28) {
            byte[] answer = new byte[28];
            answer[0] = (byte) 0xc0;
            answer[1] = 0x0c;
            answer[3] = 28;
            answer[5] = 1;
            answer[11] = 0x3c;
            answer[13] = 16;
            for (int i = 14; i < 28; i++) {
                answer[i] = 0;
            }
            answer[27] = 7;
            out.write(answer, 0, answer.length);
        }
        return out.toByteArray();
    }

    private int qtype(byte[] packet, int offset, int length) {
        int pos = 12;
        while (pos < length && packet[offset + pos] != 0) {
            pos += (packet[offset + pos] & 0xff) + 1;
        }
        pos++;
        if (pos + 1 >= length) {
            return -1;
        }
        return ((packet[offset + pos] & 0xff) << 8) | (packet[offset + pos + 1] & 0xff);
    }

    private int checksum(byte[] data, int offset, int length) {
        long sum = 0;
        for (int i = 0; i < length; i += 2) {
            int high = data[offset + i] & 0xff;
            int low = i + 1 < length ? data[offset + i + 1] & 0xff : 0;
            sum += (high << 8) | low;
        }
        while ((sum >> 16) != 0) {
            sum = (sum & 0xffff) + (sum >> 16);
        }
        return (int) (~sum & 0xffff);
    }

    @Override
    public void onRevoke() {
        writeState("REVOKED_BY_SYSTEM");
        Log.i(TAG, "VPN_REVOKED_BY_SYSTEM");
        running = false;
        closeResources();
        super.onRevoke();
    }

    private void stopVpn(String state) {
        running = false;
        writeState(state);
        closeResources();
        stopSelf();
    }

    private void closeResources() {
        if (protectedSocket != null) {
            protectedSocket.close();
            protectedSocket = null;
        }
        if (tun != null) {
            try {
                tun.close();
            } catch (Throwable ignored) {
                // best effort
            }
            tun = null;
        }
    }

    private void writeState(String state) {
        try {
            String stamp = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
                    .format(new Date());
            String text = "VPN_STATE=" + state + "\nVPN_STATE_AT=" + stamp + "\n";
            try (FileOutputStream stream = openFileOutput("m01-vpn-state.txt", MODE_PRIVATE)) {
                stream.write(text.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable failure) {
            Log.w(TAG, "STATE_WRITE_FAILED", failure);
        }
        Log.i(TAG, "VPN_STATE=" + state);
    }
}
