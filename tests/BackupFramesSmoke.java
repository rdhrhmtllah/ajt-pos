package id.ajtelektronik.pos;

import java.io.*;
import java.nio.file.*;
import java.util.Arrays;
import javax.crypto.spec.SecretKeySpec;

public final class BackupFramesSmoke {
    public static void main(String[] args) throws Exception {
        Path file = Files.createTempFile(Paths.get(args[0]), "fixture-", ".ajt");
        SecretKeySpec key = new SecretKeySpec(new byte[32], "AES");
        byte[] prefix = {1,2,3,4};
        byte[] payload = new byte[240];
        try {
            try (DataOutputStream out = new DataOutputStream(BackupFrames.encrypt(Files.newOutputStream(file), key, prefix))) {
                for (int i = 0; i < 200000; i++) {
                    out.writeInt(i);
                    out.write(payload);
                }
            }
            try (DataInputStream in = new DataInputStream(BackupFrames.decrypt(Files.newInputStream(file), key, prefix))) {
                byte[] actual = new byte[payload.length];
                for (int i = 0; i < 200000; i++) {
                    if (in.readInt() != i) throw new AssertionError("Urutan salah");
                    in.readFully(actual);
                    if (!Arrays.equals(actual, payload)) throw new AssertionError("Isi salah");
                }
                if (in.read() != -1) throw new AssertionError("Ada data tambahan");
            }
            System.out.println("200000 records verified, " + Files.size(file) + " bytes encrypted");
            try (RandomAccessFile edit = new RandomAccessFile(file.toFile(), "rw")) {
                edit.seek(200);
                int value = edit.read();
                edit.seek(200);
                edit.write(value ^ 1);
            }
            try (InputStream damaged = BackupFrames.decrypt(Files.newInputStream(file), key, prefix)) {
                damaged.read();
                throw new AssertionError("Blok rusak diterima");
            } catch (IOException expected) { System.out.println("Corrupted frame rejected"); }
        } finally { Files.deleteIfExists(file); }
    }
}

