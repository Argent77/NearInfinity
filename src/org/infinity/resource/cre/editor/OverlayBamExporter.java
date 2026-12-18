// Near Infinity - An Infinity Engine Browser and Editor
// Copyright (C) 2001 Jon Olav Hauglid
// See LICENSE.txt for license information

package org.infinity.resource.cre.editor;

import java.awt.Point;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.awt.image.IndexColorModel;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import org.infinity.resource.ResourceFactory;
import org.infinity.resource.cre.decoder.util.SpriteUtils;
import org.infinity.resource.graphics.BamV1Decoder;
import org.infinity.resource.graphics.PseudoBamDecoder;
import org.infinity.resource.key.ResourceEntry;
import org.infinity.util.tuples.Couple;

/**
 * Writes rendered weapon frames as a legacy (V1) overlay BAM.
 * <p>
 * The overlay reuses the palette and the transparent palette index of the creature BAM it accompanies. All shipped
 * overlays of the {@code 0x8###} slots do this, the shipped overlays of the {@code 0x2100} slot carry their own
 * palette (checked in Baldur's Gate: Enhanced Edition, Baldur's Gate II: Enhanced Edition and Icewind Dale: Enhanced
 * Edition), so reuse is a choice of the exporter and not known to be required by the engine. Frames are reduced to
 * that palette, so a pixel is drawn either with the nearest palette color or not at all.
 * </p>
 * <p>
 * Known limitation: the engine builds the weapon palette from the colors of the equipped item. It replaces seven
 * ranges of twelve palette entries each, starting at index 4 (indices 4 to 87), so pixels that map into those indices
 * can be tinted in game. The exporter does not avoid them. Whether the engine also derives the entries from index 88
 * on from these ranges, as the sprite decoder does for creature palettes, was not determined.
 * </p>
 */
public final class OverlayBamExporter {
  /**
   * Exports the frames as overlay BAM.
   *
   * @param overlay the overlay to create, from {@link WeaponOverlayLayout#resolve}.
   * @param frames  the rendered frames. They must pass {@link OverlayBamValidator#validate(int[], OverlayFrameSet)}
   *                without errors.
   * @param output  path of the BAM file to write. An existing file is overwritten.
   * @throws IllegalArgumentException if the frames do not match the creature BAM.
   * @throws IllegalStateException    if the creature BAM of the open game cannot be used as palette source.
   * @throws Exception                if the BAM could not be written.
   */
  public static void export(WeaponOverlayLayout.Overlay overlay, OverlayFrameSet frames, Path output)
      throws Exception {
    Objects.requireNonNull(overlay, "overlay");
    Objects.requireNonNull(frames, "frames");
    Objects.requireNonNull(output, "output");

    final ResourceEntry baseEntry = ResourceFactory.getResourceEntry(overlay.getBaseResource());
    final Couple<BamV1Decoder, BamV1Decoder.BamV1Control> base = baseEntry != null
        ? SpriteUtils.loadBamDecoderController(baseEntry) : null;
    if (base == null) {
      throw new IllegalStateException("Creature BAM is not available: " + overlay.getBaseResource());
    }

    final List<OverlayBamValidator.Finding> findings = OverlayBamValidator
        .validate(overlay.getBaseCycleFrameCounts(), frames);
    if (OverlayBamValidator.hasErrors(findings)) {
      throw new IllegalArgumentException(findings.stream()
          .filter(f -> f.getSeverity() == OverlayBamValidator.Severity.ERROR)
          .map(OverlayBamValidator.Finding::getMessage).collect(Collectors.joining("; ")));
    }

    export(frames, base.getValue1().getPalette(), output);
  }

