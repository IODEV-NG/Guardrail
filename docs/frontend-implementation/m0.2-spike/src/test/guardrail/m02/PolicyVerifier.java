package test.guardrail.m02;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Test fixture only. This is not a blocklist, signed bundle, or production
 * policy. It exists so the state machine has an explicit local policy check.
 */
public final class PolicyVerifier {
    public static final String FILE = "m02-policy.txt";
    private static final String MARKER = "M02_POLICY=DNS_ONLY_V0\n";

    private PolicyVerifier() {
    }

    public static void installFixture(Context context) {
        try (FileOutputStream output = context.openFileOutput(FILE, Context.MODE_PRIVATE)) {
            output.write(MARKER.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
            // verify() will fail closed.
        }
    }

    public static boolean verify(Context context) {
        try (FileInputStream input = context.openFileInput(FILE)) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[256];
            int count;
            while ((count = input.read(buffer)) > 0) {
                output.write(buffer, 0, count);
            }
            return MARKER.equals(new String(output.toByteArray(), StandardCharsets.UTF_8));
        } catch (Throwable failure) {
            return false;
        }
    }
}
