// Near Infinity - An Infinity Engine Browser and Editor
// Copyright (C) 2001 Jon Olav Hauglid
// See LICENSE.txt for license information

package org.infinity.resource.cre.editor;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.infinity.resource.ResourceFactory;
import org.infinity.resource.cre.decoder.SpriteDecoder;
import org.infinity.resource.key.ResourceEntry;

/**
 * Installs a bundled {@link AnimationPack} as a new animation slot: copies of the creature BAMs of its base slot under
 * the new resource name, the overlay BAMs of its weapons and a new animation INI file derived from the INI of the
 * base slot. An existing animation slot or resource is never changed.
 * <p>
 * The resource name of the creature is {@code <modder prefix><creature code>}: four characters, so the longest
 * resource name, creature, weapon character and {@code G1E}, has eight characters. The first two characters are meant
 * as the unique prefix of the modder, to avoid clashes with the resources of the game and of other modifications. The
 * resource name of the new slot differs from the one of the base slot on purpose: the game engine derives the names
 * of the overlay BAMs from it, so a slot that shared it would load the new overlays for the base slot as well.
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
  /** First animation id of the {@code 0x2###} family that has no hardcoded defaults in the game engine. */
  public static final int FIRST_FREE_ID_SPELL = 0x2400;
  /** Last animation id of the {@code 0x2###} family. */
  public static final int LAST_ID_SPELL = 0x2fff;

  private static final Pattern PREFIX = Pattern.compile("[A-Z0-9_]{2}");
  private static final Pattern SECTION = Pattern.compile("\\s*\\[([^\\]]*)]\\s*");
  private static final Pattern KEY = Pattern.compile("\\s*([A-Za-z0-9_]+)\\s*=.*");

  /** A checked installation. */
  public static final class Plan {
    private final String resref;
    private final int slotId;
    private final String iniName;
    private final String iniText;
    private final Map<String, byte[]> copies;
    private final Map<String, OverlayFrameSet> bams;
    private final int[] palette;
    private final List<String> errors;

    private Plan(String resref, int slotId, String iniName, String iniText, Map<String, byte[]> copies,
        Map<String, OverlayFrameSet> bams, int[] palette, List<String> errors) {
      this.resref = resref;
      this.slotId = slotId;
      this.iniName = iniName;
      this.iniText = iniText;
      this.copies = copies;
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
      final List<String> retVal = new ArrayList<>(copies.keySet());
      retVal.addAll(bams.keySet());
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

  /** Returns the first animation id that a new slot of the pack can use. */
  public static int getFirstId(AnimationPack pack) {
    return isSpell(pack) ? FIRST_FREE_ID_SPELL : FIRST_FREE_ID;
  }

  /** Returns the last animation id that a new slot of the pack can use. */
  public static int getLastId(AnimationPack pack) {
    return isSpell(pack) ? LAST_ID_SPELL : LAST_ID;
  }

  private static boolean isSpell(AnimationPack pack) {
    return "MONSTER_LAYERED_SPELL".equals(pack.getFamily());
  }

  /**
   * Checks the installation of an animation.
   *
   * @param pack     the animation to install.
   * @param slotId   the animation id of the new slot: {@link #getFirstId} to {@link #getLastId}, and not defined in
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
    final Map<String, byte[]> copies = new LinkedHashMap<>();
    final Map<String, OverlayFrameSet> bams = new LinkedHashMap<>();
    final String normPrefix = prefix.trim().toUpperCase(Locale.ROOT);
    final String resref = normPrefix + pack.getCreatureCode();
    String iniName = null;
    String iniText = null;

    if (!EditorSupport.isSupported()) {
      errors.add("The open game is not supported.");
    }
    if (slotId < getFirstId(pack) || slotId > getLastId(pack)) {
      errors.add(String.format("The animation id must be in the range 0x%04X to 0x%04X.", getFirstId(pack),
          getLastId(pack)));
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
      iniText = planSlot(pack, resref, override, copies, bams, errors);
    }
    return new Plan(resref, slotId, errors.isEmpty() ? iniName : null, iniText, copies, bams, pack.getPalette(),
        errors);
  }

  /** Reads the base slot of the open game and fills the files of the installation. Returns the INI text. */
  private static String planSlot(AnimationPack pack, String resref, Path override, Map<String, byte[]> copies,
      Map<String, OverlayFrameSet> bams, List<String> errors) {
    final SpriteDecoder decoder;
    try {
      decoder = SpriteDecoder.importSprite(pack.getBaseId());
    } catch (Exception e) {
      errors.add(String.format("The base animation 0x%04X cannot be loaded in the open game.", pack.getBaseId()));
      return null;
    }
    if (!decoder.getAnimationType().name().equals(pack.getFamily())) {
      errors.add(String.format("The base animation 0x%04X is not of the type %s.", pack.getBaseId(),
          pack.getFamily()));
      return null;
    }
    final String baseResref = decoder.getAnimationResref().toUpperCase(Locale.ROOT);
    final ResourceEntry iniEntry = ResourceFactory.getResourceEntry(String.format("%04X.INI", pack.getBaseId()));
    if (iniEntry == null) {
      errors.add(String.format("The base animation 0x%04X has no animation INI file.", pack.getBaseId()));
      return null;
    }

    // the resource name of the new slot must not be the start of any BAM resource: the overlay names derive from it
    for (final ResourceEntry entry : ResourceFactory.getResources("BAM")) {
      if (entry.getResourceName().toUpperCase(Locale.ROOT).startsWith(resref)) {
        errors.add("The resource " + entry.getResourceName() + " starts with the name of the new animation. Choose"
            + " another modder prefix.");
        break;
      }
    }
    for (final String name : listOverrideNames(override)) {
      if (name.startsWith(resref)) {
        errors.add("The override folder contains " + name + ", which starts with the name of the new animation."
            + " Choose another modder prefix.");
        break;
      }
    }

    // read the creature BAMs of the base slot; the overlays are only valid for the exact frames they were made for
    final Map<String, byte[]> baseData = new LinkedHashMap<>();
    final Map<String, String> digests = new LinkedHashMap<>();
    final Map<String, int[]> cycleCounts = new LinkedHashMap<>();
    for (final String suffix : WeaponOverlayLayout.SUFFIXES) {
      final String baseName = baseResref + suffix + ".BAM";
      final ResourceEntry baseEntry = ResourceFactory.getResourceEntry(baseName);
      if (baseEntry == null) {
        if (!suffix.endsWith("E")) {
          errors.add("The creature BAM " + baseName + " of the base animation is missing.");
        }
        continue;
      }
      try {
        final ByteBuffer buf = baseEntry.getResourceBuffer();
        final byte[] data = new byte[buf.remaining()];
        buf.duplicate().get(data);
        baseData.put(suffix, data);
        digests.put(suffix, toHex(MessageDigest.getInstance("SHA-256").digest(data)));
        cycleCounts.put(suffix, WeaponOverlayLayout.getCycleFrameCounts(baseName));
      } catch (Exception e) {
        errors.add("The creature BAM " + baseName + " cannot be read.");
      }
    }
    if (!errors.isEmpty()) {
      return null;
    }
    final AnimationPack.Variant variant = pack.findVariant(digests);
    if (variant == null) {
      errors.add(String.format("The creature BAMs of the base animation 0x%04X differ from the versions this"
          + " animation was made for.", pack.getBaseId()));
      return null;
    }
    for (final Map.Entry<String, byte[]> e : baseData.entrySet()) {
      final String suffix = e.getKey();
      copies.put(resref + suffix + ".BAM", e.getValue());
      for (final AnimationPack.Weapon weapon : pack.getWeapons()) {
        final String name = resref + weapon.getCode().charAt(0) + suffix + ".BAM";
        final int[] counts = cycleCounts.get(suffix);
        for (final String problem : pack.checkFrames(variant, weapon.getLayer(), suffix, counts)) {
          errors.add(name + ": " + problem);
        }
        final OverlayFrameSet overlay = pack.createFrameSet(variant, weapon.getLayer(), suffix, counts);
        for (final OverlayBamValidator.Finding f : OverlayBamValidator.validate(counts, overlay)) {
          if (f.getSeverity() == OverlayBamValidator.Severity.ERROR) {
            errors.add(name + ": " + f.getMessage());
          }
        }
        bams.put(name, overlay);
      }
    }
    final List<String> names = new ArrayList<>(copies.keySet());
    names.addAll(bams.keySet());
    for (final String name : names) {
      if (Files.exists(override.resolve(name)) || ResourceFactory.resourceExists(name)) {
        errors.add("The resource " + name + " exists already. Choose another modder prefix.");
      }
    }
    return errors.isEmpty() ? createIni(readText(iniEntry), pack, baseResref, resref, errors) : null;
  }

  private static String toHex(byte[] data) {
    final StringBuilder sb = new StringBuilder(data.length * 2);
    for (final byte b : data) {
      sb.append(String.format("%02x", b & 0xff));
    }
    return sb.toString();
  }

  private static List<String> listOverrideNames(Path override) {
    final List<String> retVal = new ArrayList<>();
    if (Files.isDirectory(override)) {
      try (Stream<Path> files = Files.list(override)) {
        files.forEach(p -> retVal.add(p.getFileName().toString().toUpperCase(Locale.ROOT)));
      } catch (IOException e) {
        // an unreadable folder cannot be written to either, which the execution reports
      }
    }
    return retVal;
  }

  private static String readText(ResourceEntry entry) {
    try {
      final ByteBuffer buf = entry.getResourceBuffer();
      final byte[] data = new byte[buf.remaining()];
      buf.duplicate().get(data);
      return new String(data, StandardCharsets.ISO_8859_1);
    } catch (Exception e) {
      return null;
    }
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
      for (final Map.Entry<String, byte[]> e : plan.copies.entrySet()) {
        Files.write(tmp.resolve(e.getKey()), e.getValue());
      }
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

  /**
   * Creates the text of the animation INI file of the new slot from the INI file of the base slot: the creature
   * resource name and the two weapon prefixes are replaced, everything else (sounds, sizes, ...) is kept. A problem is
   * added to {@code errors} and {@code null} returned if the base INI lacks one of these keys.
   */
  static String createIni(String baseText, AnimationPack pack, String baseResref, String resref,
      List<String> errors) {
    if (baseText == null) {
      errors.add("The animation INI file of the base animation cannot be read.");
      return null;
    }
    final String nl = "\r\n";
    final List<String> weaponCodes = new ArrayList<>();
    for (int i = 0; i < 2; i++) {
      weaponCodes.add(i < pack.getWeapons().size() ? pack.getWeapons().get(i).getCode() : "");
    }
    final Set<String> found = new HashSet<>();
    final StringBuilder sb = new StringBuilder();
    sb.append("// ").append(resref).append(' ').append(pack.getName()).append(nl);
    boolean inSlotSection = false;
    boolean first = true;
    for (final String line : baseText.split("\r?\n", -1)) {
      if (first && line.startsWith("//")) {
        // the comment of the base file names the base animation
        first = false;
        continue;
      }
      first = false;
      final Matcher sm = SECTION.matcher(line);
      if (sm.matches()) {
        final String section = sm.group(1).trim().toLowerCase(Locale.ROOT);
        inSlotSection = section.equals("monster_layered") || section.equals("monster_layered_spell");
      }
      String out = line;
      final Matcher km = KEY.matcher(line);
      if (inSlotSection && km.matches()) {
        final String key = km.group(1).toLowerCase(Locale.ROOT);
        if (key.equals("resref")) {
          out = "resref=" + resref;
        } else if (key.equals("resref_weapon1")) {
          out = "resref_weapon1=" + weaponCodes.get(0);
        } else if (key.equals("resref_weapon2")) {
          out = "resref_weapon2=" + weaponCodes.get(1);
        }
        if (!out.equals(line) || key.startsWith("resref")) {
          found.add(key);
        }
      }
      sb.append(out).append(nl);
    }
    if (!found.containsAll(Arrays.asList("resref", "resref_weapon1", "resref_weapon2"))) {
      errors.add("The animation INI file of the base animation lacks the resource and weapon prefix keys.");
      return null;
    }
    String text = sb.toString();
    if (text.endsWith(nl + nl)) {
      text = text.substring(0, text.length() - nl.length());
    }
    return text;
  }

  private AnimationExporter() {
  }
}
