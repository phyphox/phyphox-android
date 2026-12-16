package de.rwth_aachen.phyphox.ExperimentView.GraphView;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.fail;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.opengl.GLES20;
import android.view.View;
import android.widget.FrameLayout;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.lang.reflect.Method;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import de.rwth_aachen.phyphox.FloatBufferRepresentation;

//Lock ordering for nested FloatBufferRepresentation.lock acquisitions across GraphView and PlotRenderer.
//Covers all three production AB-BA deadlock paths directly:
//  1. Single live graph while picking: PlotRenderer.doUpdateBuffers() vs GraphView.highlightNearestPoint()
//  2. Two graphs sharing buffers on swapped axes: PlotRenderer vs PlotRenderer and updateDataStatus() vs PlotRenderer
//  3. Flat-shaded color map (3-lock): doUpdateBuffers() vs updateDataStatus() and 3-lock paths contending fbZ.lock
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
        sdk = 35,
        qualifiers = "en-rUS-w411dp-h891dp-normal-port-notnight-mdpi",
        shadows = GraphBufferLockTest.NoOpGles20Shadow.class)
public class GraphBufferLockTest {

    //Test-only no-op GLES20 shadow so PlotRenderer.doUpdateBuffers() runs under Robolectric without an EGL context.
    @Implements(GLES20.class)
    public static class NoOpGles20Shadow {
        @Implementation
        protected static void glGenBuffers(int n, int[] buffers, int offset) {
            for (int i = 0; i < n; i++) {
                buffers[offset + i] = i + 1;
            }
        }

        @Implementation
        protected static void glBindBuffer(int target, int buffer) {
        }

        @Implementation
        protected static void glBufferData(int target, int size, Buffer data, int usage) {
        }
    }

    private static final int WIDTH = 600;
    private static final int HEIGHT = 400;

    private Context context;
    private Method highlightNearestPoint;
    private Method updateDataStatus;
    private Method doUpdateBuffers;

    @Before
    public void setUp() throws Exception {
        context = ApplicationProvider.getApplicationContext();

        highlightNearestPoint = GraphView.class.getDeclaredMethod(
                "highlightNearestPoint", float.class, float.class, int.class);
        highlightNearestPoint.setAccessible(true);
        updateDataStatus = GraphView.class.getDeclaredMethod("updateDataStatus");
        updateDataStatus.setAccessible(true);
        doUpdateBuffers = PlotRenderer.class.getDeclaredMethod("doUpdateBuffers");
        doUpdateBuffers.setAccessible(true);
    }

    private static final class GraphRig {
        final GraphView graph;
        final PlotRenderer renderer;

        GraphRig(GraphView graph, PlotRenderer renderer) {
            this.graph = graph;
            this.renderer = renderer;
        }
    }

