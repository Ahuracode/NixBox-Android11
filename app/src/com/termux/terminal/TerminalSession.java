package com.termux.terminal;

import android.annotation.SuppressLint;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * A terminal session: an emulator screen and the program behind it.
 * <p>
 * NixBox CLI: rewritten from Termux's TerminalSession (Apache-2.0, see NOTICE). Termux opens the pseudo terminal through a JNI
 * library; here a {@link Starter} starts a process (the static relay libnbpty.so, which owns the pseudo terminal) and the session
 * talks to it through the process's pipes. A size change is sent in-band as 0xff R1 R0 C1 C0 (UTF-8 never contains 0xff).
 * The starter runs on a thread of its own and may first print to the screen ({@link #appendLocal}), e.g. a banner and the
 * progress of starting Linux.
 */
public final class TerminalSession extends TerminalOutput {

    /** Starts the program behind the session; called once, on a background thread. Null: nothing to start (say why on the screen). */
    public interface Starter { Process start(TerminalSession session, int rows, int columns) throws IOException; }

    private static final int MSG_NEW_INPUT = 1, MSG_PROCESS_EXITED = 4, MSG_LOCAL = 5;

    public final String mHandle = UUID.randomUUID().toString();
    TerminalEmulator mEmulator;
    final ByteQueue mProcessToTerminalIOQueue = new ByteQueue(64 * 1024);
    final ByteQueue mTerminalToProcessIOQueue = new ByteQueue(16 * 1024);
    private final byte[] mUtf8InputBuffer = new byte[5];
    TerminalSessionClient mClient;
    private volatile Process mProcess;
    private volatile boolean mRunning, mStarted;
    private int mShellExitStatus;
    public String mSessionName;
    final Handler mMainThreadHandler = new MainThreadHandler();
    private final Starter mStarter;
    private final Integer mTranscriptRows;
    private static final String LOG_TAG = "TerminalSession";

    public TerminalSession(Starter starter, Integer transcriptRows, TerminalSessionClient client) {
        this.mStarter = starter; this.mTranscriptRows = transcriptRows; this.mClient = client;
    }

    public void updateTerminalSessionClient(TerminalSessionClient client) {
        mClient = client;
        if (mEmulator != null) mEmulator.updateTerminalSessionClient(client);
    }

    /** Inform the attached pty of the new size and reflow or initialize the emulator. */
    public void updateSize(int columns, int rows) {
        if (mEmulator == null) {
            initializeEmulator(columns, rows);
        } else {
            if (mRunning) mTerminalToProcessIOQueue.write(sizeFrame(rows, columns), 0, 5);
            mEmulator.resize(columns, rows);
        }
    }

    private static byte[] sizeFrame(int rows, int columns) {
        return new byte[] { (byte) 0xff, (byte) (rows >> 8), (byte) rows, (byte) (columns >> 8), (byte) columns };
    }

    /** The terminal title as set through escape sequences or null if none set. */
    public String getTitle() { return (mEmulator == null) ? null : mEmulator.getTitle(); }

    /** Text from the app itself (not from the program), e.g. a banner. Safe from any thread. */
    public void appendLocal(String text) {
        mMainThreadHandler.sendMessage(mMainThreadHandler.obtainMessage(MSG_LOCAL, text.getBytes(StandardCharsets.UTF_8)));
    }

    public void initializeEmulator(int columns, int rows) {
        mEmulator = new TerminalEmulator(this, columns, rows, mTranscriptRows, mClient);
        mRunning = true;
        new Thread("TermSessionStarter") {
            @Override public void run() {
                Process p = null; String why = null;
                try { p = mStarter.start(TerminalSession.this, mEmulator.mRows, mEmulator.mColumns); }
                catch (IOException | RuntimeException e) { why = e.getMessage(); Logger.logStackTraceWithMessage(mClient, LOG_TAG, "start", e instanceof Exception ? (Exception) e : null); }
                if (p == null) {
                    if (why != null) appendLocal("\r\n\u001b[31mCould not start: " + why + "\u001b[0m\r\n");
                    mMainThreadHandler.sendMessage(mMainThreadHandler.obtainMessage(MSG_PROCESS_EXITED, 127));
                    return;
                }
                mProcess = p; mStarted = true;
                // the size may have changed while Linux was starting
                TerminalEmulator e = mEmulator; if (e != null) mTerminalToProcessIOQueue.write(sizeFrame(e.mRows, e.mColumns), 0, 5);
                final Process proc = p;
                new Thread("TermSessionInputReader") {
                    @Override public void run() {
                        try (InputStream termIn = proc.getInputStream()) {
                            final byte[] buffer = new byte[16384];
                            while (true) {
                                int read = termIn.read(buffer);
                                if (read == -1) return;
                                if (!mProcessToTerminalIOQueue.write(buffer, 0, read)) return;
                                mMainThreadHandler.sendEmptyMessage(MSG_NEW_INPUT);
                            }
                        } catch (Exception ignored) { }
                    }
                }.start();
                new Thread("TermSessionOutputWriter") {
                    @Override public void run() {
                        final byte[] buffer = new byte[4096];
                        try (OutputStream termOut = proc.getOutputStream()) {
                            while (true) {
                                int n = mTerminalToProcessIOQueue.read(buffer, true);
                                if (n == -1) return;
                                termOut.write(buffer, 0, n); termOut.flush();
                            }
                        } catch (IOException ignored) { }
                    }
                }.start();
                int code;
                try { code = proc.waitFor(); } catch (InterruptedException ie) { code = -1; }
                mMainThreadHandler.sendMessage(mMainThreadHandler.obtainMessage(MSG_PROCESS_EXITED, code));
            }
        }.start();
    }

    /** Write data to the shell process. */
    @Override
    public void write(byte[] data, int offset, int count) {
        if (mRunning) mTerminalToProcessIOQueue.write(data, offset, count);
    }

    /** Write the Unicode code point to the terminal encoded in UTF-8. */
    public void writeCodePoint(boolean prependEscape, int codePoint) {
        if (codePoint > 1114111 || (codePoint >= 0xD800 && codePoint <= 0xDFFF)) {
            throw new IllegalArgumentException("Invalid code point: " + codePoint);
        }
        int bufferPosition = 0;
        if (prependEscape) mUtf8InputBuffer[bufferPosition++] = 27;
        if (codePoint <= 0b1111111) {
            mUtf8InputBuffer[bufferPosition++] = (byte) codePoint;
        } else if (codePoint <= 0b11111111111) {
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b11000000 | (codePoint >> 6));
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | (codePoint & 0b111111));
        } else if (codePoint <= 0b1111111111111111) {
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b11100000 | (codePoint >> 12));
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | ((codePoint >> 6) & 0b111111));
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | (codePoint & 0b111111));
        } else {
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b11110000 | (codePoint >> 18));
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | ((codePoint >> 12) & 0b111111));
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | ((codePoint >> 6) & 0b111111));
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | (codePoint & 0b111111));
        }
        write(mUtf8InputBuffer, 0, bufferPosition);
    }

    public TerminalEmulator getEmulator() { return mEmulator; }

    /** Notify the client that the screen has changed. */
    protected void notifyScreenUpdate() { mClient.onTextChanged(this); }

    /** Reset state for terminal emulator state. */
    public void reset() { mEmulator.reset(); notifyScreenUpdate(); }

    /** Ends the program: closing its input makes the relay hang up the terminal (SIGHUP to the shell); then it is killed. */
    public void finishIfRunning() {
        if (!isRunning()) return;
        mTerminalToProcessIOQueue.close();
        final Process p = mProcess;
        if (p != null) mMainThreadHandler.postDelayed(() -> { if (isRunning()) p.destroy(); }, 1500);
    }

    /** Cleanup resources when the process exits. */
    void cleanupResources(int exitStatus) {
        synchronized (this) { mRunning = false; mShellExitStatus = exitStatus; }
        mTerminalToProcessIOQueue.close();
        mProcessToTerminalIOQueue.close();
    }

    @Override public void titleChanged(String oldTitle, String newTitle) { mClient.onTitleChanged(this); }

    public synchronized boolean isRunning() { return mRunning; }

    /** Whether the program behind it has been started (Linux was ready). */
    public boolean isStarted() { return mStarted; }

    /** Only valid if not {@link #isRunning()}. */
    public synchronized int getExitStatus() { return mShellExitStatus; }

    @Override public void onCopyTextToClipboard(String text) { mClient.onCopyTextToClipboard(this, text); }
    @Override public void onPasteTextFromClipboard() { mClient.onPasteTextFromClipboard(this); }
    @Override public void onBell() { mClient.onBell(this); }
    @Override public void onColorsChanged() { mClient.onColorsChanged(this); }

    @SuppressLint("HandlerLeak")
    class MainThreadHandler extends Handler {
        final byte[] mReceiveBuffer = new byte[16 * 1024];
        MainThreadHandler() { super(Looper.getMainLooper()); }

        @Override
        public void handleMessage(Message msg) {
            if (msg.what == MSG_LOCAL) {
                byte[] b = (byte[]) msg.obj; if (mEmulator != null) { mEmulator.append(b, b.length); notifyScreenUpdate(); } return;
            }
            int bytesRead;
            while ((bytesRead = mProcessToTerminalIOQueue.read(mReceiveBuffer, false)) > 0) {
                mEmulator.append(mReceiveBuffer, bytesRead);
                notifyScreenUpdate();
            }
            if (msg.what == MSG_PROCESS_EXITED) {
                int exitCode = (Integer) msg.obj;
                cleanupResources(exitCode);
                String exitDescription = "\r\n[Process completed";
                if (exitCode > 128 && exitCode < 160) exitDescription += " (signal " + (exitCode - 128) + ")";
                else if (exitCode != 0) exitDescription += " (code " + exitCode + ")";
                exitDescription += " - press Enter]";
                byte[] bytesToWrite = exitDescription.getBytes(StandardCharsets.UTF_8);
                mEmulator.append(bytesToWrite, bytesToWrite.length);
                notifyScreenUpdate();
                mClient.onSessionFinished(TerminalSession.this);
            }
        }
    }
}
