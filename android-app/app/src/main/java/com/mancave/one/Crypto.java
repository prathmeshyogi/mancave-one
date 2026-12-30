package com.mancave.one;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Everything is locked with AES-256-GCM. A random data key does the work; the phone's key hardware locks that data key,
 * so the files are useless on any other device. The vault has its own pair, and its hardware key only works right after
 * a fingerprint or the phone's PIN.
 */
final class Crypto {
  static final SecureRandom RANDOM = new SecureRandom();
  private static final int IV = 12, TAG = 128;
  private Crypto() {}

  static byte[] random(int n) { byte[] b = new byte[n]; RANDOM.nextBytes(b); return b; }

  /** iv + locked bytes. The label ties a value to its place, so one row can not be swapped for another. */
  static byte[] seal(byte[] key, byte[] plain, String label) throws GeneralSecurityException {
    byte[] iv = random(IV);
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG, iv));
    c.updateAAD(label.getBytes(StandardCharsets.UTF_8));
    byte[] body = c.doFinal(plain), out = Arrays.copyOf(iv, IV + body.length);
    System.arraycopy(body, 0, out, IV, body.length);
    return out;
  }

  static byte[] open(byte[] key, byte[] sealed, String label) throws GeneralSecurityException {
    if (sealed == null || sealed.length < IV + 16) throw new GeneralSecurityException("too short");
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG, sealed, 0, IV));
    c.updateAAD(label.getBytes(StandardCharsets.UTF_8));
    return c.doFinal(sealed, IV, sealed.length - IV);
  }

  /* ---- keys held by the phone's hardware ---- */

  private static SecretKey hardwareKey(String name, boolean ask, boolean mayCreate) throws GeneralSecurityException, IOException {
    KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
    ks.load(null);
    SecretKey k = (SecretKey) ks.getKey(name, null);
    if (k != null) return k;
    if (!mayCreate) throw new KeyPermanentlyInvalidatedException("the phone no longer has the key");
    KeyGenParameterSpec.Builder b = new KeyGenParameterSpec.Builder(name, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
        .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE);
    if (ask) b.setUserAuthenticationRequired(true)
        .setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG | KeyProperties.AUTH_DEVICE_CREDENTIAL);
    KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
    g.init(b.build());
    return g.generateKey();
  }

  /** A cipher that locks (no file yet) or unlocks (file exists) a data key. For the vault it needs a fingerprint before use. */
  static Cipher keyCipher(String name, File file, boolean ask) throws GeneralSecurityException, IOException {
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    if (file.exists()) {
      byte[] f = Files.readAllBytes(file.toPath());
      c.init(Cipher.DECRYPT_MODE, hardwareKey(name, ask, false), new GCMParameterSpec(TAG, f, 0, IV));
    } else c.init(Cipher.ENCRYPT_MODE, hardwareKey(name, ask, true));
    return c;
  }

  /** Only for a key the phone has already lost (its lock was removed). The old file is kept aside and a new key can be made. */
  static void replaceLostKey(String name, File file) throws GeneralSecurityException, IOException {
    if (file.exists()) Files.move(file.toPath(), new File(file.getPath() + ".lost-" + System.currentTimeMillis()).toPath());
    KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
    ks.load(null);
    ks.deleteEntry(name);
  }

  /** For a vault key that is already known: a fresh hardware key, so the fingerprint can open it again. It locks only after a fingerprint too. */
  static Cipher freshCipher(String name) throws GeneralSecurityException, IOException {
    drop(name); Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, hardwareKey(name, true, true)); return c;
  }
  static void lockIn(Cipher c, byte[] key, File file) throws GeneralSecurityException, IOException {
    byte[] body = c.doFinal(key), out = Arrays.copyOf(c.getIV(), IV + body.length); System.arraycopy(body, 0, out, IV, body.length); Store.writeSafely(file, out);
  }
  static void drop(String name) throws GeneralSecurityException, IOException { KeyStore ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null); ks.deleteEntry(name); }
  static boolean has(String name) throws GeneralSecurityException, IOException { KeyStore ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null); return ks.getKey(name, null) != null; }

  /** The hardware's part in the dial numbers (Dial). It asks for nothing and never leaves the chip; the safest chip the phone has, else the ordinary one. */
  static SecretKey numbersKey(String name, boolean mayCreate) throws GeneralSecurityException, IOException {
    KeyStore ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null); SecretKey k = (SecretKey) ks.getKey(name, null);
    if (k != null) return k;
    if (!mayCreate) throw new GeneralSecurityException("the phone no longer has the key");
    try { return numbersKeyIn(name, true); } catch (java.security.ProviderException e) { return numbersKeyIn(name, false); }
  }
  private static SecretKey numbersKeyIn(String name, boolean strong) throws GeneralSecurityException {
    KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore");
    g.init(new KeyGenParameterSpec.Builder(name, KeyProperties.PURPOSE_SIGN).setKeySize(256).setIsStrongBoxBacked(strong).build()); return g.generateKey();
  }

  static byte[] dataKey(Cipher c, File file) throws GeneralSecurityException, IOException {
    if (file.exists()) {
      byte[] f = Files.readAllBytes(file.toPath());
      return c.doFinal(f, IV, f.length - IV);
    }
    byte[] key = random(32), body = c.doFinal(key), out = Arrays.copyOf(c.getIV(), IV + body.length);
    System.arraycopy(body, 0, out, IV, body.length);
    Store.writeSafely(file, out);
    return key;
  }

  /** A few secret bytes kept on this phone only, locked by a hardware key of their own that asks for nothing. For work done while the app is closed. */
  static void keep(String name, File file, byte[] plain) throws GeneralSecurityException, IOException {
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, hardwareKey(name, false, true));
    byte[] body = c.doFinal(plain), out = Arrays.copyOf(c.getIV(), IV + body.length); System.arraycopy(body, 0, out, IV, body.length);
    Store.writeSafely(file, out);
  }
  static byte[] kept(String name, File file) throws GeneralSecurityException, IOException {
    if (!file.exists()) throw new IOException("nothing kept");
    return dataKey(keyCipher(name, file, false), file);
  }
  static void forget(String name, File file) throws GeneralSecurityException, IOException {
    Files.deleteIfExists(file.toPath()); KeyStore ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null); ks.deleteEntry(name);
  }

  static byte[] appKey(File dir) throws GeneralSecurityException, IOException {
    File f = new File(dir, "app.key");
    return dataKey(keyCipher("mancave.app", f, false), f);
  }
}