package de.rwth_aachen.phyphox.ExperimentView.GraphView;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.Log;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import androidx.preference.PreferenceManager;

import java.io.Serializable;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.Vector;

import de.rwth_aachen.phyphox.ExperimentTimeReferenceSet;
import de.rwth_aachen.phyphox.FloatBufferRepresentation;
import de.rwth_aachen.phyphox.R;
import de.rwth_aachen.phyphox.Units;
import de.rwth_aachen.phyphox.helper.Helper;

//The graphView class implements an Android view which displays a data graph

/*
How code might be working in case of fourier transform color map plot

1) there are two plots drawn each with difference coloring
    this might indicate that there are two drawplot function and there should be indicator which plot it is
2) both plot has different x and y labeling and common thing is that both has x axis tick label
3) second plot uses the color provided in the first plot.
 */

public class GraphView extends View {
    public enum Style {
        lines, dots, hbars, vbars, mapXY, mapZ, unknown;
    }

    public static Style styleFromStr(String str) {
        //Enumerated values are matched case-insensitively (see rules.yml, enum-case-insensitive)
        return switch (str.toLowerCase()) {
            case "lines" -> Style.lines;
            case "dots" -> Style.dots;
            case "hbars" -> Style.hbars;
            case "vbars" -> Style.vbars;
            case "map" -> Style.mapXY;
            case "mapz" -> Style.mapZ;
            default -> Style.unknown;
        };
    }

    public enum TouchMode {
        off, zoom, pick, calibrate;
    }

    interface PointInfo {
        void showPointInfo(float viewX, float viewY, float pointX, float pointY, float pointZ, int index);
        void hidePointInfo(int index);
    }

    private PointInfo pointInfoListener= null;
    public void setPointInfoListener (PointInfo pointInfoListener){
        this.pointInfoListener = pointInfoListener;
    }
    final int maxPicked = 2;
    private int pickedPointIndex[] = new int[maxPicked];
    private int pickedPointGraphIndex[] = new int[maxPicked];

    private FloatBufferRepresentation[] graphX; //The x data to be displayed
    private double[] histMinX, histMaxX;
    private FloatBufferRepresentation[] graphY; //The y data to be displayed
    private double[] histMinY, histMaxY;
    private double histMinZ, histMaxZ;

    private List<ExperimentTimeReferenceSet>[] timeReferencesX;
    private List<ExperimentTimeReferenceSet>[] timeReferencesY;

    private double aspectRatio = 3.;
    public boolean overrideAspectRatio = false;

    //Fixed plot area as fractions of the view (file format 1.21, graph.md "Fixing the plot area"); NaN = automatic
    private double plotLeft = Double.NaN, plotTop = Double.NaN, plotRight = Double.NaN, plotBottom = Double.NaN;
    private boolean fixedPlotArea = false;
    private String title = null; //Drawn in the top margin when the plot area is fixed (the label row above the frame is gone then)
    private boolean transparentBackground = false; //Inside a stack: no opaque fill of the margins

    private int historyLength; //If set to n > 1 the graph will also show the last n sets in a different color
    private int nCurves; //Tracks the number of entries in the history

    Style[] style; //Styles for each graph
    int[] mapWidth; //MapWidth for each graph (if applicable)
    boolean showColorScaleForColorMapChart;
    private final static int maxXRegularTics = 5; //Constant to set a target number of tics on the x axis
    private final static int maxYRegularTics = 5; //Constant to set a target number of tics on the y axis
    private final static int maxZRegularTics = 5; //Constant to set a target number of tics on the y axis
    private final static int maxXTimeTics = 4; //Constant to set a target number of tics on the x axis if time is plotted
    private final static int maxYTimeTics = 5; //Constant to set a target number of tics on the y axis if time is plotted
    private String labelX = null; //Label for the x-axis
    private String labelY = null; //Label for the y-axis
    private String labelZ = null; //Label for the y-axis
    private String unitX = null; //Unit symbol shown on the x-axis (the display unit's)
    private String unitY = null; //Unit symbol shown on the y-axis
    private String unitZ = null; //Unit symbol shown on the z-axis
    private String unitYX = null; //Unit for the slope, i.e. y/x, as the experiment names it
    //Logical units (docs/file-format/units.md): the experiment's unit id per axis, null for text, and the unit currently
    //shown. The data, ranges and the zoom state stay in the experiment's unit; only tics, labels and read-outs convert.
    private final String[] unitIds = new String[3];
    private final String[] displayUnitIds = new String[3];
    private final String[] experimentUnitSymbols = new String[3];
    public static final int AXIS_X = 0, AXIS_Y = 1, AXIS_Z = 2;

    public interface AxisTapListener {
        void onAxisTap(int axis);
    }

    public interface OutsideTapListener {
        void onOutsideTap();
    }

    private AxisTapListener axisTapListener = null;
    private OutsideTapListener outsideTapListener = null;
    private final RectF[] axisHitRects = new RectF[3]; //The drawn axis label texts of the last frame, with a slop
    private int pendingAxisTap = -1;
    private boolean pendingOutsideTap = false;
    private float axisTapDownX, axisTapDownY;
    public String[] lastXTicLabels = new String[0], lastYTicLabels = new String[0], lastZTicLabels = new String[0]; //As drawn in the last frame
    public boolean timeOnX = false; //x-axis is time axis?
    public boolean timeOnY = false; //y-axis is time axis?
    public boolean suppressScientificNotation = false; //Always avoid scientific notation on axis labels
    public boolean absoluteTime = false; //Use system time on time axis instead of experiment time
    public boolean linearTime = false; //Time data is given in seconds since 1970, ignoring pauses (in constrast to experiment time)
    public boolean hideTimeMarkers = false; //Do not show the red markers that indicate times while the phyphox experiment was not running.
    public boolean logX = false; //logarithmic scale for the x-axis?
    public boolean logY = false; //logarithmic scale for the y-axis?
    public boolean logZ = false; //logarithmic scale for the y-axis?
    private int xPrecision = -1;
    private int yPrecision = -1;
    private int zPrecision = -1;

    public class Tic {
        double value; //position, in the experiment's unit
        double display; //the number the label shows: value converted to the display unit
        int precision;
        Tic(double value, int precision) {
            this(value, value, precision);
        }
        Tic(double value, double display, int precision) {
            this.value = value;
            this.display = display;
            this.precision = precision;
        }
    }

    private double[] lineWidth;
    private int[] color;

    public enum ScaleMode {
        auto, extend, fixed
    }

    ScaleMode scaleMinX = ScaleMode.auto;
    ScaleMode scaleMaxX = ScaleMode.auto;
    ScaleMode scaleMinY = ScaleMode.auto;
    ScaleMode scaleMaxY = ScaleMode.auto;
    ScaleMode scaleMinZ = ScaleMode.auto;
    ScaleMode scaleMaxZ = ScaleMode.auto;

    double minX = 0.;
    double maxX = 0.;
    double minY = 0.;
    double maxY = 0.;
    double minZ = 0.;
    double maxZ = 0.;

    boolean followX = false;

    private TouchMode touchMode = TouchMode.off;
    public boolean isSpectroscopyCalibrated = false;
    public class ZoomState implements Serializable {
        public double minX = Double.NaN;
        public double maxX = Double.NaN;
        public double minY = Double.NaN;
        public double maxY = Double.NaN;
        public double minZ = Double.NaN;
        public double maxZ = Double.NaN;
        public boolean follows = false;
        public boolean previouslyKept = false; //the user kept a zoom when leaving the maximized graph before ("Keep this view?")
    }

    public ZoomState zoomState = new ZoomState();

    //Why the plot area is empty, shown as a small note instead of leaving it blank
    public enum DataStatus {
        ok, noData, noValidData, noDataInRange
    }

    DataStatus dataStatus = DataStatus.noData;
    double nearestVX = Double.NaN; //View coordinates of the valid point closest to the plot area, set when dataStatus is noDataInRange
    double nearestVY = Double.NaN;
    double arrowAngle = Double.NaN; //Screen angle in degrees of the arrow drawn next to "No data in range", NaN when no arrow was drawn
    RectF arrowRect = null; //Square around that arrow's centre, sized to contain it at any angle

    Paint paint; //Anti-Aliased paint used all over this class

    PlotAreaView plotAreaView;
    PlotRenderer plotRenderer;
    public GraphSetup graphSetup;

    private boolean processingGesture = false;
    private boolean gestureOnZScale = false;
    private float panXStart = Float.NaN;
    private float panYStart = Float.NaN;
    private double panXOrigin = Double.NaN;
    private double panYOrigin = Double.NaN;
    private double panWOrigin = Double.NaN;
    private double panHOrigin = Double.NaN;

    private float scaleXStart = Float.NaN;
    private float scaleYStart = Float.NaN;
    private float scaleXStartSpan = Float.NaN;
    private float scaleYStartSpan = Float.NaN;
    private double scaleXOrigin = Double.NaN;
    private double scaleYOrigin = Double.NaN;
    private double scaleXStartMin = Double.NaN;
    private double scaleYStartMin = Double.NaN;
    private double scaleXStartMax = Double.NaN;
    private double scaleYStartMax = Double.NaN;

    private float pickXStart = Float.NaN;
    private float pickYStart = Float.NaN;

