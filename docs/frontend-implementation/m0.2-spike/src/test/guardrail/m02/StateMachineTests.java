package test.guardrail.m02;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/** Deterministic checks that do not claim to exercise the OS VPN path. */
public final class StateMachineTests {
    private StateMachineTests() {
    }

    public static String run(Context context) {
        List<String> results = new ArrayList<>();

        ProtectionStateMachine fresh = new ProtectionStateMachine();
        check(results, "T01_new_process_is_unverified",
                fresh.state() == ProtectionStateMachine.State.UNVERIFIED,
                "state=" + fresh.state());

        StateStore.writeSnapshotForTest(context, "PROTECTED");
        String persisted = StateStore.read(context);
        ProtectionStateMachine reloaded = new ProtectionStateMachine();
        check(results, "T02_persisted_protected_cannot_set_protected",
                persisted.contains("M02_STATE=PROTECTED")
                        && reloaded.state() == ProtectionStateMachine.State.UNVERIFIED,
                "persisted=PROTECTED; new_state=" + reloaded.state());

        ProtectionStateMachine noTun = new ProtectionStateMachine();
        ProtectionStateMachine.State noTunState = noTun.evaluate(
                new ProtectionStateMachine.LocalChecks(false, true, true, true));
        check(results, "T03_fresh_tun_required",
                noTunState == ProtectionStateMachine.State.UNVERIFIED,
                "state=" + noTunState + "; reason=" + noTun.reason());

        ProtectionStateMachine noPolicy = new ProtectionStateMachine();
        ProtectionStateMachine.State noPolicyState = noPolicy.evaluate(
                new ProtectionStateMachine.LocalChecks(true, true, false, true));
        check(results, "T04_policy_verification_required",
                noPolicyState == ProtectionStateMachine.State.UNVERIFIED,
                "state=" + noPolicyState + "; reason=" + noPolicy.reason());

        ProtectionStateMachine noResolver = new ProtectionStateMachine();
        ProtectionStateMachine.State noResolverState = noResolver.evaluate(
                new ProtectionStateMachine.LocalChecks(true, false, true, true));
        check(results, "T05_resolver_health_required",
                noResolverState == ProtectionStateMachine.State.DEGRADED,
                "state=" + noResolverState + "; reason=" + noResolver.reason());

        ProtectionStateMachine noDns = new ProtectionStateMachine();
        ProtectionStateMachine.State noDnsState = noDns.evaluate(
                new ProtectionStateMachine.LocalChecks(true, true, true, false));
        check(results, "T06_dns_forwarding_failure_degrades",
                noDnsState == ProtectionStateMachine.State.DEGRADED,
                "state=" + noDnsState + "; reason=" + noDns.reason());

        ProtectionStateMachine healthy = new ProtectionStateMachine();
        ProtectionStateMachine.State healthyState = healthy.evaluate(
                new ProtectionStateMachine.LocalChecks(true, true, true, true));
        check(results, "T07_all_local_checks_can_protect",
                healthyState == ProtectionStateMachine.State.PROTECTED,
                "state=" + healthyState);

        noDns.onBackendHeartbeatAck(true);
        check(results, "T08_backend_ack_cannot_upgrade",
                noDns.state() == ProtectionStateMachine.State.DEGRADED
                        && noDns.heartbeatState() == ProtectionStateMachine.State.DEGRADED,
                "backend_ack=" + noDns.backendAcknowledged()
                        + "; state=" + noDns.state());

        ProtectionStateMachine closed = new ProtectionStateMachine();
        closed.evaluate(new ProtectionStateMachine.LocalChecks(true, true, true, true));
        closed.onTunClosed("test_close");
        check(results, "T09_tun_close_removes_protection",
                closed.state() == ProtectionStateMachine.State.UNVERIFIED,
                "state=" + closed.state() + "; reason=" + closed.reason());

        ProtectionStateMachine stopped = new ProtectionStateMachine();
        stopped.evaluate(new ProtectionStateMachine.LocalChecks(true, true, true, true));
        stopped.onServiceStopped();
        check(results, "T10_service_stop_removes_protection",
                stopped.state() == ProtectionStateMachine.State.DISABLED,
                "state=" + stopped.state());

        StateStore.writeSnapshotForTest(context, "UNVERIFIED");
        int passed = 0;
        for (String line : results) {
            if (line.contains("PASS")) {
                passed++;
            }
        }
        StringBuilder report = new StringBuilder();
        report.append("STATE_MACHINE_TESTS=").append(passed)
                .append("/").append(results.size()).append("\n");
        for (String line : results) {
            report.append(line).append("\n");
        }
        return report.toString();
    }

    private static void check(List<String> results, String name, boolean condition,
                              String detail) {
        results.add((condition ? "PASS " : "FAIL ") + name + " " + detail);
    }
}
