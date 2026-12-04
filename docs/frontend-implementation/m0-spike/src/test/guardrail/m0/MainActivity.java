package test.guardrail.m0;

import android.app.Activity;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyInfo;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.FileOutputStream;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class MainActivity extends Activity {
    private static final String TAG = "GuardrailM0";
    private static final String ALIAS = "guardrail-m0-device-key";
    private static final String DEVICE_ID = "11111111-1111-4111-8111-111111111111";
    private static final String KEY_ID = "22222222-2222-4222-8222-222222222222";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private TextView output;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        output = new TextView(this);
        output.setText("M0 spike running; see logcat tag " + TAG);
        LinearLayout layout = new LinearLayout(this);
        layout.setPadding(24, 24, 24, 24);
        layout.addView(output);
        setContentView(layout);

        executor.execute(() -> {
            StringBuilder report = new StringBuilder();
            try {
                runTests(report);
            } catch (Throwable failure) {
                report.append("FATAL ").append(failure.getClass().getName())
                        .append(": ").append(failure.getMessage()).append('\n');
                Log.e(TAG, "FATAL", failure);
            }
            String text = report.toString();
            Log.i(TAG, "RESULT_BEGIN\n" + text + "RESULT_END");
            try (FileOutputStream stream = openFileOutput("m0-results.txt", MODE_PRIVATE)) {
                stream.write(text.getBytes(StandardCharsets.UTF_8));
            } catch (Throwable ignored) {
                Log.w(TAG, "Could not write local result file");
            }
            runOnUiThread(() -> output.setText(text));
        });
    }

    private void runTests(StringBuilder report) throws Exception {
        report.append("SDK=").append(Build.VERSION.SDK_INT).append('\n');
        report.append("RELEASE=").append(Build.VERSION.RELEASE).append('\n');
        report.append("DEVICE=").append(Build.DEVICE).append('\n');
        report.append("MODEL=").append(Build.MODEL).append('\n');
        report.append("SECURITY_PATCH=").append(Build.VERSION.SECURITY_PATCH).append('\n');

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

        KeyStore.PrivateKeyEntry entry =
                (KeyStore.PrivateKeyEntry) keyStore.getEntry(ALIAS, null);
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
            KeyInfo keyInfo = KeyFactory.getInstance(
                    privateKey.getAlgorithm(), "AndroidKeyStore")
                    .getKeySpec(privateKey, KeyInfo.class);
            report.append("HARDWARE_BACKED=").append(keyInfo.isInsideSecureHardware()).append('\n');
        } catch (Throwable failure) {
            report.append("HARDWARE_BACKED=unavailable:").append(failure.getClass().getSimpleName())
                    .append('\n');
        }

        byte[] canonical = canonicalBytes().getBytes(StandardCharsets.US_ASCII);
        report.append("CANONICAL_BYTES=").append(canonical.length).append('\n');
        report.append("CANONICAL=").append(canonicalBytes().replace("\n", "\\n")).append('\n');
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(privateKey);
        signer.update(canonical);
        byte[] signature = signer.sign();
        String signatureB64 = Base64.encodeToString(signature, Base64.NO_WRAP);
        report.append("SIG_DER_BYTES=").append(signature.length).append('\n');
        report.append("SIG_B64=").append(signatureB64).append('\n');

        Signature verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(publicKey);
        verifier.update(canonical);
        report.append("LOCAL_VERIFY=").append(verifier.verify(signature)).append('\n');

        KeyFactory keyFactory = KeyFactory.getInstance("EC");
        PublicKey reparsed = keyFactory.generatePublic(new X509EncodedKeySpec(spki));
        Signature reVerifier = Signature.getInstance("SHA256withECDSA");
        reVerifier.initVerify(reparsed);
        reVerifier.update(canonical);
        report.append("SPKI_REPARSE_VERIFY=").append(reVerifier.verify(signature)).append('\n');

        Intent prepare = VpnService.prepare(this);
        if (prepare != null) {
            report.append("VPN_RESULT=CONSENT_REQUIRED\n");
        } else {
            TestVpnService.reset();
            startService(new Intent(this, TestVpnService.class));
            if (TestVpnService.await(20, TimeUnit.SECONDS)) {
                report.append("VPN_RESULT=").append(TestVpnService.result).append('\n');
            } else {
                report.append("VPN_RESULT=TIMEOUT\n");
            }
        }
    }

    private String canonicalBytes() {
        return "guardrail-signature-v1"
                + "\ndevice_id=" + DEVICE_ID
                + "\nkey_id=" + KEY_ID
                + "\nsequence=7"
                + "\ntimestamp=2026-11-15T00:00:00Z"
                + "\nprotection_state=protected"
                + "\nvpn_state=connected"
                + "\nnetwork_state=online"
                + "\npolicy_version=3";
    }
}
