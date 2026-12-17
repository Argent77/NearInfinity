// Near Infinity - An Infinity Engine Browser and Editor
// Copyright (C) 2001 Jon Olav Hauglid
// See LICENSE.txt for license information

package org.infinity.resource.cre.editor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import org.infinity.resource.cre.decoder.util.SpriteUtils;
import org.infinity.resource.graphics.BamV1Decoder;
import org.infinity.resource.key.ResourceEntry;
import org.infinity.util.tuples.Couple;

/**
 * Checks weapon overlay BAMs against the creature BAM they accompany.
 * <p>
 * Findings of {@link Severity#ERROR} mean that the overlay cannot be used as is. Findings of
 * {@link Severity#WARNING} point at deviations from the structure of the creature BAM that occur in shipped game
 * data as well (an overlay may use one-frame placeholder cycles for animations in which the weapon is not drawn). The
 * game engine takes the cycle and the frame of the overlay from the creature animation: a cycle index beyond the cycle
 * count of the overlay selects its first cycle, and a frame index beyond the frame count of a cycle wraps around
 * (default of the engine's animation cell; determined from the engine code, not tested in game).
 * </p>
 */
public final class OverlayBamValidator {
  /** Maximum frame dimension and anchor range supported by the BAM V1 format. */
  private static final int MAX_DIMENSION = 0xffff;

  public enum Severity {
    ERROR, WARNING
  }

  /** A single validation result. */
  public static final class Finding {
    private final Severity severity;
    private final String message;

    private Finding(Severity severity, String message) {
      this.severity = severity;
      this.message = message;
    }

    public Severity getSeverity() {
      return severity;
    }

    public String getMessage() {
      return message;
    }

    @Override
    public String toString() {
      return severity + ": " + message;
    }
  }

  /**
   * Returns the transparent palette index, determined as the legacy BAM decoder does: the first palette entry of the
   * magic color "green" ({@code 0x00ff00}) if there is one, otherwise index 0.
   *
   * @param palette the BAM palette (RGB in the lower 24 bits).
   */
  public static int getTransparentIndex(int[] palette) {
    for (int i = 0; i < palette.length; i++) {
      if ((palette[i] & 0xffffff) == 0x00ff00) {
        return i;
      }
    }
    return 0;
  }

  /** Returns whether the list contains at least one finding of severity {@link Severity#ERROR}. */
  public static boolean hasErrors(List<Finding> findings) {
    return findings.stream().anyMatch(f -> f.getSeverity() == Severity.ERROR);
  }

  /**
   * Validates a set of rendered frames. The set must provide, for every cycle and frame of the creature BAM, an
   * overlay frame. This is a sufficient rule, not the only one the engine may tolerate (see class description).
   *
   * @param baseCycleFrameCounts number of frames of each cycle of the creature BAM.
   * @param frames               the rendered overlay frames.
   * @return the findings. Empty if the set is valid.
   */
  public static List<Finding> validate(int[] baseCycleFrameCounts, OverlayFrameSet frames) {
    Objects.requireNonNull(baseCycleFrameCounts, "baseCycleFrameCounts");
    Objects.requireNonNull(frames, "frames");
    final List<Finding> retVal = new ArrayList<>();

    if (frames.getCycleCount() < baseCycleFrameCounts.length) {
      retVal.add(new Finding(Severity.ERROR,
          "Overlay has " + frames.getCycleCount() + " cycles, the creature BAM has " + baseCycleFrameCounts.length));
    } else if (frames.getCycleCount() > baseCycleFrameCounts.length) {
      retVal.add(new Finding(Severity.WARNING, "Overlay has " + (frames.getCycleCount() - baseCycleFrameCounts.length)
          + " more cycles than the creature BAM"));
    }

    for (int cycle = 0; cycle < frames.getCycleCount(); cycle++) {
      if (cycle < baseCycleFrameCounts.length) {
        final int expected = baseCycleFrameCounts[cycle];
        final int actual = frames.getFrameCount(cycle);
        if (actual < expected) {
          retVal.add(new Finding(Severity.ERROR,
              "Cycle " + cycle + " has " + actual + " frames, the creature BAM has " + expected));
        } else if (actual > expected) {
          retVal.add(new Finding(Severity.WARNING,
              "Cycle " + cycle + " has " + actual + " frames, the creature BAM has " + expected));
        }
      }
      for (int index = 0; index < frames.getFrameCount(cycle); index++) {
        final OverlayFrameSet.Frame frame = frames.getFrame(cycle, index);
        final String where = "Cycle " + cycle + ", frame " + index + ": ";
        if (frame.getImage().getWidth() > MAX_DIMENSION || frame.getImage().getHeight() > MAX_DIMENSION) {
          retVal.add(new Finding(Severity.ERROR, where + "image is too large"));
        }
        if (frame.getCenterX() < Short.MIN_VALUE || frame.getCenterX() > Short.MAX_VALUE
            || frame.getCenterY() < Short.MIN_VALUE || frame.getCenterY() > Short.MAX_VALUE) {
          retVal.add(new Finding(Severity.ERROR, where + "anchor is out of range"));
        }
      }
    }
    return retVal;
  }

