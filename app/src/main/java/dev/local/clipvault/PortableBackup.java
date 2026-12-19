package dev.local.clipvault;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/** Versioned, authenticated backup stream. Attachment frames are processed in bounded buffers. */
final class PortableBackup {
    static final int CHUNK = 256 * 1024;
    private static final int MAX_INDEX = 64 * 1024 * 1024;
    private static final int TAG_BYTES = 16;
    private static final byte[] VERSION = {'C', 'L', 'I', 'P', 'S', 'A', 'V', 1};
    private static final int SALT_BYTES = 16;
    private static final int KDF_ITERATIONS = 600_000;

    static final class Transfer {
        private boolean cancelled;
        private boolean finishing;

        synchronized void cancel() {
            if (!finishing) cancelled = true;
        }

        synchronized void check() throws Vault.Limit {
            if (cancelled) throw new Vault.Limit("已取消備份作業。");
        }

        synchronized void finish() throws Vault.Limit {
            check();
            finishing = true;
        }
    }

    private static final class Frames {
        private final Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        private final SecretKeySpec key;
        private final byte[] header;
        private long sequence;

        Frames(char[] password, byte[] header) throws Exception {
            this.header = header;
            byte[] salt = Arrays.copyOfRange(header, VERSION.length, header.length);
            PBEKeySpec spec = new PBEKeySpec(password, salt, KDF_ITERATIONS, 256);
            try {
                byte[] derived = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                        .generateSecret(spec).getEncoded();
                try {
                    key = new SecretKeySpec(derived, "AES");
                } finally {
                    Arrays.fill(derived, (byte) 0);
                }
            } finally {
                spec.clearPassword();
            }
        }

        byte[] apply(int mode, byte[] bytes, int offset, int count) throws Exception {
            // The random salt creates a separate key for each archive. Each frame uses a unique nonce.
            byte[] nonce = ByteBuffer.allocate(12).putInt(0).putLong(sequence++).array();
            cipher.init(mode, key, new GCMParameterSpec(128, nonce));
            cipher.updateAAD(header);
            return cipher.doFinal(bytes, offset, count);
        }
    }

    static final class Writer {
        private final DataOutputStream output;
        private final Frames frames;
        private final Transfer transfer;

        Writer(OutputStream output, char[] password, Transfer transfer) throws Exception {
            this.output = new DataOutputStream(output);
            this.transfer = transfer;
            byte[] salt = new byte[SALT_BYTES];
            new SecureRandom().nextBytes(salt);
            byte[] header = Arrays.copyOf(VERSION, VERSION.length + SALT_BYTES);
            System.arraycopy(salt, 0, header, VERSION.length, SALT_BYTES);
            frames = new Frames(password, header);
            transfer.check();
            this.output.write(header);
        }

        void index(byte[] data) throws Exception {
            if (data.length == 0 || data.length > MAX_INDEX) throw new IOException("Invalid backup index size");
            output.writeInt(data.length);
            bytes(data);
        }

        void bytes(byte[] data) throws Exception {
            for (int offset = 0; offset < data.length; offset += CHUNK) {
                frame(data, offset, Math.min(CHUNK, data.length - offset));
            }
        }

        void frame(byte[] buffer, int offset, int count) throws Exception {
            transfer.check();
            output.write(frames.apply(Cipher.ENCRYPT_MODE, buffer, offset, count));
        }

        void finish() throws Exception {
            // The authenticated empty frame distinguishes a complete archive from a truncated one.
            transfer.finish();
            frame(new byte[0], 0, 0);
            output.flush();
        }
    }

    static final class Reader {
        private final DataInputStream input;
        private final Frames frames;
        private final Transfer transfer;

        Reader(InputStream input, char[] password, Transfer transfer) throws Exception {
            this.input = new DataInputStream(input);
            this.transfer = transfer;
            byte[] header = new byte[VERSION.length + SALT_BYTES];
            this.input.readFully(header);
            if (!Arrays.equals(VERSION, Arrays.copyOf(header, VERSION.length))) {
                throw new Vault.Limit("這不是剪存可讀取的備份版本。");
            }
            frames = new Frames(password, header);
        }

        byte[] index() throws Exception {
            int size = input.readInt();
            if (size <= 0 || size > MAX_INDEX) throw new IOException("Invalid backup index size");
            // Authenticate before allocating the complete index buffer.
            try (InputStream data = attachment(size)) {
                byte[] first = new byte[Math.min(size, CHUNK)];
                try {
                    DataInputStream content = new DataInputStream(data);
                    content.readFully(first);
                    byte[] index = Arrays.copyOf(first, size);
                    try {
                        content.readFully(index, first.length, size - first.length);
                        return index;
                    } catch (IOException error) {
                        Arrays.fill(index, (byte) 0);
                        throw error;
                    }
                } finally {
                    Arrays.fill(first, (byte) 0);
                }
            }
        }

        byte[] bytes(int size) throws Exception {
            try (InputStream data = attachment(size)) {
                byte[] result = new byte[size];
                try {
                    new DataInputStream(data).readFully(result);
                    return result;
                } catch (IOException error) {
                    Arrays.fill(result, (byte) 0);
                    throw error;
                }
            }
        }

        InputStream attachment(int size) {
            return new InputStream() {
                private int remaining = size;
                private byte[] plain = new byte[0];
                private int offset;

                @Override public int read() throws IOException {
                    if (!prepare()) return -1;
                    return plain[offset++] & 0xff;
                }

                @Override public int read(byte[] buffer, int start, int count) throws IOException {
                    if (count == 0) return 0;
                    if (!prepare()) return -1;
                    int copied = Math.min(count, plain.length - offset);
                    System.arraycopy(plain, offset, buffer, start, copied);
                    offset += copied;
                    return copied;
                }

                private boolean prepare() throws IOException {
                    if (offset < plain.length) return true;
                    if (remaining == 0) return false;
                    close();
                    int length = Math.min(remaining, CHUNK);
                    plain = frame(length);
                    offset = 0;
                    remaining -= length;
                    return true;
                }

                @Override public void close() {
                    Arrays.fill(plain, (byte) 0);
                }
            };
        }

        private byte[] frame(int size) throws IOException {
            transfer.check();
            byte[] encrypted = new byte[size + TAG_BYTES];
            input.readFully(encrypted);
            try {
                return frames.apply(Cipher.DECRYPT_MODE, encrypted, 0, encrypted.length);
            } catch (Exception error) {
                throw new IOException("Invalid backup authentication", error);
            }
        }

        void finish() throws Exception {
            frame(0);
            if (input.read() != -1) throw new IOException("Trailing backup data");
            transfer.finish();
        }
    }
}
