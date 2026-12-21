package com.mealie.shop;

import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class SavedLogin {
    private static final String STORE = "AndroidKeyStore";
    private static final String ALIAS = "mealie-login";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";

    private static KeyStore store() throws Exception {
        KeyStore store = KeyStore.getInstance(STORE);
        store.load(null);
        return store;
    }

    static void delete() throws Exception {
        store().deleteEntry(ALIAS);
    }

    static String encrypt(String server, String email, String password) throws Exception {
        KeyGenParameterSpec.Builder spec = new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setUserAuthenticationRequired(true);
        // Allow the prompt to complete before initializing the cipher on the worker.
        if (Build.VERSION.SDK_INT >= 30) {
            spec.setUserAuthenticationParameters(30,
                    KeyProperties.AUTH_BIOMETRIC_STRONG | KeyProperties.AUTH_DEVICE_CREDENTIAL);
        } else {
            spec.setUserAuthenticationValidityDurationSeconds(30);
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
        generator.init(spec.build());
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, generator.generateKey());
        cipher.updateAAD(server.getBytes(StandardCharsets.UTF_8));
        byte[] data = new JSONArray().put(email).put(password).toString().getBytes(StandardCharsets.UTF_8);
        return Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + "."
                + Base64.encodeToString(cipher.doFinal(data), Base64.NO_WRAP);
    }

    static Mealie signIn(String server, String encrypted) throws Exception {
        JSONArray login;
        try {
            login = decrypt(server, encrypted);
        } catch (Exception error) {
            throw new java.io.IOException("Could not unlock the saved login. Enter your email and password again.", error);
        }
        return Mealie.signIn(server, login.getString(0), login.getString(1));
    }

    private static JSONArray decrypt(String server, String encrypted) throws Exception {
        String[] parts = encrypted.split("\\.", 2);
        SecretKey key = (SecretKey) store().getKey(ALIAS, null);
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, Base64.decode(parts[0], 0)));
        cipher.updateAAD(server.getBytes(StandardCharsets.UTF_8));
        byte[] data = cipher.doFinal(Base64.decode(parts[1], 0));
        return new JSONArray(new String(data, StandardCharsets.UTF_8));
    }
}
