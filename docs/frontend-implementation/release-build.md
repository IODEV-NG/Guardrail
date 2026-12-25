# Release build (go-live milestone 1)

How to build the production APK that people install by sharing the file. Every
secret stays on your own computer: the repository holds only
`android/release.properties.example`, and `android/release.properties` is
ignored by git.

## 1. Make your release key (once)

Run this yourself, on your own computer, outside the repository:

```
keytool -genkeypair -v -keystore ~/guardrail-keys/guardrail-release.jks \
  -alias guardrail -keyalg RSA -keysize 4096 -validity 10000
```

Keep two backups of the `.jks` file and its passwords somewhere other than this
computer. **If the key is lost, nobody can install an update over the app they
have**: they would have to uninstall it, which removes their device enrolment.

## 2. Fill in the release settings

```
cp android/release.properties.example android/release.properties
```

| Key | What it is |
|---|---|
| `apiBaseUrl` | The backend address, `https://` only. A production release refuses to build without it. |
| `policyArtifactHosts` | Host names the signed policy files are downloaded from, comma-separated. Empty until the file server exists; until then the app keeps its last good policy and retries. |
| `versionCode` | A whole number. Raise it by one for every APK you share, or phones refuse the update. |
| `versionName` | What people see, for example `0.2.0`. |
| `storeFile`, `storePassword`, `keyAlias`, `keyPassword` | Your key from step 1. |

Any key can come from an environment variable instead, which wins over the
file: `GUARDRAIL_API_BASE_URL`, `GUARDRAIL_POLICY_ARTIFACT_HOSTS`,
`GUARDRAIL_VERSION_CODE`, `GUARDRAIL_VERSION_NAME`, `GUARDRAIL_STORE_FILE`,
`GUARDRAIL_STORE_PASSWORD`, `GUARDRAIL_KEY_ALIAS`, `GUARDRAIL_KEY_PASSWORD`.

## 3. Ship the policy public keyring

Put the **public** keyring for your policy signing key at
`android/app/src/main/assets/policy/keyring.json` (`PolicyHost.KEYRING_ASSET`).
It holds public keys only, so it can be committed. Without it the app runs with
no blocking and reports the policy as unverified. The private policy key never
goes in the app or the repository.

## 4. Build

```
cd android
./gradlew :app:assembleProductionRelease
```

The build stops before compiling if `apiBaseUrl` is missing or not HTTPS, if any
signing value is missing, or if the keystore file does not exist. The APK is
`android/app/build/outputs/apk/production/release/app-production-release.apk`.

## 5. Check before sharing

```
apksigner verify --print-certs app/build/outputs/apk/production/release/app-production-release.apk
```

Note the SHA-256 certificate digest it prints. Publish it next to the download
so people can check that an APK really came from you, and compare it on every
release: it must never change.

Then install it on a phone over the previous release (not a clean install) to
confirm the update path, and walk sign-in, password reset, enrolment and
protection once.

## What this build does not do yet

* **No shrinking.** `isMinifyEnabled` stays `false` until a minified build has
  been tested on a phone; Hilt, Compose and the VPN service need their keep
  rules checked first.
* **No Play Store bundle signing or upload.** Distribution is the APK file.
* **Google developer verification.** The go-live plan notes Google's plan to
  require verified developers for sideloaded apps on certified Android phones
  from 2027. If that applies when you ship, register the package name
  `com.guardrail.android` with this same signing certificate.
