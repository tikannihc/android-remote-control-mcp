package com.cloudflared;

import android.content.Context;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class CloudflaredPackagingSmokeTest {
    private File cloudflaredBinary() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        return new File(context.getApplicationInfo().nativeLibraryDir, "libcloudflared.so");
    }

    @Test
    public void binaryIsPackagedInNativeLibraryDirAndExecutable() {
        File binary = cloudflaredBinary();
        assertTrue("Cloudflared binary is missing: " + binary, binary.isFile());
        assertTrue("Cloudflared binary is not executable: " + binary, binary.canExecute());
    }

    @Test
    public void packagedBinaryRunsVersionWithoutStartingTunnel() throws Exception {
        File binary = cloudflaredBinary();
        assertTrue("Cloudflared binary is missing: " + binary, binary.isFile());
        assertTrue("Cloudflared binary is not executable: " + binary, binary.canExecute());
        Process process = new ProcessBuilder(binary.getAbsolutePath(), "version")
                .redirectErrorStream(true).start();
        boolean finished = process.waitFor(15, TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
            fail("Cloudflared version command timed out.");
        }
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals("Cloudflared version command failed: " + output, 0, process.exitValue());
        assertFalse("Cloudflared version output was empty.", output.trim().isEmpty());
    }
}
