// Near Infinity - An Infinity Engine Browser and Editor
// Copyright (C) 2001 Jon Olav Hauglid
// See LICENSE.txt for license information

package org.infinity.resource.cre.editor;

import java.util.Objects;

/** Describes how a creature holds its weapon(s). */
public enum WieldStyle {
  /** One weapon in the main hand. */
  SINGLE("Single weapon"),
  /** One weapon wielded with both hands. */
  TWO_HANDED("Two-handed weapon"),
  /** A weapon in each hand. */
  DUAL_WIELD("Dual wield"),
  /** A weapon in the main hand and a shield in the off hand. */
  WEAPON_AND_SHIELD("Weapon and shield"),
  /** A launcher such as a sling or a crossbow. */
  RANGED("Ranged weapon"),
  ;

  private final String title;

  WieldStyle(String title) {
    this.title = Objects.requireNonNull(title);
  }

  /** Returns the human-readable style name. */
  public String getTitle() {
    return title;
  }

  @Override
  public String toString() {
    return title;
  }
}
