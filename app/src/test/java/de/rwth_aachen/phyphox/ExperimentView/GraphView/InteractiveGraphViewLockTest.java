package de.rwth_aachen.phyphox.ExperimentView.GraphView;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.fail;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.widget.FrameLayout;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import de.rwth_aachen.phyphox.FloatBufferRepresentation;
import de.rwth_aachen.phyphox.R;

//Verifies InteractiveGraphView.updateInfo() locks FloatBufferRepresentation.lock in canonical lockId order.
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
        sdk = 35,
        qualifiers = "en-rUS-w411dp-h891dp-normal-port-notnight-mdpi",
        shadows = GraphBufferLockTest.NoOpGles20Shadow.class)
public class InteractiveGraphViewLockTest {

    private static final int WIDTH = 600;
    private static final int HEIGHT = 400;
    private static final int POINTS = 4096;

    private Context context;
    private Field linearRegressionField;
    private Method updateInfo;
    private Method doUpdateBuffers;

    @Before
    public void setUp() throws Exception {
        context = new ContextThemeWrapper(
                ApplicationProvider.getApplicationContext(),
                R.style.Theme_Phyphox_DayNight);
        linearRegressionField = InteractiveGraphView.class.getDeclaredField("linearRegression");
        linearRegressionField.setAccessible(true);
        updateInfo = InteractiveGraphView.class.getDeclaredMethod("updateInfo");
        updateInfo.setAccessible(true);
        doUpdateBuffers = PlotRenderer.class.getDeclaredMethod("doUpdateBuffers");
        doUpdateBuffers.setAccessible(true);
    }

    private static FloatBufferRepresentation constant(int count, float value) {
        FloatBuffer data = ByteBuffer.allocateDirect(count * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer();
        for (int i = 0; i < count; i++) {
            data.put(value);
        }
        data.position(0);
        return new FloatBufferRepresentation(data, 0, count);
    }

    private static final class InteractiveRig {
        final InteractiveGraphView interactive;
        final PlotRenderer renderer;

        InteractiveRig(InteractiveGraphView interactive, PlotRenderer renderer) {
            this.interactive = interactive;
            this.renderer = renderer;
        }
    }

    @SuppressWarnings("unchecked")
    private InteractiveRig newRig(FloatBufferRepresentation fbX, FloatBufferRepresentation fbY) throws Exception {
        FrameLayout parent = new FrameLayout(context);
        InteractiveGraphView interactive = new InteractiveGraphView(context);
        PlotRenderer renderer = new PlotRenderer(context);
        GraphView graph = new GraphView(context, new PlotAreaView(context), renderer);
        interactive.graphView = graph;
        linearRegressionField.setBoolean(interactive, true);
        graph.setPointInfoListener(new GraphView.PointInfo() {
            @Override
            public void showPointInfo(float vx, float vy, float px, float py, float pz, int index) {
            }

            @Override
            public void hidePointInfo(int index) {
            }
        });
        parent.addView(graph);
        parent.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY));
        parent.layout(0, 0, WIDTH, HEIGHT);

        graph.setCurves(1);
        graph.addGraphData(
                new FloatBufferRepresentation[]{fbY}, 0.0, 10.0,
                new FloatBufferRepresentation[]{fbX}, 0.0, 10.0,
                Double.NaN, Double.NaN, new List[1], new List[1]);
        graph.graphSetup.dataSets.get(0).n = Math.min(fbX.size, fbY.size);
        graph.draw(new Canvas(Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)));
        return new InteractiveRig(interactive, renderer);
    }

    @Test
    public void linearRegressionWaitsForBufferLockObjects() throws Exception {
        FloatBufferRepresentation fbX = constant(POINTS, 1.0f);
        FloatBufferRepresentation fbY = constant(POINTS, 2.0f);
        InteractiveRig rig = newRig(fbX, fbY);

        assertUpdateInfoBlocksWhileHolding(rig.interactive, fbX.lock);
        assertUpdateInfoBlocksWhileHolding(rig.interactive, fbY.lock);
    }

    private void assertUpdateInfoBlocksWhileHolding(InteractiveGraphView interactive, Object bufferLock) throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        AtomicReference<Throwable> error = new AtomicReference<>();

        Thread worker = new Thread(() -> {
            entered.countDown();
            try {
                updateInfo.invoke(interactive);
            } catch (Throwable t) {
                error.set(t);
            } finally {
                finished.countDown();
            }
        }, "interactive-update-info");
        worker.setDaemon(true);

        synchronized (bufferLock) {
            worker.start();
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (worker.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline) {
                if (finished.getCount() == 0) {
                    break;
                }
                Thread.sleep(5);
            }
            assertThat(finished.getCount()).isEqualTo(1);
            assertThat(worker.getState()).isEqualTo(Thread.State.BLOCKED);
        }

        assertThat(finished.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(error.get()).isNull();
    }

    @Test
    public void linearRegressionAndPlotRendererDoNotDeadlockWhenXHasHigherLockId() throws Exception {
        //Allocate Y before X so fbX.lockId > fbY.lockId; locking fbX.lock then fbY.lock would invert against PlotRenderer.
        FloatBufferRepresentation fbY = constant(POINTS, 2.0f);
        FloatBufferRepresentation fbX = constant(POINTS, 1.0f);
        InteractiveRig rig = newRig(fbX, fbY);

        AtomicBoolean keepRunning = new AtomicBoolean(true);
        AtomicInteger progress = new AtomicInteger();
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(2);
        AtomicReference<Throwable> workerError = new AtomicReference<>();

        Thread uiWorker = new Thread(() -> {
            try {
                startGate.await();
                for (int i = 0; i < 250 && keepRunning.get(); i++) {
                    updateInfo.invoke(rig.interactive);
                    progress.incrementAndGet();
                }
            } catch (Throwable t) {
                workerError.compareAndSet(null, t);
            } finally {
                finished.countDown();
            }
        }, "interactive-lock-1");
        Thread glWorker = new Thread(() -> {
            try {
                startGate.await();
                for (int i = 0; i < 250 && keepRunning.get(); i++) {
                    doUpdateBuffers.invoke(rig.renderer);
                    progress.incrementAndGet();
                }
            } catch (Throwable t) {
                workerError.compareAndSet(null, t);
            } finally {
                finished.countDown();
            }
        }, "interactive-lock-2");
        uiWorker.setDaemon(true);
        glWorker.setDaemon(true);
        uiWorker.start();
        glWorker.start();

        boolean deadlocked = false;
        try {
            startGate.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            int lastProgress = -1;
            int stalledBlockedTicks = 0;
            while (!finished.await(25, TimeUnit.MILLISECONDS)) {
                int current = progress.get();
                boolean bothBlocked = uiWorker.getState() == Thread.State.BLOCKED
                        && glWorker.getState() == Thread.State.BLOCKED;
                if (bothBlocked && current == lastProgress) {
                    if (++stalledBlockedTicks >= 20) {
                        deadlocked = true;
                        fail("Detected monitor deadlock:\n"
                                + uiWorker.getName() + ": " + Arrays.toString(uiWorker.getStackTrace()) + "\n"
                                + glWorker.getName() + ": " + Arrays.toString(glWorker.getStackTrace()));
                    }
                } else {
                    stalledBlockedTicks = 0;
                    lastProgress = current;
                }
                if (System.nanoTime() >= deadline) {
                    fail("Timed out waiting for concurrent lock threads.");
                }
            }
        } finally {
            keepRunning.set(false);
            if (!deadlocked) {
                uiWorker.join(5_000);
                glWorker.join(5_000);
            }
        }

        assertThat(workerError.get()).isNull();
    }
}
