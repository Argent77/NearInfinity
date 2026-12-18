// Near Infinity - An Infinity Engine Browser and Editor
// Copyright (C) 2001 Jon Olav Hauglid
// See LICENSE.txt for license information

package org.infinity.resource.cre.editor;

import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The weapons of a new layered animation slot ({@code 0x2###} or {@code 0x8###}). The slot reuses the creature art of
 * an existing slot of the open game, the <em>base slot</em>; the pack provides only the weapon overlay frames that the
 * base slot does not have. The overlays were rendered with the camera and the pose of the base slot, so the weapon
 * follows the hand of the base creature.
 * <p>
 * Packs are bundled resources in the folder {@code animations/<id>/} next to this class: an {@code animation.json}
 * description and one indexed PNG atlas per weapon layer and BAM suffix ({@code G1}, {@code G1E}, {@code G2},
 * {@code G2E}). The registry of all packs is {@code animations/index.json}. The description has the following form:
 * </p>
 *
 * <pre>
 * {
 *   "id": "...", "name": "...", "family": "MONSTER_LAYERED", "base": "8100", "creature": "XX",
 *   "palette": [ "00ff00", ... 256 entries ... ],
 *   "weapons": [ { "code": "AX", "name": "...", "category": "AXE", "style": "SINGLE", "layer": "w1" }, ... ],
 *   "variants": [ {
 *     "id": "...",
 *     "bases": { "G1": "&lt;SHA-256 of MHOBG1.BAM&gt;", "G1E": "...", "G2": "...", "G2E": "..." },
 *     "layers": {
 *       "w1": { "G1": { "atlas": "bg2_w1_g1.png",
 *                       "frames": [ { "cycle": 0, "frame": 0, "x": 0, "y": 0, "w": 10, "h": 20,
 *                                     "cx": 3, "cy": 4 }, ... ] } }
 *     }
 *   } ]
 * }
 * </pre>
 * <p>
 * {@code base} is the hexadecimal animation id of the base slot and {@code creature} the two characters that follow the
 * modder prefix in the resource names of the new slot. The creature BAMs of a base slot are not the same in every game
 * of the Enhanced Edition series, and an overlay is only valid for the exact frames it was rendered for. Each variant
 * therefore names the SHA-256 digests of the creature BAMs ({@code bases}) it was rendered for, and is only used if
 * the creature BAMs of the open game have these digests. The cycle and frame counts of the overlays are those of the
 * creature BAMs, which are only known for the open game, so they are checked when an installation is planned. The
 * atlases are 8 bit indexed images whose palette equals {@code palette}, so the palette index of every
 * pixel is exact. Frames that are not listed become empty placeholder frames. {@code cx} and {@code cy} are the anchor
 * of the frame within its image, as in a BAM.
 * </p>
 */
public final class AnimationPack {
  private static final String RESOURCE_ROOT = "animations/";
  private static final Pattern CODE = Pattern.compile("[A-Z0-9]{2}");
  private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");
  /** The animation families that a pack can target, as names of {@code AnimationInfo.Type}. */
  private static final List<String> FAMILIES = Collections
      .unmodifiableList(Arrays.asList("MONSTER_LAYERED", "MONSTER_LAYERED_SPELL"));

  /** A weapon that the creature of the pack wields. */
  public static final class Weapon {
    private final String code;
    private final String layer;
    private final WeaponDefinition definition;

    private Weapon(String code, String layer, WeaponDefinition definition) {
      this.code = code;
      this.layer = layer;
      this.definition = definition;
    }

    /** Returns the item animation code of the weapon: the prefix that the animation INI defines for it. */
    public String getCode() {
      return code;
    }

    /** Returns the name of the layer that holds the overlay frames of the weapon. */
    public String getLayer() {
      return layer;
    }

    public WeaponDefinition getDefinition() {
      return definition;
    }
  }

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

  /** The overlay frames of the weapons for one version of the creature BAMs of the base slot. */
  public static final class Variant {
    private final String id;
    private final Map<String, String> bases;
    /** Frames per layer and BAM suffix, keyed by {@code (cycle << 16) | frame}. */
    private final Map<String, Map<String, Map<Long, FrameData>>> layers;

    private Variant(String id, Map<String, String> bases, Map<String, Map<String, Map<Long, FrameData>>> layers) {
      this.id = id;
      this.bases = bases;
      this.layers = layers;
    }

    public String getId() {
      return id;
    }

    /** Returns the SHA-256 digests (lower case hexadecimal) of the creature BAMs by BAM suffix. */
    public Map<String, String> getBaseDigests() {
      return Collections.unmodifiableMap(bases);
    }

    @Override
    public String toString() {
      return id;
    }
  }

  private final String id;
  private final String name;
  private final String family;
  private final int baseId;
  private final String creature;
  private final int[] palette;
  private final List<Weapon> weapons;
  private final List<Variant> variants;

  /**
   * Loads all packs listed in the bundled registry.
   *
   * @throws IOException if the registry or a pack cannot be read or is inconsistent.
   */
  public static List<AnimationPack> loadAll() throws IOException {
    final JSONObject index = new JSONObject(readText(RESOURCE_ROOT + "index.json"));
    final JSONArray ids = index.getJSONArray("animations");
    final List<AnimationPack> retVal = new ArrayList<>(ids.length());
    for (int i = 0; i < ids.length(); i++) {
      retVal.add(load(ids.getString(i)));
    }
    return Collections.unmodifiableList(retVal);
  }

  /** Loads the pack with the specified id from the bundled resources. */
  public static AnimationPack load(String id) throws IOException {
    Objects.requireNonNull(id, "id");
    final String folder = RESOURCE_ROOT + id + "/";
    try {
      return parse(id, folder, new JSONObject(readText(folder + "animation.json")));
    } catch (IllegalArgumentException | org.json.JSONException e) {
      throw new IOException("Invalid animation pack " + id + ": " + e.getMessage(), e);
    }
  }

  private static AnimationPack parse(String id, String folder, JSONObject json) throws IOException {
    if (!id.equals(json.getString("id"))) {
      throw new IOException("Pack id mismatch in " + folder);
    }
    final String family = json.getString("family");
    if (!FAMILIES.contains(family)) {
      throw new IOException("Unsupported animation family: " + family);
    }
    final int baseId;
    try {
      baseId = Integer.parseInt(json.getString("base"), 16);
    } catch (NumberFormatException e) {
      throw new IOException("The base slot must be a hexadecimal animation id");
    }
    if (baseId < 0 || baseId > 0xffff) {
      throw new IOException("The base slot must be a hexadecimal animation id");
    }
    final String creature = json.getString("creature");
    if (!CODE.matcher(creature).matches()) {
      throw new IOException("The creature code must consist of two characters out of A-Z and 0-9");
    }

    final JSONArray pal = json.getJSONArray("palette");
    if (pal.length() != 256) {
      throw new IOException("The palette must have 256 entries");
    }
    final int[] palette = new int[256];
    for (int i = 0; i < palette.length; i++) {
      palette[i] = Integer.parseInt(pal.getString(i), 16) & 0xffffff;
    }

    final Set<String> layerNames = new HashSet<>();
    final List<Weapon> weapons = new ArrayList<>();
    final Set<String> firstChars = new HashSet<>();
    final JSONArray wl = json.getJSONArray("weapons");
    for (int i = 0; i < wl.length(); i++) {
      final JSONObject w = wl.getJSONObject(i);
      final String code = w.getString("code");
      final String layer = w.getString("layer");
      if (!CODE.matcher(code).matches() || !firstChars.add(code.substring(0, 1))) {
        throw new IOException("Invalid or ambiguous weapon code: " + code);
      }
      if (!layerNames.add(layer)) {
        throw new IOException("Duplicate layer name: " + layer);
      }
      final WieldStyle style = WieldStyle.valueOf(w.getString("style"));
      if (i == 0 && style == WieldStyle.RANGED) {
        throw new IOException("The first weapon of a layered animation is the melee weapon");
      }
      weapons.add(new Weapon(code, layer, new WeaponDefinition(id + "-" + layer, w.getString("name"),
          WeaponCategory.valueOf(w.getString("category")), style)));
    }
    if (weapons.isEmpty() || weapons.size() > 2) {
      throw new IOException("A layered animation defines one or two weapons");
    }

    final List<Variant> variants = new ArrayList<>();
    final JSONArray vl = json.getJSONArray("variants");
    for (int i = 0; i < vl.length(); i++) {
      variants.add(parseVariant(folder, vl.getJSONObject(i), palette, layerNames));
    }
    if (variants.isEmpty()) {
      throw new IOException("The pack has no variants");
    }
    return new AnimationPack(id, json.getString("name"), family, baseId, creature, palette, weapons, variants);
  }

  private static Variant parseVariant(String folder, JSONObject vj, int[] palette, Set<String> layerNames)
      throws IOException {
    final Map<String, String> bases = new LinkedHashMap<>();
    final JSONObject bj = vj.getJSONObject("bases");
    for (final String suffix : bj.keySet()) {
      if (!WeaponOverlayLayout.SUFFIXES.contains(suffix) || !DIGEST.matcher(bj.getString(suffix)).matches()) {
        throw new IOException("Invalid base digest for " + suffix);
      }
      bases.put(suffix, bj.getString(suffix));
    }
    final Map<String, Map<String, Map<Long, FrameData>>> layers = new LinkedHashMap<>();
    final JSONObject lj = vj.getJSONObject("layers");
    for (final String layer : lj.keySet()) {
      if (!layerNames.contains(layer)) {
        throw new IOException("Unknown layer: " + layer);
      }
      final Map<String, Map<Long, FrameData>> bySuffix = new LinkedHashMap<>();
      final JSONObject sj = lj.getJSONObject(layer);
      for (final String suffix : sj.keySet()) {
        if (!bases.containsKey(suffix)) {
          throw new IOException("The variant has no base digest for the BAM suffix " + suffix);
        }
        bySuffix.put(suffix, readFrames(folder, sj.getJSONObject(suffix), palette));
      }
      layers.put(layer, bySuffix);
    }
    return new Variant(vj.getString("id"), bases, layers);
  }

  private static Map<Long, FrameData> readFrames(String folder, JSONObject o, int[] palette) throws IOException {
    final BufferedImage atlas = readImage(folder + o.getString("atlas"));
    if (!(atlas.getColorModel() instanceof IndexColorModel) || atlas.getType() != BufferedImage.TYPE_BYTE_INDEXED) {
      throw new IOException("The atlas " + o.getString("atlas") + " is not an 8 bit indexed image");
    }
    final IndexColorModel model = (IndexColorModel) atlas.getColorModel();
    for (int i = 0; i < palette.length; i++) {
      if (model.getMapSize() <= i || (model.getRGB(i) & 0xffffff) != palette[i]) {
        throw new IOException("The palette of the atlas " + o.getString("atlas") + " differs from the pack palette");
      }
    }
    final Map<Long, FrameData> retVal = new HashMap<>();
    final JSONArray list = o.getJSONArray("frames");
    for (int i = 0; i < list.length(); i++) {
      final JSONObject f = list.getJSONObject(i);
      final int x = f.getInt("x");
      final int y = f.getInt("y");
      final int w = f.getInt("w");
      final int h = f.getInt("h");
      if (x < 0 || y < 0 || w < 1 || h < 1 || x + w > atlas.getWidth() || y + h > atlas.getHeight()) {
        throw new IOException("Frame " + i + " of " + o.getString("atlas") + " lies outside of the atlas");
      }
      final int cycle = f.getInt("cycle");
      final int frame = f.getInt("frame");
      if (cycle < 0 || cycle > 0xffff || frame < 0 || frame > 0xffff) {
        throw new IOException("Invalid frame " + cycle + "/" + frame + " in " + o.getString("atlas"));
      }
      if (retVal.put(key(cycle, frame), new FrameData(atlas.getSubimage(x, y, w, h), f.getInt("cx"),
          f.getInt("cy"))) != null) {
        throw new IOException("Duplicate frame " + cycle + "/" + frame + " in " + o.getString("atlas"));
      }
    }
    return retVal;
  }

  private AnimationPack(String id, String name, String family, int baseId, String creature, int[] palette,
      List<Weapon> weapons, List<Variant> variants) {
    this.id = id;
    this.name = name;
    this.family = family;
    this.baseId = baseId;
    this.creature = creature;
    this.palette = palette;
    this.weapons = Collections.unmodifiableList(weapons);
    this.variants = Collections.unmodifiableList(variants);
  }

  public String getId() {
    return id;
  }

  public String getName() {
    return name;
  }

  /** Returns the animation family as name of the matching {@code AnimationInfo.Type}. */
  public String getFamily() {
    return family;
  }

  /** Returns the animation id of the base slot, whose creature art the new slot reuses. */
  public int getBaseId() {
    return baseId;
  }

  /** Returns the two characters of the resource names of the new slot that follow the modder prefix. */
  public String getCreatureCode() {
    return creature;
  }

  /** Returns the 256 palette entries (RGB in the lower 24 bits) of all overlay BAMs of the pack. */
  public int[] getPalette() {
    return palette.clone();
  }

  /** Returns the weapons of the new slot. The first weapon is the first prefix of the animation INI. */
  public List<Weapon> getWeapons() {
    return weapons;
  }

  /** Returns the variants of the pack: one for each version of the creature BAMs of the base slot. */
  public List<Variant> getVariants() {
    return variants;
  }

  /**
   * Returns the variant that was rendered for exactly the creature BAMs with the specified digests.
   *
   * @param digests the SHA-256 digests (lower case hexadecimal) of the creature BAMs of the open game by BAM suffix.
   * @return the variant, or {@code null} if no variant was rendered for these creature BAMs.
   */
  public Variant findVariant(Map<String, String> digests) {
    for (final Variant v : variants) {
      if (v.bases.equals(digests)) {
        return v;
      }
    }
    return null;
  }

  /**
   * Creates the frame set of the overlay BAM of one weapon. Frames that the layer does not provide become empty
   * placeholder frames, so the overlay has a frame for every frame of the creature BAM of the base slot.
   *
   * @param variant the variant to take the frames from, see {@link #findVariant}.
   * @param layer  the layer of a weapon.
   * @param suffix one of {@link WeaponOverlayLayout#SUFFIXES}.
   * @param counts the number of frames of each cycle of the creature BAM of the base slot with the same suffix.
   * @throws IllegalArgumentException if the layer or the suffix is unknown.
   */
  public OverlayFrameSet createFrameSet(Variant variant, String layer, String suffix, int[] counts) {
    Objects.requireNonNull(counts, "counts");
    if (!WeaponOverlayLayout.SUFFIXES.contains(suffix)) {
      throw new IllegalArgumentException("Unknown BAM suffix: " + suffix);
    }
    if (weapons.stream().noneMatch(w -> w.getLayer().equals(layer))) {
      throw new IllegalArgumentException("Unknown layer: " + layer);
    }
    final Map<String, Map<Long, FrameData>> bySuffix = variant.layers.get(layer);
    final Map<Long, FrameData> frames = bySuffix != null && bySuffix.containsKey(suffix) ? bySuffix.get(suffix)
        : Collections.<Long, FrameData>emptyMap();
    final OverlayFrameSet.Builder builder = new OverlayFrameSet.Builder();
    for (int cycle = 0; cycle < counts.length; cycle++) {
      builder.addCycle(cycle);
      for (int frame = 0; frame < counts[cycle]; frame++) {
        final FrameData data = frames.get(key(cycle, frame));
        if (data != null) {
          builder.set(cycle, frame, data.image, data.centerX, data.centerY);
        } else {
          builder.setEmpty(cycle, frame);
        }
      }
    }
    return builder.build();
  }

  /**
   * Returns the problems that prevent the use of the overlay frames of a weapon with creature BAMs of the specified
   * cycle table: a frame that is not part of the cycle table.
   *
   * @param variant the variant to take the frames from, see {@link #findVariant}.
   * @param layer  the layer of a weapon.
   * @param suffix one of {@link WeaponOverlayLayout#SUFFIXES}.
   * @param counts the number of frames of each cycle of the creature BAM of the base slot with the same suffix.
   */
  public List<String> checkFrames(Variant variant, String layer, String suffix, int[] counts) {
    final List<String> retVal = new ArrayList<>();
    final Map<String, Map<Long, FrameData>> bySuffix = variant.layers.get(layer);
    if (bySuffix != null && bySuffix.containsKey(suffix)) {
      for (final Long k : bySuffix.get(suffix).keySet()) {
        final int cycle = (int) (k >> 16);
        final int frame = (int) (k & 0xffff);
        if (cycle >= counts.length || frame >= counts[cycle]) {
          retVal.add("The frame " + cycle + "/" + frame + " of the layer " + layer
              + " is not part of the creature BAM");
        }
      }
    }
    Collections.sort(retVal);
    return retVal;
  }

  private static long key(int cycle, int frame) {
    return ((long) cycle << 16) | frame;
  }

  private static String readText(String name) throws IOException {
    try (InputStream is = AnimationPack.class.getResourceAsStream(name)) {
      if (is == null) {
        throw new IOException("Missing resource: " + name);
      }
      final ByteArrayOutputStream bos = new ByteArrayOutputStream();
      final byte[] buf = new byte[8192];
      int n;
      while ((n = is.read(buf)) > 0) {
        bos.write(buf, 0, n);
      }
      return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }
  }

  private static BufferedImage readImage(String name) throws IOException {
    try (InputStream is = AnimationPack.class.getResourceAsStream(name)) {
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
    return name;
  }
}
