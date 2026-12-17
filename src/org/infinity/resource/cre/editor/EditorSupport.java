// Near Infinity - An Infinity Engine Browser and Editor
// Copyright (C) 2001 Jon Olav Hauglid
// See LICENSE.txt for license information

package org.infinity.resource.cre.editor;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.infinity.resource.Profile;
import org.infinity.resource.ResourceFactory;
import org.infinity.resource.cre.decoder.MonsterLayeredDecoder;
import org.infinity.resource.cre.decoder.MonsterLayeredSpellDecoder;
import org.infinity.resource.cre.decoder.SpriteDecoder;
import org.infinity.resource.cre.decoder.tables.SpriteTables;
import org.infinity.resource.cre.decoder.util.AnimationInfo;
import org.infinity.resource.key.ResourceEntry;
import org.infinity.util.IdsMap;
import org.infinity.util.IdsMapCache;
import org.infinity.util.Table2da;

/** Central place for deciding where the creature animation editor is available. */
public final class EditorSupport {
  private static final Set<Profile.Game> SUPPORTED_GAMES = Collections.unmodifiableSet(
      EnumSet.of(Profile.Game.BG1EE, Profile.Game.BG1SoD, Profile.Game.BG2EE, Profile.Game.IWDEE, Profile.Game.EET));

  /**
   * Animation types covering the slot families {@code 0x2###}, {@code 0x7###}, {@code 0x8###} and {@code 0xE###}
   * whose engine animation class can draw weapon overlays. {@link AnimationInfo.Type#MONSTER_OLD} is excluded because
   * its engine class does not support weapon overlays.
   */
  private static final Set<AnimationInfo.Type> FAMILIES = Collections.unmodifiableSet(
      EnumSet.of(AnimationInfo.Type.MONSTER_LAYERED_SPELL, AnimationInfo.Type.MONSTER,
          AnimationInfo.Type.MONSTER_LAYERED, AnimationInfo.Type.MONSTER_ICEWIND));

  /** Returns the games supported by the editor. */
  public static Set<Profile.Game> getSupportedGames() {
    return SUPPORTED_GAMES;
  }

  /** Returns the animation types that belong to the slot families targeted by the editor. */
  public static Set<AnimationInfo.Type> getAnimationFamilies() {
    return FAMILIES;
  }

  /** Returns whether the editor is available for the specified game. */
  public static boolean isSupported(Profile.Game game) {
    return game != null && SUPPORTED_GAMES.contains(game);
  }

  /** Returns whether the editor is available for the currently open game. */
  public static boolean isSupported() {
    return isSupported(Profile.getGame());
  }

