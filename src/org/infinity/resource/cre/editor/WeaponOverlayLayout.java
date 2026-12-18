// Near Infinity - An Infinity Engine Browser and Editor
// Copyright (C) 2001 Jon Olav Hauglid
// See LICENSE.txt for license information

package org.infinity.resource.cre.editor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import org.infinity.resource.ResourceFactory;
import org.infinity.resource.cre.decoder.MonsterLayeredDecoder;
import org.infinity.resource.cre.decoder.MonsterLayeredSpellDecoder;
import org.infinity.resource.cre.decoder.SpriteDecoder;
import org.infinity.resource.cre.decoder.util.SpriteUtils;
import org.infinity.resource.graphics.BamV1Decoder;
import org.infinity.resource.key.ResourceEntry;

/**
 * Describes which weapon overlay BAM resources the game engine requests for a creature animation slot, and which
 * creature BAM each overlay accompanies.
 * <p>
 * Only the layered animation families ({@code 0x2###} and {@code 0x8###}) are supported. For them the engine loads an
 * overlay only if the animation code of the equipped item equals one of the two weapon prefixes of the slot, and it
 * names the overlay {@code <creature resref><first character of the code><suffix>} where the suffix is one of
 * {@link #SUFFIXES}. The {@code E} variants are requested in addition unless the game option "Sprite Mirror" is set;
 * they hold the directions that the engine otherwise obtains by mirroring. The other families (see
 * {@link EditorSupport}) use different naming and structure rules which are not covered yet;
 * {@link #isSupported(SpriteDecoder)} returns {@code false} for them.
 * </p>
 */
public final class WeaponOverlayLayout {
  /** BAM name suffixes of the creature animation (walk/stand and attack, western and eastern directions). */
  public static final List<String> SUFFIXES = Collections
      .unmodifiableList(Arrays.asList("G1", "G1E", "G2", "G2E"));

  /** A weapon overlay BAM together with the creature BAM it accompanies. */
  public static final class Overlay {
    private final String overlayResource;
    private final String baseResource;
    private final String suffix;

    private Overlay(String overlayResource, String baseResource, String suffix) {
      this.overlayResource = overlayResource;
      this.baseResource = baseResource;
      this.suffix = suffix;
    }

    /** Returns the BAM name suffix of the overlay, one of {@link WeaponOverlayLayout#SUFFIXES}. */
    public String getSuffix() {
      return suffix;
    }

    /** Returns the resource name of the overlay BAM, e.g. {@code MGNLSG1.BAM}. */
    public String getOverlayResource() {
      return overlayResource;
    }

    /** Returns the resource name of the creature BAM that the overlay accompanies, e.g. {@code MGNLG1.BAM}. */
    public String getBaseResource() {
      return baseResource;
    }

    /**
     * Returns the number of frames of each cycle of the creature BAM, in cycle order.
     *
     * @throws IllegalStateException if the creature BAM is not available in the open game or not a legacy BAM.
     */
    public int[] getBaseCycleFrameCounts() {
      return getCycleFrameCounts(baseResource);
    }

    @Override
    public int hashCode() {
      return Objects.hash(overlayResource, baseResource);
    }

    @Override
    public boolean equals(Object obj) {
      if (this == obj) {
        return true;
      }
      if (!(obj instanceof Overlay)) {
        return false;
      }
      final Overlay other = (Overlay) obj;
      return overlayResource.equals(other.overlayResource) && baseResource.equals(other.baseResource);
    }

    @Override
    public String toString() {
      return overlayResource + " (for " + baseResource + ")";
    }
  }

  /**
   * Returns the number of frames of each cycle of a legacy BAM resource of the open game, in cycle order.
   *
   * @param bamName the resource name of the BAM, e.g. {@code MGNLG1.BAM}.
   * @throws IllegalStateException if the BAM is not available in the open game or not a legacy BAM.
   */
  public static int[] getCycleFrameCounts(String bamName) {
    final ResourceEntry entry = ResourceFactory.getResourceEntry(bamName);
    final BamV1Decoder.BamV1Control control = entry != null ? SpriteUtils.loadBamController(entry) : null;
    if (control == null) {
      throw new IllegalStateException("Creature BAM is not available: " + bamName);
    }
    final int[] retVal = new int[control.cycleCount()];
    for (int i = 0; i < retVal.length; i++) {
      retVal[i] = control.cycleFrameCount(i);
    }
    return retVal;
  }

