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

/** Append-only lifecycle evidence for the disposable M0.3 validation run. */
public final class M03Evidence {
    public static final String FILE = "m03-lifecycle.txt";
    private static final Object LOCK = new Object();

    private M03Evidence() {
    }

    public static void append(Context context, String event) {
        synchronized (LOCK) {
            SimpleDateFormat format = new SimpleDateFormat(
                    "yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
            String line = format.format(new Date()) + " pid=" + android.os.Process.myPid()
                    + " " + event + "\n";
            try (FileOutputStream output = context.openFileOutput(FILE, Context.MODE_APPEND)) {
                output.write(line.getBytes(StandardCharsets.UTF_8));
            } catch (Throwable ignored) {
                // Evidence must not change the lifecycle behavior under test.
            }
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
                return "M03_EVIDENCE=missing\n";
            }
        }
    }

    public static void reset(Context context) {
        synchronized (LOCK) {
            context.deleteFile(FILE);
        }
    }
}
