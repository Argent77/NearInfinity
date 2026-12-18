// Near Infinity - An Infinity Engine Browser and Editor
// Copyright (C) 2001 Jon Olav Hauglid
// See LICENSE.txt for license information

package org.infinity.resource.cre.editor;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * An immutable collection of rendered frames for a single overlay BAM, organized in cycles.
 * <p>
 * Each frame is an image with an anchor point ("center"). The anchor of an overlay frame must denote the same world
 * position as the anchor of the creature frame it accompanies, so that overlay and creature line up when the engine
 * draws both at the creature position.
 * </p>
 */
public final class OverlayFrameSet {
  /** A single frame: an ARGB image and its anchor point. */
  public static final class Frame {
    private final BufferedImage image;
    private final int centerX;
    private final int centerY;

    private Frame(BufferedImage image, int centerX, int centerY) {
      this.image = image;
      this.centerX = centerX;
      this.centerY = centerY;
    }

    /** Returns the frame image. The returned instance is shared and must not be modified. */
    public BufferedImage getImage() {
      return image;
    }

    public int getCenterX() {
      return centerX;
    }

    public int getCenterY() {
      return centerY;
    }
  }

  /** Collects frames and creates an {@link OverlayFrameSet}. */
  public static final class Builder {
    private final Map<Integer, Map<Integer, Frame>> cycles = new TreeMap<>();

    /**
     * Sets the frame at the specified position. The image is copied. An image of type
     * {@link BufferedImage#TYPE_BYTE_INDEXED} keeps its palette indices, which the exporter uses as they are if the
     * palette of the image equals the palette of the BAM; other images are converted to ARGB. Cycles and frames are
     * created on demand, but the final set must not contain gaps (see {@link #addCycle(int)} for cycles without
     * frames).
     *
     * @param cycle  cycle index (zero-based).
     * @param index  frame index within the cycle (zero-based).
     * @param image  frame image, at least 1x1 pixels. Transparent pixels are not drawn by the engine.
     * @param centerX horizontal anchor position within the image coordinate system.
     * @param centerY vertical anchor position within the image coordinate system.
     * @return this builder.
     * @throws IllegalArgumentException if an index is negative or the image is empty.
     */
    public Builder set(int cycle, int index, BufferedImage image, int centerX, int centerY) {
      Objects.requireNonNull(image, "image");
      if (cycle < 0 || index < 0) {
        throw new IllegalArgumentException("Negative cycle or frame index");
      }
      if (image.getWidth() < 1 || image.getHeight() < 1) {
        throw new IllegalArgumentException("Empty frame image");
      }
      final BufferedImage copy;
      if (image.getType() == BufferedImage.TYPE_BYTE_INDEXED && image.getColorModel() instanceof IndexColorModel) {
        // palette indices are kept as they are
        copy = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_BYTE_INDEXED,
            (IndexColorModel) image.getColorModel());
        copy.getRaster().setRect(image.getRaster());
      } else {
        copy = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_ARGB);
        final Graphics2D g = copy.createGraphics();
        try {
          g.drawImage(image, 0, 0, null);
        } finally {
          g.dispose();
        }
      }
      cycles.computeIfAbsent(cycle, k -> new TreeMap<>()).put(index, new Frame(copy, centerX, centerY));
      return this;
    }

    /**
     * Declares the cycle without adding frames. Shipped BAMs contain cycles without frames, and so can the overlay.
     *
     * @param cycle cycle index (zero-based).
     * @return this builder.
     * @throws IllegalArgumentException if the index is negative.
     */
    public Builder addCycle(int cycle) {
      if (cycle < 0) {
        throw new IllegalArgumentException("Negative cycle index");
      }
      cycles.computeIfAbsent(cycle, k -> new TreeMap<>());
      return this;
    }

    /**
     * Sets a placeholder frame at the specified position: a fully transparent 1x1 pixel image anchored at the origin.
     * It is the form shipped overlays use for animations in which the weapon is not drawn.
     *
     * @return this builder.
     */
    public Builder setEmpty(int cycle, int index) {
      return set(cycle, index, new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB), 0, 0);
    }

    /**
     * Creates the frame set.
     *
     * @throws IllegalStateException if a cycle index or a frame index within a cycle is missing.
     */
    public OverlayFrameSet build() {
      final List<List<Frame>> list = new ArrayList<>();
      for (final Map.Entry<Integer, Map<Integer, Frame>> cycle : cycles.entrySet()) {
        if (cycle.getKey() != list.size()) {
          throw new IllegalStateException("Missing cycle " + list.size());
        }
        final List<Frame> frames = new ArrayList<>();
        for (final Map.Entry<Integer, Frame> frame : cycle.getValue().entrySet()) {
          if (frame.getKey() != frames.size()) {
            throw new IllegalStateException("Missing frame " + frames.size() + " in cycle " + cycle.getKey());
          }
          frames.add(frame.getValue());
        }
        list.add(Collections.unmodifiableList(frames));
      }
      return new OverlayFrameSet(Collections.unmodifiableList(list));
    }
  }

  private final List<List<Frame>> cycles;

  private OverlayFrameSet(List<List<Frame>> cycles) {
    this.cycles = cycles;
  }

  /** Returns the number of cycles. */
  public int getCycleCount() {
    return cycles.size();
  }

  /** Returns the number of frames in the specified cycle. */
  public int getFrameCount(int cycle) {
    return cycles.get(cycle).size();
  }

  /** Returns the frame at the specified position. */
  public Frame getFrame(int cycle, int index) {
    return cycles.get(cycle).get(index);
  }
}
