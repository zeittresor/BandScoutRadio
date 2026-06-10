package com.zeittresor.bandscoutradio;

import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import java.io.Closeable;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.OutputStream;

public class DvbLivePipePlayer implements Closeable {
    private ParcelFileDescriptor readSide;
    private ParcelFileDescriptor writeSide;
    private Thread feederThread;
    private volatile boolean running;
    private volatile long bytesForwarded;
    private volatile String lastError = "";

    public synchronized FileDescriptor start(String sourcePath) throws IOException {
        close();
        if (sourcePath == null || sourcePath.trim().isEmpty()) throw new IOException("No DVB DVR source path.");
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        readSide = pipe[0];
        writeSide = pipe[1];
        running = true;
        bytesForwarded = 0;
        lastError = "";
        feederThread = new Thread(() -> feedLoop(sourcePath), "BandScout-DVB-live-pipe");
        feederThread.setDaemon(true);
        feederThread.start();
        return readSide.getFileDescriptor();
    }

    private void feedLoop(String sourcePath) {
        FileDescriptor inputFd = null;
        OutputStream out = null;
        try {
            inputFd = Os.open(sourcePath, OsConstants.O_RDONLY | OsConstants.O_NONBLOCK, 0);
            out = new ParcelFileDescriptor.AutoCloseOutputStream(writeSide);
            byte[] buf = new byte[188 * 512];
            while (running) {
                int r;
                try {
                    r = Os.read(inputFd, buf, 0, buf.length);
                } catch (ErrnoException e) {
                    if (e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR) {
                        sleepQuietly(20);
                        continue;
                    }
                    throw e;
                }
                if (r > 0) {
                    out.write(buf, 0, r);
                    bytesForwarded += r;
                } else {
                    sleepQuietly(20);
                }
            }
        } catch (Throwable t) {
            lastError = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        } finally {
            running = false;
            closeQuietly(out);
            if (inputFd != null) {
                try { Os.close(inputFd); } catch (Throwable ignored) {}
            }
        }
    }

    private void sleepQuietly(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    public long getBytesForwarded() { return bytesForwarded; }
    public String getLastError() { return lastError; }

    @Override public synchronized void close() {
        running = false;
        closeQuietly(writeSide);
        closeQuietly(readSide);
        writeSide = null;
        readSide = null;
        if (feederThread != null) feederThread.interrupt();
        feederThread = null;
    }

    private void closeQuietly(Object o) {
        try {
            if (o instanceof Closeable) ((Closeable) o).close();
        } catch (Throwable ignored) {}
    }
}
