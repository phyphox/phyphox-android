package de.rwth_aachen.phyphox;

import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.Comparator;
import java.util.concurrent.atomic.AtomicLong;

public class FloatBufferRepresentation {
    private static final AtomicLong nextLockId = new AtomicLong();
    private static final Comparator<FloatBufferRepresentation> BY_LOCK_ID =
            (a, b) -> Long.compare(a.lockId, b.lockId);

    public FloatBuffer data;
    public int size;
    public int offset;
    transient public final Object lock = new Object();
    transient public final long lockId = nextLockId.getAndIncrement(); //canonical lock order when acquiring multiple buffer locks

    public FloatBufferRepresentation(FloatBuffer data, int offset, int size) {
        this.data = data;
        this.size = size;
        this.offset = offset;
    }

    public static FloatBufferRepresentation[] ordered(FloatBufferRepresentation... buffers) {
        Arrays.sort(buffers, BY_LOCK_ID);
        return buffers;
    }
}
