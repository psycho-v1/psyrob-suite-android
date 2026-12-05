package com.psyrob.suite.app;

import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;

import java.security.KeyStore;
import java.util.concurrent.Executor;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/**
 * Optional fingerprint / face / phone screen lock unlock on top of the app password (Android 10+). The password stays the master key: it is
 * still needed to set this up, after too many failed scans, after the phone's fingerprints or face change, and before
 * the recovery phrase or a private key is shown.
 *
 * A Keystore key that Android voids when a new fingerprint is enrolled acts as a tripwire: once it is voided,
 * biometric unlock turns itself off until the password is used to turn it on again.
 */
final class BioLock {
    private static final String KEY = "psy_bio_tripwire";

    interface Result { void done(boolean ok, String message); }

    private BioLock() {}

    private static SharedPreferences p(Context c) { return c.getApplicationContext().getSharedPreferences("lock", Context.MODE_PRIVATE); }

    /** Allowed on Android 11+: fingerprint / face, or the phone's own PIN, pattern or password. */
    private static final int AUTHENTICATORS = BiometricManager.Authenticators.BIOMETRIC_WEAK | BiometricManager.Authenticators.DEVICE_CREDENTIAL;

    /** True when the phone has a screen lock (PIN, pattern or password). */
    static boolean screenLockSet(Context c) {
        android.app.KeyguardManager km = (android.app.KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
        return km != null && km.isDeviceSecure();
    }

    /** The phone can do it: Android 10+ with a fingerprint, face or screen lock (PIN / pattern / password) set up. */
    static boolean supported(Context c) {
        if (Build.VERSION.SDK_INT < 28) return false;
        if (Build.VERSION.SDK_INT >= 30) {
            BiometricManager bm = c.getSystemService(BiometricManager.class);
            return bm != null && bm.canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS;
        }
        if (Build.VERSION.SDK_INT == 29) {
            BiometricManager bm = c.getSystemService(BiometricManager.class);
            return (bm != null && bm.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS) || screenLockSet(c);
        }
        PackageManager pm = c.getPackageManager();
        return pm.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT) || pm.hasSystemFeature(PackageManager.FEATURE_FACE);
    }

    static String unsupportedReason(Context c) {
        if (Build.VERSION.SDK_INT < 28) return "Needs Android 9 or newer.";
        return "Set a screen lock (PIN, pattern or password), fingerprint or face in the phone's settings first (Security / Biometrics).";
    }

    static boolean enabled(Context c) { return AppLock.enabled(c) && p(c).getBoolean("bio", false); }

    static void disable(Context c) {
        p(c).edit().putBoolean("bio", false).apply();
        try { KeyStore ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null); ks.deleteEntry(KEY); } catch (Exception ignored) { }
    }

    /** Turn on after the password was checked and a scan succeeded. */
    static void enable(Context c) {
        makeTripwire();
        p(c).edit().putBoolean("bio", true).apply();
    }

    /** False when fingerprints changed since it was turned on (then it is switched off). */
    static boolean stillValid(Context c) {
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (!ks.containsAlias(KEY)) return true; // phone could not make one (face only): nothing to check
            Cipher ci = Cipher.getInstance("AES/CBC/PKCS7Padding");
            ci.init(Cipher.ENCRYPT_MODE, (SecretKey) ks.getKey(KEY, null));
            return true;
        } catch (KeyPermanentlyInvalidatedException e) {
            disable(c);
            return false;
        } catch (Exception e) {
            return true;
        }
    }

    private static void makeTripwire() {
        try {
            KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            kg.init(new KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_CBC).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_PKCS7)
                .setUserAuthenticationRequired(true).setInvalidatedByBiometricEnrollment(true).build());
            kg.generateKey();
        } catch (Exception ignored) { } // no fingerprint enrolled (face only): no tripwire
    }

    /** Show the system fingerprint / face sheet. The result arrives on the main thread. */
    static void prompt(Context c, String title, String subtitle, final Result r) {
        if (Build.VERSION.SDK_INT < 28) { r.done(false, unsupportedReason(c)); return; }
        final Executor main = c.getMainExecutor();
        BiometricPrompt.Builder b = new BiometricPrompt.Builder(c).setTitle(title);
        if (subtitle != null) b.setSubtitle(subtitle);
        if (Build.VERSION.SDK_INT >= 30) {
            // fingerprint / face, or the phone's PIN, pattern or password (no extra button: the sheet offers both)
            b.setAllowedAuthenticators(AUTHENTICATORS);
        } else if (Build.VERSION.SDK_INT == 29) {
            b.setDeviceCredentialAllowed(true);
        } else {
            b.setNegativeButton("Use password", main, new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int w) { r.done(false, null); }
            });
        }
        if (Build.VERSION.SDK_INT >= 29) b.setConfirmationRequired(false);
        try {
            b.build().authenticate(new CancellationSignal(), main, new BiometricPrompt.AuthenticationCallback() {
                @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult res) { r.done(true, null); }
                @Override public void onAuthenticationError(int code, CharSequence msg) {
                    boolean quiet = code == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED || code == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
;
                    r.done(false, quiet ? null : String.valueOf(msg));
                }
            });
        } catch (Exception e) {
            r.done(false, "The unlock sheet could not open: " + e.getMessage());
        }
    }
}
