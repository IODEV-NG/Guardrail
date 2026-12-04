package test.guardrail.m02;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Disposable M0.3 heartbeat client. It signs the locally derived state and
 * reports the server evaluation; it never turns a 200 into a local upgrade.
 */
public final class M03Heartbeat {
    private static final String ALIAS = "guardrail-m03-device-key";
    private static final String PREFS = "m03";
    private static final String KEY_DEVICE = "device_id";
    private static final String KEY_KEY = "key_id";
    private static final String KEY_TOKEN = "access_token";
    private static final String KEY_SEQUENCE = "sequence";

    private M03Heartbeat() {
    }

    public static String run(Context context, String api, String token) {
        StringBuilder report = new StringBuilder();
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (token != null && !token.isEmpty()) {
            prefs.edit().putString(KEY_TOKEN, token).apply();
            report.append("HEARTBEAT_TOKEN_SOURCE=intent\n");
        } else {
            token = prefs.getString(KEY_TOKEN, null);
            report.append("HEARTBEAT_TOKEN_SOURCE=prefs\n");
        }
        if (token == null || token.isEmpty()) {
            return report.append("HEARTBEAT_ERROR=missing access token\n").toString();
        }

        try {
            KeyStore.PrivateKeyEntry entry = getOrCreateKey();
            String deviceId = prefs.getString(KEY_DEVICE, null);
            String keyId = prefs.getString(KEY_KEY, null);
            if (deviceId == null || keyId == null) {
                String publicKey = Base64.encodeToString(
                        entry.getCertificate().getPublicKey().getEncoded(), Base64.NO_WRAP);
                JSONObject body = new JSONObject();
                body.put("device_name", "M0.3 API 35 emulator");
                body.put("platform", "android");
                body.put("os_version", android.os.Build.VERSION.RELEASE);
                body.put("app_version", "m0.3");
                body.put("enrollment_mode", "consumer");
                body.put("algorithm", "ES256-DER");
                body.put("public_key", publicKey);
                HttpResult registration = http(api + "/devices/register",
                        "POST", body.toString(), token);
                report.append("ENROLL_HTTP=").append(registration.code).append('\n');
                if (registration.code != 200 && registration.code != 201) {
                    return report.append("ENROLL_ERROR=")
                            .append(redactBody(registration.body)).append('\n').toString();
                }
                JSONObject response = new JSONObject(registration.body);
                deviceId = response.getString("device_id");
                keyId = response.getString("key_id");
                prefs.edit()
                        .putString(KEY_DEVICE, deviceId)
                        .putString(KEY_KEY, keyId)
                        .putInt(KEY_SEQUENCE, 0)
                        .apply();
            }
            report.append("DEVICE_REGISTERED=true\n");

            String localBefore = localState(context);
            int sequence = prefs.getInt(KEY_SEQUENCE, 0) + 1;
            String timestamp = utcNow();
            String vpnState = "DISABLED".equals(localBefore) ? "disconnected"
                    : ("UNVERIFIED".equals(localBefore) ? "unknown" : "connected");
            String protection = localBefore.toLowerCase(Locale.US);
            String canonical = "guardrail-signature-v1"
                    + "\ndevice_id=" + deviceId
                    + "\nkey_id=" + keyId
                    + "\nsequence=" + sequence
                    + "\ntimestamp=" + timestamp
                    + "\nprotection_state=" + protection
                    + "\nvpn_state=" + vpnState
                    + "\nnetwork_state=online"
                    + "\npolicy_version=0";
            Signature signer = Signature.getInstance("SHA256withECDSA");
            signer.initSign(entry.getPrivateKey());
            signer.update(canonical.getBytes(StandardCharsets.US_ASCII));
            String signature = Base64.encodeToString(signer.sign(), Base64.NO_WRAP);

            JSONObject body = new JSONObject();
            body.put("device_id", deviceId);
            body.put("key_id", keyId);
            body.put("sequence", sequence);
            body.put("timestamp", timestamp);
            body.put("protection_state", protection);
            body.put("vpn_state", vpnState);
            body.put("network_state", "online");
            body.put("policy_version", 0);
            body.put("signature", signature);
            HttpResult heartbeat = http(api + "/protection/heartbeat",
                    "POST", body.toString(), token);
            report.append("HEARTBEAT_LOCAL_BEFORE=").append(localBefore).append('\n');
            report.append("HEARTBEAT_SEQUENCE=").append(sequence).append('\n');
            report.append("HEARTBEAT_CLAIM=").append(protection).append('\n');
            report.append("HEARTBEAT_HTTP=").append(heartbeat.code).append('\n');
            if (heartbeat.code == 200) {
                prefs.edit().putInt(KEY_SEQUENCE, sequence).apply();
                JSONObject response = new JSONObject(heartbeat.body);
                String serverState = response.getString("protection_state");
                boolean duplicate = response.optBoolean("duplicate", false);
                String localAfter = localState(context);
                report.append("HEARTBEAT_SERVER_STATE=").append(serverState).append('\n');
                report.append("HEARTBEAT_DUPLICATE=").append(duplicate).append('\n');
                report.append("HEARTBEAT_LOCAL_AFTER=").append(localAfter).append('\n');
                report.append("HEARTBEAT_LOCAL_UPGRADED=")
                        .append(!localBefore.equals(localAfter)).append('\n');
                report.append("HEARTBEAT_SERVER_UPGRADED=")
                        .append("PROTECTED".equals(serverState)
                                && !"PROTECTED".equals(localBefore)).append('\n');
            } else {
                report.append("HEARTBEAT_ERROR=")
                        .append(redactBody(heartbeat.body)).append('\n');
            }
        } catch (Throwable failure) {
            report.append("HEARTBEAT_EXCEPTION=")
                    .append(failure.getClass().getSimpleName()).append(':')
                    .append(failure.getMessage()).append('\n');
        }
        return report.toString();
    }

    private static String localState(Context context) {
        String state = "UNVERIFIED";
        for (String line : StateStore.read(context).split("\\n")) {
            if (line.startsWith("M02_STATE=")) {
                state = line.substring("M02_STATE=".length()).trim();
            }
        }
        return state;
    }

    private static String utcNow() {
        SimpleDateFormat format = new SimpleDateFormat(
                "yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date());
    }

    private static String redactBody(String body) {
        if (body == null) {
            return "empty";
        }
        return body.length() > 300 ? body.substring(0, 300) : body;
    }

    private static KeyStore.PrivateKeyEntry getOrCreateKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        if (!keyStore.containsAlias(ALIAS)) {
            KeyPairGenerator generator =
                    KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
            KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                    ALIAS, KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setUserAuthenticationRequired(false)
                    .build();
            generator.initialize(spec);
            generator.generateKeyPair();
        }
        return (KeyStore.PrivateKeyEntry) keyStore.getEntry(ALIAS, null);
    }

    private static HttpResult http(String url, String method, String body, String token)
            throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(10000);
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("Authorization", "Bearer " + token);
        connection.setDoOutput(true);
        try (OutputStream output = connection.getOutputStream()) {
            output.write(body.getBytes(StandardCharsets.UTF_8));
        }
        int code = connection.getResponseCode();
        InputStream stream = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
        String response = "";
        if (stream != null) {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                StringBuilder text = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    text.append(line);
                }
                response = text.toString();
            }
        }
        connection.disconnect();
        return new HttpResult(code, response);
    }

    private static final class HttpResult {
        final int code;
        final String body;

        HttpResult(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }
}
