package com.fret.bgsub;

import ij.IJ;
import ij.ImagePlus;
import ij.gui.DialogListener;
import ij.gui.GenericDialog;
import ij.plugin.filter.ExtendedPlugInFilter;
import ij.plugin.filter.PlugInFilterRunner;
import ij.process.FloatProcessor;
import ij.process.ImageProcessor;

import java.awt.AWTEvent;

/**
 * Subtract Background Plus
 * ------------------------
 * A clean, artifact-free background subtraction for ImageJ/Fiji.
 *
 * <p>Motivation: ImageJ's built-in "Subtract Background..." internally shrinks the
 * image (min-pooling) for large radii and re-enlarges the estimated background by
 * bilinear interpolation. In flat, low-signal (dark) regions this produces visible
 * block / wave artifacts, and the default 3x3 pre-smoothing can add negative halos.
 * This plugin estimates the background at <b>full resolution</b> with optional (off
 * by default) pre-smoothing, so dark images stay clean.</p>
 *
 * <p>Methods (see {@link BgCore.Method}):</p>
 * <ul>
 *   <li><b>Rolling ball (full resolution)</b> – grayscale opening with a hemispherical
 *       structuring element; the faithful Sternberg rolling ball, no shrink.</li>
 *   <li><b>Sliding paraboloid (separable, fast)</b> – separable parabolic opening,
 *       O(n) per scan line, full resolution. Recommended for large images/stacks.</li>
 *   <li><b>Morphological opening (flat disk)</b> – flat disk structuring element.</li>
 * </ul>
 *
 * <p>The plugin works on 8-bit, 16-bit and 32-bit grayscale images and stacks. All
 * computation is done in float (CONVERT_TO_FLOAT) and converted back by ImageJ.</p>
 *
 * @author yugo8849, with assistance from Claude (Anthropic)
 * @version 0.1.2
 */
public class Subtract_Background_Plus implements ExtendedPlugInFilter, DialogListener {

    private static final int FLAGS =
            DOES_8G | DOES_16 | DOES_32 |
            CONVERT_TO_FLOAT |
            SNAPSHOT |
            PARALLELIZE_STACKS |
            KEEP_PREVIEW;

    // Persistent parameters across invocations
    private static String methodLabel = BgCore.Method.ROLLING_BALL.label;
    private static double radius = 50.0;
    private static boolean lightBackground = false;
    private static boolean createBackground = false;
    private static double presmoothSigma = 2.0;   // ESSENTIAL: prevents "ball imprint" artifacts
    private static double postsmoothSigma = 0.0;   // optional background smoothing
    private static int shrink = 1;

    private ImagePlus imp;
    private int nPasses = 1;
    private int pass = 0;

    @Override
    public int setup(String arg, ImagePlus imp) {
        this.imp = imp;
        return FLAGS;
    }

    @Override
    public int showDialog(ImagePlus imp, String command, PlugInFilterRunner pfr) {
        GenericDialog gd = new GenericDialog("Subtract Background Plus");
        gd.addChoice("Method:", BgCore.Method.labels(), methodLabel);
        gd.addNumericField("Radius (pixels):", radius, 1);
        gd.addNumericField("Smoothing sigma (px):", presmoothSigma, 1);
        gd.addNumericField("Background post-smoothing sigma (px):", postsmoothSigma, 1);
        gd.addCheckbox("Light background (dark objects)", lightBackground);
        gd.addCheckbox("Create background (don't subtract)", createBackground);
        gd.addNumericField("Shrink factor (ball/disk; 1 = full res):", shrink, 0);
        gd.addMessage("Full-resolution estimation (no shrink/interpolation): no block/wave\n"
                + "artifacts in dark images. Smoothing sigma >= ~1-2 prevents 'ball imprint'\n"
                + "domes; set 0 only on already-smooth images.\n"
                + "Tip: 'Sliding paraboloid' is the fastest clean option for large stacks.");
        gd.addPreviewCheckbox(pfr);
        gd.addDialogListener(this);

        gd.showDialog();
        if (gd.wasCanceled()) return DONE;
        return IJ.setupDialog(imp, FLAGS);
    }

    @Override
    public boolean dialogItemChanged(GenericDialog gd, AWTEvent e) {
        methodLabel = gd.getNextChoice();
        radius = gd.getNextNumber();
        presmoothSigma = gd.getNextNumber();
        postsmoothSigma = gd.getNextNumber();
        lightBackground = gd.getNextBoolean();
        createBackground = gd.getNextBoolean();
        shrink = (int) gd.getNextNumber();
        if (radius <= 0 || gd.invalidNumber()) return false;
        if (presmoothSigma < 0) presmoothSigma = 0;
        if (postsmoothSigma < 0) postsmoothSigma = 0;
        if (shrink < 1) shrink = 1;
        return true;
    }

    @Override
    public void run(ImageProcessor ip) {
        FloatProcessor fp = (FloatProcessor) ip; // guaranteed by CONVERT_TO_FLOAT
        int w = fp.getWidth();
        int h = fp.getHeight();
        float[] px = (float[]) fp.getPixels();   // result is written back here

        BgCore.Params p = new BgCore.Params();
        p.method = BgCore.Method.fromLabel(methodLabel);
        p.radius = radius;
        p.presmoothSigma = presmoothSigma;
        p.postsmoothSigma = postsmoothSigma;
        p.shrink = Math.max(1, shrink);

        // Work array fed to the estimator. For "light background", negate so that
        // dark objects on a bright field become bright objects on a dark field;
        // the result then carries the objects as positive deviations on a flat zero.
        float[] in = new float[px.length];
        if (lightBackground) {
            for (int i = 0; i < px.length; i++) in[i] = -px[i];
        } else {
            System.arraycopy(px, 0, in, 0, px.length);
        }

        float[] bg = BgCore.computeBackground(in, w, h, p);

        if (createBackground) {
            if (lightBackground) {
                for (int i = 0; i < px.length; i++) px[i] = -bg[i];
            } else {
                System.arraycopy(bg, 0, px, 0, px.length);
            }
        } else {
            for (int i = 0; i < px.length; i++) px[i] = in[i] - bg[i];
        }

        if (pass == 0 && IJ.debugMode) {
            IJ.log("[SubtractBackgroundPlus] method=" + p.method + " radius=" + p.radius
                    + " presmoothSigma=" + p.presmoothSigma + " postsmoothSigma=" + p.postsmoothSigma
                    + " shrink=" + p.shrink + " light=" + lightBackground);
        }
        pass++;
    }

    @Override
    public void setNPasses(int nPasses) {
        this.nPasses = nPasses;
        this.pass = 0;
    }
}
