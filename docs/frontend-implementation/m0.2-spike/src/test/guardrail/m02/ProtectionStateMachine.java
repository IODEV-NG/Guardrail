package test.guardrail.m02;

/**
 * Small, deterministic state machine used by the disposable harness.
 *
 * It intentionally has no method that turns a persisted state or a backend
 * acknowledgement into PROTECTED. Only a current local evaluation can do that.
 */
public final class ProtectionStateMachine {
    public enum State {
        UNVERIFIED,
        DEGRADED,
        PROTECTED,
        DISABLED
    }

    public static final class LocalChecks {
        public final boolean freshTun;
        public final boolean resolverHealthy;
        public final boolean policyVerified;
        public final boolean dnsForwardingHealthy;

        public LocalChecks(boolean freshTun, boolean resolverHealthy,
                           boolean policyVerified, boolean dnsForwardingHealthy) {
            this.freshTun = freshTun;
            this.resolverHealthy = resolverHealthy;
            this.policyVerified = policyVerified;
            this.dnsForwardingHealthy = dnsForwardingHealthy;
        }
    }

    private State state = State.UNVERIFIED;
    private String reason = "process_start";
    private boolean backendAcknowledged;

    public synchronized State state() {
        return state;
    }

    public synchronized String reason() {
        return reason;
    }

    public synchronized boolean backendAcknowledged() {
        return backendAcknowledged;
    }

    /**
     * The only transition into PROTECTED. A stale file or a successful
     * heartbeat cannot call this method.
     */
    public synchronized State evaluate(LocalChecks checks) {
        if (checks == null || !checks.freshTun) {
            state = State.UNVERIFIED;
            reason = "fresh_tun_missing";
        } else if (!checks.policyVerified) {
            state = State.UNVERIFIED;
            reason = "policy_unverified";
        } else if (!checks.resolverHealthy || !checks.dnsForwardingHealthy) {
            state = State.DEGRADED;
            reason = "dns_or_resolver_unhealthy";
        } else {
            state = State.PROTECTED;
            reason = "local_checks_passed";
        }
        return state;
    }

    public synchronized void onDnsFailure(String detail) {
        state = State.DEGRADED;
        reason = "dns_forwarding_failed:" + (detail == null ? "unknown" : detail);
    }

    public synchronized void onTunClosed(String detail) {
        state = State.UNVERIFIED;
        reason = "tun_closed:" + (detail == null ? "unknown" : detail);
    }

    public synchronized void onServiceStopped() {
        state = State.DISABLED;
        reason = "service_stopped";
    }

    public synchronized void onRevoked() {
        state = State.UNVERIFIED;
        reason = "vpn_revoked";
    }

    /**
     * Backend acceptance is an acknowledgement, not local evidence.
     */
    public synchronized void onBackendHeartbeatAck(boolean accepted) {
        backendAcknowledged = accepted;
    }

    /**
     * Heartbeats may only report the locally derived state. A 200 response is
     * never a reason to upgrade the state.
     */
    public synchronized State heartbeatState() {
        return state;
    }

    public synchronized boolean canReportProtected() {
        return state == State.PROTECTED;
    }
}
