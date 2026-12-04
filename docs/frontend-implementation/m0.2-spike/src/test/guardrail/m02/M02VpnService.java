package test.guardrail.m02;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.DataInputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Disposable M0.2 service. It owns a DNS-only TUN, forwards UDP/TCP DNS to an
 * upstream resolver, and never installs a default route. This is not a
 * production VPN or a blocklist.
 */
public class M02VpnService extends VpnService {
    public static final String ACTION_STOP = "test.guardrail.m02.STOP";
    public static final String EXTRA_UPSTREAM = "upstream";

    private static final String TAG = "GuardrailM02";
    private static final String CHANNEL = "guardrail-m02";
    private static final int NOTIFICATION_ID = 42;
    private static final String ADDR4 = "10.111.222.1";
    private static final String ADDR6 = "fd00:1111:2222::1";
    // The DNS address must be routed to tun0 but must not be assigned to
    // tun0, otherwise Linux treats it as local and never delivers it to the
    // TUN reader.
    private static final String DNS4 = "10.111.222.2";
    private static final String DNS6 = "fd00:1111:2222::2";
    private static final SecureRandom RANDOM = new SecureRandom();

    private volatile boolean running;
    private volatile ParcelFileDescriptor tun;
    private volatile FileOutputStream tunOut;
    private volatile String upstream = "10.0.2.3";
    private volatile boolean freshTun;
    private volatile boolean resolverHealthy;
    private volatile boolean dnsHealthy;
    private volatile int nonDnsPackets;
    private volatile int fgsCount;
    private ProtectionStateMachine machine = new ProtectionStateMachine();
    private final Map<String, TcpFlow> tcpFlows = new ConcurrentHashMap<>();

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        M03Evidence.append(this, "SERVICE_START action="
                + (intent == null ? "null" : intent.getAction()));
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopVpn();
            return START_NOT_STICKY;
        }
        if (running) {
            writeState();
            return START_STICKY;
        }

        running = true;
        if (intent != null && intent.getStringExtra(EXTRA_UPSTREAM) != null) {
            upstream = intent.getStringExtra(EXTRA_UPSTREAM);
        }
        machine = new ProtectionStateMachine();

        // Prompt foreground promotion. This happens before establish() and
        // before any potentially slow network work.
        try {
            startForeground(NOTIFICATION_ID, notification());
            fgsCount = 1;
            Log.i(TAG, "FGS_STARTED notificationId=" + NOTIFICATION_ID);
        } catch (Throwable failure) {
            Log.e(TAG, "FGS_START_FAILED", failure);
            machine.onTunClosed("fgs_start_failed");
            StateStore.write(this, machine, false, false, false, false, 0, 0);
            running = false;
            stopSelf();
            return START_NOT_STICKY;
        }

        machine.evaluate(new ProtectionStateMachine.LocalChecks(false, false, false, false));
        writeState();
        new Thread(this::runTunnel, "m02-tunnel").start();
        return START_STICKY;
    }

    private Notification notification() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pending = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setContentTitle("Guardrail validation")
                .setContentText("DNS-only validation tunnel")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentIntent(pending)
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .build();
    }

    private void createChannel() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) {
            NotificationChannel channel = new NotificationChannel(CHANNEL,
                    "Guardrail validation", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Disposable M0.2 DNS validation");
            manager.createNotificationChannel(channel);
        }
    }

    private void runTunnel() {
        try {
            Builder builder = new Builder()
                    .setSession("Guardrail M0.2 DNS-only validation")
                    .setMtu(1500)
                    .addAddress(ADDR4, 32)
                    .addRoute(DNS4, 32)
                    .addDnsServer(DNS4)
                    .addAddress(ADDR6, 128)
                    .addRoute(DNS6, 128)
                    .addDnsServer(DNS6)
                    .setBlocking(true);
            ParcelFileDescriptor established = builder.establish();
            if (established == null) {
                machine.onTunClosed("establish_null");
                freshTun = false;
                writeState();
                running = false;
                stopSelf();
                return;
            }
            tun = established;
            M03Evidence.append(this, "TUN_OPENED fd=" + established.getFd());
            tunOut = new FileOutputStream(established.getFileDescriptor());
            freshTun = true;
            boolean policyVerified = PolicyVerifier.verify(this);
            machine.evaluate(new ProtectionStateMachine.LocalChecks(
                    true, false, policyVerified, false));
            writeState();
            Log.i(TAG, "VPN_ESTABLISHED fd=" + established.getFd()
                    + " defaultRoute=false upstream=" + upstream
                    + " policyVerified=" + policyVerified);

            new Thread(() -> readTunnel(established), "m02-tun-reader").start();
            new Thread(this::monitorTunInterface, "m03-tun-watchdog").start();
            Thread.sleep(400);

            boolean health = directDnsCanary();
            resolverHealthy = health;
            machine.evaluate(new ProtectionStateMachine.LocalChecks(
                    freshTun, resolverHealthy, policyVerified, dnsHealthy));
            writeState();
            Log.i(TAG, "DNS_HEALTH=" + health + " state=" + machine.state()
                    + " reason=" + machine.reason());
        } catch (Throwable failure) {
            Log.e(TAG, "VPN_ERROR", failure);
            machine.onTunClosed(failure.getClass().getSimpleName());
            writeState();
            running = false;
            closeTunnel();
            stopSelf();
        }
    }

    /**
     * Sends a real DNS query to the synthetic DNS address with a socket that is
     * deliberately not protected, so it must enter this service's TUN.
     */
    private boolean directDnsCanary() {
        for (int attempt = 0; attempt < 2; attempt++) {
            DatagramSocket socket = null;
            try {
                socket = new DatagramSocket();
                socket.setSoTimeout(4500);
                byte[] query = DnsPackets.query("example.com", DnsPackets.TYPE_A);
                socket.send(new DatagramPacket(query, query.length,
                        InetAddress.getByName(DNS4), 53));
                byte[] buffer = new byte[4096];
                DatagramPacket response = new DatagramPacket(buffer, buffer.length);
                socket.receive(response);
                if (response.getLength() >= 12) {
                    return true;
                }
            } catch (Throwable failure) {
                Log.w(TAG, "DNS_CANARY_FAILED attempt=" + attempt + " " + failure);
            } finally {
                if (socket != null) {
                    socket.close();
                }
            }
        }
        return false;
    }

    private void monitorTunInterface() {
        // The TUN read can remain blocked when the platform tears the VPN down
        // without invoking onRevoke(). Poll the interface so a DOWN/absent
        // interface cannot leave a stale PROTECTED claim behind.
        for (int i = 0; i < 30 && running; i++) {
            if (tunAvailable()) {
                break;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        int consecutiveMissing = 0;
        while (running) {
            if (tunAvailable()) {
                consecutiveMissing = 0;
            } else {
                consecutiveMissing++;
                if (consecutiveMissing >= 2) {
                    Log.i(TAG, "VPN_INTERFACE_LOST");
                    M03Evidence.append(this, "TUN_INTERFACE_DOWN");
                    running = false;
                    freshTun = false;
                    resolverHealthy = false;
                    dnsHealthy = false;
                    machine.onTunClosed("vpn_interface_down");
                    writeState();
                    closeTunnel();
                    try {
                        stopForeground(STOP_FOREGROUND_REMOVE);
                    } catch (Throwable ignored) {
                        // best effort
                    }
                    stopSelf();
                    return;
                }
            }
            try {
                Thread.sleep(1000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private boolean tunAvailable() {
        return tunInterfaceUp() || vpnTransportPresent();
    }

    private boolean tunInterfaceUp() {
        try {
            NetworkInterface networkInterface = NetworkInterface.getByName("tun0");
            return networkInterface != null && networkInterface.isUp();
        } catch (Throwable failure) {
            return false;
        }
    }

    private boolean vpnTransportPresent() {
        try {
            ConnectivityManager manager =
                    (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (manager == null) {
                return false;
            }
            for (Network network : manager.getAllNetworks()) {
                NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
                if (capabilities != null
                        && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    return true;
                }
            }
        } catch (Throwable failure) {
            return false;
        }
        return false;
    }

    private void readTunnel(ParcelFileDescriptor descriptor) {
        try (FileInputStream input = new FileInputStream(descriptor.getFileDescriptor())) {
            byte[] buffer = new byte[32767];
            while (running) {
                int length = input.read(buffer);
                if (length <= 0) {
                    break;
                }
                handlePacket(buffer, length);
            }
        } catch (Throwable failure) {
            if (running) {
                Log.w(TAG, "TUN_READ_STOPPED " + failure);
            }
        } finally {
            if (running) {
                machine.onTunClosed("reader_exit");
                writeState();
            }
        }
    }

    private void handlePacket(byte[] packet, int length) {
        int version = (packet[0] >> 4) & 0x0f;
        if (version == 4) {
            handleIpv4(packet, length);
        } else if (version == 6) {
            handleIpv6(packet, length);
        } else {
            nonDnsPackets++;
        }
    }

    private void handleIpv4(byte[] packet, int length) {
        if (length < 20) {
            nonDnsPackets++;
            return;
        }
        int ihl = (packet[0] & 0x0f) * 4;
        if (ihl < 20 || length < ihl) {
            nonDnsPackets++;
            return;
        }
        int protocol = packet[9] & 0xff;
        if (protocol == 17) {
            handleUdp(packet, length, ihl, false);
        } else if (protocol == 6) {
            handleTcp(packet, length, ihl, false);
        } else {
            nonDnsPackets++;
        }
    }

    private void handleIpv6(byte[] packet, int length) {
        if (length < 48 || (packet[6] & 0xff) != 17 && (packet[6] & 0xff) != 6) {
            nonDnsPackets++;
            return;
        }
        if ((packet[6] & 0xff) == 17) {
            handleUdp(packet, length, 40, true);
        } else {
            handleTcp(packet, length, 40, true);
        }
    }

    private void handleUdp(byte[] packet, int length, int ipOffset, boolean ipv6) {
        if (length < ipOffset + 8) {
            nonDnsPackets++;
            return;
        }
        int sourcePort = u16(packet, ipOffset);
        int destinationPort = u16(packet, ipOffset + 2);
        if (destinationPort != 53) {
            nonDnsPackets++;
            Log.i(TAG, "NON_DNS_PACKET protocol=udp destPort=" + destinationPort);
            return;
        }
        int dnsOffset = ipOffset + 8;
        int dnsLength = length - dnsOffset;
        byte[] query = new byte[dnsLength];
        System.arraycopy(packet, dnsOffset, query, 0, dnsLength);
        byte[] response = forwardUdp(query);
        if (response == null) {
            dnsHealthy = false;
            machine.onDnsFailure("udp_upstream_failure");
            writeState();
            return;
        }
        byte[] out = ipv6
                ? buildIpv6Udp(packet, sourcePort, response)
                : buildIpv4Udp(packet, sourcePort, response);
        if (out != null) {
            dnsHealthy = true;
            machine.evaluate(new ProtectionStateMachine.LocalChecks(
                    freshTun, resolverHealthy, PolicyVerifier.verify(this), true));
            writeState();
            writeTunnel(out);
            Log.i(TAG, "DNS_UDP_RESPONSE family=" + (ipv6 ? "ipv6" : "ipv4")
                    + " qname=" + DnsPackets.qname(query) + " bytes=" + response.length
                    + " state=" + machine.state());
        }
    }

    private byte[] forwardUdp(byte[] query) {
        List<String> hosts = new ArrayList<>();
        if ("192.0.2.1".equals(upstream)) {
            hosts.add("192.0.2.1");
        } else {
            hosts.add("10.0.2.3");
            hosts.add("8.8.8.8");
        }
        for (String host : hosts) {
            DatagramSocket socket = null;
            try {
                socket = new DatagramSocket();
                if (!protect(socket)) {
                    throw new IllegalStateException("protect(udp) returned false");
                }
                socket.setSoTimeout(1800);
                InetAddress address = InetAddress.getByName(host);
                socket.send(new DatagramPacket(query, query.length, address, 53));
                byte[] buffer = new byte[8192];
                DatagramPacket response = new DatagramPacket(buffer, buffer.length);
                socket.receive(response);
                byte[] result = new byte[response.getLength()];
                System.arraycopy(response.getData(), response.getOffset(), result, 0, result.length);
                return result;
            } catch (Throwable failure) {
                Log.w(TAG, "UDP_UPSTREAM_FAILED host=" + host + " " + failure);
            } finally {
                if (socket != null) {
                    socket.close();
                }
            }
        }
        return null;
    }

    private void handleTcp(byte[] packet, int length, int ipOffset, boolean ipv6) {
        if (length < ipOffset + 20) {
            nonDnsPackets++;
            return;
        }
        int sourcePort = u16(packet, ipOffset);
        int destinationPort = u16(packet, ipOffset + 2);
        if (destinationPort != 53) {
            nonDnsPackets++;
            Log.i(TAG, "NON_DNS_PACKET protocol=tcp destPort=" + destinationPort);
            return;
        }
        long sequence = u32(packet, ipOffset + 4);
        int tcpHeader = ((packet[ipOffset + 12] >> 4) & 0x0f) * 4;
        int flags = packet[ipOffset + 13] & 0xff;
        if (tcpHeader < 20 || length < ipOffset + tcpHeader) {
            return;
        }
        int payloadLength = length - ipOffset - tcpHeader;
        byte[] payload = new byte[payloadLength];
        System.arraycopy(packet, ipOffset + tcpHeader, payload, 0, payloadLength);
        String key = key(packet, ipOffset, ipv6, sourcePort);
        TcpFlow flow = tcpFlows.get(key);

        if ((flags & 0x02) != 0) { // SYN
            if (flow != null) {
                flow.close();
            }
            flow = new TcpFlow(packet, ipOffset, ipv6, sourcePort);
            if (!flow.connect()) {
                machine.onDnsFailure("tcp_upstream_connect_failed");
                writeState();
                return;
            }
            tcpFlows.put(key, flow);
            sendTcp(flow, 0x12, flow.serverSeq, sequence + 1, new byte[0]);
            flow.serverSeq = (flow.serverSeq + 1) & 0xffffffffL;
            flow.clientSeq = (sequence + 1) & 0xffffffffL;
            Log.i(TAG, "TCP_SYN_ACCEPTED family=" + (ipv6 ? "ipv6" : "ipv4"));
            return;
        }
        if (flow == null) {
            return;
        }
        if ((flags & 0x04) != 0 || (flags & 0x01) != 0) {
            tcpFlows.remove(key);
            flow.close();
            return;
        }
        if (payloadLength > 0) {
            try {
                flow.clientSeq = (flow.clientSeq + payloadLength) & 0xffffffffL;
                Log.i(TAG, "TCP_DATA len=" + payloadLength + " first=" + hex(payload));
                byte[] frame = flow.append(payload);
                if (frame == null) {
                    // Acknowledge the partial stream so the client can send
                    // the remainder; do not forward an incomplete DNS frame.
                    sendTcp(flow, 0x10, flow.serverSeq, flow.clientSeq, new byte[0]);
                    return;
                }
                byte[] response = flow.exchange(frame);
                if (response == null) {
                    machine.onDnsFailure("tcp_dns_no_response");
                    writeState();
                    return;
                }
                sendTcp(flow, 0x18, flow.serverSeq, flow.clientSeq, response);
                flow.serverSeq = (flow.serverSeq + response.length) & 0xffffffffL;
                dnsHealthy = true;
                resolverHealthy = true;
                machine.evaluate(new ProtectionStateMachine.LocalChecks(
                        freshTun, true, PolicyVerifier.verify(this), true));
                writeState();
                Log.i(TAG, "DNS_TCP_RESPONSE bytes=" + response.length
                        + " state=" + machine.state());
            } catch (Throwable failure) {
                Log.w(TAG, "TCP_EXCHANGE_FAILED " + failure);
                machine.onDnsFailure("tcp_exchange_failed");
                writeState();
            }
        }
    }

    private void sendTcp(TcpFlow flow, int flags, long sequence, long ack, byte[] payload) {
        byte[] out = flow.ipv6
                ? buildIpv6Tcp(flow, flags, sequence, ack, payload)
                : buildIpv4Tcp(flow, flags, sequence, ack, payload);
        if (out != null) {
            writeTunnel(out);
        }
    }

    private byte[] buildIpv4Udp(byte[] request, int sourcePort, byte[] dns) {
        int total = 20 + 8 + dns.length;
        if (total > 65535) {
            return null;
        }
        byte[] out = new byte[total];
        out[0] = 0x45;
        out[2] = (byte) (total >> 8);
        out[3] = (byte) total;
        out[8] = 64;
        out[9] = 17;
        System.arraycopy(request, 16, out, 12, 4); // response source = TUN address
        System.arraycopy(request, 12, out, 16, 4); // response destination = client
        putU16(out, 10, checksum(out, 0, 20));
        int udp = 20;
        putU16(out, udp, 53);
        putU16(out, udp + 2, sourcePort);
        putU16(out, udp + 4, 8 + dns.length);
        System.arraycopy(dns, 0, out, udp + 8, dns.length);
        return out;
    }

    private byte[] buildIpv6Udp(byte[] request, int sourcePort, byte[] dns) {
        int payloadLength = 8 + dns.length;
        byte[] out = new byte[40 + payloadLength];
        out[0] = 0x60;
        putU16(out, 4, payloadLength);
        out[6] = 17;
        out[7] = 64;
        System.arraycopy(request, 24, out, 8, 16);
        System.arraycopy(request, 8, out, 24, 16);
        int udp = 40;
        putU16(out, udp, 53);
        putU16(out, udp + 2, sourcePort);
        putU16(out, udp + 4, payloadLength);
        System.arraycopy(dns, 0, out, udp + 8, dns.length);
        putU16(out, udp + 6, ipv6TransportChecksum(out, udp, payloadLength, 17));
        return out;
    }

    private byte[] buildIpv4Tcp(TcpFlow flow, int flags, long sequence, long ack,
                                byte[] payload) {
        int total = 20 + 20 + payload.length;
        byte[] out = new byte[total];
        out[0] = 0x45;
        putU16(out, 2, total);
        out[8] = 64;
        out[9] = 6;
        System.arraycopy(flow.serverIp, 0, out, 12, 4);
        System.arraycopy(flow.clientIp, 0, out, 16, 4);
        putU16(out, 10, checksum(out, 0, 20));
        int tcp = 20;
        putU16(out, tcp, 53);
        putU16(out, tcp + 2, flow.clientPort);
        putU32(out, tcp + 4, sequence);
        putU32(out, tcp + 8, ack);
        out[tcp + 12] = 0x50;
        out[tcp + 13] = (byte) flags;
        putU16(out, tcp + 14, 65535);
        System.arraycopy(payload, 0, out, tcp + 20, payload.length);
        byte[] pseudo = new byte[12];
        System.arraycopy(out, 12, pseudo, 0, 8);
        pseudo[9] = 6;
        putU16(pseudo, 10, 20 + payload.length);
        putU16(out, tcp + 16, transportChecksum(out, tcp, 20 + payload.length, pseudo));
        return out;
    }

    private byte[] buildIpv6Tcp(TcpFlow flow, int flags, long sequence, long ack,
                                byte[] payload) {
        int tcpLength = 20 + payload.length;
        byte[] out = new byte[40 + tcpLength];
        out[0] = 0x60;
        putU16(out, 4, tcpLength);
        out[6] = 6;
        out[7] = 64;
        System.arraycopy(flow.serverIp, 0, out, 8, 16);
        System.arraycopy(flow.clientIp, 0, out, 24, 16);
        int tcp = 40;
        putU16(out, tcp, 53);
        putU16(out, tcp + 2, flow.clientPort);
        putU32(out, tcp + 4, sequence);
        putU32(out, tcp + 8, ack);
        out[tcp + 12] = 0x50;
        out[tcp + 13] = (byte) flags;
        putU16(out, tcp + 14, 65535);
        System.arraycopy(payload, 0, out, tcp + 20, payload.length);
        putU16(out, tcp + 16, ipv6TransportChecksum(out, tcp, tcpLength, 6));
        return out;
    }

    private int ipv6TransportChecksum(byte[] packet, int offset, int length, int protocol) {
        byte[] pseudo = new byte[40];
        System.arraycopy(packet, 8, pseudo, 0, 16);
        System.arraycopy(packet, 24, pseudo, 16, 16);
        putU32(pseudo, 32, length);
        pseudo[39] = (byte) protocol;
        return transportChecksum(packet, offset, length, pseudo);
    }

    private int transportChecksum(byte[] packet, int offset, int length, byte[] pseudo) {
        long sum = 0;
        for (int i = 0; i < pseudo.length; i += 2) {
            sum += ((pseudo[i] & 0xff) << 8) | (pseudo[i + 1] & 0xff);
        }
        for (int i = 0; i < length; i += 2) {
            int high = packet[offset + i] & 0xff;
            int low = i + 1 < length ? packet[offset + i + 1] & 0xff : 0;
            sum += (high << 8) | low;
        }
        while ((sum >> 16) != 0) {
            sum = (sum & 0xffff) + (sum >> 16);
        }
        return (int) (~sum & 0xffff);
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

    private void writeTunnel(byte[] packet) {
        FileOutputStream output = tunOut;
        if (output == null) {
            return;
        }
        synchronized (this) {
            try {
                output.write(packet);
                output.flush();
            } catch (Throwable failure) {
                if (running) {
                    Log.w(TAG, "TUN_WRITE_FAILED", failure);
                }
            }
        }
    }

    private void stopVpn() {
        M03Evidence.append(this, "SERVICE_STOP_REQUESTED");
        running = false;
        freshTun = false;
        resolverHealthy = false;
        dnsHealthy = false;
        machine.onServiceStopped();
        writeState();
        closeTunnel();
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Throwable ignored) {
            // best effort
        }
        stopSelf();
    }

    @Override
    public void onRevoke() {
        Log.i(TAG, "VPN_REVOKED");
        M03Evidence.append(this, "REVOKE_CALLBACK=true");
        running = false;
        freshTun = false;
        resolverHealthy = false;
        dnsHealthy = false;
        machine.onRevoked();
        writeState();
        closeTunnel();
        super.onRevoke();
        stopSelf();
    }

    @Override
    public void onDestroy() {
        M03Evidence.append(this, "SERVICE_DESTROY running=" + running);
        running = false;
        closeTunnel();
        super.onDestroy();
    }

    private void closeTunnel() {
        if (tun != null) {
            M03Evidence.append(this, "TUN_CLOSED");
        }
        for (TcpFlow flow : tcpFlows.values()) {
            flow.close();
        }
        tcpFlows.clear();
        if (tunOut != null) {
            try {
                tunOut.close();
            } catch (Throwable ignored) {
                // best effort
            }
            tunOut = null;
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

    private void writeState() {
        StateStore.write(this, machine, freshTun, resolverHealthy,
                PolicyVerifier.verify(this), dnsHealthy, fgsCount, nonDnsPackets);
    }

    private String key(byte[] packet, int ipOffset, boolean ipv6, int sourcePort) {
        int addressOffset = ipv6 ? 8 : 12;
        StringBuilder key = new StringBuilder();
        int addressLength = ipv6 ? 16 : 4;
        for (int i = 0; i < addressLength; i++) {
            key.append(String.format("%02x", packet[addressOffset + i] & 0xff));
        }
        key.append(':').append(sourcePort);
        return key.toString();
    }

    private static String hex(byte[] data) {
        StringBuilder text = new StringBuilder();
        int limit = Math.min(data.length, 16);
        for (int i = 0; i < limit; i++) {
            text.append(String.format("%02x", data[i] & 0xff));
        }
        return text.toString();
    }

    private static int u16(byte[] data, int offset) {
        return ((data[offset] & 0xff) << 8) | (data[offset + 1] & 0xff);
    }

    private static long u32(byte[] data, int offset) {
        return ((long) (data[offset] & 0xff) << 24)
                | ((long) (data[offset + 1] & 0xff) << 16)
                | ((long) (data[offset + 2] & 0xff) << 8)
                | (data[offset + 3] & 0xff);
    }

    private static void putU16(byte[] data, int offset, int value) {
        data[offset] = (byte) (value >> 8);
        data[offset + 1] = (byte) value;
    }

    private static void putU32(byte[] data, int offset, long value) {
        data[offset] = (byte) (value >> 24);
        data[offset + 1] = (byte) (value >> 16);
        data[offset + 2] = (byte) (value >> 8);
        data[offset + 3] = (byte) value;
    }

    private final class TcpFlow {
        final byte[] clientIp;
        final byte[] serverIp;
        final int clientPort;
        final boolean ipv6;
        Socket socket;
        InputStream input;
        OutputStream output;
        long serverSeq = RANDOM.nextInt(Integer.MAX_VALUE);
        long clientSeq;
        final java.io.ByteArrayOutputStream pending = new java.io.ByteArrayOutputStream();

        TcpFlow(byte[] packet, int ipOffset, boolean ipv6, int clientPort) {
            this.ipv6 = ipv6;
            this.clientPort = clientPort;
            this.clientIp = new byte[ipv6 ? 16 : 4];
            this.serverIp = new byte[ipv6 ? 16 : 4];
            System.arraycopy(packet, ipv6 ? 8 : 12, clientIp, 0, clientIp.length);
            System.arraycopy(packet, ipv6 ? 24 : 16, serverIp, 0, serverIp.length);
        }

        boolean connect() {
            String[] hosts = "192.0.2.1".equals(upstream)
                    ? new String[] {"192.0.2.1"}
                    : new String[] {"8.8.8.8", "10.0.2.3"};
            for (String host : hosts) {
                try {
                    Socket candidate = new Socket();
                    protect(candidate);
                    candidate.connect(new InetSocketAddress(host, 53), 2200);
                    candidate.setSoTimeout(3500);
                    socket = candidate;
                    input = socket.getInputStream();
                    output = socket.getOutputStream();
                    Log.i(TAG, "TCP_UPSTREAM_CONNECTED host=" + host);
                    return true;
                } catch (Throwable failure) {
                    Log.w(TAG, "TCP_UPSTREAM_CONNECT_FAILED host=" + host + " " + failure);
                    close();
                }
            }
            return false;
        }

        byte[] append(byte[] fragment) throws Exception {
            pending.write(fragment);
            if (pending.size() < 2) {
                return null;
            }
            byte[] buffered = pending.toByteArray();
            int length = ((buffered[0] & 0xff) << 8) | (buffered[1] & 0xff);
            if (length <= 0 || length > 65535 || buffered.length < 2 + length) {
                return null;
            }
            byte[] frame = new byte[2 + length];
            System.arraycopy(buffered, 0, frame, 0, frame.length);
            byte[] remainder = new byte[buffered.length - frame.length];
            System.arraycopy(buffered, frame.length, remainder, 0, remainder.length);
            pending.reset();
            pending.write(remainder);
            return frame;
        }

        byte[] exchange(byte[] request) throws Exception {
            Log.i(TAG, "TCP_UPSTREAM_WRITE len=" + request.length + " first=" + hex(request));
            output.write(request);
            output.flush();
            DataInputStream data = new DataInputStream(input);
            int high = data.readUnsignedByte();
            int low = data.readUnsignedByte();
            int length = (high << 8) | low;
            if (length <= 0 || length > 65535) {
                throw new IllegalStateException("bad DNS TCP length " + length);
            }
            byte[] response = new byte[length];
            data.readFully(response);
            byte[] framed = new byte[2 + length];
            framed[0] = (byte) (length >> 8);
            framed[1] = (byte) length;
            System.arraycopy(response, 0, framed, 2, length);
            Log.i(TAG, "TCP_UPSTREAM_RESPONSE len=" + framed.length);
            return framed;
        }

        void close() {
            try {
                if (socket != null) {
                    socket.close();
                }
            } catch (Throwable ignored) {
                // best effort
            }
        }
    }
}
