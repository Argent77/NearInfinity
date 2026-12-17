// Near Infinity - An Infinity Engine Browser and Editor
// Copyright (C) 2001 Jon Olav Hauglid
// See LICENSE.txt for license information

package org.infinity.resource.cre.editor;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Pre-rendered frames of one weapon for one creature animation slot.
 * <p>
 * The frames of a weapon are stored as bundled resources in the folder {@code weapons/<id>/} next to this class: a
 * {@code weapon.json} description and one PNG atlas per overlay suffix ({@code G1}, {@code G1E}, {@code G2},
 * {@code G2E}). The registry of all weapons is {@code weapons/index.json}. The description has the following form:
 * </p>
 *
 * <pre>
 * {
 *   "id": "...", "name": "...", "category": "SWORD", "style": "SINGLE",
 *   "animation": "0x8100", "prefix": 1, "suggestedCode": "XX",
 *   "overlays": {
 *     "G2": { "atlas": "g2.png",
 *             "frames": [ { "cycle": 16, "frame": 0, "x": 0, "y": 0, "w": 10, "h": 20, "cx": 3, "cy": 4 }, ... ] }
 *   }
 * }
 * </pre>
 * <p>
 * A frame is positioned like a frame of the creature BAM: {@code cx} and {@code cy} are the anchor within the
 * frame image, and the anchor is placed at the creature frame anchor by the engine. Frames that are not listed are
 * exported as empty placeholder frames, so the weapon is not drawn in the corresponding animation frames.
 * </p>
 * <p>
 * The pixels use exactly the colors of the creature BAM palette of the animation slot, see
 * {@link #verifyPalette(int[])}.
 * </p>
 */
public final class WeaponSpriteSet {
  private static final String RESOURCE_ROOT = "weapons/";

  /** A frame cut out of an atlas. */
  private static final class FrameData {
    private final BufferedImage image;
    private final int centerX;
    private final int centerY;

    private FrameData(BufferedImage image, int centerX, int centerY) {
      this.image = image;
      this.centerX = centerX;
      this.centerY = centerY;
    }
  }

  private final WeaponDefinition definition;
  private final int animationId;
  private final int prefixIndex;
  private final String suggestedCode;
  /** Frames per overlay suffix, keyed by {@code (cycle << 16) | frame}. */
  private final Map<String, Map<Long, FrameData>> overlays;

  /**
   * Loads all weapons listed in the bundled registry.
   *
   * @return the weapons in registry order. A weapon whose resources are damaged is an error, not skipped silently.
   * @throws IOException if the registry or a weapon cannot be read or is inconsistent.
   */
  public static List<WeaponSpriteSet> loadAll() throws IOException {
    final JSONObject index = new JSONObject(readText(RESOURCE_ROOT + "index.json"));
    final JSONArray ids = index.getJSONArray("weapons");
    final List<WeaponSpriteSet> retVal = new ArrayList<>(ids.length());
    for (int i = 0; i < ids.length(); i++) {
      retVal.add(load(ids.getString(i)));
    }
    return Collections.unmodifiableList(retVal);
  }

  /** Loads the weapon with the specified id from the bundled resources. */
  public static WeaponSpriteSet load(String id) throws IOException {
    Objects.requireNonNull(id, "id");
    final String folder = RESOURCE_ROOT + id + "/";
    final JSONObject json = new JSONObject(readText(folder + "weapon.json"));
    if (!id.equals(json.getString("id"))) {
      throw new IOException("Weapon id mismatch in " + folder);
    }
    final WeaponDefinition definition;
    final int animationId;
    final int prefixIndex;
    try {
      definition = new WeaponDefinition(id, json.getString("name"),
          WeaponCategory.valueOf(json.getString("category")), WieldStyle.valueOf(json.getString("style")));
      animationId = Integer.decode(json.getString("animation"));
      prefixIndex = json.getInt("prefix") - 1;
      if (prefixIndex < 0 || prefixIndex > 1) {
        throw new IllegalArgumentException("prefix must be 1 or 2");
      }
    } catch (IllegalArgumentException | org.json.JSONException e) {
      throw new IOException("Invalid weapon description in " + folder + ": " + e.getMessage(), e);
    }
    final String suggestedCode = json.optString("suggestedCode", "");

    final Map<String, Map<Long, FrameData>> overlays = new LinkedHashMap<>();
    final JSONObject ovl = json.getJSONObject("overlays");
    for (final String suffix : ovl.keySet()) {
      if (!WeaponOverlayLayout.SUFFIXES.contains(suffix)) {
        throw new IOException("Unknown overlay suffix '" + suffix + "' in " + folder);
      }
      final JSONObject o = ovl.getJSONObject(suffix);
      final BufferedImage atlas = readImage(folder + o.getString("atlas"));
      final Map<Long, FrameData> frames = new HashMap<>();
      final JSONArray list = o.getJSONArray("frames");
      for (int i = 0; i < list.length(); i++) {
        final JSONObject f = list.getJSONObject(i);
        final int x = f.getInt("x");
        final int y = f.getInt("y");
        final int w = f.getInt("w");
        final int h = f.getInt("h");
        if (x < 0 || y < 0 || w < 1 || h < 1 || x + w > atlas.getWidth() || y + h > atlas.getHeight()) {
          throw new IOException("Frame " + i + " of " + suffix + " lies outside of its atlas in " + folder);
        }
        final int cycle = f.getInt("cycle");
        final int frame = f.getInt("frame");
        if (cycle < 0 || frame < 0 || cycle > 0xffff || frame > 0xffff) {
          throw new IOException("Invalid frame position in " + suffix + " of " + folder);
        }
        final FrameData data = new FrameData(atlas.getSubimage(x, y, w, h), f.getInt("cx"), f.getInt("cy"));
        if (frames.put(key(cycle, frame), data) != null) {
          throw new IOException("Duplicate frame " + cycle + "/" + frame + " in " + suffix + " of " + folder);
        }
      }
      overlays.put(suffix, frames);
    }
    return new WeaponSpriteSet(definition, animationId, prefixIndex, suggestedCode, overlays);
  }

  private WeaponSpriteSet(WeaponDefinition definition, int animationId, int prefixIndex, String suggestedCode,
      Map<String, Map<Long, FrameData>> overlays) {
    this.definition = definition;
    this.animationId = animationId;
    this.prefixIndex = prefixIndex;
    this.suggestedCode = suggestedCode;
    this.overlays = overlays;
  }

  public WeaponDefinition getDefinition() {
    return definition;
  }

  /** Returns the creature animation slot id that the frames were rendered for. */
  public int getAnimationId() {
    return animationId;
  }

  /**
   * Returns the zero-based index of the slot weapon prefix whose animation the frames follow. The engine selects the
   * creature animation of a weapon attack by the prefix that the item matched (see the layered animation classes),
   * so the weapon has to be installed under that prefix.
   */
  public int getPrefixIndex() {
    return prefixIndex;
  }

  /** Returns the item animation code proposed by the weapon description, or an empty string. */
  public String getSuggestedCode() {
    return suggestedCode;
  }

  /** Returns whether the weapon provides frames for the overlay suffix. */
  public boolean hasOverlay(String suffix) {
    return overlays.containsKey(suffix);
  }

  /**
   * Creates the frame set of one overlay BAM. Every frame of the creature BAM that the weapon has no rendered frame
   * for becomes an empty placeholder frame.
   *
   * @param suffix     one of {@link WeaponOverlayLayout#SUFFIXES}.
   * @param baseCounts the number of frames of each cycle of the creature BAM.
   * @throws IllegalArgumentException if the weapon does not provide the overlay or has frames the creature BAM does
   *                                  not have.
   */
  public OverlayFrameSet createFrameSet(String suffix, int[] baseCounts) {
    final Map<Long, FrameData> frames = overlays.get(suffix);
    if (frames == null) {
      throw new IllegalArgumentException("Weapon '" + definition.getId() + "' has no " + suffix + " overlay");
    }
    final Set<Long> unused = new HashSet<>(frames.keySet());
    final OverlayFrameSet.Builder builder = new OverlayFrameSet.Builder();
    for (int cycle = 0; cycle < baseCounts.length; cycle++) {
      builder.addCycle(cycle);
      for (int frame = 0; frame < baseCounts[cycle]; frame++) {
        final FrameData data = frames.get(key(cycle, frame));
        if (data != null) {
          unused.remove(key(cycle, frame));
          builder.set(cycle, frame, data.image, data.centerX, data.centerY);
        } else {
          builder.setEmpty(cycle, frame);
        }
      }
    }
    if (!unused.isEmpty()) {
      throw new IllegalArgumentException("The " + suffix + " frames of weapon '" + definition.getId()
          + "' do not fit the creature BAM (" + unused.size() + " frames without counterpart)");
    }
    return builder.build();
  }

  /**
   * Checks that every opaque pixel of the weapon uses a color of the specified creature palette.
   *
   * @param palette the 256 palette entries of the creature BAM.
   * @return a description of each overlay with colors the palette does not contain, empty if all colors exist.
   */
  public List<String> verifyPalette(int[] palette) {
    final Set<Integer> colors = new HashSet<>();
    for (final int c : palette) {
      colors.add(c & 0xffffff);
    }
    final List<String> retVal = new ArrayList<>();
    for (final Map.Entry<String, Map<Long, FrameData>> e : overlays.entrySet()) {
      int missing = 0;
      for (final FrameData data : e.getValue().values()) {
        for (int y = 0; y < data.image.getHeight(); y++) {
          for (int x = 0; x < data.image.getWidth(); x++) {
            final int argb = data.image.getRGB(x, y);
            if ((argb >>> 24) >= 128 && !colors.contains(argb & 0xffffff)) {
              missing++;
            }
          }
        }
      }
      if (missing > 0) {
        retVal.add(e.getKey() + ": " + missing + " pixels use colors that are not in the creature palette");
      }
    }
    return retVal;
  }

  private static long key(int cycle, int frame) {
    return ((long) cycle << 16) | frame;
  }

  private static String readText(String name) throws IOException {
    try (InputStream is = WeaponSpriteSet.class.getResourceAsStream(name)) {
      if (is == null) {
        throw new IOException("Missing resource: " + name);
      }
      final java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
      final byte[] buf = new byte[8192];
      int n;
      while ((n = is.read(buf)) > 0) {
        bos.write(buf, 0, n);
      }
      return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }
  }

  private static BufferedImage readImage(String name) throws IOException {
    try (InputStream is = WeaponSpriteSet.class.getResourceAsStream(name)) {
      if (is == null) {
        throw new IOException("Missing resource: " + name);
      }
      final BufferedImage image = ImageIO.read(is);
      if (image == null) {
        throw new IOException("Unreadable image: " + name);
      }
      return image;
    }
  }

  @Override
  public String toString() {
    return definition.getName();
  }
}