    private ScaleGestureDetector.OnScaleGestureListener scaleListener = new ScaleGestureDetector.SimpleOnScaleGestureListener() {
        @Override
        public boolean onScaleBegin(ScaleGestureDetector scaleGestureDetector) {
            scaleXStart = scaleGestureDetector.getFocusX();
            scaleYStart = scaleGestureDetector.getFocusY();

            if (scaleXStart > graphSetup.plotBoundL && scaleXStart < graphSetup.plotBoundL + graphSetup.plotBoundW && scaleYStart > graphSetup.plotBoundT && scaleYStart < graphSetup.plotBoundT + graphSetup.plotBoundH) {
                gestureOnZScale = false;
                zoomState.follows = false;
            } else if (scaleXStart > graphSetup.zaBoundL && scaleXStart < graphSetup.zaBoundL + graphSetup.zaBoundW && scaleYStart > graphSetup.zaBoundT && scaleYStart < graphSetup.zaBoundT + 2*graphSetup.zaBoundH)
                gestureOnZScale = true;
            else
                return false;

            scaleXStartSpan = Math.abs(scaleGestureDetector.getCurrentSpanX());
            scaleYStartSpan = Math.abs(scaleGestureDetector.getCurrentSpanY());


            //Start from the displayed range (graphSetup, incl. headroom) unless zoomed, so the first move does not jump
            final double cminY = Double.isNaN(zoomState.minY) ? graphSetup.minY : zoomState.minY;
            final double cmaxY = Double.isNaN(zoomState.maxY) ? graphSetup.maxY : zoomState.maxY;
            final double cminX;
            final double cmaxX;
            if (gestureOnZScale) {
                cminX = Double.isNaN(zoomState.minZ) ? graphSetup.minZ : zoomState.minZ;
                cmaxX = Double.isNaN(zoomState.maxZ) ? graphSetup.maxZ : zoomState.maxZ;
            } else {
                cminX = Double.isNaN(zoomState.minX) ? graphSetup.minX : zoomState.minX;
                cmaxX = Double.isNaN(zoomState.maxX) ? graphSetup.maxX : zoomState.maxX;
            }


            scaleXStartMin = cminX;
            scaleYStartMin = cminY;
            scaleXStartMax = cmaxX;
            scaleYStartMax = cmaxY;
            if (gestureOnZScale)
                scaleXOrigin = viewXToDataZ(scaleXStart);
            else
                scaleXOrigin = viewXToDataX(scaleXStart);
            scaleYOrigin = viewYToDataY(scaleYStart);

            processingGesture = false;
            return true;
        }

        @Override
        public boolean onScale(ScaleGestureDetector scaleGestureDetector) {
            final float spanX = Math.abs(scaleGestureDetector.getCurrentSpanX());
            final float spanY = Math.abs(scaleGestureDetector.getCurrentSpanY());
            final float focusX = scaleGestureDetector.getFocusX();
            final float focusY = scaleGestureDetector.getFocusY();

            double scaleX, scaleY;

            if (scaleXStartSpan/scaleYStartSpan > 0.5)
                scaleX = spanX / scaleXStartSpan;
            else
                scaleX = 1.;

            if (scaleYStartSpan/scaleXStartSpan > 0.5)
                scaleY = spanY / scaleYStartSpan;
            else
                scaleY = 1.;

            if (scaleX > 20)
                scaleX = 20;

            if (scaleY > 20)
                scaleY = 20;

            if (gestureOnZScale) {
                zoomState.minZ = Math.max(Math.min(viewXToDataZ(dataZToViewX(scaleXOrigin) - (dataZToViewX(scaleXOrigin) - dataZToViewX(scaleXStartMin)) / scaleX + scaleXStart - focusX), 1e38), -1e38);
                zoomState.maxZ = Math.max(Math.min(viewXToDataZ(dataZToViewX(scaleXOrigin) - (dataZToViewX(scaleXOrigin) - dataZToViewX(scaleXStartMax)) / scaleX + scaleXStart - focusX), 1e38), -1e38);
            } else {
                zoomState.minX = Math.max(Math.min(viewXToDataX(dataXToViewX(scaleXOrigin) - (dataXToViewX(scaleXOrigin) - dataXToViewX(scaleXStartMin)) / scaleX + scaleXStart - focusX), 1e38), -1e38);
                zoomState.minY = Math.max(Math.min(viewYToDataY(dataYToViewY(scaleYOrigin) - (dataYToViewY(scaleYOrigin) - dataYToViewY(scaleYStartMin)) / scaleY + scaleYStart - focusY), 1e38), -1e38);
                zoomState.maxX = Math.max(Math.min(viewXToDataX(dataXToViewX(scaleXOrigin) - (dataXToViewX(scaleXOrigin) - dataXToViewX(scaleXStartMax)) / scaleX + scaleXStart - focusX), 1e38), -1e38);
                zoomState.maxY = Math.max(Math.min(viewYToDataY(dataYToViewY(scaleYOrigin) - (dataYToViewY(scaleYOrigin) - dataYToViewY(scaleYStartMax)) / scaleY + scaleYStart - focusY), 1e38), -1e38);
            }

            invalidate();

            processingGesture = false;

            return true;
        }

    };
    private ScaleGestureDetector scaleGestureDetector;

    //Simple constructor just needs a context to call the View constructor
    //Initialize some stuff...
    public GraphView(Context context, PlotAreaView plotAreaView, PlotRenderer plotRenderer) {
        super(context);
        for (int i = 0; i < maxPicked; i++)
            pickedPointIndex[i] = -1;
        this.plotAreaView = plotAreaView;
        this.plotRenderer = plotRenderer;
        this.graphSetup = new GraphSetup();
        this.plotRenderer.setGraphSetup(this.graphSetup);
        setHistoryLength(1);
        rescale(); //Calculate initial scale. At this point it will just set all min and max to +inf and -inf
        paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        scaleGestureDetector = new ScaleGestureDetector(context, scaleListener);
    }

    public void resetPicks() {
        for (int i = 0; i < maxPicked; i++) {
            pickedPointIndex[i] = -1;
            pointInfoListener.hidePointInfo(i);
        }
    }

    public void setShowColorScaleForColorMapChart(boolean show){
        this.showColorScaleForColorMapChart = show;
    }

    public void setTouchMode(TouchMode touchMode) {
        if(isSpectroscopyCalibrated){
            this.touchMode = TouchMode.off;
            return;
        }
        this.touchMode = touchMode;
        if (touchMode == TouchMode.off) {
            resetPicks();
        }
    }

    public void setAxisTapListener(AxisTapListener listener) {
        this.axisTapListener = listener;
    }

    //Called for a tap outside the plot (and its colour scale) that is not on an axis label: leaves the maximized graph
    public void setOutsideTapListener(OutsideTapListener listener) {
        this.outsideTapListener = listener;
    }

    private boolean insidePlotOrScale(float x, float y) {
        GraphSetup s = graphSetup;
        if (x >= s.plotBoundL && x <= s.plotBoundL + s.plotBoundW && y >= s.plotBoundT && y <= s.plotBoundT + s.plotBoundH)
            return true;
        return s.zaBoundW > 0 && s.zaBoundH > 0 && x >= s.zaBoundL && x <= s.zaBoundL + s.zaBoundW && y >= s.zaBoundT && y <= s.zaBoundT + 2 * s.zaBoundH;
    }

    //The axis whose label text contains the point, or -1
    private int axisAt(float x, float y) {
        for (int axis = 0; axis < 3; axis++)
            if (axisHitRects[axis] != null && axisHitRects[axis].contains(x, y))
                return axis;
        return -1;
    }

