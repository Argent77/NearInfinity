// Near Infinity - An Infinity Engine Browser and Editor
// Copyright (C) 2001 Jon Olav Hauglid
// See LICENSE.txt for license information

package org.infinity.resource.cre.editor;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.infinity.resource.ResourceFactory;

/**
 * Installs a bundled {@link AnimationPack} as a new animation slot: the creature BAMs, the overlay BAMs of its
 * weapons and a new animation INI file. An existing animation slot or resource is never changed.
 * <p>
 * The resource name of the creature is {@code <modder prefix><creature code>}: four characters, so the longest
 * resource name, creature, weapon character and {@code G1E}, has eight characters. The first two characters are meant
 * as the unique prefix of the modder, to avoid clashes with the resources of the game and of other modifications.
 * </p>
 * <p>
 * Use {@link #plan} to check an installation without changing anything, and {@link #execute} to write the files.
 * </p>
 */
public final class AnimationExporter {
  /** The default modder prefix. */
  public static final String DEFAULT_PREFIX = "__";

  /** First animation id of the {@code 0x8###} family that has no hardcoded defaults in the game engine. */
  public static final int FIRST_FREE_ID = 0x8300;
  /** Last animation id of the {@code 0x8###} family. */
  public static final int LAST_ID = 0x8fff;

  private static final Pattern PREFIX = Pattern.compile("[A-Z0-9_]{2}");

  /** Keys of the {@code [general]} section with their defaults, in file order. */
  private static final Map<String, Integer> GENERAL_DEFAULTS = new LinkedHashMap<>();
  /** Sound keys of the {@code [sounds]} section. The animation defines no sounds. */
  private static final String[] SOUND_KEYS = { "attack", "attack_frame", "awake", "awake_frame", "cast", "cast_frame",
      "conjure", "conjure_frame", "damage", "damage_frame", "die", "die_frame", "head_turn", "head_turn_frame", "ready",
      "ready_frame", "shoot", "shoot_frame", "twitch", "twitch_frame", "walk", "walk_frame", "attack_slash",
      "attack_slash_frame", "attack_backslash", "attack_backslash_frame", "attack_jab", "attack_jab_frame", "emerge",
      "emerge_frame", "hide", "hide_frame", "sleep", "sleep_frame", "battle_cry", "battle_cry_frame", "selection",
      "selection_frame", "fall", "fall_frame" };

  static {
    GENERAL_DEFAULTS.put("move_scale", 5);
    GENERAL_DEFAULTS.put("ellipse", 16);
    GENERAL_DEFAULTS.put("color_blood", 47);
    GENERAL_DEFAULTS.put("color_chunks", 0);
    GENERAL_DEFAULTS.put("sound_freq", 7);
    GENERAL_DEFAULTS.put("personal_space", 3);
    GENERAL_DEFAULTS.put("cast_frame", 4);
  }

  /** A checked installation. */
  public static final class Plan {
    private final String resref;
    private final int slotId;
    private final String iniName;
    private final String iniText;
    private final Map<String, OverlayFrameSet> bams;
    private final int[] palette;
    private final List<String> errors;

    private Plan(String resref, int slotId, String iniName, String iniText, Map<String, OverlayFrameSet> bams,
        int[] palette, List<String> errors) {
      this.resref = resref;
      this.slotId = slotId;
      this.iniName = iniName;
      this.iniText = iniText;
      this.bams = bams;
      this.palette = palette;
      this.errors = Collections.unmodifiableList(errors);
    }

    /** Returns the problems that prevent the installation. The plan can only be executed if the list is empty. */
    public List<String> getErrors() {
      return errors;
    }

    /** Returns the resource name of the creature, without suffix. */
    public String getResref() {
      return resref;
    }

    /** Returns the animation id of the new slot. */
    public int getSlotId() {
      return slotId;
    }

    /** Returns the names of all files the installation writes. */
    public List<String> getFiles() {
      final List<String> retVal = new ArrayList<>(bams.keySet());
      if (iniName != null) {
        retVal.add(iniName);
      }
      return retVal;
    }

    /** Returns the content of the animation INI file. */
    public String getIniText() {
      return iniText;
    }
  }