  /**
   * Exports the frames as legacy (V1) BAM with the specified palette. The transparent palette index is derived like
   * {@link OverlayBamValidator#getTransparentIndex(int[])}. Frames that are indexed images with exactly this palette
   * keep their palette indices, all other frames are reduced to the nearest palette color (transparent pixels use the
   * transparent index).
   *
   * @param frames  the frames; the set must not be empty.
   * @param palette the 256 palette entries (RGB in the lower 24 bits).
   * @param output  path of the BAM file to write. An existing file is overwritten.
   * @throws IllegalArgumentException if the palette does not have 256 entries.
   * @throws Exception                if the BAM could not be written.
   */
  public static void export(OverlayFrameSet frames, int[] palette, Path output) throws Exception {
    Objects.requireNonNull(frames, "frames");
    Objects.requireNonNull(palette, "palette");
    Objects.requireNonNull(output, "output");
    if (palette.length != 256) {
      throw new IllegalArgumentException("Unsupported palette size: " + palette.length);
    }
    final int transparentIndex = OverlayBamValidator.getTransparentIndex(palette);
    final IndexColorModel colorModel = createColorModel(palette);

    final PseudoBamDecoder decoder = new PseudoBamDecoder();
    decoder.setOption(PseudoBamDecoder.OPTION_INT_RLEINDEX, transparentIndex);
    final PseudoBamDecoder.PseudoBamControl control = decoder.createControl();
    final Map<Integer, Integer> colorCache = new HashMap<>();
    for (int cycle = 0; cycle < frames.getCycleCount(); cycle++) {
      final int[] indices = new int[frames.getFrameCount(cycle)];
      for (int i = 0; i < indices.length; i++) {
        final OverlayFrameSet.Frame frame = frames.getFrame(cycle, i);
        final BufferedImage image = quantize(frame.getImage(), colorModel, palette, transparentIndex, colorCache);
        indices[i] = decoder.frameAdd(image, new Point(frame.getCenterX(), frame.getCenterY()));
        decoder.getFrameInfo(indices[i]).setOption(PseudoBamDecoder.OPTION_BOOL_COMPRESSED, Boolean.TRUE);
      }
      control.cycleAdd(indices);
    }

    if (!decoder.exportBamV1(output, null, 0)) {
      throw new IllegalStateException("No frames to export");
    }
  }

  /** Creates the color model of the creature palette. Alpha is ignored: the BAM palette only marks transparency. */
  private static IndexColorModel createColorModel(int[] palette) {
    final byte[] r = new byte[palette.length];
    final byte[] g = new byte[palette.length];
    final byte[] b = new byte[palette.length];
    for (int i = 0; i < palette.length; i++) {
      r[i] = (byte) (palette[i] >>> 16);
      g[i] = (byte) (palette[i] >>> 8);
      b[i] = (byte) palette[i];
    }
    return new IndexColorModel(8, palette.length, r, g, b);
  }

  private static BufferedImage quantize(BufferedImage src, IndexColorModel colorModel, int[] palette,
      int transparentIndex, Map<Integer, Integer> cache) {
    final BufferedImage retVal = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_BYTE_INDEXED,
        colorModel);
    final byte[] dst = ((DataBufferByte) retVal.getRaster().getDataBuffer()).getData();
    if (src.getType() == BufferedImage.TYPE_BYTE_INDEXED && src.getColorModel() instanceof IndexColorModel
        && samePalette((IndexColorModel) src.getColorModel(), palette)) {
      src.getRaster().getDataElements(0, 0, src.getWidth(), src.getHeight(), dst);
      return retVal;
    }
    final int[] row = new int[src.getWidth()];
    for (int y = 0; y < src.getHeight(); y++) {
      src.getRGB(0, y, row.length, 1, row, 0, row.length);
      for (int x = 0; x < row.length; x++) {
        final int argb = row[x];
        final int index;
        if ((argb >>> 24) < 128) {
          index = transparentIndex;
        } else {
          index = cache.computeIfAbsent(argb & 0xffffff, k -> nearest(k, palette, transparentIndex));
        }
        dst[y * row.length + x] = (byte) index;
      }
    }
    return retVal;
  }

  private static boolean samePalette(IndexColorModel model, int[] palette) {
    if (model.getMapSize() != palette.length) {
      return false;
    }
    for (int i = 0; i < palette.length; i++) {
      if ((model.getRGB(i) & 0xffffff) != (palette[i] & 0xffffff)) {
        return false;
      }
    }
    return true;
  }

  /** Returns the palette index (other than the transparent one) with the smallest RGB distance to the color. */
  private static int nearest(int rgb, int[] palette, int transparentIndex) {
    int best = -1;
    long bestDist = Long.MAX_VALUE;
    for (int i = 0; i < palette.length; i++) {
      if (i == transparentIndex) {
        continue;
      }
      final long dr = ((rgb >>> 16) & 0xff) - ((palette[i] >>> 16) & 0xff);
      final long dg = ((rgb >>> 8) & 0xff) - ((palette[i] >>> 8) & 0xff);
      final long db = (rgb & 0xff) - (palette[i] & 0xff);
      final long dist = dr * dr + dg * dg + db * db;
      if (dist < bestDist) {
        bestDist = dist;
        best = i;
      }
    }
    return best;
  }

  private OverlayBamExporter() {
  }
}