    //Taps outside the plot in an interactive mode: on an axis label text the unit dialog (text units have none), anywhere
    //else the maximized graph is left; the plot itself belongs to the tools
    private boolean handleAxisTap(MotionEvent event) {
        final float x = event.getX();
        final float y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                int axis = axisAt(x, y);
                if (axis >= 0) {
                    if (!isAxisConvertible(axis) || axisTapListener == null)
                        return false;
                    pendingAxisTap = axis;
                } else if (outsideTapListener != null && !insidePlotOrScale(x, y))
                    pendingOutsideTap = true;
                else
                    return false;
                axisTapDownX = x;
                axisTapDownY = y;
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (pendingAxisTap < 0 && !pendingOutsideTap)
                    return false;
                float dx = x - axisTapDownX, dy = y - axisTapDownY;
                if (dx * dx + dy * dy > 30 * 30) { //a drag, not a tap; the rest of the gesture is swallowed
                    pendingAxisTap = -1;
                    pendingOutsideTap = false;
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                if (pendingAxisTap >= 0) {
                    int axis = pendingAxisTap;
                    pendingAxisTap = -1;
                    if (axisAt(x, y) == axis)
                        axisTapListener.onAxisTap(axis);
                    return true;
                }
                if (pendingOutsideTap) {
                    pendingOutsideTap = false;
                    if (!insidePlotOrScale(x, y) && axisAt(x, y) < 0)
                        outsideTapListener.onOutsideTap();
                    return true;
                }
                return false;
            }
            case MotionEvent.ACTION_CANCEL: {
                pendingAxisTap = -1;
                pendingOutsideTap = false;
                return false;
            }
        }
        return pendingAxisTap >= 0 || pendingOutsideTap;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (touchMode != TouchMode.off && (axisTapListener != null || outsideTapListener != null) && event.getPointerCount() == 1 && handleAxisTap(event))
            return true;
        return switch (touchMode) {
            case zoom -> onTouchEventZoom(event);
            case pick -> onTouchEventPick(event);
            case calibrate -> onTouchEventCalibrate(event);
            default -> super.onTouchEvent(event);
        };
    }

    private void highlightNearestPoint(float x, float y, int index) {

        double minDist = Double.POSITIVE_INFINITY;
        int minIndex = -1;
        int minGraphIndex = -1;
        double minX = Double.NaN;
        double minY = Double.NaN;
        double minZ = Double.NaN;
        double minVX = Double.NaN;
        double minVY = Double.NaN;

        final int range = 100;

        double searchRangeMaxX = Math.max(viewXToDataX(x+range), viewXToDataX(x-range));
        double searchRangeMinX = Math.min(viewXToDataX(x+range), viewXToDataX(x-range));
        double searchRangeMaxY = Math.max(viewYToDataY(y+range), viewYToDataY(y-range));
        double searchRangeMinY = Math.min(viewYToDataY(y+range), viewYToDataY(y-range));

        if (timeOnX) {
            double offset = offsetFromSystemTime(viewXToDataX(x));
            searchRangeMaxX -= offset;
            searchRangeMinX -= offset;
        }
        if (timeOnY) {
            double offset = offsetFromSystemTime(viewYToDataY(y));
            searchRangeMaxY -= offset;
            searchRangeMinY -= offset;
        }

        for (int i = 0; i < graphSetup.dataSets.size(); i++) {
            CurveData cd = graphSetup.dataSets.get(i);
            final FloatBufferRepresentation fbX = cd.fbX;
            final FloatBufferRepresentation fbY = cd.fbY;
            if (cd.style == Style.mapZ || fbX == null || fbY == null)
                continue;
            double vxi, vyi, dx, dy, d;
            int n;
            float[] xi = null;
            float[] yi = null;
            float[] zi = null;
            if (i+1 < graphSetup.dataSets.size() && graphSetup.dataSets.get(i+1).style == Style.mapZ) {
                final FloatBufferRepresentation fbZ = graphSetup.dataSets.get(i + 1).fbY;
                if (fbZ == null)
                    continue;
                FloatBufferRepresentation[] locks = FloatBufferRepresentation.ordered(fbX, fbY, fbZ);
                synchronized (locks[0].lock) {
                    synchronized (locks[1].lock) {
                        synchronized (locks[2].lock) {
                            //An empty buffer is represented by a null FloatBuffer, so there is nothing to pick
                            if (fbX.data == null || fbY.data == null || fbZ.data == null)
                                continue;
                            n = Math.min(Math.min(cd.n, fbX.size), Math.min(fbY.size, fbZ.size));
                            xi = new float[n];
                            yi = new float[n];
                            zi = new float[n];
                            fbX.data.position(fbX.offset);
                            fbY.data.position(fbY.offset);
                            fbZ.data.position(fbZ.offset);
                            fbX.data.get(xi, 0, n);
                            fbY.data.get(yi, 0,  n);
                            fbZ.data.get(zi, 0,  n);
                        }
                    }
                }
            } else {
                FloatBufferRepresentation[] locks = FloatBufferRepresentation.ordered(fbX, fbY);
                synchronized (locks[0].lock) {
                    synchronized (locks[1].lock) {
                        if (fbX.data == null || fbY.data == null)
                            continue;
                        n = Math.min(cd.n, Math.min(fbX.size, fbY.size));
                        xi = new float[n];
                        yi = new float[n];
                        fbX.data.position(fbX.offset);
                        fbY.data.position(fbY.offset);
                        fbX.data.get(xi, 0, n);
                        fbY.data.get(yi, 0, n);
                    }
                }
            }

            for (int j = 0; j < n; j++) {

                if (cd.style == Style.hbars || cd.style == Style.vbars) {
                    if (j % 6 != 2 && j % 6 != 3)
                        continue;
                }

                if (xi[j] < searchRangeMinX || xi[j] > searchRangeMaxX || yi[j] < searchRangeMinY || yi[j] > searchRangeMaxY)
                    continue;
                vxi = dataXToViewX(xi[j] + (timeOnX ? offsetFromExperimentTime(xi[j]) : 0.0));
                vyi = dataYToViewY(yi[j] + (timeOnY ? offsetFromExperimentTime(xi[j]) : 0.0));

                dx = vxi - x;
                dy = vyi - y;
                d = dx*dx+dy*dy;
                if (d < range*range && d < minDist) {
                    minDist = d;
                    minIndex = j;
                    minGraphIndex = i;
                    minX = xi[j];
                    minY = yi[j];
                    if (zi != null)
                        minZ = zi[j];
                    else
                        minZ = Double.NaN;
                    minVX = vxi;
                    minVY = vyi;
                }
            }
        }

        pointInfoListener.showPointInfo((float)minVX, (float)minVY, (float)minX, (float)minY, (float)minZ, index);
        pickedPointIndex[index] = minIndex;
        pickedPointGraphIndex[index] = minGraphIndex;
    }

    private boolean onTouchEventPick(MotionEvent event) {

        if (pointInfoListener == null)
            return true;

        final float x = event.getX();
        final float y = event.getY();

        if (!processingGesture
                && (!(x > graphSetup.plotBoundL && x < graphSetup.plotBoundL + graphSetup.plotBoundW && y > graphSetup.plotBoundT && y < graphSetup.plotBoundT + graphSetup.plotBoundH)))
            return super.onTouchEvent(event);

        final int action = event.getAction();

        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                processingGesture = true;

                pickXStart = x;
                pickYStart = y;

                pickedPointIndex[1] = -1;
                pointInfoListener.hidePointInfo(1);
                highlightNearestPoint(x, y, 0);

                getParent().requestDisallowInterceptTouchEvent(true);
                break;
            }
            case MotionEvent.ACTION_MOVE: {

                final float dx = x - pickXStart;
                final float dy = y - pickYStart;

                if (!processingGesture || (dx*dx+dy*dy < 1000))
                    break;

                highlightNearestPoint(x, y, 1);

                getParent().requestDisallowInterceptTouchEvent(true);
                break;
            }
            case MotionEvent.ACTION_UP: {

                processingGesture = false;

                getParent().requestDisallowInterceptTouchEvent(false);
                break;
            }
            case MotionEvent.ACTION_CANCEL: {

                getParent().requestDisallowInterceptTouchEvent(false);
                break;
            }
        }

        return true;
    }

    private boolean onTouchEventCalibrate(MotionEvent event){

        if (pointInfoListener == null)
            return true;

        final float x = event.getX();
        final float y = event.getY();

        if (!processingGesture
                && (!(x > graphSetup.plotBoundL && x < graphSetup.plotBoundL + graphSetup.plotBoundW && y > graphSetup.plotBoundT && y < graphSetup.plotBoundT + graphSetup.plotBoundH)))
            return super.onTouchEvent(event);

        final int action = event.getAction();

        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                processingGesture = true;

                pickXStart = x;
                pickYStart = y;

                pickedPointIndex[1] = -1;
                pointInfoListener.hidePointInfo(1);
                highlightNearestPoint(x, y, 0);

                getParent().requestDisallowInterceptTouchEvent(true);
                break;
            }
            case MotionEvent.ACTION_MOVE: {

                getParent().requestDisallowInterceptTouchEvent(false);
                break;
            }
            case MotionEvent.ACTION_UP: {

                processingGesture = false;

                getParent().requestDisallowInterceptTouchEvent(false);
                break;
            }
            case MotionEvent.ACTION_CANCEL: {

                getParent().requestDisallowInterceptTouchEvent(false);
                break;
            }
        }

        return true;
    }

    private boolean onTouchEventZoom(MotionEvent event) {
        scaleGestureDetector.onTouchEvent(event);

        if (event.getPointerCount() > 1)
            return true;
        final float x = event.getX();
        final float y = event.getY();

        if (!processingGesture) {
            if (x > graphSetup.plotBoundL && x < graphSetup.plotBoundL + graphSetup.plotBoundW && y > graphSetup.plotBoundT && y < graphSetup.plotBoundT + graphSetup.plotBoundH) {
                gestureOnZScale = false;
                zoomState.follows = false;
            } else if (x > graphSetup.zaBoundL && x < graphSetup.zaBoundL + graphSetup.zaBoundW && y > graphSetup.zaBoundT && y < graphSetup.zaBoundT + 2 * graphSetup.zaBoundH)
                gestureOnZScale = true;
            else
                return super.onTouchEvent(event);
        }

        final int action = event.getAction();

        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                panXStart = x;
                panYStart = y;
                panXOrigin = Double.NaN;
                panYOrigin = Double.NaN;
                panWOrigin = Double.NaN;
                panHOrigin = Double.NaN;
                processingGesture = true;
                getParent().requestDisallowInterceptTouchEvent(true);
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                final float dx = x - panXStart;
                final float dy = y - panYStart;

                if (!processingGesture || (dx*dx+dy*dy < 30 && Double.isNaN(panXOrigin)))
                    break;

                if (Double.isNaN(panXOrigin)) {
                    //Start from the displayed range (graphSetup, incl. headroom) unless zoomed, so the first move does not jump
                    if (gestureOnZScale) {
                        panXOrigin = Double.isNaN(zoomState.minZ) ? graphSetup.minZ : zoomState.minZ;
                        panWOrigin = (Double.isNaN(zoomState.maxZ) ? graphSetup.maxZ : zoomState.maxZ) - panXOrigin;
                    } else {
                        panXOrigin = Double.isNaN(zoomState.minX) ? graphSetup.minX : zoomState.minX;
                        panYOrigin = Double.isNaN(zoomState.minY) ? graphSetup.minY : zoomState.minY;
                        panWOrigin = (Double.isNaN(zoomState.maxX) ? graphSetup.maxX : zoomState.maxX) - panXOrigin;
                        panHOrigin = (Double.isNaN(zoomState.maxY) ? graphSetup.maxY : zoomState.maxY) - panYOrigin;
                    }
                }

                if (gestureOnZScale) {
                    zoomState.minZ = Math.max(Math.min(viewXToDataZ(dataZToViewX(panXOrigin) - dx), 1e38), -1e38);
                    zoomState.maxZ = Math.max(Math.min(viewXToDataZ(dataZToViewX(panXOrigin + panWOrigin) - dx), 1e38), -1e38);
                } else {
                    zoomState.minX = Math.max(Math.min(viewXToDataX(dataXToViewX(panXOrigin) - dx), 1e38), -1e38);
                    zoomState.minY = Math.max(Math.min(viewYToDataY(dataYToViewY(panYOrigin) - dy), 1e38), -1e38);
                    zoomState.maxX = Math.max(Math.min(viewXToDataX(dataXToViewX(panXOrigin + panWOrigin) - dx), 1e38), -1e38);
                    zoomState.maxY = Math.max(Math.min(viewYToDataY(dataYToViewY(panYOrigin + panHOrigin) - dy), 1e38), -1e38);
                }

                invalidate();

                getParent().requestDisallowInterceptTouchEvent(true);
                break;
            }
            case MotionEvent.ACTION_UP: {
                if (processingGesture && Double.isNaN(panXOrigin))
                    performClick();

                panXOrigin = Double.NaN;
                panYOrigin = Double.NaN;

                processingGesture = false;

                getParent().requestDisallowInterceptTouchEvent(false);
                break;
            }
            case MotionEvent.ACTION_CANCEL: {
                getParent().requestDisallowInterceptTouchEvent(false);
                break;
            }
        }

        return true;

    }

    public void setColor(int color, int i) {
        this.color[i] = color;
        graphSetup.color.set(i, color);
    }

    public void setLineWidth(double lineWidth, int i) {
        this.lineWidth[i] = lineWidth;
        graphSetup.lineWidth.set(i, (float)lineWidth);
    }

    public void setColorScale(Vector<Integer> scale) {
        if (scale != null && scale.size() > 1) {
            graphSetup.colorScale = scale;
        }
    }

    public void setInterpolateMapColors(boolean interpolate) {
        graphSetup.interpolateMapColors = interpolate;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int widthMode = MeasureSpec.getMode(widthMeasureSpec);
        int widthSize = MeasureSpec.getSize(widthMeasureSpec);
        int heightMode = MeasureSpec.getMode(heightMeasureSpec);
        int heightSize = MeasureSpec.getSize(heightMeasureSpec);
        int height, width;

        //Measure Width
        if (widthMode == MeasureSpec.UNSPECIFIED && heightMode == MeasureSpec.UNSPECIFIED) {
            width = 600;
            height = (int)Math.round(600/aspectRatio);
        } else if (widthMode == MeasureSpec.UNSPECIFIED) {
            height = heightSize;
            width = overrideAspectRatio ? 1 : (int)Math.round(height * aspectRatio);
        } else if (heightMode == MeasureSpec.UNSPECIFIED) {
            width = widthSize;
            height = overrideAspectRatio ? 1 : (int)Math.round(width / aspectRatio);
        } else {
            width = widthSize;
            height = heightSize;
        }
        setMeasuredDimension(width, height);
    }

    //Interface to switch between lines and points
    public void setStyle(Style style, int i) {
        this.style[i] = style;
        graphSetup.style.set(i, style);
    }

    public void setMapWidth(int width, int i) {
        this.mapWidth[i] = width;
    }

    //Interface to set the history length
    public void setHistoryLength(int length) {
        setCurves(length);
        this.historyLength = length;
        this.nCurves = 0;
        histMinX = new double[historyLength];
        histMaxX = new double[historyLength];
        histMinY = new double[historyLength];
        histMaxY = new double[historyLength];
        graphSetup.historyLength = length;
    }

    public void setCurves(int n) {
        nCurves = n;
        graphX = new FloatBufferRepresentation[n];
        graphY = new FloatBufferRepresentation[n];
        timeReferencesX = new ArrayList[n];
        timeReferencesY = new ArrayList[n];
        histMinX = new double[n];
        histMaxX = new double[n];
        histMinY = new double[n];
        histMaxY = new double[n];
        color = new int[n];
        style = new Style[n];
        mapWidth = new int[n];
        for (int i = 0; i < n; i++)
            mapWidth[i] = 0;
        lineWidth = new double[n];
        graphSetup.initSize(nCurves);
    }

    public void setAspectRatio(double aspectRatio) {
        this.aspectRatio = aspectRatio;
    }

    //Any of the four set fixes the plot area; an unset edge defaults to the corresponding edge of the view
    public void setPlotArea(double left, double top, double right, double bottom) {
        plotLeft = left;
        plotTop = top;
        plotRight = right;
        plotBottom = bottom;
        fixedPlotArea = !(Double.isNaN(left) && Double.isNaN(top) && Double.isNaN(right) && Double.isNaN(bottom));
    }

    public boolean hasFixedPlotArea() {
        return fixedPlotArea;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public void setTransparentBackground(boolean transparent) {
        this.transparentBackground = transparent;
    }

    //The plot area of the last frame in view coordinates: left, top, width, height
    public int[] plotBounds() {
        return new int[]{graphSetup.plotBoundL, graphSetup.plotBoundT, graphSetup.plotBoundW, graphSetup.plotBoundH};
    }

    public void setScaleModeX(ScaleMode minMode, double minV, ScaleMode maxMode, double maxV) {
        scaleMinX = minMode;
        scaleMaxX = maxMode;
        minX = minV;
        maxX = maxV;
        if (minMode == ScaleMode.fixed)
            minX = minV;
        else
            minX = Double.POSITIVE_INFINITY;
        if (maxMode == ScaleMode.fixed)
            maxX = maxV;
        else
            maxX = Double.NEGATIVE_INFINITY;
    }

    public void setScaleModeY(ScaleMode minMode, double minV, ScaleMode maxMode, double maxV) {
        scaleMinY = minMode;
        scaleMaxY = maxMode;
        if (minMode == ScaleMode.fixed)
            minY = minV;
        else
            minY = Double.POSITIVE_INFINITY;
        if (maxMode == ScaleMode.fixed)
            maxY = maxV;
        else
            maxY = Double.NEGATIVE_INFINITY;
    }

    public void setScaleModeZ(ScaleMode minMode, double minV, ScaleMode maxMode, double maxV) {
        scaleMinZ = minMode;
        scaleMaxZ = maxMode;
        if (minMode == ScaleMode.fixed)
            minZ = minV;
        else
            minZ = Double.POSITIVE_INFINITY;
        if (maxMode == ScaleMode.fixed)
            maxZ = maxV;
        else
            maxZ = Double.NEGATIVE_INFINITY;
    }

    public void setFollowX(boolean followX) {
        this.followX = followX;
        zoomState.follows = followX;
        if (followX) {
            this.scaleMinX = ScaleMode.fixed;
            this.scaleMaxX = ScaleMode.fixed;
            zoomState.minX = minX;
            zoomState.maxX = maxX;
        }
    }

    public void setTimeRanges(List<Double> trStarts, List<Double> trStops, List<Double> systemTimeReferenceGap) {
        graphSetup.setTimeRanges(trStarts, trStops, systemTimeReferenceGap, plotRenderer);
    }

    //Rescale any non-fixed ranges
    public void rescale() {
        double dataMinX = Double.POSITIVE_INFINITY;
        double dataMaxX = Double.NEGATIVE_INFINITY;
        double dataMinY = Double.POSITIVE_INFINITY;
        double dataMaxY = Double.NEGATIVE_INFINITY;
        double dataMinZ = Double.POSITIVE_INFINITY;
        double dataMaxZ = Double.NEGATIVE_INFINITY;

        for (int i = 0; i < nCurves && i < historyLength; i++) {
            if (!Double.isInfinite(histMinX[i]) && histMinX[i] < dataMinX)
                dataMinX = histMinX[i];
            if (!Double.isInfinite(histMaxX[i]) && histMaxX[i] > dataMaxX)
                dataMaxX = histMaxX[i];
            if (!Double.isInfinite(histMinY[i]) && histMinY[i] < dataMinY)
                dataMinY = histMinY[i];
            if (!Double.isInfinite(histMaxY[i]) && histMaxY[i] > dataMaxY)
                dataMaxY = histMaxY[i];
        }
        if (!Double.isInfinite(histMinZ))
            dataMinZ = histMinZ;
        if (!Double.isInfinite(histMaxZ))
            dataMaxZ = histMaxZ;

        if (timeOnX && absoluteTime && !linearTime && graphSetup.systemTimeReferenceGap.size() > 0)
            dataMaxX += graphSetup.systemTimeReferenceGap.get(graphSetup.systemTimeReferenceGap.size()-1);
        if (timeOnY && absoluteTime && !linearTime && graphSetup.systemTimeReferenceGap.size() > 0)
            dataMaxY += graphSetup.systemTimeReferenceGap.get(graphSetup.systemTimeReferenceGap.size()-1);

        if (timeOnX && !absoluteTime && linearTime && graphSetup.systemTimeReferenceGap.size() > 0)
            dataMaxX -= graphSetup.systemTimeReferenceGap.get(graphSetup.systemTimeReferenceGap.size()-1);
        if (timeOnY && !absoluteTime && linearTime && graphSetup.systemTimeReferenceGap.size() > 0)
            dataMaxY -= graphSetup.systemTimeReferenceGap.get(graphSetup.systemTimeReferenceGap.size()-1);

        if (scaleMinX == ScaleMode.auto || (scaleMinX == ScaleMode.extend && minX > dataMinX))
            minX = dataMinX;
        if (scaleMaxX == ScaleMode.auto || (scaleMaxX == ScaleMode.extend && maxX < dataMaxX))
            maxX = dataMaxX;
        if (scaleMinY == ScaleMode.auto || (scaleMinY == ScaleMode.extend && minY > dataMinY))
            minY = dataMinY;
        if (scaleMaxY == ScaleMode.auto || (scaleMaxY == ScaleMode.extend && maxY < dataMaxY))
            maxY = dataMaxY;
        if (scaleMinZ == ScaleMode.auto || (scaleMinZ == ScaleMode.extend && minZ > dataMinZ))
            minZ = dataMinZ;
        if (scaleMaxZ == ScaleMode.auto || (scaleMaxZ == ScaleMode.extend && maxZ < dataMaxZ))
            maxZ = dataMaxZ;

        if (!Double.isNaN(zoomState.minX) && !Double.isNaN(zoomState.maxX)) {
            if (zoomState.follows && Double.isFinite(dataMaxX) && Double.isFinite(dataMinX)) {
                double w = zoomState.maxX - zoomState.minX;
                zoomState.minX = dataMaxX - w;
                zoomState.maxX = dataMaxX;
            }
        }
    }

    //Add a new graph and (if enabled) push the old graphs back into history
    public void addGraphData(FloatBufferRepresentation[] graphY, double minY, double maxY, FloatBufferRepresentation[] graphX, double minX, double maxX, double minZ, double maxZ, List<ExperimentTimeReferenceSet>[] timeReferencesX, List<ExperimentTimeReferenceSet>[] timeReferencesY) {
        if (graphY == null || graphX == null || graphX[0] == null || graphY[0] == null)
            return;

        if (historyLength > 1) {
            //Push back data in the history
            for (int i = nCurves - 1; i > 0; i--) {
                this.graphY[i] = this.graphY[i - 1];
                this.graphX[i] = this.graphX[i - 1];
                this.timeReferencesY[i] = this.timeReferencesY[i - 1];
                this.timeReferencesX[i] = this.timeReferencesX[i - 1];
                this.histMinX[i] = this.histMinX[i - 1];
                this.histMaxX[i] = this.histMaxX[i - 1];
                this.histMinY[i] = this.histMinY[i - 1];
                this.histMaxY[i] = this.histMaxY[i - 1];
            }

            //History increases
            nCurves++;
            if (nCurves > historyLength) //History full? Limit it.
                nCurves = historyLength;
        }

        for (int i = 0; i < graphY.length; i++) {
            this.graphY[i] = graphY[i];
            this.timeReferencesY[i] = timeReferencesY[i];
            if (i < graphX.length) {
                this.graphX[i] = graphX[i];
                this.timeReferencesX[i] = timeReferencesX[i];
            } else {
                this.graphX[i] = null;
                this.timeReferencesX[i] = null;
            }
        }
        this.histMinX[0] = minX;
        this.histMaxX[0] = maxX;
        this.histMinY[0] = minY;
        this.histMaxY[0] = maxY;
        this.histMinZ = minZ;
        this.histMaxZ = maxZ;

        graphSetup.setData(this.graphX, this.graphY, this.timeReferencesX, this.timeReferencesY, nCurves, style, mapWidth, plotRenderer);

        //Rescale and invalidate to update everything
        this.rescale();
        this.invalidate();
    }

    //This overloads addGraphData to take pure y-data without x data
    public void addGraphData(FloatBufferRepresentation[] graphY, double min, double max) {
        if (graphY == null || graphY[0] == null)
            return;
        //Create standard x data with indices
        if (graphY[0].size == 0) {
            addGraphData(graphY, min, max, graphY, min, max, min, max, new ArrayList[graphY.length], new ArrayList[graphY.length]);
            return;
        }
        FloatBuffer data = ByteBuffer.allocateDirect(graphY[0].size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        graphY[0].data.position(0);
        for (int i = 0; i < graphY[0].size; i++)
            data.put((float)i);

        FloatBufferRepresentation[] graphX = new FloatBufferRepresentation[graphY.length];
        for (int i = 0; i < graphY.length; i++)
            graphX[i] = null;
        graphX[0] = new FloatBufferRepresentation(data, 0, graphY[0].size);

        //Call the full addGraphData with the artificial x data
        addGraphData(graphY, min, max, graphX, 0, graphY[0].size-1, Double.NaN, Double.NaN, new ArrayList[graphY.length], new ArrayList[graphY.length]);
    }

    public String getUnitX() {
        return unitX;
    }

    public String getUnitY() {
        return unitY;
    }

    public String getUnitZ() {
        return unitZ;
    }

    public String getUnitYX() {
        return unitYX;
    }

    public String getLabelAndUnitX() {
        if (unitX != null && !unitX.isEmpty())
            return labelX +  " (" + unitX + ")";
        else
            return labelX;
    }

    public String getLabelAndSystemTimeRangeX(double min, double max, double systemTimeOffset) {
        if (timeReferencesX != null && timeReferencesX.length > 0 && timeReferencesX[0] != null && timeReferencesX[0].size() > 0 && !Double.isNaN(min) && !Double.isNaN(max)) {
            int offset = TimeZone.getDefault().getRawOffset();
            int hours = offset / (60*60*1000);
            int minutes = (Math.abs(offset) / (60*1000)) % 60;
            String offsetStr = String.format(Locale.US, "%+d:%02d", hours, minutes);
            return labelX + " (UTC" + offsetStr + ")";
        }else
            return labelX;
    }

    public String getLabelAndUnitY() {
        if (unitY != null && !unitY.isEmpty())
            return labelY +  " (" + unitY + ")";
        else
            return labelY;
    }

    public String getLabelAndSystemTimeRangeY(double min, double max, double systemTimeOffset) {
        if (timeReferencesY != null && timeReferencesY.length > 0 && timeReferencesY[0] != null && timeReferencesY[0].size() > 0 && !Double.isNaN(min) && !Double.isNaN(max)) {
            int offset = TimeZone.getDefault().getRawOffset();
            int hours = offset / (60*60*1000);
            int minutes = (Math.abs(offset) / (60*1000)) % 60;
            String offsetStr = String.format(Locale.US, "%+d:%02d", hours, minutes);
            return labelY + " (UTC" + offsetStr + ")";
        } else
            return labelY;
    }

    public String getLabelAndUnitZ() {
        if (unitZ != null && !unitZ.isEmpty())
            return labelZ +  " (" + unitZ + ")";
        else
            return labelZ;
    }

    //The zoomed range of an axis for "Keep this view?": "t: 2.0 s to 4.5 s" with the numbers as the tic labels show them
    //(display unit, clock times on a time axis in system time); null if the axis is not zoomed
    public String zoomRangeLine(int axis) {
        double min, max;
        String label, unit;
        boolean isTime, log;
        int precision;
        switch (axis) {
            case AXIS_X: min = zoomState.minX; max = zoomState.maxX; label = labelX; unit = unitX; isTime = timeOnX; log = logX; precision = xPrecision; break;
            case AXIS_Y: min = zoomState.minY; max = zoomState.maxY; label = labelY; unit = unitY; isTime = timeOnY; log = logY; precision = yPrecision; break;
            default: min = zoomState.minZ; max = zoomState.maxZ; label = labelZ; unit = unitZ; isTime = false; log = logZ; precision = zPrecision; break;
        }
        if (Double.isNaN(min) || Double.isNaN(max))
            return null;
        double offset = isTime && absoluteTime ? systemTimeOffset(axis) : 0.0;
        boolean clock = isTime && offset > 0;
        double dMin = toDisplay(axis, min), dMax = toDisplay(axis, max);
        Tic[] tics = isConverted(axis) ? getTics(dMin, dMax, maxXRegularTics, log, false, 0) : getTics(min, max, maxXRegularTics, log, isTime, offset);
        int ticPrecision = 0;
        for (Tic tic : tics)
            ticPrecision = Math.max(ticPrecision, tic.precision);
        String from = formatTic(new Tic(min, dMin, ticPrecision), precision, isTime, offset);
        String to = formatTic(new Tic(max, dMax, ticPrecision), precision, isTime, offset);
        if (!clock && unit != null && !unit.isEmpty()) {
            from += " " + unit;
            to += " " + unit;
        }
        return getContext().getString(R.string.applyZoomRange, label == null ? "" : label, from, to);
    }

    //Seconds to add to experiment time for the clock labels of a time axis, 0 without a time reference
    private double systemTimeOffset(int axis) {
        if (axis == AXIS_X)
            return (timeOnX && timeReferencesX != null && timeReferencesX.length > 0 && timeReferencesX[0] != null && timeReferencesX[0].size() > 0) ? (timeReferencesX[0].get(0).systemTime*0.001 - timeReferencesX[0].get(0).experimentTime) : 0.0;
        if (axis == AXIS_Y)
            return (timeOnY && timeReferencesY != null && timeReferencesY.length > 0 && timeReferencesY[0] != null && timeReferencesY[0].size() > 0) ? (timeReferencesY[0].get(0).systemTime*0.001 - timeReferencesY[0].get(0).experimentTime) : 0.0;
        return 0.0;
    }

    //Interface to set axis labels; the unit strings are the experiment's symbols
    public void setLabel(String labelX, String labelY, String labelZ, String unitX, String unitY, String unitZ, String unitYX) {
        this.labelX = labelX;
        this.labelY = labelY;
        this.labelZ = labelZ;
        this.unitX = unitX;
        this.unitY = unitY;
        this.unitZ = unitZ;
        this.unitYX = unitYX;
        experimentUnitSymbols[AXIS_X] = unitX;
        experimentUnitSymbols[AXIS_Y] = unitY;
        experimentUnitSymbols[AXIS_Z] = unitZ;
    }

    //The logical units per axis (null for a text unit); resets the display units to the experiment's
    public void setUnitIds(String idX, String idY, String idZ) {
        unitIds[AXIS_X] = idX;
        unitIds[AXIS_Y] = idY;
        unitIds[AXIS_Z] = idZ;
        for (int axis = 0; axis < 3; axis++)
            displayUnitIds[axis] = unitIds[axis];
    }

    public String getUnitId(int axis) {
        return unitIds[axis];
    }

    public String getDisplayUnitId(int axis) {
        return displayUnitIds[axis];
    }

    //A referenced unit with a quantity, unless the axis shows a clock (units.md, "Elements that are not converted")
    public boolean isAxisConvertible(int axis) {
        if (unitIds[axis] == null || !Units.isConvertible(unitIds[axis]))
            return false;
        boolean timeAxis = axis == AXIS_X ? timeOnX : (axis == AXIS_Y && timeOnY);
        return !(timeAxis && absoluteTime);
    }

    //What the unit dialog does: show the axis in another unit of the same quantity
    public void setDisplayUnit(int axis, String id) {
        if (!isAxisConvertible(axis) || !Units.sameQuantity(unitIds[axis], id))
            return;
        displayUnitIds[axis] = id;
        String symbol = id.equals(unitIds[axis]) ? experimentUnitSymbols[axis] : Units.symbol(getResources(), id);
        switch (axis) {
            case AXIS_X: unitX = symbol; break;
            case AXIS_Y: unitY = symbol; break;
            default: unitZ = symbol; break;
        }
        invalidate();
    }

    //Whether the axis is shown in a unit other than the experiment's
    public boolean isConverted(int axis) {
        return unitIds[axis] != null && displayUnitIds[axis] != null && !displayUnitIds[axis].equals(unitIds[axis]) && isAxisConvertible(axis);
    }

    //A position on the axis in the display unit (scale and offset)
    public double toDisplay(int axis, double v) {
        return isConverted(axis) ? Units.convert(v, unitIds[axis], displayUnitIds[axis]) : v;
    }

    public double fromDisplay(int axis, double v) {
        return isConverted(axis) ? Units.convert(v, displayUnitIds[axis], unitIds[axis]) : v;
    }

    //The display factor of the axis (a difference in the display unit per difference in the experiment's)
    public double displayScale(int axis) {
        return isConverted(axis) ? Units.scale(unitIds[axis], displayUnitIds[axis]) : 1.0;
    }

    //Interface to define a time axis
    public void setTimeAxes(boolean timeOnX, boolean timeOnY) {
        this.timeOnX = timeOnX;
        this.timeOnY = timeOnY;
        graphSetup.timeOnX = timeOnX;
        graphSetup.timeOnY = timeOnY;
    }

    //Interface to switch time axis to system time
    public void setAbsoluteTime(boolean absoluteTime) {
        if (style[0] == Style.mapXY)
            return;
        this.absoluteTime = absoluteTime;
        graphSetup.absoluteTime = absoluteTime;
        this.rescale();
        this.invalidate();
    }

    //Interface to switch the internal time data to a timestamp since 1970
    public void setLinearTime(boolean linearTime) {
        this.linearTime = linearTime;
        graphSetup.linearTime = linearTime;
        this.rescale();
        this.invalidate();
    }

    //Interface to select if the red time markers should be visible
    public void setHideTimeMarkers(boolean hideTimeMarkers) {
        this.hideTimeMarkers = hideTimeMarkers;
        graphSetup.hideTimeMarkers = hideTimeMarkers;
        this.invalidate();
    }

    //Interface to prevent scientific notation
    public void setSuppressScientificNotation(boolean suppressScientificNotation) {
        this.suppressScientificNotation = suppressScientificNotation;
        this.invalidate();
    }

    //Interface to configure logarithmic scales
    public void setLogScale(boolean logX, boolean logY, boolean logZ) {
        this.logX = logX;
        this.logY = logY;
        this.logZ = logZ;
        graphSetup.logX = logX;
        graphSetup.logY = logY;
        graphSetup.logZ = logZ;
    }

    public void setPrecision(int xPrecision, int yPrecision, int zPrecision) {
        this.xPrecision = xPrecision;
        this.yPrecision = yPrecision;
        this.zPrecision = zPrecision;
    }

    private double getTimeStepFromRange(double range, double maxTics) {
        int baseUnit;
        if (range < 60) {
            baseUnit = 1; //seconds
        } else if (range < 60*60) {
            baseUnit = 60; //Minutes
        } else if (range < 24*60*60) {
            baseUnit = 60*60; //Hours
        } else {
            baseUnit = 24*60*60; //Days
        }

        double steps = range/baseUnit; //How many steps would there be with step times baseUnit?
        double step;

        //Depending on how many steps we would have, increase or decrease the step in "natural" factors to stay within maxTics
        if (steps * 12 <= maxTics)
            step = baseUnit / 12.0; //day steps => 2 hour steps, hour steps => 5 minute steps, minute steps => 5 second steps, second steps should not match here within reasonable tic numbers for a 60 second range
        else if (steps * 6 <= maxTics)
            step = baseUnit / 6.0; //day steps => 4 hour steps, hour steps => 10 minute steps, minute steps => 10 second steps, second steps should not match here within reasonable tic numbers for a 60 second range
        else if (steps * 4 <= maxTics)
            step = baseUnit / 4.0; //day steps => 6 hour steps, hour steps => 15 minute steps, minute steps => 15 second steps, second steps should not match here within reasonable tic numbers for a 60 second range
        else if (steps * 2 <= maxTics)
            step = baseUnit / 2.0; //day steps => 12 hour steps, hour steps => 30 minute steps, minute steps => 30 second steps, second steps should not match here within reasonable tic numbers for a 60 second range
        else if (steps <= maxTics)
            step = baseUnit; //should not match here within reasonable tic numbers for a 60 second range
        else if (steps <= maxTics * 2.0)
            step = baseUnit * 2.0; //day steps => 2 day steps, hour steps => 2 hour steps, minute steps => 2 minute steps, second steps => 2 second steps
        else if (steps <= maxTics * 5.0)
            step = baseUnit * 5.0; //day steps => 5 day steps, hour steps => 5 hour steps, minute steps => 5 minute steps, second steps => 5 second steps
        else if (steps <= maxTics * 10.0)
            step = baseUnit * 10.0; //day steps => 10 day steps, hour steps => 10 hour steps, minute steps => 10 minute steps, second steps => 10 second steps - usually the next unit should kick in here...
        else if (steps <= maxTics * 20.0)
            step = baseUnit * 20.0; //day steps => 10 day steps, hour steps => 10 hour steps, minute steps => 10 minute steps, second steps => 10 second steps - usually the next unit should kick in here...
        else if (steps <= maxTics * 50.0)
            step = baseUnit * 50.0; //day steps => 10 day steps, hour steps => 10 hour steps, minute steps => 10 minute steps, second steps => 10 second steps - usually the next unit should kick in here...
        else if (steps <= maxTics * 100.0)
            step = baseUnit * 100.0; //day steps => 10 day steps, hour steps => 10 hour steps, minute steps => 10 minute steps, second steps => 10 second steps - usually the next unit should kick in here...
        else if (steps <= maxTics * 200.0)
            step = baseUnit * 200.0; //day steps => 10 day steps, hour steps => 10 hour steps, minute steps => 10 minute steps, second steps => 10 second steps - usually the next unit should kick in here...
        else if (steps <= maxTics * 500.0)
            step = baseUnit * 500.0; //day steps => 10 day steps, hour steps => 10 hour steps, minute steps => 10 minute steps, second steps => 10 second steps - usually the next unit should kick in here...
        else
            step = baseUnit * 1000.0; //day steps => 10 day steps, hour steps => 10 hour steps, minute steps => 10 minute steps, second steps => 10 second steps - usually the next unit should kick in here...
        if (step < 1.0)
            step = 1.0;
        return step;
    }

    //The "nice" step between the major tics of a linear axis of the given range with at most maxTics tics, and the
    //number of decimals the labels at that step need: {step, precision}. Shared with the scale element, which lays
    //its automatic tics out like a graph axis (phyphox-docs views/drawing.md, "Tics").
    public static double[] linearTicStep(double range, int maxTics) {
        int exponent = (int)Math.floor(Math.log10(range)) - 1;
        double stepFactor = Math.pow(10, exponent); //First estimate how large the steps between our tics should be as a power of ten
        double steps = range/stepFactor; //How many steps would there be with step times stepfactor?
        double step = 1.;
        int precision = 0;

        //Depending on how many steps we would have, increase the step factor to stay within maxTics
        if (steps <= maxTics) {
            step = 1 * stepFactor;
            precision = -exponent;
        } else if (steps <= maxTics * 2) {
            step = 2*stepFactor;
            precision = -exponent;
        } else if (steps <= maxTics * 5) {
            step = 5*stepFactor;
            precision = -exponent;
        } else if (steps <= maxTics * 10) {
            step = 10*stepFactor;
            precision = -exponent-1;
        } else if (steps <= maxTics * 20) {
            step = 20*stepFactor;
            precision = -exponent-1;
        } else if (steps <= maxTics * 50) {
            step = 50*stepFactor;
            precision = -exponent-1;
        } else if (steps <= maxTics * 100) {
            step = 100 * stepFactor;
            precision = -exponent-2;
        }
        return new double[]{step, precision};
    }

    //Helper function that figures out where to put tics on an axis
    //Takes the min and max of that axis, a maximum count of tics, whether the axis is supposed to
    // be logarithmic and whether it is showing experiment time or system time (starting at the
    // given offset timestamp since 1970 in milliseconds if non-zero)
    private Tic[] getTics(double min, double max, int maxTics, boolean log, boolean isTime, double systemTimeOffset){
        if (!(max > min))
            return new Tic[0]; //Invalid axis. No tics
        if (Double.isInfinite(min) || Double.isNaN(min) || Double.isInfinite(max) || Double.isNaN(max))
            return new Tic[0];  //Invalid axis. No tics
        if (log) { //Logarithmic axis. This needs logic of its own... We do not consider time here - wouldn't make sense.
            if (min < 0) //negative values do not work for logarithmic axes
                return new Tic[0];
            double logMax = Math.log10(max); //Store the log of the max and min value
            double logMin = Math.log10(min);

            int digitRange = (int)(Math.ceil(logMax)-Math.floor(logMin)); //The range of the axis in terms of the number of digits its labels have (well, actually it's the exponent, you know what I mean..?)

            //we will just set up tics at powers of ten: 0.1, 1, 10, 100 etc.
            if (digitRange < 1) //Range to short for this naive tic algorithm
                return new Tic[0];

            int precision = -(int)Math.floor(logMin);
            double first = Math.pow(10, Math.floor(logMin)); //The first tic above min
            Tic[] tics;  //The array to hold the tics

            if (digitRange < 3) { //Very small range - we will multiple steps inbetween: 1 2 5 10 20 50 100 200 500 ...
                tics = new Tic[3 * digitRange];
                for (int i = 0; i < digitRange; i++) {
                    tics[3 * i] = new Tic(first, precision);
                    tics[3 * i + 1] = new Tic(2 * first, precision);
                    tics[3 * i + 2] = new Tic(5 * first, precision);
                    first *= 10;
                    precision -= 1;
                }
            } else if (digitRange < 4) { //Small range - we will have a step inbetween: 1 5 10 50 100 500 ...
                tics =  new Tic[2*digitRange];
                for (int i = 0; i < digitRange; i++) {
                    tics[2*i] = new Tic(first, precision);
                    tics[2*i+1] = new Tic(5*first, precision);
                    first *= 10;
                    precision -= 1;
                }
            } else { //Regular range - we will do powers of ten
                int magStep = 1; //If we cover huge scales we might want to do larger steps...
                while (digitRange > maxTics * magStep) //Do we have more than max tics? Increase step size then.
                    magStep++;
                double magFactor = Math.pow(10, magStep);
                tics = new Tic[digitRange/magStep+1];
                for (int i = 0; i <= digitRange / magStep; i++) { //Fill the array with powers of ten
                    tics[i] = new Tic(first, precision);
                    first *= magFactor;
                    precision -= magStep;
                }
            }

            return tics; //Done
        }

        //Basic non-logarithmic algorithm
        int precision = 0;
        double range = max-min; //axis range
        double step = 1.; //The step size to be determined.
        if (isTime && systemTimeOffset > 0) {
            step = getTimeStepFromRange(range, maxTics);
        } else {
            double[] stepAndPrecision = linearTicStep(range, maxTics);
            step = stepAndPrecision[0];
            precision = (int) stepAndPrecision[1];
        }

        //ok how many (integer) steps exactly?
        int iSteps = (int)Math.ceil(range/step);

        double first;
        if (systemTimeOffset > 0) {
            double alignedOffset = systemTimeOffset + TimeZone.getDefault().getRawOffset()/1000.0; //DateFormat takes care of the time zone, but we still want to align the tics with the local time to get the tics on 00:00, 12:00 etc instead of 01:00, 13:00 etc.
            first = Math.ceil((alignedOffset + min) / step) * step - alignedOffset; //Value of the first tic
        } else
            first = Math.ceil((min)/step)*step; //Value of the first tic
        Tic[] tics = new Tic[iSteps]; //Array to hold the tics

        //Generate the tics by stepping up from the first tic
        for (int i = 0; i < iSteps; i++) {
            tics[i] = new Tic(first + i * step, precision);
        }

        return tics; //Done
    }

    //Tics of an axis shown in another unit: nice numbers in the display unit, placed at the matching positions
    private Tic[] getDisplayTics(int axis, double min, double max, int maxTics, boolean log) {
        Tic[] tics = getTics(toDisplay(axis, min), toDisplay(axis, max), maxTics, log, false, 0);
        for (int i = 0; i < tics.length; i++)
            tics[i] = new Tic(fromDisplay(axis, tics[i].value), tics[i].value, tics[i].precision);
        return tics;
    }

    String formatTic(Tic tic, int precision, boolean isTime, double systemTimeOffset) {
        if (isTime && systemTimeOffset > 0) {
            double alignedOffset = systemTimeOffset + TimeZone.getDefault().getRawOffset()/1000.0;
            if (Math.abs(Math.round(tic.value + alignedOffset) % (24*60*60)) < 0.0001) //If the time stamp is on 00:00:00, we show the date instead
                return DateFormat.getDateInstance().format(new Date((long)((systemTimeOffset + tic.value) * 1000)));
            else
                return DateFormat.getTimeInstance().format(new Date((long)((systemTimeOffset + tic.value) * 1000)));
        }

        double shown = tic.display;
        if (precision < 0 && (shown == 0 || ((Math.abs(shown) < 10000) && (Math.abs(shown) >= 0.0001))))
            return String.format("%." + Math.max(tic.precision, 0) + "f", shown);
        else {
            try {
                return String.format("%." + (precision < 0 ? 3 : precision) + (suppressScientificNotation ? "f" : "g"), shown);
            } catch (ArrayIndexOutOfBoundsException e) {
                //Workaround for Java bug https://bugs.java.com/bugdatabase/view_bug.do?bug_id=6469160 as occuring for example on Samsung Galaxy S6
                return String.format("%." + (precision < 0 ? 3 : precision) + "f", shown);
            }
        }
    }

    public double dataXToViewX(double dx) {
        if (logX)
            return  (Math.log(dx/graphSetup.minX))/(Math.log(graphSetup.maxX/graphSetup.minX))*(graphSetup.plotBoundW-1)+graphSetup.plotBoundL;
        else
            return (dx-graphSetup.minX)/(graphSetup.maxX-graphSetup.minX)*(graphSetup.plotBoundW-1)+graphSetup.plotBoundL;
    }

    public double dataYToViewY(double dy) {
        if (logY)
            return graphSetup.plotBoundH+graphSetup.plotBoundT-(Math.log(dy/graphSetup.minY))/(Math.log(graphSetup.maxY/graphSetup.minY))*(graphSetup.plotBoundH-1);
        else
            return graphSetup.plotBoundH+graphSetup.plotBoundT-(dy-graphSetup.minY)/(graphSetup.maxY-graphSetup.minY)*(graphSetup.plotBoundH-1);
    }

    public double dataZToViewX(double dz) {
        if (logZ)
            return  (Math.log(dz/graphSetup.minZ))/(Math.log(graphSetup.maxZ/graphSetup.minZ))*(graphSetup.zaBoundW-1)+graphSetup.zaBoundL;
        else
            return (dz-graphSetup.minZ)/(graphSetup.maxZ-graphSetup.minZ)*(graphSetup.zaBoundW-1)+graphSetup.zaBoundL;
    }

    public double viewXToDataX(double vx) {
        if (logX)
            return Math.pow((graphSetup.maxX/graphSetup.minX),(vx-graphSetup.plotBoundL)/(graphSetup.plotBoundW-1))*graphSetup.minX;
        else
            return graphSetup.minX+(vx-graphSetup.plotBoundL)*(graphSetup.maxX-graphSetup.minX)/(graphSetup.plotBoundW-1);
    }

    public double viewYToDataY(double vy) {
        if (logY)
            return Math.pow((graphSetup.maxY/graphSetup.minY),(graphSetup.plotBoundH+graphSetup.plotBoundT-vy)/(graphSetup.plotBoundH-1))*graphSetup.minY;
        else
            return graphSetup.minY + (graphSetup.plotBoundH+graphSetup.plotBoundT-vy)*(graphSetup.maxY-graphSetup.minY)/(graphSetup.plotBoundH-1);
    }

    public double viewXToDataZ(double vx) {
        if (logZ)
            return Math.pow((graphSetup.maxZ/graphSetup.minZ),(vx-graphSetup.zaBoundL)/(graphSetup.zaBoundW-1))*graphSetup.minZ;
        else
            return graphSetup.minZ+(vx-graphSetup.zaBoundL)*(graphSetup.maxZ-graphSetup.minZ)/(graphSetup.zaBoundW-1);
    }

    private double offsetFromExperimentTime(double v) {
        if (graphSetup.trStarts == null || graphSetup.systemTimeReferenceGap == null || graphSetup.systemTimeReferenceGap.isEmpty())
            return 0.0;
        if (absoluteTime && !linearTime) {
            int i = 0;
            while (i + 1 < graphSetup.trStarts.size() && graphSetup.trStarts.get(i + 1) < v)
                i++;
            return graphSetup.systemTimeReferenceGap.get(i);
        } else if (linearTime && !absoluteTime) {
            int i = 0;
            while (i + 1 < graphSetup.trStarts.size() && i + 1 < graphSetup.systemTimeReferenceGap.size() && graphSetup.trStarts.get(i + 1) + graphSetup.systemTimeReferenceGap.get(i+1) < v)
                i++;
            return -graphSetup.systemTimeReferenceGap.get(i);
        }
        return 0.0;
    }

    private double offsetFromSystemTime(double v) {
        if (graphSetup.trStarts == null || graphSetup.systemTimeReferenceGap == null || graphSetup.systemTimeReferenceGap.isEmpty())
            return 0.0;
        if (absoluteTime && !linearTime) {
            int i = 0;
            while (i + 1 < graphSetup.trStarts.size() && i + 1 < graphSetup.systemTimeReferenceGap.size() && graphSetup.trStarts.get(i + 1) + graphSetup.systemTimeReferenceGap.get(i + 1) < v)
                i++;
            return graphSetup.systemTimeReferenceGap.get(i);
        } else if (linearTime && !absoluteTime) {
            int i = 0;
            while (i + 1 < graphSetup.trStarts.size() && i + 1 < graphSetup.systemTimeReferenceGap.size() && graphSetup.trStarts.get(i + 1) < v)
                i++;
            return -graphSetup.systemTimeReferenceGap.get(i);
        }
        return 0.0;
    }

    //Symmetric range around a single value v: 5 % of its magnitude, one unit if v is zero, a factor of 1.05 on a log axis
    private static double[] openZeroRange(double v, boolean log) {
        if (log && v > 0)
            return new double[]{v / 1.05, v * 1.05};
        double half = v == 0 ? 1.0 : Math.abs(v) * 0.05;
        return new double[]{v - half, v + half};
    }

    //Decimals needed to show v exactly, capped at four
    private static int singleValuePrecision(double v) {
        for (int p = 0; p < 4; p++) {
            double scaled = v * Math.pow(10, p);
            if (Math.abs(scaled - Math.round(scaled)) < 1e-6)
                return p;
        }
        return 4;
    }

    private static boolean isInvalid(float v) {
        return Float.isNaN(v) || Float.isInfinite(v) || v < -3.3e38f; //DataBuffer tags NaN and infinities as -3.4e38f for the shaders
    }

    //Classify the data against the current plot range. Requires the bounds set on graphSetup for this frame.
    //Scans newest points first and stops at the first visible one, so a graph that shows data pays almost nothing.
    private void updateDataStatus() {
        boolean anyData = false;
        boolean anyValid = false;
        double nearestD = Double.POSITIVE_INFINITY;
        nearestVX = Double.NaN;
        nearestVY = Double.NaN;
        arrowAngle = Double.NaN;
        arrowRect = null;
        final double l = graphSetup.plotBoundL;
        final double r = graphSetup.plotBoundL + graphSetup.plotBoundW;
        final double t = graphSetup.plotBoundT;
        final double b = graphSetup.plotBoundT + graphSetup.plotBoundH;

        FloatBufferRepresentation lastValidX = null; //Curves without their own x data share the x of the next curve, like PlotRenderer.drawFrame
        for (int i = graphY.length - 1; i >= 0; i--) {
            if (graphX[i] != null)
                lastValidX = graphX[i];
            if (style[i] == Style.mapZ)
                continue;
            final FloatBufferRepresentation fbY = graphY[i];
            final FloatBufferRepresentation fbX = lastValidX;
            if (fbY == null)
                continue;
            if (fbY.size > 0 || (fbX != null && fbX.size > 0))
                anyData = true;
            if (fbX == null || fbX.data == null || fbY.data == null)
                continue;
            FloatBufferRepresentation[] locks = FloatBufferRepresentation.ordered(fbX, fbY);
            synchronized (locks[0].lock) {
                synchronized (locks[1].lock) {
                    int n = Math.min(fbX.size, fbY.size);
                    for (int j = n - 1; j >= 0; j--) {
                        float xf = fbX.data.get(fbX.offset + j);
                        float yf = fbY.data.get(fbY.offset + j);
                        if (isInvalid(xf) || isInvalid(yf))
                            continue;
                        anyValid = true;
                        double x = xf;
                        double y = yf;
                        if (timeOnX)
                            x += offsetFromExperimentTime(x);
                        if (timeOnY)
                            y += offsetFromExperimentTime(y);
                        if (x >= graphSetup.minX && x <= graphSetup.maxX && y >= graphSetup.minY && y <= graphSetup.maxY) {
                            dataStatus = DataStatus.ok;
                            return;
                        }
                        //Not visible. Remember it if it is the one closest to the plot area, so an arrow can point there.
                        double vx = (logX && x <= 0) ? l - 1e6 : dataXToViewX(x);
                        double vy = (logY && y <= 0) ? b + 1e6 : dataYToViewY(y);
                        if (Double.isNaN(vx) || Double.isNaN(vy))
                            continue;
                        double dx = vx < l ? l - vx : Math.max(vx - r, 0);
                        double dy = vy < t ? t - vy : Math.max(vy - b, 0);
                        double d = dx * dx + dy * dy;
                        if (d < nearestD) {
                            nearestD = d;
                            nearestVX = vx;
                            nearestVY = vy;
                        }
                    }
                }
            }
        }

        if (!anyData)
            dataStatus = DataStatus.noData;
        else if (!anyValid)
            dataStatus = DataStatus.noValidData;
        else
            dataStatus = DataStatus.noDataInRange;
    }

    //Centered note in the plot area; for data outside the range an arrow next to it points towards the nearest point
    private void drawDataStatus(Canvas canvas, Resources res, int graphL, int graphT, int graphW, int graphH) {
        String text = switch (dataStatus) {
            case noValidData -> res.getString(R.string.graph_no_valid_data);
            case noDataInRange -> res.getString(R.string.graph_no_data_in_range);
            default -> res.getString(R.string.graph_no_data);
        };
        float textSize = paint.getTextSize();
        float cx = graphL + graphW / 2.f;
        float cy = graphT + graphH / 2.f;
        boolean arrow = dataStatus == DataStatus.noDataInRange && !Double.isNaN(nearestVX) && !Double.isNaN(nearestVY);
        float arrowLength = arrow ? textSize * 1.2f : 0.f;
        float gap = arrow ? textSize * 0.5f : 0.f;

        canvas.save();
        canvas.clipRect(graphL, graphT, graphL + graphW, graphT + graphH);
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(160);
        paint.setTextAlign(Paint.Align.CENTER);
        float textWidth = paint.measureText(text);
        float textCenterX = cx - (gap + arrowLength) / 2.f;
        canvas.drawText(text, textCenterX, cy + textSize * 0.35f, paint);
        if (arrow) {
            float ax = textCenterX + textWidth / 2.f + gap + arrowLength / 2.f;
            float half = arrowLength / 2.f;
            float head = arrowLength * 0.35f;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(textSize * 0.1f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            arrowAngle = Math.toDegrees(Math.atan2(nearestVY - cy, nearestVX - cx));
            arrowRect = new RectF(ax - half, cy - half, ax + half, cy + half);
            canvas.rotate((float) arrowAngle, ax, cy);
            canvas.drawLine(ax - half, cy, ax + half, cy, paint);
            canvas.drawLine(ax + half, cy, ax + half - head, cy - head, paint);
            canvas.drawLine(ax + half, cy, ax + half - head, cy + head, paint);
        }
        paint.setAlpha(255);
        canvas.restore();
    }

    @Override
    //Draw the graph!
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        Resources res = getResources();

        paint.setTextSize(Helper.getUserSelectedGraphSetting(getContext(), Helper.GraphField.TEXT_SIZE));
        int nightModelFlags = res.getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;

        switch (nightModelFlags){
            case Configuration.UI_MODE_NIGHT_YES:
                paint.setColor(res.getColor(R.color.phyphox_white_100));
                break;
            case Configuration.UI_MODE_NIGHT_NO:
                paint.setColor(res.getColor(R.color.phyphox_black_80));
                break;
            case Configuration.UI_MODE_NIGHT_UNDEFINED:
                paint.setColor(res.getColor(R.color.phyphox_white_100));
                break;
        }
        paint.setStrokeWidth(1);
        paint.setAlpha(255);
        paint.setStyle(Paint.Style.FILL);

        double workingMinX = Double.isNaN(zoomState.minX) ? minX : zoomState.minX;
        double workingMaxX = Double.isNaN(zoomState.maxX) ? maxX : zoomState.maxX;
        double workingMinY = Double.isNaN(zoomState.minY) ? minY : zoomState.minY;
        double workingMaxY = Double.isNaN(zoomState.maxY) ? maxY : zoomState.maxY;
        double workingMinZ = Double.isNaN(zoomState.minZ) ? minZ : zoomState.minZ;
        double workingMaxZ = Double.isNaN(zoomState.maxZ) ? maxZ : zoomState.maxZ;;

        //Do we need a zscale?
        boolean zScale = false;
        for (int i = 0; i < style.length; i++) {
            if (style[i] == Style.mapXY)
                zScale = true;
        }

        //Headroom: 5 % of the range at each end that comes from the data (auto/extend and not zoomed). A fixed end and a
        //zoomed or followed range are shown exactly as set.
        if (!logX && !zScale && !timeOnX) {
            double extraX = (workingMaxX - workingMinX) * 0.05;
            if (Double.isNaN(zoomState.minX) && scaleMinX != ScaleMode.fixed)
                workingMinX -= extraX;
            if (Double.isNaN(zoomState.maxX) && scaleMaxX != ScaleMode.fixed)
                workingMaxX += extraX;
        }
        if (!logY && !zScale && !timeOnY) {
            double extraY = (workingMaxY - workingMinY) * 0.05;
            if (Double.isNaN(zoomState.minY) && scaleMinY != ScaleMode.fixed)
                workingMinY -= extraY;
            if (Double.isNaN(zoomState.maxY) && scaleMaxY != ScaleMode.fixed)
                workingMaxY += extraY;
        }

        //Time axis should auto-extend to the actually measured time range
        if (timeOnX && !linearTime && Double.isNaN(zoomState.minX) && Double.isNaN(zoomState.maxX) && scaleMinX == ScaleMode.auto && scaleMaxX == ScaleMode.auto) {
            if (graphSetup.trStarts != null && graphSetup.trStarts.size() > 0 && graphSetup.trStarts.get(0) < workingMinX)
                workingMinX = graphSetup.trStarts.get(0);
            if (graphSetup.trStops != null && graphSetup.trStops.size() > 0 && graphSetup.trStops.get(graphSetup.trStops.size()-1) > workingMaxX)
                workingMaxX = graphSetup.trStops.get(graphSetup.trStops.size()-1);
        }
        if (timeOnY && !linearTime && Double.isNaN(zoomState.minY) && Double.isNaN(zoomState.maxY) && scaleMinY == ScaleMode.auto && scaleMaxY == ScaleMode.auto) {
            if (graphSetup.trStarts != null && graphSetup.trStarts.size() > 0 && graphSetup.trStarts.get(0) < workingMinY)
                workingMinY = graphSetup.trStarts.get(0);
            if (graphSetup.trStops != null && graphSetup.trStops.size() > 0 && graphSetup.trStops.get(graphSetup.trStops.size()-1) > workingMaxY)
                workingMaxY = graphSetup.trStops.get(graphSetup.trStops.size()-1);
        }

        //All values on an axis identical (or a fixed range with min = max) leaves a zero range and nothing could be drawn.
        //Open it up around the value so the point is visible and mark it with a single tic at that value. This only
        //touches the working range of this frame, so auto/extend ranges keep following the data.
        Tic singleTicX = null;
        Tic singleTicY = null;
        if (Double.isFinite(workingMinX) && workingMinX == workingMaxX) {
            singleTicX = new Tic(workingMinX, toDisplay(AXIS_X, workingMinX), singleValuePrecision(toDisplay(AXIS_X, workingMinX)));
            double[] range = openZeroRange(workingMinX, logX);
            workingMinX = range[0];
            workingMaxX = range[1];
        }
        if (Double.isFinite(workingMinY) && workingMinY == workingMaxY) {
            singleTicY = new Tic(workingMinY, toDisplay(AXIS_Y, workingMinY), singleValuePrecision(toDisplay(AXIS_Y, workingMinY)));
            double[] range = openZeroRange(workingMinY, logY);
            workingMinY = range[0];
            workingMaxY = range[1];
        }

        //On log scales zero is a problem. We just set a minimum which works for most plots.
        //However, this is a compromise.
        if (logX && workingMinX < 0.000001)
            workingMinX = 0.000001;
        if (logY && workingMinY < 0.000001)
            workingMinY = 0.000001;
        if (logZ && workingMinZ < 0.000001)
            workingMinZ = 0.000001;

        double systemTimeOffsetX = absoluteTime ? systemTimeOffset(AXIS_X) : 0.0;
        double systemTimeOffsetY = absoluteTime ? systemTimeOffset(AXIS_Y) : 0.0;

        int maxXTics = timeOnX && absoluteTime ? maxXTimeTics : maxXRegularTics;
        int maxYTics = timeOnY && absoluteTime ? maxYTimeTics : maxYRegularTics;
        int maxZTics = maxZRegularTics;

        //Generate the tics (in the display unit where an axis is converted)
        Tic[] xTics = singleTicX != null ? new Tic[]{singleTicX} : (isConverted(AXIS_X) && !(timeOnX && absoluteTime) ? getDisplayTics(AXIS_X, workingMinX, workingMaxX, maxXTics, logX) : getTics(workingMinX, workingMaxX, maxXTics, logX, timeOnX, systemTimeOffsetX));
        Tic[] yTics = singleTicY != null ? new Tic[]{singleTicY} : (isConverted(AXIS_Y) && !(timeOnY && absoluteTime) ? getDisplayTics(AXIS_Y, workingMinY, workingMaxY, maxYTics, logY) : getTics(workingMinY, workingMaxY, maxYTics, logY, timeOnY, systemTimeOffsetY));
        Tic[] zTics = null;
        if (zScale)
            zTics = isConverted(AXIS_Z) ? getDisplayTics(AXIS_Z, workingMinZ, workingMaxZ, maxZTics, logZ) : getTics(workingMinZ, workingMaxZ, maxZTics, logZ, false, 0);

        if(!showColorScaleForColorMapChart)
            zScale = false;

        //Calculate area...
        int w = this.getWidth();
        int h = this.getHeight();

        //Consider room for the labels and the tics
        int graphB = (int)(res.getDimensionPixelSize(R.dimen.graph_font)*1.3);
        if (labelX != null)
            graphB += (int)(res.getDimensionPixelSize(R.dimen.graph_font)*1.3);
        int graphL = 0;
        int graphT = 0;
        for (Tic tic : yTics) {
            double tw = paint.measureText(formatTic(tic, yPrecision, timeOnY, systemTimeOffsetY)) + res.getDimension(R.dimen.graph_font) / 2.;
            if (tw > graphL)
                graphL = (int)Math.ceil(tw);
        }
        if (labelY != null)
            graphL += (int)(res.getDimensionPixelSize(R.dimen.graph_font)*1.2);

        int graphW = w-graphL;
        int graphH = h-graphB;
        int graphR = w; //right edge of the plot area

        //Calculate space for z scale if necessary
        int zScaleH = 0;
        if (zScale) {
            zScaleH = (int)(res.getDimensionPixelSize(R.dimen.graph_font)*1.2);
            graphT += 3.5*zScaleH;
            graphH -= graphT;
        }

        //A fixed plot area overrides the automatic layout: the fractions refer to the whole view, and labels, tics,
        //the colour scale and the title are drawn in the margins that remain and dropped where they do not fit
        boolean drawXTicLabels = true, drawYTicLabels = true, drawTitle = false;
        boolean drawXLabel = labelX != null, drawYLabel = labelY != null;
        int ticRowH = (int)(res.getDimensionPixelSize(R.dimen.graph_font)*1.3);
        if (fixedPlotArea) {
            int neededL = graphL - (labelY != null ? (int)(res.getDimensionPixelSize(R.dimen.graph_font)*1.2) : 0); //the y tic labels alone
            graphL = (int)Math.round((Double.isNaN(plotLeft) ? 0. : plotLeft) * w);
            graphT = (int)Math.round((Double.isNaN(plotTop) ? 0. : plotTop) * h);
            graphR = (int)Math.round((Double.isNaN(plotRight) ? 1. : plotRight) * w);
            int bottom = (int)Math.round((Double.isNaN(plotBottom) ? 1. : plotBottom) * h);
            graphW = Math.max(graphR - graphL, 1);
            graphH = Math.max(bottom - graphT, 1);
            graphB = h - bottom;
            drawXTicLabels = graphB >= ticRowH;
            drawXLabel = labelX != null && graphB >= 2 * ticRowH;
            drawYTicLabels = graphL >= neededL;
            drawYLabel = labelY != null && graphL >= neededL + (int)(res.getDimensionPixelSize(R.dimen.graph_font)*1.2);
            if (zScale && graphT < 3.5*zScaleH) {
                zScale = false;
                zScaleH = 0;
            }
            drawTitle = title != null && !title.isEmpty() && graphT - (zScale ? 3.5*zScaleH : 0) >= ticRowH;
        }

        //The GL surface below only guarantees its content within the plot bounds, so fill the margins here
        if (!transparentBackground) {
            int labelColor = paint.getColor();
            paint.setColor(res.getColor(Helper.isDarkTheme(res) ? R.color.phyphox_black_60 : R.color.phyphox_white_100));
            canvas.drawRect(0, 0, graphL, h, paint);
            canvas.drawRect(graphL, h-graphB, w, h, paint);
            canvas.drawRect(graphR, 0, w, h, paint);
            canvas.drawRect(graphL, zScale ? zScaleH : 0, graphR, graphT, paint);
            paint.setColor(labelColor);
        }

        //Report axis ranges to graph
        graphSetup.setDataBounds((float)workingMinX, (float)workingMaxX, (float)workingMinY, (float)workingMaxY, (float)workingMinZ, (float)workingMaxZ);
        graphSetup.setPlotBounds(graphL, graphT, graphW, graphH);
        graphSetup.setZAxisBounds(graphL, 0, graphW, zScaleH);
        graphSetup.setTics(xTics, yTics, zTics, plotRenderer);
        plotRenderer.notifyUpdateTimeRanges();

        //Labels for the tics. A tic can sit on the plot border (fixed ranges, zoom), so labels are kept within the
        //plot's width and the view's height instead of being clipped there.
        Rect textBounds = new Rect();
        List<String> xLabels = new ArrayList<>(), yLabels = new ArrayList<>(), zLabels = new ArrayList<>();
        paint.setTextAlign(Paint.Align.CENTER);
        for (Tic tic : xTics) {
            if (!drawXTicLabels)
                break;
            if (tic.value < workingMinX || tic.value > workingMaxX)
                continue;
            String text = formatTic(tic, xPrecision, timeOnX, systemTimeOffsetX);
            xLabels.add(text);
            float halfWidth = paint.measureText(text) / 2.f;
            float x = (float) Math.max(graphL + halfWidth, Math.min(dataXToViewX(tic.value), graphR - halfWidth));
            canvas.drawText(text, x, h-graphB+(float)(res.getDimensionPixelSize(R.dimen.graph_font)*1.1), paint);
        }
        paint.setTextAlign(Paint.Align.RIGHT);
        for (Tic tic : yTics) {
            if (!drawYTicLabels)
                break;
            if (tic.value < workingMinY || tic.value > workingMaxY)
                continue;
            String text = formatTic(tic, yPrecision, timeOnY, systemTimeOffsetY);
            yLabels.add(text);
            paint.getTextBounds(text, 0, text.length(), textBounds);
            float y = (float) Math.max(graphT - textBounds.top, Math.min(dataYToViewY(tic.value) + res.getDimensionPixelSize(R.dimen.graph_font)*0.4, h - graphB - textBounds.bottom));
            canvas.drawText(text, graphL-(float)(res.getDimensionPixelSize(R.dimen.graph_font)*0.2), y, paint);
        }
        if (zScale) {
            paint.setTextAlign(Paint.Align.CENTER);
            for (Tic tic : zTics) {
                if (tic.value < workingMinZ || tic.value > workingMaxZ)
                    continue;
                String text = formatTic(tic, zPrecision, false, 0);
                zLabels.add(text);
                float halfWidth = paint.measureText(text) / 2.f;
                float x = (float) Math.max(graphL + halfWidth, Math.min(dataZToViewX(tic.value), graphR - halfWidth));
                canvas.drawText(text, x, zScaleH+(float)(res.getDimensionPixelSize(R.dimen.graph_font)*1.1), paint);
            }
        }
        lastXTicLabels = xLabels.toArray(new String[0]);
        lastYTicLabels = yLabels.toArray(new String[0]);
        lastZTicLabels = zLabels.toArray(new String[0]);

        //Labels. Their drawn text (plus a slop) takes the unit taps, anything else outside the plot leaves the maximized
        //graph (InteractiveGraphView), so the rectangles are what the hit test uses.
        paint.setTextAlign(Paint.Align.CENTER);
        if (drawTitle) {
            paint.setFakeBoldText(true);
            canvas.drawText(title, graphL+graphW/2, graphT-(float)(res.getDimensionPixelSize(R.dimen.graph_font)*0.4), paint);
            paint.setFakeBoldText(false);
        }
        float font = res.getDimensionPixelSize(R.dimen.graph_font);
        float slop = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 12, res.getDisplayMetrics());
        axisHitRects[AXIS_X] = null;
        axisHitRects[AXIS_Y] = null;
        axisHitRects[AXIS_Z] = null;
        if (drawXLabel) {
            String text = timeOnX && absoluteTime ? getLabelAndSystemTimeRangeX(workingMinX, workingMaxX, systemTimeOffsetX) : getLabelAndUnitX();
            float cx = graphL+graphW/2, baseline = h-(int)(font*0.3), halfWidth = paint.measureText(text) / 2;
            canvas.drawText(text, cx, baseline, paint);
            axisHitRects[AXIS_X] = new RectF(cx - halfWidth - slop, baseline - font - slop, cx + halfWidth + slop, baseline + 0.3f * font + slop);
        }
        if (drawYLabel) {
            String text = timeOnY && absoluteTime ? getLabelAndSystemTimeRangeY(workingMinY, workingMaxY, systemTimeOffsetY) : getLabelAndUnitY();
            float cy = graphH / 2 + graphT, halfWidth = paint.measureText(text) / 2;
            canvas.save();
            canvas.rotate(-90, font, cy);
            canvas.drawText(text, font, cy, paint);
            canvas.restore();
            axisHitRects[AXIS_Y] = new RectF(-slop, cy - halfWidth - slop, 1.3f * font + slop, cy + halfWidth + slop);
        }
        if (zScale && labelZ != null) {
            String text = getLabelAndUnitZ();
            float cx = graphL+graphW/2, baseline = zScaleH+(int)(font*2.4), halfWidth = paint.measureText(text) / 2;
            canvas.drawText(text, cx, baseline, paint);
            axisHitRects[AXIS_Z] = new RectF(cx - halfWidth - slop, baseline - font - slop, cx + halfWidth + slop, baseline + 0.3f * font + slop);
        }

        //Draw rect around graph

        paint.setStrokeWidth(Helper.getUserSelectedGraphSetting(getContext(), Helper.GraphField.BORDER_WIDTH));
        paint.setAlpha(255);
        paint.setStrokeCap(Paint.Cap.SQUARE);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawRect(graphL + 1, graphT+1, graphR - 1, h - graphB - 1, paint);
        if (zScale)
            canvas.drawRect(graphL + 1, 1, graphR - 1, zScaleH - 1, paint);

        updateDataStatus();
        if (dataStatus != DataStatus.ok)
            drawDataStatus(canvas, res, graphL, graphT, graphW, graphH);

        //Update the marker if a datapoint has been selected
        for (int i = 0; i < maxPicked; i++) {
            if (pickedPointIndex[i] >= 0) {
                double xi, yi, zi, vxi, vyi, d;
                try {
                    xi = graphSetup.dataSets.get(pickedPointGraphIndex[i]).fbX.data.get(graphSetup.dataSets.get(pickedPointGraphIndex[i]).fbX.offset + pickedPointIndex[i]);
                    yi = graphSetup.dataSets.get(pickedPointGraphIndex[i]).fbY.data.get(graphSetup.dataSets.get(pickedPointGraphIndex[i]).fbX.offset + pickedPointIndex[i]);

                    if (graphSetup.dataSets.size() > pickedPointGraphIndex[i]+1 && graphSetup.dataSets.get(pickedPointGraphIndex[i]+1).style == Style.mapZ) {
                        zi = graphSetup.dataSets.get(pickedPointGraphIndex[i]+1).fbY.data.get(graphSetup.dataSets.get(pickedPointGraphIndex[i]+1).fbY.offset + pickedPointIndex[i]);
                    } else
                        zi = Double.NaN;

                    if (timeOnX)
                        xi += offsetFromExperimentTime(xi);
                    if (timeOnY)
                        yi += offsetFromExperimentTime(yi);

                    vxi = dataXToViewX(xi);
                    vyi = dataYToViewY(yi);

                    pointInfoListener.showPointInfo((float) vxi, (float) vyi, (float) xi, (float) yi, (float) zi, i);
                } catch (Exception e) {
                    pointInfoListener.hidePointInfo(i);
                }
            } else {
                pointInfoListener.hidePointInfo(i);
            }
        }


        //Draw graph in OpenGL
        plotRenderer.requestRender();

    }
}

