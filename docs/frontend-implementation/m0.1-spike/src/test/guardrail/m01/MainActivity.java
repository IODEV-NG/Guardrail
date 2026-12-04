package test.guardrail.m01;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyInfo;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final String TAG = "GuardrailM01";
    private static final String ALIAS = "guardrail-m01-device-key";
    private static final String PREFS = "m01";
    private static final String API = "http://10.0.2.2:8000/api/v1";
    private static final String KEY_DEVICE = "device_id";
    private static final String KEY_KEY = "key_id";
    private static final String KEY_TOKEN = "access_token";
    private static final String KEY_SEQUENCE = "sequence";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private TextView output;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        output = new TextView(this);
        output.setTextSize(16);
        output.setPadding(24, 24, 24, 24);
        output.setText("Guardrail M0.1 validation harness\nUse adb am start with --es mode <mode>.");

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(24, 24, 24, 24);
        layout.addView(output, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        Button keystore = new Button(this);
        keystore.setText("Run Keystore check");
        keystore.setContentDescription("Run Android Keystore signing check");
        keystore.setOnClickListener(v -> execute("keygen"));
        layout.addView(keystore);

        Button vpn = new Button(this);
        vpn.setText("Start DNS-only VPN");
        vpn.setContentDescription("Start the DNS-only VPN validation service");
        vpn.setOnClickListener(v -> execute("vpn_start"));
        layout.addView(vpn);

        setContentView(layout);

        String mode = getIntent().getStringExtra("mode");
        if (mode != null && !mode.isEmpty()) {
            execute(mode);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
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
            Log.i(TAG, "RESULT_BEGIN mode=" + mode + "\n" + text + "RESULT_END");
            try (FileOutputStream stream = openFileOutput("m01-results.txt", MODE_PRIVATE)) {
                stream.write(text.getBytes(StandardCharsets.UTF_8));
            } catch (Throwable ignored) {
                Log.w(TAG, "Could not write result file");
            }
            String finalText = text;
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

        if ("keygen".equals(mode) || "register".equals(mode) || "heartbeat".equals(mode)) {
            appendKey(report, getOrCreateKey());
        }
        if ("keydelete".equals(mode)) {
            KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
            keyStore.load(null);
            boolean existed = keyStore.containsAlias(ALIAS);
            if (existed) {
                keyStore.deleteEntry(ALIAS);
            }
            report.append("KEY_ALIAS_EXISTED=").append(existed).append('\n');
            report.append("KEY_ALIAS_AFTER_DELETE=").append(keyStore.containsAlias(ALIAS)).append('\n');
        }
        if ("register".equals(mode)) {
            register(report);
        }
        if ("heartbeat".equals(mode)) {
            heartbeat(report);
        }
        if ("vpn_start".equals(mode)) {
            startVpn(report);
        }
        if ("vpn_stop".equals(mode)) {
            stopService(new Intent(this, TestVpnService.class));
            report.append("VPN_STOP_REQUESTED=true\n");
            report.append(readFile("m01-vpn-state.txt"));
        }
        if ("vpn_status".equals(mode)) {
            report.append(readFile("m01-vpn-state.txt"));
        }
        if ("dns".equals(mode)) {
            String host = getIntent().getStringExtra("host");
            if (host == null) {
                host = "probe.guardrail.test";
            }
            report.append("DNS_HOST=").append(host).append('\n');
            try {
                InetAddress[] addresses = InetAddress.getAllByName(host);
                report.append("DNS_ADDRESS_COUNT=").append(addresses.length).append('\n');
                for (InetAddress address : addresses) {
                    report.append("DNS_ADDRESS=").append(address.getHostAddress()).append('\n');
                }
            } catch (Throwable failure) {
                report.append("DNS_ERROR=").append(failure.getClass().getName())
                        .append(':').append(failure.getMessage()).append('\n');
            }
        }
        if ("info".equals(mode)) {
            report.append("INFO=Use keygen, keydelete, register, heartbeat, vpn_start, vpn_stop, vpn_status, or dns.\n");
        }
        return report.toString();
    }

    private KeyStore.PrivateKeyEntry getOrCreateKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        if (!keyStore.containsAlias(ALIAS)) {
            KeyPairGenerator generator =
                    KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
            KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                    ALIAS,
                    KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setUserAuthenticationRequired(false)
                    .build();
            generator.initialize(spec);
            generator.generateKeyPair();
        }
        return (KeyStore.PrivateKeyEntry) keyStore.getEntry(ALIAS, null);
    }

    private void appendKey(StringBuilder report, KeyStore.PrivateKeyEntry entry) throws Exception {
        if (entry == null) {
            report.append("KEYSTORE_ENTRY=missing\n");
            return;
        }
        PrivateKey privateKey = entry.getPrivateKey();
        PublicKey publicKey = entry.getCertificate().getPublicKey();
        byte[] spki = publicKey.getEncoded();
        String publicKeyB64 = Base64.encodeToString(spki, Base64.NO_WRAP);
        report.append("KEY_ALGORITHM=").append(privateKey.getAlgorithm()).append('\n');
        report.append("PUBKEY_DER_BYTES=").append(spki.length).append('\n');
        report.append("PUBKEY_B64=").append(publicKeyB64).append('\n');
        report.append("PRIVATE_EXPORTED=").append(privateKey.getEncoded() != null).append('\n');
        try {
            KeyInfo info = KeyFactory.getInstance(privateKey.getAlgorithm(), "AndroidKeyStore")
                    .getKeySpec(privateKey, KeyInfo.class);
            report.append("HARDWARE_BACKED=").append(info.isInsideSecureHardware()).append('\n');
        } catch (Throwable failure) {
            report.append("HARDWARE_BACKED=unavailable:")
                    .append(failure.getClass().getSimpleName()).append('\n');
        }

        String canonical = canonical("11111111-1111-4111-8111-111111111111",
                "22222222-2222-4222-8222-222222222222", 7,
                "2026-11-15T00:00:00Z", "protected", "connected", "online", 3);
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(privateKey);
        signer.update(canonical.getBytes(StandardCharsets.US_ASCII));
        byte[] signature = signer.sign();
        report.append("CANONICAL_BYTES=").append(canonical.getBytes(StandardCharsets.US_ASCII).length)
                .append('\n');
        report.append("SIG_DER_BYTES=").append(signature.length).append('\n');
        report.append("SIG_B64=").append(Base64.encodeToString(signature, Base64.NO_WRAP))
                .append('\n');

        Signature verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(publicKey);
        verifier.update(canonical.getBytes(StandardCharsets.US_ASCII));
        report.append("LOCAL_VERIFY=").append(verifier.verify(signature)).append('\n');

        PublicKey reparsed = KeyFactory.getInstance("EC")
                .generatePublic(new X509EncodedKeySpec(spki));
        Signature reVerifier = Signature.getInstance("SHA256withECDSA");
        reVerifier.initVerify(reparsed);
        reVerifier.update(canonical.getBytes(StandardCharsets.US_ASCII));
        report.append("SPKI_REPARSE_VERIFY=").append(reVerifier.verify(signature)).append('\n');
    }

    private String canonical(String deviceId, String keyId, int sequence, String timestamp,
                             String protection, String vpn, String network, int policyVersion) {
        return "guardrail-signature-v1"
                + "\ndevice_id=" + deviceId
                + "\nkey_id=" + keyId
                + "\nsequence=" + sequence
                + "\ntimestamp=" + timestamp
                + "\nprotection_state=" + protection
                + "\nvpn_state=" + vpn
                + "\nnetwork_state=" + network
                + "\npolicy_version=" + policyVersion;
    }

    private void register(StringBuilder report) throws Exception {
        String token = getIntent().getStringExtra("token");
        if (token == null || token.isEmpty()) {
            report.append("REGISTER_ERROR=missing token extra\n");
            return;
        }
        KeyStore.PrivateKeyEntry entry = getOrCreateKey();
        String publicKey = Base64.encodeToString(
                entry.getCertificate().getPublicKey().getEncoded(), Base64.NO_WRAP);
        JSONObject body = new JSONObject();
        body.put("device_name", "M0.1 API 35 emulator");
        body.put("platform", "android");
        body.put("os_version", Build.VERSION.RELEASE);
        body.put("app_version", "m0.1");
        body.put("enrollment_mode", "consumer");
        body.put("algorithm", "ES256-DER");
        body.put("public_key", publicKey);
        HttpResult result = http("POST", "/devices/register", body.toString(), token);
        report.append("REGISTER_HTTP=").append(result.code).append('\n');
        report.append("REGISTER_BODY=").append(result.body).append('\n');
        if (result.code == 200 || result.code == 201) {
            JSONObject response = new JSONObject(result.body);
            String deviceId = response.getString("device_id");
            String keyId = response.getString("key_id");
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString(KEY_DEVICE, deviceId)
                    .putString(KEY_KEY, keyId)
                    .putString(KEY_TOKEN, token)
                    .putInt(KEY_SEQUENCE, 0)
                    .apply();
            report.append("DEVICE_ID=").append(deviceId).append('\n');
            report.append("KEY_ID=").append(keyId).append('\n');
        }
    }

    private void heartbeat(StringBuilder report) throws Exception {
        android.content.SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        String deviceId = getIntent().getStringExtra("device_id");
        String keyId = getIntent().getStringExtra("key_id");
        String token = getIntent().getStringExtra("token");
        if (deviceId == null) {
            deviceId = prefs.getString(KEY_DEVICE, null);
        }
        if (keyId == null) {
            keyId = prefs.getString(KEY_KEY, null);
        }
        if (token == null) {
            token = prefs.getString(KEY_TOKEN, null);
        }
        if (deviceId == null || keyId == null || token == null) {
            report.append("HEARTBEAT_ERROR=missing registration state\n");
            return;
        }
        int sequence = getIntent().getIntExtra("sequence", 0);
        if (sequence == 0) {
            sequence = prefs.getInt(KEY_SEQUENCE, 0) + 1;
        }
        String timestamp = getIntent().getStringExtra("timestamp");
        if (timestamp == null) {
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
            format.setTimeZone(TimeZone.getTimeZone("UTC"));
            timestamp = format.format(new Date());
        }
        String protection = getIntent().getStringExtra("protection_state");
        String vpn = getIntent().getStringExtra("vpn_state");
        if (protection == null) {
            protection = "protected";
        }
        if (vpn == null) {
            vpn = "connected";
        }
        String canonical = canonical(deviceId, keyId, sequence, timestamp, protection, vpn,
                "online", 0);
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(getOrCreateKey().getPrivateKey());
        signer.update(canonical.getBytes(StandardCharsets.US_ASCII));
        String signature = Base64.encodeToString(signer.sign(), Base64.NO_WRAP);

        JSONObject body = new JSONObject();
        body.put("device_id", deviceId);
        body.put("key_id", keyId);
        body.put("sequence", sequence);
        body.put("timestamp", timestamp);
        body.put("protection_state", protection);
        body.put("vpn_state", vpn);
        body.put("network_state", "online");
        body.put("policy_version", 0);
        body.put("signature", signature);
        report.append("HEARTBEAT_SEQUENCE=").append(sequence).append('\n');
        report.append("HEARTBEAT_TIMESTAMP=").append(timestamp).append('\n');
        HttpResult result = http("POST", "/protection/heartbeat", body.toString(), token);
        report.append("HEARTBEAT_HTTP=").append(result.code).append('\n');
        report.append("HEARTBEAT_BODY=").append(result.body).append('\n');
        if (result.code == 200) {
            prefs.edit().putInt(KEY_SEQUENCE, sequence).apply();
        }
    }

    private void startVpn(StringBuilder report) {
        Intent prepare = VpnService.prepare(this);
        report.append("VPN_PREPARE=").append(prepare == null ? "READY" : "CONSENT_REQUIRED")
                .append('\n');
        if (prepare != null) {
            return;
        }
        TestVpnService.resetState();
        Intent intent = new Intent(this, TestVpnService.class);
        // M0.1 core VPN check: start from the visible activity. Foreground-service
        // notification behavior is a separate check and is not simulated here.
        startService(intent);
        try {
            Thread.sleep(1500);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        report.append(readFile("m01-vpn-state.txt"));
    }

    private String readFile(String name) {
        try (FileInputStream stream = openFileInput(name)) {
            byte[] buffer = new byte[8192];
            int count = stream.read(buffer);
            return count > 0 ? new String(buffer, 0, count, StandardCharsets.UTF_8) : "";
        } catch (Throwable failure) {
            return "FILE_" + name + "=missing\n";
        }
    }

    private HttpResult http(String method, String path, String body, String token) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(API + path).openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(10000);
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("Authorization", "Bearer " + token);
        connection.setDoOutput(true);
        try (OutputStream stream = connection.getOutputStream()) {
            stream.write(body.getBytes(StandardCharsets.UTF_8));
        }
        int code = connection.getResponseCode();
        InputStream stream = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
        StringBuilder text = new StringBuilder();
        if (stream != null) {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    text.append(line);
                }
            }
        }
        connection.disconnect();
        return new HttpResult(code, text.toString());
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
