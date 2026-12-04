package test.guardrail.m02;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * The persisted file is diagnostic evidence, never authority. Application
 * startup overwrites it with UNVERIFIED before any service or activity runs.
 */
public final class StateStore {
    public static final String FILE = "m02-state.txt";
    private static final Object LOCK = new Object();
    private static boolean processInitialized;

    private StateStore() {
    }

    public static void initializeProcess(Context context) {
        synchronized (LOCK) {
            if (processInitialized) {
                return;
            }
            processInitialized = true;
            writeValues(context, ProtectionStateMachine.State.UNVERIFIED,
                    "process_start", false, false, false, false, false, 0, 0);
        }
    }

    public static void write(Context context, ProtectionStateMachine machine,
                             boolean freshTun, boolean resolverHealthy,
                             boolean policyVerified, boolean dnsHealthy,
                             int fgsCount, int nonDnsPackets) {
        synchronized (LOCK) {
            writeValues(context, machine.state(), machine.reason(), freshTun,
                    resolverHealthy, policyVerified, dnsHealthy,
                    machine.backendAcknowledged(), fgsCount, nonDnsPackets);
        }
    }

    public static void writeSnapshotForTest(Context context, String state) {
        synchronized (LOCK) {
            writeValues(context, ProtectionStateMachine.State.valueOf(state),
                    "test_snapshot", false, false, false, false, false, 0, 0);
        }
    }

    public static String read(Context context) {
        synchronized (LOCK) {
            try (FileInputStream input = context.openFileInput(FILE)) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) > 0) {
                    output.write(buffer, 0, count);
                }
                return new String(output.toByteArray(), StandardCharsets.UTF_8);
            } catch (Throwable failure) {
                return "M02_STATE=missing\nM02_READ_ERROR="
                        + failure.getClass().getSimpleName() + "\n";
            }
        }
    }

    private static void writeValues(Context context, ProtectionStateMachine.State state,
                                    String reason, boolean freshTun,
                                    boolean resolverHealthy, boolean policyVerified,
                                    boolean dnsHealthy, boolean backendAck,
                                    int fgsCount, int nonDnsPackets) {
        String stamp = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
                .format(new Date());
        String text = "M02_STATE=" + state.name() + "\n"
                + "M02_REASON=" + reason + "\n"
                + "M02_FRESH_TUN=" + freshTun + "\n"
                + "M02_RESOLVER_HEALTHY=" + resolverHealthy + "\n"
                + "M02_POLICY_VERIFIED=" + policyVerified + "\n"
                + "M02_DNS_FORWARDING_HEALTHY=" + dnsHealthy + "\n"
                + "M02_BACKEND_ACK=" + backendAck + "\n"
                + "M02_FGS_START_COUNT=" + fgsCount + "\n"
                + "M02_NON_DNS_PACKETS=" + nonDnsPackets + "\n"
                + "M02_STATE_AT=" + stamp + "\n";
        try (FileOutputStream output = context.openFileOutput(FILE, Context.MODE_PRIVATE)) {
            output.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable failure) {
            android.util.Log.w("GuardrailM02", "STATE_WRITE_FAILED", failure);
        }
    }
}
