package test.guardrail.m02;

import android.app.Activity;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.FileOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final String TAG = "GuardrailM02";
    private static final int CONSENT_REQUEST = 7;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private TextView output;
    private boolean pendingBadUpstream;
    private String pendingMode;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        output = new TextView(this);
        output.setTextSize(15);
        output.setPadding(24, 24, 24, 24);
        output.setText("Guardrail M0.2 validation harness\nUse --es mode <mode>.");
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(24, 24, 24, 24);
        layout.addView(output, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(layout);
        dispatch(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        dispatch(intent);
    }

    private void dispatch(Intent intent) {
        String mode = intent.getStringExtra("mode");
        if (mode != null && !mode.isEmpty()) {
            execute(mode);
        }
    }

    private void execute(String mode) {
        output.setText("Running " + mode + "...");
        executor.execute(() -> {
            String text;
            try {
                text = runMode(mode);
            } catch (Throwable failure) {
                text = "FATAL " + failure.getClass().getName() + ": " + failure.getMessage();
                Log.e(TAG, "FATAL", failure);
            }
            String finalText = text;
            Log.i(TAG, "RESULT_BEGIN mode=" + mode + "\n" + finalText + "RESULT_END");
            try (FileOutputStream stream = openFileOutput("m02-results.txt", MODE_PRIVATE)) {
                stream.write(finalText.getBytes(StandardCharsets.UTF_8));
            } catch (Throwable ignored) {
                // best effort
            }
            runOnUiThread(() -> output.setText(finalText));
        });
    }

    private String runMode(String mode) throws Exception {
        StringBuilder report = new StringBuilder();
        report.append("MODE=").append(mode).append('\n');
        report.append("SDK=").append(Build.VERSION.SDK_INT).append('\n');
        report.append("RELEASE=").append(Build.VERSION.RELEASE).append('\n');
        report.append("DEVICE=").append(Build.DEVICE).append('\n');
        report.append("MODEL=").append(Build.MODEL).append('\n');
        report.append("SECURITY_PATCH=").append(Build.VERSION.SECURITY_PATCH).append('\n');

        switch (mode) {
            case "info":
                report.append("INFO=state_tests, start, start_bad, status, stop, dns, "
                        + "traffic, revoke, evidence, evidence_reset, heartbeat, "
                        + "heartbeat_gate, upstream\n");
                break;
            case "state_tests":
                report.append(StateMachineTests.run(this));
                break;
            case "status":
                report.append(StateStore.read(this));
                break;
            case "start":
                startVpn(report, false);
                break;
            case "start_bad":
                stopVpn(report);
                startVpn(report, true);
                break;
            case "stop":
                stopVpn(report);
                break;
            case "dns":
                report.append(StateStore.read(this));
                if (!isServicePossiblyRunning()) {
                    startVpn(report, false);
                }
                report.append(probeDns());
                report.append("STATUS_AFTER_DNS\n").append(StateStore.read(this));
                break;
            case "traffic":
                report.append(probeOrdinaryTraffic());
                report.append(StateStore.read(this));
                break;
            case "revoke":
                report.append(triggerRevocation());
                break;
            case "evidence":
                report.append(M03Evidence.read(this));
                break;
            case "evidence_reset":
                M03Evidence.reset(this);
                M03Evidence.append(this, "EVIDENCE_RESET");
                report.append(M03Evidence.read(this));
                break;
            case "heartbeat":
                report.append(M03Heartbeat.run(this,
                        getIntent().getStringExtra("api"),
                        getIntent().getStringExtra("token")));
                break;
            case "heartbeat_gate":
                report.append(heartbeatGateTest());
                break;
            case "upstream":
                report.append(probeUpstream());
                break;
            case "upstream_tcp":
                report.append(probeUpstreamTcp());
                break;
            default:
                report.append("UNKNOWN_MODE\n");
        }
        return report.toString();
    }

    private void startVpn(StringBuilder report, boolean badUpstream) throws Exception {
        Intent prepare = VpnService.prepare(this);
        report.append("VPN_PREPARE=").append(prepare == null ? "READY" : "CONSENT_REQUIRED")
                .append('\n');
        if (prepare != null) {
            pendingBadUpstream = badUpstream;
            pendingMode = "start";
            report.append("VPN_CONSENT_NOT_GRANTED\n");
            runOnUiThread(() -> startActivityForResult(prepare, CONSENT_REQUEST));
            return;
        }
        Intent intent = new Intent(this, M02VpnService.class);
        if (badUpstream) {
            intent.putExtra(M02VpnService.EXTRA_UPSTREAM, "192.0.2.1");
        } else {
            intent.putExtra(M02VpnService.EXTRA_UPSTREAM, "10.0.2.3");
        }
        try {
            startForegroundService(intent);
            report.append("FGS_REQUESTED=true\n");
        } catch (Throwable failure) {
            report.append("FGS_REQUEST_ERROR=").append(failure.getClass().getName())
                    .append(':').append(failure.getMessage()).append('\n');
            return;
        }
        Thread.sleep(5500);
        report.append(StateStore.read(this));
    }

    private void stopVpn(StringBuilder report) throws Exception {
        Intent stop = new Intent(this, M02VpnService.class).setAction(M02VpnService.ACTION_STOP);
        startService(stop);
        Thread.sleep(1000);
        report.append("STOP_REQUESTED=true\n").append(StateStore.read(this));
    }

    private boolean isServicePossiblyRunning() {
        String state = StateStore.read(this);
        return state.contains("M02_STATE=UNVERIFIED")
                || state.contains("M02_STATE=DEGRADED")
                || state.contains("M02_STATE=PROTECTED");
    }

    private String probeDns() {
        StringBuilder report = new StringBuilder();
        report.append("DNS_TUN_IPV4=").append(DnsPackets.summary(
                probeUdp("10.111.222.2", DnsPackets.TYPE_A, "example.com"))).append('\n');
        report.append("DNS_TUN_IPV4_AAAA=").append(DnsPackets.summary(
                probeUdp("10.111.222.2", DnsPackets.TYPE_AAAA, "example.com"))).append('\n');
        report.append("DNS_TUN_IPV6=").append(DnsPackets.summary(
                probeUdp("fd00:1111:2222::2", DnsPackets.TYPE_A, "example.com"))).append('\n');
        report.append("DNS_TUN_IPV6_AAAA=").append(DnsPackets.summary(
                probeUdp("fd00:1111:2222::2", DnsPackets.TYPE_AAAA, "example.com"))).append('\n');
        report.append("DNS_TUN_TCP=").append(DnsPackets.summary(probeTcp())).append('\n');
        try {
            InetAddress[] addresses = InetAddress.getAllByName("example.com");
            report.append("DNS_SYSTEM_RESOLVER_COUNT=").append(addresses.length).append('\n');
            for (InetAddress address : addresses) {
                report.append("DNS_SYSTEM_RESOLVER=").append(address.getHostAddress()).append('\n');
            }
        } catch (Throwable failure) {
            report.append("DNS_SYSTEM_RESOLVER_ERROR=")
                    .append(failure.getClass().getName()).append(':')
                    .append(failure.getMessage()).append('\n');
        }
        return report.toString();
    }

    private byte[] probeUdp(String host, int type, String name) {
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket();
            socket.setSoTimeout(5000);
            byte[] query = DnsPackets.query(name, type);
            socket.send(new DatagramPacket(query, query.length,
                    InetAddress.getByName(host), 53));
            byte[] buffer = new byte[8192];
            DatagramPacket response = new DatagramPacket(buffer, buffer.length);
            socket.receive(response);
            byte[] result = new byte[response.getLength()];
            System.arraycopy(response.getData(), response.getOffset(), result, 0, result.length);
            return result;
        } catch (Throwable failure) {
            return ("ERROR=" + failure.getClass().getSimpleName() + ":"
                    + failure.getMessage()).getBytes(StandardCharsets.UTF_8);
        } finally {
            if (socket != null) {
                socket.close();
            }
        }
    }

    private byte[] probeTcp() {
        Socket socket = null;
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress(InetAddress.getByName("10.111.222.2"), 53), 4000);
            socket.setSoTimeout(5000);
            byte[] query = DnsPackets.query("example.com", DnsPackets.TYPE_A);
            DataOutputStream output = new DataOutputStream(socket.getOutputStream());
            output.writeShort(query.length);
            output.write(query);
            output.flush();
            DataInputStream input = new DataInputStream(socket.getInputStream());
            return DnsPackets.readTcpMessage(input);
        } catch (Throwable failure) {
            return ("ERROR=" + failure.getClass().getSimpleName() + ":"
                    + failure.getMessage()).getBytes(StandardCharsets.UTF_8);
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (Throwable ignored) {
                    // best effort
                }
            }
        }
    }

    private String probeOrdinaryTraffic() {
        StringBuilder report = new StringBuilder();
        Socket socket = null;
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress("1.1.1.1", 80), 3000);
            report.append("DIRECT_TCP_CONNECT=true\n");
        } catch (Throwable failure) {
            report.append("DIRECT_TCP_CONNECT=false reason=")
                    .append(failure.getClass().getSimpleName()).append('\n');
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (Throwable ignored) {
                    // best effort
                }
            }
        }
        return report.toString();
    }

    private String triggerRevocation() throws Exception {
        StringBuilder report = new StringBuilder();
        M03Evidence.append(this, "REVOKE_TRIGGER_REQUESTED");
        startService(new Intent(this, RevokeVpnService.class));
        report.append("REVOKE_SERVICE_STARTED=true\n");
        Thread.sleep(3000);
        report.append(M03Evidence.read(this));
        report.append(StateStore.read(this));
        return report.toString();
    }

    private String heartbeatGateTest() {
        ProtectionStateMachine machine = new ProtectionStateMachine();
        ProtectionStateMachine.State local = machine.evaluate(
                new ProtectionStateMachine.LocalChecks(true, false, true, false));
        machine.onBackendHeartbeatAck(true);
        return "HEARTBEAT_LOCAL_STATE=" + local + "\n"
                + "HEARTBEAT_BACKEND_ACK=" + machine.backendAcknowledged() + "\n"
                + "HEARTBEAT_REPORTED_STATE=" + machine.heartbeatState() + "\n"
                + "HEARTBEAT_UPGRADED=" + (machine.heartbeatState()
                == ProtectionStateMachine.State.PROTECTED) + "\n";
    }

    private String probeUpstreamTcp() {
        StringBuilder report = new StringBuilder();
        for (String host : new String[] {"8.8.8.8", "10.0.2.3"}) {
            Socket socket = null;
            try {
                socket = new Socket();
                socket.connect(new InetSocketAddress(InetAddress.getByName(host), 53), 3000);
                socket.setSoTimeout(4000);
                byte[] query = DnsPackets.query("example.com", DnsPackets.TYPE_A);
                DataOutputStream output = new DataOutputStream(socket.getOutputStream());
                output.writeShort(query.length);
                output.write(query);
                output.flush();
                DataInputStream input = new DataInputStream(socket.getInputStream());
                report.append("UPSTREAM_TCP_" + host + "=")
                        .append(DnsPackets.summary(DnsPackets.readTcpMessage(input))).append('\n');
            } catch (Throwable failure) {
                report.append("UPSTREAM_TCP_" + host + "_ERROR=")
                        .append(failure.getClass().getSimpleName()).append(':')
                        .append(failure.getMessage()).append('\n');
            } finally {
                if (socket != null) {
                    try {
                        socket.close();
                    } catch (Throwable ignored) {
                        // best effort
                    }
                }
            }
        }
        return report.toString();
    }

    private String probeUpstream() {
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket();
            socket.setSoTimeout(4000);
            byte[] query = DnsPackets.query("example.com", DnsPackets.TYPE_A);
            socket.send(new DatagramPacket(query, query.length,
                    InetAddress.getByName("10.0.2.3"), 53));
            byte[] buffer = new byte[8192];
            DatagramPacket response = new DatagramPacket(buffer, buffer.length);
            socket.receive(response);
            byte[] result = new byte[response.getLength()];
            System.arraycopy(response.getData(), response.getOffset(), result, 0, result.length);
            return "UPSTREAM=" + DnsPackets.summary(result) + "\n";
        } catch (Throwable failure) {
            return "UPSTREAM_ERROR=" + failure.getClass().getSimpleName() + ":"
                    + failure.getMessage() + "\n";
        } finally {
            if (socket != null) {
                socket.close();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == CONSENT_REQUEST && resultCode == RESULT_OK) {
            executor.execute(() -> {
                try {
                    startVpn(new StringBuilder(), pendingBadUpstream);
                } catch (Throwable failure) {
                    Log.e(TAG, "CONSENT_START_FAILED", failure);
                }
            });
        }
    }
}