  /**
   * Checks the installation of an animation.
   *
   * @param pack     the animation to install.
   * @param slotId   the animation id of the new slot: {@link #FIRST_FREE_ID} to {@link #LAST_ID}, and not defined in
   *                 the open game or in the override folder.
   * @param prefix   the two characters (out of {@code A-Z}, {@code 0-9} and {@code _}) that precede the creature code
   *                 in the resource names.
   * @param override the override folder that the files will be written to. It is not required to exist.
   * @return the plan, including all problems found.
   */
  public static Plan plan(AnimationPack pack, int slotId, String prefix, Path override) {
    Objects.requireNonNull(pack, "pack");
    Objects.requireNonNull(prefix, "prefix");
    Objects.requireNonNull(override, "override");
    final List<String> errors = new ArrayList<>();
    final Map<String, OverlayFrameSet> bams = new LinkedHashMap<>();
    final String normPrefix = prefix.trim().toUpperCase(Locale.ROOT);
    final String resref = normPrefix + pack.getCreatureCode();
    String iniName = null;
    String iniText = null;

    if (!EditorSupport.isSupported()) {
      errors.add("The open game is not supported.");
    }
    if (slotId < FIRST_FREE_ID || slotId > LAST_ID) {
      errors.add(String.format("The animation id must be in the range 0x%04X to 0x%04X.", FIRST_FREE_ID, LAST_ID));
    } else {
      iniName = String.format("%04X.INI", slotId);
      if (EditorSupport.isSlotInUse(slotId) || Files.exists(override.resolve(iniName))) {
        errors.add(String.format("The animation id 0x%04X is already defined.", slotId));
      }
    }
    if (!PREFIX.matcher(normPrefix).matches()) {
      errors.add("The modder prefix must consist of two characters out of A-Z, 0-9 and _.");
    }

    if (errors.isEmpty()) {
      for (final String suffix : WeaponOverlayLayout.SUFFIXES) {
        bams.put(resref + suffix + ".BAM", pack.createFrameSet(AnimationPack.LAYER_CREATURE, suffix));
        for (final AnimationPack.Weapon weapon : pack.getWeapons()) {
          final String name = resref + weapon.getCode().charAt(0) + suffix + ".BAM";
          final OverlayFrameSet overlay = pack.createFrameSet(weapon.getLayer(), suffix);
          for (final OverlayBamValidator.Finding f : OverlayBamValidator
              .validate(pack.getCycleFrameCounts(suffix), overlay)) {
            if (f.getSeverity() == OverlayBamValidator.Severity.ERROR) {
              errors.add(name + ": " + f.getMessage());
            }
          }
          bams.put(name, overlay);
        }
      }
      for (final String name : bams.keySet()) {
        if (Files.exists(override.resolve(name)) || ResourceFactory.resourceExists(name)) {
          errors.add("The resource " + name + " exists already. Choose another modder prefix.");
        }
      }
      iniText = createIni(pack, resref);
    }
    return new Plan(resref, slotId, errors.isEmpty() ? iniName : null, iniText, bams, pack.getPalette(), errors);
  }

  /**
   * Writes the files of the plan into the override folder. The files are written to a temporary folder first, so a
   * failure while creating them leaves the override folder untouched. No existing file is replaced.
   *
   * @param plan     a plan without errors, created for the same override folder.
   * @param override the override folder of the game. It is created if it does not exist.
   * @throws IllegalStateException if the plan has errors or a target file exists already.
   * @throws Exception             if a file cannot be written.
   */
  public static void execute(Plan plan, Path override) throws Exception {
    Objects.requireNonNull(plan, "plan");
    Objects.requireNonNull(override, "override");
    if (!plan.errors.isEmpty()) {
      throw new IllegalStateException("The installation has errors: " + plan.errors.get(0));
    }
    for (final String name : plan.getFiles()) {
      if (Files.exists(override.resolve(name))) {
        throw new IllegalStateException("The file exists already: " + name);
      }
    }
    Files.createDirectories(override);
    final Path tmp = Files.createTempDirectory("ni-animation-");
    try {
      for (final Map.Entry<String, OverlayFrameSet> e : plan.bams.entrySet()) {
        OverlayBamExporter.export(e.getValue(), plan.palette, tmp.resolve(e.getKey()));
      }
      Files.write(tmp.resolve(plan.iniName), plan.iniText.getBytes(StandardCharsets.ISO_8859_1));
      // copy instead of move: the temporary folder may be on another drive; an existing file is never replaced
      for (final String name : plan.getFiles()) {
        Files.copy(tmp.resolve(name), override.resolve(name));
      }
      for (final String name : plan.getFiles()) {
        ResourceFactory.registerResource(override.resolve(name), false);
      }
    } finally {
      try (Stream<Path> files = Files.list(tmp)) {
        files.forEach(p -> p.toFile().delete());
      }
      Files.deleteIfExists(tmp);
    }
  }

  /** Creates the text of the animation INI file of the new slot. */
  static String createIni(AnimationPack pack, String resref) {
    final Map<String, Integer> general = new LinkedHashMap<>(GENERAL_DEFAULTS);
    general.putAll(pack.getIniValues());
    final String nl = "\r\n";
    final StringBuilder sb = new StringBuilder();
    sb.append("// ").append(resref).append(' ').append(pack.getName()).append(nl).append(nl);
    sb.append("[general]").append(nl).append("animation_type=8000").append(nl);
    general.forEach((k, v) -> sb.append(k).append('=').append(v).append(nl));
    sb.append(nl).append("[monster_layered]").append(nl).append("resref=").append(resref).append(nl);
    for (int i = 0; i < 2; i++) {
      sb.append("resref_weapon").append(i + 1).append('=')
          .append(i < pack.getWeapons().size() ? pack.getWeapons().get(i).getCode() : "").append(nl);
    }
    sb.append(nl).append("[sounds]").append(nl);
    for (final String key : SOUND_KEYS) {
      sb.append(key).append('=').append(key.endsWith("_frame") ? "0" : "").append(nl);
    }
    return sb.toString();
  }

  private AnimationExporter() {
  }
}