    private GraphRig newGraphRig() {
        FrameLayout parent = new FrameLayout(context);
        PlotRenderer renderer = new PlotRenderer(context);
        GraphView graph = new GraphView(context, new PlotAreaView(context), renderer);
        parent.addView(graph);
        graph.setPointInfoListener(new GraphView.PointInfo() {
            @Override
            public void showPointInfo(float viewX, float viewY, float pointX, float pointY, float pointZ, int index) {
            }

            @Override
            public void hidePointInfo(int index) {
            }
        });
        parent.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY));
        parent.layout(0, 0, WIDTH, HEIGHT);
        return new GraphRig(graph, renderer);
    }

    private static FloatBufferRepresentation ramp(int count, float start, float step) {
        FloatBuffer data = ByteBuffer.allocateDirect(count * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer();
        for (int i = 0; i < count; i++) {
            data.put(start + i * step);
        }
        data.position(0);
        return new FloatBufferRepresentation(data, 0, count);
    }

    @SuppressWarnings("unchecked")
    private static void addSingleCurve(
            GraphView target,
            FloatBufferRepresentation fbX,
            FloatBufferRepresentation fbY) {
        target.setCurves(1);
        target.addGraphData(
                new FloatBufferRepresentation[]{fbY}, 0.0, 10.0,
                new FloatBufferRepresentation[]{fbX}, 0.0, 10.0,
                Double.NaN, Double.NaN, new List[1], new List[1]);
        target.graphSetup.dataSets.get(0).n = Math.min(fbX.size, fbY.size);
        target.draw(new Canvas(Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)));
    }

    @SuppressWarnings("unchecked")
    private static void addFlatShadedMapCurve(
            GraphView target,
            FloatBufferRepresentation fbX,
            FloatBufferRepresentation fbY,
            FloatBufferRepresentation fbZ,
            int mapWidth) {
        target.setCurves(2);
        target.setStyle(GraphView.Style.mapXY, 0);
        target.setStyle(GraphView.Style.mapZ, 1);
        target.setMapWidth(mapWidth, 0);
        target.setInterpolateMapColors(false);
        target.addGraphData(
                new FloatBufferRepresentation[]{fbY, fbZ}, 0.0, 10.0,
                new FloatBufferRepresentation[]{fbX, null}, 0.0, 10.0,
                0.0, 10.0, new List[2], new List[2]);
        int n = Math.min(fbX.size, fbY.size);
        target.graphSetup.dataSets.get(0).n = n;
        target.graphSetup.dataSets.get(1).n = fbZ.size;
        target.draw(new Canvas(Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)));
    }

    @Test
    public void lockIdsAreStrictlyIncreasing() {
        FloatBufferRepresentation first = ramp(1, 1.0f, 1.0f);
        FloatBufferRepresentation second = ramp(1, 2.0f, 1.0f);
        FloatBufferRepresentation third = ramp(1, 3.0f, 1.0f);

        assertThat(first.lockId).isLessThan(second.lockId);
        assertThat(second.lockId).isLessThan(third.lockId);
        assertThat(FloatBufferRepresentation.ordered(second, first))
                .asList().containsExactly(first, second).inOrder();
        assertThat(FloatBufferRepresentation.ordered(third, first, second))
                .asList().containsExactly(first, second, third).inOrder();
    }

    @Test
    public void highlightNearestPointAndDoUpdateBuffersDoNotDeadlock() throws Exception {
        final int points = 4096;
        GraphRig rigA = newGraphRig();
        FloatBufferRepresentation xFirst = ramp(points, 100.0f, 0.01f);
        FloatBufferRepresentation ySecond = ramp(points, 100.0f, 0.01f);
        addSingleCurve(rigA.graph, xFirst, ySecond);
        assertNoDeadlock(
                "graph-picker-lock-test",
                () -> highlightNearestPoint.invoke(rigA.graph, WIDTH / 2.0f, HEIGHT / 2.0f, 0),
                "plot-renderer-lock-test",
                () -> doUpdateBuffers.invoke(rigA.renderer));

        GraphRig rigB = newGraphRig();
        FloatBufferRepresentation yFirst = ramp(points, 100.0f, 0.01f);
        FloatBufferRepresentation xSecond = ramp(points, 100.0f, 0.01f);
        addSingleCurve(rigB.graph, xSecond, yFirst);
        assertNoDeadlock(
                "graph-picker-lock-test",
                () -> highlightNearestPoint.invoke(rigB.graph, WIDTH / 2.0f, HEIGHT / 2.0f, 0),
                "plot-renderer-lock-test",
                () -> doUpdateBuffers.invoke(rigB.renderer));
    }

    @Test
    public void swappedAxisGraphsDoNotDeadlock() throws Exception {
        final int points = 4096;
        //Place points outside [0, 10] so updateDataStatus() scans the full buffer instead of returning early.
        FloatBufferRepresentation bufA = ramp(points, 100.0f, 0.01f);
        FloatBufferRepresentation bufB = ramp(points, 100.0f, 0.01f);

        GraphRig xyRig = newGraphRig();
        GraphRig yxRig = newGraphRig();
        addSingleCurve(xyRig.graph, bufA, bufB);
        addSingleCurve(yxRig.graph, bufB, bufA);

        assertNoDeadlock(
                "plot-renderer-xy-test",
                () -> doUpdateBuffers.invoke(xyRig.renderer),
                "plot-renderer-yx-test",
                () -> doUpdateBuffers.invoke(yxRig.renderer));

        assertNoDeadlock(
                "graph-status-xy-test",
                () -> updateDataStatus.invoke(xyRig.graph),
                "plot-renderer-yx-test",
                () -> doUpdateBuffers.invoke(yxRig.renderer));
    }

    @Test
    public void flatShadedMapDoUpdateBuffersAndUpdateDataStatusDoNotDeadlock() throws Exception {
        final int mapWidth = 64;
        final int points = mapWidth * mapWidth;
        //Create in reverse order (fbZ, fbY, fbX) so all swaps in the 3-lock sort execute.
        FloatBufferRepresentation fbZ = ramp(points, 100.0f, 0.01f);
        FloatBufferRepresentation fbY = ramp(points, 100.0f, 0.01f);
        FloatBufferRepresentation fbX = ramp(points, 100.0f, 0.01f);

        GraphRig mapRig = newGraphRig();
        addFlatShadedMapCurve(mapRig.graph, fbX, fbY, fbZ, mapWidth);

        assertNoDeadlock(
                "plot-renderer-map-test",
                () -> doUpdateBuffers.invoke(mapRig.renderer),
                "graph-status-map-test",
                () -> updateDataStatus.invoke(mapRig.graph));
    }

    @Test
    public void mapZThreeLockPathsContendingZBufferDoNotDeadlock() throws Exception {
        final int mapWidth = 64;
        final int points = mapWidth * mapWidth;
        //Create in reverse order (fbZ, fbY, fbX) and pair fbX (X) with fbZ (Y) in a second graph so
        //fbZ.lock is directly contended against fbX.lock on both GraphView and PlotRenderer 3-lock paths.
        FloatBufferRepresentation fbZ = ramp(points, 100.0f, 0.01f);
        FloatBufferRepresentation fbY = ramp(points, 100.0f, 0.01f);
        FloatBufferRepresentation fbX = ramp(points, 100.0f, 0.01f);

        GraphRig mapRig = newGraphRig();
        addFlatShadedMapCurve(mapRig.graph, fbX, fbY, fbZ, mapWidth);

        GraphRig xzRig = newGraphRig();
        addSingleCurve(xzRig.graph, fbX, fbZ);

        assertNoDeadlock(
                "graph-picker-mapz-test",
                () -> highlightNearestPoint.invoke(mapRig.graph, WIDTH / 2.0f, HEIGHT / 2.0f, 0),
                "plot-renderer-xz-test",
                () -> doUpdateBuffers.invoke(xzRig.renderer));

        assertNoDeadlock(
                "plot-renderer-mapz-test",
                () -> doUpdateBuffers.invoke(mapRig.renderer),
                "plot-renderer-xz-test",
                () -> doUpdateBuffers.invoke(xzRig.renderer));
    }

    @FunctionalInterface
    private interface ThrowingTask {
        void run() throws Exception;
    }

    private static void assertNoDeadlock(
            String firstName,
            ThrowingTask firstTask,
            String secondName,
            ThrowingTask secondTask) throws Exception {
        final int iterations = 250;
        AtomicBoolean keepRunning = new AtomicBoolean(true);
        AtomicInteger firstProgress = new AtomicInteger();
        AtomicInteger secondProgress = new AtomicInteger();
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(2);
        AtomicReference<Throwable> workerError = new AtomicReference<>();

        Thread first = new Thread(() -> {
            try {
                startGate.await();
                for (int i = 0; i < iterations && keepRunning.get(); i++) {
                    firstTask.run();
                    firstProgress.incrementAndGet();
                }
            } catch (Throwable t) {
                workerError.compareAndSet(null, t);
            } finally {
                finished.countDown();
            }
        }, firstName);
        first.setDaemon(true);

        Thread second = new Thread(() -> {
            try {
                startGate.await();
                for (int i = 0; i < iterations && keepRunning.get(); i++) {
                    secondTask.run();
                    secondProgress.incrementAndGet();
                }
            } catch (Throwable t) {
                workerError.compareAndSet(null, t);
            } finally {
                finished.countDown();
            }
        }, secondName);
        second.setDaemon(true);

        boolean deadlocked = false;
        try {
            first.start();
            second.start();
            startGate.countDown();

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            int lastFirst = -1;
            int lastSecond = -1;
            int stalledBlockedTicks = 0;
            while (!finished.await(25, TimeUnit.MILLISECONDS)) {
                int currentFirst = firstProgress.get();
                int currentSecond = secondProgress.get();
                boolean bothBlocked = first.getState() == Thread.State.BLOCKED
                        && second.getState() == Thread.State.BLOCKED;
                if (bothBlocked && currentFirst == lastFirst && currentSecond == lastSecond) {
                    stalledBlockedTicks++;
                    if (stalledBlockedTicks >= 20) {
                        deadlocked = true;
                        fail(formatDeadlockDetails(first, second));
                    }
                } else {
                    stalledBlockedTicks = 0;
                    lastFirst = currentFirst;
                    lastSecond = currentSecond;
                }
                if (System.nanoTime() >= deadline) {
                    fail("Timed out waiting for concurrent buffer lock threads:\n"
                            + formatDeadlockDetails(first, second));
                }
            }
        } finally {
            keepRunning.set(false);
            if (!deadlocked) {
                first.join(5_000);
                second.join(5_000);
            }
        }

        assertThat(workerError.get()).isNull();
    }

    private static String formatDeadlockDetails(Thread first, Thread second) {
        StringBuilder details = new StringBuilder("Detected monitor deadlock between graph threads:\n");
        appendThreadStack(details, first);
        appendThreadStack(details, second);
        return details.toString();
    }

    private static void appendThreadStack(StringBuilder out, Thread thread) {
        out.append(thread.getName()).append(" (state=").append(thread.getState()).append(")\n");
        for (StackTraceElement frame : thread.getStackTrace()) {
            out.append("  at ").append(frame).append('\n');
        }
    }
}
