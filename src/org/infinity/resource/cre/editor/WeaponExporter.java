// Near Infinity - An Infinity Engine Browser and Editor
// Copyright (C) 2001 Jon Olav Hauglid
// See LICENSE.txt for license information

package org.infinity.resource.cre.editor;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.infinity.resource.ResourceFactory;
import org.infinity.resource.cre.decoder.SpriteDecoder;
import org.infinity.resource.cre.decoder.util.SpriteUtils;
import org.infinity.resource.graphics.BamV1Decoder;
import org.infinity.resource.key.ResourceEntry;
import org.infinity.util.tuples.Couple;

/**
 * Installs a pre-rendered weapon ({@link WeaponSpriteSet}) into a layered creature animation slot.
 * <p>
 * The engine draws a weapon overlay only if the animation code of the equipped item equals one of the two weapon
 * prefixes of the slot (see {@link WeaponOverlayLayout}). A slot therefore cannot show an additional weapon without
 * giving up one of its prefixes. The exporter writes the overlay BAMs for a new item animation code and an override
 * copy of the animation INI of the slot in which one of the two prefixes is replaced by the new code. Items of the
 * replaced code no longer get an overlay. The exporter never writes an overlay resource name that already exists in
 * the game outside of the override folder. The animation INI is the intended exception: it exists in the game by
 * design and is copied to the override folder with the prefix replaced.
 * </p>
 * <p>
 * Use {@link #plan} to check an export without changing anything, and {@link #execute} to write the files.
 * </p>
 */
public final class WeaponExporter {
  private static final Pattern CODE = Pattern.compile("[A-Z0-9]{2}");

  /** A checked export. */
  public static final class Plan {
    private final String code;
    private final int replacedPrefix;
    private final String iniName;
    private final String iniText;
    private final List<WeaponOverlayLayout.Overlay> overlays;
    private final List<OverlayFrameSet> frameSets;
    private final List<String> errors;
    private final List<String> overwritten;

    private Plan(String code, int replacedPrefix, String iniName, String iniText,
        List<WeaponOverlayLayout.Overlay> overlays, List<OverlayFrameSet> frameSets, List<String> errors,
        List<String> overwritten) {
      this.code = code;
      this.replacedPrefix = replacedPrefix;
      this.iniName = iniName;
      this.iniText = iniText;
      this.overlays = overlays;
      this.frameSets = frameSets;
      this.errors = Collections.unmodifiableList(errors);
      this.overwritten = Collections.unmodifiableList(overwritten);
    }

    /** Returns the problems that prevent the export. The plan can only be executed if the list is empty. */
    public List<String> getErrors() {
      return errors;
    }

    /** Returns the names of the override files that exist already and would be replaced. */
    public List<String> getOverwrittenFiles() {
      return overwritten;
    }

    /** Returns the names of all files the export writes. */
    public List<String> getFiles() {
      final List<String> retVal = new ArrayList<>();
      overlays.forEach(o -> retVal.add(o.getOverlayResource()));
      if (iniName != null) {
        retVal.add(iniName);
      }
      return retVal;
    }

    /** Returns the item animation code that the overlays are written for. */
    public String getCode() {
      return code;
    }

    /** Returns the zero-based index of the slot weapon prefix that the code replaces. */
    public int getReplacedPrefix() {
      return replacedPrefix;
    }
  }