  /**
   * Validates an existing overlay BAM resource, for example a shipped one.
   *
   * @param baseEntry    the creature BAM.
   * @param overlayEntry the overlay BAM.
   * @return the findings. Empty if the overlay matches the creature BAM.
   */
  public static List<Finding> validate(ResourceEntry baseEntry, ResourceEntry overlayEntry) {
    Objects.requireNonNull(baseEntry, "baseEntry");
    Objects.requireNonNull(overlayEntry, "overlayEntry");
    final List<Finding> retVal = new ArrayList<>();

    final Couple<BamV1Decoder, BamV1Decoder.BamV1Control> base = SpriteUtils.loadBamDecoderController(baseEntry);
    final Couple<BamV1Decoder, BamV1Decoder.BamV1Control> overlay = SpriteUtils.loadBamDecoderController(overlayEntry);
    if (base == null) {
      retVal.add(new Finding(Severity.ERROR, baseEntry.getResourceName() + " is not a readable legacy BAM"));
    }
    if (overlay == null) {
      retVal.add(new Finding(Severity.ERROR, overlayEntry.getResourceName() + " is not a readable legacy BAM"));
    }
    if (base == null || overlay == null) {
      return retVal;
    }

    final int baseTransparent = getTransparentIndex(base.getValue1().getPalette());
    final int overlayTransparent = getTransparentIndex(overlay.getValue1().getPalette());
    if (baseTransparent != overlayTransparent) {
      retVal.add(new Finding(Severity.ERROR, "Transparent palette index differs from the creature BAM ("
          + overlayTransparent + " instead of " + baseTransparent + ")"));
    }
    if (!Arrays.equals(base.getValue1().getPalette(), overlay.getValue1().getPalette())) {
      retVal.add(new Finding(Severity.WARNING, "Palette differs from the creature BAM"));
    }

    final BamV1Decoder.BamV1Control baseControl = base.getValue1();
    final BamV1Decoder.BamV1Control overlayControl = overlay.getValue1();
    if (overlayControl.cycleCount() < baseControl.cycleCount()) {
      retVal.add(new Finding(Severity.WARNING,
          "Overlay has " + overlayControl.cycleCount() + " cycles, the creature BAM has " + baseControl.cycleCount()));
    }
    for (int cycle = 0, count = Math.min(baseControl.cycleCount(), overlayControl.cycleCount()); cycle < count;
        cycle++) {
      final int expected = baseControl.cycleFrameCount(cycle);
      final int actual = overlayControl.cycleFrameCount(cycle);
      // one-frame cycles are placeholders for animations without weapon
      if (actual != expected && actual > 1) {
        retVal.add(new Finding(Severity.WARNING,
            "Cycle " + cycle + " has " + actual + " frames, the creature BAM has " + expected));
      }
    }
    return retVal;
  }

  private OverlayBamValidator() {
  }
}
