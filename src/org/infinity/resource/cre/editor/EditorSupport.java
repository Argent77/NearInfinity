// Near Infinity - An Infinity Engine Browser and Editor
// Copyright (C) 2001 Jon Olav Hauglid
// See LICENSE.txt for license information

package org.infinity.resource.cre.editor;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

import org.infinity.resource.Profile;
import org.infinity.resource.cre.decoder.util.AnimationInfo;

/** Central place for deciding where the creature animation editor is available. */
public final class EditorSupport {
  private static final Set<Profile.Game> SUPPORTED_GAMES = Collections.unmodifiableSet(
      EnumSet.of(Profile.Game.BG1EE, Profile.Game.BG1SoD, Profile.Game.BG2EE, Profile.Game.IWDEE, Profile.Game.EET));

  /**
   * Animation types covering the slot families {@code 0x2###}, {@code 0x7###}, {@code 0x8###} and {@code 0xE###}.
   * Narrowing these down to humanoid-like slots is not implemented yet.
   */
  private static final Set<AnimationInfo.Type> FAMILIES = Collections.unmodifiableSet(
      EnumSet.of(AnimationInfo.Type.MONSTER_LAYERED_SPELL, AnimationInfo.Type.MONSTER,
          AnimationInfo.Type.MONSTER_OLD, AnimationInfo.Type.MONSTER_LAYERED, AnimationInfo.Type.MONSTER_ICEWIND));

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
   * Returns whether the animation id belongs to one of the targeted slot families in the specified game.
   *
   * @param game        the game to check against.
   * @param animationId the creature animation id.
   */
  public static boolean isInSupportedFamily(Profile.Game game, int animationId) {
    if (!isSupported(game)) {
      return false;
    }
    for (final AnimationInfo.Type type : FAMILIES) {
      if (type.contains(game, animationId)) {
        return true;
      }
    }
    return false;
  }

  private EditorSupport() {
  }
}
