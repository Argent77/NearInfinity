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
 * A complete creature animation for a layered animation slot ({@code 0x8###}) that was rendered from a single 3D scene:
 * the creature and each of its weapons were rendered with the same rig and camera, so a weapon is attached to the
 * hand of the creature by construction.
 * <p>
 * A pack consists of the creature BAM frames, the overlay BAM frames of each weapon and the palette that all of them
 * use. Packs are bundled resources in the folder {@code animations/<id>/} next to this class: an
 * {@code animation.json} description and one indexed PNG atlas per layer and BAM suffix ({@code G1}, {@code G1E},
 * {@code G2}, {@code G2E}). The registry of all packs is {@code animations/index.json}. The description has the
 * following form:
 * </p>
 *
 * <pre>
 * {
 *   "id": "...", "name": "...", "family": "MONSTER_LAYERED", "creature": "XX",
 *   "palette": [ "00ff00", ... 256 entries ... ],
 *   "cycles": { "G1": [ 14, 14, ... 48 entries ... ], "G1E": [...], "G2": [ ... 24 entries ... ], "G2E": [...] },
 *   "ini": { "move_scale": 5, "ellipse": 16, ... },
 *   "weapons": [ { "code": "MS", "name": "...", "category": "MORNING_STAR", "style": "SINGLE", "layer": "w1" }, ... ],
 *   "layers": {
 *     "cre": { "G1": { "atlas": "cre_g1.png",
 *                      "frames": [ { "cycle": 0, "frame": 0, "x": 0, "y": 0, "w": 10, "h": 20,
 *                                    "cx": 3, "cy": 4 }, ... ] } }
 *   }
 * }
 * </pre>
 * <p>
 * The atlases are 8 bit indexed images whose palette equals {@code palette}, so the palette index of every pixel is
 * exact. Frames that are not listed become empty placeholder frames. {@code cx} and {@code cy} are the anchor of the
 * frame within its image, as in a BAM.
 * </p>
 */
public final class AnimationPack {
  /** Name of the layer that holds the creature. */
  public static final String LAYER_CREATURE = "cre";

  private static final String RESOURCE_ROOT = "animations/";
  private static final Pattern CODE = Pattern.compile("[A-Z0-9]{2}");
  private static final Map<String, Integer> CYCLE_COUNTS = new HashMap<>();

  static {
    CYCLE_COUNTS.put("G1", 48);
    CYCLE_COUNTS.put("G1E", 48);
    CYCLE_COUNTS.put("G2", 24);
    CYCLE_COUNTS.put("G2E", 24);
  }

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

  private final String id;
  private final String name;
  private final String family;
  private final String creature;
  private final int[] palette;
  private final Map<String, int[]> cycles;
  private final Map<String, Integer> ini;
  private final List<Weapon> weapons;
  /** Frames per layer and BAM suffix, keyed by {@code (cycle << 16) | frame}. */
  private final Map<String, Map<String, Map<Long, FrameData>>> layers;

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
    if (!"MONSTER_LAYERED".equals(family)) {
      throw new IOException("Unsupported animation family: " + family);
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

    final Map<String, int[]> cycles = new LinkedHashMap<>();
    final JSONObject cyc = json.getJSONObject("cycles");
    for (final Map.Entry<String, Integer> e : CYCLE_COUNTS.entrySet()) {
      final JSONArray a = cyc.getJSONArray(e.getKey());
      if (a.length() != e.getValue()) {
        throw new IOException("The " + e.getKey() + " BAM needs " + e.getValue() + " cycles");
      }
      final int[] counts = new int[a.length()];
      for (int i = 0; i < counts.length; i++) {
        counts[i] = a.getInt(i);
        if (counts[i] < 0 || counts[i] > 0xffff) {
          throw new IOException("Invalid frame count in " + e.getKey());
        }
      }
      cycles.put(e.getKey(), counts);
    }

    final Map<String, Integer> ini = new LinkedHashMap<>();
    final JSONObject iniJson = json.optJSONObject("ini");
    if (iniJson != null) {
      for (final String key : iniJson.keySet()) {
        ini.put(key, iniJson.getInt(key));
      }
    }

    final Set<String> layerNames = new HashSet<>();
    layerNames.add(LAYER_CREATURE);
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
      weapons.add(new Weapon(code, layer, new WeaponDefinition(id + "-" + layer, w.getString("name"),
          WeaponCategory.valueOf(w.getString("category")), WieldStyle.valueOf(w.getString("style")))));
    }
    if (weapons.isEmpty() || weapons.size() > 2) {
      throw new IOException("A layered animation defines one or two weapons");
    }

    final Map<String, Map<String, Map<Long, FrameData>>> layers = new LinkedHashMap<>();
    final JSONObject lj = json.getJSONObject("layers");
    for (final String layer : lj.keySet()) {
      if (!layerNames.contains(layer)) {
        throw new IOException("Unknown layer: " + layer);
      }
      final Map<String, Map<Long, FrameData>> bySuffix = new LinkedHashMap<>();
      final JSONObject sj = lj.getJSONObject(layer);
      for (final String suffix : sj.keySet()) {
        if (!CYCLE_COUNTS.containsKey(suffix)) {
          throw new IOException("Unknown BAM suffix: " + suffix);
        }
        bySuffix.put(suffix, readFrames(folder, sj.getJSONObject(suffix), palette, cycles.get(suffix)));
      }
      layers.put(layer, bySuffix);
    }
    if (!layers.containsKey(LAYER_CREATURE)) {
      throw new IOException("The pack has no creature layer");
    }
    return new AnimationPack(id, json.getString("name"), family, creature, palette, cycles, ini, weapons, layers);
  }

  private static Map<Long, FrameData> readFrames(String folder, JSONObject o, int[] palette, int[] counts)
      throws IOException {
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
      if (cycle < 0 || cycle >= counts.length || frame < 0 || frame >= counts[cycle]) {
        throw new IOException("Frame " + cycle + "/" + frame + " of " + o.getString("atlas")
            + " is not part of the cycle table");
      }
      if (retVal.put(key(cycle, frame), new FrameData(atlas.getSubimage(x, y, w, h), f.getInt("cx"),
          f.getInt("cy"))) != null) {
        throw new IOException("Duplicate frame " + cycle + "/" + frame + " in " + o.getString("atlas"));
      }
    }
    return retVal;
  }

  private AnimationPack(String id, String name, String family, String creature, int[] palette,
      Map<String, int[]> cycles, Map<String, Integer> ini, List<Weapon> weapons,
      Map<String, Map<String, Map<Long, FrameData>>> layers) {
    this.id = id;
    this.name = name;
    this.family = family;
    this.creature = creature;
    this.palette = palette;
    this.cycles = cycles;
    this.ini = ini;
    this.weapons = Collections.unmodifiableList(weapons);
    this.layers = layers;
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

  /** Returns the two characters of the creature resource name that follow the modder prefix. */
  public String getCreatureCode() {
    return creature;
  }

  /** Returns the 256 palette entries (RGB in the lower 24 bits) of all BAMs of the pack. */
  public int[] getPalette() {
    return palette.clone();
  }

  /** Returns the numeric values of the {@code [general]} section of the animation INI defined by the pack. */
  public Map<String, Integer> getIniValues() {
    return Collections.unmodifiableMap(ini);
  }

  /** Returns the weapons the creature wields. The first weapon is the first prefix of the animation INI. */
  public List<Weapon> getWeapons() {
    return weapons;
  }

  /** Returns the number of frames of each cycle of the creature BAM with the specified suffix. */
  public int[] getCycleFrameCounts(String suffix) {
    final int[] retVal = cycles.get(suffix);
    if (retVal == null) {
      throw new IllegalArgumentException("Unknown BAM suffix: " + suffix);
    }
    return retVal.clone();
  }

  /**
   * Creates the frame set of one BAM. Frames that the layer does not provide become empty placeholder frames. For an
   * overlay layer the cycle table is the one of the creature BAM, so the overlay always has a frame for every frame of
   * the creature.
   *
   * @param layer  {@link #LAYER_CREATURE} or the layer of a weapon.
   * @param suffix one of {@link WeaponOverlayLayout#SUFFIXES}.
   * @throws IllegalArgumentException if the layer or the suffix is unknown.
   */
  public OverlayFrameSet createFrameSet(String layer, String suffix) {
    final int[] counts = getCycleFrameCounts(suffix);
    final Map<String, Map<Long, FrameData>> bySuffix = layers.get(layer);
    if (bySuffix == null && !weapons.stream().anyMatch(w -> w.getLayer().equals(layer))) {
      throw new IllegalArgumentException("Unknown layer: " + layer);
    }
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
