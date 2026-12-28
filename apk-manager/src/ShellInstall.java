package com.yinyangeq.apkmanager;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Shizuku starts this class with Android's shell access. It passes one APK to Android's package command.
 * The pipe is made here because Android does not let the shell read App Manager's private files.
 */
public final class ShellInstall extends Binder {
    static final String NAME = "com.yinyangeq.apkmanager.ShellInstall";
    static final int OPEN = IBinder.FIRST_CALL_TRANSACTION, FINISH = OPEN + 1;
    /** Shizuku sends this when the service is no longer needed. */
    private static final int DESTROY = 16777115;
    private static final int WAIT_MINUTES = 5;
    private Process process;

    public ShellInstall() {
        attachInterface(null, NAME);
    }

    @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == DESTROY) {
            if (process != null) process.destroy();
            System.exit(0);
        }
        if (code != OPEN && code != FINISH) return super.onTransact(code, data, reply, flags);
        data.enforceInterface(NAME);
        try {
            if (code == OPEN) {
                ParcelFileDescriptor input = open(data.readLong(), data.readInt());
                reply.writeNoException();
                input.writeToParcel(reply, android.os.Parcelable.PARCELABLE_WRITE_RETURN_VALUE);
            } else {
                String result = finish();
                reply.writeNoException();
                reply.writeString(result);
            }
        } catch (Exception e) {
            reply.setDataSize(0);
            reply.writeException(new IllegalStateException(String.valueOf(e.getMessage())));
        }
        return true;
    }

    private ParcelFileDescriptor open(long size, int user) throws IOException {
        if (process != null || size < 1 || user < 0) throw new IOException("Unexpected request");
        process = new ProcessBuilder("cmd", "package", "install", "-r", "--user", String.valueOf(user),
            "-S", String.valueOf(size)).redirectErrorStream(true).start();
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        Thread copy = new Thread(() -> {
            try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pipe[0]);
                 OutputStream out = process.getOutputStream()) {
                byte[] buffer = new byte[65536];
                int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            } catch (IOException ended) {
                // The package command reports why it stopped reading.
            }
        });
        copy.start();
        return pipe[1];
    }

    private String finish() throws Exception {
        if (process == null) throw new IOException("Unexpected request");
        if (!process.waitFor(WAIT_MINUTES, TimeUnit.MINUTES)) {
            process.destroy();
            throw new IOException("No answer from Android");
        }
        ByteArrayOutputStream text = new ByteArrayOutputStream();
        InputStream in = process.getInputStream();
        byte[] buffer = new byte[4096];
        int n;
        while (text.size() < 16384 && (n = in.read(buffer)) != -1) text.write(buffer, 0, n);
        return new String(text.toByteArray(), StandardCharsets.UTF_8);
    }
}
