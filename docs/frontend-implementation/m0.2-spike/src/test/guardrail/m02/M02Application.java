package test.guardrail.m02;

import android.app.Application;

/**
 * Process boundary is authoritative: no persisted "ESTABLISHED" value is a
 * protection claim. Every new process starts UNVERIFIED.
 */
public class M02Application extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        StateStore.initializeProcess(this);
        PolicyVerifier.installFixture(this);
        M03Evidence.append(this, "PROCESS_START");
    }
}