  /**
   * Checks the installation of a weapon in a slot.
   *
   * @param decoder  the animation decoder of the slot.
   * @param weapon   the weapon to install.
   * @param code     the new item animation code: two characters out of {@code A-Z} and {@code 0-9}. It replaces the
   *                 weapon prefix of the slot given by {@link WeaponSpriteSet#getPrefixIndex()}.
   * @param override the override folder that the files will be written to. Existing files in it are reported as
   *                 overwritten, it is not required to exist.
   * @return the plan, including all problems found.
   */
  public static Plan plan(SpriteDecoder decoder, WeaponSpriteSet weapon, String code, Path override) {
    Objects.requireNonNull(decoder, "decoder");
    Objects.requireNonNull(weapon, "weapon");
    Objects.requireNonNull(code, "code");
    Objects.requireNonNull(override, "override");
    final int replacedPrefix = weapon.getPrefixIndex();
    final List<String> errors = new ArrayList<>();
    final List<String> overwritten = new ArrayList<>();
    final List<WeaponOverlayLayout.Overlay> overlays = new ArrayList<>();
    final List<OverlayFrameSet> frameSets = new ArrayList<>();
    final String normCode = code.trim().toUpperCase(Locale.ROOT);
    String iniName = null;
    String iniText = null;

    if (!WeaponOverlayLayout.isSupported(decoder)) {
      errors.add("The animation family of the slot is not supported.");
    } else if ((decoder.getAnimationId() & 0xffff) != weapon.getAnimationId()) {
      errors.add(String.format("The weapon was rendered for slot 0x%04X, not for slot 0x%04X.",
          weapon.getAnimationId(), decoder.getAnimationId() & 0xffff));
    } else if (!CODE.matcher(normCode).matches()) {
      errors.add("The item animation code must consist of two characters out of A-Z and 0-9.");
    } else {
      final String[] current = getPrefixes(decoder);
      final String keptChar = firstChar(current[1 - replacedPrefix]);
      if (normCode.substring(0, 1).equals(keptChar)) {
        errors.add("The first character of the code is used by the other weapon prefix of the slot (" + keptChar
            + "). Both prefixes would share the same overlay resources.");
      }

      // The animation INI is the one game resource that is intentionally copied to the override folder with a
      // change. A copy in the override folder takes precedence over the game resource and is changed in place.
      iniName = String.format("%04X.INI", weapon.getAnimationId());
      final Path iniFile = override.resolve(iniName);
      final ResourceEntry iniEntry = ResourceFactory.getResourceEntry(iniName);
      if (!Files.isRegularFile(iniFile) && iniEntry == null) {
        errors.add("The slot has no animation INI file in the game. Only slots with an INI file are supported.");
        iniName = null;
      } else {
        try {
          final String text = Files.isRegularFile(iniFile)
              ? new String(Files.readAllBytes(iniFile), StandardCharsets.ISO_8859_1) : readText(iniEntry);
          iniText = replacePrefix(text, replacedPrefix + 1, normCode);
          if (Files.isRegularFile(iniFile)) {
            overwritten.add(iniName);
          }
        } catch (Exception e) {
          errors.add("The animation INI file cannot be used: " + e.getMessage());
          iniName = null;
        }
      }

      overlays.addAll(WeaponOverlayLayout.resolveOverlays(decoder, normCode.substring(0, 1)));
      if (overlays.isEmpty()) {
        errors.add("The slot has no creature BAM in the open game.");
      }
      for (final WeaponOverlayLayout.Overlay overlay : overlays) {
        if (Files.exists(override.resolve(overlay.getOverlayResource()))) {
          overwritten.add(overlay.getOverlayResource());
        } else if (ResourceFactory.resourceExists(overlay.getOverlayResource())) {
          errors.add(overlay.getOverlayResource() + " exists in the game. Choose a code with another first"
              + " character.");
        }
      }
      errors.addAll(checkFit(weapon, overlays, frameSets));
    }
    return new Plan(normCode, replacedPrefix, iniName, iniText, overlays, frameSets, errors, overwritten);
  }

  /**
   * Returns whether the weapon belongs to the slot of the decoder and its frames fit the creature BAMs of the slot in
   * the open game, which differ between the games. Frames, cycle structure and palette colors are checked, the item
   * animation code and the files in the override folder are not.
   */
  public static boolean isCompatible(SpriteDecoder decoder, WeaponSpriteSet weapon) {
    Objects.requireNonNull(decoder, "decoder");
    Objects.requireNonNull(weapon, "weapon");
    if (!WeaponOverlayLayout.isSupported(decoder) || (decoder.getAnimationId() & 0xffff) != weapon.getAnimationId()) {
      return false;
    }
    // the first character of the code does not matter for the frames
    final List<WeaponOverlayLayout.Overlay> overlays = WeaponOverlayLayout.resolveOverlays(decoder, "A");
    return !overlays.isEmpty() && checkFit(weapon, overlays, new ArrayList<>()).isEmpty();
  }

  /**
   * Checks the frames of the weapon against the creature BAMs of the overlays.
   *
   * @param frameSets receives the frame set of each overlay that could be created.
   * @return the problems found.
   */
  private static List<String> checkFit(WeaponSpriteSet weapon, List<WeaponOverlayLayout.Overlay> overlays,
      List<OverlayFrameSet> frameSets) {
    final List<String> errors = new ArrayList<>();
    for (final WeaponOverlayLayout.Overlay overlay : overlays) {
      if (!weapon.hasOverlay(overlay.getSuffix())) {
        errors.add("The weapon has no " + overlay.getSuffix() + " frames.");
        continue;
      }
      try {
        final ResourceEntry baseEntry = ResourceFactory.getResourceEntry(overlay.getBaseResource());
        final Couple<BamV1Decoder, BamV1Decoder.BamV1Control> base = baseEntry != null
            ? SpriteUtils.loadBamDecoderController(baseEntry) : null;
        if (base == null) {
          errors.add("The creature BAM " + overlay.getBaseResource() + " cannot be read.");
          continue;
        }
        for (final String problem : weapon.verifyPalette(base.getValue1().getPalette())) {
          errors.add(overlay.getBaseResource() + " palette: " + problem);
        }
        final int[] counts = overlay.getBaseCycleFrameCounts();
        final OverlayFrameSet frames = weapon.createFrameSet(overlay.getSuffix(), counts);
        for (final OverlayBamValidator.Finding f : OverlayBamValidator.validate(counts, frames)) {
          if (f.getSeverity() == OverlayBamValidator.Severity.ERROR) {
            errors.add(overlay.getOverlayResource() + ": " + f.getMessage());
          }
        }
        frameSets.add(frames);
      } catch (RuntimeException e) {
        errors.add(overlay.getOverlayResource() + ": " + e.getMessage());
      }
    }
    return errors;
  }

