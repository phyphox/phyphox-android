package de.rwth_aachen.phyphox.ExperimentList.handler;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicBoolean;

public class CopyIntentHandlerStreamCloseTest {

    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void closesStreamAndCopiesContentOnSuccess() throws IOException {
        byte[] payload = "<phyphox><title>Demo</title></phyphox>".getBytes(StandardCharsets.UTF_8);
        AtomicBoolean closed = new AtomicBoolean(false);
        InputStream stream = new FilterInputStream(new ByteArrayInputStream(payload)) {
            @Override
            public void close() throws IOException {
                closed.set(true);
                super.close();
            }
        };
        File destination = new File(temporaryFolder.getRoot(), "copied.phyphox");

        CopyIntentHandler.copyStreamToFile(stream, destination);

        assertTrue("Input stream must be closed after copy completes", closed.get());
        assertEquals(
                "<phyphox><title>Demo</title></phyphox>",
                new String(Files.readAllBytes(destination.toPath()), StandardCharsets.UTF_8)
        );
    }

    @Test
    public void closesStreamWhenReadThrowsIOException() throws IOException {
        byte[] payload = "partial-payload-before-failure".getBytes(StandardCharsets.UTF_8);
        AtomicBoolean closed = new AtomicBoolean(false);
        InputStream failing = new FilterInputStream(new ByteArrayInputStream(payload)) {
            private int readCount = 0;

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                if (++readCount > 1) {
                    throw new IOException("simulated read failure");
                }
                return super.read(b, off, Math.min(len, 8));
            }

            @Override
            public void close() throws IOException {
                closed.set(true);
                super.close();
            }
        };
        File destination = new File(temporaryFolder.getRoot(), "failed.phyphox");

        try {
            CopyIntentHandler.copyStreamToFile(failing, destination);
            fail("Expected IOException from simulated read failure");
        } catch (IOException expected) {
            assertTrue("Input stream must be closed when copy throws IOException", closed.get());
        }
    }
}