  /** Returns whether overlay layouts can be resolved for the animation slot of the specified decoder. */
  public static boolean isSupported(SpriteDecoder decoder) {
    return decoder instanceof MonsterLayeredDecoder || decoder instanceof MonsterLayeredSpellDecoder;
  }

  /**
   * Returns the item animation codes for which the engine loads a weapon overlay in the specified slot.
   *
   * @param decoder the animation decoder of the slot.
   * @return the non-empty weapon prefixes of the slot in upper case, or an empty list if the slot is not supported.
   */
  public static List<String> getWeaponCodes(SpriteDecoder decoder) {
    final List<String> retVal = new ArrayList<>(2);
    final String[] prefixes;
    if (decoder instanceof MonsterLayeredDecoder) {
      final MonsterLayeredDecoder d = (MonsterLayeredDecoder) decoder;
      prefixes = new String[] { d.getWeapon1Overlay(), d.getWeapon2Overlay() };
    } else if (decoder instanceof MonsterLayeredSpellDecoder) {
      final MonsterLayeredSpellDecoder d = (MonsterLayeredSpellDecoder) decoder;
      prefixes = new String[] { d.getWeapon1Overlay(), d.getWeapon2Overlay() };
    } else {
      return retVal;
    }
    for (final String prefix : prefixes) {
      final String code = prefix.trim().toUpperCase(Locale.ROOT);
      if (!code.isEmpty() && !retVal.contains(code)) {
        retVal.add(code);
      }
    }
    return retVal;
  }

  /**
   * Returns the overlay BAMs the engine requests when an item with the specified animation code is equipped in the
   * slot of the decoder. Only overlays whose creature BAM exists in the open game are listed.
   *
   * @param decoder    the animation decoder of the slot.
   * @param weaponCode the item animation code. It must equal one of {@link #getWeaponCodes(SpriteDecoder)}
   *                   (case-insensitive), otherwise the engine does not load an overlay at all.
   * @return the overlays in the order of {@link #SUFFIXES}.
   * @throws IllegalArgumentException if the slot is not supported or the code is not a weapon prefix of the slot.
   */
  public static List<Overlay> resolve(SpriteDecoder decoder, String weaponCode) {
    Objects.requireNonNull(decoder, "decoder");
    Objects.requireNonNull(weaponCode, "weaponCode");
    if (!isSupported(decoder)) {
      throw new IllegalArgumentException("Animation type is not supported: " + decoder.getAnimationType());
    }
    final String code = weaponCode.trim().toUpperCase(Locale.ROOT);
    if (!getWeaponCodes(decoder).contains(code)) {
      throw new IllegalArgumentException("The slot does not define the weapon prefix '" + weaponCode + "'");
    }

    return resolveOverlays(decoder, code.substring(0, 1));
  }

  /**
   * Returns the overlay BAMs the engine would request for an item animation code that starts with the specified
   * character, without requiring that a slot prefix with this character exists yet. Only overlays whose creature BAM
   * exists in the open game are listed.
   *
   * @param decoder    the animation decoder of the slot.
   * @param prefixChar the first character of the item animation code.
   * @return the overlays in the order of {@link #SUFFIXES}.
   * @throws IllegalArgumentException if the slot is not supported.
   */
  public static List<Overlay> resolveOverlays(SpriteDecoder decoder, String prefixChar) {
    Objects.requireNonNull(decoder, "decoder");
    Objects.requireNonNull(prefixChar, "prefixChar");
    if (!isSupported(decoder)) {
      throw new IllegalArgumentException("Animation type is not supported: " + decoder.getAnimationType());
    }
    final String resref = decoder.getAnimationResref().toUpperCase(Locale.ROOT);
    final String prefix = prefixChar.toUpperCase(Locale.ROOT);
    final List<Overlay> retVal = new ArrayList<>(SUFFIXES.size());
    for (final String suffix : SUFFIXES) {
      final String base = resref + suffix + ".BAM";
      if (ResourceFactory.resourceExists(base)) {
        retVal.add(new Overlay(resref + prefix + suffix + ".BAM", base, suffix));
      }
    }
    return retVal;
  }

  private WeaponOverlayLayout() {
  }
}
