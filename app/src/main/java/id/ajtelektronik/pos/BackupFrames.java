package id.ajtelektronik.pos;

import java.io.*;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Each authenticated record has its own nonce. An authenticated empty record terminates the archive. */
final class BackupFrames {
    private static final int SIZE = 64 * 1024;

    private static byte[] transform(int mode, SecretKey key, byte[] prefix, long sequence,
                                    byte[] data, int length) throws IOException {
        byte[] nonce = ByteBuffer.allocate(12).put(prefix).putLong(sequence).array();
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(128, nonce));
            cipher.updateAAD(new byte[] {'A','J','T','P','O','S','0','3'});
            return cipher.doFinal(data, 0, length);
        } catch (GeneralSecurityException failure) {
            throw new IOException("Sandi salah atau cadangan rusak.", failure);
        }
    }

    static OutputStream encrypt(OutputStream target, SecretKey key, byte[] prefix) {
        return new OutputStream() {
            final DataOutputStream out = new DataOutputStream(target);
            final byte[] buffer = new byte[SIZE];
            int count;
            long sequence;
            boolean closed;

            private void emit() throws IOException {
                byte[] encrypted = transform(Cipher.ENCRYPT_MODE, key, prefix, sequence++, buffer, count);
                out.writeInt(encrypted.length);
                out.write(encrypted);
                count = 0;
            }
            @Override public void write(int value) throws IOException {
                buffer[count++] = (byte)value;
                if (count == SIZE) emit();
            }
            @Override public void write(byte[] input, int offset, int length) throws IOException {
                while (length > 0) {
                    int n = Math.min(length, SIZE - count);
                    System.arraycopy(input, offset, buffer, count, n);
                    offset += n;
                    count += n;
                    length -= n;
                    if (count == SIZE) emit();
                }
            }
            @Override public void close() throws IOException {
                if (closed) return;
                closed = true;
                try {
                    if (count != 0) emit();
                    emit();
                } finally { out.close(); }
            }
        };
    }

    static InputStream decrypt(InputStream source, SecretKey key, byte[] prefix) {
        return new InputStream() {
            final DataInputStream in = new DataInputStream(source);
            byte[] buffer = new byte[0];
            int offset;
            long sequence;
            boolean finished;
            private boolean refill() throws IOException {
                if (offset < buffer.length) return true;
                if (finished) return false;
                int n = in.readInt();
                if (n < 16 || n > SIZE + 16) throw new IOException("Ukuran blok cadangan rusak.");
                byte[] ciphertext = new byte[n];
                in.readFully(ciphertext);
                buffer = transform(Cipher.DECRYPT_MODE, key, prefix, sequence++, ciphertext, n);
                offset = 0;
                if (buffer.length == 0) {
                    if (in.read() != -1) throw new IOException("Isi tambahan setelah akhir cadangan.");
                    finished = true;
                }
                return !finished;
            }
            @Override public int read() throws IOException {
                return refill() ? buffer[offset++] & 255 : -1;
            }
            @Override public int read(byte[] output, int start, int length) throws IOException {
                if (length == 0) return 0;
                if (!refill()) return -1;
                int n = Math.min(length, buffer.length - offset);
                System.arraycopy(buffer, offset, output, start, n);
                offset += n;
                return n;
            }
            @Override public void close() throws IOException { in.close(); }
        };
    }

    private BackupFrames() {}
}

