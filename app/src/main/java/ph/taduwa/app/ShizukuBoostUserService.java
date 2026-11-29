package ph.taduwa.app;

import android.content.Context;
import android.os.RemoteException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Shizuku UserService running in a separate privileged process (shell UID 2000 or root UID 0).
 * Accepts explicit argv arrays only (never shell-interpolated strings).
 */
public class ShizukuBoostUserService extends IShizukuBoostService.Stub {

    private static final int MAX_OUTPUT_CHARS = 16384;
    private static final int MIN_TIMEOUT_SECONDS = 2;
    private static final int MAX_TIMEOUT_SECONDS = 120;

    public ShizukuBoostUserService() {
    }

    @SuppressWarnings("unused")
    public ShizukuBoostUserService(Context context) {
    }

    @Override
    public void destroy() throws RemoteException {
        System.exit(0);
    }

    @Override
    public int getUid() throws RemoteException {
        return android.os.Process.myUid();
    }

    @Override
    public String runCommand(String[] argv, int timeoutSeconds) throws RemoteException {
        if (argv == null || argv.length == 0) {
            return "EXIT=-1\nEmpty command";
        }
        for (String arg : argv) {
            if (arg == null) {
                return "EXIT=-1\nNull command argument";
            }
        }
        if (!GameBoostCommands.isAllowedExecutable(argv[0])) {
            return "EXIT=-5\nDisallowed command: " + argv[0];
        }
        int clampedTimeout = Math.max(MIN_TIMEOUT_SECONDS, Math.min(MAX_TIMEOUT_SECONDS, timeoutSeconds));

        Process process = null;
        try {
            process = new ProcessBuilder(argv)
                    .redirectErrorStream(true)
                    .start();

            StringBuilder output = new StringBuilder();
            Process started = process;
            Thread readerThread = new Thread(() -> readStreamBounded(started, output), "taduwa-shizuku-io");
            readerThread.start();

            boolean finished = process.waitFor(clampedTimeout, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                readerThread.join(1000);
                return "EXIT=-2\nCommand timed out after " + clampedTimeout + "s\n" + output;
            }
            readerThread.join(1000);
            int code = process.exitValue();
            return "EXIT=" + code + "\n" + output;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (process != null) {
                process.destroyForcibly();
            }
            return "EXIT=-3\nInterrupted";
        } catch (IOException e) {
            return "EXIT=-4\n" + e.getMessage();
        }
    }

    private static void readStreamBounded(Process process, StringBuilder output) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            char[] buf = new char[1024];
            int n;
            while ((n = reader.read(buf)) != -1) {
                int remaining = MAX_OUTPUT_CHARS - output.length();
                if (remaining > 0) {
                    output.append(buf, 0, Math.min(n, remaining));
                }
            }
        } catch (IOException ignored) {
        }
    }
}