  /**
   * Returns whether the animation id belongs to one of the targeted slot families in the currently open game.
   *
   * @param animationId the creature animation id.
   */
  public static boolean isInSupportedFamily(int animationId) {
    if (!isSupported()) {
      return false;
    }
    for (final AnimationInfo.Type type : FAMILIES) {
      if (type.contains(animationId)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Returns whether the animation slot can display weapon overlays in the currently open game.
   * <p>
   * The game engine selects the animation class from the top nibble of the id for {@code 0x2###}, {@code 0x8###} and
   * {@code 0xE###}, so the class alone cannot tell individual slots apart. A slot therefore qualifies only if its
   * animation can be loaded in the open game, i.e. it is defined and all of its essential animation resources exist.
   * The layered classes ({@code 0x2###}, {@code 0x8###}) additionally draw a weapon overlay only if the item
   * animation code matches one of the two weapon prefixes configured for the slot, so such a slot must define at least
   * one prefix. For the other families no per-slot weapon data is known, so they qualify by their engine class; this
   * is an upper bound, because a per-slot INI entry can hide weapons (no slot of the original games does).
   * </p>
   *
   * @param animationId the creature animation id.
   * @return {@code true} if the slot belongs to a supported family and can display weapon overlays.
   */
  public static boolean isWeaponCapable(int animationId) {
    if (!isInSupportedFamily(animationId)) {
      return false;
    }
    final SpriteDecoder decoder;
    try {
      decoder = SpriteDecoder.importSprite(animationId);
    } catch (Exception e) {
      return false;
    }
    if (!FAMILIES.contains(decoder.getAnimationType())) {
      return false;
    }
    if (decoder instanceof MonsterLayeredDecoder) {
      final MonsterLayeredDecoder d = (MonsterLayeredDecoder) decoder;
      return !d.getWeapon1Overlay().isEmpty() || !d.getWeapon2Overlay().isEmpty();
    }
    if (decoder instanceof MonsterLayeredSpellDecoder) {
      final MonsterLayeredSpellDecoder d = (MonsterLayeredSpellDecoder) decoder;
      return !d.getWeapon1Overlay().isEmpty() || !d.getWeapon2Overlay().isEmpty();
    }
    return true;
  }

  /**
   * Returns the ids of the slots in the targeted families that are worth checking with
   * {@link #isWeaponCapable(int)}: slots that have an animation INI resource in the open game or that are covered by a
   * row of the animation tables of the game. All other ids cannot be loaded, so they are skipped to avoid the cost of
   * a failed decoder import. The result is in ascending order and empty if the open game is not supported.
   */
  public static List<Integer> findCandidateAnimations() {
    final List<Integer> retVal = new ArrayList<>();
    if (!isSupported()) {
      return retVal;
    }

    final BitSet tableIds = collectTableIds();
    for (int id = 0; id <= 0xffff; id++) {
      if (isInSupportedFamily(id)
          && (tableIds.get(id) || ResourceFactory.resourceExists(String.format("%04X.INI", id)))) {
        retVal.add(id);
      }
    }
    return retVal;
  }

  /** Returns the animation ids that are covered by a row of the animation tables of the open game. */
  private static BitSet collectTableIds() {
    final BitSet retVal = new BitSet(0x10000);
    for (final String name : SpriteTables.findTables(Profile.getGame())) {
      final ResourceEntry entry = SpriteTables.getTableResource(name);
      if (entry != null) {
        final Table2da table = new Table2da(entry);
        for (int row = 0, count = table.getRowCount(); row < count; row++) {
          addTableRowIds(retVal, table.get(row, 0));
        }
      }
    }
    return retVal;
  }

  /**
   * Returns whether the animation id is defined in the open game: it has an animation INI resource, is covered by a
   * row of the animation tables or is named in {@code ANIMATE.IDS}.
   */
  public static boolean isSlotInUse(int animationId) {
    return isSlotInUse(animationId, collectTableIds());
  }

  private static boolean isSlotInUse(int animationId, BitSet tableIds) {
    final int id = animationId & 0xffff;
    if (tableIds.get(id) || ResourceFactory.resourceExists(String.format("%04X.INI", id))) {
      return true;
    }
    final IdsMap ids = ResourceFactory.resourceExists("ANIMATE.IDS") ? IdsMapCache.get("ANIMATE.IDS") : null;
    return ids != null && ids.get(id) != null;
  }

  /**
   * Returns the first animation id of the specified range or above that is not defined in the open game (see
   * {@link #isSlotInUse(int)}).
   *
   * @param first the first id to consider.
   * @param last  the last id to consider.
   * @return the id, or {@code -1} if all ids of the range are in use.
   */
  public static int findFreeSlot(int first, int last) {
    final BitSet tableIds = collectTableIds();
    for (int id = Math.max(0, first); id <= Math.min(0xffff, last); id++) {
      if (!isSlotInUse(id, tableIds)) {
        return id;
      }
    }
    return -1;
  }

  /** Adds the ids covered by a table row header (hexadecimal id with optional mask, separated by an underscore). */
  private static void addTableRowIds(BitSet ids, String header) {
    if (header == null) {
      return;
    }
    final String[] parts = header.split("_");
    final int base = SpriteTables.valueToAnimationId(new String[] { parts[0] }, 0, -1);
    if (base < 0 || base > 0xffff) {
      return;
    }
    int range = 0;
    int start = base;
    if (parts.length > 1) {
      range = SpriteTables.valueToInt(new String[] { "0x" + parts[1] }, 0, 0);
      start = base & ~range;
    }
    ids.set(start, Math.min(start + range, 0xffff) + 1);
  }

  private EditorSupport() {
  }
}
