package dev.local.clipvault;

import android.media.MediaDataSource;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Independently authenticated records allow seeking without plaintext files or whole-file allocations. */
final class EncryptedMedia {
    private static final int CHUNK = 256 * 1024;
    private static final int NONCE = 12;
    private static final int TAG = 16;

    private EncryptedMedia() {}

    static int write(File file, InputStream input, SecretKey key, String id, int limit) throws Exception {
        byte[] plain = new byte[CHUNK];
        int total = 0;
        try (FileOutputStream output = new FileOutputStream(file)) {
            while (true) {
                int count = 0;
                while (count < CHUNK) {
                    int read = input.read(plain, count, CHUNK - count);
                    if (read < 0) break;
                    if (read == 0) throw new IOException("Attachment stream did not advance");
                    count += read;
                    if (count > limit - total) throw new Vault.Limit("影音附件超過 100 MiB。");
                }
                if (count == 0) break;
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE, key);
                byte[] nonce = cipher.getIV();
                if (nonce.length != NONCE) throw new IOException("Invalid media nonce");
                cipher.updateAAD(record(id, total / CHUNK));
                output.write(nonce);
                output.write(cipher.doFinal(plain, 0, count));
                total += count;
                if (count < CHUNK) break;
            }
            output.getFD().sync();
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
        if (total == 0) throw new Vault.Limit("附件是空的。");
        return total;
    }

    static void inspect(Reader reader, boolean video) throws Vault.Limit {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(reader);
            boolean audio = false;
            for (int track = 0; track < extractor.getTrackCount(); track++) {
                String mime = extractor.getTrackFormat(track).getString(MediaFormat.KEY_MIME);
                if (mime == null) continue;
                if (video && mime.startsWith("video/")) return;
                if (!video && mime.startsWith("video/")) {
                    audio = false;
                    break;
                }
                if (mime.startsWith("audio/")) audio = true;
            }
            if (!video && audio) return;
        } catch (IOException | RuntimeException ignored) {
            // Report corrupt or unreadable containers as unsupported media.
        } finally {
            extractor.release();
        }
        throw new Vault.Limit("無法讀取這個影音檔案格式。");
    }

    static boolean same(Reader left, Reader right) throws IOException {
        if (left.getSize() != right.getSize()) return false;
        for (long position = 0; position < left.getSize(); position += CHUNK) {
            if (!Arrays.equals(left.chunk(position / CHUNK), right.chunk(position / CHUNK))) return false;
        }
        return true;
    }

    private static byte[] record(String id, long index) {
        return (id + ":media.v1:" + index).getBytes(StandardCharsets.UTF_8);
    }

    static final class Reader extends MediaDataSource {
        private final RandomAccessFile file;
        private final SecretKey key;
        private final String id;
        private final int length;
        private final byte[] sealed = new byte[CHUNK + NONCE + TAG];
        private long cachedIndex = -1;
        private byte[] cached;
        private boolean closed;

        Reader(File source, SecretKey key, String id, int length) throws IOException {
            if (length <= 0 || length > Vault.MAX_AV_ATTACHMENT) throw new IOException("Invalid media length");
            this.key = key;
            this.id = id;
            this.length = length;
            file = new RandomAccessFile(source, "r");
            long chunks = (length + (long) CHUNK - 1) / CHUNK;
            if (file.length() != length + chunks * (NONCE + TAG)) {
                file.close();
                throw new IOException("Invalid media file");
            }
        }

        @Override public long getSize() { return length; }

        @Override public synchronized int readAt(long position, byte[] output, int offset, int size)
                throws IOException {
            if (closed || position < 0) throw new IOException("Media unavailable");
            if (size == 0) return 0;
            if (position >= length) return -1;
            int count = (int) Math.min(size, length - position);
            int copied = 0;
            while (copied < count) {
                long current = position + copied;
                byte[] plain = chunk(current / CHUNK);
                int start = (int) (current % CHUNK);
                int available = Math.min(count - copied, plain.length - start);
                System.arraycopy(plain, start, output, offset + copied, available);
                copied += available;
            }
            return count;
        }

        private byte[] chunk(long index) throws IOException {
            if (cachedIndex == index) return cached;
            int bytes = (int) Math.min(CHUNK, length - index * CHUNK);
            file.seek(index * (CHUNK + NONCE + TAG));
            file.readFully(sealed, 0, NONCE + bytes + TAG);
            try {
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG * 8, sealed, 0, NONCE));
                cipher.updateAAD(record(id, index));
                byte[] next = cipher.doFinal(sealed, NONCE, bytes + TAG);
                if (cached != null) Arrays.fill(cached, (byte) 0);
                cached = next;
                cachedIndex = index;
                return cached;
            } catch (GeneralSecurityException error) {
                throw new IOException("Unable to authenticate media", error);
            }
        }

        @Override public synchronized void close() throws IOException {
            if (closed) return;
            closed = true;
            if (cached != null) Arrays.fill(cached, (byte) 0);
            cached = null;
            cachedIndex = -1;
            file.close();
        }
    }
}
