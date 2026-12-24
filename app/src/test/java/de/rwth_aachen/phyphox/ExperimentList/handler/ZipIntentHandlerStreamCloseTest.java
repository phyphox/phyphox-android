package de.rwth_aachen.phyphox.ExperimentList.handler;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class ZipIntentHandlerStreamCloseTest {

    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    private static byte[] buildZip(String entryName, byte[] content) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            zos.putNextEntry(new ZipEntry(entryName));
            zos.write(content);
            zos.closeEntry();
        }
        return baos.toByteArray();
    }

    private static InputStream trackingStream(byte[] bytes, AtomicBoolean closed) {
        return new FilterInputStream(new ByteArrayInputStream(bytes)) {
            @Override
            public void close() throws IOException {
                closed.set(true);
                super.close();
            }
        };
    }

    @Test
    public void closesStreamAndExtractsExperimentOnValidArchive() throws IOException {
        byte[] zipBytes = buildZip("demo.phyphox", "<phyphox/>".getBytes(StandardCharsets.UTF_8));
        AtomicBoolean closed = new AtomicBoolean(false);
        File tempDir = new File(temporaryFolder.getRoot(), "temp_zip");

        String error = ZipIntentHandler.extractZipStream(trackingStream(zipBytes, closed), tempDir);

        assertEquals("", error);
        assertTrue("Input stream must be closed after normal extraction", closed.get());
        File extracted = new File(tempDir, "demo.phyphox");
        assertTrue(extracted.isFile());
        assertEquals("<phyphox/>", new String(Files.readAllBytes(extracted.toPath()), StandardCharsets.UTF_8));
    }

    @Test
    public void closesStreamOnPathTraversalRejection() throws IOException {
        byte[] zipBytes = buildZip("../escape.phyphox", "<phyphox/>".getBytes(StandardCharsets.UTF_8));
        AtomicBoolean closed = new AtomicBoolean(false);
        File tempDir = new File(temporaryFolder.getRoot(), "temp_zip");

        String error = ZipIntentHandler.extractZipStream(trackingStream(zipBytes, closed), tempDir);

        assertTrue("Expected security exception message", error.startsWith("Security exception:"));
        assertTrue("Input stream must be closed on early path-traversal return", closed.get());
    }

    @Test
    public void closesStreamWhenArchiveReadFailsMidEntry() throws IOException {
        byte[] zipBytes = buildZip("broken.phyphox", "payload-that-will-fail-mid-read".getBytes(StandardCharsets.UTF_8));
        AtomicBoolean closed = new AtomicBoolean(false);
        InputStream failing = new FilterInputStream(new ByteArrayInputStream(zipBytes)) {
            private int readCount = 0;

            @Override
            public boolean markSupported() {
                return false;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                if (++readCount > 1) {
                    throw new IOException("simulated read failure");
                }
                return super.read(b, off, Math.min(len, 16));
            }

            @Override
            public void close() throws IOException {
                closed.set(true);
                super.close();
            }
        };
        File tempDir = new File(temporaryFolder.getRoot(), "temp_zip");

        try {
            ZipIntentHandler.extractZipStream(failing, tempDir);
            fail("Expected IOException from simulated read failure");
        } catch (IOException expected) {
            assertTrue("Input stream must be closed when extraction throws IOException", closed.get());
        }
    }
}
