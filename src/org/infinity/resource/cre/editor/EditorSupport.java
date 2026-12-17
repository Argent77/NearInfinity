// Near Infinity - An Infinity Engine Browser and Editor
// Copyright (C) 2001 Jon Olav Hauglid
// See LICENSE.txt for license information

package org.infinity.resource.cre.editor;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

import org.infinity.resource.Profile;
import org.infinity.resource.cre.decoder.MonsterLayeredDecoder;
import org.infinity.resource.cre.decoder.MonsterLayeredSpellDecoder;
import org.infinity.resource.cre.decoder.SpriteDecoder;
import org.infinity.resource.cre.decoder.util.AnimationInfo;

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

  private EditorSupport() {
  }
}