  /**
   * Writes the files of the plan into the override folder. The overlay BAMs are written to a temporary folder first,
   * so a failure while creating them leaves the override folder untouched.
   *
   * @param plan     a plan without errors, created for the same override folder.
   * @param override the override folder of the game. It is created if it does not exist.
   * @throws IllegalStateException if the plan has errors.
   * @throws Exception             if a file cannot be written.
   */
  public static void execute(Plan plan, Path override) throws Exception {
    Objects.requireNonNull(plan, "plan");
    Objects.requireNonNull(override, "override");
    if (!plan.errors.isEmpty()) {
      throw new IllegalStateException("The export has errors: " + plan.errors.get(0));
    }
    Files.createDirectories(override);
    final Path tmp = Files.createTempDirectory("ni-weapon-");
    try {
      for (int i = 0; i < plan.overlays.size(); i++) {
        OverlayBamExporter.export(plan.overlays.get(i), plan.frameSets.get(i),
            tmp.resolve(plan.overlays.get(i).getOverlayResource()));
      }
      if (plan.iniName != null) {
        Files.write(tmp.resolve(plan.iniName), plan.iniText.getBytes(StandardCharsets.ISO_8859_1));
      }
      for (final String name : plan.getFiles()) {
        Files.move(tmp.resolve(name), override.resolve(name), StandardCopyOption.REPLACE_EXISTING);
      }
      for (final String name : plan.getFiles()) {
        ResourceFactory.registerResource(override.resolve(name), false);
      }
    } finally {
      try (java.util.stream.Stream<Path> files = Files.list(tmp)) {
        files.forEach(p -> p.toFile().delete());
      }
      Files.deleteIfExists(tmp);
    }
  }

  /** Returns the two weapon prefixes of the slot in upper case. Missing prefixes are empty strings. */
  public static String[] getSlotPrefixes(SpriteDecoder decoder) {
    return getPrefixes(decoder);
  }

  private static String[] getPrefixes(SpriteDecoder decoder) {
    final String[] retVal = { "", "" };
    if (decoder instanceof org.infinity.resource.cre.decoder.MonsterLayeredDecoder) {
      final org.infinity.resource.cre.decoder.MonsterLayeredDecoder d =
          (org.infinity.resource.cre.decoder.MonsterLayeredDecoder) decoder;
      retVal[0] = d.getWeapon1Overlay();
      retVal[1] = d.getWeapon2Overlay();
    } else if (decoder instanceof org.infinity.resource.cre.decoder.MonsterLayeredSpellDecoder) {
      final org.infinity.resource.cre.decoder.MonsterLayeredSpellDecoder d =
          (org.infinity.resource.cre.decoder.MonsterLayeredSpellDecoder) decoder;
      retVal[0] = d.getWeapon1Overlay();
      retVal[1] = d.getWeapon2Overlay();
    }
    for (int i = 0; i < retVal.length; i++) {
      retVal[i] = retVal[i].trim().toUpperCase(Locale.ROOT);
    }
    return retVal;
  }

  /**
   * Replaces the value of {@code resref_weapon<n>} in the INI text. Exactly one such line must exist.
   *
   * @throws IllegalArgumentException if the key does not occur exactly once.
   */
  static String replacePrefix(String ini, int prefixNumber, String code) {
    final Pattern p = Pattern.compile("^([ \\t]*resref_weapon" + prefixNumber + "[ \\t]*=)[^\\r\\n]*",
        Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);
    final Matcher m = p.matcher(ini);
    if (!m.find()) {
      throw new IllegalArgumentException("resref_weapon" + prefixNumber + " not found");
    }
    final int keyEnd = m.end(1);
    final int lineEnd = m.end();
    if (m.find()) {
      throw new IllegalArgumentException("resref_weapon" + prefixNumber + " is defined more than once");
    }
    return ini.substring(0, keyEnd) + code + ini.substring(lineEnd);
  }

  private static String firstChar(String prefix) {
    return prefix.isEmpty() ? "" : prefix.substring(0, 1);
  }

  private static String readText(ResourceEntry entry) throws Exception {
    final ByteBuffer buf = entry.getResourceBuffer();
    final byte[] data = new byte[buf.remaining()];
    buf.duplicate().get(data);
    return new String(data, StandardCharsets.ISO_8859_1);
  }

  private WeaponExporter() {
  }
}
